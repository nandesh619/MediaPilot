package app.mediapilot

import android.app.Application
import android.os.Process
import app.mediapilot.logging.MediaPilotLogStore

class MediaPilotApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Seed the server's existing TMDB preference from the CI-provided key.
        // A key already configured on the device always takes precedence.
        val tmdbKey = BuildConfig.TMDB_API_KEY
        if (tmdbKey.isNotBlank()) {
            val serverPrefs = getSharedPreferences("mediapilot", MODE_PRIVATE)
            if (serverPrefs.getString("tmdb_api_key", "").isNullOrBlank()) {
                serverPrefs.edit().putString("tmdb_api_key", tmdbKey).apply()
            }
        }
        val logs = MediaPilotLogStore(this)
        logs.record("INFO", "APP", "Application process started")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            runCatching {
                val frames = failure.stackTrace.take(12).joinToString(" <- ") {
                    "${it.className}.${it.methodName}:${it.lineNumber}"
                }
                logs.record(
                    "FATAL",
                    "CRASH",
                    "Uncaught exception on thread ${thread.name}: ${failure.javaClass.name}; frames: $frames"
                )
            }
            if (previous != null) previous.uncaughtException(thread, failure)
            else {
                Process.killProcess(Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }
}
