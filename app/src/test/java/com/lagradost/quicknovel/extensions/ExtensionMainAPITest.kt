package com.lagradost.quicknovel.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test
import java.io.File

class ExtensionMainAPITest {
    @Test
    fun loadsAllChapterPagesFromLnReaderPaginationMethod() {
        val bundle = File.createTempFile("quicknovel-pagination-", ".js")
        bundle.writeText("module.exports = {};")
        try {
            val extension = InstalledExtension(
                id = "pagination-test",
                name = "Pagination test",
                site = "https://example.com",
                version = "1",
                language = "English",
                url = "https://example.com/plugin.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(extension, operationOverride = { operation, args ->
                when (operation) {
                    "getImageRequestInit" -> """{"headers":{"referrer":"https://example.com","User-Agent":"QuickNovel test"}}"""
                    "searchNovels" -> """[{"name":"Paged Novel","path":"series","cover":"https://example.com/cover.jpg"}]"""
                    "parseNovel" -> """{"name":"Paged Novel","path":"series","cover":"https://example.com/cover.jpg","rating":4.5,"status":"On Hiatus","totalPages":3,"chapters":[{"name":"Chapter 1","path":"chapter-1"}]}"""
                    "parsePage" -> {
                        assertTrue("LNReader parsePage receives a string page number", args.get(1) is String)
                        when (args.getString(1)) {
                            "2" -> """{"chapters":[{"name":"Chapter 2","path":"chapter-2"}]}"""
                            "3" -> """{"chapters":[{"name":"Chapter 3","path":"chapter-3"}]}"""
                            else -> throw AssertionError("Unexpected chapter page: ${args.getString(1)}")
                        }
                    }
                    else -> null
                }
            })

            val search = kotlinx.coroutines.runBlocking { api.search("paged") }
            assertEquals(1, search?.size)
            assertEquals(
                mapOf("referrer" to "https://example.com", "User-Agent" to "QuickNovel test"),
                search!!.first().posterHeaders,
            )
            val novel = kotlinx.coroutines.runBlocking { api.load(search.first().url) }
                as com.lagradost.quicknovel.StreamResponse
            assertEquals(
                mapOf("referrer" to "https://example.com", "User-Agent" to "QuickNovel test"),
                novel.posterHeaders,
            )
            assertEquals(3, novel.data.size)
            assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3"), novel.data.map { it.name })
            assertEquals(900, novel.rating)
            assertEquals(com.lagradost.quicknovel.ReleaseStatus.Paused, novel.status)
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun loadsPaginationAliasesAndArrayPageResponses() {
        val bundle = File.createTempFile("quicknovel-pagination-alias-", ".js")
        bundle.writeText("module.exports = {};")
        try {
            val extension = InstalledExtension(
                id = "pagination-alias-test",
                name = "Pagination alias test",
                site = "https://example.com",
                version = "1",
                language = "English",
                url = "https://example.com/plugin.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(extension, operationOverride = { operation, args ->
                when (operation) {
                    "searchNovels" -> """[{"name":"Paged Novel","path":"series"}]"""
                    "parseNovel" -> """{"name":"Paged Novel","path":"series","totalPage":2,"chapter_list":[{"name":"Chapter 1","path":"chapter-1"}]}"""
                    "parsePage" -> {
                        assertEquals("2", args.getString(1))
                        """[{"name":"Chapter 2","path":"chapter-2"}]"""
                    }
                    else -> null
                }
            })
            val search = kotlinx.coroutines.runBlocking { api.search("paged") }!!
            val novel = kotlinx.coroutines.runBlocking { api.load(search.first().url) }
                as com.lagradost.quicknovel.StreamResponse
            assertEquals(listOf("Chapter 1", "Chapter 2"), novel.data.map { it.name })
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun runsCurrentChikariThroughSearchDetailsAndChapterReading() {
        val source = javaClass.getResourceAsStream("/lnreader/chikari.js")!!
            .bufferedReader()
            .use { it.readText() }
        val bundle = File.createTempFile("quicknovel-chikari-e2e-", ".js")
        bundle.writeText(source)
        val extension = InstalledExtension(
            id = "chikari-e2e",
            name = "Chikari E2E",
            site = "https://chikari.moe",
            version = "1.0.2",
            language = "en",
            url = "https://example.com/chikari.js",
            repositoryUrl = "https://example.com/plugins.min.json",
            bundlePath = bundle.absolutePath,
        )
        val requestedUrls = mutableListOf<String>()
        try {
            val api = ExtensionMainAPI(extension, testFetchOverride = { url ->
                requestedUrls += url
                when (url) {
                    "https://chikari.moe/api/series?type=novel&sort=popular&q=sample&limit=36&offset=0" ->
                        ExtensionHttpClient.TextResponse(
                            url, 200, "application/json",
                            """{"items":[{"title":"Sample Novel","slug":"sample-novel","cover_url":"https://chikari.moe/cover.jpg"}]}""",
                        )
                    "https://chikari.moe/api/novels/sample-novel" ->
                        ExtensionHttpClient.TextResponse(
                            url, 200, "application/json",
                            """{"title":"Sample Novel","authors":[{"name":"Test Author"}],"genres":[{"name":"Fantasy"}],"description":"A sample.","status":"releasing"}""",
                        )
                    "https://chikari.moe/api/novels/sample-novel/chapters?order=asc&limit=500&offset=0" ->
                        ExtensionHttpClient.TextResponse(
                            url, 200, "application/json",
                            """{"items":[{"title":"Chapter One","number":1,"created_at":"2026-10-01"}]}""",
                        )
                    "https://chikari.moe/api/novels/sample-novel/chapters/1/read" ->
                        ExtensionHttpClient.TextResponse(
                            url, 200, "application/json",
                            """{"body":"First paragraph\nSecond paragraph"}""",
                        )
                    else -> throw AssertionError("Unexpected Chikari request: $url")
                }
            })

            val results = kotlinx.coroutines.runBlocking { api.search("sample") }
            assertEquals(1, results?.size)
            assertEquals("Sample Novel", results!!.first().name)

            val novel = kotlinx.coroutines.runBlocking { api.load(results.first().url) }
                as com.lagradost.quicknovel.StreamResponse
            assertEquals("Sample Novel", novel.name)
            assertEquals(1, novel.data.size)
            assertEquals("Chapter One", novel.data.first().name)

            val chapterHtml = kotlinx.coroutines.runBlocking { api.loadHtml(novel.data.first().url) }
            assertTrue(chapterHtml!!.contains("<p>First paragraph</p>"))
            assertTrue(chapterHtml.contains("<p>Second paragraph</p>"))
            assertTrue(requestedUrls.contains("https://chikari.moe/api/novels/sample-novel"))
            assertTrue(requestedUrls.contains("https://chikari.moe/api/novels/sample-novel/chapters/1/read"))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun appliesInstalledCustomJsAndCssWhenLoadingExtensionChapters() {
        val bundle = File.createTempFile("quicknovel-custom-assets-", ".js")
        val customJs = File.createTempFile("quicknovel-custom-", ".js")
        val customCss = File.createTempFile("quicknovel-custom-", ".css")
        bundle.writeText("module.exports = {};")
        customJs.writeText("loadedCheerio('.promo').remove();")
        customCss.writeText("p { font-size: 1.1em; }")
        try {
            val extension = InstalledExtension(
                id = "custom-assets-test",
                name = "Custom assets test",
                site = "https://example.com",
                version = "1",
                language = "English",
                url = "https://example.com/plugin.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
                customJsPath = customJs.absolutePath,
                customCssPath = customCss.absolutePath,
            )
            val api = ExtensionMainAPI(extension, operationOverride = { operation, _ ->
                when (operation) {
                    "searchNovels" -> """[{"name":"Asset Novel","path":"series"}]"""
                    "parseChapter" -> JSONObject.quote(
                        """<div><p class="promo">Advertisement</p><p>Chapter text</p></div>"""
                    )
                    else -> null
                }
            })

            val results = kotlinx.coroutines.runBlocking { api.search("asset") }
            val html = kotlinx.coroutines.runBlocking { api.loadHtml(results!!.first().url)!! }
            assertTrue(!html.contains("Advertisement"))
            assertTrue(html.contains("Chapter text"))
            assertTrue(html.contains("qn-extension-custom-styles"))
            assertTrue(html.contains("<style>"))
            assertTrue(html.contains("font-size: 1.1em"))

            // APIRepository removes ads by parsing the whole document; EPUB conversion
            // then extracts body HTML. The extension stylesheet must survive both passes.
            val afterAdRemoval = org.jsoup.Jsoup.parse(html).html()
            val epubBody = org.jsoup.Jsoup.parse(afterAdRemoval).selectFirst("body")!!.html()
            val serializedChapterBody = org.jsoup.Jsoup.parse(epubBody).selectFirst("body")!!.html()
            assertTrue(serializedChapterBody.contains("qn-extension-custom-styles"))
            assertTrue(serializedChapterBody.contains("font-size: 1.1em"))
        } finally {
            bundle.delete()
            customJs.delete()
            customCss.delete()
        }
    }

    @Test
    fun mapsLnReaderPickerFiltersIntoQuickNovelMainPageControls() {
        val bundle = File.createTempFile("quicknovel-filters-", ".js")
        bundle.writeText("module.exports = {};")
        try {
            val extension = InstalledExtension(
                id = "filter-test",
                name = "Filter test",
                site = "https://example.com",
                version = "1",
                language = "English",
                url = "https://example.com/plugin.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            var capturedOptions: JSONObject? = null
            val api = ExtensionMainAPI(extension, operationOverride = { operation, args ->
                when (operation) {
                    "getPluginFilters" -> """{
                        "order":["sort","language","genres"],
                        "filters":{
                            "sort":{"label":"Sort by","type":"Picker","value":"popular","options":[
                                {"label":"Popular","value":"popular"},
                                {"label":"Latest","value":"latest"}
                            ]},
                            "language":{"label":"Language","type":"Picker","value":"en","options":[
                                {"label":"English","value":"en"},
                                {"label":"Japanese","value":"ja"}
                            ]},
                            "genres":{"label":"Genres","type":"XCheckbox","value":{"include":[],"exclude":["horror"]},"options":[
                                {"label":"Fantasy","value":"fantasy"}
                            ]}
                        }
                    }"""
                    "popularNovels" -> {
                        capturedOptions = args.getJSONObject(1)
                        "[]"
                    }
                    else -> null
                }
            })

            assertEquals(
                listOf("Popular" to "popular", "Latest" to "latest"),
                api.orderBys,
            )
            assertEquals(
                listOf("English" to "en", "Japanese" to "ja"),
                api.mainCategories,
            )
            assertEquals(
                listOf("All Genres" to "", "Fantasy" to "fantasy"),
                api.tags,
            )

            kotlinx.coroutines.runBlocking {
                api.loadMainPage(1, "ja", "latest", "fantasy")
            }
            val filters = capturedOptions!!.getJSONObject("filters")
            assertEquals("latest", filters.getJSONObject("sort").getString("value"))
            assertEquals("ja", filters.getJSONObject("language").getString("value"))
            val genreValue = filters.getJSONObject("genres").getJSONObject("value")
            assertEquals("fantasy", genreValue.getJSONArray("include").getString(0))
            assertEquals("horror", genreValue.getJSONArray("exclude").getString(0))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun runsRealChikariBundleThroughSearchBrowseNovelAndChapterAdapter() {
        val source = javaClass.getResourceAsStream("/lnreader/chikari.js")!!
            .bufferedReader()
            .use { it.readText() }
        val bundle = File.createTempFile("quicknovel-real-chikari-", ".js")
        bundle.writeText(source)
        try {
            val extension = InstalledExtension(
                id = "chikari",
                name = "Chikari",
                site = "https://chikari.moe",
                version = "1.0.2",
                language = "English",
                url = "https://example.com/chikari.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(
                extension = extension,
                testFetchOverride = { url ->
                    when (url) {
                        "https://chikari.moe/api/series?type=novel&sort=popular&q=sample&limit=36&offset=0" ->
                            ExtensionHttpClient.TextResponse(
                                url, 200, "application/json",
                                """{"items":[{"title":"Sample Novel","slug":"sample-novel","cover_url":"https://chikari.moe/cover.jpg"}]}""",
                            )
                        "https://chikari.moe/api/series?type=novel&sort=trending&genre=fantasy&limit=60&offset=0" ->
                            ExtensionHttpClient.TextResponse(
                                url, 200, "application/json",
                                """{"items":[{"title":"Trending Novel","slug":"trending-novel","cover_url":"https://chikari.moe/trending.jpg"}]}""",
                            )
                        "https://chikari.moe/api/novels/sample-novel" ->
                            ExtensionHttpClient.TextResponse(
                                url, 200, "application/json",
                                """{"title":"Sample Novel","authors":[{"name":"Test Author"}],"genres":[{"name":"Fantasy"}],"description":"A sample novel.","status":"releasing","cover_url":"https://chikari.moe/cover.jpg"}""",
                            )
                        "https://chikari.moe/api/novels/sample-novel/chapters?order=asc&limit=500&offset=0" ->
                            ExtensionHttpClient.TextResponse(
                                url, 200, "application/json",
                                """{"items":[{"title":"Chapter One","number":1,"created_at":"2026-10-01"}]}""",
                            )
                        "https://chikari.moe/api/novels/sample-novel/chapters/1/read" ->
                            ExtensionHttpClient.TextResponse(
                                url, 200, "application/json",
                                """{"body":"First paragraph\nSecond paragraph"}""",
                            )
                        else -> throw AssertionError("Unexpected Chikari adapter request: $url")
                    }
                },
            )

            assertEquals(listOf("Popular" to "popular", "Trending" to "trending", "Top Rated" to "top_rated",
                "Recently Updated" to "updated", "Recently Added" to "added", "Most Bookmarked" to "most_bookmarked"),
                api.orderBys)
            assertTrue(api.tags.any { it.second == "fantasy" })

            val search = kotlinx.coroutines.runBlocking { api.search("sample") }
            assertEquals(1, search?.size)
            val searchItem = search!!.first()
            assertEquals("Sample Novel", searchItem.name)
            assertTrue(searchItem.url.contains("#qn_ext_path=sample-novel"))

            val browse = kotlinx.coroutines.runBlocking {
                api.loadMainPage(1, null, "trending", "fantasy")
            }
            assertEquals("Trending Novel", browse.list.single().name)

            val loaded = kotlinx.coroutines.runBlocking { api.load(searchItem.url) }
                as com.lagradost.quicknovel.StreamResponse
            assertEquals("Sample Novel", loaded.name)
            assertEquals("Test Author", loaded.author)
            assertEquals(1, loaded.data.size)
            assertTrue(loaded.data.first().url.contains("qn_ext_path=api%2Fnovels%2Fsample-novel%2Fchapters%2F1%2Fread"))

            val chapterHtml = kotlinx.coroutines.runBlocking {
                api.loadHtml(loaded.data.first().url)
            }
            assertTrue(chapterHtml.orEmpty().contains("<p>First paragraph</p>"))
            assertTrue(chapterHtml.orEmpty().contains("<p>Second paragraph</p>"))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun routesSearchNovelAndChapterThroughOpaqueLnReaderPaths() {
        val bundle = File.createTempFile("quicknovel-adapter-", ".js")
        bundle.writeText("module.exports = {};")
        try {
            val extension = InstalledExtension(
                id = "chikari",
                name = "Chikari test",
                site = "https://chikari.moe",
                version = "1",
                language = "unknown",
                url = "https://example.com/chikari.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(extension, operationOverride = { operation, args ->
                when (operation) {
                    "searchNovels" -> """[{"name":"Sample Novel","path":"sample-novel","cover":"https://chikari.moe/cover.jpg"}]"""
                    "popularNovels" -> """[{"name":"Popular Novel","path":"popular-novel"}]"""
                    "resolveUrl" -> {
                        val path = args.getString(0)
                        if (args.optBoolean(1)) {
                            org.json.JSONObject.quote("https://chikari.moe/novels/$path")
                        } else {
                            org.json.JSONObject.quote("https://chikari.moe/$path")
                        }
                    }
                    "parseNovel" -> """{"name":"Sample Novel","path":"sample-novel","chapters":[{"name":"Chapter One","path":"api/novels/sample-novel/chapters/1/read"}]}"""
                    "parseChapter" -> org.json.JSONObject.quote("<p>Chapter text</p>")
                    else -> null
                }
            })

            assertEquals("en", api.lang)
            val search = kotlinx.coroutines.runBlocking { api.search("sample") }
            assertNotNull(search)
            assertEquals(1, search!!.size)
            assertEquals("Sample Novel", search[0].name)
            assertTrue(search[0].url.contains("#qn_ext_path=sample-novel"))

            val mainPage = kotlinx.coroutines.runBlocking { api.loadMainPage(1, null, null, null) }
            assertEquals(1, mainPage.list.size)
            assertEquals("Popular Novel", mainPage.list[0].name)

            val novel = kotlinx.coroutines.runBlocking { api.load(search[0].url) }
            assertNotNull(novel)
            assertEquals("Sample Novel", novel!!.name)
            assertEquals(1, novel.data.size)
            val chapterUrl = novel.data[0].url
            assertTrue(chapterUrl.contains("#qn_ext_path=api%2Fnovels%2Fsample-novel%2Fchapters%2F1%2Fread"))

            val html = kotlinx.coroutines.runBlocking { api.loadHtml(chapterUrl) }
            assertEquals("<p>Chapter text</p>", html)
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun searchLoadsMultiplePagesAndStopsAtEmptyPage() {
        val bundle = File.createTempFile("quicknovel-search-pages-", ".js")
        bundle.writeText("module.exports = {};")
        try {
            val extension = InstalledExtension(
                id = "search-pages-test",
                name = "Search pages test",
                site = "https://example.com",
                version = "1",
                language = "English",
                url = "https://example.com/plugin.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val requestedPages = mutableListOf<Int>()
            val api = ExtensionMainAPI(extension, operationOverride = { operation, args ->
                if (operation != "searchNovels") return@ExtensionMainAPI null
                val page = args.getInt(1)
                requestedPages += page
                when (page) {
                    1 -> """[{"name":"First","path":"first"}]"""
                    2 -> """[{"name":"Second","path":"second"}]"""
                    else -> "[]"
                }
            })

            val results = kotlinx.coroutines.runBlocking { api.search("sample") }
            assertEquals(listOf(1, 2, 3), requestedPages)
            assertEquals(listOf("First", "Second"), results!!.map { it.name })
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun disambiguatesImportedProvidersThatCollideWithBuiltInsOrEachOther() {
        fun extension(id: String, name: String) = InstalledExtension(
            id = id,
            name = name,
            site = "https://example.com",
            version = "1",
            language = "English",
            url = "https://example.com/plugin.js",
            repositoryUrl = "https://example.com/plugins.min.json",
            bundlePath = "/tmp/$id.js",
        )
        val names = ExtensionProviderNames.forExtensions(
            extensions = listOf(
                extension("allnovel", "AllNovel"),
                extension("duplicate-a", "Shared Source"),
                extension("duplicate-b", "Shared Source"),
                extension("unique", "Unique Source"),
            ),
            reservedNames = setOf("AllNovel", "Built In"),
        )
        assertEquals("AllNovel (LNReader: allnovel)", names["allnovel"])
        assertEquals("Shared Source (LNReader: duplicate-a)", names["duplicate-a"])
        assertEquals("Shared Source (LNReader: duplicate-b)", names["duplicate-b"])
        assertEquals("Unique Source", names["unique"])
    }

    @Test
    fun mapsNativeScriptLnReaderManifestLanguagesToQuickNovelLanguageCodes() {
        val bundle = File.createTempFile("quicknovel-language-test-", ".js")
        bundle.writeText("module.exports = {};")
        try {
            val cases = mapOf(
                "English" to "en",
                "Multi" to "en",
                "বাংলা" to "bn",
                "\u200eالعربية" to "ar",
                "中文, 汉语, 漢語" to "zh",
                "日本語" to "ja",
                "조선말, 한국어" to "ko",
                "Français" to "fr",
                "Bahasa Indonesia" to "id",
                "Polski" to "pl",
                "Português" to "pt",
                "Русский" to "ru",
                "Español" to "es",
                "ไทย" to "th",
                "Türkçe" to "tr",
                "Українська" to "uk",
                "Tiếng Việt" to "vi",
            )
            cases.forEach { (manifestLanguage, expected) ->
                val extension = InstalledExtension(
                    id = "language-test",
                    name = "Language test",
                    site = "https://example.com",
                    version = "1",
                    language = manifestLanguage,
                    url = "https://example.com/plugin.js",
                    repositoryUrl = "https://example.com/plugins.min.json",
                    bundlePath = bundle.absolutePath,
                )
                assertEquals("Manifest language: $manifestLanguage", expected, ExtensionMainAPI(extension).lang)
            }
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun searchStopsWhenAnExtensionIgnoresPageArgument() {
        val bundle = File.createTempFile("quicknovel-search-repeat-", ".js")
        bundle.writeText("module.exports = {};")
        try {
            val extension = InstalledExtension(
                id = "search-repeat-test",
                name = "Search repeat test",
                site = "https://example.com",
                version = "1",
                language = "English",
                url = "https://example.com/plugin.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            var calls = 0
            val api = ExtensionMainAPI(extension, operationOverride = { operation, _ ->
                if (operation != "searchNovels") return@ExtensionMainAPI null
                calls++
                """[{"name":"Same result","path":"same"}]"""
            })

            val results = kotlinx.coroutines.runBlocking { api.search("sample") }
            assertEquals(2, calls)
            assertEquals(1, results!!.size)
            assertEquals("Same result", results.first().name)
        } finally {
            bundle.delete()
        }
    }


    @Test
    fun runsOfficialNovelFireBundleThroughSearchUsingItsRealExportsAndCheerioSelectors() {
        val source = javaClass.getResourceAsStream("/lnreader/official/novelfire-v3.js")!!
            .bufferedReader()
            .use { it.readText() }
        val bundle = File.createTempFile("quicknovel-official-novelfire-", ".js")
        bundle.writeText(source)
        val extension = InstalledExtension(
            id = "novelfire",
            name = "Novel Fire",
            site = "https://novelfire.net/",
            version = "1.4.5",
            language = "English",
            url = "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.js/src/plugins/english/NovelFire[novelfire].js",
            repositoryUrl = "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json",
            bundlePath = bundle.absolutePath,
        )
        val requestedUrls = mutableListOf<String>()
        val searchHtml = """
            <!doctype html>
            <html><body>
              <div class="novel-list chapters">
                <div class="novel-item">
                  <a href="/series/sample-novel" title="Sample Novel">
                    <h4>Sample Novel</h4>
                  </a>
                  <div class="novel-cover"><img src="/covers/sample.jpg"></div>
                </div>
              </div>
            </body></html>
        """.trimIndent()
        val novelHtml = """
            <!doctype html>
            <html><body>
              <div id="novel-report" report-post_id="12345"></div>
              <div class="novel-title">Sample Novel</div>
              <div class="cover"><img src="/covers/sample.jpg"></div>
              <div class="categories"><div class="property-item"><span>Fantasy</span></div></div>
              <div class="summary"><div class="content"><p>Sample story summary.</p></div></div>
              <div class="author"><div class="property-item"><span>Test Author</span></div></div>
              <div class="header-stats"><span class="ongoing">Ongoing</span></div>
            </body></html>
        """.trimIndent()
        val chapterHtml = """
            <!doctype html>
            <html><body><div id="content"><p>First chapter paragraph.</p></div></body></html>
        """.trimIndent()
        try {
            val api = ExtensionMainAPI(
                extension = extension,
                testFetchOverride = { url ->
                    requestedUrls += url
                    when (url) {
                        "https://novelfire.net/search?keyword=sample&page=1" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", searchHtml)
                        "https://novelfire.net/search?keyword=sample&page=2" ->
                            ExtensionHttpClient.TextResponse(
                                url, 200, "text/html", "<html><body><div class=\"novel-list chapters\"></div></body></html>"
                            )
                        "https://novelfire.net/series/sample-novel" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", novelHtml)
                        "https://novelfire.net/series/sample-novel/chapter-1" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", chapterHtml)
                        else -> if (url.startsWith("https://novelfire.net/ajax/listChapterDataAjax?")) {
                            ExtensionHttpClient.TextResponse(
                                url, 200, "application/json",
                                """{"data":[{"title":"Chapter 1","n_sort":"1"}]}"""
                            )
                        } else {
                            throw AssertionError("Unexpected official Novel Fire request: $url")
                        }
                    }
                },
            )

            val results = kotlinx.coroutines.runBlocking { api.search("sample") }
            assertEquals(1, results?.size)
            val result = results!!.single()
            assertEquals("Sample Novel", result.name)
            assertEquals("Novel Fire", result.apiName)
            assertEquals("https://novelfire.net/covers/sample.jpg", result.posterUrl)
            assertTrue(result.url.startsWith("https://novelfire.net/series/sample-novel#qn_ext_path="))
            assertTrue(requestedUrls.contains("https://novelfire.net/search?keyword=sample&page=1"))
            assertTrue(requestedUrls.contains("https://novelfire.net/search?keyword=sample&page=2"))

            val novel = kotlinx.coroutines.runBlocking { api.load(result.url) }
                as com.lagradost.quicknovel.StreamResponse
            assertEquals("Sample Novel", novel.name)
            assertEquals("Test Author", novel.author)
            assertEquals(1, novel.data.size)
            assertEquals("Chapter 1", novel.data.single().name)
            assertTrue(novel.data.single().url.contains("#qn_ext_path="))

            val chapter = kotlinx.coroutines.runBlocking { api.loadHtml(novel.data.single().url) }
            assertTrue(chapter.orEmpty().contains("First chapter paragraph."))
            assertTrue(requestedUrls.contains("https://novelfire.net/series/sample-novel"))
            assertTrue(requestedUrls.contains("https://novelfire.net/series/sample-novel/chapter-1"))
            assertTrue(requestedUrls.any { it.startsWith("https://novelfire.net/ajax/listChapterDataAjax?") })
        } finally {
            bundle.delete()
        }
    }


    @Test
    fun runsOfficialFaqWikiBundleAndNormalizesIcontainsSelector() {
        val source = javaClass.getResourceAsStream("/lnreader/official/faqwiki-v3.js")!!
            .bufferedReader()
            .use { it.readText() }
        val bundle = File.createTempFile("quicknovel-official-faqwiki-", ".js")
        bundle.writeText(source)
        val extension = InstalledExtension(
            id = "FWK.US",
            name = "Faq Wiki",
            site = "https://faqwiki.xyz",
            version = "4.0.0",
            language = "English",
            url = "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.js/src/plugins/english/faqwikius.js",
            repositoryUrl = "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json",
            bundlePath = bundle.absolutePath,
        )
        val requests = mutableListOf<String>()
        val searchHtml = """
            <html><body>
              <div class="plt-page-item">
                <a href="/sample-novel"><img src="/cover.jpg"></a>
                Sample Novel Novel – All Chapters
              </div>
            </body></html>
        """.trimIndent()
        val novelHtml = """
            <html><body>
              <h1 class="entry-title">Sample Novel Novel – All Chapters</h1>
              <div class="wp-block-image"><img src="/cover.jpg"></div>
              <div id="lcp_instance_0"></div>
              <p>Complete</p>
              <div class="entry-content">
                <p><strong>description:</strong></p>
                <p>A short sample description.</p>
                <p><strong>author(s):</strong> Sample Author</p>
                <p><strong>genre:</strong> Fantasy</p>
              </div>
              <ul class="lcp_catlist">
                <li><a href="/chapter-one">Chapter One</a></li>
                <li><a href="/chapter-two">Chapter Two</a></li>
              </ul>
            </body></html>
        """.trimIndent()
        val chapterHtml = """
            <html><body><div class="entry-content"><p>Sample chapter content.</p></div></body></html>
        """.trimIndent()
        try {
            val api = ExtensionMainAPI(
                extension = extension,
                testFetchOverride = { url ->
                    requests += url
                    when (url) {
                        "https://faqwiki.xyz" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", searchHtml)
                        "https://faqwiki.xyz/sample-novel" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", novelHtml)
                        "https://faqwiki.xyz/chapter-one" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", chapterHtml)
                        "https://faqwiki.xyz/chapter-two" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", chapterHtml)
                        else -> throw AssertionError("Unexpected official Faq Wiki request: $url")
                    }
                },
            )

            val results = kotlinx.coroutines.runBlocking { api.search("Sample") }
            assertEquals(1, results?.size)
            val result = results!!.single()
            val novel = kotlinx.coroutines.runBlocking { api.load(result.url) }
                as com.lagradost.quicknovel.StreamResponse

            assertEquals("Sample Novel", novel.name)
            assertTrue(novel.status != null)
            assertEquals("Sample Author", novel.author)
            assertTrue(novel.synopsis.orEmpty().contains("A short sample description."))
            assertTrue(novel.tags.orEmpty().contains("Fantasy"))
            assertEquals(2, novel.data.size)
            assertEquals("Chapter One", novel.data.first().name)
            assertEquals("Chapter Two", novel.data.last().name)

            val chapter = kotlinx.coroutines.runBlocking { api.loadHtml(novel.data.first().url) }
            assertTrue(chapter.orEmpty().contains("Sample chapter content."))
            assertTrue(requests.contains("https://faqwiki.xyz/sample-novel"))
            assertTrue(requests.contains("https://faqwiki.xyz/chapter-one"))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun throwsErrorLoadingExceptionWhenChapterContainsClientSideDecryptionError() {
        val bundle = File.createTempFile("quicknovel-decrypt-err-", ".js")
        bundle.writeText("module.exports = {};")
        try {
            val extension = InstalledExtension(
                id = "wtrlab-decrypt-err",
                name = "WTR-LAB",
                site = "https://wtr-lab.com/",
                version = "1.2.6",
                language = "English",
                url = "https://example.com/wtrlab.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(extension, operationOverride = { operation, _ ->
                when (operation) {
                    "parseChapter" -> JSONObject.quote(
                        "<h3>25. Chapter Title</h3><p><p>Client-side decryption error:</p>Error: Tag mismatch</p>"
                    )
                    else -> null
                }
            })
            val failure = runCatching {
                kotlinx.coroutines.runBlocking { api.loadHtml("https://wtr-lab.com/en/serie-1/n/chapter-25#qn_ext_path=ch-25") }
            }.exceptionOrNull()
            assertTrue(failure is com.lagradost.quicknovel.ErrorLoadingException)
            assertTrue(failure!!.message.orEmpty().contains("Client-side decryption error:"))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun wrapsJsCloudflareMessageIntoCloudflareChallengeException() {
        val bundle = File.createTempFile("quicknovel-cf-wrap-", ".js")
        bundle.writeText(
            """
            module.exports = {
              popularNovels: function() {
                throw new Error('Blocked by Cloudflare protection. Please open the plugin in WebView.');
              }
            };
            """.trimIndent()
        )
        try {
            val extension = InstalledExtension(
                id = "cf-wrap-test",
                name = "CF Test",
                site = "https://example.com",
                version = "1.0.0",
                language = "English",
                url = "https://example.com/cf.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(extension)
            val failure = runCatching {
                kotlinx.coroutines.runBlocking { api.loadMainPage(1, null, null, null) }
            }.exceptionOrNull()
            assertNotNull(failure)
            val cf = com.lagradost.quicknovel.network.CloudflareChallengeManager.findCloudflareChallenge(failure)
            assertNotNull(cf)
            assertEquals("example.com", cf!!.host)
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun wtrLabBundleLoadsTargetChapterUrlAndApprovesTranslateHost() {
        val source = javaClass.getResourceAsStream("/lnreader/wtrlab.js")!!
            .bufferedReader()
            .use { it.readText() }
        val approved = ExtensionJsRuntime.approvedHostsForBundle("https://wtr-lab.com/", source)
        assertTrue(approved.contains("wtr-lab.com"))
        assertTrue(approved.contains("translate-pa.googleapis.com"))

        val bundle = File.createTempFile("quicknovel-wtrlab-target-", ".js")
        bundle.writeText(source)
        val requestedUrls = mutableListOf<String>()
        try {
            val extension = InstalledExtension(
                id = "WTRLAB",
                name = "WTR-LAB",
                site = "https://wtr-lab.com/",
                version = "1.2.6",
                language = "English",
                url = "https://example.com/wtrlab.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(
                extension = extension,
                testRequestOverride = { url, method, _, body ->
                    requestedUrls += "$method $url"
                    when {
                        url == "https://wtr-lab.com/api/reader/get" -> {
                            assertTrue(body.orEmpty().contains("\"raw_id\":118188"))
                            assertTrue(body.orEmpty().contains("\"chapter_no\":1"))
                            ExtensionHttpClient.TextResponse(
                                url,
                                200,
                                "application/json",
                                """{"success":true,"chapter":{"title":"Chapter 1: Single Arrow"},"data":{"data":{"body":["First translated line.","Second translated line."]}}}""",
                            )
                        }
                        url == "https://wtr-lab.com/api/auth/get-session" ->
                            ExtensionHttpClient.TextResponse(url, 200, "application/json", "{}")
                        else -> throw AssertionError("Unexpected WTR-LAB request: $method $url")
                    }
                },
            )

            val targetUrl =
                "https://wtr-lab.com/en/serie-118188/with-a-single-arrow-i-slayed-the-demonic-beast-my-strength-can-no-longer-be-concealed/chapter-1#qn_ext_path=en%2Fserie-118188%2Fwith-a-single-arrow-i-slayed-the-demonic-beast-my-strength-can-no-longer-be-concealed%2Fchapter-1"
            val html = kotlinx.coroutines.runBlocking { api.loadHtml(targetUrl) }!!
            assertTrue(html.contains("Chapter 1: Single Arrow"))
            assertTrue(html.contains("First translated line."))
            assertTrue(html.contains("Second translated line."))
            assertTrue(requestedUrls.contains("POST https://wtr-lab.com/api/reader/get"))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun fenrirBundleLoadsTargetUrlsWithAndWithoutSeriesSegment() {
        val source = javaClass.getResourceAsStream("/lnreader/fenrirrealm.js")!!
            .bufferedReader()
            .use { it.readText() }
        val bundle = File.createTempFile("quicknovel-fenrir-target-", ".js")
        bundle.writeText(source)
        val requestedUrls = mutableListOf<String>()
        try {
            val extension = InstalledExtension(
                id = "fenrir",
                name = "Fenrir Realm",
                site = "https://fenrirealm.com",
                version = "1.1.5",
                language = "English",
                url = "https://example.com/fenrir.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(
                extension = extension,
                testRequestOverride = { url, method, _, _ ->
                    requestedUrls += "$method $url"
                    when (url) {
                        "https://fenrirealm.com/api/read-token" ->
                            ExtensionHttpClient.TextResponse(url, 200, "application/json", """{"active":true,"token":"tok-123","expires_at":9999999999}""")
                        "https://fenrirealm.com/api/new/v2/chapters/06973eae-7c27-49d6-b66f-18dd1360664c" ->
                            ExtensionHttpClient.TextResponse(
                                url,
                                200,
                                "application/json",
                                """{"id":1,"content_format":"html","content":"<p>Genius Swordsman Chapter 1</p>"}""",
                            )
                        "https://fenrirealm.com/api/new/v2/chapters/057ba9ff-7671-412a-ae90-feb97135df08" ->
                            ExtensionHttpClient.TextResponse(
                                url,
                                200,
                                "application/json",
                                """{"id":2,"content_format":"html","content":"<p>Patron of Villains Chapter 1</p>"}""",
                            )
                        else -> throw AssertionError("Unexpected Fenrir request: $method $url")
                    }
                },
            )

            val html1 = kotlinx.coroutines.runBlocking {
                api.loadHtml("https://fenrirealm.com/genius-swordsman-of-the-mage-empire/1~~06973eae-7c27-49d6-b66f-18dd1360664c#qn")
            }!!
            assertTrue(html1.contains("Genius Swordsman Chapter 1"))

            val html2 = kotlinx.coroutines.runBlocking {
                api.loadHtml("https://fenrirealm.com/series/became-the-patron-of-villains/1~~057ba9ff-7671-412a-ae90-feb97135df08")
            }!!
            assertTrue(html2.contains("Patron of Villains Chapter 1"))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun runtimePropagatesCloudflareChallengeWithoutClassCastExceptionAcrossFetchHelpers() {
        val bundle = File.createTempFile("quicknovel-cf-fetch-", ".js")
        bundle.writeText(
            """
            var fetchLib = require("@libs/fetch");
            module.exports = {
              searchNovels: function() {
                fetchLib.fetchText("https://example.com/search?q=test");
                return [];
              },
              popularNovels: function() {
                fetchLib.fetchApi("https://example.com/popular");
                return [];
              },
              parseChapter: function() {
                fetchLib.fetchFile("https://example.com/ch1");
                return "";
              }
            };
            """.trimIndent()
        )
        try {
            val extension = InstalledExtension(
                id = "cf-fetch-helpers",
                name = "CF Fetch Helpers",
                site = "https://example.com",
                version = "1.0.0",
                language = "English",
                url = "https://example.com/cf-helpers.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(
                extension = extension,
                testRequestOverride = { url, _, _, _ ->
                    throw com.lagradost.quicknovel.network.CloudflareChallengeException(
                        url = url,
                        host = "example.com",
                        message = "Cloudflare challenge required",
                    )
                },
            )

            val searchFailure = runCatching { kotlinx.coroutines.runBlocking { api.search("test") } }.exceptionOrNull()
            val popularFailure = runCatching { kotlinx.coroutines.runBlocking { api.loadMainPage(1, null, null, null) } }.exceptionOrNull()
            val chapterFailure = runCatching { kotlinx.coroutines.runBlocking { api.loadHtml("https://example.com/ch1#qn_ext_path=ch1") } }.exceptionOrNull()

            listOf(searchFailure, popularFailure, chapterFailure).forEach { failure ->
                assertNotNull(failure)
                assertTrue("Expected no ClassCastException, got ${failure!!::class.java}", failure !is ClassCastException)
                val cf = com.lagradost.quicknovel.network.CloudflareChallengeManager.findCloudflareChallenge(failure)
                assertNotNull("Expected CloudflareChallengeException in cause chain of $failure", cf)
                assertEquals("example.com", cf!!.host)
            }
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun providesPluginErrorAndConstantsModulesAndMapsChallengeErrors() {
        val bundle = File.createTempFile("quicknovel-plugin-error-", ".js")
        bundle.writeText(
            """
            var pluginError = require("@libs/pluginError");
            var constants = require("@/types/constants");
            var filters = require("@libs/filterInputs");
            module.exports = {
              searchNovels: function(mode) {
                if (mode === "cf") {
                  throw pluginError.createPluginError(pluginError.PluginError.Cloudflare);
                }
                if (mode === "captcha") {
                  pluginError.assertNoChallenge("<html><title>Just a moment...</title></html>", "https://example.com/", "https://example.com/");
                }
                if (mode === "network") {
                  pluginError.checkResponse({ ok: false, status: 500, url: "https://example.com/" });
                }
                var notFoundErr = null;
                try {
                  pluginError.checkResponse({ ok: false, status: 404, url: "https://example.com/n" }, { notFoundCode: pluginError.PluginError.NovelNotFound });
                } catch (e) {
                  notFoundErr = e;
                }
                return [{
                  name: String(pluginError.isPluginError(notFoundErr)),
                  path: notFoundErr.code,
                  cover: constants.PluginError.Cloudflare,
                  latestChapter: filters.FilterTypes.MultiText,
                  summary: String(pluginError.isChallengeHtml("<title>One moment...</title>", "https://example.com", "https://example.com"))
                }];
              }
            };
            """.trimIndent()
        )
        try {
            val extension = InstalledExtension(
                id = "plugin-error-test",
                name = "PluginError Test",
                site = "https://example.com",
                version = "1.0.0",
                language = "English",
                url = "https://example.com/plugin-error.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
            )
            val api = ExtensionMainAPI(extension)

            val okItems = kotlinx.coroutines.runBlocking { api.search("ok") }!!
            assertEquals(1, okItems.size)
            assertEquals("true", okItems[0].name)

            val cfFailure = runCatching { kotlinx.coroutines.runBlocking { api.search("cf") } }.exceptionOrNull()!!
            assertNotNull(com.lagradost.quicknovel.network.CloudflareChallengeManager.findCloudflareChallenge(cfFailure))

            val captchaFailure = runCatching { kotlinx.coroutines.runBlocking { api.search("captcha") } }.exceptionOrNull()!!
            assertNotNull(com.lagradost.quicknovel.network.CloudflareChallengeManager.findCloudflareChallenge(captchaFailure))

            val networkFailure = runCatching { kotlinx.coroutines.runBlocking { api.search("network") } }.exceptionOrNull()!!
            assertEquals(null, com.lagradost.quicknovel.network.CloudflareChallengeManager.findCloudflareChallenge(networkFailure))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun runsOfficialV3NovelPingBundleWithPluginErrorImportAcrossBrowseSearchLoadAndChapter() {
        val source = javaClass.getResourceAsStream("/lnreader/official/novelping-v3.js")!!
            .bufferedReader()
            .use { it.readText() }
        val bundle = File.createTempFile("quicknovel-official-novelping-v3-", ".js")
        bundle.writeText(source)
        val extension = InstalledExtension(
            id = "novelping",
            name = "Novel Ping",
            site = "https://novelping.com/",
            version = "2.4.0",
            language = "English",
            url = "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.js/src/plugins/english/NovelPing%5Breadnovelfull%5D.js",
            repositoryUrl = "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json",
            bundlePath = bundle.absolutePath,
        )
        val requestedUrls = mutableListOf<String>()
        val listingHtml = """
            <html><body>
              <div class="archive">
                <img src="/covers/ping.jpg" />
                <h3><a href="/novel/ping-novel" title="Ping Novel">Ping Novel</a></h3>
              </div>
            </body></html>
        """.trimIndent()
        val novelHtml = """
            <html><body>
              <div class="books">
                <img src="/covers/ping.jpg" title="Ping Novel" />
              </div>
              <div class="info">
                <div>Author: Ping Author</div>
                <div>Genre: Fantasy, Action</div>
                <div>Status: Ongoing</div>
              </div>
              <div class="desc-text">Ping novel summary text.</div>
              <div id="indexListPage" data-novel-id="555" data-total-chapters="2"></div>
              <span class="disqus" data-disqus-identifier="ping-acode"></span>
            </body></html>
        """.trimIndent()
        val archiveJson = """
            {"success":true,"chapters":[
              {"chapter_name":"Chapter 1","url":"/novel/ping-novel/chapter-1"},
              {"chapter_name":"Chapter 2","url":"/novel/ping-novel/chapter-2"}
            ]}
        """.trimIndent()
        val chapterHtml = """<html><body><div class="txt"><p>Official NovelPing v3 chapter text.</p></div></body></html>"""

        try {
            val api = ExtensionMainAPI(
                extension = extension,
                testRequestOverride = { url, method, _, _ ->
                    requestedUrls += "$method $url"
                    when (url) {
                        "https://novelping.com/sort/popular?page=1" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", listingHtml)
                        "https://novelping.com/search?keyword=ping&page=1" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", listingHtml)
                        "https://novelping.com/search?keyword=ping&page=2" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", "<html><body></body></html>")
                        "https://novelping.com/novel/ping-novel" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", novelHtml)
                        "https://novelping.com/ajax/chapter-option" ->
                            ExtensionHttpClient.TextResponse(url, 200, "application/json", archiveJson)
                        "https://novelping.com/novel/ping-novel/chapter-1" ->
                            ExtensionHttpClient.TextResponse(url, 200, "text/html", chapterHtml)
                        else -> throw AssertionError("Unexpected official NovelPing v3 request: $method $url")
                    }
                },
            )

            assertTrue(api.orderBys.isNotEmpty())
            val popular = kotlinx.coroutines.runBlocking { api.loadMainPage(1, null, null, null) }
            assertEquals("Ping Novel", popular.list.single().name)

            val search = kotlinx.coroutines.runBlocking { api.search("ping") }!!
            assertEquals("Ping Novel", search.single().name)

            val loaded = kotlinx.coroutines.runBlocking { api.load(search.single().url) }
                as com.lagradost.quicknovel.StreamResponse
            assertEquals("Ping Novel", loaded.name)
            assertEquals(2, loaded.data.size)
            assertEquals("Chapter 1", loaded.data.first().name)

            val html = kotlinx.coroutines.runBlocking { api.loadHtml(loaded.data.first().url) }
            assertTrue(html.orEmpty().contains("Official NovelPing v3 chapter text."))
            assertTrue(requestedUrls.contains("POST https://novelping.com/ajax/chapter-option"))
        } finally {
            bundle.delete()
        }
    }

}

