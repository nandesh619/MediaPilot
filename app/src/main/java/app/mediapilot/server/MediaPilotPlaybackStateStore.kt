package app.mediapilot.server

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest
import java.math.BigDecimal

enum class MediaPilotPlaybackStatus { PLAYING, PAUSED, STOPPED }

/** Parses a JSON number only when it is an exact signed 64-bit integer. */
internal fun parseIntegralPlaybackMillis(value: Any?): Long? {
    if (value !is Number) return null
    return try {
        BigDecimal(value.toString()).longValueExact()
    } catch (_: ArithmeticException) {
        null
    } catch (_: NumberFormatException) {
        null
    }
}

internal data class MediaPilotPlaybackRequest(
    val status: MediaPilotPlaybackStatus,
    val positionMs: Long,
    val durationMs: Long
)

/** Validates the complete playback PUT payload before the route touches storage. */
internal fun parseMediaPilotPlaybackRequest(body: JSONObject?): MediaPilotPlaybackRequest? {
    body ?: return null
    val status = when ((body.opt("status") as? String ?: return null).lowercase()) {
        "playing" -> MediaPilotPlaybackStatus.PLAYING
        "paused" -> MediaPilotPlaybackStatus.PAUSED
        "stopped" -> MediaPilotPlaybackStatus.STOPPED
        else -> return null
    }
    val position = parseIntegralPlaybackMillis(body.opt("position_ms")) ?: return null
    val duration = parseIntegralPlaybackMillis(body.opt("duration_ms")) ?: return null
    if (position < 0L || duration < 0L || position > duration) return null
    return MediaPilotPlaybackRequest(status, position, duration)
}

data class MediaPilotPlaybackState(
    val mediaId: String,
    val status: MediaPilotPlaybackStatus,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long
)

/** Per-account durable playback position, keyed by a one-way account/media digest. */
class MediaPilotPlaybackStateStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("mediapilot_playback_state", Context.MODE_PRIVATE)

    fun get(accountId: String, mediaId: String): MediaPilotPlaybackState? {
        val raw = preferences.getString(key(accountId, mediaId), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            MediaPilotPlaybackState(
                mediaId = json.getString("media_id"),
                status = MediaPilotPlaybackStatus.valueOf(json.getString("status")),
                positionMs = json.getLong("position_ms"),
                durationMs = json.getLong("duration_ms"),
                updatedAt = json.getLong("updated_at")
            )
        }.getOrNull()
    }

    fun put(
        accountId: String,
        mediaId: String,
        status: MediaPilotPlaybackStatus,
        positionMs: Long,
        durationMs: Long,
        now: Long = System.currentTimeMillis()
    ): MediaPilotPlaybackState {
        require(accountId.isNotBlank()) { "Account id is required." }
        require(mediaId.isNotBlank() && mediaId.length <= 128) { "A valid media id is required." }
        require(positionMs >= 0L && durationMs >= 0L && positionMs <= durationMs) {
            "Playback position must be between zero and duration."
        }
        val state = MediaPilotPlaybackState(mediaId, status, positionMs, durationMs, now)
        val json = JSONObject()
            .put("media_id", mediaId)
            .put("status", status.name)
            .put("position_ms", positionMs)
            .put("duration_ms", durationMs)
            .put("updated_at", now)
        check(preferences.edit().putString(key(accountId, mediaId), json.toString()).commit()) {
            "Playback state could not be saved."
        }
        return state
    }

    private fun key(accountId: String, mediaId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$accountId:$mediaId".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "state_$digest"
    }
}
