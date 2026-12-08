package com.lagradost.quicknovel.providers

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.quicknovel.HeadMainPageResponse
import com.lagradost.quicknovel.R
import com.lagradost.quicknovel.SearchResponse
import com.lagradost.quicknovel.USER_AGENT
import com.lagradost.quicknovel.fixUrlNull
import com.lagradost.quicknovel.newSearchResponse

object LibReadProvider : LibReadAPI()

open class LibReadAPI : FreewebnovelAPI() {
    override val name = "LibRead"
    override val mainUrl = "https://libread.com"

    //for some reason, now is freewebnovel
    override val secondUrl = "https://freewebnovel.com"
    override val hasMainPage = true

    override val removeHtml = false

    override val iconId = R.drawable.icon_libread

    override val iconBackgroundId = R.color.libread_header_color
    override val rateLimitTime = 1000L
    override val orderBys = listOf(
        "Latest Release" to "latest-release",
        "Latest Novels" to "latest-novel",
        "Completed Novels" to "completed-novel"
    )


    override fun getAcode(url: String): String =
        url.substringAfterLast("/").substringBeforeLast("-")

    override suspend fun loadMainPage(
        page: Int,
        mainCategory: String?,
        orderBy: String?,
        tag: String?
    ): HeadMainPageResponse {
        val url =
            if (tag.isNullOrBlank()) "$mainUrl/sort/${orderBy ?: "latest-release"}/$page" else "$mainUrl/genre/$tag/$page"
        val response = app.get(url)
        checkFreeWebNovelChallenge(response.code, response.text, response.url)
        val document = response.document
        val headers = document.select("div.ul-list1.ul-list1-2.ss-custom > div.li-row")
        val returnValue = headers.mapNotNull { h ->
            val h3 = h.selectFirst("h3.tit > a") ?: return@mapNotNull null
            val title = h3.attr("title").trim().ifBlank { h3.text().trim() }
            if (title.isBlank()) return@mapNotNull null
            val href = h3.attr("href").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            newSearchResponse(
                name = title,
                url = href
            ) {
                posterUrl = fixUrlNull(
                    h.selectFirst("picture source")
                        ?.attr("srcset")
                        ?.split(",")
                        ?.lastOrNull()
                        ?.trim()
                        ?.substringBefore(" ")
                ) ?: fixUrlNull(
                    h.selectFirst("div.pic > a > img, div.pic img")?.let { img ->
                        img.attr("data-src").ifBlank { img.attr("src") }
                    }
                )
                latestChapter = h.select("div.item").getOrNull(2)?.selectFirst("> div > a")?.text()
            }
        }
        return HeadMainPageResponse(url, returnValue)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return emptyList()
        val response = app.post(
            "$mainUrl/search",
            headers = mapOf(
                "referer" to mainUrl,
                "x-requested-with" to "XMLHttpRequest",
                "content-type" to "application/x-www-form-urlencoded",
                "accept" to "*/*",
                "user-agent" to USER_AGENT
            ),
            data = mapOf("searchkey" to trimmedQuery)
        )
        checkFreeWebNovelChallenge(response.code, response.text, response.url)
        val document = response.document

        return document.select("div.li-row").mapNotNull { h ->
            val h3 = h.selectFirst("h3.tit > a") ?: return@mapNotNull null
            val title = h3.attr("title").trim().ifBlank { h3.text().trim() }
            if (title.isBlank()) return@mapNotNull null
            val href = h3.attr("href").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null

            newSearchResponse(
                name = title,
                url = href
            ) {
                posterUrl = fixUrlNull(
                    h.selectFirst("picture source")
                        ?.attr("srcset")
                        ?.split(",")
                        ?.lastOrNull()
                        ?.trim()
                        ?.substringBefore(" ")
                ) ?: fixUrlNull(
                    h.selectFirst("div.pic img")?.let { img ->
                        img.attr("data-src").ifBlank { img.attr("src") }
                    }
                )
                latestChapter = h.select("div.item").getOrNull(2)?.selectFirst("> div > a")?.text()
            }
        }
    }

    data class LibReadCommentsResponse(
        @JsonProperty("data") val data: LibReadCommentData? = null
    )

    data class LibReadCommentData(
        @JsonProperty("is_end") val isEnd: Boolean? = null,
        @JsonProperty("data_list") val dataList: List<LibReadCommentItem>? = null
    )

    data class LibReadCommentItem(
        @JsonProperty("content") val content: String? = null,
        @JsonProperty("created_at") val createdAt: String? = null,
        @JsonProperty("user_info") val userInfo: LibReadUserInfo? = null
    )

    data class LibReadUserInfo(
        @JsonProperty("nickname") val nickname: String? = null,
        @JsonProperty("picture") val picture: String? = null
    )

    data class ChaptersResponse(
        @JsonProperty("html") val html: String
    )
}