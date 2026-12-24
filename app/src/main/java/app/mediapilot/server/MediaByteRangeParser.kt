package app.mediapilot.server

/**
 * A single RFC 9110 byte range resolved against a known representation length.
 * Offsets are Long so media files larger than 2 GiB are supported.
 */
data class MediaByteRange(val start: Long, val endInclusive: Long) {
    init {
        require(start >= 0L)
        require(endInclusive >= start)
    }

    val length: Long get() = endInclusive - start + 1L
}

sealed interface MediaRangeResult {
    data class Partial(val range: MediaByteRange) : MediaRangeResult
    data object FullResponse : MediaRangeResult
    data object Unsatisfiable : MediaRangeResult
}

/**
 * Resolves one bytes range. Multiple ranges are deliberately rejected for now;
 * callers should return 416 rather than accidentally serving the wrong segment.
 */
object MediaByteRangeParser {
    fun parse(header: String?, representationLength: Long): MediaRangeResult {
        require(representationLength >= 0L) { "Representation length cannot be negative" }
        if (header.isNullOrBlank()) return MediaRangeResult.FullResponse

        val value = header.trim()
        if (!value.startsWith("bytes=", ignoreCase = true)) {
            return MediaRangeResult.FullResponse
        }
        val spec = value.substringAfter('=').trim()
        if (spec.isEmpty() || ',' in spec || representationLength == 0L) {
            return MediaRangeResult.Unsatisfiable
        }

        val separator = spec.indexOf('-')
        if (separator < 0 || separator != spec.lastIndexOf('-')) {
            return MediaRangeResult.Unsatisfiable
        }
        val first = spec.substring(0, separator).trim()
        val last = spec.substring(separator + 1).trim()
        if (first.isEmpty()) {
            val suffixLength = last.toLongOrNull()
                ?: return MediaRangeResult.Unsatisfiable
            if (suffixLength <= 0L) return MediaRangeResult.Unsatisfiable
            val start = (representationLength - suffixLength.coerceAtMost(representationLength))
            return MediaRangeResult.Partial(MediaByteRange(start, representationLength - 1L))
        }

        val start = first.toLongOrNull() ?: return MediaRangeResult.Unsatisfiable
        if (start < 0L || start >= representationLength) return MediaRangeResult.Unsatisfiable
        val requestedEnd = if (last.isEmpty()) {
            representationLength - 1L
        } else {
            last.toLongOrNull() ?: return MediaRangeResult.Unsatisfiable
        }
        if (requestedEnd < start) return MediaRangeResult.Unsatisfiable
        return MediaRangeResult.Partial(
            MediaByteRange(start, requestedEnd.coerceAtMost(representationLength - 1L))
        )
    }
}
