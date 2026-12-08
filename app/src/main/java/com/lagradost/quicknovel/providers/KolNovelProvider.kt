package com.lagradost.quicknovel.providers

import com.lagradost.quicknovel.*
import java.util.*

object KolNovelProvider : MainAPI() {
    override val name = "KolNovel"
    override val mainUrl = "https://kolnovel.com"
    override val iconId = R.drawable.icon_kolnovel

    override val hasMainPage = true
    override val iconBackgroundId = R.color.kolNovelColor
    override val lang = "ar"

    override val tags = listOf(
        "أكشن" to "action",
        "أصلية" to "original",
        "إثارة" to "excitement",
        "إنتقال الى عالم أخر" to "isekai",
        "إيتشي" to "etchi",
        "بوليسي" to "policy",
        "تقمص شخصيات" to "rpg",
        "جريمة" to "crime",
        "سحر" to "magic",
        "سينن" to "senen",
        "شونين" to "shonen",
        "صيني" to "chinese",
        "غموض" to "mysteries",
        "قوى خارقة" to "superpower",
        "كوري" to "korean",
        "كوميدى" to "comedy",
        "ما بعد الكارثة" to "after-the-disaster",
        "مغامرة" to "adventure",
        "ميكا" to "mechanical",
        "ناض" to "%d9%86%d8%a7%d8%b6",
        "ناضج" to "mature",
        "ياباني" to "japanese",
        "دراما" to "drama",
        "خيالي" to "fantasy",
        "حريم" to "harem",
        "جوسى" to "josei",
        "فنون القتال" to "martial-arts",
        "تاريخي" to "historical",
        "رعب" to "horror",
        "نفسي" to "psychological",
        "رومانسي" to "romantic",
        "حياة مدرسية" to "school-life",
        "الخيال العلمي" to "sci-fi",
        "شريحة من الحياة" to "slice-of-life",
        "خارقة للطبيعة" to "supernatural",
        "مأساوي" to "tragedy",
        "Wuxia" to "wuxia",
        "Xianxia" to "xianxia",
        "Xuanhuan" to "xuanhuan",
    )

    override val orderBys: List<Pair<String, String>>
        get() = listOf(
            "إفتراضي" to "",
            "A-Z" to "title",
            "Z-A" to "titlereverse",
            "أخر التحديثات" to "update",
            "أخر الإضافات" to "latest",
            "رائج" to "popular",
        )


    override val mainCategories: List<Pair<String, String>>
        get() = listOf(
            "الكل" to "",
            "Ongoing" to "ongoing",
            "Hiatus" to "hiatus",
            "Completed" to "completed",
        )

    private fun parseCardList(document: org.jsoup.nodes.Document): List<SearchResponse> {
        val modernCards = document.select("article.kol-series-archive__item")
        if (modernCards.isNotEmpty()) {
            return modernCards.mapNotNull { card ->
                val link = card.selectFirst("h3[itemprop=headline] a, a.kol-series-archive__cover")
                    ?: return@mapNotNull null
                val cUrl = fixUrlNull(link.attr("href")) ?: return@mapNotNull null
                val name = card.selectFirst("h3[itemprop=headline] a")?.text()?.trim()?.takeIf { it.isNotBlank() }
                    ?: link.attr("title").trim().takeIf { it.isNotBlank() }
                    ?: link.text().trim()
                if (name.isBlank()) return@mapNotNull null
                val img = card.selectFirst("a.kol-series-archive__cover img, img")
                val poster = fixUrlNull(
                    img?.attr("data-src")?.takeIf { it.isNotBlank() }
                        ?: img?.attr("src")
                )
                newSearchResponse(name = name, url = cUrl) {
                    posterUrl = poster
                }
            }
        }

        // Legacy fallback layout
        return document.select("div.listupd > article.maindet > div.inmain").mapNotNull { h ->
            val imageHeader = h.selectFirst("a.tip")
            val cUrl = fixUrlNull(imageHeader?.attr("href")) ?: return@mapNotNull null
            val name = imageHeader?.attr("title")?.trim().orEmpty()
                .ifBlank { imageHeader?.text()?.trim().orEmpty() }
            if (name.isBlank()) return@mapNotNull null
            newSearchResponse(name = name, url = cUrl) {
                posterUrl = fixUrlNull(imageHeader?.selectFirst("img")?.attr("src"))
            }
        }
    }

    override suspend fun loadMainPage(
        page: Int,
        mainCategory: String?,
        orderBy: String?,
        tag: String?,
    ): HeadMainPageResponse {
        val url = "$mainUrl/series/?page=$page${if (tag.isNullOrBlank()) "" else "&genre%5B%5D=$tag"}${if (mainCategory.isNullOrBlank()) "" else "&status=$mainCategory"}${if (orderBy.isNullOrBlank()) "" else "&order=$orderBy"}"
        val document = app.get(url).document
        return HeadMainPageResponse(url, parseCardList(document))
    }

    override suspend fun loadHtml(url: String): String? {
        val document = app.get(url).document
        val content = document.selectFirst("div#kol_content, div.epcontent, div.entry-content")
            ?: return null
        return content.html()
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val document = app.get("$mainUrl/?s=$encoded").document
        return parseCardList(document)
    }

    private fun extractChaptersFromDocument(document: org.jsoup.nodes.Document): List<ChapterData> {
        val modernLinks = document.select("a.kol-series-chapter__link")
        if (modernLinks.isNotEmpty()) {
            return modernLinks.mapNotNull { link ->
                val cUrl = fixUrlNull(link.attr("href")) ?: return@mapNotNull null
                val num = link.selectFirst("span.kol-series-chapter__number")?.text()?.trim().orEmpty()
                val titleCopy = link.selectFirst("span.kol-series-chapter__title-copy")?.text()?.trim().orEmpty()
                val vol = link.selectFirst("span.kol-series-chapter__volume")?.text()?.trim().orEmpty()
                val cName = listOf(vol, num, titleCopy)
                    .filter { it.isNotBlank() }
                    .joinToString(" - ")
                    .ifBlank { link.text().trim() }
                if (cName.isBlank()) return@mapNotNull null
                ChapterData(cName, cUrl, null, null)
            }
        }

        // Legacy fallback layout
        return document.select("li[data-id] > a").mapNotNull { c ->
            val cUrl = fixUrlNull(c.attr("href")) ?: return@mapNotNull null
            val cName = c.select("div.epl-title").text() + ":" + c.select("div.epl-num").text()
            val added = c.select("div.epl-date").text()
            ChapterData(cName, cUrl, added, null)
        }
    }

    override suspend fun load(url: String): LoadResponse {
        val cleanUrl = url.substringBefore("#").trimEnd('/')
        val document = app.get(cleanUrl).document
        val name = document.selectFirst("h1.kol-series-editorial__title, h1.entry-title, h1")
            ?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: throw ErrorLoadingException("Title not found on KolNovel")

        val authors = document.select("p.kol-series-editorial__byline a").text().trim()
            .ifBlank { document.select("div.serl:contains(الكاتب)").text().replace("الكاتب", "").trim() }

        val data = ArrayList<ChapterData>()
        val seenUrls = HashSet<String>()

        fun appendUnique(items: List<ChapterData>) {
            for (ch in items) {
                val normalized = ch.url.substringBefore("#").trimEnd('/')
                if (seenUrls.add(normalized)) {
                    data.add(ch)
                }
            }
        }

        appendUnique(extractChaptersFromDocument(document))

        val maxPage = document.select("a[href*='chapter_page=']").mapNotNull { el ->
            Regex("""chapter_page=(\d+)""").find(el.attr("href"))?.groupValues?.getOrNull(1)?.toIntOrNull()
        }.maxOrNull()?.coerceAtMost(60) ?: 1

        for (pageNum in 2..maxPage) {
            val pageDoc = runCatching {
                app.get("$cleanUrl/?chapter_page=$pageNum#chapters").document
            }.getOrNull() ?: break
            val pageChapters = extractChaptersFromDocument(pageDoc)
            if (pageChapters.isEmpty()) break
            appendUnique(pageChapters)
        }

        // KolNovel lists chapters newest-first on the series page
        data.reverse()

        return newStreamResponse(url = cleanUrl, name = name, data = data) {
            author = authors.takeIf { it.isNotBlank() }
            tags = document.select("div.kol-series-editorial__genres a, div.genxed a")
                .mapNotNull { it.text().trim().takeIf { t -> t.isNotBlank() } }
            posterUrl = fixUrlNull(
                document.selectFirst("img.kol-series-editorial__cover")?.attr("src")?.takeIf { it.isNotBlank() }
                    ?: document.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
                    ?: document.selectFirst("div.sertothumb > img")?.attr("src")
            )
            synopsis = document.selectFirst("div.kol-series-editorial__prose")?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: document.selectFirst("div.entry-content p:first-of-type")?.text()?.trim()
            setStatus(document.selectFirst("div.sertoinfo > div.sertostat > span")?.text()?.lowercase(Locale.getDefault()))
            score = Score.from10(document.selectFirst("div.rating > strong")?.text()?.replace("درجة", ""))
        }
    }
}
