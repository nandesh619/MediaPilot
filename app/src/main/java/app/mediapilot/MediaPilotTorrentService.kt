package app.mediapilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.app.PendingIntent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.mediapilot.library.ImportJobStore
import app.mediapilot.torrent.MediaPilotTorrentEngine
import app.mediapilot.torrent.TorrentQueueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
        engine = MediaPilotTorrentEngine(
            queueStore = TorrentQueueStore(java.io.File(filesDir, "torrent-queue.properties")),
            resumeStore = app.mediapilot.torrent.TorrentResumeStore(java.io.File(filesDir, "torrent-resume"))
        )
        serviceScope.launch {
            try {
                val recovered = importJobStore.recoverInterruptedJobs()
                if (recovered > 0) updateNotificationText("$recovered interrupted import(s) need review")
            } catch (failure: Exception) {
                updateNotificationText("Import recovery needs attention: " +
                    (failure.message ?: failure.javaClass.simpleName))
            }
            try {
                engine?.start()
                var lastResumeSaveAt = 0L
                while (true) {
                    val torrents = engine?.snapshots().orEmpty()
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
                    if (now - lastResumeSaveAt >= 60_000L) {
                        engine?.saveResumeData()
                        lastResumeSaveAt = now
                    }
                    kotlinx.coroutines.delay(1000)
                }
            } catch (_: Exception) {
                updateNotificationText("Torrent engine needs attention")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        val scopeJob = serviceScope.coroutineContext[kotlinx.coroutines.Job]
        scopeJob?.cancel()
        if (::importJobStore.isInitialized) {
            if (scopeJob != null) scopeJob.invokeOnCompletion { importJobStore.close() }
            else importJobStore.close()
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
        const val KEEP_IDLE_SERVICE_PREF = "keep_torrent_service_idle"

        @Volatile
        var engine: MediaPilotTorrentEngine? = null
            private set
    }
}
