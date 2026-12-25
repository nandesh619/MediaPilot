package app.mediapilot

import android.content.Context
import android.content.Intent
import android.util.Xml
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.Constraints
import androidx.work.PeriodicWorkRequestBuilder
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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.xmlpull.v1.XmlPullParser

/**
 * RSS is a fast discovery trigger. A feed item never bypasses MediaPilot's normal
 * provider search, verified-language rules or release matcher. Scheduled searches
 * remain the fallback for older releases and feeds without a matching item.
 */
class RssMonitorWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(MonitoringWorker.PREFS, Context.MODE_PRIVATE)
        val records = JSONArray(prefs.getString(MonitoringWorker.KEY_RECORDS, "[]"))
        val monitored = (0 until records.length()).mapNotNull { records.optJSONObject(it) }
            .filter { it.optBoolean("monitored", true) && it.optString("state") !in setOf("download_started", "download_queued") }
        if (monitored.isEmpty()) return Result.success()
        MediaPilotLogStore(applicationContext).record("INFO", "MONITOR", "RSS monitor scan started · ${monitored.size} active monitors")
        val claimedIds = mutableSetOf<String>()
        return try {
            if (isStopped) return Result.retry()
            val feedTitles = fetchFeedTitles(EZTV_RSS_URL)
            if (isStopped) return Result.retry()
            if (feedTitles.isEmpty()) return Result.retry()
            val candidates = monitored.filter { record ->
                record.optString("type") == "tv" &&
                    feedTitles.any { titleMatches(record.optString("title"), it) }
            }
            for (record in candidates) {
                if (isStopped) return Result.retry()
                val category = IndexerCategory.fromApi(record.optString("category")) ?: continue
                val providers = IndexerCatalog.builtIn().providersFor(category)
                    .filter { MediaType.TV in it.supportedMedia }
                val found = mutableListOf<ProviderResult>()
                ProviderSearchCoordinator(providers).search(
                    MediaQuery(record.optString("title"), record.optInt("year").takeIf { it > 0 }, MediaType.TV)
                ).collect { event ->
                    if (isStopped) throw kotlinx.coroutines.CancellationException("RSS worker stopped")
                    if (event is ProviderSearchEvent.Results) found.addAll(event.results)
                }
                if (isStopped) throw kotlinx.coroutines.CancellationException("RSS worker stopped")
                val ranked = ReleaseMatcher.rank(found, ReleaseMatchPreferences(
                    record.optString("resolution"), record.optString("language"),
                    originalLanguage = record.optString("original_language").takeIf { it.isNotBlank() },
                    expectedTitle = record.optString("title"),
                    year = record.optInt("year").takeIf { it > 0 },
                    mediaType = MediaType.TV
                ))
                val best = ranked.firstOrNull { it.languageVerified && !it.result.magnetUri.isNullOrBlank() } ?: continue
                if (isStopped) throw kotlinx.coroutines.CancellationException("RSS worker stopped")
                val id = record.optString("id")
                if (!MonitorRecordStore.claimForGrab(applicationContext, id, best.result.releaseTitle)) continue
                claimedIds += id
                try {
                    ContextCompat.startForegroundService(
                        applicationContext, Intent(applicationContext, MediaPilotTorrentService::class.java)
                    )
                    var engine = MediaPilotTorrentService.engine
                    repeat(20) { if (engine == null) { delay(500); engine = MediaPilotTorrentService.engine } }
                    val readyEngine = engine ?: error("Torrent engine did not become ready; RSS match will be retried")
                    val ownership = MediaPilotResourceOwnershipStore(applicationContext)
                    val torrentId = try {
                        ownership.withResourceLock {
                            if (isStopped || !MonitorRecordStore.isClaimed(applicationContext, id)) {
                                null
                            } else {
                                val addedId = readyEngine.addMagnet(
                                    best.result.magnetUri!!,
                                    File(applicationContext.filesDir, "downloads"),
                                    isNsfw = record.optString("category").equals("nsfw", ignoreCase = true)
                                )
                                val ownerId = record.optString("owner_user_id")
                                ownership.assignLocked(
                                    addedId, OwnedResourceType.DOWNLOAD,
                                    ownerId.ifBlank { "legacy-owner" }
                                )
                                MonitorRecordStore.finishGrab(
                                    applicationContext, id, true, "RSS download queued: " + best.result.releaseTitle
                                )
                                addedId
                            }
                        }
                    } finally {
                        ownership.close()
                    }
                    if (torrentId == null) continue
                } catch (failure: Exception) {
                    MonitorRecordStore.finishGrab(
                        applicationContext, id, false, "RSS download could not be queued; will retry"
                    )
                    throw failure
                }
            }
            prefs.edit().putLong(PREF_LAST_SUCCESS, System.currentTimeMillis()).apply()
            MediaPilotLogStore(applicationContext).record("INFO", "MONITOR", "RSS monitor scan completed")
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            claimedIds.forEach { claimedId ->
                MonitorRecordStore.releaseClaim(
                    applicationContext, claimedId, "RSS scan interrupted; will retry"
                )
            }
            throw cancelled
        } catch (failure: Exception) {
            MediaPilotLogStore(applicationContext).record("ERROR", "MONITOR", "RSS monitor scan failed: ${failure.javaClass.simpleName}")
            prefs.edit().putLong(PREF_LAST_ERROR, System.currentTimeMillis()).apply()
            Result.retry()
        }
    }

    private fun fetchFeedTitles(feedUrl: String): List<String> {
        val connection = (URL(feedUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("User-Agent", "MediaPilot/0.4 RSS")
            setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml")
        }
        try {
            if (connection.responseCode !in 200..299) error("RSS HTTP ${connection.responseCode}")
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            parser.setInput(connection.inputStream, "UTF-8")
            val titles = mutableListOf<String>()
            var inItem = false
            var itemTitle: String? = null
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name.lowercase(Locale.ROOT)) {
                        "item", "entry" -> { inItem = true; itemTitle = null }
                        "title" -> if (inItem) itemTitle = parser.nextText().trim()
                    }
                    XmlPullParser.END_TAG -> if (parser.name.equals("item", true) || parser.name.equals("entry", true)) {
                        itemTitle?.takeIf { it.isNotBlank() }?.let(titles::add)
                        inItem = false
                    }
                }
                event = parser.next()
            }
            return titles
        } finally {
            connection.disconnect()
        }
    }

    private fun titleMatches(title: String, release: String): Boolean {
        val wanted = tokens(title)
        val candidate = tokens(release)
        if (wanted.isEmpty() || candidate.size < wanted.size) return false
        return candidate.windowed(wanted.size).any { it == wanted }
    }

    private fun tokens(value: String): List<String> =
        value.lowercase(Locale.ROOT).split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }

    companion object {
        private const val WORK_NAME = "mediapilot-rss-monitor"
        private const val EZTV_RSS_URL = "https://eztvx.to/ezrss.xml"
        const val PREF_LAST_SUCCESS = "rss_last_success"
        const val PREF_LAST_ERROR = "rss_last_error"

        fun ensureScheduled(context: Context) {
            val request = PeriodicWorkRequestBuilder<RssMonitorWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }
}
