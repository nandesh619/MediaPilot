package app.mediapilot

import android.content.Context
import androidx.work.WorkManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Serializes monitor-record transitions shared by RSS and retry workers.
 * SharedPreferences writes are committed while holding one process-wide lock,
 * so two workers cannot both claim the same wanted title.
 */
internal data class MonitorClaimState(
    val state: String,
    val attempts: Int,
    val message: String
)

internal fun releasedMonitorClaim(current: MonitorClaimState, message: String): MonitorClaimState? =
    if (current.state != "download_queued") null
    else current.copy(state = "waiting", message = message)

internal object MonitorRecordStore {
    private val lock = Any()

    private fun records(context: Context): Pair<android.content.SharedPreferences, JSONArray> {
        val prefs = context.getSharedPreferences(MonitoringWorker.PREFS, Context.MODE_PRIVATE)
        return prefs to JSONArray(prefs.getString(MonitoringWorker.KEY_RECORDS, "[]"))
    }

    fun claimForGrab(context: Context, id: String, releaseTitle: String): Boolean = synchronized(lock) {
        val (prefs, rows) = records(context)
        val row = (0 until rows.length()).map { rows.optJSONObject(it) }
            .firstOrNull { it?.optString("id") == id } ?: return@synchronized false
        if (!row.optBoolean("monitored", true)) return@synchronized false
        if (row.optString("state") in setOf("download_queued", "download_started")) return@synchronized false
        row.put("state", "download_queued")
            .put("last_message", "Claimed: $releaseTitle")
            .put("last_checked_at", System.currentTimeMillis())
        prefs.edit().putString(MonitoringWorker.KEY_RECORDS, rows.toString()).commit()
    }

    fun isClaimed(context: Context, id: String): Boolean = synchronized(lock) {
        val (_, rows) = records(context)
        (0 until rows.length()).map { rows.optJSONObject(it) }
            .firstOrNull { it?.optString("id") == id }?.optString("state") == "download_queued"
    }

    /** Release an in-flight claim when WorkManager cancels a worker before enqueue completes. */
    fun releaseClaim(context: Context, id: String, message: String = "Work interrupted; will retry"): Boolean =
        synchronized(lock) {
            val (prefs, rows) = records(context)
            val row = (0 until rows.length()).map { rows.optJSONObject(it) }
                .firstOrNull { it?.optString("id") == id } ?: return@synchronized false
            val released = releasedMonitorClaim(
                MonitorClaimState(
                    state = row.optString("state"),
                    attempts = row.optInt("attempts"),
                    message = row.optString("last_message")
                ),
                message
            ) ?: return@synchronized false
            row.put("state", released.state)
                .put("last_message", released.message)
                .put("last_checked_at", System.currentTimeMillis())
            prefs.edit().putString(MonitoringWorker.KEY_RECORDS, rows.toString()).commit()
        }

    fun finishGrab(context: Context, id: String, success: Boolean, message: String) {
        synchronized(lock) {
            val (prefs, rows) = records(context)
            val row = (0 until rows.length()).map { rows.optJSONObject(it) }
                .firstOrNull { it?.optString("id") == id } ?: return
            if (row.optString("state") != "download_queued") return
            row.put("state", if (success) "download_started" else "waiting")
                .put("last_message", message)
                .put("last_checked_at", System.currentTimeMillis())
            prefs.edit().putString(MonitoringWorker.KEY_RECORDS, rows.toString()).commit()
        }
        if (success) {
            WorkManager.getInstance(context).cancelUniqueWork("mediapilot-monitor-$id")
        } else {
            MonitoringWorker.schedule(context, id, 6)
        }
    }

    fun update(context: Context, id: String, state: String, message: String, attempts: Int? = null) {
        synchronized(lock) {
            val (prefs, rows) = records(context)
            val row = (0 until rows.length()).map { rows.optJSONObject(it) }
                .firstOrNull { it?.optString("id") == id } ?: return
            row.put("state", state).put("last_message", message)
                .put("last_checked_at", System.currentTimeMillis())
            if (attempts != null) row.put("attempts", attempts)
            prefs.edit().putString(MonitoringWorker.KEY_RECORDS, rows.toString()).commit()
        }
    }

    fun markManualGrab(context: Context, title: String, type: String, year: Int?, releaseTitle: String) {
        val cancelledIds = mutableListOf<String>()
        synchronized(lock) {
            val (prefs, rows) = records(context)
            val normalizedTitle = title.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val rowTitle = row.optString("title").lowercase()
                    .replace(Regex("[^a-z0-9]+"), " ").trim()
                val sameYear = year == null || row.optInt("year") == year
                if (rowTitle == normalizedTitle && row.optString("type") == type && sameYear &&
                    row.optString("state") != "download_started"
                ) {
                    row.put("state", "download_started")
                        .put("monitored", false)
                        .put("last_message", "Manually downloaded: $releaseTitle")
                        .put("last_checked_at", System.currentTimeMillis())
                    cancelledIds += row.optString("id")
                }
            }
            prefs.edit().putString(MonitoringWorker.KEY_RECORDS, rows.toString()).commit()
        }
        cancelledIds.forEach { WorkManager.getInstance(context).cancelUniqueWork("mediapilot-monitor-$it") }
    }

    fun saveAndSchedule(context: Context, item: JSONObject) {
        val id = item.getString("id")
        synchronized(lock) {
            val (prefs, rows) = records(context)
            var replaced = false
            for (i in 0 until rows.length()) {
                if (rows.optJSONObject(i)?.optString("id") == id) {
                    rows.put(i, item)
                    replaced = true
                    break
                }
            }
            if (!replaced) rows.put(item)
            check(prefs.edit().putString(MonitoringWorker.KEY_RECORDS, rows.toString()).commit()) {
                "Unable to persist wanted-title monitor"
            }
        }
        MonitoringWorker.schedule(context, id, 6)
        RssMonitorWorker.ensureScheduled(context)
    }
    fun list(context: Context): JSONArray = synchronized(lock) {
        records(context).second
    }

    fun remove(context: Context, id: String): Boolean {
        val removed = synchronized(lock) {
            val (prefs, rows) = records(context)
            val kept = JSONArray()
            var found = false
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                if (row.optString("id") == id) {
                    found = true
                } else {
                    kept.put(row)
                }
            }
            if (found) {
                check(prefs.edit().putString(MonitoringWorker.KEY_RECORDS, kept.toString()).commit()) {
                    "Unable to remove wanted-title monitor"
                }
            }
            found
        }
        if (removed) WorkManager.getInstance(context).cancelUniqueWork("mediapilot-monitor-$id")
        return removed
    }
}
