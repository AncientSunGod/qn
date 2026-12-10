package com.lagradost.quicknovel.extensions

import android.webkit.CookieManager
import com.lagradost.quicknovel.network.WebViewResolver
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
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
    val parsed = runCatching { java.net.URI(requestUrl) }.getOrNull() ?: return requestUrl
    val path = parsed.rawPath.orEmpty()
    val needsHtmlPage = !method.equals("GET", ignoreCase = true) ||
        path.contains("/api/", ignoreCase = true)
    if (!needsHtmlPage) return requestUrl

    val safeReferer = referer?.trim()?.takeIf { candidate ->
        val refUri = runCatching { java.net.URI(candidate) }.getOrNull() ?: return@takeIf false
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

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val MAX_REDIRECTS = 5
    private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
    private const val MAX_REQUEST_BYTES = 256 * 1024
    private const val MAX_HEADER_VALUE_LENGTH = 2_000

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

        // A few sites return 403 to a plain HTTP client but allow a real browser
        // session after its normal page scripts and any interactive verification run.
        // Retry at most once per extension request; never suppress a server denial.
        var webViewRecoveryAttempted = false
        var collapsedDoubleSlash = false
        var rateLimitRetries = 0
        repeat(MAX_REDIRECTS + 6) { redirectIndex ->
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection)
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = currentMethod
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                val parsedUrl = URL(currentUrl)
                val requestHost = parsedUrl.host.lowercase(Locale.ROOT)
                val browserUserAgent = WebViewResolver.webViewUserAgent
                    ?: runCatching { WebViewResolver.getWebViewUserAgent() }.getOrNull()
                connection.setRequestProperty(
                    "User-Agent",
                    browserUserAgent?.takeIf { it.isNotBlank() }
                        ?: com.lagradost.quicknovel.USER_AGENT
                )
                // Reuse browser request hints captured from a prior in-app WebView
                // session for this host. Explicit extension headers still take priority.
                val browserHeaders = WebViewResolver.capturedHeaders[requestHost]
                    .orEmpty()
                    .filterKeys {
                        val normalized = it.lowercase(Locale.ROOT)
                        normalized in allowedRequestHeaders &&
                            normalized != "cookie" &&
                            normalized != "user-agent"
                    }
                // CookieManager is authoritative; do not replace its live value with a stale captured header.
                val effectiveHeaders = browserHeaders + safeHeaders
                connection.setRequestProperty("Connection", "keep-alive")
                // Send ordinary navigation context by default without polluting cross-origin API
                // calls (such as translation endpoints) with a wrong same-target Origin header.
                val requestOrigin = "${parsedUrl.protocol}://${parsedUrl.host}"
                val callerReferer = effectiveHeaders.entries
                    .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
                    ?.value
                val callerRefererOrigin = callerReferer?.let { ref ->
                    runCatching { URL(ref).let { "${it.protocol}://${it.host}" } }.getOrNull()
                }
                val hasExplicitAccept = effectiveHeaders.keys.any { it.equals("Accept", ignoreCase = true) }
                val hasExplicitOrigin = effectiveHeaders.keys.any { it.equals("Origin", ignoreCase = true) }
                val hasExplicitCacheControl = effectiveHeaders.keys.any { it.equals("Cache-Control", ignoreCase = true) }
                if (!hasExplicitAccept) {
                    connection.setRequestProperty(
                        "Accept",
                        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                    )
                }
                connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                if (callerReferer == null) {
                    connection.setRequestProperty("Referer", "$requestOrigin/")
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
                        connection.setRequestProperty("Origin", derivedOrigin)
                    }
                }
                if (!hasExplicitCacheControl && (currentMethod == "GET" || currentMethod == "HEAD")) {
                    connection.setRequestProperty("Cache-Control", "max-age=0")
                }
                // Reuse the app's normal WebView cookie jar so extensions can maintain
                // ordinary site sessions across requests. This does not solve or bypass
                // server-side access challenges; it only sends cookies already issued to
                // the app and stores cookies returned by the server.
                val webViewCookies = runCatching {
                    CookieManager.getInstance().getCookie(currentUrl)
                }.getOrNull()
                if (!webViewCookies.isNullOrBlank() &&
                    safeHeaders.keys.none { it.equals("Cookie", ignoreCase = true) }
                ) {
                    connection.setRequestProperty("Cookie", webViewCookies)
                }
                effectiveHeaders.forEach { (key, value) ->
                    if (!value.contains('\r') && !value.contains('\n')) {
                        connection.setRequestProperty(key, value)
                    }
                }
                // Keep the request User-Agent identical to the Android WebView session.
                // Some anti-bot cookies are bound to the browser fingerprint; allowing an
                // extension's Node-style User-Agent to overwrite it breaks every retry.
                connection.setRequestProperty(
                    "User-Agent",
                    browserUserAgent?.takeIf { it.isNotBlank() }
                        ?: com.lagradost.quicknovel.USER_AGENT
                )
                if (currentMethod in setOf("POST", "PUT", "PATCH") || (currentMethod == "DELETE" && currentBody != null)) {
                    connection.doOutput = true
                    currentBody?.let { bytes ->
                        connection.setFixedLengthStreamingMode(bytes.size)
                        connection.outputStream.use { output -> output.write(bytes) }
                    }
                }

                val status = connection.responseCode
                // Set-Cookie can arrive on 3xx redirects and 403 challenge responses too.
                // Persist it before handling either branch so the next navigation/retry sees
                // the complete session, not only cookies from successful 2xx responses.
                storeResponseCookies(connection, currentUrl)
                // Some extensions concatenate `site + "/_next/..."` or `path + "/chapter-1"` with
                // extra slashes, producing `//` at the start or mid-path. Retry once collapsed on 404.
                if (status == 404 && !collapsedDoubleSlash && parsedUrl.path.contains("//")) {
                    collapsedDoubleSlash = true
                    val normalizedPath = parsedUrl.path.replace(Regex("/+"), "/")
                        .let { if (it.startsWith("/")) it else "/$it" }
                    val queryPart = parsedUrl.query?.let { "?$it" }.orEmpty()
                    val portPart = if (parsedUrl.port != -1) ":${parsedUrl.port}" else ""
                    val fixedUrl = "${parsedUrl.protocol}://${parsedUrl.host}$portPart$normalizedPath$queryPart"
                    currentUrl = validateUrl(fixedUrl, allowedHosts)
                    return@repeat
                }
                // Cloudflare may surface a browser-verification failure as 520
                // rather than 403. Give the same host-scoped WebView session recovery
                // one bounded attempt; if the origin itself is unavailable, the 520
                // response is returned unchanged after this attempt.
                val isCloudflareChallenge = shouldAttemptCloudflareRecovery(
                    statusCode = status,
                    serverHeader = connection.getHeaderField("Server"),
                    cfRayHeader = connection.getHeaderField("CF-Ray"),
                    cfMitigatedHeader = connection.getHeaderField("cf-mitigated"),
                )
                if (status == 429 && !isCloudflareChallenge && rateLimitRetries < 2) {
                    rateLimitRetries += 1
                    val retryAfterSec = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                    val delayMs = (retryAfterSec?.times(1000L) ?: (1500L * rateLimitRetries))
                        .coerceIn(500L, 5000L)
                    connection.disconnect()
                    Thread.sleep(delayMs)
                    return@repeat
                }
                if (isCloudflareChallenge &&
                    isCloudflareRecoveryEnabled() &&
                    !webViewRecoveryAttempted && allowedHosts != null
                ) {
                    webViewRecoveryAttempted = true
                    connection.disconnect()
                    val recoveryUrl = resolveExtensionCloudflareRecoveryUrl(
                        requestUrl = currentUrl,
                        method = currentMethod,
                        referer = callerReferer,
                    )
                    if (attemptWebViewSessionRecovery(currentUrl, recoveryUrl)) {
                        return@repeat
                    }
                }
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    val location = connection.getHeaderField("Location")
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

                val bodyBytes = if (currentMethod == "HEAD") {
                    ByteArray(0)
                } else {
                    val stream = if (status >= 400) connection.errorStream else connection.inputStream
                    stream?.use { input ->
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

                val responseHeaders = connection.headerFields.entries
                    .filter { it.key != null && it.value?.isNotEmpty() == true }
                    .associate { (key, values) ->
                        key.lowercase(Locale.ROOT) to values.first().take(MAX_HEADER_VALUE_LENGTH)
                    }
                val bodyText = decodeText(bodyBytes, responseEncoding, connection.contentType)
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
                    connection.disconnect()
                    val recoveryUrl = resolveExtensionCloudflareRecoveryUrl(
                        requestUrl = currentUrl,
                        method = currentMethod,
                        referer = callerReferer,
                    )
                    if (attemptWebViewSessionRecovery(currentUrl, recoveryUrl)) {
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
                        url = currentUrl,
                        statusCode = status,
                        contentType = connection.contentType,
                        body = bodyText,
                        statusText = connection.responseMessage.orEmpty(),
                        headers = responseHeaders,
                        bodyBytes = bodyBytes,
                    )
                )
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException("Extension request could not be completed.")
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
                    var isChallenge = !!(
                        document.querySelector('#challenge-form, #challenge-running, #cf-challenge-running, .cf-turnstile, iframe[src*="challenges.cloudflare.com"]') ||
                        (document.title || '').toLowerCase().indexOf('just a moment') !== -1 ||
                        (document.title || '').toLowerCase().indexOf('attention required') !== -1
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

    private fun storeResponseCookies(connection: HttpURLConnection, url: String) {
        runCatching {
            val cookies = connection.headerFields.entries
                .filter { it.key.equals("Set-Cookie", ignoreCase = true) }
                .flatMap { it.value.orEmpty() }
            if (cookies.isNotEmpty()) {
                val cookieManager = CookieManager.getInstance()
                // Set all cookies before waiting, with one bounded overall timeout.
                // A per-cookie wait could stall a provider for many seconds if a response
                // contains a large number of Set-Cookie headers.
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

    private fun validateUrl(value: String, allowedHosts: Set<String>? = null): String {
        val parsed = URL(value)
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
        return parsed.toURI().normalize().toString()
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
