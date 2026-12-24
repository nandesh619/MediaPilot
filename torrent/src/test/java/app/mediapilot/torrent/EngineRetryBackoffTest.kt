package app.mediapilot.torrent

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineRetryBackoffTest {
    @Test fun doublesDelayUntilMaximumThenStaysCapped() {
        val policy = EngineRetryBackoff(initialDelayMillis = 2_000L, maximumDelayMillis = 10_000L)
        assertEquals(2_000L, policy.nextDelayMillis())
        assertEquals(4_000L, policy.nextDelayMillis())
        assertEquals(8_000L, policy.nextDelayMillis())
        assertEquals(10_000L, policy.nextDelayMillis())
        assertEquals(10_000L, policy.nextDelayMillis())
    }

    @Test fun resetReturnsToInitialDelayAfterHealthyPeriod() {
        val policy = EngineRetryBackoff(initialDelayMillis = 1_000L, maximumDelayMillis = 8_000L)
        policy.nextDelayMillis()
        policy.nextDelayMillis()
        policy.reset()
        assertEquals(1_000L, policy.nextDelayMillis())
    }
}
