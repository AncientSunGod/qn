package com.lagradost.quicknovel.providers

import com.lagradost.quicknovel.ErrorLoadingException
import com.lagradost.quicknovel.LoadResponse
import com.lagradost.quicknovel.MainAPI
import com.lagradost.quicknovel.Score
import com.lagradost.quicknovel.SearchResponse
import com.lagradost.quicknovel.USER_AGENT
import com.lagradost.quicknovel.fixUrlNull
import com.lagradost.quicknovel.newChapterData
import com.lagradost.quicknovel.newSearchResponse
import com.lagradost.quicknovel.newStreamResponse
import com.lagradost.quicknovel.setStatus
import com.lagradost.quicknovel.textClean
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/*class ReadNovelFullProvider : AllNovelProvider() { // todo check
    override val mainUrl = "https://readnovelfull.com"
    override val name = "ReadNovelFull"
    override val ajaxUrl = "ajax/chapter-archive"
}*/

object ReadNovelFullProvider : MainAPI() {
    override val mainUrl = "https://readnovelfull.com"
    override val name = "ReadNovelFull"
    override val iconId = com.lagradost.quicknovel.R.drawable.icon_novelfull

    private fun checkChallenge(code: Int, body: String, url: String) {
        if (com.lagradost.quicknovel.network.isCloudflareChallengeResponse(
                statusCode = code,
                cfRay = null,
                server = null,
                cfMitigated = null,
                location = null,
                bodySample = body.take(8192),
            )
        ) {
            throw com.lagradost.quicknovel.network.CloudflareChallengeException(
                url = url,
                host = "readnovelfull.com",
                message = "Cloudflare verification required for readnovelfull.com. Tap 'Open verification' to continue.",
            )
        }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val encoded = java.net.URLEncoder.encode(trimmed, "UTF-8")
        val res = app.get(
            "$mainUrl/novel-list/search?keyword=$encoded",
            headers = mapOf("User-Agent" to USER_AGENT)
        )
        checkChallenge(res.code, res.text, res.url)
        val document = res.document

        val headers = document.select("div.col-novel-main > div.list-novel > div.row")

        return headers.mapNotNull { h ->
            val divs = h.select("> div > div")
            val poster = divs.getOrNull(0)?.selectFirst("> img")?.attr("src")
                ?.replace("t-200x89", "t-300x439")
            val titleHeader = divs.getOrNull(1)?.selectFirst("> h3.novel-title > a")
            val href = titleHeader?.attr("href")?.takeIf { it.isNotBlank() }
            val title = titleHeader?.text()?.takeIf { it.isNotBlank() }
            //val latestChapter = divs.getOrNull(2)?.selectFirst("> a > span")?.text()
            newSearchResponse(
                name = title ?: return@mapNotNull null,
                url = href ?: return@mapNotNull null
            ) {
                posterUrl = fixUrlNull(poster)
            }
        }
    }

    override suspend fun loadHtml(url: String): String? {
        val res = app.get(url)
        checkChallenge(res.code, res.text, res.url)
        val document = res.document
        return document.selectFirst("div#chr-content")
            ?.html().textClean?.replace("[Updated from F r e e w e b n o v e l. c o m]", "")
    }

    override suspend fun load(url: String): LoadResponse {
        val res = app.get(url)
        checkChallenge(res.code, res.text, res.url)
        val document = res.document

        val header = document.selectFirst("div.col-info-desc")
        val bookInfo = header?.selectFirst("> div.info-holder > div.books")
        val title = bookInfo?.selectFirst("> div.desc > h3.title")?.text()
            ?: document.selectFirst("h3.title")?.text()

        val desc = header?.selectFirst("> div.desc")
        val rateInfo = desc?.selectFirst("> div.rate-info")

        val rate = rateInfo?.selectFirst("> div.rate")

        val novelId = rate?.selectFirst("> div#rating")?.attr("data-novel-id")
            ?.takeIf { it.isNotBlank() }

        val infoMetas = desc?.select("> ul.info-meta > li").orEmpty()

        fun getData(valueId: String): Element? {
            for (i in infoMetas) {
                if (i?.selectFirst("> h3")?.text() == valueId) {
                    return i
                }
            }
            return null
        }

        val dataDocument = if (novelId != null) {
            val dataUrl = "$mainUrl/ajax/chapter-archive?novelId=$novelId"
            val archiveRes = app.get(dataUrl)
            checkChallenge(archiveRes.code, archiveRes.text, archiveRes.url)
            archiveRes.document
        } else {
            document
        }
        val items =
            dataDocument.select("div.panel-body > div.row > div > ul.list-chapter > li > a, ul.list-chapter > li > a")
                .mapNotNull {
                    val chTitle = it.selectFirst("> span")?.text()?.takeIf { s -> s.isNotBlank() }
                        ?: it.text().takeIf { s -> s.isNotBlank() }
                        ?: return@mapNotNull null
                    newChapterData(
                        name = chTitle,
                        url = it.attr("href"),
                    )
                }
        return newStreamResponse(
            name = title ?: throw ErrorLoadingException("No name"),
            url = url,
            data = items
        ) {
            author = getData("Author:")?.selectFirst("> a")?.text()
            tags = getData("Genre:")?.select("> a")?.map { it.text() }
            val statusText = getData("Status:")?.selectFirst("> a")?.text()
            setStatus(statusText)
            synopsis = document.selectFirst("div.desc-text")?.text()
            score = Score.from10(rate?.selectFirst("> input")?.attr("value"))
            peopleVoted =
                rateInfo?.select("> div.small > em > strong > span")?.lastOrNull()?.text()?.toIntOrNull()
            posterUrl = bookInfo?.selectFirst("> div.book > img")?.attr("src")
        }
    }
}
