package com.lagradost.quicknovel.network

import android.annotation.SuppressLint
import android.os.Build
import android.util.Base64
import android.webkit.*
import com.lagradost.quicknovel.mvvm.logError
import com.lagradost.quicknovel.util.Coroutines.main
import com.lagradost.quicknovel.util.Coroutines.mainWork
import com.lagradost.nicehttp.requestCreator
import com.lagradost.quicknovel.BaseApplication.Companion.context
import com.lagradost.quicknovel.MainActivity.Companion.app
import com.lagradost.quicknovel.network.utils.CookiesUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

data class WebViewFetchResult(
    val url: String,
    val statusCode: Int,
    val statusText: String,
    val contentType: String?,
    val headers: Map<String, String>,
    val bodyBytes: ByteArray,
)

/**
 * An OkHttp interceptor that uses a hidden WebView to solve Cloudflare challenges.
 * It also supports extracting dynamic content through injected scripts.
 * When used as Interceptor additionalUrls cannot be returned, use WebViewResolver(...).resolveUsingWebView(...)
 * @param interceptUrl will stop the WebView when reaching this url.
 * @param additionalUrls this will make resolveUsingWebView also return all other requests matching the list of Regex.
 * @param userAgent if null then will use the default user agent
 * @param useOkhttp will try to use the okhttp client as much as possible, but this might cause some requests to fail. Disable for cloudflare.
 * @param scriptToFinish Optional JavaScript that, when injected, must call NativeAndroid.onElementFound(String).
 * */
class WebViewResolver(
    val interceptUrl: Regex? = null,
    val additionalUrls: List<Regex> = emptyList(),
    val userAgent: String? = null,
    val useOkhttp: Boolean = false,
    val scriptToFinish: String? = null
) :
    Interceptor {
    private val blockedTrackerHosts = setOf(
        "google-analytics.com",
        "googletagmanager.com",
        "googlesyndication.com",
        "doubleclick.net",
        "adtrafficquality.google",
        "sharethis.com",
        "count-server.sharethis.com",
        "fundingchoicesmessages.google.com"
    )

    /** Common binary/asset extensions to block in the WebView to save bandwidth and speed up bypass. */
    private val blacklistedExtensions = setOf(
        "jpg", "png", "webp", "mpg", "mpeg", "jpeg", "webm",
        "mp4", "mp3", "gifv", "flv", "asf", "mov", "mng",
        "mkv", "ogg", "avi", "wav", "woff2", "woff", "ttf",
        "css", "vtt", "srt", "ts", "gif"
    )

    /** Utility to check if a URL belongs to a blocked tracker host. */
    private fun isBlockedTrackerUrl(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        return blockedTrackerHosts.any { blocked ->
            host == blocked || host.endsWith(".$blocked")
        }
    }

    companion object {
        private const val WEBVIEW_FETCH_HOST_TTL_MS = 15L * 60L * 1000L
        private const val WARM_SESSION_IDLE_TTL_MS = 90_000L
        private const val MAX_WARM_SESSIONS = 3
        private const val MAX_WEBVIEW_FETCH_BYTES = 8 * 1024 * 1024

        private val webViewFetchHostExpiryMs = ConcurrentHashMap<String, Long>()
        private val warmPoolMutex = Mutex()
        private val originMutexes = ConcurrentHashMap<String, Mutex>()
        private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private data class WarmWebViewSession(
            val originKey: String,
            val origin: String,
            val webView: WebView,
            val pendingCalls: ConcurrentHashMap<String, CompletableDeferred<WebViewFetchResult?>>,
            var idleJob: Job? = null,
        )

        private val warmSessions = LinkedHashMap<String, WarmWebViewSession>(8, 0.75f, true)

        /** Cache for the system WebView's default User-Agent. */
        var webViewUserAgent: String? = null

        /** Global map to store high-fidelity headers (like sec-ch-ua) captured from the WebView. */
        val capturedHeaders = ConcurrentHashMap<String, Map<String, String>>()

        /** Regex to parse Content-Type and Charset from HTTP headers. */
        val CONTENT_TYPE_REGEX = Regex("""(.*);(?:.*charset=(.*)(?:|;)|)""")

        private val companionBlockedTrackerHosts = setOf(
            "google-analytics.com",
            "googletagmanager.com",
            "googlesyndication.com",
            "doubleclick.net",
            "adtrafficquality.google",
            "sharethis.com",
            "count-server.sharethis.com",
            "fundingchoicesmessages.google.com"
        )

        private val companionBlacklistedExtensions = setOf(
            "jpg", "png", "webp", "mpg", "mpeg", "jpeg", "webm",
            "mp4", "mp3", "gifv", "flv", "asf", "mov", "mng",
            "mkv", "ogg", "avi", "wav", "woff2", "woff", "ttf",
            "css", "vtt", "srt", "ts", "gif"
        )

        private val forbiddenFetchHeaderNames = setOf(
            "accept-charset", "accept-encoding", "access-control-request-headers",
            "access-control-request-method", "connection", "content-length",
            "cookie", "cookie2", "date", "dnt", "expect", "host", "keep-alive",
            "origin", "referer", "referrer", "te", "trailer", "transfer-encoding",
            "upgrade", "user-agent", "via"
        )

        private fun normalizeHostKey(host: String?): String? =
            host?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT)?.removePrefix("www.")?.takeIf { it.isNotEmpty() }

        fun markHostRequiresWebViewFetch(host: String?, ttlMs: Long = WEBVIEW_FETCH_HOST_TTL_MS) {
            val key = normalizeHostKey(host) ?: return
            webViewFetchHostExpiryMs[key] = System.currentTimeMillis() + ttlMs
        }

        fun clearHostRequiresWebViewFetch(host: String?) {
            val key = normalizeHostKey(host) ?: return
            webViewFetchHostExpiryMs.remove(key)
        }

        fun shouldPreferWebViewFetch(host: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
            val key = normalizeHostKey(host) ?: return false
            val expiry = webViewFetchHostExpiryMs[key] ?: return false
            if (nowMs >= expiry) {
                webViewFetchHostExpiryMs.remove(key, expiry)
                return false
            }
            return true
        }

        internal fun clearWebViewFetchPreferencesForTest() {
            webViewFetchHostExpiryMs.clear()
        }

        /** Lazily retrieves and caches the default WebView User-Agent without leaking a WebView instance. */
        @JvmName("getWebViewUserAgent1")
        fun getWebViewUserAgent(): String? {
            return webViewUserAgent ?: context?.let { ctx ->
                runCatching {
                    WebSettings.getDefaultUserAgent(ctx)
                }.getOrNull()?.takeIf { it.isNotBlank() }?.also { userAgent ->
                    webViewUserAgent = userAgent
                } ?: runCatching {
                    runBlocking {
                        mainWork {
                            val wv = WebView(ctx)
                            try {
                                wv.settings.userAgentString.also { ua -> webViewUserAgent = ua }
                            } finally {
                                wv.destroy()
                            }
                        }
                    }
                }.getOrNull()
            }
        }

        private fun destroyWarmSessionResources(session: WarmWebViewSession?) {
            val target = session ?: return
            target.idleJob?.cancel()
            target.pendingCalls.values.forEach { it.complete(null) }
            target.pendingCalls.clear()
            warmScope.launch {
                runCatching {
                    target.webView.stopLoading()
                    target.webView.destroy()
                }
            }
        }

        private suspend fun removeWarmSession(session: WarmWebViewSession?) {
            val target = session ?: return
            val removed = warmPoolMutex.withLock {
                if (warmSessions[target.originKey] === target) {
                    warmSessions.remove(target.originKey)
                    true
                } else {
                    false
                }
            }
            if (removed) {
                destroyWarmSessionResources(target)
            }
        }

        private fun scheduleIdleEviction(session: WarmWebViewSession) {
            session.idleJob?.cancel()
            session.idleJob = warmScope.launch {
                delay(WARM_SESSION_IDLE_TTL_MS)
                removeWarmSession(session)
            }
        }

        /**
         * Executes an HTTP request inside an in-app Chromium WebView via `window.fetch(...)`,
         * inheriting Chromium's TLS/HTTP2 fingerprint, Partitioned cookies, and active origin
         * session. Pools warm same-origin WebViews (up to 3 origins) with per-origin locking
         * to eliminate cross-host thrashing and multi-second re-navigation overhead.
         */
        @SuppressLint("SetJavaScriptEnabled")
        suspend fun executeHttpViaWebView(
            url: String,
            method: String = "GET",
            headers: Map<String, String> = emptyMap(),
            bodyBytes: ByteArray? = null,
            recoveryUrl: String? = null,
            timeoutMs: Long = 16_000L,
        ): WebViewFetchResult? {
            val ctx = context ?: return null
            val targetUri = runCatching { URI(url) }.getOrNull() ?: return null
            val scheme = targetUri.scheme?.lowercase(Locale.ROOT)?.takeIf { it == "https" || it == "http" }
                ?: return null
            val targetHost = targetUri.host?.takeIf { it.isNotBlank() } ?: return null
            val portPart = if (targetUri.port != -1) ":${targetUri.port}" else ""
            val targetOrigin = "$scheme://$targetHost$portPart"
            val originKey = targetOrigin.lowercase(Locale.ROOT)
            val navUrl = recoveryUrl?.takeIf {
                val rUri = runCatching { URI(it) }.getOrNull()
                rUri != null &&
                    (rUri.scheme.equals("http", true) || rUri.scheme.equals("https", true)) &&
                    rUri.host?.equals(targetHost, ignoreCase = true) == true
            } ?: "$targetOrigin/"

            val originLock = originMutexes.computeIfAbsent(originKey) { Mutex() }
            return originLock.withLock {
                var active = warmPoolMutex.withLock { warmSessions[originKey] }
                var needsFreshNavigation = active == null
                if (!needsFreshNavigation && active != null) {
                    val isAliveAndClear = withTimeoutOrNull(2_000L) {
                        val readyDeferred = CompletableDeferred<Boolean>()
                        main {
                            runCatching {
                                active!!.webView.evaluateJavascript(
                                    """
                                    (function() {
                                      try {
                                        var t = (document.title || '').toLowerCase();
                                        var challenged = !!(
                                          document.querySelector('#challenge-form, #challenge-running, #cf-challenge-running, .cf-turnstile, [data-sitekey], iframe[src*="challenges.cloudflare.com"]') ||
                                          t.indexOf('just a moment') !== -1 ||
                                          t.indexOf('attention required') !== -1
                                        );
                                        var sameOrigin = window.location && window.location.origin && window.location.origin.toLowerCase() === ${JSONObject.quote(originKey)};
                                        return (!challenged && sameOrigin && document.readyState !== 'loading') ? 'OK' : 'STALE';
                                      } catch (e) { return 'STALE'; }
                                    })();
                                    """.trimIndent()
                                ) { raw ->
                                    readyDeferred.complete(raw?.trim('"') == "OK")
                                }
                            }.onFailure { readyDeferred.complete(false) }
                        }
                        readyDeferred.await()
                    } ?: false
                    if (!isAliveAndClear) {
                        needsFreshNavigation = true
                    }
                }

                if (needsFreshNavigation) {
                    if (active != null) {
                        removeWarmSession(active)
                        active = null
                    }
                    val navReady = CompletableDeferred<Boolean>()
                    val pendingCalls = ConcurrentHashMap<String, CompletableDeferred<WebViewFetchResult?>>()
                    val created = mainWork {
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            webViewUserAgent = settings.userAgentString
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        }
                    }
                    val newSession = WarmWebViewSession(
                        originKey = originKey,
                        origin = targetOrigin,
                        webView = created,
                        pendingCalls = pendingCalls,
                    )
                    mainWork {
                        created.addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onSessionReady(state: String) {
                                    navReady.complete(state == "CLEAR")
                                }

                                @JavascriptInterface
                                fun onFetchResult(token: String, jsonText: String) {
                                    val deferred = pendingCalls.remove(token) ?: return
                                    val parsed = runCatching {
                                        val obj = JSONObject(jsonText)
                                        if (obj.optBoolean("error", false)) {
                                            null
                                        } else {
                                            val respHeadersObj = obj.optJSONObject("headers") ?: JSONObject()
                                            val respHeaders = buildMap {
                                                val keys = respHeadersObj.keys()
                                                while (keys.hasNext()) {
                                                    val k = keys.next()
                                                    put(k.lowercase(Locale.ROOT), respHeadersObj.optString(k, ""))
                                                }
                                            }
                                            val b64 = obj.optString("bodyBase64", "")
                                            val bytes = if (b64.isEmpty()) ByteArray(0) else Base64.decode(b64, Base64.DEFAULT)
                                            WebViewFetchResult(
                                                url = obj.optString("url", url).ifBlank { url },
                                                statusCode = obj.optInt("status", 0),
                                                statusText = obj.optString("statusText", ""),
                                                contentType = respHeaders["content-type"],
                                                headers = respHeaders,
                                                bodyBytes = bytes,
                                            )
                                        }
                                    }.getOrNull()
                                    deferred.complete(parsed)
                                }
                            },
                            "QNWebFetch",
                        )

                        created.webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: WebResourceRequest,
                            ): WebResourceResponse? {
                                val reqUrl = request.url.toString()
                                val reqHost = runCatching { URI(reqUrl).host?.lowercase(Locale.ROOT) }.getOrNull()
                                if (reqHost != null && companionBlockedTrackerHosts.any { reqHost == it || reqHost.endsWith(".$it") }) {
                                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                }
                                if (request.isForMainFrame &&
                                    !reqUrl.contains("/cdn-cgi/") &&
                                    !reqUrl.contains("cloudflare")
                                ) {
                                    val browserHints = request.requestHeaders.filterKeys { key ->
                                        val n = key.lowercase(Locale.ROOT)
                                        n == "accept-language" || n.startsWith("sec-ch-ua")
                                    }
                                    if (!reqHost.isNullOrBlank() && browserHints.isNotEmpty()) {
                                        capturedHeaders[reqHost] = browserHints
                                    }
                                }
                                val path = runCatching { URI(reqUrl).path }.getOrNull().orEmpty()
                                val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
                                if (ext in companionBlacklistedExtensions || reqUrl.endsWith("/favicon.ico") || reqUrl.startsWith("wss://")) {
                                    return WebResourceResponse("image/png", null, null)
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageFinished(view: WebView?, finishUrl: String?) {
                                super.onPageFinished(view, finishUrl)
                                if (finishUrl == null || navReady.isCompleted) return
                                val top = view?.url
                                if (!top.isNullOrBlank() && top != finishUrl) return
                                view?.evaluateJavascript(
                                    """
                                    (function() {
                                      if (window.__qnWarmPollStarted) return;
                                      window.__qnWarmPollStarted = true;
                                      var clearTicks = 0;
                                      var checks = 0;
                                      function tick() {
                                        checks++;
                                        var t = (document.title || '').toLowerCase();
                                        var b = (document.body && document.body.innerText ? document.body.innerText.slice(0, 2000) : '').toLowerCase();
                                        var challenged = !!(
                                          document.querySelector('#challenge-form, #challenge-running, #cf-challenge-running, .cf-turnstile, [data-sitekey], iframe[src*="challenges.cloudflare.com"]') ||
                                          t.indexOf('just a moment') !== -1 ||
                                          t.indexOf('attention required') !== -1 ||
                                          b.indexOf('verifying access') !== -1 ||
                                          b.indexOf("confirm you're human") !== -1 ||
                                          b.indexOf('please complete the turnstile') !== -1
                                        );
                                        if (challenged) {
                                          clearTicks = 0;
                                          var cfToken = document.querySelector('[name="cf-turnstile-response"]')?.value
                                            || document.querySelector('#cf-chl-widget-multi-token')?.value;
                                          var btn = document.querySelector('#challenge-form button[type="submit"], .antibot-btn-success, #challenge-form input[type="submit"]');
                                          if (cfToken && btn && !window.__qnWarmClicked) {
                                            window.__qnWarmClicked = true;
                                            btn.click();
                                          }
                                        } else if (document.readyState === 'complete') {
                                          clearTicks++;
                                          if (clearTicks >= 2) {
                                            if (typeof QNWebFetch !== 'undefined' && QNWebFetch.onSessionReady) {
                                              QNWebFetch.onSessionReady('CLEAR');
                                            }
                                            return;
                                          }
                                        }
                                        if (checks < 36) setTimeout(tick, 180);
                                        else if (typeof QNWebFetch !== 'undefined' && QNWebFetch.onSessionReady) {
                                          QNWebFetch.onSessionReady('CHALLENGED');
                                        }
                                      }
                                      setTimeout(tick, 140);
                                    })();
                                    """.trimIndent(),
                                    null
                                )
                            }

                            @SuppressLint("NewApi")
                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?,
                            ): Boolean {
                                navReady.complete(false)
                                warmScope.launch { removeWarmSession(newSession) }
                                return true
                            }
                        }
                        created.loadUrl(navUrl)
                    }

                    val cleared = withTimeoutOrNull(timeoutMs.coerceAtMost(14_000L)) {
                        navReady.await()
                    } ?: false
                    if (!cleared) {
                        destroyWarmSessionResources(newSession)
                        return@withLock null
                    }
                    val evicted = mutableListOf<WarmWebViewSession>()
                    warmPoolMutex.withLock {
                        warmSessions[originKey]?.let { previous ->
                            if (previous !== newSession) {
                                evicted.add(previous)
                            }
                        }
                        warmSessions[originKey] = newSession
                        while (warmSessions.size > MAX_WARM_SESSIONS) {
                            val eldestKey = warmSessions.entries.firstOrNull { it.key != originKey }?.key ?: break
                            warmSessions.remove(eldestKey)?.let { evicted.add(it) }
                        }
                    }
                    evicted.forEach { destroyWarmSessionResources(it) }
                    active = newSession
                }

                val session = active ?: return@withLock null
                scheduleIdleEviction(session)

                val token = UUID.randomUUID().toString()
                val fetchDeferred = CompletableDeferred<WebViewFetchResult?>()
                session.pendingCalls[token] = fetchDeferred

                val normalizedMethod = method.trim().uppercase(Locale.ROOT)
                val fetchHeadersJson = JSONObject().apply {
                    headers.forEach { (k, v) ->
                        val lower = k.lowercase(Locale.ROOT)
                        if (lower !in forbiddenFetchHeaderNames && !lower.startsWith("sec-") && !v.contains('\r') && !v.contains('\n')) {
                            put(k, v)
                        }
                    }
                }.toString()
                val bodyB64 = bodyBytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
                val bodyLiteral = bodyB64?.let { JSONObject.quote(it) } ?: "null"

                main {
                    runCatching {
                        session.webView.evaluateJavascript(
                            """
                            (function() {
                              var token = ${JSONObject.quote(token)};
                              var targetUrl = ${JSONObject.quote(url)};
                              var method = ${JSONObject.quote(normalizedMethod)};
                              var headers = $fetchHeadersJson;
                              var bodyB64 = $bodyLiteral;
                              function finishError(msg) {
                                if (typeof QNWebFetch !== 'undefined' && QNWebFetch.onFetchResult) {
                                  QNWebFetch.onFetchResult(token, JSON.stringify({ error: true, message: String(msg || '') }));
                                }
                              }
                              try {
                                var init = { method: method, credentials: 'include', headers: headers };
                                if (bodyB64 !== null && method !== 'GET' && method !== 'HEAD') {
                                  var bin = atob(bodyB64);
                                  var bytes = new Uint8Array(bin.length);
                                  for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
                                  init.body = bytes;
                                }
                                fetch(targetUrl, init).then(function(resp) {
                                  return resp.arrayBuffer().then(function(buf) {
                                    if (buf.byteLength > $MAX_WEBVIEW_FETCH_BYTES) {
                                      finishError('Response too large');
                                      return;
                                    }
                                    var u8 = new Uint8Array(buf);
                                    var chunks = [];
                                    for (var i = 0; i < u8.length; i += 8192) {
                                      chunks.push(String.fromCharCode.apply(null, u8.subarray(i, Math.min(i + 8192, u8.length))));
                                    }
                                    var b64 = btoa(chunks.join(''));
                                    var hdrs = {};
                                    resp.headers.forEach(function(val, key) { hdrs[String(key).toLowerCase()] = String(val); });
                                    QNWebFetch.onFetchResult(token, JSON.stringify({
                                      error: false,
                                      url: resp.url || targetUrl,
                                      status: resp.status,
                                      statusText: resp.statusText || String(resp.status),
                                      headers: hdrs,
                                      bodyBase64: b64
                                    }));
                                  });
                                }).catch(finishError);
                              } catch (e) {
                                finishError(e);
                              }
                            })();
                            """.trimIndent(),
                            null
                        )
                    }.onFailure {
                        session.pendingCalls.remove(token)
                        fetchDeferred.complete(null)
                    }
                }

                val fetched = withTimeoutOrNull(timeoutMs) {
                    fetchDeferred.await()
                }
                session.pendingCalls.remove(token)
                runCatching { CookieManager.getInstance().flush() }
                fetched
            }
        }
    }

    /**
     * Standard OkHttp Interceptor implementation.
     * When a request is intercepted, it tries to "resolve" it using the hidden WebView.
     */
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return runBlocking {
            // resolveUsingWebView returns the final request after the bypass
            val fixedRequest = resolveUsingWebView(request).first as? Request
            return@runBlocking chain.proceed(fixedRequest ?: request)
        }
    }

    /** Overload for resolveUsingWebView using raw URL parameters. */
    suspend fun resolveUsingWebView(
        url: String,
        referer: String? = null,
        method: String = "GET",
    ): String? {
        CookiesUtils.clearClearanceCookiesForHost(url.toHttpUrl())
        return resolveUsingWebView(
            request = requestCreator(method, url, referer = referer)
        ).first as? String
    }

    /**
     * Overload for intercepting requests and headers
     * @param requestCallBack asynchronously return matched requests by either interceptUrl or additionalUrls. If true, destroy WebView.
     * @return the final request (by interceptUrl) and all the collected urls (by additionalUrls).
     * */
    suspend fun resolveUsingWebView(
        url: String,
        referer: String? = null,
        method: String = "GET",
        completionStabilityDelay: kotlin.time.Duration = 5.seconds,
        maxTimeout: kotlin.time.Duration = 60.seconds,
        requestCallBack: (Request) -> Boolean = { false },
    ): Pair<Request?, List<Request>> {
        val result = resolveUsingWebView(
            request = requestCreator(method, url, referer = referer),
            requestCallBack = requestCallBack,
            completionStabilityDelay = completionStabilityDelay,
            maxTimeout = maxTimeout,
        )
        return (result.first as? Request) to result.second
    }

    /**
     * Resolves the Cloudflare challenge and optionally extracts content.
     * @param requestCallBack asynchronously return matched requests by either interceptUrl or additionalUrls. If true, destroy WebView.
     * @return the final request (by interceptUrl) and all the collected urls (by additionalUrls), or the extracted script String.
     * */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun resolveUsingWebView(
        request: Request,
        requestCallBack: (Request) -> Boolean = { false },
        completionStabilityDelay: kotlin.time.Duration = 5.seconds,
        maxTimeout: kotlin.time.Duration = 60.seconds,
    ): Pair<Any?, List<Request>> {
        val url = request.url.toString()
        val headers = request.headers
        println("Initial web-view request: $url")

        // We use a Deferred to wait for the WebView to signal completion (success or timeout)
        val deferredResponse = CompletableDeferred<Pair<Any?, List<Request>>>()
        var webView: WebView? = null
        val extraRequestList = mutableListOf<Request>()
        var fixedRequest: Request? = null
        var extractedResult: String? = null

        /** Reference to a delayed job used to wait for cookie rotation/stability before closing. */
        var stabilityJob: kotlinx.coroutines.Job? = null

        /** Safely tears down the WebView on the Main thread. */
        fun destroyWebView() {
            main {
                stabilityJob?.cancel()
                webView?.stopLoading()
                webView?.destroy()
                webView = null
                println("Destroyed webview")
            }
        }

        main {
            // Useful for debugging
            WebView.setWebContentsDebuggingEnabled(true)
            try {
                webView = WebView(
                    context
                        ?: throw RuntimeException("No base context in WebViewResolver")
                ).apply {
                    // Bare minimum to bypass captcha
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true

                    webViewUserAgent = settings.userAgentString
                    // Don't set user agent, setting user agent will make cloudflare break.
                    if (userAgent != null) {
                        settings.userAgentString = userAgent
                    }
                    // Blocks unnecessary images, remove if captcha fucks.
                    //settings.blockNetworkImage = true

                    // allow third-party cookies for turnstile/challenges
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                }

                class MyJavaScriptInterface {
                    @JavascriptInterface
                    fun onElementFound(html: String) {
                        if (html.isNotEmpty()) {
                            extractedResult = html
                            deferredResponse.complete(extractedResult to extraRequestList)
                        }
                    }
                }
                webView?.addJavascriptInterface(MyJavaScriptInterface(), "NativeAndroid")

                webView?.webViewClient = object : WebViewClient() {
                    /**
                     * Called for every sub-resource request (scripts, images, AJAX).
                     * We use this to block garbage, capture headers, and share the OkHttp state.
                     */
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest
                    ): WebResourceResponse? = runBlocking {
                        val webViewUrl = request.url.toString()
                        if (isBlockedTrackerUrl(webViewUrl)) {
                            return@runBlocking WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                ByteArrayInputStream(ByteArray(0))
                            )
                        }

                        println("Loading WebView URL: $webViewUrl")
                        val req = request.toRequest()

                        // Only retain browser hints from top-level navigations. Capturing
                        // every subresource here meant the last CSS/image/script request could
                        // overwrite the host profile with Sec-Fetch-Dest: style/image, then those
                        // unrelated values were replayed on every extension API request.
                        if (request.isForMainFrame &&
                            !webViewUrl.contains("/cdn-cgi/") &&
                            !webViewUrl.contains("cloudflare")
                        ) {
                            val browserHints = request.requestHeaders.filterKeys { key ->
                                val normalized = key.lowercase()
                                normalized == "accept-language" ||
                                    normalized.startsWith("sec-ch-ua")
                            }
                            val host = runCatching { URI(webViewUrl).host }.getOrNull()
                            if (!host.isNullOrBlank() && browserHints.isNotEmpty()) {
                                capturedHeaders[host.lowercase()] = browserHints
                            }
                        }

                        // Check if this request matches our target URL
                        if (interceptUrl?.containsMatchIn(webViewUrl) == true) {
                            fixedRequest = req
                            deferredResponse.complete(req to extraRequestList)
                            return@runBlocking null
                        }

                        // Track additional interesting URLs
                        if (additionalUrls.any { it.containsMatchIn(webViewUrl) }) {
                            extraRequestList.add(req)

                            // If callback returns true (e.g., "I found what I wanted"), signal completion
                            if (requestCallBack(req)) {
                                deferredResponse.complete(fixedRequest to extraRequestList)
                            }
                        }

                        val path = runCatching { URI(webViewUrl).path }.getOrNull() ?: ""
                        val extension = path.substringAfterLast('.', "").lowercase()

                        // Optionally route WebView requests through OkHttp to sync cookies/state
                        return@runBlocking try {
                            when {
                                blacklistedExtensions.contains(extension) || webViewUrl.endsWith("/favicon.ico") || webViewUrl.startsWith("wss://") ->
                                    WebResourceResponse("image/png", null, null)
                                webViewUrl.contains("recaptcha") || webViewUrl.contains("/cdn-cgi/") -> super.shouldInterceptRequest(view, request)
                                useOkhttp && request.method == "GET" -> app.get(webViewUrl, headers = request.requestHeaders).okhttpResponse.toWebResourceResponse()
                                useOkhttp && request.method == "POST" -> app.post(webViewUrl, headers = request.requestHeaders).okhttpResponse.toWebResourceResponse()
                                else -> super.shouldInterceptRequest(view, request)
                            }
                        } catch (e: Exception) {
                            null
                        }
                    }

                    /**
                     * Triggered when a page or frame finishes loading.
                     * We use this to detect bypass success and run auto-click automation scripts.
                     */
                    override fun onPageFinished(view: WebView?, finishUrl: String?) {
                        super.onPageFinished(view, finishUrl)
                        if (finishUrl == null) return
                        // WebView may report iframe completions through this callback too.
                        // Never treat a same-host iframe as completion of the top-level
                        // anti-bot page; wait for the actual page navigation to settle.
                        val topLevelUrl = view?.url
                        if (!topLevelUrl.isNullOrBlank() && topLevelUrl != finishUrl) return

                        if (requestCallBack(requestCreator("GET", finishUrl))) {
                            if (scriptToFinish == null) {
                                stabilityJob?.cancel()
                                stabilityJob = main {
                                    // Give browser-driven anti-bot scripts enough time to finish
                                    // before returning cookies/session state to the HTTP retry.
                                    delay(completionStabilityDelay)
                                    deferredResponse.complete(fixedRequest to extraRequestList)
                                }
                            }
                        }

                        scriptToFinish?.let {
                            view?.evaluateJavascript(it, null)
                        } ?: run {
                            val script = """
                                (function() {
                                    if (window.wasClicked) return;
                                    function tryClick() {
                                        var isCloudflarePage = document.querySelector('#challenge-form') || 
                                                               document.querySelector('#challenge-running') ||
                                                               document.querySelector('#cf-challenge-running') ||
                                                               document.querySelector('.cf-turnstile') ||
                                                               document.querySelector('[data-sitekey]') ||
                                                               document.querySelector('iframe[src*="challenges.cloudflare.com"]');
                                        if (!isCloudflarePage) return; 
                                        var cfToken = document.querySelector('[name="cf-turnstile-response"]')?.value 
                                                      || document.querySelector('#cf-chl-widget-multi-token')?.value;
                                        var submitButton = document.querySelector('#challenge-form button[type="submit"], .antibot-btn-success') 
                                                           || document.querySelector('#challenge-form input[type="submit"]');
                                        if (cfToken && submitButton) {
                                            window.wasClicked = true;
                                            submitButton.click();
                                        } else {
                                            if (!window.retryCount) window.retryCount = 0;
                                            if (window.retryCount < 15) { 
                                                window.retryCount++;
                                                setTimeout(tryClick, 1000);
                                            }
                                        }
                                    }
                                    tryClick();
                                })();
                            """.trimIndent()
                            view?.evaluateJavascript(script, null)
                        }
                    }

                    @android.annotation.SuppressLint("NewApi")
                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: android.webkit.RenderProcessGoneDetail?,
                    ): Boolean {
                        stabilityJob?.cancel()
                        runCatching {
                            (view?.parent as? android.view.ViewGroup)?.removeView(view)
                            view?.stopLoading()
                            view?.destroy()
                        }
                        if (webView === view) {
                            webView = null
                        }
                        deferredResponse.complete(null to extraRequestList)
                        return true
                    }
                }
                webView?.loadUrl(url, headers.toMap())
            } catch (e: Exception) {
                logError(e)
                deferredResponse.complete(null to emptyList())
            }
        }

        // Wait for the WebView to finish (bounded by maxTimeout)
        val result = withTimeoutOrNull(maxTimeout) {
            deferredResponse.await()
        }

        destroyWebView()
        return result ?: ((fixedRequest ?: extractedResult) to extraRequestList)
    }
}

/** Extension to convert a WebView request into an OkHttp Request. */
fun WebResourceRequest.toRequest(): Request {
    return requestCreator(
        this.method,
        this.url.toString(),
        this.requestHeaders,
    )
}

/** Extension to convert an OkHttp Response into a WebView-compatible WebResourceResponse. */
fun Response.toWebResourceResponse(): WebResourceResponse {
    val contentTypeValue = this.header("Content-Type")
    return if (contentTypeValue != null) {
        val found = WebViewResolver.CONTENT_TYPE_REGEX.find(contentTypeValue)
        val contentType = found?.groupValues?.getOrNull(1)?.ifBlank { null } ?: contentTypeValue
        val charset = found?.groupValues?.getOrNull(2)?.ifBlank { null }
        WebResourceResponse(contentType, charset, this.body.byteStream())
    } else {
        WebResourceResponse("application/octet-stream", null, this.body.byteStream())
    }
}