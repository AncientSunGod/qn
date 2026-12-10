package com.lagradost.quicknovel.providers

import android.net.Uri
import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.quicknovel.ErrorLoadingException
import com.lagradost.quicknovel.HeadMainPageResponse
import com.lagradost.quicknovel.LoadResponse
import com.lagradost.quicknovel.MainAPI
import com.lagradost.quicknovel.R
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

object NovelBuddyProvider : MainAPI() {
    override val name = "Novel Buddy"
    override val mainUrl = "https://novelbuddy.me"
    private val apiUrl = "https://api.novelbuddy.me/titles"
    override val iconId = R.drawable.icon_novelbuddy
    override val iconBackgroundId = R.color.novelBuddyColor
    override val lang = "en"
    override val hasMainPage = true
    override val hasReviews = true
    override val usesCloudFlareKiller = true

    /*
    override val mainCategories = listOf(
        "Ongoing" to "ongoing",
        "Completed" to "completed",
        "Hiatus" to "hiatus",
        "Cancelled" to "cancelled"
    )*/
    override val tags = listOf(
        "Action" to "action",
        "ActionAdventure" to "actionadventure",
        "Adult" to "adult",
        "Adventure" to "adventure",
        "Adventurei" to "adventurei",
        "Comedy" to "comedy",
        "Drama" to "drama",
        "Eastern" to "eastern",
        "Easterni" to "easterni",
        "Ecchi" to "ecchi",
        "Ecchi Fantasy" to "ecchi fantasy",
        "Fan-Fiction" to "fan-fiction",
        "Fantasy" to "fantasy",
        "Gam" to "gam",
        "Game" to "game",
        "Games" to "games",
        "Gender Bender" to "gender bender",
        "Harem" to "harem",
        "Historical" to "historical",
        "Horror" to "horror",
        "Isekai" to "isekai",
        "Josei" to "josei",
        "Light Novel" to "light novel",
        "Lolicon" to "lolicon",
        "Magic" to "magic",
        "Martial Arts" to "martial arts",
        "Martial ArtsReincarnation" to "martial artsreincarnation",
        "Mature" to "mature",
        "Mecha" to "mecha",
        "Military" to "military",
        "Modern Life" to "modern life",
        "Movies" to "movies",
        "Mystery" to "mystery",
        "Psychologic" to "psychologic",
        "Psychological" to "psychological",
        "Reincarnatio" to "reincarnatio",
        "Reincarnation" to "reincarnation",
        "Romanc" to "romanc",
        "Romance" to "romance",
        "Romance.Adventure" to "romance.adventure",
        "Romance.Harem" to "romance.harem",
        "Romance.Smut" to "romance.smut",
        "RomanceAction" to "romanceaction",
        "RomanceAdventure" to "romanceadventure",
        "RomanceHarem" to "romanceharem",
        "Romancei" to "romancei",
        "Romancel" to "romancel",
        "Romancem" to "romancem",
        "School Life" to "school life",
        "Sci-fi" to "sci-fi",
        "Seinen" to "seinen",
        "Seinen Wuxia" to "seinen wuxia",
        "Shoujo" to "shoujo",
        "Shoujo Ai" to "shoujo ai",
        "Shounen" to "shounen",
        "Shounen Ai" to "shounen ai",
        "Slice of Lif" to "slice of lif",
        "Slice Of Life" to "slice of life",
        "Slice of Lifel" to "slice of lifel",
        "Smut" to "smut",
        "Sports" to "sports",
        "Superna" to "superna",
        "Supernatural" to "supernatural",
        "System" to "system",
        "Thriller" to "thriller",
        "Tragedy" to "tragedy",
        "Urban" to "urban",
        "Urban Life" to "urban life",
        "Wuxia" to "wuxia",
        "Xianxia" to "xianxia",
        "Xuanhuan" to "xuanhuan",
        "Yaoi" to "yaoi",
        "Yuri" to "yuri"
    )

    override val orderBys = listOf(
        "Default Order" to "",
        "Latest Updated" to "latest",
        "Most Popular" to "popular",
        "Highest Rating" to "rating",
        "Most Viewed" to "views",
        "Most Chapters" to "chapters",
    )

    override suspend fun loadMainPage(
        page: Int,
        mainCategory: String?,
        orderBy: String?,
        tag: String?
    ): HeadMainPageResponse {
        val params = mutableListOf<Pair<String, String>>()
        if (!tag.isNullOrBlank()) params.add("genres" to tag)
        if (!mainCategory.isNullOrBlank()) params.add("status" to mainCategory)
        if (!orderBy.isNullOrBlank()) params.add("sort" to orderBy)

        val queryPath = params.joinToString("") { "${it.first}=${it.second}&" }
        val url = "$apiUrl/search?${queryPath}page=$page&limit=24"
        val response = app.get(url).parsed<Root>()
        val items = response.data?.items.orEmpty()
        return HeadMainPageResponse(
            url,
            items.mapNotNull { element ->
                val title = element.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val rawHref = element.url?.trim()?.takeIf { it.isNotEmpty() }
                    ?: element.slug?.trim()?.takeIf { it.isNotEmpty() }?.let { "/$it" }
                    ?: return@mapNotNull null
                val href = fixUrl(rawHref)
                newSearchResponse(title, href) {
                    posterUrl = fixUrlNull(element.cover)
                }
            })
    }

    override suspend fun load(url: String): LoadResponse {
        val cleanUrl = fixUrl(url.replaceFirst("y.com", "y.me"))
        val document = app.get(cleanUrl).document

        val jsonData = document.selectFirst("script#__NEXT_DATA__")?.data()
        val nextData = jsonData?.let { runCatching { parseJson<NextData>(it) }.getOrNull() }
        val initialManga = nextData?.props?.pageProps?.initialManga

        val bookId = initialManga?.id?.takeIf { it.isNotBlank() }
        val title = initialManga?.name?.takeIf { it.isNotBlank() }
            ?: document.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: document.selectFirst("meta[property=og:title]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw ErrorLoadingException("Could not load novel metadata from $cleanUrl")

        val apiDoc = bookId?.let { id ->
            runCatching { app.get("$apiUrl/$id/chapters").parsed<ChaptersApiResponse>() }.getOrNull()
        }
        val chapters = apiDoc?.data?.chapters.orEmpty().mapNotNull { li ->
            val chName = li.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val rawChUrl = li.url?.trim()?.takeIf { it.isNotEmpty() }
                ?: li.slug?.trim()?.takeIf { it.isNotEmpty() }?.let { "${cleanUrl.trimEnd('/')}/$it" }
                ?: return@mapNotNull null
            newChapterData(chName, fixUrl(rawChUrl))
        }.reversed().ifEmpty {
            document.select("a[href*='/chapter']").mapNotNull { link ->
                val chHref = link.attr("href").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val chName = link.text().trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                newChapterData(chName, fixUrl(chHref))
            }.distinctBy { it.url }
        }

        return newStreamResponse(title, cleanUrl, chapters) {
            this.posterUrl = fixUrlNull(
                initialManga?.cover?.takeIf { it.isNotBlank() }
                    ?: document.selectFirst("meta[property=og:image]")?.attr("content")
            )
            this.synopsis = initialManga?.summary?.takeIf { it.isNotBlank() }
                ?: document.selectFirst("meta[property=og:description]")?.attr("content")
            this.author = initialManga?.authors.orEmpty()
                .mapNotNull { it.name?.trim()?.takeIf { n -> n.isNotEmpty() } }
                .joinToString(", ")
                .ifBlank { null }
            this.tags = initialManga?.genres.orEmpty()
                .mapNotNull { it.name?.trim()?.takeIf { g -> g.isNotEmpty() } }
                .ifEmpty { null }
            setStatus(initialManga?.status)
            reviewData = bookId
        }
    }

    //https://api.novelbuddy.com/comments/title/WAY3xDyr?page=1&limit=10&sort=newest&skip_reactions=1
    override suspend fun loadReviews(url: String, page: Int, data: String?): List<UserReview> {
        val id = data ?: return emptyList()
        val realUrl = "${
            apiUrl.replace(
                "/titles",
                ""
            )
        }/comments/title/$id?page=$page&limit=10&sort=newest&skip_reactions=1"
        val res = app.get(realUrl).parsedSafe<CommentResponse>()
        val data = res?.data ?: return emptyList()
        return data.items?.mapNotNull { item ->
            val reviewTxt = item.content ?: return@mapNotNull null

            newReview(reviewTxt) {
                username = item.user?.name ?: "Guest"
                date = item.createdAt?.replace("T", " ")
                avatarUrl = item.user?.avatar
            }
        } ?: emptyList()
    }

    override suspend fun loadHtml(url: String): String? {
        val document = app.get(url).document
        val content = document.selectFirst("div.novel-tts-content") ?: return null
        content.select(".ads, .hidden, script").remove()
        return content.html()
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val url = "$apiUrl/search?page=1&limit=12&q=${Uri.encode(query)}"
        val document = app.get(url).parsed<Root>()

        return document.data?.items.orEmpty().mapNotNull { element ->
            val title = element.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val rawHref = element.url?.trim()?.takeIf { it.isNotEmpty() }
                ?: element.slug?.trim()?.takeIf { it.isNotEmpty() }?.let { "/$it" }
                ?: return@mapNotNull null
            newSearchResponse(title, fixUrl(rawHref)) {
                posterUrl = fixUrlNull(element.cover)
            }
        }
    }

    data class NextData(
        @JsonProperty("props") val props: NextProps? = null
    )

    data class NextProps(
        @JsonProperty("pageProps") val pageProps: NextPageProps? = null
    )

    data class NextPageProps(
        @JsonProperty("initialManga") val initialManga: InitialManga? = null
    )

    data class InitialManga(
        @JsonProperty("id") val id: String? = null,
        @JsonProperty("name") val name: String? = null,
        @JsonProperty("cover") val cover: String? = null,
        @JsonProperty("summary") val summary: String? = null,
        @JsonProperty("status") val status: String? = null,
        @JsonProperty("authors") val authors: List<Author>? = null,
        @JsonProperty("genres") val genres: List<Genre>? = null
    )

    data class Author(
        @JsonProperty("name") val name: String? = null
    )

    data class Genre(
        @JsonProperty("name") val name: String? = null
    )

    data class Root(
        @JsonProperty("data") val data: Data? = null,
    )

    data class Data(
        @JsonProperty("items") val items: List<Item>? = null,
    )

    data class Item(
        @JsonProperty("id") val id: String? = null,
        @JsonProperty("url") val url: String? = null,
        @JsonProperty("name") val name: String? = null,
        @JsonProperty("slug") val slug: String? = null,
        @JsonProperty("cover") val cover: String? = null,
        @JsonProperty("status") val status: String? = null,
        @JsonProperty("rating") val rating: Double? = null,
    )


    data class ChaptersApiResponse(
        @JsonProperty("success") val success: Boolean? = null,
        @JsonProperty("data") val data: ChaptersData? = null,
        @JsonProperty("message") val message: String? = null,
    )

    data class ChaptersData(
        @JsonProperty("chapters") val chapters: List<Chapter>? = null,
    )

    data class Chapter(
        @JsonProperty("id") val id: String? = null,
        @JsonProperty("url") val url: String? = null,
        @JsonProperty("name") val name: String? = null,
        @JsonProperty("slug") val slug: String? = null,
        @JsonProperty("updated_at") val updatedAt: String? = null,
        @JsonProperty("cv") val cv: Long? = null,
    )

    data class CommentResponse(
        @JsonProperty("success") val success: Boolean? = null,
        @JsonProperty("data") val data: CommentData? = null
    )

    data class CommentData(
        @JsonProperty("items") val items: List<CommentItem>? = null,
        @JsonProperty("next_cursor") val nextCursor: String? = null,
        @JsonProperty("has_more") val hasMore: Boolean? = null
    )

    data class CommentItem(
        @JsonProperty("content") val content: String? = null,
        @JsonProperty("user") val user: CommentUser? = null,
        @JsonProperty("created_at") val createdAt: String? = null,
    )

    data class CommentUser(
        @JsonProperty("name") val name: String? = null,
        @JsonProperty("avatar") val avatar: String? = null
    )
}