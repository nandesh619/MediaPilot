package app.mediapilot.library

/**
 * A single RFC 7233 byte range for a seekable media resource.
 *
 * MediaPilot intentionally supports one range per request (the form used by Kodi
 * for seeking). Multiple ranges are rejected rather than silently mis-served.
 */
data class MediaByteRange(val start: Long, val endInclusive: Long) {
    val length: Long get() = endInclusive - start + 1L

    fun contentRange(totalLength: Long): String =
        "bytes $start-$endInclusive/$totalLength"
}

sealed interface MediaRangeResult {
    data class Satisfiable(val range: MediaByteRange) : MediaRangeResult
    data object Unsatisfiable : MediaRangeResult
    data object NotRequested : MediaRangeResult
}

object MediaByteRangeParser {
    /**
     * Parses a Range header against a known resource length.
     * Returns Unsatisfiable for malformed, unsupported, overflowing or out-of-bounds ranges.
     */
    fun parse(header: String?, totalLength: Long): MediaRangeResult {
        if (header.isNullOrBlank()) return MediaRangeResult.NotRequested
        if (totalLength < 0L) return MediaRangeResult.Unsatisfiable

        val value = header.trim()
        if (!value.startsWith("bytes=", ignoreCase = true)) return MediaRangeResult.Unsatisfiable
        val spec = value.substringAfter('=', "").trim()
        if (spec.isEmpty() || spec.contains(',')) return MediaRangeResult.Unsatisfiable

        val dash = spec.indexOf('-')
        if (dash < 0 || dash != spec.lastIndexOf('-')) return MediaRangeResult.Unsatisfiable

        val left = spec.substring(0, dash).trim()
        val right = spec.substring(dash + 1).trim()
        if (left.isEmpty() && right.isEmpty()) return MediaRangeResult.Unsatisfiable
        if (totalLength == 0L) return MediaRangeResult.Unsatisfiable

        return if (left.isEmpty()) {
            val suffixLength = right.toLongOrNull()
                ?: return MediaRangeResult.Unsatisfiable
            if (suffixLength <= 0L) return MediaRangeResult.Unsatisfiable
            val start = if (suffixLength >= totalLength) 0L else totalLength - suffixLength
            MediaRangeResult.Satisfiable(MediaByteRange(start, totalLength - 1L))
        } else {
            val start = left.toLongOrNull()
                ?: return MediaRangeResult.Unsatisfiable
            if (start < 0L || start >= totalLength) return MediaRangeResult.Unsatisfiable

            val requestedEnd = if (right.isEmpty()) {
                totalLength - 1L
            } else {
                right.toLongOrNull() ?: return MediaRangeResult.Unsatisfiable
            }
            if (requestedEnd < start) return MediaRangeResult.Unsatisfiable
            MediaRangeResult.Satisfiable(
                MediaByteRange(start, minOf(requestedEnd, totalLength - 1L))
            )
        }
    }
}
