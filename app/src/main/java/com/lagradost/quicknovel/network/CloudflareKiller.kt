package com.lagradost.quicknovel.network

import android.util.Log
import android.webkit.CookieManager
import androidx.annotation.AnyThread
import com.lagradost.nicehttp.Requests.Companion.await
import com.lagradost.quicknovel.MainActivity.Companion.app
import com.lagradost.quicknovel.USER_AGENT
import com.lagradost.quicknovel.network.utils.CookiesUtils
import com.lagradost.quicknovel.network.utils.CookiesUtils.clearClearanceCookiesForHost
import com.lagradost.quicknovel.network.utils.CookiesUtils.getAllCookiesForUrl
import com.lagradost.quicknovel.network.utils.CookiesUtils.toCookieString
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

internal fun resolveCloudflareRecoveryUrl(
    requestUrl: String,
    method: String,
    referer: String?,
): String {
    val uri = runCatching { URI(requestUrl) }.getOrNull() ?: return requestUrl
    val path = uri.rawPath.orEmpty()
    val isNonGetOrApi = !method.equals("GET", ignoreCase = true) ||
        path.contains("/api/", ignoreCase = true)
    if (!isNonGetOrApi) return requestUrl

    val cleanReferer = referer?.trim()?.takeIf { candidate ->
        val refUri = runCatching { URI(candidate) }.getOrNull() ?: return@takeIf false
        val schemeOk = refUri.scheme.equals("http", ignoreCase = true) ||
            refUri.scheme.equals("https", ignoreCase = true)
        schemeOk &&
            refUri.host?.equals(uri.host, ignoreCase = true) == true &&
            !refUri.rawPath.orEmpty().contains("/api/", ignoreCase = true)
    }
    if (cleanReferer != null) return cleanReferer

    val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: "https"
    val authority = uri.rawAuthority?.takeIf { it.isNotBlank() } ?: uri.host.orEmpty()
    return if (authority.isNotBlank()) "$scheme://$authority/" else requestUrl
}

internal fun isCloudflareChallengeResponse(
    statusCode: Int,
    cfRay: String?,
    server: String?,
    cfMitigated: String?,
    location: String?,
    bodySample: String,
): Boolean {
    if (cfMitigated?.equals("challenge", ignoreCase = true) == true) return true
    val hasCloudflareHeaders =
        !cfRay.isNullOrBlank() ||
            server?.contains("cloudflare", ignoreCase = true) == true

    val lowerLocation = location.orEmpty().lowercase()
    if (lowerLocation.contains("/cdn-cgi/challenge") || lowerLocation.contains("/cdn-cgi/l/chk_")) {
        return true
    }

    val lowerBody = bodySample.lowercase()
    val hasStrictChallengeMarker =
        lowerBody.contains("cf-browser-verification") ||
            lowerBody.contains("_cf_chl_opt") ||
            lowerBody.contains("/cdn-cgi/challenge-platform") ||
            lowerBody.contains("cf-challenge-running") ||
            lowerBody.contains("id=\"challenge-form\"") ||
            lowerBody.contains("id='challenge-form'") ||
            lowerBody.contains("id=\"challenge-running\"") ||
            lowerBody.contains("id='challenge-running'") ||
            lowerBody.contains("cf-turnstile") ||
            lowerBody.contains("challenges.cloudflare.com") ||
            lowerBody.contains("<title>attention required! | cloudflare") ||
            lowerBody.contains("<title>just a moment") ||
            lowerBody.contains("<title>one moment") ||
            lowerBody.contains("<title>checking your browser") ||
            lowerBody.contains("<title>un momento")

    val hasChallengeProse =
        hasStrictChallengeMarker ||
            lowerBody.contains("checking your browser") ||
            lowerBody.contains("just a moment") ||
            lowerBody.contains("attention required! | cloudflare") ||
            lowerBody.contains("one moment...") ||
            lowerBody.contains("un momento…") ||
            lowerBody.contains("verifying access") ||
            lowerBody.contains("confirm you're human") ||
            lowerBody.contains("confirm you’re human") ||
            lowerBody.contains("please complete the turnstile")

    if (statusCode in setOf(403, 503, 520) && (hasCloudflareHeaders || hasChallengeProse)) {
        return true
    }
    if (statusCode == 429 && hasChallengeProse) {
        return true
    }

    // On 2xx/3xx responses, never flag prose strings or generic /cdn-cgi/ paths
    // (such as /cdn-cgi/l/email-protection or /cdn-cgi/rum) as a challenge.
    return hasStrictChallengeMarker
}

/**
 * Interceptor designed to bypass Cloudflare and Turnstile protections.
 * It detects challenges and uses a hidden WebView to solve them and capture the resulting session.
 */
@AnyThread
class CloudflareKiller : Interceptor {
    companion object {
        const val TAG = "CloudflareKiller"
        private val mutex = Mutex() // Ensures only one bypass runs at a time
        private val ANDROID_WEBVIEW_BRAND_REGEX = Regex(""",?\s*"Android WebView";v="[^"]*"""")
        private val CLEAR_OR_CLICK_SCRIPT = """
            (function() {
                if (window.__qnBypassStarted) return;
                window.__qnBypassStarted = true;
                var clearTicks = 0;
                var checks = 0;
                function tick() {
                    checks++;
                    var isChallenge = !!(
                        document.querySelector('#challenge-form, #challenge-running, #cf-challenge-running, .cf-turnstile, [data-sitekey], iframe[src*="challenges.cloudflare.com"]') ||
                        (document.title || '').toLowerCase().indexOf('just a moment') !== -1 ||
                        (document.title || '').toLowerCase().indexOf('attention required') !== -1 ||
                        ((document.body && document.body.innerText ? document.body.innerText.slice(0, 1500) : '').toLowerCase().indexOf('verifying access') !== -1) ||
                        ((document.body && document.body.innerText ? document.body.innerText.slice(0, 1500) : '').toLowerCase().indexOf("confirm you're human") !== -1) ||
                        ((document.body && document.body.innerText ? document.body.innerText.slice(0, 1500) : '').toLowerCase().indexOf('please complete the turnstile') !== -1)
                    );
                    if (isChallenge) {
                        clearTicks = 0;
                        var cfToken = document.querySelector('[name="cf-turnstile-response"]')?.value
                            || document.querySelector('#cf-chl-widget-multi-token')?.value;
                        var submitButton = document.querySelector('#challenge-form button[type="submit"], .antibot-btn-success')
                            || document.querySelector('#challenge-form input[type="submit"]');
                        if (cfToken && submitButton && !window.wasClicked) {
                            window.wasClicked = true;
                            submitButton.click();
                        }
                    } else if (document.readyState === 'complete') {
                        clearTicks++;
                        if (clearTicks >= 2) {
                            if (typeof NativeAndroid !== 'undefined' && NativeAndroid.onElementFound) {
                                NativeAndroid.onElementFound('CLEAR');
                            }
                            return;
                        }
                    }
                    if (checks < 32) {
                        setTimeout(tick, 500);
                    }
                }
                setTimeout(tick, 450);
            })();
        """.trimIndent()
    }

    /** In-memory cache for cookies associated with each host*/
    val savedCookies = ConcurrentHashMap<String, Map<String, String>>()

    override fun intercept(chain: Interceptor.Chain): Response = runBlocking {
        val request = chain.request()
        val url = request.url.toString()
        val host = request.url.host

        val isFenrirApiRequest = host.endsWith("fenrirealm.com", ignoreCase = true) &&
            request.url.encodedPath.contains("/api/new/v2/chapters/", ignoreCase = true)
        if (com.lagradost.quicknovel.BaseApplication.context != null &&
            WebViewResolver.shouldPreferWebViewFetch(host) &&
            (!host.endsWith("fenrirealm.com", ignoreCase = true) || isFenrirApiRequest)
        ) {
            executeViaWebViewAsOkHttpResponse(request)?.let { wvResponse ->
                if (!looksLikeCloudflareChallenge(wvResponse)) {
                    return@runBlocking wvResponse
                }
                wvResponse.close()
                WebViewResolver.clearHostRequiresWebViewFetch(host)
            }
        }

        // Only replay browser fingerprint/cookies ahead of the first attempt when we have real
        // captured cookies for this host; never leak `; wv` User-Agent on clean hosts.
        val initialCookies = savedCookies[host]?.takeIf { it.isNotEmpty() } ?: getAllCookiesForUrl(url)
        if (initialCookies.isNotEmpty()) {
            val response = proceed(request, initialCookies)
            if (!looksLikeCloudflareChallenge(response)) return@runBlocking response

            // Only clear saved CF clearance if it was invalidated; keep session/read cookies intact
            response.close()
            if (initialCookies.containsKey("cf_clearance")) {
                clearClearanceCookiesForHost(request.url)
                savedCookies.remove(host)
            }
        } else {
            // Try the request normally. Only invoke WebView bypass when the response looks like a challenge.
            val initialResponse = chain.proceed(request)
            if (!looksLikeCloudflareChallenge(initialResponse)) return@runBlocking initialResponse
            initialResponse.close()
        }

        // Bypass needed. Locked section to prevent multiple WebViews from opening
        mutex.withLock {
            val currentCookies = savedCookies[host]?.takeIf { it.isNotEmpty() } ?: getAllCookiesForUrl(url)
            if (currentCookies.isNotEmpty() && currentCookies != initialCookies) {
                val response = proceed(request, currentCookies)
                if (!looksLikeCloudflareChallenge(response)) return@runBlocking response

                response.close()
                if (currentCookies.containsKey("cf_clearance")) {
                    clearClearanceCookiesForHost(request.url)
                    savedCookies.remove(host)
                }
            }

            Log.d(TAG, "Resolving Cloudflare for $host...")
            val bypassResponse = bypassCloudflare(request)

            if (bypassResponse != null) {
                if (!looksLikeCloudflareChallenge(bypassResponse)) {
                    Log.d(TAG, "Succeeded bypassing cloudflare: ${request.url}")
                    return@runBlocking bypassResponse
                }
                bypassResponse.close()
            }

            if (com.lagradost.quicknovel.BaseApplication.context != null &&
                (!host.endsWith("fenrirealm.com", ignoreCase = true) || isFenrirApiRequest)
            ) {
                executeViaWebViewAsOkHttpResponse(request)?.let { wvResponse ->
                    if (!looksLikeCloudflareChallenge(wvResponse)) {
                        WebViewResolver.markHostRequiresWebViewFetch(host)
                        return@runBlocking wvResponse
                    }
                    wvResponse.close()
                }
            }
        }

        val latestCookies = savedCookies[host]?.takeIf { it.isNotEmpty() } ?: getAllCookiesForUrl(url)
        val finalResponse = if (latestCookies.isNotEmpty()) {
            proceed(request, latestCookies)
        } else {
            chain.proceed(request)
        }
        if (looksLikeCloudflareChallenge(finalResponse)) {
            finalResponse.close()
            if (com.lagradost.quicknovel.BaseApplication.context != null &&
                (!host.endsWith("fenrirealm.com", ignoreCase = true) || isFenrirApiRequest)
            ) {
                executeViaWebViewAsOkHttpResponse(request)?.let { wvResponse ->
                    if (!looksLikeCloudflareChallenge(wvResponse)) {
                        WebViewResolver.markHostRequiresWebViewFetch(host)
                        return@runBlocking wvResponse
                    }
                    wvResponse.close()
                }
            }
            val recoveryUrl = resolveCloudflareRecoveryUrl(
                requestUrl = url,
                method = request.method,
                referer = request.header("Referer"),
            )
            throw CloudflareChallengeException(
                url = recoveryUrl,
                host = host,
                message = "Cloudflare verification required for $host. Tap 'Open verification' to continue.",
            )
        }
        return@runBlocking finalResponse
    }

    private suspend fun executeViaWebViewAsOkHttpResponse(request: Request): Response? {
        val url = request.url.toString()
        val recoveryUrl = resolveCloudflareRecoveryUrl(
            requestUrl = url,
            method = request.method,
            referer = request.header("Referer"),
        )
        val headerMap = buildMap<String, String> {
            request.headers.forEach { (k, v) -> put(k, v) }
        }
        val bodyBytes = request.body?.let { body ->
            runCatching {
                val buffer = okio.Buffer()
                body.writeTo(buffer)
                buffer.readByteArray()
            }.getOrNull()
        }
        val wvResult = WebViewResolver.executeHttpViaWebView(
            url = url,
            method = request.method,
            headers = headerMap,
            bodyBytes = bodyBytes,
            recoveryUrl = recoveryUrl,
        ) ?: return null

        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_2)
            .code(wvResult.statusCode)
            .message(wvResult.statusText.ifBlank { wvResult.statusCode.toString() })
        wvResult.headers.forEach { (k, v) ->
            if (!k.equals("content-encoding", ignoreCase = true) &&
                !k.equals("content-length", ignoreCase = true) &&
                !k.equals("transfer-encoding", ignoreCase = true)
            ) {
                builder.addHeader(k, v)
            }
        }
        val mediaType = wvResult.contentType
            ?.let { runCatching { it.toMediaTypeOrNull() }.getOrNull() }
            ?: "text/html; charset=utf-8".toMediaTypeOrNull()
        val responseBody = wvResult.bodyBytes.toResponseBody(mediaType)
        return builder.body(responseBody).build()
    }

    private fun looksLikeCloudflareChallenge(response: Response): Boolean {
        val bodySample = runCatching {
            response.peekBody(1024 * 10).string()
        }.getOrDefault("")

        return isCloudflareChallengeResponse(
            statusCode = response.code,
            cfRay = response.header("cf-ray"),
            server = response.header("server"),
            cfMitigated = response.header("cf-mitigated"),
            location = response.header("location"),
            bodySample = bodySample,
        )
    }

    /**
     * Reconstructs the request to mirror the captured WebView session when CF/session
     * clearance cookies exist, without overwriting API/image Accept headers or forcing
     * `; wv` User-Agent when no clearance cookie is present.
     */
    private suspend fun proceed(request: Request, cookiesMap: Map<String, String>): Response {
        val host = request.url.host
        val requestCookies = request.headers.values("Cookie")
            .flatMap { header -> CookiesUtils.parseCookieMap(header).entries }
            .associate { it.key to it.value }
        val finalCookies = (cookiesMap + requestCookies).filter {
            it.key.isNotBlank() && it.value.isNotBlank()
        }
        val hasClearanceCookie = finalCookies.containsKey("cf_clearance") ||
            finalCookies.containsKey("fr_read")

        val ua = if (hasClearanceCookie) {
            WebViewResolver.webViewUserAgent
                ?: WebViewResolver.getWebViewUserAgent()
                ?: request.header("User-Agent")
                ?: USER_AGENT
        } else {
            request.header("User-Agent") ?: USER_AGENT
        }
        val captured = if (hasClearanceCookie) {
            WebViewResolver.capturedHeaders[host.lowercase()] ?: emptyMap()
        } else {
            emptyMap()
        }

        val builder = Headers.Builder()
        captured.filter { it.key.lowercase().startsWith("sec-ch-ua") }.forEach { (k, v) ->
            val masked = v.replace(ANDROID_WEBVIEW_BRAND_REGEX, "")
                .replace("Android WebView", "Chromium")
                .trimStart(',', ' ')
            if (masked.isNotBlank()) {
                builder.add(k, masked)
            }
        }
        builder.add("User-Agent", ua)

        val encodedPath = request.url.encodedPath.lowercase()
        val defaultAccept = when {
            encodedPath.contains("/api/v2/img") ||
                encodedPath.endsWith(".png") ||
                encodedPath.endsWith(".jpg") ||
                encodedPath.endsWith(".jpeg") ||
                encodedPath.endsWith(".webp") ||
                encodedPath.endsWith(".avif") ||
                encodedPath.endsWith(".gif") ->
                "image/avif,image/webp,image/apng,image/png,image/jpeg,*/*;q=0.8"
            encodedPath.contains("/api/") || encodedPath.endsWith(".json") ->
                "application/json, text/plain, */*"
            else ->
                "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8"
        }
        val acceptHeader = request.header("Accept") ?: defaultAccept
        builder.add("Accept", acceptHeader)

        val explicitOrigin = request.header("Origin")
        if (!explicitOrigin.isNullOrBlank()) {
            builder.add("Origin", explicitOrigin)
        } else if (!request.method.equals("GET", ignoreCase = true) &&
            !request.method.equals("HEAD", ignoreCase = true)
        ) {
            builder.add("Origin", "${request.url.scheme}://${request.url.host}")
        }

        captured.filter { it.key.lowercase().startsWith("sec-fetch-") }.forEach { (k, v) ->
            builder.add(k, v)
        }
        val referer = request.header("Referer")
            ?: captured["Referer"]
            ?: if (defaultAccept.startsWith("text/html")) "${request.url.scheme}://${request.url.host}/" else null
        if (!referer.isNullOrBlank()) {
            builder.add("Referer", referer)
        }
        builder.add(
            "Accept-Language",
            request.header("Accept-Language") ?: captured["Accept-Language"] ?: "en-US,en;q=0.9",
        )

        if (finalCookies.isNotEmpty()) {
            builder.add("Cookie", finalCookies.toCookieString())
        }

        val usedKeys = builder.build().names()
        request.headers.forEach { (k, v) ->
            if (usedKeys.none { it.equals(k, ignoreCase = true) }) {
                builder.add(k, v)
            }
        }

        return app.baseClient.newCall(
            request.newBuilder()
                .headers(builder.build())
                .build()
        ).await()
    }

    /** Invokes the WebView to solve the challenge and extract new cookies*/
    private suspend fun bypassCloudflare(request: Request): Response? {
        val url = request.url.toString()
        val host = request.url.host
        val recoveryUrl = resolveCloudflareRecoveryUrl(
            requestUrl = url,
            method = request.method,
            referer = request.header("Referer"),
        )
        val cookiesBefore = getAllCookiesForUrl(recoveryUrl) + getAllCookiesForUrl(url)
        val clearanceBefore = cookiesBefore["cf_clearance"]

        Log.d(TAG, "Loading webview to solve cloudflare for $recoveryUrl (source=${request.method} ${request.url})")
        val resolved = WebViewResolver(
            interceptUrl = null,
            userAgent = null,
            useOkhttp = false,
            scriptToFinish = CLEAR_OR_CLICK_SCRIPT,
        ).resolveUsingWebView(
            request = com.lagradost.nicehttp.requestCreator("GET", recoveryUrl),
            requestCallBack = { req ->
                val current = getAllCookiesForUrl(req.url.toString())
                val newClearance = current["cf_clearance"]
                !newClearance.isNullOrBlank() && newClearance != clearanceBefore
            },
            completionStabilityDelay = 1.5.seconds,
            maxTimeout = 16.seconds,
        )

        val cookies = getAllCookiesForUrl(recoveryUrl) + getAllCookiesForUrl(url)
        val gainedNewCookie = cookies.isNotEmpty() && (
            cookies["cf_clearance"]?.let { it.isNotBlank() && it != clearanceBefore } == true ||
                cookies != cookiesBefore
            )
        val loadedCleanPage = (resolved.first as? String) == "CLEAR"
        if (!loadedCleanPage && !cookies.containsKey("cf_clearance") && !gainedNewCookie) return null
        if (cookies.isNotEmpty()) {
            savedCookies[host] = cookies
        }
        return proceed(request, cookies)
    }
}