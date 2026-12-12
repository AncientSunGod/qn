package com.lagradost.quicknovel.extensions

import android.webkit.CookieManager
import com.lagradost.nicehttp.ignoreAllSSLErrors
import com.lagradost.quicknovel.network.WebViewResolver
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds


/**
 * Cloudflare commonly returns 403/520 for browser challenges. Some zones return
 * 503 instead; only treat that as a challenge when Cloudflare identifies the response.
 * A generic origin 503 should not open a browser session unnecessarily.
 */
internal fun shouldAttemptCloudflareRecovery(
    statusCode: Int,
    serverHeader: String?,
    cfRayHeader: String?,
    cfMitigatedHeader: String?,
): Boolean {
    if (cfMitigatedHeader?.equals("challenge", ignoreCase = true) == true) return true
    if (statusCode == 403 || statusCode == 520) return true
    if (statusCode != 503) return false
    return serverHeader?.contains("cloudflare", ignoreCase = true) == true ||
        !cfRayHeader.isNullOrBlank()
}

internal fun resolveExtensionCloudflareRecoveryUrl(
    requestUrl: String,
    method: String,
    referer: String?,
): String {
    val parsed = runCatching { URI(requestUrl) }.getOrNull() ?: return requestUrl
    val path = parsed.rawPath.orEmpty()
    val needsHtmlPage = !method.equals("GET", ignoreCase = true) ||
        path.contains("/api/", ignoreCase = true)
    if (!needsHtmlPage) return requestUrl

    val safeReferer = referer?.trim()?.takeIf { candidate ->
        val refUri = runCatching { URI(candidate) }.getOrNull() ?: return@takeIf false
        val schemeOk = refUri.scheme.equals("http", ignoreCase = true) ||
            refUri.scheme.equals("https", ignoreCase = true)
        schemeOk &&
            refUri.host?.equals(parsed.host, ignoreCase = true) == true &&
            !refUri.rawPath.orEmpty().contains("/api/", ignoreCase = true)
    }
    if (safeReferer != null) return safeReferer

    val scheme = parsed.scheme?.takeIf { it.isNotBlank() } ?: "https"
    val authority = parsed.rawAuthority?.takeIf { it.isNotBlank() } ?: parsed.host.orEmpty()
    return if (authority.isNotBlank()) "$scheme://$authority/" else requestUrl
}

/**
 * Bounded HTTP helper used by the restricted extension host bridge.
 *
 * This deliberately has no Android Context or app-network objects. The JS bridge limits
 * calls and restricts requests to the site host plus public API hosts explicitly referenced
 * by the downloaded bundle; this remains a compatibility boundary, not process isolation.
 */
object ExtensionHttpClient {
    private const val CLOUDFLARE_PREFS = "quicknovel_extension_network"
    private const val CLOUDFLARE_RECOVERY_KEY = "cloudflare_recovery_enabled"

    fun isCloudflareRecoveryEnabled(): Boolean =
        com.lagradost.quicknovel.BaseApplication.context
            ?.getSharedPreferences(CLOUDFLARE_PREFS, android.content.Context.MODE_PRIVATE)
            ?.getBoolean(CLOUDFLARE_RECOVERY_KEY, true) ?: true

    fun setCloudflareRecoveryEnabled(enabled: Boolean) {
        com.lagradost.quicknovel.BaseApplication.context
            ?.getSharedPreferences(CLOUDFLARE_PREFS, android.content.Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(CLOUDFLARE_RECOVERY_KEY, enabled)
            ?.apply()
    }

    data class TextResponse(
        val url: String,
        val statusCode: Int,
        val contentType: String?,
        val body: String,
        val statusText: String = "",
        val headers: Map<String, String> = emptyMap(),
        val bodyBytes: ByteArray = body.toByteArray(Charsets.UTF_8),
    )

    private const val CONNECT_TIMEOUT_MS = 8_000L
    private const val READ_TIMEOUT_MS = 12_000L
    private const val MAX_REDIRECTS = 5
    private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
    private const val MAX_REQUEST_BYTES = 256 * 1024
    private const val MAX_HEADER_VALUE_LENGTH = 2_000

    private val sharedHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .ignoreAllSSLErrors()
            .build()
    }

    private val allowedRequestHeaders = setOf(
        "accept",
        "accept-language",
        "user-agent",
        "referer",
        "referrer",
        "authorization",
        "cookie",
        "origin",
        "content-type",
        "accept-encoding",
        "x-requested-with",
        "x-csrf-token",
        "x-api-key",
        "x-auth-token",
        "x-client",
        "x-goog-api-key",
        "x-grpc-web",
        "grpc-accept-encoding",
        "x-accepts-encrypted-content",
        "baggage",
        "sentry-trace",
        "cache-control",
        "pragma",
        "sec-ch-ua",
        "sec-ch-ua-mobile",
        "sec-ch-ua-platform",
        "sec-fetch-dest",
        "sec-fetch-mode",
        "sec-fetch-site",
        "sec-fetch-user",
        "upgrade-insecure-requests",
    )

    internal fun isAllowedExtensionRequestHeader(name: String): Boolean =
        name.lowercase(Locale.ROOT) in allowedRequestHeaders

    /**
     * Fetches text from HTTP(S), enforcing a redirect count and response-size limit.
     * Call from an IO/worker thread. Only a small set of ordinary request headers
     * are accepted; hop-by-hop and arbitrary headers are blocked. Credential headers
     * are only forwarded when the extension bundle explicitly asks for them.
     */
    fun getText(
        rawUrl: String,
        headers: Map<String, String> = emptyMap(),
        allowedHosts: Set<String>? = null,
    ): Result<TextResponse> = requestText(
        rawUrl = rawUrl,
        method = "GET",
        headers = headers,
        allowedHosts = allowedHosts,
    )

    /**
     * Executes a bounded HTTP request (GET, HEAD, POST, PUT, DELETE, or PATCH).
     */
    fun requestText(
        rawUrl: String,
        method: String = "GET",
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
        allowedHosts: Set<String>? = null,
        responseEncoding: String? = null,
        bodyBytes: ByteArray? = null,
    ): Result<TextResponse> = runCatching {
        var currentUrl = validateUrl(rawUrl, allowedHosts)
        var currentMethod = method.trim().uppercase(Locale.ROOT)
        var currentBody = bodyBytes ?: body?.toByteArray(Charsets.UTF_8)
        require(currentMethod in setOf("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH")) {
            "Unsupported extension HTTP method: $currentMethod"
        }
        require((currentMethod != "GET" && currentMethod != "HEAD") || currentBody == null) {
            "$currentMethod requests may not include a request body."
        }
        require(currentBody == null || currentBody.size <= MAX_REQUEST_BYTES) {
            "Extension request body exceeds the 256 KB limit."
        }

        val safeHeaders = buildMap {
            headers.entries.forEach { (rawKey, rawValue) ->
                val lower = rawKey.lowercase(Locale.ROOT)
                if (lower in allowedRequestHeaders && lower != "user-agent") {
                    val normalizedKey = if (lower == "referrer") "Referer" else rawKey
                    put(normalizedKey, rawValue.take(MAX_HEADER_VALUE_LENGTH))
                }
            }
        }

        val callerUa = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
            ?.trim()
            ?.takeIf {
                it.isNotBlank() &&
                    !it.contains('\r') &&
                    !it.contains('\n') &&
                    !it.contains("; wv", ignoreCase = true)
            }
            ?.take(MAX_HEADER_VALUE_LENGTH)

        var webViewRecoveryAttempted = false
        var collapsedDoubleSlash = false
        var rateLimitRetries = 0
        repeat(MAX_REDIRECTS + 6) { redirectIndex ->
            val parsedUrl = URL(currentUrl)
            val requestHost = parsedUrl.host.lowercase(Locale.ROOT)
            val webViewCookies = runCatching {
                CookieManager.getInstance().getCookie(currentUrl)
            }.getOrNull()
            val hasWebViewBoundCookie = !webViewCookies.isNullOrBlank() && (
                webViewCookies.contains("cf_clearance=", ignoreCase = true) ||
                    webViewCookies.contains("fr_read=", ignoreCase = true)
                )

            // Build headers consistent with either the active WebView clearance cookie or
            // standard desktop Chrome TLS/HTTP2 identity. Sending `; wv` from Java's TLS stack
            // without a WebView session triggers immediate WAF/Cloudflare rejections.
            val effectiveUserAgent = if (hasWebViewBoundCookie) {
                WebViewResolver.webViewUserAgent?.takeIf { it.isNotBlank() }
                    ?: com.lagradost.quicknovel.USER_AGENT
            } else {
                callerUa ?: com.lagradost.quicknovel.USER_AGENT
            }

            val browserHeaders = if (hasWebViewBoundCookie) {
                WebViewResolver.capturedHeaders[requestHost]
                    .orEmpty()
                    .filterKeys {
                        val normalized = it.lowercase(Locale.ROOT)
                        normalized in allowedRequestHeaders &&
                            normalized != "cookie" &&
                            normalized != "user-agent"
                    }
            } else {
                emptyMap()
            }

            val effectiveHeaders = browserHeaders + safeHeaders
            val requestOrigin = "${parsedUrl.protocol}://${parsedUrl.host}"
            val callerReferer = effectiveHeaders.entries
                .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
                ?.value
            val callerRefererOrigin = callerReferer?.let { ref ->
                runCatching { URL(ref).let { "${it.protocol}://${it.host}" } }.getOrNull()
            }
            val hasExplicitAccept = effectiveHeaders.keys.any { it.equals("Accept", ignoreCase = true) }
            val hasExplicitAcceptLanguage = effectiveHeaders.keys.any { it.equals("Accept-Language", ignoreCase = true) }
            val hasExplicitOrigin = effectiveHeaders.keys.any { it.equals("Origin", ignoreCase = true) }

            val requestHeadersBuilder = Headers.Builder()
            requestHeadersBuilder["User-Agent"] = effectiveUserAgent
            if (!hasExplicitAccept) {
                requestHeadersBuilder["Accept"] = defaultAcceptHeaderForUrl(parsedUrl, currentMethod)
            }
            if (!hasExplicitAcceptLanguage) {
                requestHeadersBuilder["Accept-Language"] = "en-US,en;q=0.9"
            }
            if (callerReferer == null) {
                requestHeadersBuilder["Referer"] = "$requestOrigin/"
            }
            if (!hasExplicitOrigin && currentMethod != "GET" && currentMethod != "HEAD") {
                val derivedOrigin = when {
                    callerRefererOrigin != null && !callerRefererOrigin.equals(requestOrigin, ignoreCase = true) ->
                        callerRefererOrigin
                    callerRefererOrigin == null || callerRefererOrigin.equals(requestOrigin, ignoreCase = true) ->
                        requestOrigin
                    else -> null
                }
                if (derivedOrigin != null && (currentMethod == "POST" || currentMethod == "PUT" || derivedOrigin.equals(requestOrigin, ignoreCase = true))) {
                    requestHeadersBuilder["Origin"] = derivedOrigin
                }
            }
            if (!webViewCookies.isNullOrBlank() &&
                safeHeaders.keys.none { it.equals("Cookie", ignoreCase = true) }
            ) {
                requestHeadersBuilder["Cookie"] = webViewCookies
            }
            effectiveHeaders.forEach { (key, value) ->
                if (!value.contains('\r') && !value.contains('\n')) {
                    requestHeadersBuilder[key] = value
                }
            }

            // Fast path: if this host recently required Chromium in-page fetch() (for example
            // Cloudflare passed CLEAR inside WebView without issuing portable cookies), run inside
            // the warm same-origin WebView session directly instead of hitting another 403.
            val canUseWebViewBridge = allowedHosts != null &&
                isCloudflareRecoveryEnabled() &&
                com.lagradost.quicknovel.BaseApplication.context != null &&
                !requestHost.endsWith("fenrirealm.com", ignoreCase = true)
            if (canUseWebViewBridge &&
                !webViewRecoveryAttempted &&
                WebViewResolver.shouldPreferWebViewFetch(requestHost)
            ) {
                val recoveryUrl = resolveExtensionCloudflareRecoveryUrl(
                    requestUrl = currentUrl,
                    method = currentMethod,
                    referer = callerReferer,
                )
                val wvResponse = executeViaWebViewBridge(
                    url = currentUrl,
                    method = currentMethod,
                    headers = effectiveHeaders,
                    bodyBytes = currentBody,
                    recoveryUrl = recoveryUrl,
                    responseEncoding = responseEncoding,
                )
                if (wvResponse != null) {
                    val isWvChallenge = com.lagradost.quicknovel.network.isCloudflareChallengeResponse(
                        statusCode = wvResponse.statusCode,
                        cfRay = wvResponse.headers["cf-ray"],
                        server = wvResponse.headers["server"],
                        cfMitigated = wvResponse.headers["cf-mitigated"],
                        location = wvResponse.headers["location"],
                        bodySample = wvResponse.body.take(8192),
                    )
                    if (!isWvChallenge && wvResponse.statusCode > 0) {
                        return Result.success(wvResponse)
                    }
                    WebViewResolver.clearHostRequiresWebViewFetch(requestHost)
                }
            }

            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .headers(requestHeadersBuilder.build())
            val needsBody = currentMethod in setOf("POST", "PUT", "PATCH") ||
                (currentMethod == "DELETE" && currentBody != null)
            if (needsBody) {
                val contentType = effectiveHeaders.entries
                    .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                    ?.value
                    ?: "application/octet-stream"
                val bytes = currentBody ?: ByteArray(0)
                reqBuilder.method(currentMethod, bytes.toRequestBody(contentType.toMediaTypeOrNull()))
            } else {
                reqBuilder.method(currentMethod, null)
            }

            sharedHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                val status = response.code
                val responseUrl = response.request.url.toString()
                storeResponseCookies(response, currentUrl)

                val currentPath = runCatching { URL(currentUrl).path }.getOrNull().orEmpty()
                if (status == 404 && !collapsedDoubleSlash && currentPath.contains("//")) {
                    collapsedDoubleSlash = true
                    val normalizedPath = collapseDuplicateSlashes(currentPath)
                    val queryPart = parsedUrl.query?.let { "?$it" }.orEmpty()
                    val portPart = if (parsedUrl.port != -1) ":${parsedUrl.port}" else ""
                    val fixedUrl = "${parsedUrl.protocol}://${parsedUrl.host}$portPart$normalizedPath$queryPart"
                    currentUrl = validateUrl(fixedUrl, allowedHosts)
                    return@repeat
                }

                val isCloudflareChallenge = shouldAttemptCloudflareRecovery(
                    statusCode = status,
                    serverHeader = response.header("Server"),
                    cfRayHeader = response.header("CF-Ray"),
                    cfMitigatedHeader = response.header("cf-mitigated"),
                )
                if (status == 429 && !isCloudflareChallenge && rateLimitRetries < 2) {
                    rateLimitRetries += 1
                    val retryAfterSec = response.header("Retry-After")?.trim()?.toLongOrNull()
                    val delayMs = (retryAfterSec?.times(1000L) ?: (1500L * rateLimitRetries))
                        .coerceIn(500L, 5000L)
                    Thread.sleep(delayMs)
                    return@repeat
                }

                if (isCloudflareChallenge &&
                    isCloudflareRecoveryEnabled() &&
                    !webViewRecoveryAttempted &&
                    allowedHosts != null
                ) {
                    webViewRecoveryAttempted = true
                    val recoveryUrl = resolveExtensionCloudflareRecoveryUrl(
                        requestUrl = currentUrl,
                        method = currentMethod,
                        referer = callerReferer,
                    )
                    val isFenrirApiRequest = requestHost.endsWith("fenrirealm.com", ignoreCase = true) &&
                        currentUrl.contains("/api/new/v2/chapters/", ignoreCase = true)
                    if (!requestHost.endsWith("fenrirealm.com", ignoreCase = true) || isFenrirApiRequest) {
                        val wvResponse = executeViaWebViewBridge(
                            url = currentUrl,
                            method = currentMethod,
                            headers = effectiveHeaders,
                            bodyBytes = currentBody,
                            recoveryUrl = recoveryUrl,
                            responseEncoding = responseEncoding,
                        )
                        if (wvResponse != null) {
                            val isWvChallenge = com.lagradost.quicknovel.network.isCloudflareChallengeResponse(
                                statusCode = wvResponse.statusCode,
                                cfRay = wvResponse.headers["cf-ray"],
                                server = wvResponse.headers["server"],
                                cfMitigated = wvResponse.headers["cf-mitigated"],
                                location = wvResponse.headers["location"],
                                bodySample = wvResponse.body.take(8192),
                            )
                            if (!isWvChallenge && wvResponse.statusCode > 0) {
                                WebViewResolver.markHostRequiresWebViewFetch(requestHost)
                                return Result.success(wvResponse)
                            }
                        }
                    } else if (attemptWebViewSessionRecovery(currentUrl, recoveryUrl)) {
                        return@repeat
                    }
                    throw com.lagradost.quicknovel.network.CloudflareChallengeException(
                        url = recoveryUrl,
                        host = requestHost,
                        message = "Cloudflare verification required for $requestHost. Tap 'Open verification' to continue.",
                    )
                }

                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    val location = response.header("Location")
                        ?: throw IllegalStateException("Extension request returned a redirect without a location.")
                    if (redirectIndex >= MAX_REDIRECTS) {
                        throw IllegalStateException("Extension request exceeded the redirect limit.")
                    }
                    val nextUrl = URL(currentUrl).toURI().resolve(location).toString()
                    require(!(URL(currentUrl).protocol.equals("https", ignoreCase = true) &&
                        !URL(nextUrl).protocol.equals("https", ignoreCase = true))) {
                        "HTTPS extension requests may not redirect to HTTP."
                    }
                    if (status == 303 || ((status == 301 || status == 302) && currentMethod == "POST")) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                    currentUrl = validateUrl(nextUrl, allowedHosts)
                    return@repeat
                }

                val respBodyBytes = if (currentMethod == "HEAD") {
                    ByteArray(0)
                } else {
                    val bodyStream = response.body.byteStream()
                    bodyStream.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_RESPONSE_BYTES) {
                                "Extension response exceeds the 8 MB limit."
                            }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    } ?: ByteArray(0)
                }

                val contentType = response.header("Content-Type")
                val responseHeaders = response.headers.names().associate { headerName ->
                    headerName.lowercase(Locale.ROOT) to response.headers.values(headerName)
                        .firstOrNull().orEmpty().take(MAX_HEADER_VALUE_LENGTH)
                }
                val bodyText = decodeText(respBodyBytes, responseEncoding, contentType)
                val bodySample = bodyText.take(8192)
                val isBodyChallenge = com.lagradost.quicknovel.network.isCloudflareChallengeResponse(
                    statusCode = status,
                    cfRay = responseHeaders["cf-ray"],
                    server = responseHeaders["server"],
                    cfMitigated = responseHeaders["cf-mitigated"],
                    location = responseHeaders["location"],
                    bodySample = bodySample,
                )
                val isFenrirPowGate = requestHost.endsWith("fenrirealm.com", ignoreCase = true) &&
                    status == 200 &&
                    (
                        (bodySample.contains("\"content_format\":\"locked\"", ignoreCase = true) &&
                            bodySample.contains("\"price\":0")) ||
                            (bodySample.contains("verifying access", ignoreCase = true) &&
                                !bodySample.contains("reader-area", ignoreCase = true))
                        )
                if ((isBodyChallenge || isFenrirPowGate) &&
                    isCloudflareRecoveryEnabled() &&
                    !webViewRecoveryAttempted &&
                    allowedHosts != null
                ) {
                    webViewRecoveryAttempted = true
                    val recoveryUrl = resolveExtensionCloudflareRecoveryUrl(
                        requestUrl = currentUrl,
                        method = currentMethod,
                        referer = callerReferer,
                    )
                    val isFenrirApiRequest = requestHost.endsWith("fenrirealm.com", ignoreCase = true) &&
                        currentUrl.contains("/api/new/v2/chapters/", ignoreCase = true)
                    if (!requestHost.endsWith("fenrirealm.com", ignoreCase = true) || isFenrirApiRequest) {
                        val wvResponse = executeViaWebViewBridge(
                            url = currentUrl,
                            method = currentMethod,
                            headers = effectiveHeaders,
                            bodyBytes = currentBody,
                            recoveryUrl = recoveryUrl,
                            responseEncoding = responseEncoding,
                        )
                        if (wvResponse != null) {
                            val isWvChallenge = com.lagradost.quicknovel.network.isCloudflareChallengeResponse(
                                statusCode = wvResponse.statusCode,
                                cfRay = wvResponse.headers["cf-ray"],
                                server = wvResponse.headers["server"],
                                cfMitigated = wvResponse.headers["cf-mitigated"],
                                location = wvResponse.headers["location"],
                                bodySample = wvResponse.body.take(8192),
                            )
                            if (!isWvChallenge && wvResponse.statusCode > 0) {
                                WebViewResolver.markHostRequiresWebViewFetch(requestHost)
                                return Result.success(wvResponse)
                            }
                        }
                    } else if (attemptWebViewSessionRecovery(currentUrl, recoveryUrl)) {
                        return@repeat
                    }
                }
                if (allowedHosts != null && isBodyChallenge) {
                    val recoveryUrl = resolveExtensionCloudflareRecoveryUrl(
                        requestUrl = currentUrl,
                        method = currentMethod,
                        referer = callerReferer,
                    )
                    throw com.lagradost.quicknovel.network.CloudflareChallengeException(
                        url = recoveryUrl,
                        host = requestHost,
                        message = "Cloudflare verification required for $requestHost. Tap 'Open verification' to continue.",
                    )
                }
                return Result.success(
                    TextResponse(
                        url = responseUrl,
                        statusCode = status,
                        contentType = contentType,
                        body = bodyText,
                        statusText = response.message,
                        headers = responseHeaders,
                        bodyBytes = respBodyBytes,
                    )
                )
            }
        }
        throw IllegalStateException("Extension request could not be completed.")
    }

    private fun defaultAcceptHeaderForUrl(parsedUrl: URL, method: String): String {
        val path = parsedUrl.path.orEmpty().lowercase(Locale.ROOT)
        return when {
            !method.equals("GET", ignoreCase = true) -> "application/json, text/plain, */*"
            path.endsWith(".js") || path.endsWith(".mjs") -> "*/*"
            path.endsWith(".json") || path.contains("/api/") || path.contains("/_next/data/") ->
                "application/json, text/plain, */*"
            else -> "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        }
    }

    private fun executeViaWebViewBridge(
        url: String,
        method: String,
        headers: Map<String, String>,
        bodyBytes: ByteArray?,
        recoveryUrl: String,
        responseEncoding: String?,
    ): TextResponse? {
        val wvResult = runCatching {
            runBlocking {
                WebViewResolver.executeHttpViaWebView(
                    url = url,
                    method = method,
                    headers = headers,
                    bodyBytes = bodyBytes,
                    recoveryUrl = recoveryUrl,
                    timeoutMs = 15_000L,
                )
            }
        }.getOrNull() ?: return null
        val text = decodeText(wvResult.bodyBytes, responseEncoding, wvResult.contentType)
        return TextResponse(
            url = wvResult.url,
            statusCode = wvResult.statusCode,
            contentType = wvResult.contentType,
            body = text,
            statusText = wvResult.statusText,
            headers = wvResult.headers,
            bodyBytes = wvResult.bodyBytes,
        )
    }

    private fun attemptWebViewSessionRecovery(currentUrl: String, recoveryUrl: String): Boolean {
        val targetHost = runCatching { URL(recoveryUrl).host }.getOrNull() ?: return false
        val isFenrirHost = targetHost.endsWith("fenrirealm.com", ignoreCase = true)
        val cookiesBeforeMap = com.lagradost.quicknovel.network.utils.CookiesUtils.parseCookieMap(
            runCatching {
                val cm = CookieManager.getInstance()
                (cm.getCookie(currentUrl).orEmpty() + ";" + cm.getCookie(recoveryUrl).orEmpty()).trim(';')
            }.getOrDefault("")
        )
        val clearanceBefore = cookiesBeforeMap["cf_clearance"]
        val frReadBefore = cookiesBeforeMap["fr_read"]
        val clearOrClickScript = if (!isFenrirHost) {
            """
            (function() {
                if (window.__qnBypassStarted) return;
                window.__qnBypassStarted = true;
                var clearTicks = 0;
                var checks = 0;
                function tick() {
                    checks++;
                    var t = (document.title || '').toLowerCase();
                    var b = (document.body && document.body.innerText ? document.body.innerText.slice(0, 2000) : '').toLowerCase();
                    var isChallenge = !!(
                        document.querySelector('#challenge-form, #challenge-running, #cf-challenge-running, .cf-turnstile, [data-sitekey], iframe[src*="challenges.cloudflare.com"]') ||
                        t.indexOf('just a moment') !== -1 ||
                        t.indexOf('attention required') !== -1 ||
                        b.indexOf('verifying access') !== -1 ||
                        b.indexOf("confirm you're human") !== -1 ||
                        b.indexOf('please complete the turnstile') !== -1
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
                    if (checks < 30) {
                        setTimeout(tick, 500);
                    }
                }
                setTimeout(tick, 450);
            })();
            """.trimIndent()
        } else null
        val browserSession = runCatching {
            runBlocking {
                WebViewResolver(scriptToFinish = clearOrClickScript).resolveUsingWebView(
                    request = com.lagradost.nicehttp.requestCreator("GET", recoveryUrl),
                    requestCallBack = { request ->
                        if (!request.url.host.equals(targetHost, ignoreCase = true)) {
                            false
                        } else {
                            val nowCookies = com.lagradost.quicknovel.network.utils.CookiesUtils.parseCookieMap(
                                runCatching {
                                    val cm = CookieManager.getInstance()
                                    cm.getCookie(request.url.toString()).orEmpty() + ";" +
                                        cm.getCookie(recoveryUrl).orEmpty()
                                }.getOrDefault("")
                            )
                            val nowClearance = nowCookies["cf_clearance"]
                            val nowFrRead = nowCookies["fr_read"]
                            val gainedClearance = !nowClearance.isNullOrBlank() && nowClearance != clearanceBefore
                            val gainedFrRead = isFenrirHost && !nowFrRead.isNullOrBlank() && nowFrRead != frReadBefore
                            gainedClearance || gainedFrRead
                        }
                    },
                    completionStabilityDelay = if (isFenrirHost) 3.seconds else 1.5.seconds,
                    maxTimeout = 15.seconds,
                )
            }
        }.getOrNull()
        val cookiesAfterMap = com.lagradost.quicknovel.network.utils.CookiesUtils.parseCookieMap(
            runCatching {
                val cm = CookieManager.getInstance()
                cm.flush()
                (cm.getCookie(currentUrl).orEmpty() + ";" + cm.getCookie(recoveryUrl).orEmpty()).trim(';')
            }.getOrDefault("")
        )
        val clearanceAfter = cookiesAfterMap["cf_clearance"]
        val frReadAfter = cookiesAfterMap["fr_read"]
        val gainedClearanceCookie =
            (!clearanceAfter.isNullOrBlank() && clearanceAfter != clearanceBefore) ||
                (isFenrirHost && !frReadAfter.isNullOrBlank() && frReadAfter != frReadBefore) ||
                (cookiesAfterMap.isNotEmpty() && cookiesAfterMap != cookiesBeforeMap)
        val loadedCleanPage = !isFenrirHost && (browserSession?.first as? String) == "CLEAR"
        return browserSession != null && (gainedClearanceCookie || loadedCleanPage)
    }

    private fun storeResponseCookies(response: okhttp3.Response, url: String) {
        runCatching {
            val cookies = response.headers("Set-Cookie")
            if (cookies.isNotEmpty()) {
                val cookieManager = CookieManager.getInstance()
                val stored = CountDownLatch(cookies.size)
                cookies.forEach { cookie ->
                    cookieManager.setCookie(url, cookie) { stored.countDown() }
                }
                stored.await(2, TimeUnit.SECONDS)
                cookieManager.flush()
            }
        }
    }

    internal fun decodeText(
        bytes: ByteArray,
        requestedEncoding: String? = null,
        contentType: String? = null,
    ): String {
        val contentTypeEncoding = contentType
            ?.let { Regex("""(?i)charset\s*=\s*["']?([^;"'\s]+)""").find(it)?.groupValues?.getOrNull(1) }
        val charset = sequenceOf(requestedEncoding, contentTypeEncoding)
            .filterNotNull()
            .mapNotNull { name -> runCatching { Charset.forName(name.trim()) }.getOrNull() }
            .firstOrNull()
            ?: StandardCharsets.UTF_8
        return String(bytes, charset)
    }

    internal fun collapseDuplicateSlashes(rawPath: String): String {
        if (rawPath.isEmpty()) return ""
        val collapsed = rawPath.replace(Regex("/+"), "/")
        return if (collapsed.startsWith("/")) collapsed else "/$collapsed"
    }

    internal fun sanitizeUrlForUri(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val sanitized = StringBuilder(trimmed.length + 8)
        for (ch in trimmed) {
            when (ch) {
                ' ' -> sanitized.append("%20")
                '|' -> sanitized.append("%7C")
                '[' -> sanitized.append("%5B")
                ']' -> sanitized.append("%5D")
                '{' -> sanitized.append("%7B")
                '}' -> sanitized.append("%7D")
                '^' -> sanitized.append("%5E")
                '`' -> sanitized.append("%60")
                '"' -> sanitized.append("%22")
                '<' -> sanitized.append("%3C")
                '>' -> sanitized.append("%3E")
                '\\' -> sanitized.append("%5C")
                else -> sanitized.append(ch)
            }
        }
        return sanitized.toString()
    }

    internal fun validateUrl(value: String, allowedHosts: Set<String>? = null): String {
        val safeInput = sanitizeUrlForUri(value)
        val parsed = URL(safeInput)
        require(parsed.protocol == "https" || parsed.protocol == "http") {
            "Extension requests must use HTTP or HTTPS."
        }
        require(!parsed.host.isNullOrBlank() && parsed.userInfo == null) {
            "Extension request URL is invalid."
        }
        val host = parsed.host.lowercase(Locale.ROOT).trimEnd('.')
        require(host != "localhost" && !host.endsWith(".localhost")) {
            "Localhost extension requests are blocked."
        }
        require(allowedHosts == null || isHostApproved(host, allowedHosts)) {
            "Extension request host is outside the approved site."
        }
        if (allowedHosts != null) {
            val addresses = InetAddress.getAllByName(host)
            require(addresses.isNotEmpty() && addresses.all { address ->
                val bytes = address.address
                val privateV4 = bytes.size == 4 && (
                    (bytes[0].toInt() and 0xff) == 10 ||
                    (bytes[0].toInt() and 0xff) == 127 ||
                    ((bytes[0].toInt() and 0xff) == 169 && (bytes[1].toInt() and 0xff) == 254) ||
                    ((bytes[0].toInt() and 0xff) == 172 && (bytes[1].toInt() and 0xff) in 16..31) ||
                    ((bytes[0].toInt() and 0xff) == 192 && (bytes[1].toInt() and 0xff) == 168) ||
                    ((bytes[0].toInt() and 0xff) == 100 && (bytes[1].toInt() and 0xff) in 64..127) ||
                    (bytes[0].toInt() and 0xff) >= 224
                )
                val firstV6 = if (bytes.size == 16) bytes[0].toInt() and 0xff else 0
                val uniqueLocalV6 = bytes.size == 16 && (firstV6 and 0xfe) == 0xfc
                !privateV4 && !uniqueLocalV6 && !address.isAnyLocalAddress &&
                    !address.isLoopbackAddress && !address.isLinkLocalAddress &&
                    !address.isSiteLocalAddress && !address.isMulticastAddress
            }) {
                "Extension site resolves to a non-public network address."
            }
        }
        val uri = parsed.toURI().normalize()
        val rawPath = uri.rawPath.orEmpty()
        val normalizedPath = if (rawPath.contains("//")) collapseDuplicateSlashes(rawPath) else rawPath
        val querySuffix = uri.rawQuery?.let { "?$it" }.orEmpty()
        return URI("${uri.scheme}://${uri.rawAuthority}$normalizedPath$querySuffix").toString()
    }

    private val sharedMultiTenantSuffixes = setOf(
        "blogspot.com", "wordpress.com", "github.io", "gitlab.io",
        "netlify.app", "vercel.app", "herokuapp.com", "pages.dev",
        "workers.dev", "onrender.com", "appspot.com",
    )

    internal fun isHostApproved(rawHost: String, allowedHosts: Set<String>): Boolean {
        val host = rawHost.lowercase(Locale.ROOT).trimEnd('.')
        return allowedHosts.any { rawAllowed ->
            val allowed = rawAllowed.lowercase(Locale.ROOT).trimEnd('.')
            if (host == allowed) return@any true
            val base = allowed.removePrefix("www.")
            if (base.count { it == '.' } >= 1 && base !in sharedMultiTenantSuffixes) {
                host == base || host.endsWith(".$base")
            } else {
                false
            }
        }
    }
}
