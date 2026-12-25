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
import app.mediapilot.server.MediaPilotResourceOwnershipStore
import app.mediapilot.server.OwnedResourceType
import app.mediapilot.providers.*
import app.mediapilot.logging.MediaPilotLogStore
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
        if (!item.optBoolean("monitored", true) ||
            item.optString("state") in setOf("download_queued", "download_started")
        ) return Result.success()

        val title = item.optString("title")
        val type = item.optString("type")
        val category = IndexerCategory.fromApi(item.optString("category"))
            ?: return Result.failure()
        val mediaType = if (type == "movie") MediaType.MOVIE else MediaType.TV
        MediaPilotLogStore(applicationContext).record("INFO", "MONITOR", "Wanted-title scan started")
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
                originalLanguage = item.optString("original_language").takeIf { it.isNotBlank() },
                expectedTitle = title,
                year = item.optInt("year").takeIf { it > 0 },
                mediaType = mediaType
            ))
            MediaPilotLogStore(applicationContext).record("INFO", "MONITOR", "Wanted-title scan completed · ${found.size} releases evaluated")
            val best = ranked.firstOrNull { it.languageVerified && !it.result.magnetUri.isNullOrBlank() }
            if (best != null) {
                val ownership = MediaPilotResourceOwnershipStore(applicationContext)
                val claimed = try {
                    ownership.withResourceLock {
                        MonitorRecordStore.claimForGrab(applicationContext, id, best.result.releaseTitle)
                    }
                } finally {
                    ownership.close()
                }
                if (!claimed) return Result.success()
                try {
                    ContextCompat.startForegroundService(
                        applicationContext,
                        Intent(applicationContext, MediaPilotTorrentService::class.java)
                    )
                    var engine = MediaPilotTorrentService.engine
                    repeat(20) {
                        if (engine == null) { delay(500); engine = MediaPilotTorrentService.engine }
                    }
                    val readyEngine = engine ?: error("Torrent engine did not become ready; monitoring search will be retried")
                    val ownerId = item.optString("owner_user_id")
                    val queued = MediaPilotResourceOwnershipStore(applicationContext).use { ownershipStore ->
                        ownershipStore.withResourceLock {
                            if (!MonitorRecordStore.isClaimed(applicationContext, id)) {
                                null
                            } else {
                                val isNsfw = item.optString("category").equals("nsfw", ignoreCase = true)
                                val torrentId = readyEngine.addMagnet(
                                    best.result.magnetUri!!,
                                    File(applicationContext.filesDir, "downloads"),
                                    isNsfw = isNsfw
                                )
                                ownershipStore.assignLocked(
                                    torrentId, OwnedResourceType.DOWNLOAD,
                                    ownerId.ifBlank { "legacy-owner" }
                                )
                                MonitorRecordStore.finishGrab(
                                    applicationContext, id, true, "Download queued: " + best.result.releaseTitle
                                )
                                torrentId
                            }
                        }
                    }
                    if (queued == null) return Result.success()
                    MediaPilotLogStore(applicationContext).record("INFO", "MONITOR", "Wanted-title release queued for download")
                    return Result.success()
                } catch (failure: Exception) {
                    MonitorRecordStore.finishGrab(
                        applicationContext, id, false, "Download could not be queued; will retry"
                    )
                    throw failure
                }
            }
            val attempts = item.optInt("attempts", 0) + 1
            updateRecord(prefs, records, id, "waiting", "No suitable release found", attempts)
            schedule(applicationContext, id, retryDelayHours(attempts))
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            // A cancelled worker may have claimed the wanted item but not yet
            // completed the torrent enqueue. Release only an in-flight claim.
            MonitorRecordStore.releaseClaim(
                applicationContext, id, "Monitoring interrupted; will retry when work resumes"
            )
            throw cancelled
        } catch (failure: Exception) {
            MediaPilotLogStore(applicationContext).record("ERROR", "MONITOR", "Wanted-title scan failed: ${failure.javaClass.simpleName}")
            val attempts = item.optInt("attempts", 0) + 1
            updateRecord(prefs, records, id, "provider_error", "Search failed; will retry", attempts)
            schedule(applicationContext, id, 6)
            Result.success()
        }
    }

    private fun updateRecord(prefs: android.content.SharedPreferences, records: JSONArray, id: String,
                             state: String, message: String, attempts: Int? = null) {
        MonitorRecordStore.update(applicationContext, id, state, message, attempts)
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
            MonitorRecordStore.saveAndSchedule(context, item)
        }
    }
}
