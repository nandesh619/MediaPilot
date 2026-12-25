package app.mediapilot

import android.app.Application
import android.os.Process
import app.mediapilot.logging.MediaPilotLogStore

class MediaPilotApplication : Application() {
    override fun onCreate() {
        super.onCreate()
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
