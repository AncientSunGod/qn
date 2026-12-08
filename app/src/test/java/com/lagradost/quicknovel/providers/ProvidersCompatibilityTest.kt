package com.lagradost.quicknovel.providers

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class ProvidersCompatibilityTest {
    @Test
    fun faqWikiNormalizesMirrorUrlsAndExtractsEzsrcImagesAndFiltersSearch() {
        assertEquals(
            "https://faqwiki.us/novel/shadow-slave/",
            normalizeFaqWikiNovelUrl("http://faqwiki.xyz/shadow-slave/"),
        )

        val doc = Jsoup.parse(
            """
            <div class="plt-page-list">
              <div class="plt-page-item">
                <a href="http://faqwiki.xyz/shadow-slave/">Shadow Slave Novel – All Chapters</a>
                <img data-ezsrc="https://cdn.faqwiki.us/ss.jpg?ezimgfmt=ng:webp/ngcb2" src="/fallback.jpg" />
              </div>
              <div class="plt-page-item">
                <a href="/novel/lord-of-mysteries/"><h3>Lord of Mysteries</h3></a>
                <img data-src="/covers/lotm.png" />
              </div>
            </div>
            """.trimIndent()
        )

        val all = parseFaqWikiNovels(doc)
        assertEquals(2, all.size)
        assertEquals("Shadow Slave", all[0].name)
        assertEquals("https://faqwiki.us/novel/shadow-slave/", all[0].url)
        assertEquals("https://cdn.faqwiki.us/ss.jpg", all[0].posterUrl)
        assertEquals("https://faqwiki.us/covers/lotm.png", all[1].posterUrl)

        val filtered = parseFaqWikiNovels(doc, filterQuery = "shadow")
        assertEquals(1, filtered.size)
        assertEquals("Shadow Slave", filtered.single().name)
    }

    @Test
    fun fenrirRendersTipTapJsonAndFindsDynamicSvelteKitPayload() {
        val tipTapDoc = """
            {
              "type": "doc",
              "content": [
                {
                  "type": "heading",
                  "attrs": {"level": 2},
                  "content": [{"type": "text", "text": "Chapter One"}]
                },
                {
                  "type": "paragraph",
                  "content": [
                    {"type": "text", "text": "Hello\u200B "},
                    {"type": "text", "text": "World", "marks": [{"type": "bold"}]}
                  ]
                }
              ]
            }
        """.trimIndent()

        val rendered = renderFenrirTipTapDocToHtml(tipTapDoc)
        assertNotNull(rendered)
        assertEquals("<h2>Chapter One</h2><p>Hello <b>World</b></p>", rendered)

        // Wrap TipTap JSON at a non-hardcoded index inside SvelteKit __data.json nodes
        val svelteJson = org.json.JSONObject()
            .put(
                "nodes",
                org.json.JSONArray()
                    .put(org.json.JSONObject().put("type", "data").put("data", org.json.JSONArray().put("ignored")))
                    .put(
                        org.json.JSONObject().put(
                            "type",
                            "data",
                        ).put(
                            "data",
                            org.json.JSONArray()
                                .put("meta")
                                .put(123)
                                .put(tipTapDoc)
                                .put("trailing"),
                        )
                    )
            )
            .toString()

        assertEquals(rendered, parseFenrirSvelteKitChapterData(svelteJson))

        val apiHtml = parseFenrirApiChapterJson("""{"content":"<p>Clean<script>bad()</script><span aria-hidden='true'>watermark</span></p>","content_format":"html"}""")
        assertEquals("<p>Clean</p>", apiHtml)
    }

    @Test
    fun novelFireParsesArchiveWithoutPostIdAndStripsAntiScraperTags() {
        val novelDoc = Jsoup.parse("<html><body><h1 class=\"novel-title\">Test Novel</h1></body></html>")
        assertNull(extractNovelFirePostId(novelDoc))

        val archiveDoc = Jsoup.parse(
            """
            <ul class="chapter-list">
              <li><a href="/book/test/chapter-1" title="Chapter 1: Start">Ch 1</a></li>
              <li><a href="https://novelfire.net/book/test/chapter-2">Chapter 2</a></li>
            </ul>
            """.trimIndent()
        )
        val chapters = parseNovelFireArchiveChapters(archiveDoc)
        assertEquals(2, chapters.size)
        assertEquals("https://novelfire.net/book/test/chapter-1", chapters[0].url)
        assertEquals("Chapter 1: Start", chapters[0].name)

        val redirectDoc = Jsoup.parse(
            """<html><script>window.location.href = "https:\/\/novelfire.net\/book\/test\/chapter-1?t=1";</script></html>"""
        )
        assertEquals("https://novelfire.net/book/test/chapter-1?t=1", extractNovelFireRedirectUrl(redirectDoc))

        val chapterDoc = Jsoup.parse(
            """
            <span class="chapter-title">Chapter 1</span>
            <div id="content">
              <p>Chapter 1</p>
              <p>Real paragraph.</p>
              <img src="/assets/disable-blocker.jpg" />
              <nfabcdef>Watermark trap</nfabcdef>
            </div>
            """.trimIndent()
        )
        val parsedHtml = parseNovelFireChapterHtml(chapterDoc)
        assertNotNull(parsedHtml)
        assertTrue(parsedHtml!!.contains("Real paragraph."))
        assertFalse(parsedHtml.contains("Watermark trap"))
        assertFalse(parsedHtml.contains("disable-blocker.jpg"))
    }

    @Test
    fun wtrLabDecryptsWithDynamicAndDefaultKeysAndResolvesTokens() {
        assertEquals(7L, extractWtrLabChapterNo(7L, "https://wtr-lab.com/en/serie-1/novel/chapter-99"))
        assertEquals(42L, extractWtrLabChapterNo(0L, "https://wtr-lab.com/en/serie-1/novel/chapter-42?service=web"))

        val dynamicKey = "AbCdEfGhIjKlMnOpQrStUvWxYz012345"
        assertEquals(
            dynamicKey,
            extractWtrLabAesKeyFromSource("""const k = new TextEncoder().encode("$dynamicKey");"""),
        )

        val encoded = Base64.getEncoder().encodeToString("Azure Flame".toByteArray(Charsets.UTF_8))
        assertEquals(
            "He cast Azure Flame immediately.",
            resolveWtrLabPlaceholderTokens("He cast %{raw|$encoded} immediately."),
        )

        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dynamicKey.toByteArray(Charsets.UTF_8), "AES"), GCMParameterSpec(128, iv))
        val sealed = cipher.doFinal("""["First decrypted paragraph","Second decrypted paragraph"]""".toByteArray(Charsets.UTF_8))
        val splitPoint = sealed.size - 16
        val longPart = Base64.getEncoder().encodeToString(sealed.copyOfRange(0, splitPoint))
        val shortPart = Base64.getEncoder().encodeToString(sealed.copyOfRange(splitPoint, sealed.size))
        val ivPart = Base64.getEncoder().encodeToString(iv)

        val decrypted = WtrLabProvider.decryptContent("arr:$ivPart:$shortPart:$longPart", dynamicKey)
        assertEquals(listOf("First decrypted paragraph", "Second decrypted paragraph"), decrypted)
    }

    @Test
    fun wuxiaBoxExtractsSearchIdCorrectly() {
        assertEquals(
            "98765",
            extractWuxiaBoxSearchId("https://www.wuxiabox.com/e/search/result/?searchid=98765"),
        )
        assertNull(extractWuxiaBoxSearchId("https://www.wuxiabox.com/e/search/index.php"))
    }

    @Test
    fun fenrirParsesChapterListAndEnvelopeWithGroupUuid() {
        val rawEnvelope = """
            {
              "data": [
                {
                  "id": 10,
                  "uuid": "abc-123",
                  "number": 1,
                  "slug": "chapter-1",
                  "title": "Awakening",
                  "group": {"slug": "vol-1"},
                  "updated_at": "2026-01-15T12:00:00Z"
                },
                {
                  "id": 11,
                  "uuid": "locked-1",
                  "number": 2,
                  "slug": "chapter-2",
                  "locked": {"price": 50}
                }
              ]
            }
        """.trimIndent()

        val chapters = parseFenrirChaptersJson(rawEnvelope, "https://fenrirealm.com/series/my-novel")
        assertEquals(1, chapters.size)
        assertEquals("Chapter 1 - Awakening", chapters[0].name)
        assertEquals("https://fenrirealm.com/series/my-novel/vol-1/chapter-1~~abc-123", chapters[0].url)
        assertEquals("2026-01-15", chapters[0].dateOfRelease)
    }

    @Test
    fun wtrLabDecryptContentHandlesUnencryptedJsonParagraphArray() {
        val plain = WtrLabProvider.decryptContent("""["First paragraph","Second paragraph"]""")
        assertEquals(listOf("First paragraph", "Second paragraph"), plain)
    }

    @Test
    fun novelArrowParsesSearchCardsAndArchiveTemplate() {
        val searchDoc = Jsoup.parse(
            """
            <div id="search-results">
              <div class="list-novel">
                <div class="row">
                  <h3 class="novel-title"><a href="/book/star-odyssey" title="Star Odyssey">Star Odyssey</a></h3>
                  <img data-src="https://images.novelping.com/novel/star-odyssey.jpg" />
                  <div class="text-info"><a href="/book/star-odyssey/chapter-100">Chapter 100</a></div>
                </div>
              </div>
            </div>
            """.trimIndent()
        )
        val searchResults = parseNovelPingSearchHtml(searchDoc)
        assertEquals(1, searchResults.size)
        assertEquals("Star Odyssey", searchResults[0].name)
        assertEquals("https://novelping.com/book/star-odyssey", searchResults[0].url)
        assertEquals("https://images.novelping.com/novel/star-odyssey.jpg", searchResults[0].posterUrl)
        assertEquals("Chapter 100", searchResults[0].latestChapter)

        val archiveDoc = Jsoup.parse(
            """
            <template>
              <ul>
                <li><a href="/book/star-odyssey/chapter-1">Chapter 1</a></li>
                <li><a href="https://novelping.com/book/star-odyssey/chapter-2" title="Chapter 2">Ch 2</a></li>
              </ul>
            </template>
            """.trimIndent()
        )
        val chapters = parseNovelPingArchiveHtml(archiveDoc)
        assertEquals(2, chapters.size)
        assertEquals("https://novelping.com/book/star-odyssey/chapter-1", chapters[0].url)
        assertEquals("Chapter 2", chapters[1].name)
    }

    @Test
    fun fenrirDecryptsFragmentedV2AesGcmPayloadWithVisitorIdAndTipTapContent() {
        val chapterId = 9876L
        val visitorId = "visitor-vid-99"
        val headerB64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"vid":"$visitorId","cid":$chapterId}""".toByteArray(Charsets.UTF_8))
        val readToken = "$headerB64.sigpart"

        val tipTapPlaintext = """{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"Decrypted fragmented chapter."}]}]}"""
        val contentKey = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$readToken:$visitorId:$chapterId:fr-content-v2".toByteArray(Charsets.UTF_8))
        val iv = ByteArray(12) { (it + 7).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(contentKey, "AES"), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(tipTapPlaintext.toByteArray(Charsets.UTF_8))
        val payloadB64 = Base64.getEncoder().encodeToString(iv + encrypted)

        // Split into 4 fragments and shuffle using Fenrir's exact SHA-256 + xorshift permutation
        val fragCount = 4
        val chunkSize = (payloadB64.length + fragCount - 1) / fragCount
        val originalChunks = payloadB64.chunked(chunkSize)
        assertEquals(fragCount, originalChunks.size)

        val fragDigest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$readToken:$visitorId:$chapterId:fr-frag-v2".toByteArray(Charsets.UTF_8))
        val bb = java.nio.ByteBuffer.wrap(fragDigest, 0, 16).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val state = longArrayOf(
            bb.int.toLong() and 0xFFFFFFFFL,
            bb.int.toLong() and 0xFFFFFFFFL,
            bb.int.toLong() and 0xFFFFFFFFL,
            bb.int.toLong() and 0xFFFFFFFFL,
        )
        fun nextUint(): Long {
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
        val order = IntArray(fragCount) { it }
        for (i in (fragCount - 1) downTo 1) {
            val swapIdx = (nextUint() % (i + 1).toLong()).toInt()
            val tmp = order[i]
            order[i] = order[swapIdx]
            order[swapIdx] = tmp
        }
        val shuffledFragments = Array(fragCount) { "" }
        for (i in 0 until fragCount) {
            shuffledFragments[i] = originalChunks[order[i]]
        }

        val jsonPayload = org.json.JSONObject()
            .put("id", chapterId)
            .put("content_format", "encrypted")
            .put("content_scheme", "fragmented-v2")
            .put("content", org.json.JSONArray(shuffledFragments.toList()))
            .toString()

        val rendered = parseFenrirApiChapterJson(jsonPayload, readToken)
        assertEquals("<p>Decrypted fragmented chapter.</p>", rendered)
    }

    @Test
    fun fenrirParsesDirectJsonArrayChaptersList() {
        val rawArray = """
            [
              {
                "id": 21,
                "uuid": "direct-uuid-1",
                "number": 1,
                "slug": "chapter-1",
                "title": "Direct Array Chapter",
                "updated_at": "2026-02-20T10:00:00Z"
              }
            ]
        """.trimIndent()
        val chapters = parseFenrirChaptersJson(rawArray, "https://fenrirealm.com/series/direct-test")
        assertEquals(1, chapters.size)
        assertEquals("Chapter 1 - Direct Array Chapter", chapters[0].name)
        assertEquals("https://fenrirealm.com/series/direct-test/chapter-1~~direct-uuid-1", chapters[0].url)
    }

    @Test
    fun wtrLabResolvesGlossaryMarkersAndTranslatesOnlySignificantCjkContent() {
        assertEquals(
            "The Jade Emperor greeted Heavenly Dao.",
            resolveWtrLabGlossaryTerms("The ※0⛬ greeted ※1⛬.", listOf("Jade Emperor", "Heavenly Dao")),
        )
        assertTrue(containsSignificantCjk(listOf("第一章 天道酬勤，修行之路漫漫。")))
        assertFalse(containsSignificantCjk(listOf("Chapter 1: Normal English prose without Chinese characters.")))

        var translatorCalls = 0
        val englishResult = kotlinx.coroutines.runBlocking {
            WtrLabProvider.translateRawParagraphsIfNeeded(
                paragraphs = listOf("The ※0⛬ walked forward."),
                glossaryTerms = listOf("Azure Dragon"),
                translator = { list, _, _, _ ->
                    translatorCalls++
                    list
                },
            )
        }
        assertEquals(0, translatorCalls)
        assertEquals(listOf("The Azure Dragon walked forward."), englishResult)

        val cjkResult = kotlinx.coroutines.runBlocking {
            WtrLabProvider.translateRawParagraphsIfNeeded(
                paragraphs = listOf("林风看着远方的山峰，心中默念着※0⛬的口诀。"),
                glossaryTerms = listOf("Azure Dragon"),
                translator = { list, _, _, _ ->
                    translatorCalls++
                    assertEquals(1, list.size)
                    assertTrue(list[0].contains("Azure Dragon"))
                    listOf("Lin Feng looked at the distant mountain and recited Azure Dragon.")
                },
            )
        }
        assertEquals(1, translatorCalls)
        assertEquals(listOf("Lin Feng looked at the distant mountain and recited Azure Dragon."), cjkResult)
    }

    @Test
    fun wtrLabParsesNextDataSeriesPayload() {
        val doc = Jsoup.parse(
            """
            <html><body>
              <script id="__NEXT_DATA__" type="application/json">
                {
                  "props": {
                    "pageProps": {
                      "series": [
                        {
                          "raw_id": 4567,
                          "slug": "shadow-slave",
                          "data": {
                            "title": "Shadow Slave",
                            "image": "/covers/shadow-slave.jpg"
                          }
                        },
                        {
                          "slug": "direct-slug",
                          "url": "/en/serie-999/direct-slug",
                          "title": "Direct Entry",
                          "image": "//cdn.example.com/direct.png"
                        }
                      ]
                    }
                  }
                }
              </script>
            </body></html>
            """.trimIndent()
        )
        val results = parseWtrLabNextDataSeries(doc, "https://wtr-lab.com")
        assertEquals(2, results.size)
        assertEquals("Shadow Slave", results[0].name)
        assertEquals("https://wtr-lab.com/en/serie-4567/shadow-slave", results[0].url)
        assertEquals("https://wtr-lab.com/covers/shadow-slave.jpg", results[0].posterUrl)
        assertEquals("Direct Entry", results[1].name)
        assertEquals("https://wtr-lab.com/en/serie-999/direct-slug", results[1].url)
        assertEquals("https://cdn.example.com/direct.png", results[1].posterUrl)
    }

    @Test
    fun fenrirAvoidsDuplicateGroupSlugPrefix() {
        val rawEnvelope = """
            {
              "data": [
                {
                  "id": 42,
                  "uuid": "dup-guard-1",
                  "number": 3,
                  "slug": "vol-1/chapter-3",
                  "title": "No Double Prefix",
                  "group": {"slug": "vol-1"}
                }
              ]
            }
        """.trimIndent()
        val chapters = parseFenrirChaptersJson(rawEnvelope, "https://fenrirealm.com/series/test-series")
        assertEquals(1, chapters.size)
        assertEquals(
            "https://fenrirealm.com/series/test-series/vol-1/chapter-3~~dup-guard-1",
            chapters[0].url,
        )
    }

    @Test
    fun freeWebNovelChallengeDetectsCloudflareAndAllowsNormalHtml() {
        val helper = object : FreewebnovelAPI() {
            fun verifyChallenge(status: Int, body: String, url: String) =
                checkFreeWebNovelChallenge(status, body, url)
        }
        helper.verifyChallenge(200, "<html><body><div class='txt'>Hello</div></body></html>", "https://freewebnovel.com/novel/test")

        var caught: com.lagradost.quicknovel.network.CloudflareChallengeException? = null
        try {
            helper.verifyChallenge(
                403,
                "<html><title>Just a moment...</title></html>",
                "https://freewebnovel.com/search",
            )
        } catch (e: com.lagradost.quicknovel.network.CloudflareChallengeException) {
            caught = e
        }
        assertNotNull(caught)
        assertEquals("freewebnovel.com", caught!!.host)
    }

    @Test
    fun fenrirHandlesTargetUrlsWithAndWithoutSeriesAndHashFragment() {
        val noSeriesWithHash =
            "https://fenrirealm.com/genius-swordsman-of-the-mage-empire/1~~06973eae-7c27-49d6-b66f-18dd1360664c#qn"
        val withSeries =
            "https://fenrirealm.com/series/became-the-patron-of-villains/1~~057ba9ff-7671-412a-ae90-feb97135df08"

        FenrirRealProvider.run {
            assertEquals("genius-swordsman-of-the-mage-empire", noSeriesWithHash.getSlugFromUrl())
            assertEquals("became-the-patron-of-villains", withSeries.getSlugFromUrl())
        }

        val uuidPattern = Regex("""~~([A-Za-z0-9-]+)$""")
        assertEquals(
            "06973eae-7c27-49d6-b66f-18dd1360664c",
            uuidPattern.find(noSeriesWithHash.substringBefore("?").substringBefore("#").trimEnd('/'))?.groupValues?.getOrNull(1),
        )
        assertEquals(
            "057ba9ff-7671-412a-ae90-feb97135df08",
            uuidPattern.find(withSeries.substringBefore("?").substringBefore("#").trimEnd('/'))?.groupValues?.getOrNull(1),
        )
    }

    @Test
    fun ttsHelperCleanerModeStripsAdsAndPromoClutterWhilePreservingStory() {
        val rawHtml = """
            <div>
              <div class="advertisement">Buy now</div>
              <p>Next Chapter</p>
              <p>If you find any errors, please report them.</p>
              <p>Support us on Patreon!</p>
              <p>The hero drew his blade and stepped into the mist.</p>
            </div>
        """.trimIndent()

        val cleaned = com.lagradost.quicknovel.TTSHelper.preParseHtml(
            text = rawHtml,
            authorNotes = false,
            cleanerMode = true,
        )
        assertTrue(cleaned.contains("The hero drew his blade and stepped into the mist."))
        assertFalse(cleaned.contains("Buy now"))
        assertFalse(cleaned.contains("Next Chapter"))
        assertFalse(cleaned.contains("If you find any errors"))
        assertFalse(cleaned.contains("Support us on Patreon"))

        val uncleaned = com.lagradost.quicknovel.TTSHelper.preParseHtml(
            text = rawHtml,
            authorNotes = false,
            cleanerMode = false,
        )
        assertTrue(uncleaned.contains("The hero drew his blade and stepped into the mist."))
        assertTrue(uncleaned.contains("Buy now"))
        assertTrue(uncleaned.contains("Next Chapter"))
    }
}

