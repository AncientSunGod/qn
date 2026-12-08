package com.lagradost.quicknovel.providers

import com.lagradost.quicknovel.MainAPI
import com.lagradost.quicknovel.fixUrlNull
import com.lagradost.quicknovel.network.utils.CookiesUtils
import com.lagradost.quicknovel.network.utils.CookiesUtils.toCookieString
import org.junit.Assert.assertEquals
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
    }
}
