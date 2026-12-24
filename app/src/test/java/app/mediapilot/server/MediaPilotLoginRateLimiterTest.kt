package app.mediapilot.server

import org.junit.Assert.*
import org.junit.Test

class MediaPilotLoginRateLimiterTest {
    @Test fun blocksAfterConfiguredFailuresAndExpiresWindow() {
        var now = 1_000L
        val limiter = MediaPilotLoginRateLimiter(maxFailures = 3, windowMillis = 100L) { now }
        repeat(3) { limiter.recordFailure("192.0.2.1") }
        assertEquals(100L, limiter.retryAfterMillis("192.0.2.1"))
        now += 40L
        assertEquals(60L, limiter.retryAfterMillis("192.0.2.1"))
        now += 60L
        assertNull(limiter.retryAfterMillis("192.0.2.1"))
    }

    @Test fun successClearsOnlyThatPeerBucket() {
        val limiter = MediaPilotLoginRateLimiter(maxFailures = 2, windowMillis = 100L) { 1_000L }
        repeat(2) { limiter.recordFailure("peer-a") }
        repeat(2) { limiter.recordFailure("peer-b") }
        limiter.recordSuccess("peer-a")
        assertNull(limiter.retryAfterMillis("peer-a"))
        assertNotNull(limiter.retryAfterMillis("peer-b"))
    }
}
