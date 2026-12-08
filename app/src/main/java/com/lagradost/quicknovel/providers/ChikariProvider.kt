package com.lagradost.quicknovel.providers

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.quicknovel.ChapterData
import com.lagradost.quicknovel.HeadMainPageResponse
import com.lagradost.quicknovel.LoadResponse
import com.lagradost.quicknovel.MainAPI
import com.lagradost.quicknovel.R
import com.lagradost.quicknovel.Score
import com.lagradost.quicknovel.SearchResponse
import com.lagradost.quicknovel.UserReview
import com.lagradost.quicknovel.fixUrlNull
import com.lagradost.quicknovel.newChapterData
import com.lagradost.quicknovel.newSearchResponse
import com.lagradost.quicknovel.newStreamResponse
import com.lagradost.quicknovel.setStatus
import java.net.URLEncoder

object ChikariProvider : MainAPI() {
    override val name = "Chikari"
    override val mainUrl = "https://chikari.moe"
    private val apiUrl = "$mainUrl/api"
    private val postersUrl = "https://cdn.chikari.moe/novels"
    override val iconId = R.drawable.icon_chikari
    override val hasMainPage = true
    override val hasReviews = true
    override val lang = "en"

    override suspend fun loadMainPage(
        page: Int,
        mainCategory: String?,
        orderBy: String?,
        tag: String?
    ): HeadMainPageResponse {
        val offset = (page - 1) * 20
        val url = "$apiUrl/series?type=novel&sort=popular&limit=20&offset=$offset"

        val root = app.get(url).parsed<ApiNovelsRoot>()

        val novels = root.items?.map { item ->
            newSearchResponse(
                name = item.title,
                url = "$mainUrl/novels/${item.slug}/"
            ) {
                posterUrl = fixUrlNull(item.coverUrl) ?: "$postersUrl/${item.id}/cover.webp"
            }
        }.orEmpty()

        return HeadMainPageResponse(url, novels)
    }

    override suspend fun load(url: String): LoadResponse {
        val slug = url.substringBefore("?").substringBefore("#").removeSuffix("/").substringAfterLast("/")
        val data = app.get("$apiUrl/novels/$slug").parsed<ApiNovelDetails>()
        val chapters = loadAllChapters(slug)

        return newStreamResponse(data.title, url, chapters) {
            author = data.authors?.mapNotNull { it.name?.takeIf { n -> n.isNotBlank() } }?.joinToString()
            posterUrl = fixUrlNull(data.coverUrl) ?: "$postersUrl/${data.id}/cover.webp"
            synopsis = data.description
            tags = (data.genres?.mapNotNull { it.name } ?: emptyList()) + (data.tags?.mapNotNull { it.name } ?: emptyList())
            setStatus(data.status)
            score = Score.from10(data.rating)
        }
    }

    private suspend fun loadAllChapters(slug: String): List<ChapterData> {
        val limit = 500
        var offset = 0
        val result = ArrayList<ChapterData>()
        val seenNumbers = HashSet<String>()

        while (true) {
            val url = "$apiUrl/novels/$slug/chapters?order=asc&limit=$limit&offset=$offset"
            val response = app.get(url).parsed<ApiChaptersRoot>()
            val items = response.items.orEmpty()
            if (items.isEmpty()) break

            for (ch in items) {
                val numStr = if (ch.number % 1.0 == 0.0) {
                    ch.number.toLong().toString()
                } else {
                    ch.number.toString()
                }
                if (!seenNumbers.add(numStr)) continue
                val displayName = ch.title?.trim()?.takeIf { it.isNotBlank() } ?: "Chapter $numStr"
                result.add(
                    newChapterData(
                        displayName,
                        "$apiUrl/novels/$slug/chapters/$numStr/read"
                    ) {
                        dateOfRelease = ch.createdAt?.substringBefore("T")
                    }
                )
            }

            offset += items.size
            if (items.size < limit || (response.total > 0 && offset >= response.total)) {
                break
            }
        }
        return result
    }

    override suspend fun loadHtml(url: String): String? {
        val res = app.get(url).parsed<ApiChapterItem>().body ?: return null
        return textToHtml(res)
    }

    private fun textToHtml(text: String): String {
        return text.trim().split(Regex("\n\n+"))
            .joinToString(separator = "") { "<p>${it.replace("\n", "<br>")}</p>" }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val root = app.get("$apiUrl/series?type=novel&q=$encoded&limit=36&offset=0").parsed<ApiNovelsRoot>()

        return root.items?.map { item ->
            newSearchResponse(
                name = item.title,
                url = "$mainUrl/novels/${item.slug}/"
            ) {
                posterUrl = fixUrlNull(item.coverUrl) ?: "$postersUrl/${item.id}/cover.webp"
            }
        }.orEmpty()
    }

    override suspend fun loadReviews(url: String, page: Int, data: String?): List<UserReview> {
        val slug = url.substringBefore("?").substringBefore("#").removeSuffix("/").substringAfterLast("/")
        val limit = 20
        val offset = (page - 1) * limit
        val response = app.get("$apiUrl/novels/$slug/comments?limit=$limit&offset=$offset&sort=new")
            .parsed<ApiCommentRoot>()

        return response.comments?.map { comment ->
            UserReview(
                review = comment.body,
                username = comment.author.username,
                date = comment.createdAt,
                avatarUrl = comment.author.avatarUrl
            )
        }.orEmpty()
    }

    data class ApiNovelsRoot(
        @JsonProperty("items") val items: List<ApiSearchItem>?,
        @JsonProperty("total") val total: Int
    )

    data class ApiSearchItem(
        @JsonProperty("id") val id: Int,
        @JsonProperty("slug") val slug: String,
        @JsonProperty("title") val title: String,
        @JsonProperty("type") val type: String?,
        @JsonProperty("status") val status: String?,
        @JsonProperty("cover_url") val coverUrl: String? = null,
    )

    data class ApiNovelDetails(
        @JsonProperty("id") val id: Int,
        @JsonProperty("title") val title: String,
        @JsonProperty("authors") val authors: List<ApiAuthor>?,
        @JsonProperty("description") val description: String?,
        @JsonProperty("status") val status: String?,
        @JsonProperty("genres") val genres: List<ApiGenre>?,
        @JsonProperty("tags") val tags: List<ApiTag>?,
        @JsonProperty("rating") val rating: Float?,
        @JsonProperty("cover_url") val coverUrl: String? = null,
    )

    data class ApiAuthor(@JsonProperty("name") val name: String?)
    data class ApiGenre(@JsonProperty("name") val name: String?)
    data class ApiTag(@JsonProperty("name") val name: String?)

    data class ApiChaptersRoot(
        @JsonProperty("items") val items: List<ApiChapterItem>?,
        @JsonProperty("total") val total: Int
    )

    data class ApiChapterItem(
        @JsonProperty("number") val number: Double,
        @JsonProperty("title") val title: String?,
        @JsonProperty("created_at") val createdAt: String?,
        @JsonProperty("body") val body: String?,
    )

    data class ApiCommentRoot(
        @JsonProperty("comments") val comments: List<ApiComment>?,
        @JsonProperty("total") val total: Int
    )

    data class ApiComment(
        @JsonProperty("id") val id: Int,
        @JsonProperty("author") val author: ApiCommentAuthor,
        @JsonProperty("body") val body: String,
        @JsonProperty("created_at") val createdAt: String
    )

    data class ApiCommentAuthor(
        @JsonProperty("username") val username: String,
        @JsonProperty("avatar_url") val avatarUrl: String?
    )
}
