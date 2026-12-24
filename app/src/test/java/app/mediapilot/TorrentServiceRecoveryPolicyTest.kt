package app.mediapilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TorrentServiceRecoveryPolicyTest {
    @Test fun retriesUseExponentialBackoffWithMaximumDelay() {
        val policy = TorrentServiceRecoveryPolicy(maxAttempts = 8)

        val delays = (1..8).map { policy.nextRetry()!!.delayMs }

        assertEquals(
            listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L, 60_000L),
            delays
        )
    }

    @Test fun stopsAfterConfiguredMaximumAttempts() {
        val policy = TorrentServiceRecoveryPolicy(maxAttempts = 2)

        assertNotNull(policy.nextRetry())
        assertNotNull(policy.nextRetry())
        assertNull(policy.nextRetry())
        assertEquals(2, policy.failureCount())
    }

    @Test fun healthyPeriodResetsFailureBudgetAndBackoff() {
        val policy = TorrentServiceRecoveryPolicy(maxAttempts = 2)
        policy.nextRetry()
        policy.nextRetry()

        policy.resetAfterHealthyPeriod()

        assertEquals(0, policy.failureCount())
        assertEquals(2_000L, policy.nextRetry()!!.delayMs)
    }
}
