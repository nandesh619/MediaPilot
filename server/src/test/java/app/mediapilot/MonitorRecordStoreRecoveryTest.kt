package app.mediapilot

import org.junit.Assert.*
import org.junit.Test

class MonitorRecordStoreRecoveryTest {
    @Test fun releaseClaimChangesQueuedToWaiting() {
        val released = releasedMonitorClaim(
            MonitorClaimState("download_queued", 0, "claimed"), "interrupted"
        )
        assertNotNull(released)
        assertEquals("waiting", released!!.state)
        assertEquals("interrupted", released.message)
    }

    @Test fun releaseClaimDoesNotChangeCompletedDownload() {
        assertNull(releasedMonitorClaim(
            MonitorClaimState("download_started", 0, "done"), "interrupted"
        ))
    }

    @Test fun releaseClaimDoesNotChangeUnclaimedWaitingRecord() {
        assertNull(releasedMonitorClaim(
            MonitorClaimState("waiting", 0, "waiting"), "interrupted"
        ))
    }

    @Test fun releaseClaimPreservesAttemptCountAndStoresReason() {
        val released = releasedMonitorClaim(
            MonitorClaimState("download_queued", 3, "claimed"), "network changed"
        )
        assertNotNull(released)
        assertEquals(3, released!!.attempts)
        assertEquals("network changed", released.message)
    }

    @Test fun releaseClaimReturnsNullForAnyNonQueuedState() {
        listOf("download_started", "waiting", "completed", "failed").forEach { state ->
            assertNull(releasedMonitorClaim(MonitorClaimState(state, 1, "unchanged"), "retry"))
        }
    }
}
