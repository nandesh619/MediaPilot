package app.mediapilot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.mediapilot.logging.MediaPilotLogStore

/** Restores the user-enabled server after device boot or app replacement. */
class MediaPilotBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences("mediapilot", Context.MODE_PRIVATE)
        if (!prefs.getBoolean(AUTO_START_PREF, true)) return
        MediaPilotLogStore(context).record("INFO", "BOOT", "Restoring MediaPilot services after $action")
        ContextCompat.startForegroundService(context, Intent(context, MediaPilotTorrentService::class.java))
        ContextCompat.startForegroundService(context, Intent(context, MediaPilotWebService::class.java))
    }
    companion object { const val AUTO_START_PREF = "auto_start_server" }
}
