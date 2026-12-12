package com.lagradost.quicknovel

import com.lagradost.quicknovel.compose.KototoroNavDestinations
import com.lagradost.quicknovel.compose.kototoroNavFractionForOffset
import com.lagradost.quicknovel.compose.kototoroNavSelectedSlot
import com.lagradost.quicknovel.compose.kototoroNavSlotIndexForOffset
import com.lagradost.quicknovel.extensions.ExtensionMainAPI
import com.lagradost.quicknovel.extensions.InstalledExtension
import com.lagradost.quicknovel.extensions.resolveExtensionIconUrl
import com.lagradost.quicknovel.mvvm.throwableToMessage
import com.lagradost.quicknovel.network.CloudflareChallengeException
import com.lagradost.quicknovel.providers.FenrirRealProvider
import com.lagradost.quicknovel.providers.NovLoveProvider
import com.lagradost.quicknovel.providers.NovelArrowProvider
import com.lagradost.quicknovel.providers.ReadNovelFullProvider
import com.lagradost.quicknovel.providers.ReadOnlineFreeBookProvider
import com.lagradost.quicknovel.providers.RedditProvider
import com.lagradost.quicknovel.providers.WtrLabProvider
import com.lagradost.quicknovel.ui.settings.SettingCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LatestFixesTest {
    @Test
    fun throwableToMessageFormatsCloudflareAndLnReaderErrorsWithoutStackTrace() {
        val cf = CloudflareChallengeException(
            url = "https://wtr-lab.com/en/novel/123/ch-1",
            host = "wtr-lab.com",
            message = "Cloudflare verification required for wtr-lab.com. Tap 'Open verification' to continue.",
        )
        val wrapped = ErrorLoadingException("Wrapper", cf)

        val directMsg = throwableToMessage(cf)
        val wrappedMsg = throwableToMessage(wrapped)
        assertTrue(directMsg.contains("wtr-lab.com"))
        assertEquals(directMsg, wrappedMsg)
        assertFalse(directMsg.contains("ExtensionMainAPI.kt"))

        val lnError = IllegalStateException(
            "java.lang.IllegalStateException: LNReader extension 'WTR-LAB' failed during parseChapter: HTTP 403 (extension-call.js#95)"
        )
        assertEquals(
            "LNReader extension 'WTR-LAB' failed during parseChapter: HTTP 403",
            throwableToMessage(lnError),
        )

        val timeoutError = java.util.concurrent.TimeoutException()
        assertTrue(throwableToMessage(timeoutError).contains("Connection Timeout"))
    }

    @Test
    fun extensionIconResolutionPrefersLocalCachedIconOverRemoteUrl() {
        val bundle = File.createTempFile("quicknovel-ext-", ".js")
        val localIcon = File.createTempFile("quicknovel-icon-", ".png")
        localIcon.writeBytes(byteArrayOf(1, 2, 3, 4))
        try {
            val remoteOnly = InstalledExtension(
                id = "wtrlab",
                name = "WTR-LAB",
                site = "https://wtr-lab.com",
                version = "1.0.0",
                language = "English",
                url = "https://example.com/wtrlab.js",
                repositoryUrl = "https://example.com/plugins.min.json",
                bundlePath = bundle.absolutePath,
                iconUrl = "https://example.com/wtrlab.png",
                localIconPath = null,
            )
            assertEquals("https://example.com/wtrlab.png", resolveExtensionIconUrl(remoteOnly))

            val withLocal = remoteOnly.copy(localIconPath = localIcon.absolutePath)
            assertEquals("file://${localIcon.absolutePath}", resolveExtensionIconUrl(withLocal))

            val api = ExtensionMainAPI(withLocal)
            assertEquals("file://${localIcon.absolutePath}", api.iconUrl)
            assertEquals(350L, api.rateLimitTime)

            val missingLocal = remoteOnly.copy(localIconPath = localIcon.absolutePath + ".missing")
            assertEquals("https://example.com/wtrlab.png", resolveExtensionIconUrl(missingLocal))
        } finally {
            bundle.delete()
            localIcon.delete()
        }
    }

    @Test
    fun kototoroNavHelpersComputeSlotsAndContinuousDragFractions() {
        assertEquals(4, KototoroNavDestinations.size)
        assertEquals(0, kototoroNavSelectedSlot(R.id.navigation_download))
        assertEquals(1, kototoroNavSelectedSlot(R.id.navigation_search))
        assertEquals(1, kototoroNavSelectedSlot(R.id.navigation_homepage))
        assertEquals(2, kototoroNavSelectedSlot(R.id.navigation_history))
        assertEquals(3, kototoroNavSelectedSlot(R.id.navigation_settings))
        assertEquals(-1, kototoroNavSelectedSlot(null))

        assertEquals(0f, kototoroNavFractionForOffset(-40f, 400f, 4), 0.001f)
        assertEquals(3f, kototoroNavFractionForOffset(999f, 400f, 4), 0.001f)
        assertEquals(1.5f, kototoroNavFractionForOffset(200f, 400f, 4), 0.001f)
        assertEquals(2, kototoroNavSlotIndexForOffset(260f, 400f, 4))
    }

    @Test
    fun settingCategoriesCoverAllUniqueSections() {
        val ids = SettingCategory.entries.map { it.id }
        assertEquals(6, ids.size)
        assertEquals(ids.size, ids.distinct().size)
        SettingCategory.entries.forEach { category ->
            assertEquals(category, SettingCategory.fromId(category.id))
        }
        assertNull(SettingCategory.fromId("unknown_category"))
    }

    @Test
    fun builtInProvidersExposeNonNullLogos() {
        listOf(
            NovelArrowProvider,
            ReadNovelFullProvider,
            ReadOnlineFreeBookProvider,
            RedditProvider,
            NovLoveProvider,
            FenrirRealProvider,
            WtrLabProvider,
        ).forEach { provider ->
            assertNotNull("Expected iconId for ${provider.name}", provider.iconId)
        }
    }
}
