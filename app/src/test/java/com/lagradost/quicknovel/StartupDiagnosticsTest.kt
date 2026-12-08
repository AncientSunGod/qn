package com.lagradost.quicknovel

import com.lagradost.cloudstream4.theme.CloudStreamPrimaryColor
import com.lagradost.cloudstream4.theme.CloudStreamThemeMode
import com.lagradost.cloudstream4.theme.perfToColor
import com.lagradost.cloudstream4.theme.perfToMode
import com.lagradost.quicknovel.ui.download.DownloadFragment
import com.lagradost.quicknovel.ui.download.LibraryCategoryStoreHelper
import com.lagradost.quicknovel.util.Apis
import com.lagradost.quicknovel.util.ResultCached
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupDiagnosticsTest {
    @Test
    fun allBuiltInApisInitializeCleanly() {
        val apis = Apis.apis
        assertTrue("Expected built-in APIs to be non-empty", apis.isNotEmpty())
        apis.forEach { api ->
            assertTrue("API ${api::class.java.name} must have non-blank name", api.name.isNotBlank())
        }
        val fallbackRepo = Apis.getApiFromName("__non_existent_provider_for_test__")
        assertTrue(fallbackRepo.name.isNotBlank())
    }

    @Test
    fun themePreferenceMappingHandlesDefaultsAndUnknownValues() {
        assertEquals(CloudStreamThemeMode.AmoledLight, perfToMode("AmoledLight"))
        assertEquals(CloudStreamThemeMode.Dark, perfToMode(null))
        assertEquals(CloudStreamThemeMode.Dark, perfToMode("UnexpectedThemeValue"))
        assertEquals(CloudStreamPrimaryColor.NORMAL, perfToColor("Normal"))
        assertEquals(CloudStreamPrimaryColor.NORMAL, perfToColor(null))
        assertEquals(CloudStreamPrimaryColor.NORMAL, perfToColor("UnexpectedColorValue"))
    }

    @Test
    fun nonFiniteProgressValuesAreFilteredOut() {
        fun normalizeProgress(value: Float?): Float? = value?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
        assertNull(normalizeProgress(Float.NaN))
        assertNull(normalizeProgress(Float.POSITIVE_INFINITY))
        assertEquals(0f, normalizeProgress(-0.25f)!!, 0.0001f)
        assertEquals(1f, normalizeProgress(1.5f)!!, 0.0001f)
        assertEquals(0.45f, normalizeProgress(0.45f)!!, 0.0001f)
    }

    @Test
    fun jacksonMapperRoundTripsStartupModels() {
        val data = DownloadFragment.DownloadData(
            source = "https://example.com/novel",
            name = "Test Novel",
            author = "Author",
            posterUrl = "https://example.com/poster.jpg",
            rating = 900,
            peopleVoted = 10,
            views = 100,
            synopsis = "Synopsis",
            tags = listOf("Fantasy"),
            contentWarnings = null,
            genre = listOf("Action"),
            slopStatus = SlopStatus.Human,
            apiName = "RoyalRoad",
            lastUpdated = 1234L,
            lastDownloaded = 5678L,
            posterHeaders = mapOf("User-Agent" to "QuickNovel"),
        )
        val json = DataStore.mapper.writeValueAsString(data)
        val decoded = DataStore.mapper.readValue(json, DownloadFragment.DownloadData::class.java)
        assertEquals(data.name, decoded.name)

        val parser = MainActivity.app.responseParser
        assertNotNull(parser)
        val responseParsed = parser!!.parse(
            json,
            DownloadFragment.DownloadData::class,
        )
        assertEquals(data.name, responseParsed.name)

        val cached = ResultCached(
            source = "https://example.com/novel",
            name = "Test Novel",
            apiName = "RoyalRoad",
            id = 42,
            author = "Author",
            poster = null,
            tags = listOf("Action"),
            rating = 800,
            totalChapters = 10,
            cachedTime = 100L,
            synopsis = "Syn",
            contentWarnings = null,
            genre = listOf("Action"),
            slopStatus = SlopStatus.Human,
        )
        val cachedJson = DataStore.mapper.writeValueAsString(cached)
        val decodedCached = DataStore.mapper.readValue(cachedJson, ResultCached::class.java)
        assertEquals(cached.id, decodedCached.id)
    }

    @Test
    fun libraryCategoryStoreHelperRoundTripsWithDefaultsAndCustomEntries() {
        val categories = LibraryCategoryStoreHelper.addCategory(
            LibraryCategoryStoreHelper.mergeAndOrderCategories("[]", "[]"),
            "Favorites",
        )
        val customJson = LibraryCategoryStoreHelper.serializeCustomCategories(categories)
        val orderJson = LibraryCategoryStoreHelper.serializeOrder(categories)
        val merged = LibraryCategoryStoreHelper.mergeAndOrderCategories(customJson, orderJson)
        assertTrue(merged.any { it.name == "Favorites" })

        val assignmentsJson = LibraryCategoryStoreHelper.serializeAssignments(mapOf(100 to setOf(1, 2, 3)))
        val decodedAssignments = LibraryCategoryStoreHelper.deserializeAssignments(assignmentsJson)
        assertEquals(setOf(1, 2, 3), decodedAssignments[100])
    }

    @Test
    fun composeFragmentBindsScreenInsteadOfComposeView() {
        val composeFragmentClass = Class.forName("com.lagradost.cloudstream4.compose.ComposeFragmentKt")
        val screenClass = Class.forName("com.lagradost.cloudstream4.compose.Screen")
        val composeViewClass = Class.forName("androidx.compose.ui.platform.ComposeView")

        val createComposeViewLambdas = composeFragmentClass.declaredMethods.filter {
            it.name.contains("createComposeView\$lambda")
        }
        assertTrue(
            "Expected compiled createComposeView lambdas on ComposeFragmentKt",
            createComposeViewLambdas.isNotEmpty(),
        )
        createComposeViewLambdas.forEach { method ->
            val params = method.parameterTypes.toList()
            assertTrue(
                "createComposeView lambda ${method.name} must not capture ComposeView ($params), " +
                    "or unqualified Content() will recurse into ComposeView.Content()",
                params.none { it == composeViewClass },
            )
        }
        assertTrue(
            "Expected inner createComposeView lambda to bind Screen receiver",
            createComposeViewLambdas.any { method ->
                method.parameterTypes.any { it == screenClass }
            },
        )
    }
}
