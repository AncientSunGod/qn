package com.lagradost.quicknovel.providers

import com.lagradost.quicknovel.MainAPI
import com.lagradost.quicknovel.fixUrlNull
import com.lagradost.quicknovel.network.utils.CookiesUtils
import com.lagradost.quicknovel.network.utils.CookiesUtils.toCookieString
import com.lagradost.quicknovel.util.AppUtils.parseJson
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderAndCookieFixesTest {
    @Test
    fun cookiesUtilsParsesAndFormatsCookieHeadersSafely() {
        assertTrue(CookiesUtils.parseCookieMap(null).isEmpty())
        assertTrue(CookiesUtils.parseCookieMap("   ").isEmpty())

        val parsed = CookiesUtils.parseCookieMap("cf_clearance=abc=123; fr_read=tok1; empty=; invalidpair")
        assertEquals(mapOf("cf_clearance" to "abc=123", "fr_read" to "tok1"), parsed)
        assertEquals("cf_clearance=abc=123; fr_read=tok1", parsed.toCookieString())
    }

    @Test
    fun mainApiFixUrlNullRejectsLiteralNullUndefinedAndResolvesRelativeUrls() {
        val dummyApi = object : MainAPI() {
            override val name = "Dummy"
            override val mainUrl = "https://example.org"
        }

        assertNull(dummyApi.fixUrlNull(null))
        assertNull(dummyApi.fixUrlNull("   "))
        assertNull(dummyApi.fixUrlNull("null"))
        assertNull(dummyApi.fixUrlNull("UNDEFINED"))
        assertEquals("https://cdn.example.org/cover.jpg", dummyApi.fixUrlNull(" //cdn.example.org/cover.jpg "))
        assertEquals("https://example.org/novel/test", dummyApi.fixUrlNull("/novel/test"))
        assertEquals("https://example.org/novel/test", dummyApi.fixUrlNull("novel/test"))
    }

    @Test
    fun cloudflareEnabledProvidersAndFreeWebNovelPreserveExpectedConfiguration() {
        assertTrue(SyosetuProvider.usesCloudFlareKiller)
        assertTrue(ReadOnlineFreeBookProvider.usesCloudFlareKiller)
        assertEquals("FreeWebNovel", FreewebnovelProvider.name)
        assertTrue(FreewebnovelProvider.usesCloudFlareKiller)
        assertTrue(FreewebnovelProvider.hasMainPage)
        assertTrue(WtrLabProvider.usesCloudFlareKiller)
        assertTrue(FenrirRealProvider.usesCloudFlareKiller)
        assertTrue(GalaxyNovelsProvider.usesCloudFlareKiller)
        assertTrue(ReadfromnetProvider.usesCloudFlareKiller)
        assertTrue(NovelLightProvider.usesCloudFlareKiller)
        assertTrue(NovelBuddyProvider.usesCloudFlareKiller)
    }

    @Test
    fun wtrLabTurnstileDetectorIgnoresFalseFlagAndFlagsRealChallenges() {
        assertFalse(
            isWtrLabTurnstileChallengePayload(
                statusCode = 200,
                body = """{"success":true,"require_turnstile":false,"data":{"body":["Line 1"]}}""",
            ),
        )
        assertTrue(
            isWtrLabTurnstileChallengePayload(
                statusCode = 200,
                body = """{"success":false,"require_turnstile":true}""",
            ),
        )
        assertTrue(
            isWtrLabTurnstileChallengePayload(
                statusCode = 400,
                body = """{"success":false,"error":"Turnstile verification failed"}""",
            ),
        )
        assertTrue(
            isWtrLabTurnstileChallengePayload(
                statusCode = 403,
                body = "Forbidden",
            ),
        )
        assertFalse(
            isWtrLabTurnstileChallengePayload(
                statusCode = 200,
                body = """<html><head><script src="https://challenges.cloudflare.com/turnstile/v0/api.js"></script></head><body><a href="/cdn-cgi/l/email-protection">Contact</a><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{}}}</script></body></html>""",
            ),
        )
    }

    @Test
    fun wuxiaClickMainPageUsesBrowseEndpointForUnfilteredListings() {
        assertEquals(
            "https://wuxia.click/browse?page=2&sort=chapters",
            buildWuxiaClickMainPageUrl("https://wuxia.click", 2, "", "-num_of_chaps", ""),
        )
        assertEquals(
            "https://wuxia.click/browse?page=1&sort=rating",
            buildWuxiaClickMainPageUrl("https://wuxia.click/", 1, null, "-rating", null),
        )
        assertEquals(
            "https://wuxia.click/category/fantasy?page=3&order_by=-name",
            buildWuxiaClickMainPageUrl("https://wuxia.click", 3, "fantasy", "-name", null),
        )
        assertEquals(
            "https://wuxia.click/tag/system?page=1&order_by=",
            buildWuxiaClickMainPageUrl("https://wuxia.click", 1, null, null, "system"),
        )
    }

    @Test
    fun novelBuddyDtosAndNovelArrowHtmlFallbackParseSafely() {
        val parsedRoot = parseJson<NovelBuddyProvider.Root>(
            """{"data":{"items":[{"name":"Test Novel","slug":"test-novel","cover":null,"rating":null}]}}""",
        )
        val item = parsedRoot.data?.items?.singleOrNull()
        assertEquals("Test Novel", item?.name)
        assertEquals("test-novel", item?.slug)
        assertNull(item?.cover)

        val searchDoc = Jsoup.parse(
            """
            <div class="list-novel">
              <div class="row">
                <h3 class="novel-title"><a href="/book/alpha" title="Alpha Tale">Alpha Tale</a></h3>
                <img data-src="//cdn.novelping.com/alpha.jpg" />
              </div>
            </div>
            """.trimIndent(),
        )
        val results = parseNovelPingSearchHtml(searchDoc, NovelArrowProvider.mainUrl)
        assertEquals(1, results.size)
        assertEquals("Alpha Tale", results[0].name)
        assertEquals("https://novelping.com/book/alpha", results[0].url)
        assertEquals("https://cdn.novelping.com/alpha.jpg", results[0].posterUrl)

        val archiveDoc = Jsoup.parse(
            """<template><ul><li><a href="/book/alpha/chapter-1">Chapter 1</a></li></ul></template>""",
        )
        val chapters = parseNovelPingArchiveHtml(archiveDoc, NovelArrowProvider.mainUrl)
        assertEquals(1, chapters.size)
        assertEquals("Chapter 1", chapters[0].name)
        assertEquals("https://novelping.com/book/alpha/chapter-1", chapters[0].url)
    }

    @Test
    fun normalizeWtrLabImageUrlConvertsS3AndRelativeCoverUrls() {
        assertNull(normalizeWtrLabImageUrl(null))
        assertNull(normalizeWtrLabImageUrl("   "))
        assertNull(normalizeWtrLabImageUrl("null"))

        assertEquals(
            "https://wtr-lab.com/api/v2/img?src=s3%3A%2F%2Fwtrimg%2Fseries%2Fcover.png&w=600",
            normalizeWtrLabImageUrl("s3://wtrimg/series/cover.png"),
        )
        assertEquals(
            "https://img.wtr-lab.com/cdn/cover.avif",
            normalizeWtrLabImageUrl("//img.wtr-lab.com/cdn/cover.avif"),
        )
        assertEquals(
            "https://wtr-lab.com/images/cover.jpg",
            normalizeWtrLabImageUrl("/images/cover.jpg"),
        )
        assertEquals(
            "https://wtr-lab.com/api/v2/img?src=abc&w=344",
            normalizeWtrLabImageUrl("https://wtr-lab.com/api/v2/img?src=abc&w=344"),
        )
    }

    @Test
    fun fenrirSanitizerStripsDecoyWatermarkWithoutDiscardingRealChapter() {
        val rawWithDecoy = """
            <div class="reader-area">
                <div aria-hidden="true"><span>Verifying access...</span></div>
                <p data-fr-attr="watermark">Hidden attribution</p>
                <p>The protagonist stepped into the hall.</p>
                <script>window.__fr_verify = true;</script>
            </div>
        """.trimIndent()
        val sanitized = sanitizeFenrirChapterHtml(rawWithDecoy)
        assertTrue(sanitized != null && sanitized.contains("The protagonist stepped into the hall."))
        assertFalse(sanitized!!.contains("Verifying access"))
        assertFalse(sanitized.contains("Hidden attribution"))
        assertFalse(sanitized.contains("<script"))

        val genuineChallenge = """
            <html><body><div class="cf-turnstile">Just a moment... Confirm you're human</div></body></html>
        """.trimIndent()
        assertNull(sanitizeFenrirChapterHtml(genuineChallenge))
    }
}

