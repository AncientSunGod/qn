package com.lagradost.quicknovel.util.translation

import com.fasterxml.jackson.module.kotlin.readValue
import com.lagradost.quicknovel.DataStore
import com.lagradost.quicknovel.util.translation.models.TranslationEngineMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TranslationEngineTest {

    @Test
    fun translationEngineModePreferenceMappingAndCacheTags() {
        assertEquals(TranslationEngineMode.ORIGINAL, TranslationEngineMode.fromPref(null))
        assertEquals(TranslationEngineMode.ORIGINAL, TranslationEngineMode.fromPref(""))
        assertEquals(TranslationEngineMode.ORIGINAL, TranslationEngineMode.fromPref("original"))
        assertEquals(TranslationEngineMode.ORIGINAL, TranslationEngineMode.fromPref("unexpected"))

        assertEquals(TranslationEngineMode.IMPROVED, TranslationEngineMode.fromPref("improved"))
        assertEquals(TranslationEngineMode.IMPROVED, TranslationEngineMode.fromPref("IMPROVED"))
        assertEquals(TranslationEngineMode.IMPROVED, TranslationEngineMode.fromPref(" improved "))

        assertEquals("original", TranslationEngineMode.ORIGINAL.prefValue)
        assertEquals("orig", TranslationEngineMode.ORIGINAL.cacheTag)
        assertEquals("improved", TranslationEngineMode.IMPROVED.prefValue)
        assertEquals("imp", TranslationEngineMode.IMPROVED.cacheTag)
    }

    @Test
    fun originalModeTranslatesBatchesWithXqzxDelimiterAndRetriesUntranslatedMultiWordLines() {
        val input = listOf(
            "***",
            "",
            "First chapter paragraph line.",
            "Second line that stays unchanged on batch",
            "Third\u200B paragraph line.",
        )

        val requests = mutableListOf<String>()
        val result = runBlocking {
            GoogleTranslateOnline.onlineTranslateWithTransport(
                textList = input,
                from = "zh",
                to = "en",
                mode = TranslationEngineMode.ORIGINAL,
            ) { chunk, _, _ ->
                requests += chunk
                if (chunk.contains("XQZX")) {
                    chunk.split(" XQZX\n").joinToString(" XQZX\n") { part ->
                        when (part) {
                            "First chapter paragraph line." -> "Translated first paragraph."
                            "Second line that stays unchanged on batch" -> part // Force single-line retry
                            "Third paragraph line." -> "Translated third paragraph."
                            else -> part
                        }
                    }
                } else {
                    // Single-line retry for the untranslated multi-word line
                    assertEquals("Second line that stays unchanged on batch", chunk)
                    "Recovered second paragraph."
                }
            }
        }

        assertEquals(2, requests.size)
        assertTrue(requests[0].contains(" XQZX\n"))
        assertEquals(input.size, result.size)
        assertEquals("***", result[0])
        assertEquals("", result[1])
        assertEquals("Translated first paragraph.", result[2])
        assertEquals("Recovered second paragraph.", result[3])
        assertEquals("Translated third paragraph.", result[4])
    }

    @Test
    fun originalModeRecursivelySplitsWhenDelimiterIsDroppedOrCorrupted() {
        val input = listOf(
            "Line one",
            "Line two",
            "Line three",
            "Line four",
        )

        val requests = mutableListOf<String>()
        val result = runBlocking {
            GoogleTranslateOnline.onlineTranslateWithTransport(
                textList = input,
                from = "ja",
                to = "en",
                mode = TranslationEngineMode.ORIGINAL,
            ) { chunk, _, _ ->
                requests += chunk
                val parts = chunk.split(" XQZX\n")
                when (parts.size) {
                    // Simulate Google Translate dropping a delimiter in a 4-item batch
                    4 -> "Dropped delimiter response"
                    2 -> parts.joinToString(" XQZX\n") { "T($it)" }
                    else -> "T($chunk)"
                }
            }
        }

        assertEquals(3, requests.size)
        assertEquals(
            listOf("T(Line one)", "T(Line two)", "T(Line three)", "T(Line four)"),
            result,
        )
    }

    @Test
    fun improvedModeTranslatesBatchesAndRecursivelySplitsOnDelimiterMismatch() {
        val input = listOf(
            "Alpha paragraph",
            "---",
            "Beta paragraph",
            "Gamma paragraph",
            "Delta paragraph",
        )

        val requests = mutableListOf<String>()
        val progressEvents = mutableListOf<Pair<Int, Int>>()

        val result = runBlocking {
            GoogleTranslateOnline.onlineTranslateWithTransport(
                textList = input,
                from = "ko",
                to = "en",
                mode = TranslationEngineMode.IMPROVED,
                progress = { done, total -> progressEvents += done to total },
            ) { chunk, _, _ ->
                requests += chunk
                val parts = chunk.split("\n\nFDHJEJHGYRSTJFDGLKDFGJREWY\n\n")
                if (parts.size == 4) {
                    // Corrupt delimiter on the full 4-item chunk to trigger recursive binary split
                    "Only one merged block without delimiters"
                } else {
                    parts.joinToString("\n\nFDHJEJHGYRSTJFDGLKDFGJREWY\n\n") { "EN[$it]" }
                }
            }
        }

        assertEquals(listOf(1 to 1), progressEvents)
        assertEquals(3, requests.size)
        assertEquals(
            listOf(
                "EN[Alpha paragraph]",
                "---",
                "EN[Beta paragraph]",
                "EN[Gamma paragraph]",
                "EN[Delta paragraph]",
            ),
            result,
        )
    }

    @Test
    fun improvedModeSplitsLargeInputsIntoMultipleChunksUnderCharLimit() {
        val longLine = "Word ".repeat(260).trim() // ~1300 raw chars, >1800 encoded chars
        val input = listOf(longLine, longLine, longLine)
        val requests = mutableListOf<String>()
        val progressEvents = mutableListOf<Pair<Int, Int>>()

        val result = runBlocking {
            GoogleTranslateOnline.onlineTranslateWithTransport(
                textList = input,
                from = "en",
                to = "es",
                mode = TranslationEngineMode.IMPROVED,
                progress = { done, total -> progressEvents += done to total },
            ) { chunk, _, _ ->
                requests += chunk
                "TR:${chunk.length}"
            }
        }

        assertEquals(3, requests.size)
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progressEvents)
        assertEquals(3, result.size)
        assertTrue(result.all { it.startsWith("TR:") })
    }

    @Test
    fun translationCacheJsonFormatPreservesEmbeddedNewlinesAndSeparatesEngineModeKeys() {
        val dir = Files.createTempDirectory("translation-cache-test").toFile()
        try {
            val hash = "abc123"
            val origKey = "ml_${hash}.zh_to_en.online.${TranslationEngineMode.ORIGINAL.cacheTag}"
            val impKey = "ml_${hash}.zh_to_en.online.${TranslationEngineMode.IMPROVED.cacheTag}"

            val multilineLines = listOf(
                "First line\nwith embedded newline",
                "Second paragraph",
            )

            val origFile = java.io.File(dir, "$origKey.v2.json")
            val impFile = java.io.File(dir, "$impKey.v2.json")
            origFile.writeText(DataStore.mapper.writeValueAsString(multilineLines))
            impFile.writeText(DataStore.mapper.writeValueAsString(listOf("Improved 1\nExtra", "Improved 2")))

            val restoredOrig: List<String> = DataStore.mapper.readValue(origFile.readText())
            val restoredImp: List<String> = DataStore.mapper.readValue(impFile.readText())

            assertEquals(multilineLines, restoredOrig)
            assertEquals(2, restoredOrig.size)
            assertEquals(listOf("Improved 1\nExtra", "Improved 2"), restoredImp)
            assertTrue(origFile.name != impFile.name)
        } finally {
            dir.deleteRecursively()
        }
    }
}
