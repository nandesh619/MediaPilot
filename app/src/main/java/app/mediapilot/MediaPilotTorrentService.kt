package app.mediapilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.app.PendingIntent
import android.os.Build
import android.os.IBinder
import android.net.Uri
import androidx.core.app.NotificationCompat
import app.mediapilot.library.ImportJobStore
import app.mediapilot.library.CompletedTorrentImportEnqueuer
import app.mediapilot.library.CompletedImportJobStore
import app.mediapilot.library.SafStorageAccess
import app.mediapilot.library.ImportRecoveryCoordinator
import app.mediapilot.torrent.MediaPilotTorrentEngine
import app.mediapilot.torrent.TorrentQueueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Process-lifetime owner for the libtorrent session. The Activity only observes
 * and calls this engine; leaving or recreating a Compose screen cannot destroy it.
 */
class MediaPilotTorrentService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var foregroundActive = false
    private lateinit var importJobStore: ImportJobStore

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        foregroundActive = true
        importJobStore = ImportJobStore(this)
        val importRecovery = ImportRecoveryCoordinator(this, importJobStore)
        val completedImportEnqueuer = CompletedTorrentImportEnqueuer(
            CompletedImportJobStore { job -> importJobStore.enqueueIfAbsent(job) }
        )
        val currentEngine = MediaPilotTorrentEngine(
            queueStore = TorrentQueueStore(java.io.File(filesDir, "torrent-queue.properties")),
            resumeStore = app.mediapilot.torrent.TorrentResumeStore(java.io.File(filesDir, "torrent-resume"))
        )
        engine = currentEngine

        serviceScope.launch {
            // Recover the journal once. The engine itself can then be restarted after
            // transient start/monitoring failures without reopening the SQLite store.
            try {
                importJobStore.recoverInterruptedJobs()
                val summary = importRecovery.runOnce()
                if (summary.needsReview > 0 || summary.failed > 0) {
                    updateNotificationText("Import recovery: ${summary.needsReview} need review, ${summary.failed} retrying")
                }
            } catch (failure: Exception) {
                updateNotificationText("Import recovery needs attention: " +
                    (failure.message ?: failure.javaClass.simpleName))
            }

            var retryDelayMs = INITIAL_RETRY_DELAY_MS
            var lastResumeSaveAt = 0L
            var lastImportRecoveryAt = System.currentTimeMillis()
            var healthySince = 0L
            while (currentCoroutineContext().isActive) {
                try {
                    currentEngine.start()
                    healthySince = System.currentTimeMillis()
                    while (currentCoroutineContext().isActive) {
                        val torrents = currentEngine.snapshots()
                        val activeDownloads = torrents.count { !it.paused && !it.finished }
                        val keepIdle = getSharedPreferences("mediapilot", MODE_PRIVATE)
                            .getBoolean(KEEP_IDLE_SERVICE_PREF, false)
                        if (activeDownloads > 0 || keepIdle) {
                            if (!foregroundActive) {
                                startForeground(NOTIFICATION_ID, buildNotification())
                                foregroundActive = true
                            }
                            updateDownloadNotification(torrents)
                        } else if (foregroundActive) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            foregroundActive = false
                        }
                        val now = System.currentTimeMillis()
                        if (now - healthySince >= HEALTHY_RESET_INTERVAL_MS) {
                            retryDelayMs = INITIAL_RETRY_DELAY_MS
                        }
                        if (now - lastResumeSaveAt >= RESUME_SAVE_INTERVAL_MS) {
                            currentEngine.saveResumeData()
                            lastResumeSaveAt = now
                        }
                        if (now - lastImportRecoveryAt >= IMPORT_RECOVERY_INTERVAL_MS) {
                            // Do not release a completed torrent until every payload file
                            // has a durable import journal entry. If storage is not selected
                            // or is offline, keep the completed torrent and its data intact.
                            runCatching {
                                val selectedTree = getSharedPreferences("mediapilot_library", MODE_PRIVATE)
                                    .getString("library_tree_uri", null)
                                if (!selectedTree.isNullOrBlank()) {
                                    val treeUri = Uri.parse(selectedTree)
                                    if (SafStorageAccess.inspectTree(this@MediaPilotTorrentService, treeUri).isAvailable) {
                                        currentEngine.snapshots().filter { it.finished }.forEach { snapshot ->
                                            val completed = currentEngine.completedDownload(snapshot.id) ?: return@forEach
                                            val queued = completedImportEnqueuer.enqueue(
                                                completed.id, completed.name, completed.directory, treeUri
                                            )
                                            if (queued >= 0) {
                                                currentEngine.releaseCompletedDownload(completed.id)
                                                updateNotificationText("Import queued · ${completed.name}")
                                            }
                                        }
                                    }
                                }
                                importRecovery.runOnce()
                            }.onFailure { recoveryFailure ->
                                updateNotificationText("Import recovery needs attention: " +
                                    (recoveryFailure.message ?: recoveryFailure.javaClass.simpleName))
                            }
                            lastImportRecoveryAt = now
                        }
                        delay(MONITOR_INTERVAL_MS)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // Keep the service in the foreground while recovering. Do not
                    // create another engine/session; retry the same owner instance.
                    if (!foregroundActive) {
                        startForeground(NOTIFICATION_ID, buildNotification())
                        foregroundActive = true
                    }
                    val detail = failure.message ?: failure.javaClass.simpleName
                    updateNotificationText("Torrent engine recovering: $detail")
                    // Tear down a partially failed session before retrying start().
                    // stop() resets the engine's started flag even if native shutdown reports an error.
                    runCatching { currentEngine.stop() }
                        .onFailure { stopFailure ->
                            updateNotificationText("Torrent recovery shutdown warning: " +
                                (stopFailure.message ?: stopFailure.javaClass.simpleName))
                        }
                    delay(retryDelayMs)
                    retryDelayMs = (retryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        val scopeJob = serviceScope.coroutineContext[kotlinx.coroutines.Job]
        // Stop new monitor/save calls before taking the engine mutex for shutdown.
        scopeJob?.cancel()
        val currentEngine = engine
        engine = null
        if (::importJobStore.isInitialized && scopeJob != null) {
            // Close the journal only after its recovery coroutine has completed.
            scopeJob.invokeOnCompletion { importJobStore.close() }
        } else if (::importJobStore.isInitialized) {
            importJobStore.close()
        }
        if (currentEngine != null) {
            // Never block Android's main thread in Service.onDestroy(). Keep shutdown
            // on a dedicated thread so fast-resume alerts can be collected without ANR risk.
            Thread({
                runBlocking(Dispatchers.IO) {
                    withTimeoutOrNull(SERVICE_SHUTDOWN_TIMEOUT_MS) {
                        runCatching { currentEngine.stop() }
                    }
                }
            }, "MediaPilot-engine-shutdown").apply {
                isDaemon = false
                start()
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun updateDownloadNotification(torrents: List<app.mediapilot.torrent.TorrentSnapshot>) {
        val currentEngine = engine ?: return
        val downloading = torrents.count { !it.paused && !it.finished }
        val rate = currentEngine.downloadRateBytesPerSecond()
        val text = if (downloading > 0) "$downloading active · ${formatRate(rate)}"
            else if (torrents.isNotEmpty()) "No active downloads · ${torrents.size} in queue"
            else "Ready for downloads"
        updateNotificationText(text)
    }

    private fun formatRate(bytesPerSecond: Long): String = when {
        bytesPerSecond >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0))
        bytesPerSecond >= 1024L -> String.format(java.util.Locale.US, "%.0f KB/s", bytesPerSecond / 1024.0)
        else -> "$bytesPerSecond B/s"
    }

    private fun updateNotificationText(text: String) {
        val openApp = PendingIntent.getActivity(this, 4103,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MediaPilot · Downloading in background")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\nDownloads continue when you leave MediaPilot."))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MediaPilot · Downloading in background")
            .setContentText("Starting torrent engine…")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MediaPilot downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Keeps user-requested torrent downloads running" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "mediapilot_downloads"
        private const val NOTIFICATION_ID = 4102
        private const val MONITOR_INTERVAL_MS = 1_000L
        private const val RESUME_SAVE_INTERVAL_MS = 60_000L
        private const val IMPORT_RECOVERY_INTERVAL_MS = 30_000L
        private const val INITIAL_RETRY_DELAY_MS = 2_000L
        private const val MAX_RETRY_DELAY_MS = 60_000L
        private const val HEALTHY_RESET_INTERVAL_MS = 30_000L
        private const val SERVICE_SHUTDOWN_TIMEOUT_MS = 10_000L
        const val KEEP_IDLE_SERVICE_PREF = "keep_torrent_service_idle"

        @Volatile
        var engine: MediaPilotTorrentEngine? = null
            private set
    }
}
