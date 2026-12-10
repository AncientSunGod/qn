package com.lagradost.quicknovel.providers

import android.net.Uri
import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.quicknovel.ChapterData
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
import org.jsoup.nodes.Element

internal fun buildWuxiaClickMainPageUrl(
    mainUrl: String,
    page: Int,
    mainCategory: String?,
    orderBy: String?,
    tag: String?,
): String {
    val root = mainUrl.trimEnd('/')
    if (mainCategory.isNullOrEmpty() && !tag.isNullOrEmpty()) {
        return "$root/tag/$tag?page=$page&order_by=${orderBy.orEmpty()}"
    }
    if (!mainCategory.isNullOrEmpty() && tag.isNullOrEmpty()) {
        return "$root/category/$mainCategory?page=$page&order_by=${orderBy.orEmpty()}"
    }
    val mappedSort = when (orderBy) {
        "-num_of_chaps" -> "chapters"
        "-rating" -> "rating"
        "-name" -> "name"
        "-created_at" -> "old"
        "created_at" -> "newest"
        null, "" -> "chapters"
        else -> orderBy.removePrefix("-")
    }
    return "$root/browse?page=$page&sort=$mappedSort"
}

object WuxiaClickProvider : MainAPI() {
    override val name = "WuxiaClick"
    override val mainUrl = "https://wuxia.click"
    val secondUrl = "https://wuxiaworld.eu"
    override val iconId = R.drawable.icon_wuxiaclick
    override val iconBackgroundId = R.color.wuxiacliColor
    override val hasReviews = true

    override val hasMainPage = true

    //category/
    override val mainCategories = listOf(
        "All" to "",
        "Mature" to "mature",
        "Psychological" to "psychological",
        "Tragedy" to "tragedy",
        "Mystery" to "mystery",
        "Seinen" to "seinen",
        "Harem" to "harem",
        "Mecha" to "mecha",
        "Xuanhuan" to "xuanhuan",
        "Josei" to "josei",
        "Horror" to "horror",
        "Adult" to "adult",
        "Sci-fi" to "sci-fi",
        "Action" to "action",
        "Smut" to "smut",
        "Drama" to "drama",
        "Yaoi" to "yaoi",
        "School life" to "school life",
        "Comedy" to "comedy",
        "Gender bender" to "gender bender",
        "Adventure" to "adventure",
        "Shounen" to "shounen",
        "Romance" to "romance",
        "Fantasy" to "fantasy",
        "Xianxia" to "xianxia",
        "Martial arts" to "martial arts",
        "Shounen ai" to "shounen ai",
        "Supernatural" to "supernatural",
        "Slice of life" to "slice of life",
        "Ecchi" to "ecchi",
        "Sports" to "sports",
        "Shoujo" to "shoujo",
        "Historical" to "historical",
        "Wuxia" to "wuxia",
        "Yuri" to "yuri",
        "Shoujo ai" to "shoujo ai",
        "Mtl" to "mtl"
    )

    override val orderBys = listOf(
        "Translated chapters" to "-num_of_chaps",
        "Rating" to "-rating",
        "Name" to "-name",
        "Old" to "-created_at",
        "New" to "created_at"
    )

    //tag/
    override val tags = listOf(
        "All" to "",
        "shotacon" to "shotacon",
        "handsome male lead" to "handsome male lead",
        "male protagonist" to "male protagonist",
        "beautiful female lead" to "beautiful female lead",
        "weak to strong" to "weak to strong",
        "transmigration" to "transmigration",
        "calm protagonist" to "calm protagonist",
        "clever protagonist" to "clever protagonist",
        "female protagonist" to "female protagonist",
        "love interest falls in love first" to "love interest falls in love first",
        "hard-working protagonist" to "hard-working protagonist",
        "cultivation" to "cultivation",
        "strong love interests" to "strong love interests",
        "modern day" to "modern day",
        "nobles" to "nobles",
        "schemes and conspiracies" to "schemes and conspiracies",
        "wealthy characters" to "wealthy characters",
        "cunning protagonist" to "cunning protagonist",
        "misunderstandings" to "misunderstandings",
        "royalty" to "royalty",
        "devoted love interests" to "devoted love interests",
        "multiple realms" to "multiple realms",
        "character growth" to "character growth",
        "arrogant characters" to "arrogant characters",
        "determined protagonist" to "determined protagonist",
        "reincarnation" to "reincarnation",
        "past plays a big role" to "past plays a big role",
        "romantic subplot" to "romantic subplot",
        "magic" to "magic",
        "time skip" to "time skip",
        "dragons" to "dragons",
        "adapted to manhua" to "adapted to manhua",
        "demons" to "demons",
        "aristocracy" to "aristocracy",
        "alchemy" to "alchemy",
        "hiding true identity" to "hiding true identity",
        "special abilities" to "special abilities",
        "multiple pov" to "multiple pov",
        "slow romance" to "slow romance",
        "wars" to "wars",
        "gods" to "gods",
        "ruthless protagonist" to "ruthless protagonist",
        "lucky protagonist" to "lucky protagonist",
        "monsters" to "monsters",
        "hiding true abilities" to "hiding true abilities",
        "overpowered protagonist" to "overpowered protagonist",
        "polygamy" to "polygamy",
        "game elements" to "game elements",
        "possessive characters" to "possessive characters",
        "older love interests" to "older love interests",
        "sword and magic" to "sword and magic",
        "doting love interests" to "doting love interests",
        "beast companions" to "beast companions",
        "caring protagonist" to "caring protagonist",
        "death of loved ones" to "death of loved ones",
        "loyal subordinates" to "loyal subordinates",
        "artifacts" to "artifacts",
        "shameless protagonist" to "shameless protagonist",
        "sword wielder" to "sword wielder",
        "revenge" to "revenge",
        "second chance" to "second chance",
        "fantasy world" to "fantasy world",
        "tragic past" to "tragic past",
        "cold love interests" to "cold love interests",
        "immortals" to "immortals",
        "marriage" to "marriage",
        "body tempering" to "body tempering",
        "strength-based social hierarchy" to "strength-based social hierarchy",
        "european ambience" to "european ambience",
        "adapted to manhwa" to "adapted to manhwa",
        "betrayal" to "betrayal",
        "pregnancy" to "pregnancy",
        "genius protagonist" to "genius protagonist",
        "underestimated protagonist" to "underestimated protagonist",
        "first-time interc**rse" to "first-time interc**rse",
        "hidden abilities" to "hidden abilities",
        "kingdoms" to "kingdoms",
        "confident protagonist" to "confident protagonist",
        "protagonist strong from the start" to "protagonist strong from the start",
        "bloodlines" to "bloodlines",
        "power couple" to "power couple",
        "friendship" to "friendship",
        "manipulative characters" to "manipulative characters",
        "strong to stronger" to "strong to stronger",
        "depictions of cruelty" to "depictions of cruelty",
        "charismatic protagonist" to "charismatic protagonist",
        "fast cultivation" to "fast cultivation",
        "unique cultivation technique" to "unique cultivation technique",
        "world travel" to "world travel",
        "academy" to "academy",
        "dense protagonist" to "dense protagonist",
        "elves" to "elves",
        "previous life talent" to "previous life talent",
        "poor to rich" to "poor to rich",
        "alternate world" to "alternate world",
        "cold protagonist" to "cold protagonist",
        "politics" to "politics",
        "pill concocting" to "pill concocting",
        "fast learner" to "fast learner",
        "obsessive love" to "obsessive love",
        "r*pe" to "r*pe",
        "long separations" to "long separations",
        "money grubber" to "money grubber",
        "transported to another world" to "transported to another world",
        "cheats" to "cheats",
        "cautious protagonist" to "cautious protagonist",
        "mature protagonist" to "mature protagonist",
        "familial love" to "familial love",
        "arranged marriage" to "arranged marriage",
        "magical space" to "magical space",
        "comedic undertone" to "comedic undertone",
        "mysterious past" to "mysterious past",
        "male yandere" to "male yandere",
        "mysterious family background" to "mysterious family background",
        "famous protagonist" to "famous protagonist",
        "magic formations" to "magic formations",
        "family conflict" to "family conflict",
        "system administrator" to "system administrator",
        "reincarnated in another world" to "reincarnated in another world",
        "late romance" to "late romance",
        "heavenly tribulation" to "heavenly tribulation",
        "proactive protagonist" to "proactive protagonist",
        "complex family relationships" to "complex family relationships",
        "pets" to "pets",
        "level system" to "level system",
        "enemies become allies" to "enemies become allies",
        "cute children" to "cute children",
        "death" to "death",
        "mythical beasts" to "mythical beasts",
        "enemies become lovers" to "enemies become lovers",
        "soul power" to "soul power",
        "ancient china" to "ancient china",
        "dao comprehension" to "dao comprehension",
        "charming protagonist" to "charming protagonist",
        "acting" to "acting",
        "time travel" to "time travel",
        "multiple reincarnated individuals" to "multiple reincarnated individuals",
        "past trauma" to "past trauma",
        "absent parents" to "absent parents",
        "master-disciple relationship" to "master-disciple relationship",
        "childcare" to "childcare",
        "r*pe victim becomes lover" to "r*pe victim becomes lover",
        "family" to "family",
        "secret organizations" to "secret organizations",
        "phoenixes" to "phoenixes",
        "appearance different from actual age" to "appearance different from actual age",
        "curses" to "curses",
        "age progression" to "age progression",
        "secret identity" to "secret identity",
        "sharp-tongued characters" to "sharp-tongued characters",
        "naive protagonist" to "naive protagonist",
        "knights" to "knights",
        "kingdom building" to "kingdom building",
        "spatial manipulation" to "spatial manipulation",
        "demon lord" to "demon lord",
        "tsundere" to "tsundere",
        "appearance changes" to "appearance changes",
        "cruel characters" to "cruel characters",
        "fantasy creatures" to "fantasy creatures",
        "assassins" to "assassins",
        "popular love interests" to "popular love interests",
        "spirit advisor" to "spirit advisor",
        "time manipulation" to "time manipulation",
        "dark" to "dark",
        "business management" to "business management",
        "heartwarming" to "heartwarming",
        "broken engagement" to "broken engagement",
        "destiny" to "destiny",
        "cooking" to "cooking",
        "religions" to "religions",
        "protagonist with multiple bodies" to "protagonist with multiple bodies",
        "cute protagonist" to "cute protagonist",
        "r-18" to "r-18"
    )

    private fun parseTailwindOrMantineCards(document: org.jsoup.nodes.Document): List<SearchResponse> {
        val mantineCards = document.select("div.mantine-Grid-root > div.mantine-Grid-col > div > a")
        if (mantineCards.isNotEmpty()) {
            return mantineCards.mapNotNull { card ->
                val href = card.attr("href").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val title = card.selectFirst("div.mantine-w2rcte > div")?.text()?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                newSearchResponse(name = title, url = href) {
                    posterUrl = fixUrlNull(card.selectFirst("img")?.attr("src"))
                }
            }
        }

        val seenUrls = HashSet<String>()
        return document.select("div.grid a[href*='/novel/'], a[href^='/novel/']").mapNotNull { card ->
            val href = card.attr("href").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val resolvedHref = fixUrl(href)
            if (!seenUrls.add(resolvedHref)) return@mapNotNull null
            val title = card.selectFirst("h2, h3, .cover-ph-title")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: card.attr("title").trim().takeIf { it.isNotEmpty() }
                ?: card.select("div, span, p")
                    .asSequence()
                    .map { it.ownText().trim() }
                    .firstOrNull { text ->
                        text.length >= 2 &&
                            !text.contains("chapters", ignoreCase = true) &&
                            !text.equals("Ongoing", ignoreCase = true) &&
                            !text.equals("Completed", ignoreCase = true)
                    }
                ?: card.text().trim()
            if (title.isBlank()) return@mapNotNull null
            newSearchResponse(name = title, url = resolvedHref) {
                posterUrl = fixUrlNull(
                    card.selectFirst("img")?.let { img ->
                        img.attr("data-src").ifBlank { img.attr("src") }
                    }
                )
            }
        }
    }

    override suspend fun loadMainPage(
        page: Int,
        mainCategory: String?,
        orderBy: String?,
        tag: String?
    ): HeadMainPageResponse {
        val url = buildWuxiaClickMainPageUrl(
            mainUrl = mainUrl,
            page = page,
            mainCategory = mainCategory,
            orderBy = orderBy,
            tag = tag,
        )
        val document = app.get(url).document
        return HeadMainPageResponse(url, parseTailwindOrMantineCards(document))
    }

    private fun extractChaptersFromDocument(
        document: org.jsoup.nodes.Document,
        infoDiv: Element?,
        url: String,
    ): List<ChapterData> {
        val slug = url.substringBefore("?").substringBefore("#").trimEnd('/').substringAfterLast("/")
        val legacyTotal = infoDiv?.selectFirst("div.mantine-Group-root div.mantine-19n0k2t")?.text()
            ?.substringBefore(" C")?.replace(",", "")?.trim()?.toIntOrNull()
        val textTotal = Regex("""([\d,]+)\s+chapters?\b""", RegexOption.IGNORE_CASE)
            .find(document.text())
            ?.groupValues?.getOrNull(1)
            ?.replace(",", "")
            ?.toIntOrNull()
        val maxLinkChapter = document.select("a[href*='/chapter/']")
            .mapNotNull { link ->
                Regex("""-(\d+)(?:[/?#]|$)""")
                    .find(link.attr("href"))
                    ?.groupValues?.getOrNull(1)
                    ?.toIntOrNull()
            }
            .maxOrNull()

        val totalChapters = listOfNotNull(legacyTotal, textTotal, maxLinkChapter)
            .filter { it > 0 }
            .maxOrNull()
        if (totalChapters != null) {
            return (1..totalChapters).map { chapterNumber ->
                newChapterData("Chapter $chapterNumber", "$mainUrl/chapter/$slug-$chapterNumber")
            }
        }

        return document.select("a[href*='/chapter/']").mapNotNull { link ->
            val href = link.attr("href").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val chName = link.text().trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            newChapterData(chName, href)
        }.distinctBy { it.url }
    }

    override suspend fun load(url: String): LoadResponse {
        val document = app.get(url).document
        val infoDiv =
            document.selectFirst("div.mantine-Container-root > div.mantine-Paper-root.mantine-Card-root > div")
        val title = document.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: infoDiv?.selectFirst("h5")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw Exception("Title not found")
        val chapters = extractChaptersFromDocument(document, infoDiv, url)
        val id = url.substringBefore("?").substringBefore("#").removeSuffix("/").substringAfterLast("/")
        return newStreamResponse(title, fixUrl(url), chapters) {
            this.posterUrl = fixUrlNull(
                infoDiv?.selectFirst("img")?.attr("src")?.takeIf { it.isNotBlank() }
                    ?: document.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
                    ?: document.selectFirst("main img")?.let { it.attr("data-src").ifBlank { it.attr("src") } }
            )
            this.synopsis = document.selectFirst("#synopsis-text")?.let { el ->
                el.select("div.bg-gradient-to-t").remove()
                el.text().trim().takeIf { it.isNotEmpty() }
            } ?: infoDiv?.selectFirst("div.mantine-Spoiler-root > div.mantine-Spoiler-content > div > div.mantine-Text-root")
                ?.text()?.trim() ?: ""

            this.author = document.selectFirst("a[href^='/author/']")?.text()?.trim()
                ?: infoDiv?.selectFirst("div.mantine-lqk3v2 > div")?.text()?.substringAfterLast("By ")?.trim()
                ?: ""

            val statusText = infoDiv?.selectFirst("div.mantine-Group-root.mantine-1uxmzbt > div.mantine-1huvzos")?.text()
                ?: document.select("span, div")
                    .asSequence()
                    .map { it.ownText().trim() }
                    .firstOrNull {
                        it.equals("Ongoing", ignoreCase = true) ||
                            it.equals("Completed", ignoreCase = true) ||
                            it.equals("Hiatus", ignoreCase = true)
                    }
            setStatus(statusText)

            val mantineTags = infoDiv?.select("div.mantine-Spoiler-root > div.mantine-Spoiler-content > div > div.mantine-Group-root > div")
                ?.mapNotNull { it.text().trim().takeIf { text -> text.isNotEmpty() } }
                .orEmpty()
            this.tags = if (mantineTags.isNotEmpty()) {
                mantineTags
            } else {
                document.select("a[href^='/category/'], a[href^='/tag/']")
                    .mapNotNull { it.text().trim().takeIf { text -> text.isNotEmpty() } }
                    .distinct()
            }
            reviewData = id
            related = runCatching { getRelated(id) }.getOrDefault(emptyList())
        }
    }

    suspend fun getRelated(id: String): List<SearchResponse> {
        val url = "$secondUrl/api/novels/$id/recommendations/"
        val response = app.get(url).parsed<RelatedResponse>()
        return response.results.map { item ->
            val title = item.name
            val slug = item.slug

            val href = "$mainUrl/novel/$slug"

            newSearchResponse(
                name = title,
                url = href
            ) {
                posterUrl = fixUrlNull(item.image)
            }
        }
    }

    override suspend fun loadReviews(url: String, page: Int, data: String?): List<UserReview> {
        val id = data ?: return emptyList()
        val realUrl = "$secondUrl/api/review/?novel_id=$id&page=$page&itemsPerPage=10"
        val res = app.get(realUrl).parsedSafe<WuxiaWorldReviewResponse>()

        return res?.results?.mapNotNull { item ->
            val reviewTxt = item.description ?: return@mapNotNull null
            val cleanDate = item.createdAt?.replace("T", " ")

            newReview(reviewTxt) {
                containsSpoilers = item.spoiler == true
                username = item.ownerUser?.user?.username
                date = cleanDate
                avatarUrl = item.ownerUser?.imageUrl
                score = Score.from5(item.totalScore)
            }
        } ?: emptyList()
    }

    override suspend fun loadHtml(url: String): String {
        val document = app.get(url).document
        val contentEl = document.selectFirst(
            "#chapter-content, div.reader-text, #__next .mantine-Container-root .mantine-Paper-root > div:nth-child(4) > div"
        ) ?: return ""
        contentEl.select("script, style, button, .ads, [class*='ad-']").remove()
        return contentEl.html()
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
        val url = "$mainUrl/search?q=$encoded"
        val document = app.get(url).document
        val results = parseTailwindOrMantineCards(document)
        if (results.isNotEmpty()) return results
        val legacyDoc = app.get("$mainUrl/search/${Uri.encode(trimmed)}").document
        return parseTailwindOrMantineCards(legacyDoc)
    }

    data class RelatedResponse(
        @JsonProperty("results")
        val results: List<Related>
    )

    data class Related(
        @JsonProperty("name")
        val name: String,
        @JsonProperty("image")
        val image: String?,
        @JsonProperty("slug")
        val slug: String
    )

    data class WuxiaWorldReviewResponse(
        @JsonProperty("results") val results: List<WuxiaWorldReviewItem>? = null,
        @JsonProperty("count") val count: Int? = null
    )

    data class WuxiaWorldReviewItem(
        @JsonProperty("description") val description: String? = null,
        @JsonProperty("total_score") val totalScore: Int? = null,
        @JsonProperty("created_at") val createdAt: String? = null,
        @JsonProperty("owner_user") val ownerUser: WuxiaWorldOwner? = null,
        @JsonProperty("spoiler") val spoiler: Boolean? = null
    )

    data class WuxiaWorldOwner(
        @JsonProperty("user") val user: WuxiaWorldUserDetail? = null,
        @JsonProperty("imageUrl") val imageUrl: String? = null
    )

    data class WuxiaWorldUserDetail(
        @JsonProperty("username") val username: String? = null
    )
}