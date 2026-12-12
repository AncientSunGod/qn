package com.lagradost.quicknovel.providers

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.quicknovel.ChapterData
import com.lagradost.quicknovel.ErrorLoadingException
import com.lagradost.quicknovel.HeadMainPageResponse
import com.lagradost.quicknovel.LoadResponse
import com.lagradost.quicknovel.MainAPI
import com.lagradost.quicknovel.R
import com.lagradost.quicknovel.Score
import com.lagradost.quicknovel.SearchResponse
import com.lagradost.quicknovel.UserReview
import com.lagradost.quicknovel.fixUrl
import com.lagradost.quicknovel.fixUrlNull
import com.lagradost.quicknovel.newChapterData
import com.lagradost.quicknovel.newReview
import com.lagradost.quicknovel.newSearchResponse
import com.lagradost.quicknovel.newStreamResponse
import com.lagradost.quicknovel.setStatus
import com.lagradost.quicknovel.util.AppUtils.parseJson
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt

internal const val DEFAULT_WTR_LAB_AES_KEY = "IJAFUUxjM25hyzL2AZrn0wl7cESED6Ru"

internal fun isWtrLabTurnstileChallengePayload(statusCode: Int, body: String): Boolean {
    if (statusCode == 403) return true
    val trimmed = body.trim()
    if (trimmed.startsWith("{")) {
        val json = runCatching { org.json.JSONObject(trimmed) }.getOrNull()
        if (json != null) {
            if (json.optBoolean("require_turnstile", false)) return true
            val errorText = json.optString("error", "")
            val messageText = json.optString("message", "")
            if (errorText.contains("turnstile", ignoreCase = true) ||
                messageText.contains("turnstile", ignoreCase = true)
            ) {
                return true
            }
            return false
        }
    }
    val lower = trimmed.lowercase()
    if (statusCode == 200 && lower.contains("__next_data__") &&
        !lower.contains("<title>just a moment") &&
        !lower.contains("cf-browser-verification") &&
        !lower.contains("_cf_chl_opt") &&
        !lower.contains("class=\"cf-turnstile\"") &&
        !lower.contains("class='cf-turnstile'")
    ) {
        return false
    }
    return com.lagradost.quicknovel.network.isCloudflareChallengeResponse(
        statusCode = statusCode,
        cfRay = null,
        server = null,
        cfMitigated = null,
        location = null,
        bodySample = body.take(8192),
    ) || body.take(8192).contains("\"require_turnstile\":true", ignoreCase = true)
}

internal fun decodeWtrLabBase64(input: String): ByteArray {
    val clean = input.replace(Regex("""\s+"""), "")
        .replace('-', '+')
        .replace('_', '/')
        .trimEnd('=')
    if (clean.isEmpty()) return ByteArray(0)
    val out = java.io.ByteArrayOutputStream((clean.length * 3) / 4 + 1)
    var buffer = 0
    var bitsLeft = 0
    for (ch in clean) {
        val value = when (ch) {
            in 'A'..'Z' -> ch - 'A'
            in 'a'..'z' -> ch - 'a' + 26
            in '0'..'9' -> ch - '0' + 52
            '+' -> 62
            '/' -> 63
            else -> throw IllegalArgumentException("Invalid Base64 character: $ch")
        }
        buffer = (buffer shl 6) or value
        bitsLeft += 6
        if (bitsLeft >= 8) {
            bitsLeft -= 8
            out.write((buffer ushr bitsLeft) and 0xFF)
        }
    }
    return out.toByteArray()
}

internal fun extractWtrLabAesKeyFromSource(source: String): String? {
    val match = Regex("""new\s+TextEncoder(?:\(\))?\.encode\(\s*["']([^"']{32,})["']\s*\)""")
        .find(source)
        ?: return null
    val key = match.groupValues[1]
    return if (key.toByteArray(Charsets.UTF_8).size >= 32) key.substring(0, 32) else null
}

internal fun extractWtrLabChapterNo(order: Long, url: String): Long {
    if (order > 0L) return order
    return Regex("""(?:chapter-|/)(\d+)(?:[/?#]|$)""")
        .find(url)
        ?.groupValues
        ?.getOrNull(1)
        ?.toLongOrNull()
        ?.takeIf { it > 0L }
        ?: 1L
}

private val WTR_PLACEHOLDER_TOKEN_REGEX = Regex(
    """%\{(?:"([^"]*)":\s*"?([A-Za-z0-9+/=_-]+)"?|([^|{}%\u0000-\u001F\u007F\u2028\u2029]+?)\s*\|\s*([A-Za-z0-9+/=_-]+))\}"""
)

internal fun resolveWtrLabPlaceholderTokens(text: String): String {
    if (!text.contains("%{")) return text
    return WTR_PLACEHOLDER_TOKEN_REGEX.replace(text) { match ->
        val rawFallback = (match.groupValues[1].ifEmpty { match.groupValues[3] }).trim()
        val rawB64 = (match.groupValues[2].ifEmpty { match.groupValues[4] }).trim()
        val decoded = runCatching {
            String(decodeWtrLabBase64(rawB64), Charsets.UTF_8)
        }.getOrDefault("")
        decoded.ifBlank { rawFallback }.ifBlank { match.value }
    }
}


internal fun resolveWtrLabGlossaryTerms(text: String, terms: List<String>): String {
    if (terms.isEmpty() || !text.contains('※')) return text
    return Regex("""(?:wtr-lab\s+)?※([0-9]+)[⛬〓]""").replace(text) { match ->
        val idx = match.groupValues[1].toIntOrNull()
        val replacement = if (idx != null) terms.getOrNull(idx) else null
        replacement?.takeIf { it.isNotBlank() } ?: match.value
    }
}

internal fun containsSignificantCjk(paragraphs: List<String>): Boolean {
    var cjkCount = 0
    var latinCount = 0
    for (p in paragraphs) {
        for (ch in p) {
            when {
                ch in '\u4E00'..'\u9FFF' -> cjkCount++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latinCount++
            }
        }
        if (cjkCount >= 16) break
    }
    return cjkCount >= 6 && cjkCount > latinCount / 3
}

internal fun escapeWtrLabHtmlText(text: String): String =
    text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

internal fun escapeWtrLabHtmlAttr(text: String): String =
    escapeWtrLabHtmlText(text).replace("\"", "&quot;").replace("'", "&#39;")

internal fun normalizeWtrLabImageUrl(
    rawUrl: String?,
    mainUrl: String = "https://wtr-lab.com",
): String? {
    val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        ?: return null
    val rootUrl = mainUrl.trimEnd('/')
    return when {
        trimmed.startsWith("s3://", ignoreCase = true) -> {
            val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
            "$rootUrl/api/v2/img?src=$encoded&w=600"
        }
        trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("//") -> "https:$trimmed"
        else -> "$rootUrl/${trimmed.trimStart('/')}"
    }
}

internal fun parseWtrLabNextDataSeries(
    document: org.jsoup.nodes.Document,
    mainUrl: String = "https://wtr-lab.com",
): List<SearchResponse> {
    val rawJson = document.selectFirst("#__NEXT_DATA__")?.data()?.trim() ?: return emptyList()
    val root = runCatching { org.json.JSONObject(rawJson) }.getOrNull() ?: return emptyList()
    val pageProps = root.optJSONObject("props")?.optJSONObject("pageProps") ?: return emptyList()
    val seriesArray = pageProps.optJSONArray("series")
        ?: pageProps.optJSONArray("novels")
        ?: pageProps.optJSONArray("results")
        ?: return emptyList()

    val rootUrl = mainUrl.trimEnd('/')
    return buildList {
        for (i in 0 until seriesArray.length()) {
            val item = seriesArray.optJSONObject(i) ?: continue
            val data = item.optJSONObject("data")
            val rawTitle = data?.optString("title", "")?.trim()?.takeIf { it.isNotBlank() && it != "null" }
                ?: item.optString("title", "").trim().takeIf { it.isNotBlank() && it != "null" }
                ?: continue
            val title = resolveWtrLabPlaceholderTokens(rawTitle)
            val rawId = item.optLong("raw_id", 0L)
            val slug = item.optString("slug", "").trim().takeIf { it.isNotBlank() && it != "null" }
            val explicitUrl = item.optString("url", "").trim().takeIf { it.isNotBlank() && it != "null" }
            val resolvedUrl = when {
                explicitUrl != null && explicitUrl.startsWith("http") -> explicitUrl
                explicitUrl != null -> "$rootUrl/${explicitUrl.trimStart('/')}"
                rawId > 0L && slug != null -> "$rootUrl/en/serie-$rawId/$slug"
                slug != null -> "$rootUrl/en/novel/$slug"
                else -> continue
            }
            val rawPoster = data?.optString("image", "")?.trim()?.takeIf { it.isNotBlank() && it != "null" }
                ?: item.optString("image", "").trim().takeIf { it.isNotBlank() && it != "null" }
            val fixedPoster = normalizeWtrLabImageUrl(rawPoster, rootUrl)
            add(
                SearchResponse(
                    name = title,
                    url = resolvedUrl,
                    posterUrl = fixedPoster,
                    apiName = WtrLabProvider.name,
                )
            )
        }
    }
}

internal fun computeNextWtrLabChapterStart(
    start: Long,
    end: Long,
    declaredTotal: Long,
    batchOrders: List<Long>,
    emptyStreak: Int,
): Long? {
    if (batchOrders.isEmpty()) {
        val reachDeclaredEnd = declaredTotal <= 0L || end >= declaredTotal
        if (reachDeclaredEnd || emptyStreak >= 2) return null
        val next = end + 1L
        return if (next > start) next else null
    }
    if (declaredTotal > 0L && end >= declaredTotal) return null
    val maxOrderInBatch = batchOrders.maxOrNull() ?: end
    val next = maxOf(end + 1L, maxOrderInBatch + 1L)
    return if (next > start) next else null
}

object WtrLabProvider : MainAPI() {
    override val mainUrl = "https://wtr-lab.com"
    override val name = "WTR-LAB"
    override val lang = "en"
    override val iconId = R.drawable.icon_wtrlab
    override val hasMainPage = true
    override val rateLimitTime = 750L
    override val usesCloudFlareKiller = true
    override val hasReviews = true
    override val mainCategories = listOf(
        "All" to "all",
        "Ongoing" to "ongoing",
        "Completed" to "completed"
    )

    //&orderBy=
    override val orderBys = listOf(
        "Date" to "date",
        "Name" to "name",
        "View" to "view",
        "Reader" to "reader",
        "Chapter" to "chapter"
    )
    override val tags = listOf(
        "All" to "",
        "Action" to "1",
        "Adult" to "2",
        "Adventure" to "3",
        "Anime" to "4",
        "Arts" to "5",
        "Comedy" to "6",
        "Drama" to "7",
        "Eastern" to "8",
        "Ecchi" to "ecchi",
        "Fan-fiction" to "9",
        "Fantasy" to "10",
        "Game" to "11",
        "Gender-bender" to "12",
        "Harem" to "13",
        "Historical" to "14",
        "Horror" to "15",
        "Isekai" to "16",
        "Josei" to "17",
        "Lgbt" to "18",
        "Magic" to "19",
        "Magical-realism" to "20",
        "Manhua" to "21",
        "Martial-arts" to "22",
        "Mature" to "23",
        "Mecha" to "24",
        "Military" to "25",
        "Modern-life" to "26",
        "Movies" to "27",
        "Mystery" to "28",
        "Other" to "29",
        "Psychological" to "30",
        "Realistic-fiction" to "31",
        "Reincarnation" to "32",
        "Romance" to "33",
        "School-life" to "34",
        "Sci-fi" to "35",
        "Seinen" to "36",
        "Shoujo" to "37",
        "Shoujo-ai" to "38",
        "Shounen" to "39",
        "Shounen-ai" to "40",
        "Slice-of-life" to "41",
        "Smut" to "42",
        "Sports" to "43",
        "Supernatural" to "44",
        "System" to "45",
        "Tragedy" to "46",
        "Urban" to "47",
        "Urban-life" to "48",
        "Video-games" to "49",
        "War" to "50",
        "Wuxia" to "51",
        "Xianxia" to "52",
        "Xuanhuan" to "53",
        "Yaoi" to "54",
        "Yuri" to "55"
    )


    private fun checkWtrLabChallenge(statusCode: Int, body: String, url: String) {
        if (isWtrLabTurnstileChallengePayload(statusCode, body)) {
            throw com.lagradost.quicknovel.network.CloudflareChallengeException(
                url = url,
                host = "wtr-lab.com",
                message = "WTR-LAB requires Cloudflare verification. Tap 'Open verification' to continue.",
            )
        }
    }

    private fun parseWtrLabSeriesCards(doc: org.jsoup.nodes.Document): List<SearchResponse> {
        val cssItems = doc.select(".series-list>div").mapNotNull { select ->
            val titleHolder = select.selectFirst("a") ?: return@mapNotNull null
            val href = titleHolder.attr("href").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val rawName = titleHolder.attr("title").trim()
                .ifBlank { select.selectFirst(".title, h3, h4")?.text()?.trim().orEmpty() }
                .ifBlank { titleHolder.text().trim() }
            val name = resolveWtrLabPlaceholderTokens(rawName)
            if (name.isBlank()) return@mapNotNull null
            newSearchResponse(name, href) {
                posterUrl = normalizeWtrLabImageUrl(
                    select.selectFirst("a img, img")?.let { img ->
                        img.attr("data-src").ifBlank { img.attr("src") }
                    },
                    mainUrl,
                ) ?: fixUrlNull(
                    select.selectFirst("a img, img")?.let { img ->
                        img.attr("data-src").ifBlank { img.attr("src") }
                    }
                )
            }
        }
        return cssItems.ifEmpty { parseWtrLabNextDataSeries(doc, mainUrl) }
    }

    override suspend fun loadMainPage(
        page: Int,
        mainCategory: String?,
        orderBy: String?,
        tag: String?
    ): HeadMainPageResponse {
        val safeCat = mainCategory?.takeIf { it.isNotBlank() } ?: "all"
        val safeOrder = orderBy?.takeIf { it.isNotBlank() } ?: "date"
        val safeTag = tag.orEmpty()
        val url =
            "$mainUrl/en/novel-list?page=$page&status=$safeCat&orderBy=$safeOrder&genre=$safeTag"
        val response = app.get(url)
        checkWtrLabChallenge(response.code, response.text, response.url)
        return HeadMainPageResponse(url, parseWtrLabSeriesCards(response.document))
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
        val url = "$mainUrl/en/novel-finder?text=$encoded"
        val response = app.get(url)
        checkWtrLabChallenge(response.code, response.text, response.url)
        return parseWtrLabSeriesCards(response.document)
    }


    private suspend fun getChapterRange(
        url: String,
        chaptersJson: ResultJsonResponse.Root,
        start: Long,
        end: Long
    ): List<ChapterData> {
        val cleanNovelUrl = url.substringBefore("?").substringBefore("#").trimEnd('/')
        val chapterDataUrl =
            "$mainUrl/api/chapters/${chaptersJson.props.pageProps.serie.serieData.rawId}?start=$start&end=$end"
        val chaptersResponse = app.get(chapterDataUrl)
        checkWtrLabChallenge(chaptersResponse.code, chaptersResponse.text, chaptersResponse.url)
        val chaptersDataJson = chaptersResponse.text
        val chaptersData = parseJson<ResultChaptersJsonResponse.Root>(chaptersDataJson)
        return chaptersData.chapters.map { chapter ->
            val rawTitleText = chapter.title?.takeIf { it.isNotBlank() }
                ?: chapter.name?.takeIf { it.isNotBlank() }
                ?: "Chapter ${chapter.order}"
            val titleText = resolveWtrLabPlaceholderTokens(rawTitleText)
            newChapterData(
                "#${chapter.order} $titleText",
                "$cleanNovelUrl/chapter-${chapter.order}"
            ) {
                dateOfRelease = chapter.updatedAt
            }
        }
    }

    override suspend fun load(url: String): LoadResponse {
        val cleanUrl = url.substringBefore("?").substringBefore("#").trimEnd('/')
        val pageResponse = app.get(cleanUrl)
        checkWtrLabChallenge(pageResponse.code, pageResponse.text, pageResponse.url)
        val doc = pageResponse.document
        val jsonNode = doc.selectFirst("#__NEXT_DATA__")
        val json = jsonNode?.data() ?: throw ErrorLoadingException("Could not find WTR-LAB novel metadata")
        val rootJson = runCatching { org.json.JSONObject(json) }.getOrNull()
        val serieDataObj = rootJson?.optJSONObject("props")
            ?.optJSONObject("pageProps")
            ?.optJSONObject("serie")
            ?.optJSONObject("serie_data")
        val serieInnerData = serieDataObj?.optJSONObject("data")

        val rawTitle = doc.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: serieInnerData?.optString("title", "")?.trim()?.takeIf { it.isNotBlank() }
            ?: throw ErrorLoadingException("No title found for WTR-LAB novel")
        val title = resolveWtrLabPlaceholderTokens(rawTitle)

        val chaptersJson = parseJson<ResultJsonResponse.Root>(json)
        val declaredTotal = chaptersJson.props.pageProps.serie.serieData.rawChapterCount

        val chapters = mutableListOf<ChapterData>()
        val seenChapterUrls = hashSetOf<String>()
        var start = 1L
        val pageSize = 500L
        var emptyStreak = 0
        while (start <= 50_000L) {
            val end = if (declaredTotal > 0L && start <= declaredTotal) {
                minOf(declaredTotal, start + pageSize - 1L)
            } else {
                start + pageSize - 1L
            }
            val batch = runCatching {
                getChapterRange(cleanUrl, chaptersJson, start, end)
            }.getOrElse { err ->
                if (com.lagradost.quicknovel.network.CloudflareChallengeManager.findCloudflareChallenge(err) != null || chapters.isEmpty()) {
                    throw err
                }
                emptyList()
            }
            if (batch.isEmpty()) {
                emptyStreak++
                val nextStart = computeNextWtrLabChapterStart(start, end, declaredTotal, emptyList(), emptyStreak)
                    ?: break
                start = nextStart
                continue
            }
            emptyStreak = 0
            var addedCount = 0
            for (chapter in batch) {
                if (seenChapterUrls.add(chapter.url)) {
                    chapters.add(chapter)
                    addedCount++
                }
            }
            if (addedCount == 0 && (declaredTotal <= 0L || end >= declaredTotal)) break
            val batchOrders = batch.map { extractWtrLabChapterNo(0L, it.url) }
            val nextStart = computeNextWtrLabChapterStart(start, end, declaredTotal, batchOrders, emptyStreak)
                ?: break
            start = nextStart
        }

        val id = chaptersJson.props.pageProps.serie.serieData.id.toString()
        return newStreamResponse(title, cleanUrl, chapters) {
            author = (doc.selectFirst("a[href*='/author/']")?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: serieInnerData?.optString("author", "")?.trim()?.takeIf { it.isNotBlank() }
                ?: serieDataObj?.optString("author", "")?.trim()?.takeIf { it.isNotBlank() })
                ?.let(::resolveWtrLabPlaceholderTokens)
            synopsis = (doc.selectFirst(".desc-wrap, .description")?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: serieInnerData?.optString("description", "")?.trim()?.takeIf { it.isNotBlank() })
                ?.let(::resolveWtrLabPlaceholderTokens)
            posterUrl = normalizeWtrLabImageUrl(
                doc.selectFirst(".image-wrap > img")?.attr("src")?.takeIf { it.isNotBlank() }
                    ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
                    ?: serieInnerData?.optString("image", "")?.takeIf { it.isNotBlank() },
                mainUrl,
            ) ?: fixUrlNull(
                doc.selectFirst(".image-wrap > img")?.attr("src")?.takeIf { it.isNotBlank() }
                    ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
                    ?: serieInnerData?.optString("image", "")?.takeIf { it.isNotBlank() }
            )
            val details = doc.select("div.detail-buttons div")
            details.forEach { div ->
                if (div.text().contains("Views")) {
                    val text = div.ownText().split(" ")
                    this.views = text.getOrNull(2)?.trim()?.toIntOrNull()
                    setStatus(text.getOrNull(0)?.trim())
                }
            }
            if (this.status == null) {
                when (serieDataObj?.optInt("status", -1)) {
                    0 -> setStatus("Ongoing")
                    1 -> setStatus("Completed")
                }
            }
            val ratingElement = details.selectFirst("div.rating")
            val ratingText = ratingElement?.text()

            peopleVoted = ratingText?.let { text ->
                Regex("""\((\d+)""").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
            } ?: serieDataObj?.optInt("total_rate", 0)?.takeIf { it > 0 }
            score = ratingText?.let { text ->
                Score.from5(Regex("""([\d.]+)""").find(text)?.groupValues?.getOrNull(1))
            } ?: serieDataObj?.optDouble("rating", Double.NaN)
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { Score.from5(it.toString()) }
            reviewData = id
            related = runCatching { getRelated(cleanUrl, id) }.getOrDefault(emptyList())
        }
    }

    suspend fun getRelated(url: String, id: String): List<SearchResponse> {
        val apiUrl = "$mainUrl/api/v2/novel/similar/$id"
        val response = app.get(apiUrl).parsedSafe<RelatedResponse>()

        return response?.data?.mapNotNull { item ->
            val rawTitle = item.innerData?.title?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = resolveWtrLabPlaceholderTokens(rawTitle)
            val itemId = item.rawId?.takeIf { it > 0L } ?: item.id?.takeIf { it > 0L } ?: return@mapNotNull null
            val slug = item.slug?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                ?: return@mapNotNull null

            val href = "$mainUrl/en/serie-$itemId/$slug"

            newSearchResponse(
                name = title,
                url = href
            ) {
                posterUrl = normalizeWtrLabImageUrl(item.innerData?.image, mainUrl)
                    ?: fixUrlNull(item.innerData?.image)
            }
        } ?: emptyList()
    }

    override suspend fun loadReviews(url: String, page: Int, data: String?): List<UserReview> {
        val id = data ?: return emptyList()
        val realUrl =
            "$mainUrl/api/review/get?serie_id=$id&page=${page - 1}&sort=most_liked"
        val res = app.get(realUrl).parsedSafe<ReviewResponse>()
        return res?.data?.mapNotNull { item ->
            val reviewTxt = item.comment ?: return@mapNotNull null

            newReview(reviewTxt) {
                username = item.username
                date = item.createdAt
                score = Score.from5(item.rate)
            }
        } ?: emptyList()
    }

    @Volatile
    private var cachedAesKey: String = DEFAULT_WTR_LAB_AES_KEY

    private data class ResolvedWtrLabChapter(
        val chapterTitle: String?,
        val paragraphs: List<String>,
        val glossaryTerms: List<String>,
        val images: List<String>,
        val serviceUsed: String,
    )

    private val readerApiMutex = Mutex()

    @Volatile
    private var lastReaderApiAtMs: Long = 0L

    private suspend fun executeReaderGetWithRetry(
        requestUrl: String,
        refererUrl: String,
        payloadJson: String? = null,
    ): com.lagradost.nicehttp.NiceResponse {
        var lastResponse: com.lagradost.nicehttp.NiceResponse? = null
        for (attempt in 0..2) {
            val response = readerApiMutex.withLock {
                val now = System.currentTimeMillis()
                val waitMs = (lastReaderApiAtMs + 600L) - now
                if (waitMs > 0L) delay(waitMs)
                lastReaderApiAtMs = System.currentTimeMillis()
                if (payloadJson != null) {
                    app.post(
                        url = requestUrl,
                        headers = mapOf(
                            "Accept" to "application/json",
                            "Content-Type" to "application/json",
                            "Origin" to mainUrl,
                            "Referer" to refererUrl,
                        ),
                        requestBody = payloadJson.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()),
                    )
                } else {
                    app.get(requestUrl, headers = mapOf("Referer" to refererUrl))
                }
            }
            lastResponse = response
            if (response.code != 429) {
                return response
            }
            if (attempt < 2) {
                val retryAfterSec = response.headers["Retry-After"]?.trim()?.toLongOrNull()
                val backoffMs = (retryAfterSec?.times(1000L) ?: (1500L * (attempt + 1)))
                    .coerceIn(750L, 5000L)
                delay(backoffMs)
            }
        }
        if (lastResponse?.code == 429) {
            throw ErrorLoadingException("Rate limited by WTR-LAB (HTTP 429). Wait a moment and reload.")
        }
        return lastResponse!!
    }

    private suspend fun resolveWtrLabBodyWithService(
        url: String,
        doc: org.jsoup.nodes.Document,
        chapter: LoadJsonResponse.Serie,
        chapterNo: Long,
        service: String,
    ): ResolvedWtrLabChapter? {
        val payloadJson = org.json.JSONObject().apply {
            put("translate", service)
            put("language", "en")
            put("raw_id", chapter.serieData.rawId)
            put("chapter_id", chapter.chapter.id)
            put("chapter_no", chapterNo)
            put("retry", false)
            put("force_retry", false)
        }.toString()
        val postRes = executeReaderGetWithRetry(
            requestUrl = "$mainUrl/api/reader/get",
            refererUrl = url,
            payloadJson = payloadJson,
        )
        var rawBody = postRes.text
        var effectiveStatus = postRes.code
        if (isWtrLabTurnstileChallengePayload(effectiveStatus, rawBody) &&
            com.lagradost.quicknovel.BaseApplication.context != null
        ) {
            val wvPost = com.lagradost.quicknovel.network.WebViewResolver.executeHttpViaWebView(
                url = "$mainUrl/api/reader/get",
                method = "POST",
                headers = mapOf(
                    "Accept" to "application/json",
                    "Content-Type" to "application/json",
                ),
                bodyBytes = payloadJson.toByteArray(Charsets.UTF_8),
                recoveryUrl = url,
            )
            if (wvPost != null) {
                val wvText = String(wvPost.bodyBytes, Charsets.UTF_8)
                if (!isWtrLabTurnstileChallengePayload(wvPost.statusCode, wvText)) {
                    com.lagradost.quicknovel.network.WebViewResolver.markHostRequiresWebViewFetch("wtr-lab.com")
                    rawBody = wvText
                    effectiveStatus = wvPost.statusCode
                }
            }
        }
        if (isWtrLabTurnstileChallengePayload(effectiveStatus, rawBody)) {
            throw com.lagradost.quicknovel.network.CloudflareChallengeException(
                url = url,
                host = "wtr-lab.com",
                message = "WTR-LAB requires Turnstile verification. Tap 'Open verification' to continue.",
            )
        }

        val json = runCatching { org.json.JSONObject(rawBody) }.getOrNull() ?: return null
        if (json.optBoolean("require_turnstile", false)) {
            throw com.lagradost.quicknovel.network.CloudflareChallengeException(
                url = url,
                host = "wtr-lab.com",
                message = "WTR-LAB requires Turnstile verification. Tap 'Open verification' to continue.",
            )
        }

        val chapterTitle = json.optJSONObject("chapter")?.optString("title", "")?.trim()
            ?.takeIf { it.isNotBlank() && it != "null" }

        // Current WTR-LAB API often returns a content_url JSON endpoint instead of inline body
        val contentUrl = json.optString("content_url", "")
            .ifBlank { json.optJSONObject("data")?.optString("content_url", "").orEmpty() }
            .trim()
        val payloadObj = if (contentUrl.isNotBlank() && contentUrl != "null") {
            val contentRes = executeReaderGetWithRetry(
                requestUrl = fixUrl(contentUrl),
                refererUrl = url,
            )
            if (isWtrLabTurnstileChallengePayload(contentRes.code, contentRes.text)) {
                throw com.lagradost.quicknovel.network.CloudflareChallengeException(
                    url = url,
                    host = "wtr-lab.com",
                    message = "WTR-LAB requires Turnstile verification to fetch chapter content.",
                )
            }
            runCatching { org.json.JSONObject(contentRes.text) }.getOrNull() ?: json
        } else {
            json
        }

        val dataObj = payloadObj.optJSONObject("data")
        val innerDataObj = dataObj?.optJSONObject("data")
        val glossaryObj = innerDataObj?.optJSONObject("glossary_data")
            ?: dataObj?.optJSONObject("glossary_data")
            ?: payloadObj.optJSONObject("glossary_data")
        val termsArray = glossaryObj?.optJSONArray("terms")
        val glossaryTerms = buildList {
            if (termsArray != null) {
                for (i in 0 until termsArray.length()) {
                    val entry = termsArray.opt(i)
                    val term = when (entry) {
                        is org.json.JSONArray -> entry.optString(0, "")
                        is String -> entry
                        else -> ""
                    }.trim()
                    add(term)
                }
            }
        }

        val imagesArray = innerDataObj?.optJSONArray("images")
            ?: dataObj?.optJSONArray("images")
            ?: payloadObj.optJSONArray("images")
            ?: json.optJSONArray("images")
        val images = buildList {
            if (imagesArray != null) {
                for (i in 0 until imagesArray.length()) {
                    val img = normalizeWtrLabImageUrl(imagesArray.optString(i, ""), mainUrl)
                    if (!img.isNullOrBlank()) add(img)
                }
            }
        }

        val rawBodyField = innerDataObj?.opt("body")
            ?: dataObj?.opt("body")
            ?: payloadObj.opt("body")

        val resolvedParagraphs: List<String>? = when {
            rawBodyField is org.json.JSONArray -> {
                (0 until rawBodyField.length()).mapNotNull { i ->
                    rawBodyField.optString(i, "").takeIf { it.isNotEmpty() }
                }.takeIf { it.isNotEmpty() }
            }
            else -> {
                val bodyStr = rawBodyField?.toString()?.trim().orEmpty()
                if (bodyStr.isBlank() || bodyStr == "null") {
                    null
                } else if (bodyStr.startsWith("[")) {
                    runCatching { parseJson<List<String>>(bodyStr) }.getOrNull()?.takeIf { it.isNotEmpty() }
                } else {
                    runCatching {
                        decryptContent(bodyStr, cachedAesKey)
                    }.getOrElse { firstError ->
                        var refreshedKey: String? = null
                        val scriptUrls = doc.select("script[src]")
                            .mapNotNull { it.attr("src").trim().takeIf { src -> src.contains("_next/static") } }
                            .take(6)
                        for (scriptUrl in scriptUrls) {
                            val scriptBody = runCatching { app.get(fixUrl(scriptUrl)).text }.getOrNull() ?: continue
                            val candidate = extractWtrLabAesKeyFromSource(scriptBody)
                            if (candidate != null) {
                                refreshedKey = candidate
                                break
                            }
                        }
                        if (refreshedKey != null) {
                            cachedAesKey = refreshedKey
                            decryptContent(bodyStr, refreshedKey)
                        } else {
                            throw firstError
                        }
                    }
                }
            }
        }

        if (resolvedParagraphs.isNullOrEmpty()) return null
        val resolvedTitle = chapterTitle
            ?: dataObj?.optString("title", "")?.trim()?.takeIf { it.isNotBlank() && it != "null" }
            ?: payloadObj.optString("title", "")?.trim()?.takeIf { it.isNotBlank() && it != "null" }
        return ResolvedWtrLabChapter(
            chapterTitle = resolvedTitle,
            paragraphs = resolvedParagraphs,
            glossaryTerms = glossaryTerms,
            images = images,
            serviceUsed = service,
        )
    }

    internal suspend fun translateRawParagraphsIfNeeded(
        paragraphs: List<String>,
        glossaryTerms: List<String>,
        translator: suspend (List<String>, String, String, com.lagradost.quicknovel.util.translation.models.TranslationEngineMode) -> List<String> = { list, from, to, mode ->
            com.lagradost.quicknovel.util.translation.GoogleTranslateOnline.onlineTranslate(
                textList = list,
                from = from,
                to = to,
                progress = { _, _ -> },
                mode = mode,
            )
        },
    ): List<String> {
        val decoded = paragraphs.map { raw ->
            val withPlaceholders = resolveWtrLabPlaceholderTokens(raw.trim())
            resolveWtrLabGlossaryTerms(withPlaceholders, glossaryTerms)
        }.filter { it.isNotEmpty() }

        if (decoded.isEmpty() || !containsSignificantCjk(decoded)) {
            return decoded
        }

        val activeMode = com.lagradost.quicknovel.BaseApplication.context?.let { ctx ->
            com.lagradost.quicknovel.util.translation.models.TranslationEngineMode.fromPref(
                com.lagradost.cloudstream4.AppSettings(ctx).reader.translationEngineMode.get()
            )
        } ?: com.lagradost.quicknovel.util.translation.models.TranslationEngineMode.ORIGINAL

        return runCatching {
            val translated = translator(decoded, "zh-CN", "en", activeMode)
            decoded.mapIndexed { idx, original ->
                val candidate = translated.getOrNull(idx)?.trim().orEmpty()
                if (candidate.isNotBlank()) resolveWtrLabGlossaryTerms(candidate, glossaryTerms) else original
            }
        }.getOrDefault(decoded)
    }

    override suspend fun loadHtml(url: String): String? {
        val pageResponse = app.get(url)
        checkWtrLabChallenge(pageResponse.code, pageResponse.text, pageResponse.url)
        val doc = pageResponse.document
        doc.select("script:not([src])").forEach { scriptEl ->
            extractWtrLabAesKeyFromSource(scriptEl.html())?.let { cachedAesKey = it }
        }
        val jsonNode = doc.selectFirst("#__NEXT_DATA__")
        val json = jsonNode?.data() ?: throw ErrorLoadingException("Could not find chapter data on WTR-LAB")

        val rootJson = runCatching { org.json.JSONObject(json) }.getOrNull()
        val defaultService = rootJson?.optJSONObject("props")
            ?.optJSONObject("pageProps")
            ?.optJSONObject("serie")
            ?.optString("default_service", "")
            ?.takeIf { it.isNotBlank() && it != "null" }

        val chaptersJson = parseJson<LoadJsonResponse.Root>(json)
        val chapter = chaptersJson.props.pageProps.serie
        val chapterNo = extractWtrLabChapterNo(chapter.chapter.order, url)

        val servicesToTry = listOfNotNull(defaultService, "webplus", "web", "ai").distinct()
        var lastError: Throwable? = null
        var resolved: ResolvedWtrLabChapter? = null

        for (service in servicesToTry) {
            try {
                val candidate = resolveWtrLabBodyWithService(
                    url = url,
                    doc = doc,
                    chapter = chapter,
                    chapterNo = chapterNo,
                    service = service,
                )
                if (candidate != null && candidate.paragraphs.isNotEmpty()) {
                    resolved = candidate
                    break
                }
            } catch (e: Throwable) {
                if (com.lagradost.quicknovel.network.CloudflareChallengeManager.findCloudflareChallenge(e) != null) {
                    throw e
                }
                lastError = e
            }
        }

        if (resolved != null) {
            val finalParagraphs = translateRawParagraphsIfNeeded(
                paragraphs = resolved.paragraphs,
                glossaryTerms = resolved.glossaryTerms,
            )
            var imageCursor = 0
            val imageRegex = Regex("""(\[\s*image\s*])""", RegexOption.IGNORE_CASE)
            val html = StringBuilder()

            resolved.chapterTitle?.let { rawTitle ->
                val cleanTitle = resolveWtrLabGlossaryTerms(
                    resolveWtrLabPlaceholderTokens(rawTitle),
                    resolved.glossaryTerms
                )
                if (cleanTitle.isNotBlank()) {
                    html.append("<h3>").append(escapeWtrLabHtmlText(cleanTitle)).append("</h3>")
                }
            }

            for (p in finalParagraphs) {
                if (imageRegex.containsMatchIn(p)) {
                    val parts = p.split(imageRegex)
                    html.append("<p>")
                    var idx = 0
                    val matcher = imageRegex.findAll(p).toList()
                    for (part in parts) {
                        if (part.isNotBlank()) html.append(escapeWtrLabHtmlText(part))
                        if (idx < matcher.size) {
                            val imgUrl = resolved.images.getOrNull(imageCursor++)
                            if (imgUrl != null) {
                                html.append("<img src=\"").append(escapeWtrLabHtmlAttr(imgUrl)).append("\" />")
                            }
                            idx++
                        }
                    }
                    html.append("</p>")
                } else {
                    html.append("<p>").append(escapeWtrLabHtmlText(p)).append("</p>")
                }
            }
            while (imageCursor < resolved.images.size) {
                val extraImg = resolved.images[imageCursor++]
                html.append("<p><img src=\"").append(escapeWtrLabHtmlAttr(extraImg)).append("\" /></p>")
            }

            val resultHtml = html.toString()
            if (resultHtml.isNotBlank()) return resultHtml
        }

        if (lastError != null) {
            throw lastError
        }
        throw ErrorLoadingException("Could not retrieve WTR-LAB chapter content for $url")
    }

    @JvmOverloads
    fun decryptContent(
        encryptedText: String,
        keyString: String = cachedAesKey,
    ): List<String> {
        val trimmed = encryptedText.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[")) {
            return parseJson<List<String>>(trimmed)
        }

        var isArray = false
        var rawText = trimmed

        if (trimmed.startsWith("arr:")) {
            isArray = true
            rawText = trimmed.removePrefix("arr:")
        } else if (trimmed.startsWith("str:")) {
            rawText = trimmed.removePrefix("str:")
        }

        val parts = rawText.split(":")
        if (parts.size != 3) throw IllegalArgumentException("Invalid format")

        val ivBytes = decodeWtrLabBase64(parts[0])
        val shortCipher = decodeWtrLabBase64(parts[1])
        val longCipher = decodeWtrLabBase64(parts[2])

        val cipherBytes = ByteArray(longCipher.size + shortCipher.size)
        System.arraycopy(longCipher, 0, cipherBytes, 0, longCipher.size)
        System.arraycopy(shortCipher, 0, cipherBytes, longCipher.size, shortCipher.size)

        val effectiveKey = if (keyString.length >= 32) keyString else DEFAULT_WTR_LAB_AES_KEY
        val keyBytes = effectiveKey.substring(0, 32).toByteArray(Charsets.UTF_8)
        val secretKey = SecretKeySpec(keyBytes, "AES")

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val gcmSpec = GCMParameterSpec(128, ivBytes)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, gcmSpec)

        val decryptedBytes = cipher.doFinal(cipherBytes)
        val decryptedText = decryptedBytes.toString(Charsets.UTF_8)

        return if (isArray) {
            parseJson<List<String>>(decryptedText)
        } else {
            listOf(decryptedText)
        }
    }

    data class RelatedResponse(
        @JsonProperty("success") val success: Boolean,
        @JsonProperty("data") val data: List<RelatedItem>? = null
    )

    data class RelatedItem(
        @JsonProperty("raw_id") val rawId: Long? = null,
        @JsonProperty("id") val id: Long? = null,
        @JsonProperty("slug") val slug: String? = null,
        @JsonProperty("data") val innerData: RelatedInnerData? = null,
    )

    data class RelatedInnerData(
        @JsonProperty("title") val title: String? = null,
        @JsonProperty("image") val image: String? = null,
    )

    data class ReviewResponse(
        @JsonProperty("success") val success: Boolean? = null,
        @JsonProperty("data") val data: List<ReviewItem>? = null
    )

    data class ReviewItem(
        @JsonProperty("comment") val comment: String? = null,
        @JsonProperty("rate") val rate: Int? = null,
        @JsonProperty("username") val username: String? = null,
        @JsonProperty("created_at") val createdAt: String? = null,
        @JsonProperty("user_id") val userId: String? = null
    )

    object ResultChaptersJsonResponse {
        data class Root(
            val chapters: List<Chapter>,
        )

        data class Chapter(
            @JsonProperty("serie_id")
            val serieId: Long = 0,
            val id: Long = 0,
            val order: Long = 0,
            val title: String? = null,
            val name: String? = null,
            @JsonProperty("updated_at")
            val updatedAt: String? = null,
        )
    }

    object ResultJsonResponse {
        data class Root(
            val props: Props,
            /*val page: String,
            val query: Query,
            val buildId: String,
            val isFallback: Boolean,
            val isExperimentalCompile: Boolean,
            val gssp: Boolean,
            val locale: String,
            val locales: List<String>,
            val defaultLocale: String,
            val scriptLoader: List<Any?>,*/
        )

        data class Props(
            val pageProps: PageProps,
            // @JsonProperty("__N_SSP")
            /// val nSsp: Boolean,
        )

        data class PageProps(
            val serie: Serie,
            /*val tags: List<Tag>,
            @JsonProperty("server_time")
            val serverTime: String,
            @JsonProperty("disabe_ads")
            val disabeAds: Boolean,
            @JsonProperty("_sentryTraceData")
            val sentryTraceData: String,
            @JsonProperty("_sentryBaggage")
            val sentryBaggage: String,*/
        )

        data class Serie(
            @JsonProperty("serie_data")
            val serieData: SerieData,
            /*val ranks: Ranks,
            val recommendation: List<Recommendation>,
            val raws: List<Raw3>,
            val names: List<Name>,
            @JsonProperty("other_series")
            val otherSeries: List<Series>,
            @JsonProperty("last_chapters")
            val lastChapters: List<LastChapter>,*/
            /*@JsonProperty("raw_rank")
            val rawRank: Any?,
            @JsonProperty("released_user")
            val releasedUser: Any?,*/
        )

        data class SerieData(
            @JsonProperty("raw_id")
            val rawId: Long,
            @JsonProperty("id")
            val id: Long,
            /*
            @JsonProperty("search_text")
            val searchText: String,
            val status: Long,
            val data: Data,
            @JsonProperty("created_at")
            val createdAt: String,
            @JsonProperty("updated_at")
            val updatedAt: String,
            val view: Long,
            @JsonProperty("in_library")
            val inLibrary: Long,
            val rating: Any?,
            @JsonProperty("chapter_count")
            val chapterCount: Long,
            val power: Long,
            @JsonProperty("total_rate")
            val totalRate: Long,
            @JsonProperty("user_status")
            val userStatus: Long,
            val verified: Boolean,
            val from: String,
            val author: String,
            @JsonProperty("ai_enabled")
            val aiEnabled: Boolean,
            @JsonProperty("released_by")
            val releasedBy: Any?,
            @JsonProperty("raw_status")
            val rawStatus: Long,*/
            @JsonProperty("raw_chapter_count")
            val rawChapterCount: Long,
            /*
            val genres: List<Long>,
            @JsonProperty("raw_verified")
            val rawVerified: Boolean,
            @JsonProperty("requested_by")
            val requestedBy: String,
            @JsonProperty("requested_by_name")
            val requestedByName: String,
            @JsonProperty("requested_member")
            val requestedMember: String,
            @JsonProperty("requested_role")
            val requestedRole: Long,*/
        )

        /*data class Ranks(
            val week: Any?,
            val month: Any?,
            val all: String,
        )

        data class Recommendation(
            @JsonProperty("serie_id")
            val serieId: Long,
            @JsonProperty("recommendation_id")
            val recommendationId: Long,
            val score: Long,
            val id: Long,
            val slug: String,
            @JsonProperty("search_text")
            val searchText: String,
            val status: Long,
            val data: Data2,
            @JsonProperty("created_at")
            val createdAt: String,
            @JsonProperty("updated_at")
            val updatedAt: String,
            val view: Long,
            @JsonProperty("in_library")
            val inLibrary: Long,
            val rating: Double?,
            @JsonProperty("chapter_count")
            val chapterCount: Long,
            val power: Long,
            @JsonProperty("total_rate")
            val totalRate: Long,
            @JsonProperty("user_status")
            val userStatus: Long,
            val verified: Boolean,
            val from: String?,
            val author: String,
            @JsonProperty("raw_id")
            val rawId: Long,
            @JsonProperty("ai_enabled")
            val aiEnabled: Boolean,
        )

        data class Data2(
            val title: String,
            val author: String,
            val description: String,
            @JsonProperty("from_user")
            val fromUser: String?,
            val raw: Raw2,
            val image: String,
        )

        data class Raw2(
            val title: String,
            val author: String,
            val description: String,
        )

        data class Raw3(
            val id: Long,
            @JsonProperty("chapter_count")
            val chapterCount: Long,
            val view: Long,
            val slug: String,
            @JsonProperty("created_at")
            val createdAt: String,
            val default: Boolean,
            val verified: Boolean,
        )

        data class Name(
            val title: String,
            @JsonProperty("raw_title")
            val rawTitle: String,
        )

        data class Series(
            val id: Long,
            val slug: String,
            @JsonProperty("search_text")
            val searchText: String,
            val status: Long,
            val data: Data3,
            @JsonProperty("created_at")
            val createdAt: String,
            @JsonProperty("updated_at")
            val updatedAt: String,
            val view: Long,
            @JsonProperty("in_library")
            val inLibrary: Long,
            val rating: Double,
            @JsonProperty("chapter_count")
            val chapterCount: Long,
            val power: Long,
            @JsonProperty("total_rate")
            val totalRate: Long,
            @JsonProperty("user_status")
            val userStatus: Long,
            val verified: Boolean,
            val from: String,
            val author: String,
            @JsonProperty("raw_id")
            val rawId: Long,
        )

        data class Data3(
            val title: String,
            val author: String,
            val description: String,
            @JsonProperty("from_user")
            val fromUser: String,
            val raw: Raw4,
            val image: String,
        )

        data class Raw4(
            val title: String,
            val author: String,
            val description: String,
        )

        data class LastChapter(
            //@JsonProperty("serie_id")
            //val serieId: Long,
            //val id: Long,
            val order: Long,
            val title: String,
            //val name: String,
            @JsonProperty("updated_at")
            val updatedAt: String?,
        )

        data class Tag(
            val id: Long,
            val title: String,
            val slug: String,
        )

        data class Query(
            val sid: String,
            @JsonProperty("serie_slug")
            val serieSlug: String,
        )*/
    }

    object LoadJsonResponse2 {

        data class Root(
            // val success: Boolean,
            // val chapter: Chapter,
            val data: Data,
        )

        data class Chapter(
            val id: Long,
            @JsonProperty("raw_id")
            val rawId: Long,
            val order: Long,
            val title: String,
        )

        data class Data(
            /*@JsonProperty("raw_id")
            val rawId: Long,
            @JsonProperty("chapter_id")
            val chapterId: Long,
            val status: Long,
            */
            val data: Data2,
            /*@JsonProperty("created_at")
            val createdAt: String,
            val language: String,*/
        )

        data class Data2(
            val body: String = "",
            /*val hans: String,
            val hash: String,
            val model: String,
            val patch: Any?,
            val title: String,
            val prompt: String,
            @JsonProperty("glossory_hash")
            val glossoryHash: String,
            @JsonProperty("glossary_build")
            val glossaryBuild: Long,*/
        )
    }

    object LoadJsonResponse {
        data class Root(
            val props: Props,
            val page: String = "",
            val query: Query = Query(),
            val buildId: String = "",
            val isFallback: Boolean = false,
            val isExperimentalCompile: Boolean = false,
            val gssp: Boolean = false,
        )

        data class Props(
            val pageProps: PageProps,
        )

        data class PageProps(
            val serie: Serie,
        )

        data class Chapter(
            val id: Long = 0,
            val slug: String? = null,
            val order: Long = 0,
            @JsonProperty("raw_id")
            val rawId: Long = 0,
        )

        data class Serie(
            @JsonProperty("serie_data")
            val serieData: SerieData,
            val chapter: Chapter = Chapter(),
        )

        data class SerieData(
            val id: Long = 0,
            val slug: String = "",
            val data: Data = Data(),
            @JsonProperty("raw_id")
            val rawId: Long = 0,
            @JsonProperty("user_status")
            val userStatus: Long = 0,
            @JsonProperty("is_default")
            val isDefault: Boolean = false,
            @JsonProperty("chapter_count")
            val chapterCount: Long = 0,
            @JsonProperty("ai_enabled")
            val aiEnabled: Boolean = false,
            @JsonProperty("raw_status")
            val rawStatus: Long = 0,
        )

        data class Data(
            val title: String? = null,
            val author: String? = null,
            val description: String? = null,
            @JsonProperty("from_user")
            val fromUser: String? = null,
            val raw: Raw? = null,
            val image: String? = null,
        )

        data class Raw(
            val title: String? = null,
            val author: String? = null,
            val description: String? = null,
        )

        data class Query(
            val locale: String = "en",
            @JsonProperty("serie_slug")
            val serieSlug: String = "",
            @JsonProperty("chapter_no")
            val chapterNo: String = "",
        )
    }
}
