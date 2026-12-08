package com.lagradost.quicknovel.util.translation

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.nicehttp.Requests
import com.lagradost.nicehttp.ResponseParser
import com.lagradost.nicehttp.ignoreAllSSLErrors
import com.lagradost.quicknovel.mvvm.logError
import com.lagradost.quicknovel.util.translation.models.GoogleTranslationResponse
import com.lagradost.quicknovel.util.translation.models.TranslationEngineMode
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KClass

class GoogleTranslateOnline {
    companion object {
        private val USER_AGENTS = listOf(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:132.0) Gecko/20100101 Firefox/132.0",
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1",
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0",
        )
        private val userAgentIndex = AtomicInteger(0)

        private val sharedMapper: ObjectMapper by lazy {
            jacksonObjectMapper().configure(
                DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                false
            )
        }

        private val sharedOkHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .ignoreAllSSLErrors()
                .connectTimeout(15L, TimeUnit.SECONDS)
                .readTimeout(30L, TimeUnit.SECONDS)
                .build()
        }

        val app2: Requests by lazy {
            Requests(
                sharedOkHttpClient,
                responseParser = object : ResponseParser {
                    override fun <T : Any> parse(text: String, kClass: KClass<T>): T {
                        return sharedMapper.readValue(text, kClass.java)
                    }

                    override fun <T : Any> parseSafe(text: String, kClass: KClass<T>): T? {
                        return try {
                            sharedMapper.readValue(text, kClass.java)
                        } catch (_: Exception) {
                            null
                        }
                    }

                    override fun writeValueAsString(obj: Any): String {
                        return sharedMapper.writeValueAsString(obj)
                    }
                }
            ).apply {
                defaultHeaders = mapOf("User-Agent" to currentUserAgent())
            }
        }

        private fun currentUserAgent(): String {
            val idx = (userAgentIndex.get() and 0x7FFFFFFF) % USER_AGENTS.size
            return USER_AGENTS[idx]
        }

        fun rotateUserAgent(): String {
            val next = (userAgentIndex.incrementAndGet() and 0x7FFFFFFF) % USER_AGENTS.size
            val ua = USER_AGENTS[next]
            app2.defaultHeaders = mapOf("User-Agent" to ua)
            return ua
        }

        private const val BASEURL = "https://translate.googleapis.com/translate_a/single?client=gtx&sl="

        // Mode 1 (Original QuickNovel pre-f24e96f) batching constants
        private const val ORIGINAL_DELIM = "XQZX"
        private const val ORIGINAL_BATCH_DIVIDER = " $ORIGINAL_DELIM\n"
        private const val ORIGINAL_MAX_CHARS_PER_CHUNK = 2000

        // Mode 2 (Improved Repaired Engine) batching constants
        private const val IMPROVED_DELIMITER = "\n\nFDHJEJHGYRSTJFDGLKDFGJREWY\n\n"
        private val improvedSeparatorRegex = Regex("""\s*FDHJEJHGYRSTJFDGLKDFGJREWY\s*""")
        private const val IMPROVED_MAX_CHARS_PER_CHUNK = 2500

        internal fun encodeQuery(text: String): String =
            URLEncoder.encode(text, "UTF-8").replace("+", "%20")

        suspend fun onlineTranslate(
            textList: List<String>,
            from: String,
            to: String,
            progress: suspend (Int, Int) -> Unit,
            mode: TranslationEngineMode = TranslationEngineMode.ORIGINAL,
        ): List<String> = onlineTranslateWithTransport(
            textList = textList,
            from = from,
            to = to,
            mode = mode,
            progress = progress,
            transport = { chunkText, src, dst -> translateChunk(chunkText, src, dst) }
        )

        internal suspend fun onlineTranslateWithTransport(
            textList: List<String>,
            from: String,
            to: String,
            mode: TranslationEngineMode,
            progress: suspend (Int, Int) -> Unit = { _, _ -> },
            transport: suspend (text: String, from: String, to: String) -> String,
        ): List<String> {
            if (textList.isEmpty()) return emptyList()
            return when (mode) {
                TranslationEngineMode.ORIGINAL -> translateOriginal(textList, from, to, progress, transport)
                TranslationEngineMode.IMPROVED -> translateImproved(textList, from, to, progress, transport)
            }
        }

        /**
         * Mode 1: Restores the classic pre-refactor QuickNovel pipeline:
         * - Zero forced delay between chunks
         * - Compact " XQZX\n" delimiter at 2000 encoded chars per batch
         * - Preserves original paragraph count cleanly via indexed mapping + recursive split fallback
         * - Retries untranslated multi-word lines individually to recover dropped phrases
         */
        private suspend fun translateOriginal(
            textList: List<String>,
            from: String,
            to: String,
            progress: suspend (Int, Int) -> Unit,
            transport: suspend (String, String, String) -> String,
        ): List<String> {
            val out = textList.toMutableList()
            val fragments = mutableListOf<Pair<Int, String>>()

            textList.forEachIndexed { index, text ->
                val clean = TranslationsUtils.sanitize(text)
                if (TranslationsUtils.isTranslatable(clean, false)) {
                    fragments.add(index to clean)
                } else {
                    out[index] = text
                }
            }

            if (fragments.isEmpty()) return out

            val batches = mutableListOf<List<Pair<Int, String>>>()
            var currentBatch = mutableListOf<Pair<Int, String>>()
            var currentLen = 0
            val dividerLen = encodeQuery(ORIGINAL_BATCH_DIVIDER).length
            for (frag in fragments) {
                val fragLen = encodeQuery(frag.second).length + dividerLen
                if (currentBatch.isNotEmpty() && currentLen + fragLen > ORIGINAL_MAX_CHARS_PER_CHUNK) {
                    batches.add(currentBatch)
                    currentBatch = mutableListOf()
                    currentLen = 0
                }
                currentBatch.add(frag)
                currentLen += fragLen
            }
            if (currentBatch.isNotEmpty()) batches.add(currentBatch)

            batches.forEachIndexed { batchIdx, batch ->
                progress(batchIdx + 1, batches.size)
                translateOriginalBatchRecursive(batch, from, to, out, transport)
            }

            return out
        }

        private suspend fun translateOriginalBatchRecursive(
            batch: List<Pair<Int, String>>,
            from: String,
            to: String,
            out: MutableList<String>,
            transport: suspend (String, String, String) -> String,
        ) {
            if (batch.isEmpty()) return
            if (batch.size == 1) {
                val (idx, orig) = batch[0]
                out[idx] = transport(orig, from, to).trim().ifBlank { orig }
                return
            }

            val combined = batch.joinToString(ORIGINAL_BATCH_DIVIDER) { it.second }
            val translated = transport(combined, from, to)
            val splitParts = translated.split(Regex("""\s*$ORIGINAL_DELIM\s*"""))
                .map { it.trim() }

            val usableParts = if (splitParts.size == batch.size + 1 && splitParts.last().isEmpty()) {
                splitParts.dropLast(1)
            } else {
                splitParts
            }

            if (usableParts.size == batch.size && usableParts.none { it.isEmpty() }) {
                batch.forEachIndexed { localIdx, (globalIdx, orig) ->
                    var finalLine = usableParts[localIdx]
                    if (finalLine == orig && orig.any { it.isLetter() } && orig.split(Regex("\\s+")).size >= 3) {
                        val retried = runCatching { transport(orig, from, to).trim() }.getOrNull()
                        if (!retried.isNullOrBlank()) {
                            finalLine = retried
                        }
                    }
                    out[globalIdx] = finalLine
                }
            } else {
                val mid = batch.size / 2
                translateOriginalBatchRecursive(batch.subList(0, mid), from, to, out, transport)
                translateOriginalBatchRecursive(batch.subList(mid, batch.size), from, to, out, transport)
            }
        }

        /**
         * Mode 2: Repaired improved translation pipeline:
         * - Removes forced 1-second inter-chunk throttling
         * - Reuses a single OkHttp connection pool + Jackson mapper
         * - Uses recursive binary split on delimiter mismatches instead of N single-line requests
         */
        private suspend fun translateImproved(
            textList: List<String>,
            from: String,
            to: String,
            progress: suspend (Int, Int) -> Unit,
            transport: suspend (String, String, String) -> String,
        ): List<String> {
            val allTranslatedLines = textList.toMutableList()
            val contentFragments = mutableListOf<Pair<String, Int>>()

            textList.forEachIndexed { index, text ->
                if (!TranslationsUtils.isTranslatable(text, false)) {
                    allTranslatedLines[index] = text
                } else {
                    contentFragments.add(TranslationsUtils.sanitize(text) to index)
                }
            }

            if (contentFragments.isNotEmpty()) {
                val chunks = chunkByLimit(contentFragments)
                chunks.forEachIndexed { i, chunk ->
                    progress(i + 1, chunks.size)
                    translateImprovedChunkRecursive(chunk, from, to, allTranslatedLines, transport)
                }
            }

            return allTranslatedLines
        }

        private suspend fun translateImprovedChunkRecursive(
            chunk: List<Pair<String, Int>>,
            from: String,
            to: String,
            out: MutableList<String>,
            transport: suspend (String, String, String) -> String,
        ) {
            if (chunk.isEmpty()) return
            if (chunk.size == 1) {
                val (text, idx) = chunk[0]
                out[idx] = transport(text, from, to).trim().ifBlank { text }
                return
            }

            val combinedText = chunk.joinToString(IMPROVED_DELIMITER) { it.first }
            val translatedBatch = transport(combinedText, from, to)

            val splitParts = translatedBatch.split(improvedSeparatorRegex)
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            if (splitParts.size == chunk.size) {
                chunk.forEachIndexed { localIndex, pair ->
                    out[pair.second] = splitParts[localIndex]
                }
            } else {
                val mid = chunk.size / 2
                translateImprovedChunkRecursive(chunk.subList(0, mid), from, to, out, transport)
                translateImprovedChunkRecursive(chunk.subList(mid, chunk.size), from, to, out, transport)
            }
        }

        private suspend fun translateChunk(
            text: String,
            from: String,
            to: String
        ): String {
            var retryNumber = 0
            val maxRetry = 4
            var lastError: Throwable? = null
            while (retryNumber < maxRetry) {
                try {
                    val ua = currentUserAgent()
                    val res = app2.get(
                        url = "$BASEURL$from&tl=$to&dt=t&q=${encodeQuery(text)}",
                        headers = mapOf("User-Agent" to ua),
                    )
                    if (res.code == 429 || res.code >= 500) {
                        throw IllegalStateException("Google Translate HTTP ${res.code}")
                    }
                    val response: GoogleTranslationResponse = res.parsed()
                    val sentences = response.sentences
                    if (sentences.isEmpty()) return text

                    return sentences.joinToString("") { it.trans }
                } catch (t: Throwable) {
                    logError(t)
                    if (t is UnknownHostException || t is kotlinx.coroutines.CancellationException) throw t
                    lastError = t
                    rotateUserAgent()
                    retryNumber++
                    if (retryNumber >= maxRetry) break
                    val baseDelayMs = if (t.message?.contains("429") == true) 1500L else 450L
                    delay(baseDelayMs * (1L shl (retryNumber - 1)))
                }
            }
            throw lastError ?: IllegalStateException("Translation failed")
        }

        private fun chunkByLimit(fragments: List<Pair<String, Int>>): List<List<Pair<String, Int>>> {
            if (fragments.isEmpty()) return emptyList()
            val chunks = mutableListOf<List<Pair<String, Int>>>()
            var currentChunk = mutableListOf<Pair<String, Int>>()
            var currentLength = 0
            val delimiterLength = encodeQuery(IMPROVED_DELIMITER).length

            for (item in fragments) {
                val itemLength = encodeQuery(item.first).length + delimiterLength
                if (currentChunk.isNotEmpty() && currentLength + itemLength > IMPROVED_MAX_CHARS_PER_CHUNK) {
                    chunks.add(currentChunk)
                    currentChunk = mutableListOf()
                    currentLength = 0
                }
                currentChunk.add(item)
                currentLength += itemLength
            }
            if (currentChunk.isNotEmpty()) chunks.add(currentChunk)
            return chunks
        }
    }
}

