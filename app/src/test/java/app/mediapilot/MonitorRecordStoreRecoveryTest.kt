package app.mediapilot

import android.content.Context
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MonitorRecordStoreRecoveryTest {
    private lateinit var context: Context

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences(MonitoringWorker.PREFS, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun putRecord(state: String, attempts: Int = 0) {
        val row = JSONObject().put("id", "wanted-1").put("state", state)
            .put("monitored", true).put("attempts", attempts)
        context.getSharedPreferences(MonitoringWorker.PREFS, Context.MODE_PRIVATE)
            .edit().putString(MonitoringWorker.KEY_RECORDS, JSONArray().put(row).toString()).commit()
    }

    private fun record(): JSONObject =
        JSONArray(context.getSharedPreferences(MonitoringWorker.PREFS, Context.MODE_PRIVATE)
            .getString(MonitoringWorker.KEY_RECORDS, "[]")).optJSONObject(0)!!

    @Test fun releaseClaimChangesQueuedToWaiting() {
        putRecord("download_queued")
        assertTrue(MonitorRecordStore.releaseClaim(context, "wanted-1"))
        assertEquals("waiting", record().optString("state"))
    }

    @Test fun releaseClaimDoesNotChangeCompletedDownload() {
        putRecord("download_started")
        assertFalse(MonitorRecordStore.releaseClaim(context, "wanted-1"))
        assertEquals("download_started", record().optString("state"))
    }

    @Test fun releaseClaimDoesNotChangeUnclaimedWaitingRecord() {
        putRecord("waiting")
        assertFalse(MonitorRecordStore.releaseClaim(context, "wanted-1"))
        assertEquals("waiting", record().optString("state"))
    }

    @Test fun releaseClaimPreservesAttemptCountAndStoresReason() {
        putRecord("download_queued", attempts = 3)
        assertTrue(MonitorRecordStore.releaseClaim(context, "wanted-1", "network changed"))
        assertEquals(3, record().optInt("attempts"))
        assertEquals("network changed", record().optString("last_message"))
    }

    @Test fun releaseClaimReturnsFalseForMissingRecord() {
        putRecord("download_queued")
        assertFalse(MonitorRecordStore.releaseClaim(context, "missing"))
    }
}
