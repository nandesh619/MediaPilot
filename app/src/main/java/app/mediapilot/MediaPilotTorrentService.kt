package app.mediapilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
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

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        engine = MediaPilotTorrentEngine(
            queueStore = TorrentQueueStore(java.io.File(filesDir, "torrent-queue.properties"))
        )
        serviceScope.launch {
            try {
                engine?.start()
            } catch (_: Exception) {
                // The Downloads screen surfaces engine startup errors and permits retry.
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MediaPilot downloads")
            .setContentText("Torrent engine is running in the background")
            .setOngoing(true)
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

        @Volatile
        var engine: MediaPilotTorrentEngine? = null
            private set
    }
}
