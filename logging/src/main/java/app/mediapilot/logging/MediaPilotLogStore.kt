package app.mediapilot.logging

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun sanitizeMediaPilotLogMessage(message: String): String = message
    .replace(Regex("(?i)https?://[^\\s]+"), "[url redacted]")
    .replace(Regex("(?i)magnet:\\?[^\\s]+"), "[magnet redacted]")
    .replace(Regex("(?i)bearer\\s+[^\\s]+"), "Bearer [redacted]")
    .replace(Regex("[\\r\\n\\t]+"), " ")
    .take(1200)


/** Small, append-only diagnostic journal. Secrets and request bodies must never be passed here. */
class MediaPilotLogStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(File(appContext.noBackupFilesDir, "mediapilot-logs"), "events.jsonl")

    companion object {
        const val LOGGING_ENABLED_PREF = "logging_enabled"
        private const val MAX_BYTES = 2L * 1024L * 1024L
        private val lock = Any()
        private val recentEvents = mutableMapOf<String, Long>()

        fun isEnabled(context: Context): Boolean =
            context.applicationContext.getSharedPreferences("mediapilot", Context.MODE_PRIVATE)
                .getBoolean(LOGGING_ENABLED_PREF, true)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.applicationContext.getSharedPreferences("mediapilot", Context.MODE_PRIVATE)
                .edit().putBoolean(LOGGING_ENABLED_PREF, enabled).apply()
        }
    }

    data class Entry(
        val timestamp: Long,
        val level: String,
        val source: String,
        val message: String
    ) {
        fun displayTime(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("Asia/Kolkata") }
            .format(Date(timestamp)) + " IST"
    }

    fun recordIfChanged(level: String, source: String, message: String, windowMs: Long = 2500L): Boolean {
        val key = source + "\u0000" + message
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val previous = recentEvents[key]
            if (previous != null && now - previous < windowMs.coerceAtLeast(0L)) return false
            recentEvents[key] = now
            if (recentEvents.size > 256) {
                val oldest = recentEvents.minByOrNull { it.value }?.key
                if (oldest != null) recentEvents.remove(oldest)
            }
        }
        record(level, source, message)
        return true
    }

    fun record(level: String, source: String, message: String) {
        if (!isEnabled(appContext)) return
        val safeLevel = level.uppercase(Locale.US).take(12)
        val safeSource = source.take(48)
        val safeMessage = sanitizeMediaPilotLogMessage(message)
        synchronized(lock) {
            file.parentFile?.mkdirs()
            if (file.exists() && file.length() >= MAX_BYTES) {
                val rotated = File(file.parentFile, "events.previous.jsonl")
                if (rotated.exists()) rotated.delete()
                file.renameTo(rotated)
            }
            val row = JSONObject()
                .put("timestamp", System.currentTimeMillis())
                .put("level", safeLevel)
                .put("source", safeSource)
                .put("message", safeMessage)
            file.appendText(row.toString() + "\n", Charsets.UTF_8)
        }
    }

    fun read(limit: Int = 500): List<Entry> = synchronized(lock) {
        val previous = File(file.parentFile, "events.previous.jsonl")
        if (!file.isFile && !previous.isFile) return@synchronized emptyList()
        sequenceOf(previous, file).filter { it.isFile }.flatMap { it.readLines(Charsets.UTF_8).asSequence() }
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                runCatching {
                    val row = JSONObject(line)
                    Entry(
                        timestamp = row.getLong("timestamp"),
                        level = row.optString("level", "INFO"),
                        source = row.optString("source", "SYSTEM"),
                        message = row.optString("message", "")
                    )
                }.getOrNull()
            }
            .toList()
            .takeLast(limit.coerceIn(1, 2000))
            .asReversed()
    }

    fun clear() = synchronized(lock) {
        if (file.exists()) file.delete()
        File(file.parentFile, "events.previous.jsonl").takeIf { it.exists() }?.delete()
    }

    fun exportText(limit: Int = 2000): String = read(limit).asReversed().joinToString("\n") {
        "${it.displayTime()} [${it.level}] [${it.source}] ${it.message}"
    }

}
