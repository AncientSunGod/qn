package com.lagradost.quicknovel.extensions

import com.lagradost.quicknovel.network.CloudflareChallengeException
import com.lagradost.quicknovel.network.CloudflareChallengeManager
import com.lagradost.quicknovel.network.isCloudflareChallengeResponse
import com.lagradost.quicknovel.network.resolveCloudflareRecoveryUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudflareRecoveryPolicyTest {
    @Test
    fun retriesKnownCloudflareChallengeStatuses() {
        assertTrue(shouldAttemptCloudflareRecovery(403, null, null, null))
        assertTrue(shouldAttemptCloudflareRecovery(520, null, null, null))
    }

    @Test
    fun retries503OnlyWhenCloudflareIdentifiesTheResponse() {
        assertTrue(shouldAttemptCloudflareRecovery(503, "cloudflare", null, null))
        assertTrue(shouldAttemptCloudflareRecovery(503, null, "abc123", null))
        assertTrue(shouldAttemptCloudflareRecovery(503, null, null, "challenge"))
        assertTrue(shouldAttemptCloudflareRecovery(200, "cloudflare", null, "challenge"))
        assertFalse(shouldAttemptCloudflareRecovery(503, "nginx", null, null))
        assertFalse(shouldAttemptCloudflareRecovery(503, null, null, null))
    }

    @Test
    fun ignoresUnrelatedStatuses() {
        assertFalse(shouldAttemptCloudflareRecovery(200, "cloudflare", "abc123", null))
        assertFalse(shouldAttemptCloudflareRecovery(404, "cloudflare", "abc123", null))
    }

    @Test
    fun cloudflareKillerDetects520MitigatedAndTurnstileChallenges() {
        assertTrue(isCloudflareChallengeResponse(520, "ray-1", "cloudflare", null, null, ""))
        assertTrue(isCloudflareChallengeResponse(403, null, null, "challenge", null, ""))
        assertTrue(isCloudflareChallengeResponse(200, null, null, null, "https://example.com/cdn-cgi/challenge", ""))
        assertTrue(isCloudflareChallengeResponse(403, null, null, null, null, "<div class=\"cf-turnstile\"></div>"))
        assertTrue(isCloudflareChallengeResponse(200, null, null, null, null, "<script src=\"https://challenges.cloudflare.com/turnstile/v0/api.js\"></script>"))
        assertTrue(isCloudflareChallengeResponse(403, "ray-3", "cloudflare", null, null, "<title>Attention Required! | Cloudflare</title>"))
        assertFalse(isCloudflareChallengeResponse(503, null, "nginx", null, null, "Service temporarily unavailable"))
        assertFalse(isCloudflareChallengeResponse(200, "ray-2", "cloudflare", null, null, "<html><body>Normal chapter text</body></html>"))
        assertFalse(
            isCloudflareChallengeResponse(
                200,
                "ray-4",
                "cloudflare",
                null,
                null,
                "<html><body><a href=\"/cdn-cgi/l/email-protection\">Email</a><script defer src=\"/cdn-cgi/rum\"></script><p>Just a moment, said the hero while verifying access.</p></body></html>",
            ),
        )
        assertTrue(
            isCloudflareChallengeResponse(
                200,
                "ray-5",
                "cloudflare",
                null,
                null,
                "<html><head><title>Just a moment...</title></head><body>Enable JavaScript</body></html>",
            ),
        )
    }

    @Test
    fun treats429RateLimitAsNonChallengeUnlessChallengeSignaled() {
        assertFalse(
            isCloudflareChallengeResponse(
                statusCode = 429,
                cfRay = "ray-429",
                server = "cloudflare",
                cfMitigated = null,
                location = null,
                bodySample = """{"success":false,"error":"Too many requests"}""",
            ),
        )
        assertTrue(
            isCloudflareChallengeResponse(
                statusCode = 429,
                cfRay = "ray-429",
                server = "cloudflare",
                cfMitigated = "challenge",
                location = null,
                bodySample = "",
            ),
        )
        assertTrue(
            isCloudflareChallengeResponse(
                statusCode = 429,
                cfRay = "ray-429",
                server = "cloudflare",
                cfMitigated = null,
                location = null,
                bodySample = "<div class=\"cf-turnstile\"></div>",
            ),
        )
    }

    @Test
    fun recoveryUrlResolutionPrefersChapterRefererOverApiEndpoint() {
        val postApi = "https://wtr-lab.com/api/reader/get"
        val chapterReferer = "https://wtr-lab.com/en/novel/122554/seriously/chapter-8"
        assertEquals(
            chapterReferer,
            resolveCloudflareRecoveryUrl(postApi, "POST", chapterReferer),
        )
        assertEquals(
            chapterReferer,
            resolveExtensionCloudflareRecoveryUrl(postApi, "POST", chapterReferer),
        )
        assertEquals(
            "https://wtr-lab.com/",
            resolveCloudflareRecoveryUrl(postApi, "POST", "https://wtr-lab.com/api/other"),
        )
        assertEquals(
            "https://wtr-lab.com/",
            resolveExtensionCloudflareRecoveryUrl(postApi, "POST", null),
        )
        assertEquals(
            chapterReferer,
            resolveCloudflareRecoveryUrl(chapterReferer, "GET", null),
        )
    }

    @Test
    fun findCloudflareChallengeHandlesNestedAndCyclicCauses() {
        val cf = CloudflareChallengeException(
            url = "https://wtr-lab.com/en/novel/1",
            host = "wtr-lab.com",
            message = "Challenge detected",
        )
        val wrapped = IllegalStateException("Outer", RuntimeException("Middle", cf))
        val resolved = CloudflareChallengeManager.findCloudflareChallenge(wrapped)
        assertNotNull(resolved)
        assertEquals("wtr-lab.com", resolved!!.host)

        val selfCause = object : RuntimeException("Self") {
            override val cause: Throwable get() = this
        }
        assertEquals(null, CloudflareChallengeManager.findCloudflareChallenge(selfCause))
    }

    @Test
    fun cooldownPreventsRepeatedAutoPromptsForSameHost() {
        val testHost = "cooldown-test-${System.nanoTime()}.example.com"
        assertTrue(CloudflareChallengeManager.shouldAllowAutoPrompt(testHost))
        CloudflareChallengeManager.markPromptStarted(testHost)
        assertFalse(CloudflareChallengeManager.shouldAllowAutoPrompt(testHost))
    }
}

