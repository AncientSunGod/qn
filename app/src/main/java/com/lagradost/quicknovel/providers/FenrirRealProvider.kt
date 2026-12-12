package com.lagradost.quicknovel.providers

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.quicknovel.ChapterData
import com.lagradost.quicknovel.ErrorLoadingException
import com.lagradost.quicknovel.HeadMainPageResponse
import com.lagradost.quicknovel.LoadResponse
import com.lagradost.quicknovel.MainAPI
import com.lagradost.quicknovel.MainActivity
import com.lagradost.quicknovel.R
import com.lagradost.quicknovel.SearchResponse
import com.lagradost.quicknovel.UserReview
import com.lagradost.quicknovel.fixUrlNull
import com.lagradost.quicknovel.network.CloudflareChallengeException
import com.lagradost.quicknovel.network.CloudflareChallengeManager
import com.lagradost.quicknovel.network.WebViewResolver
import com.lagradost.quicknovel.network.isCloudflareChallengeResponse
import com.lagradost.quicknovel.newChapterData
import com.lagradost.quicknovel.newReview
import com.lagradost.quicknovel.newSearchResponse
import com.lagradost.quicknovel.newStreamResponse
import com.lagradost.quicknovel.setStatus
import com.lagradost.quicknovel.util.AppUtils.parseJson
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import kotlin.time.Duration.Companion.seconds
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private val FENRIR_ZERO_WIDTH_REGEX = Regex("""[\u200B-\u200D\uFEFF]""")

private fun escapeHtmlText(text: String): String =
    text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

private fun escapeHtmlAttr(text: String): String =
    escapeHtmlText(text).replace("'", "&#39;")

internal fun isFenrirVerificationHtml(text: String, statusCode: Int = 200): Boolean {
    val lower = text.lowercase()
    val hasRealContent = lower.contains("reader-area") ||
        lower.contains("id=\"series-info\"") ||
        lower.contains("id='series-info'") ||
        lower.contains("\"type\":\"data\"")
    val hasHardChallengeMarker = lower.contains("confirm you're human") ||
        lower.contains("confirm you’re human") ||
        lower.contains("cf-turnstile") ||
        lower.contains("challenges.cloudflare.com") ||
        lower.contains("just a moment") ||
        lower.contains("checking your browser") ||
        lower.contains("attention required! | cloudflare")
    if (hasHardChallengeMarker && (!hasRealContent || statusCode in setOf(401, 403, 429, 503))) {
        return true
    }
    if (lower.contains("verifying access")) {
        if (statusCode in setOf(401, 403, 429, 503)) return true
        if (!hasRealContent && !lower.contains("<p")) return true
    }
    return false
}

private fun renderFenrirTipTapNode(node: JSONObject): String {
    val type = node.optString("type")
    if (type == "text") {
        var text = escapeHtmlText(
            node.optString("text").replace(FENRIR_ZERO_WIDTH_REGEX, "")
        )
        val marks = node.optJSONArray("marks") ?: return text
        for (i in 0 until marks.length()) {
            val mark = marks.optJSONObject(i) ?: continue
            when (mark.optString("type")) {
                "bold" -> text = "<b>$text</b>"
                "italic" -> text = "<i>$text</i>"
                "underline" -> text = "<u>$text</u>"
                "strike" -> text = "<s>$text</s>"
                "link" -> {
                    val href = mark.optJSONObject("attrs")?.optString("href").orEmpty()
                    if (href.startsWith("http://") || href.startsWith("https://") || href.startsWith("/")) {
                        text = """<a href="${escapeHtmlAttr(href)}">$text</a>"""
                    }
                }
            }
        }
        return text
    }

    val childrenHtml = buildString {
        val content = node.optJSONArray("content")
        if (content != null) {
            for (i in 0 until content.length()) {
                val child = content.optJSONObject(i) ?: continue
                append(renderFenrirTipTapNode(child))
            }
        }
    }

    return when (type) {
        "doc" -> childrenHtml
        "paragraph" -> "<p>$childrenHtml</p>"
        "heading" -> {
            val level = node.optJSONObject("attrs")?.optInt("level", 2)?.coerceIn(1, 6) ?: 2
            "<h$level>$childrenHtml</h$level>"
        }
        "blockquote" -> "<blockquote>$childrenHtml</blockquote>"
        "bulletList" -> "<ul>$childrenHtml</ul>"
        "orderedList" -> "<ol>$childrenHtml</ol>"
        "listItem" -> "<li>$childrenHtml</li>"
        "horizontalRule" -> "<hr>"
        "hardBreak" -> "<br>"
        "systemWindow" -> """<div class="system-window">$childrenHtml</div>"""
        else -> childrenHtml
    }
}

internal fun renderFenrirTipTapDocToHtml(raw: String): String? {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("{")) return null
    val doc = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
    if (doc.optString("type") != "doc") return null
    val html = renderFenrirTipTapNode(doc).trim()
    return html.takeIf { it.isNotBlank() }
}

internal fun sanitizeFenrirChapterHtml(rawHtml: String): String? {
    if (rawHtml.isBlank()) return null
    val doc = Jsoup.parseBodyFragment(rawHtml)
    doc.select("script, style, iframe, svg, noscript, [aria-hidden=\"true\"], .reader-attribution, [data-fr-attr]")
        .remove()
    doc.select("div, span, p").forEach { el ->
        val txt = el.text().trim()
        if (txt.equals("Verifying access...", ignoreCase = true) ||
            txt.equals("Verifying access…", ignoreCase = true)
        ) {
            el.remove()
        }
    }
    val cleaned = doc.body().html()
        .replace(FENRIR_ZERO_WIDTH_REGEX, "")
        .trim()
    return cleaned.takeIf { it.isNotBlank() && !isFenrirVerificationHtml(it) }
}

private fun sha256Bytes(input: String): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))

private fun decodeFenrirBase64(input: String): ByteArray {
    val clean = input.replace(Regex("""[\r\n\s]"""), "")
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
            else -> throw IllegalArgumentException("Invalid Base64 char")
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

private fun extractFenrirTokenVid(token: String): String {
    return runCatching {
        val firstPart = token.substringBefore(".")
        if (firstPart.isBlank()) return ""
        val decoded = String(decodeFenrirBase64(firstPart), Charsets.UTF_8)
        JSONObject(decoded).optString("vid", "")
    }.getOrDefault("")
}

private fun xorShiftNextUint(state: LongArray): Long {
    var t = state[0]
    t = (t xor ((t shl 11) and 0xFFFFFFFFL)) and 0xFFFFFFFFL
    t = (t xor (t ushr 8)) and 0xFFFFFFFFL
    val r = state[3]
    state[0] = state[1]
    state[1] = state[2]
    state[2] = r
    val a = (r xor (r ushr 19) xor t) and 0xFFFFFFFFL
    state[3] = a
    return a
}

internal fun decryptFenrirChapterPayload(obj: JSONObject, token: String): String? {
    if (token.isBlank()) return null
    val chapterId = obj.optString("id", "").takeIf { it.isNotBlank() && it != "null" }
        ?: obj.optLong("id", 0L).takeIf { it > 0L }?.toString()
        ?: return null
    val scheme = obj.optString("content_scheme", "").trim()
    val isV2 = scheme == "fragmented-v2"
    val vid = if (isV2) extractFenrirTokenVid(token) else ""

    val rawContent = obj.opt("content") ?: return null
    val assembledBase64: String = when (rawContent) {
        is JSONArray -> {
            val n = rawContent.length()
            if (n == 0) return null
            if (n == 1) {
                rawContent.optString(0, "")
            } else {
                val fragSeed = if (isV2) {
                    "$token:$vid:$chapterId:fr-frag-v2"
                } else {
                    "$token:$chapterId:fr-frag-v1"
                }
                val digest = sha256Bytes(fragSeed)
                val bb = ByteBuffer.wrap(digest, 0, 16).order(ByteOrder.LITTLE_ENDIAN)
                val state = longArrayOf(
                    bb.int.toLong() and 0xFFFFFFFFL,
                    bb.int.toLong() and 0xFFFFFFFFL,
                    bb.int.toLong() and 0xFFFFFFFFL,
                    bb.int.toLong() and 0xFFFFFFFFL,
                )
                val order = IntArray(n) { it }
                for (i in (n - 1) downTo 1) {
                    val swapIdx = (xorShiftNextUint(state) % (i + 1).toLong()).toInt()
                    val tmp = order[i]
                    order[i] = order[swapIdx]
                    order[swapIdx] = tmp
                }
                val restored = arrayOfNulls<String>(n)
                for (i in 0 until n) {
                    restored[order[i]] = rawContent.optString(i, "")
                }
                restored.joinToString("") { it.orEmpty() }
            }
        }
        is String -> rawContent
        else -> return null
    }

    if (assembledBase64.isBlank()) return null
    val rawBytes = runCatching { decodeFenrirBase64(assembledBase64) }.getOrNull() ?: return null
    if (rawBytes.size <= 28) return null

    val contentSeed = if (isV2 && vid.isNotEmpty()) {
        "$token:$vid:$chapterId:fr-content-v2"
    } else {
        "$token:$chapterId:fr-content-v1"
    }
    val aesKey = SecretKeySpec(sha256Bytes(contentSeed), "AES")
    val iv = rawBytes.copyOfRange(0, 12)
    val ciphertext = rawBytes.copyOfRange(12, rawBytes.size)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(128, iv))
    return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
}

internal fun parseFenrirApiChapterJson(rawJson: String, readToken: String? = null): String? {
    val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
    val format = obj.optString("content_format").lowercase()
    if (format == "locked") return null
    val content: String = if (format == "encrypted") {
        val tok = readToken?.takeIf { it.isNotBlank() } ?: return null
        decryptFenrirChapterPayload(obj, tok)?.trim().orEmpty()
    } else {
        obj.optString("content").trim()
    }
    if (content.isBlank()) return null
    return when {
        format == "tiptap" || content.startsWith("{") -> {
            renderFenrirTipTapDocToHtml(content) ?: sanitizeFenrirChapterHtml(content)
        }
        else -> sanitizeFenrirChapterHtml(content)
    }
}

internal fun parseFenrirSvelteKitChapterData(rawJson: String): String? {
    val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
    val nodes = root.optJSONArray("nodes") ?: return null
    val dataCandidates = mutableListOf<String>()

    for (nodeIndex in nodes.length() - 1 downTo 0) {
        val node = nodes.optJSONObject(nodeIndex) ?: continue
        if (node.optString("type") != "data") continue
        val dataArray = node.optJSONArray("data") ?: continue
        for (i in 0 until dataArray.length()) {
            val item = dataArray.opt(i) as? String ?: continue
            val trimmed = item.trim()
            if (trimmed.length < 16) continue
            if (trimmed.startsWith("{") && trimmed.contains("\"type\"") && trimmed.contains("\"doc\"")) {
                renderFenrirTipTapDocToHtml(trimmed)?.let { return it }
            }
            if (trimmed.contains("<p", ignoreCase = true) || trimmed.contains("<br", ignoreCase = true)) {
                dataCandidates += trimmed
            }
        }
    }

    for (candidate in dataCandidates) {
        sanitizeFenrirChapterHtml(candidate)?.let { return it }
    }
    return null
}

internal fun parseFenrirHtmlChapterPage(document: Document): String? {
    val container = document.selectFirst("div.reader-area, [id^=reader-area], div.content-area, article")
        ?: return null
    return sanitizeFenrirChapterHtml(container.html())
}

internal fun parseFenrirChaptersJson(rawText: String, cleanSeriesUrl: String): List<ChapterData> {
    val trimmed = rawText.trim()
    if (trimmed.isBlank()) return emptyList()
    val items: List<FenrirRealProvider.ChapterInf> = if (trimmed.startsWith("[")) {
        runCatching { parseJson<List<FenrirRealProvider.ChapterInf>>(trimmed) }.getOrDefault(emptyList())
    } else {
        val obj = runCatching { JSONObject(trimmed) }.getOrNull()
        val dataArr = obj?.optJSONArray("data")?.toString()
        if (dataArr != null) {
            runCatching { parseJson<List<FenrirRealProvider.ChapterInf>>(dataArr) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    return items.mapNotNull { ch ->
        if ((ch.locked?.price ?: 0) > 0) return@mapNotNull null
        val slug = ch.slug?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val groupSlug = ch.group?.slug?.trim()?.takeIf { it.isNotEmpty() }
        val displayName = buildString {
            val base = ch.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: ch.number?.let { num ->
                    if (num % 1.0 == 0.0) "Chapter ${num.toLong()}" else "Chapter $num"
                }
            if (base != null) append(base)
            val sub = ch.title?.trim()?.takeIf { it.isNotEmpty() }
            if (sub != null) {
                if (isNotEmpty()) append(" - ")
                append(sub)
            }
        }.ifBlank { slug }

        val pathPart = when {
            groupSlug.isNullOrBlank() -> slug
            slug == groupSlug || slug.startsWith("$groupSlug/") -> slug
            else -> "$groupSlug/$slug"
        }
        val apiRef = ch.uuid?.trim()?.takeIf { it.isNotEmpty() } ?: ch.id?.toString()
        val chapterUrl = if (apiRef != null) {
            "$cleanSeriesUrl/$pathPart~~$apiRef"
        } else {
            "$cleanSeriesUrl/$pathPart"
        }
        ChapterData(
            name = displayName,
            url = chapterUrl,
            dateOfRelease = ch.updatedAt?.split("T")?.firstOrNull(),
        )
    }
}

object FenrirRealProvider : MainAPI() {
    override val name = "FenrirRealm"
    override val mainUrl = "https://fenrirealm.com"
    override val iconId = R.drawable.icon_fenrirealm
    override val hasMainPage = true

    override val rateLimitTime = 500L
    override val hasReviews = true
    override val usesCloudFlareKiller = true

    override val mainCategories = listOf(
        "All" to "any",
        "Completed" to "completed",
        "Ongoing" to "on-going"
    )
    override val orderBys =
        listOf(
            "Popular" to "popular",
            "Latest" to "latest",
            "Updated" to "updated"
        )
    override val tags = listOf(
        "All" to "0",
        "Action" to "1",
        "Adult" to "2",
        "Adventure" to "3",
        "Comedy" to "4",
        "Drama" to "5",
        "Ecchi" to "6",
        "Fantasy" to "7",
        "Gender Bender" to "8",
        "Harem" to "9",
        "Historical" to "10",
        "Horror" to "11",
        "Josei" to "12",
        "Martial Arts" to "13",
        "Mature" to "14",
        "Mecha" to "15",
        "Mystery" to "16",
        "Psychological" to "17",
        "Romance" to "18",
        "School Life" to "19",
        "Sci-fi" to "20",
        "Seinen" to "21",
        "Shoujo" to "22",
        "Shoujo Ai" to "23",
        "Shounen" to "24",
        "Shounen Ai" to "25",
        "Slice of Life" to "26",
        "Smut" to "27",
        "Sports" to "28",
        "Supernatural" to "29",
        "Tragedy" to "30",
        "Wuxia" to "31",
        "Xianxia" to "32",
        "Xuanhuan" to "33",
        "Yaoi" to "34",
        "Yuri" to "35",
    )

    fun String.getSlugFromUrl(): String {
        val withoutSuffix = this.substringBefore("?").substringBefore("#").trimEnd('/')
        val pathSegments = runCatching { java.net.URI(withoutSuffix).path }
            .getOrNull()
            ?.trim('/')
            ?.split('/')
            ?.filter { it.isNotBlank() }
        if (!pathSegments.isNullOrEmpty()) {
            return if (pathSegments.first().equals("series", ignoreCase = true)) {
                pathSegments.getOrNull(1).orEmpty()
            } else {
                pathSegments.first()
            }
        }
        return if (withoutSuffix.contains("/series/")) {
            withoutSuffix.substringAfter("/series/").substringBefore("/")
        } else {
            withoutSuffix.substringAfterLast('/')
        }
    }

    private fun checkVerificationResponse(statusCode: Int, body: String, url: String) {
        if (statusCode == 403 || isFenrirVerificationHtml(body, statusCode) || isCloudflareChallengeResponse(
                statusCode = statusCode,
                cfRay = null,
                server = null,
                cfMitigated = null,
                location = null,
                bodySample = body.take(8192),
            )
        ) {
            throw CloudflareChallengeException(
                url = url,
                host = "fenrirealm.com",
                message = "Fenrir Realm requires browser verification. Tap 'Open verification' to complete Turnstile and retry.",
            )
        }
    }

    override suspend fun loadMainPage(
        page: Int,
        mainCategory: String?,
        orderBy: String?,
        tag: String?
    ): HeadMainPageResponse {
        val safeTag = tag?.takeIf { it.isNotBlank() } ?: "0"
        val safeCat = mainCategory?.takeIf { it.isNotBlank() } ?: "any"
        val safeSort = orderBy?.takeIf { it.isNotBlank() } ?: "popular"
        val url =
            if (safeTag != "0") "$mainUrl/api/new/v2/series?page=$page&per_page=12&status=$safeCat&sort=$safeSort&tags%5B%5D=$safeTag"
            else "$mainUrl/api/new/v2/series?page=$page&per_page=24&status=$safeCat&sort=$safeSort"
        val response = app.get(url)
        checkVerificationResponse(response.code, response.text, "$mainUrl/")
        val document = parseJson<FenrirMainPageResponse>(response.text)
        val returnValue = document.data.mapNotNull { novel ->
            val title = novel.title?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val slug = novel.slug?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            newSearchResponse(
                name = title,
                url = "$mainUrl/series/$slug"
            ) {
                posterUrl = fixUrlNull(novel.cover)
            }
        }
        return HeadMainPageResponse(url, returnValue)
    }

    suspend fun getRelated(url: String): List<SearchResponse> {
        val name = url.getSlugFromUrl().takeIf { it.isNotBlank() } ?: return emptyList()
        val relatedUrl = "$mainUrl/api/new/v2/series/$name/recommendations?limit=10"
        val document = runCatching { app.get(relatedUrl).parsedSafe<FenrirMainPageResponse>() }.getOrNull()
            ?: return emptyList()
        return document.data.mapNotNull { element ->
            val title = element.title?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val slug = element.slug?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val href = "$mainUrl/series/$slug"
            newSearchResponse(
                name = title,
                url = href
            ) {
                posterUrl = fixUrlNull(element.cover)
            }
        }
    }

    @Volatile
    private var cachedReadToken: String? = null

    @Volatile
    private var cachedTokenExpiresAtSec: Long = 0L

    private fun activeReadToken(): String? {
        val tok = cachedReadToken?.takeIf { it.isNotBlank() }
        if (tok != null) {
            if (cachedTokenExpiresAtSec > 0L && (cachedTokenExpiresAtSec * 1000L - System.currentTimeMillis()) < 5_000L) {
                cachedReadToken = null
            } else {
                return tok
            }
        }
        val cookieToken = runCatching {
            val utils = com.lagradost.quicknovel.network.utils.CookiesUtils
            listOf(
                "$mainUrl/",
                "$mainUrl/api/new/v2/chapters",
                "$mainUrl/api/read-token",
            ).firstNotNullOfOrNull { probeUrl ->
                utils.getAllCookiesForUrl(probeUrl)["fr_read"]
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
        if (cookieToken != null) {
            cachedReadToken = cookieToken
            cachedTokenExpiresAtSec = System.currentTimeMillis() / 1000L + 120L
        }
        return cookieToken
    }

    private fun mergeSiteCookies(targetUrl: String, readToken: String?): String? {
        val utils = com.lagradost.quicknovel.network.utils.CookiesUtils
        val existing = runCatching { utils.getAllCookiesForUrl(targetUrl) }.getOrDefault(emptyMap())
        val merged = LinkedHashMap(existing)
        if (!readToken.isNullOrBlank()) {
            merged["fr_read"] = readToken
        }
        return merged.takeIf { it.isNotEmpty() }?.let { utils.run { it.toCookieString() } }
    }

    private fun captureTokenFromHeaders(headers: okhttp3.Headers) {
        val issued = headers["x-read-token-issued"]?.trim()?.takeIf { it.isNotBlank() }
            ?: headers.values("Set-Cookie")
                .firstNotNullOfOrNull { setCookie ->
                    setCookie.split(";")
                        .firstOrNull()
                        ?.trim()
                        ?.takeIf { it.startsWith("fr_read=") }
                        ?.substringAfter("fr_read=")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                }
            ?: return
        val exp = headers["x-read-token-expires-at"]?.trim()?.toLongOrNull() ?: 0L
        cachedReadToken = issued
        cachedTokenExpiresAtSec = if (exp > 0L) exp else (System.currentTimeMillis() / 1000L + 300L)
    }

    private val silentResolveMutex = Mutex()

    private suspend fun mintReadToken(chapterId: String?, referer: String): Boolean {
        val payload = JSONObject().apply {
            if (!chapterId.isNullOrBlank()) put("chapter_id", chapterId)
        }.toString()
        val browserUa = WebViewResolver.webViewUserAgent
            ?: WebViewResolver.getWebViewUserAgent()
            ?: com.lagradost.quicknovel.USER_AGENT
        val reqHeaders = buildMap {
            put("User-Agent", browserUa)
            put("Content-Type", "application/json")
            put("Accept", "application/json")
            put("Origin", mainUrl)
            put("Referer", referer)
            mergeSiteCookies("$mainUrl/api/read-token", activeReadToken())?.let { put("Cookie", it) }
        }
        // Use MainActivity.app (no CloudflareKiller) so a Cap PoW 403 does not trigger
        // a 22s CF-only WebView loop before we can try the chapter endpoint or Cap PoW.
        val res = runCatching {
            MainActivity.app.post(
                "$mainUrl/api/read-token",
                headers = reqHeaders,
                requestBody = payload.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull()),
            )
        }.getOrNull() ?: return false
        captureTokenFromHeaders(res.headers)
        if (res.code !in 200..299) {
            if (res.code == 401) {
                cachedReadToken = null
                cachedTokenExpiresAtSec = 0L
            }
            return false
        }
        val obj = runCatching { JSONObject(res.text) }.getOrNull() ?: return false
        val tok = obj.optString("token", "").trim()
        return if (obj.optBoolean("active", false) && tok.isNotBlank()) {
            val exp = obj.optLong("expires_at", 0L)
            cachedReadToken = tok
            cachedTokenExpiresAtSec = if (exp > 0L) exp else (System.currentTimeMillis() / 1000L + 300L)
            runCatching {
                android.webkit.CookieManager.getInstance()
                    .setCookie("$mainUrl/", "fr_read=$tok; Path=/; Secure")
            }
            true
        } else {
            false
        }
    }

    /**
     * Runs one bounded silent WebView load on the chapter page so SvelteKit + Cap WASM PoW
     * can mint `fr_read` and/or hydrate `<div id="reader-area-...">`.
     */
    private suspend fun resolveChapterViaWebView(baseChapterUrl: String): String? =
        silentResolveMutex.withLock {
            val utils = com.lagradost.quicknovel.network.utils.CookiesUtils
            val beforeFrRead = runCatching { utils.getAllCookiesForUrl(baseChapterUrl)["fr_read"] }.getOrNull()
            val waitScript = """
                (function() {
                  var deadline = Date.now() + 14000;
                  function poll() {
                    var ready = document.querySelector('[id^="reader-area-"] p, .reader-area p') !== null;
                    if (ready || Date.now() >= deadline) {
                      setTimeout(function() {
                        var html = document.documentElement ? document.documentElement.outerHTML : '';
                        if (typeof NativeAndroid !== 'undefined' && NativeAndroid.onElementFound) {
                          NativeAndroid.onElementFound(html);
                        }
                      }, 350);
                    } else {
                      setTimeout(poll, 200);
                    }
                  }
                  poll();
                })();
            """.trimIndent()
            val resolvedPair = runCatching {
                withTimeoutOrNull(18_000L) {
                    WebViewResolver(scriptToFinish = waitScript).resolveUsingWebView(
                        request = com.lagradost.nicehttp.requestCreator("GET", baseChapterUrl),
                        maxTimeout = 16.seconds,
                        requestCallBack = { req ->
                            val nowCookies = runCatching { utils.getAllCookiesForUrl(req.url.toString()) }.getOrDefault(emptyMap())
                            val nowFrRead = nowCookies["fr_read"]
                            !nowFrRead.isNullOrBlank() && nowFrRead != beforeFrRead
                        },
                    )
                }
            }.getOrNull()
            activeReadToken()
            val html = resolvedPair?.first as? String
            if (!html.isNullOrBlank() && !isFenrirVerificationHtml(html)) {
                val parsed = parseFenrirHtmlChapterPage(Jsoup.parse(html))
                if (!parsed.isNullOrBlank()) return@withLock parsed
            }
            null
        }

    override suspend fun load(url: String): LoadResponse {
        val cleanUrl = url.substringBefore("?").substringBefore("#").trimEnd('/')
        var seriesSlug = cleanUrl.getSlugFromUrl()

        suspend fun fetchSeriesApi(slug: String): JSONObject? {
            val apiRes = runCatching {
                app.get("$mainUrl/api/new/v2/series/$slug", headers = mapOf("Accept" to "application/json"))
            }.getOrElse { error ->
                if (CloudflareChallengeManager.findCloudflareChallenge(error) != null) throw error
                return null
            }
            checkVerificationResponse(apiRes.code, apiRes.text, cleanUrl)
            if (apiRes.code !in 200..299) return null
            return runCatching { JSONObject(apiRes.text) }.getOrNull()
        }

        var seriesApiObj = fetchSeriesApi(seriesSlug)
        var chaptersResponse = app.get("$mainUrl/api/new/v2/series/$seriesSlug/chapters")
        if (chaptersResponse.code == 404) {
            val strippedSlug = Regex("""^\d+-(.+)$""").find(seriesSlug)?.groupValues?.getOrNull(1)
            if (!strippedSlug.isNullOrBlank() && strippedSlug != seriesSlug) {
                seriesSlug = strippedSlug
                seriesApiObj = seriesApiObj ?: fetchSeriesApi(seriesSlug)
                chaptersResponse = app.get("$mainUrl/api/new/v2/series/$seriesSlug/chapters")
            }
        }
        checkVerificationResponse(chaptersResponse.code, chaptersResponse.text, cleanUrl)
        val chapters = parseFenrirChaptersJson(chaptersResponse.text, cleanUrl)

        val pageRes = runCatching { app.get(cleanUrl) }.getOrElse { error ->
            if (CloudflareChallengeManager.findCloudflareChallenge(error) != null && seriesApiObj == null) {
                throw error
            }
            null
        }
        val document = pageRes
            ?.takeIf { it.code in 200..299 && !isFenrirVerificationHtml(it.text, it.code) }
            ?.document
        document?.select("style, iframe, svg, noscript")?.remove()
        val infoDiv = document?.select("div#series-info")

        val title = infoDiv?.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: document?.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: seriesApiObj?.optString("title")?.trim()?.takeIf { it.isNotEmpty() }
            ?: document?.selectFirst("meta[property=og:title]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw ErrorLoadingException("Title not found")
        val script =
            document?.select("script")?.find { it.html().contains("seriesData") }?.html() ?: ""

        return newStreamResponse(title, cleanUrl, chapters) {
            infoDiv?.select(" > div")?.forEachIndexed { index, inf ->
                when (index) {
                    1 -> setStatus(inf.selectFirst("span")?.text())
                    2 -> this.author = inf.selectFirst("a")?.text()
                    3 -> {
                        this.tags = infoDiv.select("a").mapNotNull {
                            it.text().trim().takeIf { text -> text.isNotEmpty() }
                        }
                    }
                }
            }
            if (this.status == null) {
                seriesApiObj?.optString("status")?.takeIf { it.isNotBlank() }?.let { setStatus(it) }
            }
            if (this.author.isNullOrBlank()) {
                val userObj = seriesApiObj?.optJSONObject("user")
                this.author = userObj?.optString("name")?.takeIf { it.isNotBlank() }
                    ?: userObj?.optString("username")?.takeIf { it.isNotBlank() }
            }
            if (this.tags.isNullOrEmpty()) {
                val genresArr = seriesApiObj?.optJSONArray("genres")
                if (genresArr != null) {
                    this.tags = (0 until genresArr.length()).mapNotNull { i ->
                        genresArr.optJSONObject(i)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
                    }
                }
            }
            if (this.synopsis.isNullOrBlank()) {
                this.synopsis = document?.selectFirst("div.synopsis")?.text()?.takeIf { it.isNotBlank() }
                    ?: seriesApiObj?.optString("description")?.let { Jsoup.parse(it).text() }?.takeIf { it.isNotBlank() }
                    ?: document?.selectFirst("meta[property=og:description]")?.attr("content")
            }
            val apiCover = seriesApiObj?.optString("cover")?.takeIf { it.isNotBlank() && it != "null" }
                ?.let { if (it.startsWith("http")) it else "$mainUrl/${it.trimStart('/')}" }
            this.posterUrl = document?.selectFirst("meta[property=og:image]")?.attr("content")
                ?.takeIf { it.isNotBlank() }
                ?.let { fixUrlNull(it) }
                ?: apiCover
            related = runCatching { getRelated("$mainUrl/series/$seriesSlug") }.getOrDefault(emptyList())
            reviewData = seriesApiObj?.optLong("id", 0L)?.takeIf { it > 0L }?.toString()
                ?: Regex("""seriesData:\s*\{\s*id:\s*(\d+)""").find(script)?.groupValues?.getOrNull(1)
        }
    }

    override suspend fun loadReviews(url: String, page: Int, data: String?): List<UserReview> {
        val libraryId = data ?: return emptyList()
        val realUrl = "$mainUrl/api/new/v2/comments/series/$libraryId?page=$page&sort=latest"
        val res = runCatching { app.get(realUrl).parsedSafe<CommentsResponse>() }.getOrNull() ?: return emptyList()
        return res.data.mapNotNull { comment ->
            val text = comment.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            newReview(text) {
                username = comment.user?.username ?: "User"
                date = comment.createdAt?.split("T")?.firstOrNull()
                avatarUrl = fixUrlNull(comment.user?.avatar)
            }
        }
    }

    override suspend fun loadHtml(url: String): String {
        val cleanChapterUrl = url.substringBefore("?").substringBefore("#").trimEnd('/')
        val chapterRef = Regex("""~~([A-Za-z0-9-]+)$""").find(cleanChapterUrl)?.groupValues?.getOrNull(1)
        val baseChapterUrl = cleanChapterUrl.substringBefore("~~").substringBefore("/__data.json")
        var sawChallenge = false

        fun buildChapterHeaders(): Map<String, String> = buildMap {
            put("Accept", "application/json")
            put("X-Accepts-Encrypted-Content", "3")
            put("Referer", baseChapterUrl)
            mergeSiteCookies("$mainUrl/api/new/v2/chapters", activeReadToken())?.let { put("Cookie", it) }
        }

        suspend fun tryChapterApiOnce(): Pair<Boolean, String?> {
            if (chapterRef == null) return false to null
            val chapterApiUrl = "$mainUrl/api/new/v2/chapters/$chapterRef"
            var apiRes = runCatching {
                app.get(chapterApiUrl, headers = buildChapterHeaders())
            }.getOrElse { error ->
                if (CloudflareChallengeManager.findCloudflareChallenge(error) != null) {
                    return true to null
                }
                null
            }
            if (apiRes != null) {
                captureTokenFromHeaders(apiRes.headers)
                if (apiRes.code == 429) {
                    throw ErrorLoadingException("Rate limited by Fenrir Realm. Wait a moment before opening another chapter.")
                }
                if (apiRes.code == 403 || isFenrirVerificationHtml(apiRes.text, apiRes.code)) {
                    if (mintReadToken(chapterRef, baseChapterUrl)) {
                        apiRes = runCatching {
                            app.get(chapterApiUrl, headers = buildChapterHeaders())
                        }.getOrNull()
                        if (apiRes != null) captureTokenFromHeaders(apiRes.headers)
                    }
                }
            }

            if (apiRes == null) return false to null
            if (apiRes.code == 401 || apiRes.code == 403 || apiRes.code == 503 || isFenrirVerificationHtml(apiRes.text, apiRes.code)) {
                return true to null
            }

            var parsedObj = runCatching { JSONObject(apiRes.text) }.getOrNull()
            val format = parsedObj?.optString("content_format").orEmpty().lowercase()
            if (format == "locked") {
                val lockedPrice = parsedObj?.optJSONObject("locked")?.optInt("price", 0) ?: 0
                val hasBought = !parsedObj?.optJSONObject("bought")?.optString("bought_at", "").isNullOrBlank()
                val bypass = parsedObj?.optBoolean("bypass", false) == true
                if (lockedPrice > 0 && !hasBought && !bypass) {
                    throw ErrorLoadingException("This chapter is locked on Fenrir Realm.")
                }
                val remintTarget = parsedObj?.optString("remint_chapter_uuid", "")?.takeIf { it.isNotBlank() }
                    ?: parsedObj?.optString("remint_chapter_id", "")?.takeIf { it.isNotBlank() }
                    ?: chapterRef
                if (mintReadToken(remintTarget, baseChapterUrl)) {
                    val retryRes = runCatching { app.get(chapterApiUrl, headers = buildChapterHeaders()) }.getOrNull()
                    if (retryRes != null) {
                        captureTokenFromHeaders(retryRes.headers)
                        parseFenrirApiChapterJson(retryRes.text, activeReadToken())?.let { return false to it }
                    }
                }
                return true to null
            } else if (format == "encrypted") {
                val tok = activeReadToken()
                if (tok != null) {
                    parseFenrirApiChapterJson(apiRes.text, tok)?.let { return false to it }
                }
                val remintTarget = parsedObj?.optString("remint_chapter_uuid", "")?.takeIf { it.isNotBlank() }
                    ?: parsedObj?.optString("remint_chapter_id", "")?.takeIf { it.isNotBlank() }
                    ?: chapterRef
                if (mintReadToken(remintTarget, baseChapterUrl)) {
                    val retryRes = runCatching { app.get(chapterApiUrl, headers = buildChapterHeaders()) }.getOrNull()
                    if (retryRes != null) {
                        captureTokenFromHeaders(retryRes.headers)
                        parseFenrirApiChapterJson(retryRes.text, activeReadToken())?.let { return false to it }
                    }
                }
                return true to null
            } else {
                parseFenrirApiChapterJson(apiRes.text, activeReadToken())?.let { return false to it }
                return false to null
            }
        }

        suspend fun tryChapterApiViaWebView(): String? {
            if (chapterRef == null || com.lagradost.quicknovel.BaseApplication.context == null) return null
            val chapterApiUrl = "$mainUrl/api/new/v2/chapters/$chapterRef"
            val wvResult = WebViewResolver.executeHttpViaWebView(
                url = chapterApiUrl,
                method = "GET",
                headers = mapOf(
                    "Accept" to "application/json",
                    "X-Accepts-Encrypted-Content" to "3",
                ),
                recoveryUrl = baseChapterUrl,
                timeoutMs = 15_000L,
            ) ?: return null
            if (wvResult.statusCode !in 200..299) return null
            val text = wvResult.bodyBytes.toString(Charsets.UTF_8)
            val tok = activeReadToken()
            return parseFenrirApiChapterJson(text, tok)?.also {
                WebViewResolver.markHostRequiresWebViewFetch("fenrirealm.com")
            }
        }

        // 1. Try chapter REST API (reusing warm WebView session if already active, or OkHttp)
        if (chapterRef != null) {
            if (WebViewResolver.shouldPreferWebViewFetch("fenrirealm.com")) {
                tryChapterApiViaWebView()?.let { return it }
            }
            if (activeReadToken() == null) {
                mintReadToken(chapterRef, baseChapterUrl)
            }
            val (apiChallenged, apiHtml) = tryChapterApiOnce()
            if (!apiHtml.isNullOrBlank()) return apiHtml
            if (apiChallenged) sawChallenge = true
        }

        // 2. If API was gated by Cap PoW / encrypted without fr_read, try the warm Chromium
        // origin session first, then run one bounded silent WebView pass on the chapter page
        // so SvelteKit + Cap WASM can mint fr_read and render content.
        if (sawChallenge) {
            tryChapterApiViaWebView()?.let { return it }
            resolveChapterViaWebView(baseChapterUrl)?.let {
                WebViewResolver.markHostRequiresWebViewFetch("fenrirealm.com")
                return it
            }
            if (chapterRef != null) {
                tryChapterApiViaWebView()?.let { return it }
                if (activeReadToken() != null) {
                    val (_, retriedApiHtml) = tryChapterApiOnce()
                    if (!retriedApiHtml.isNullOrBlank()) return retriedApiHtml
                }
            }
            throw CloudflareChallengeException(
                url = baseChapterUrl,
                host = "fenrirealm.com",
                message = "Fenrir Realm requires Turnstile verification to read this chapter. Tap 'Open verification' to continue.",
            )
        }

        // 3. Try SvelteKit __data.json
        val dataUrl = if (url.contains("__data.json")) {
            url
        } else {
            "$baseChapterUrl/__data.json?x-sveltekit-invalidated=10001"
        }
        val svelteRes = runCatching {
            app.get(dataUrl, headers = mapOf("Referer" to baseChapterUrl))
        }.getOrElse { error ->
            if (CloudflareChallengeManager.findCloudflareChallenge(error) != null) throw error
            null
        }
        if (svelteRes != null) {
            if (svelteRes.code == 403 || isFenrirVerificationHtml(svelteRes.text, svelteRes.code)) {
                sawChallenge = true
            } else {
                parseFenrirSvelteKitChapterData(svelteRes.text)?.let { return it }
            }
        }

        // 4. Fallback to rendered HTML chapter page
        if (!sawChallenge) {
            val htmlRes = runCatching {
                app.get(baseChapterUrl, headers = mapOf("Referer" to mainUrl))
            }.getOrElse { error ->
                if (CloudflareChallengeManager.findCloudflareChallenge(error) != null) throw error
                null
            }
            if (htmlRes != null) {
                if (htmlRes.code == 403 || isFenrirVerificationHtml(htmlRes.text, htmlRes.code)) {
                    sawChallenge = true
                } else {
                    parseFenrirHtmlChapterPage(htmlRes.document)?.let { return it }
                }
            }
        }

        // 5. Last resort silent WebView hydration before prompting the user
        resolveChapterViaWebView(baseChapterUrl)?.let { return it }
        if (chapterRef != null && activeReadToken() != null) {
            val (_, retriedApiHtml) = tryChapterApiOnce()
            if (!retriedApiHtml.isNullOrBlank()) return retriedApiHtml
        }

        if (sawChallenge) {
            throw CloudflareChallengeException(
                url = baseChapterUrl,
                host = "fenrirealm.com",
                message = "Fenrir Realm requires Turnstile verification to read this chapter. Tap 'Open verification' to continue.",
            )
        }

        throw ErrorLoadingException("Could not load Fenrir Realm chapter: $baseChapterUrl")
    }

    private fun mapFenrirSearchItems(items: List<Daum>): List<SearchResponse> =
        items.mapNotNull { novel ->
            val title = novel.title?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val slug = novel.slug?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val novelUrl = "$mainUrl/series/$slug"
            newSearchResponse(title, novelUrl) {
                posterUrl = fixUrlNull(novel.cover)
            }
        }

    override suspend fun search(query: String): List<SearchResponse> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        suspend fun querySearchEndpoint(endpointPath: String, searchTerm: String): List<SearchResponse> {
            val encoded = URLEncoder.encode(searchTerm, "UTF-8")
            val response = app.get("$mainUrl$endpointPath?page=1&per_page=24&search=$encoded")
            checkVerificationResponse(response.code, response.text, "$mainUrl/")
            if (response.code !in 200..299) return emptyList()
            val document = runCatching { parseJson<FenrirMainPageResponse>(response.text) }.getOrNull()
                ?: return emptyList()
            return mapFenrirSearchItems(document.data)
        }

        val combined = linkedMapOf<String, SearchResponse>()
        fun appendUnique(items: List<SearchResponse>) {
            for (item in items) {
                if (!combined.containsKey(item.url)) {
                    combined[item.url] = item
                }
            }
        }

        appendUnique(querySearchEndpoint("/api/new/v2/series", trimmed))
        if (combined.isEmpty()) {
            runCatching { querySearchEndpoint("/api/series/filter", trimmed) }
                .onFailure { if (CloudflareChallengeManager.findCloudflareChallenge(it) != null) throw it }
                .onSuccess { appendUnique(it) }
        }
        if (combined.size <= 1) {
            val keyword = trimmed.split(Regex("\\s+"))
                .filter { it.length > 3 }
                .maxByOrNull { it.length }
            if (!keyword.isNullOrBlank() && !keyword.equals(trimmed, ignoreCase = true)) {
                runCatching { querySearchEndpoint("/api/series/filter", keyword) }
                    .onFailure { if (CloudflareChallengeManager.findCloudflareChallenge(it) != null) throw it }
                    .onSuccess { appendUnique(it) }
            }
        }
        return combined.values.toList()
    }

    data class FenrirMainPageResponse(
        @JsonProperty("data")
        val data: List<Daum> = emptyList(),
    )

    data class Daum(
        @JsonProperty("title")
        val title: String? = null,
        @JsonProperty("slug")
        val slug: String? = null,
        @JsonProperty("cover")
        val cover: String? = null,
    )

    data class ChapterGroup(
        @JsonProperty("slug")
        val slug: String? = null,
        @JsonProperty("index")
        val index: Int? = null,
    )

    data class ChapterInf(
        @JsonProperty("id")
        val id: Long? = null,
        @JsonProperty("uuid")
        val uuid: String? = null,
        @JsonProperty("slug")
        val slug: String? = null,
        @JsonProperty("number")
        val number: Double? = null,
        @JsonProperty("name")
        val name: String? = null,
        @JsonProperty("title")
        val title: String? = null,
        @JsonProperty("updated_at")
        val updatedAt: String? = null,
        @JsonProperty("locked")
        val locked: Locked? = null,
        @JsonProperty("group")
        val group: ChapterGroup? = null,
    )

    data class Locked(
        @JsonProperty("price")
        val price: Int? = 0,
    )

    data class CommentsResponse(
        @JsonProperty("data")
        val data: List<CommentData> = emptyList()
    )

    data class CommentData(
        @JsonProperty("content")
        val content: String? = null,
        @JsonProperty("created_at")
        val createdAt: String? = null,
        @JsonProperty("user")
        val user: CommentUser? = null
    )

    data class CommentUser(
        @JsonProperty("username")
        val username: String? = null,
        @JsonProperty("avatar")
        val avatar: String? = null
    )
}