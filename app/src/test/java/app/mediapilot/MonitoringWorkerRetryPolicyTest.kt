package app.mediapilot

import org.junit.Assert.assertEquals
import org.junit.Test

class MonitoringWorkerRetryPolicyTest {
    @Test fun retryCadenceIsSixThenTwelveThenTwentyFourHours() {
        assertEquals(6L, MonitoringWorker.retryDelayHours(1))
        assertEquals(12L, MonitoringWorker.retryDelayHours(2))
        assertEquals(24L, MonitoringWorker.retryDelayHours(3))
        assertEquals(24L, MonitoringWorker.retryDelayHours(4))
        assertEquals(24L, MonitoringWorker.retryDelayHours(100))
    }
}
