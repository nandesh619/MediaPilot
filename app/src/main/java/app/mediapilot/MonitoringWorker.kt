package app.mediapilot

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.mediapilot.indexer.IndexerCategory
import app.mediapilot.indexer.IndexerCatalog
import app.mediapilot.providers.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Persistent wanted-title monitor. WorkManager persists each one-shot retry across
 * process death and reboot. Search cadence: 6h, 12h, then every 24h.
 */
class MonitoringWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val records = JSONArray(prefs.getString(KEY_RECORDS, "[]"))
        val item = (0 until records.length()).map { records.optJSONObject(it) }
            .firstOrNull { it?.optString("id") == id } ?: return Result.success()
        if (!item.optBoolean("monitored", true)) return Result.success()

        val title = item.optString("title")
        val type = item.optString("type")
        val category = IndexerCategory.fromApi(item.optString("category"))
            ?: return Result.failure()
        val mediaType = if (type == "movie") MediaType.MOVIE else MediaType.TV
        return try {
            val providers = IndexerCatalog.builtIn().providersFor(category)
                .filter { mediaType in it.supportedMedia }
            val found = mutableListOf<ProviderResult>()
            ProviderSearchCoordinator(providers).search(
                MediaQuery(title, item.optInt("year").takeIf { it > 0 }, mediaType)
            ).collect { event ->
                if (event is ProviderSearchEvent.Results) found.addAll(event.results)
            }
            val ranked = ReleaseMatcher.rank(found, ReleaseMatchPreferences(
                item.optString("resolution"), item.optString("language"),
                originalLanguage = item.optString("original_language").takeIf { it.isNotBlank() }
            ))
            val best = ranked.firstOrNull { it.languageVerified && !it.result.magnetUri.isNullOrBlank() }
            if (best != null) {
                ContextCompat.startForegroundService(
                    applicationContext,
                    Intent(applicationContext, MediaPilotTorrentService::class.java)
                )
                var engine = MediaPilotTorrentService.engine
                repeat(20) {
                    if (engine == null) { delay(500); engine = MediaPilotTorrentService.engine }
                }
                val readyEngine = engine ?: error("Torrent engine did not become ready; monitoring search will be retried")
                readyEngine.addMagnet(best.result.magnetUri!!, File(applicationContext.filesDir, "downloads"))
                // Only mark the title as grabbed after addMagnet succeeds.
                updateRecord(prefs, records, id, "download_started", best.result.releaseTitle)
                return Result.success()
            }
            val attempts = item.optInt("attempts", 0) + 1
            updateRecord(prefs, records, id, "waiting", "No suitable release found", attempts)
            schedule(applicationContext, id, retryDelayHours(attempts))
            Result.success()
        } catch (_: Exception) {
            val attempts = item.optInt("attempts", 0) + 1
            updateRecord(prefs, records, id, "provider_error", "Search failed; will retry", attempts)
            schedule(applicationContext, id, 6)
            Result.success()
        }
    }

    private fun updateRecord(prefs: android.content.SharedPreferences, records: JSONArray, id: String,
                             state: String, message: String, attempts: Int? = null) {
        for (i in 0 until records.length()) {
            val row = records.optJSONObject(i) ?: continue
            if (row.optString("id") == id) {
                row.put("state", state).put("last_message", message)
                    .put("last_checked_at", System.currentTimeMillis())
                if (attempts != null) row.put("attempts", attempts)
                break
            }
        }
        prefs.edit().putString(KEY_RECORDS, records.toString()).apply()
    }

    companion object {
        const val PREFS = "mediapilot_monitoring"
        const val KEY_RECORDS = "monitored_titles"
        const val KEY_ID = "monitor_id"

        fun schedule(context: Context, id: String, delayHours: Long) {
            val request = OneTimeWorkRequestBuilder<MonitoringWorker>()
                .setInputData(Data.Builder().putString(KEY_ID, id).build())
                .setInitialDelay(delayHours, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "mediapilot-monitor-$id", ExistingWorkPolicy.REPLACE, request
            )
        }

        fun retryDelayHours(attempt: Int): Long = when (attempt) {
            1 -> 6L
            2 -> 12L
            else -> 24L
        }

        fun saveAndSchedule(context: Context, item: JSONObject) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val records = JSONArray(prefs.getString(KEY_RECORDS, "[]"))
            val id = item.getString("id")
            var replaced = false
            for (i in 0 until records.length()) {
                if (records.optJSONObject(i)?.optString("id") == id) {
                    records.put(i, item); replaced = true; break
                }
            }
            if (!replaced) records.put(item)
            prefs.edit().putString(KEY_RECORDS, records.toString()).apply()
            schedule(context, id, 6)
            RssMonitorWorker.ensureScheduled(context)
        }
    }
}
