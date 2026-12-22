package app.mediapilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.mediapilot.torrent.MediaPilotTorrentEngine
import app.mediapilot.torrent.TorrentQueueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Owns the process-wide libtorrent session. The LAN web service is intentionally
 * independent and does not start or stop this service.
 */
class MediaPilotDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var engine: MediaPilotTorrentEngine
    private var pollingJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        engine = sharedEngine(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                serviceScope.launch {
                    pollingJob?.cancel()
                    runCatching { engine.stop() }
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(startId)
                }
                return START_NOT_STICKY
            }
            ACTION_PAUSE_ALL -> {
                startForeground(NOTIFICATION_ID, notification("Updating download queue…", true))
                serviceScope.launch {
                    runCatching { engine.pauseAll() }
                    updateNotification()
                }
                return START_STICKY
            }
            ACTION_RESUME_ALL -> {
                startForeground(NOTIFICATION_ID, notification("Resuming download queue…", true))
                serviceScope.launch {
                    runCatching { engine.resumeAll() }
                    updateNotification()
                }
                return START_STICKY
            }
        }

        startForeground(NOTIFICATION_ID, notification("Starting torrent engine…", false))
        if (pollingJob?.isActive != true) {
            pollingJob = serviceScope.launch {
                try {
                    engine.start()
                    updateNotification()
                    while (isActive && engine.isStarted()) {
                        updateNotification()
                        delay(1500)
                    }
                } catch (error: Exception) {
                    updateNotification("Torrent engine error: ${error.message ?: "unknown error"}", false)
                    stopSelf(startId)
                }
            }
        } else {
            serviceScope.launch { updateNotification() }
        }
        return START_STICKY
    }

    private suspend fun updateNotification(overrideText: String? = null, ongoing: Boolean = true) {
        val snapshots = runCatching { engine.snapshots() }.getOrDefault(emptyList())
        val down = runCatching { engine.downloadRateBytesPerSecond() }.getOrDefault(0L)
        val up = runCatching { engine.uploadRateBytesPerSecond() }.getOrDefault(0L)
        val active = snapshots.count { !it.paused && !it.finished }
        val text = overrideText ?: "${snapshots.size} torrents · ↓ ${rate(down)} · ↑ ${rate(up)}"
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification(text, ongoing, active == 0))
    }

    private fun notification(text: String, ongoing: Boolean, paused: Boolean = false): Notification {
        val pauseIntent = PendingIntent.getService(
            this, 1, Intent(this, MediaPilotDownloadService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val resumeIntent = PendingIntent.getService(
            this, 2, Intent(this, MediaPilotDownloadService::class.java).setAction(ACTION_RESUME_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MediaPilot downloads")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (paused) builder.addAction(0, "Resume all", resumeIntent)
        else builder.addAction(0, "Pause all", pauseIntent)
        builder.addAction(0, "Stop engine", PendingIntent.getService(
            this, 3, Intent(this, MediaPilotDownloadService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ))
        return builder.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "MediaPilot downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "app.mediapilot.download.START"
        const val ACTION_STOP = "app.mediapilot.download.STOP"
        const val ACTION_PAUSE_ALL = "app.mediapilot.download.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "app.mediapilot.download.RESUME_ALL"
        private const val CHANNEL_ID = "mediapilot_downloads"
        private const val NOTIFICATION_ID = 8790

        @Volatile private var engineInstance: MediaPilotTorrentEngine? = null

        fun engine(context: Context): MediaPilotTorrentEngine = sharedEngine(context)

        private fun sharedEngine(context: Context): MediaPilotTorrentEngine =
            engineInstance ?: synchronized(this) {
                engineInstance ?: MediaPilotTorrentEngine(
                    queueStore = TorrentQueueStore(File(context.applicationContext.filesDir, "torrent-queue.properties"))
                ).also { engineInstance = it }
            }

        private fun rate(bytes: Long): String = when {
            bytes >= 1024L * 1024L -> "${"%.2f".format(bytes / 1048576.0)} MB/s"
            bytes >= 1024L -> "${"%.1f".format(bytes / 1024.0)} KB/s"
            else -> "${bytes} B/s"
        }
    }
}
