package app.mediapilot.library

import app.mediapilot.tmdb.TmdbMediaType
import app.mediapilot.tmdb.TmdbTitle
import java.text.Normalizer
import java.util.Locale

enum class IdentityResolutionStatus { MATCHED, AMBIGUOUS, NO_MATCH, TYPE_MISMATCH, YEAR_MISMATCH }

data class MediaIdentityCandidate(
    val tmdbId: Int,
    val mediaType: TmdbMediaType,
    val title: String,
    val year: Int?
)

data class MediaIdentityResolution(
    val status: IdentityResolutionStatus,
    val selected: MediaIdentityCandidate? = null,
    val candidates: List<MediaIdentityCandidate> = emptyList(),
    val reason: String
)

/** Conservative filename-to-TMDB resolver: uncertain matches require user review. */
object MediaIdentityResolver {
    fun resolve(parsed: ParsedMediaFile, results: List<TmdbTitle>): MediaIdentityResolution {
        if (parsed.kind != ParsedMediaKind.MOVIE && parsed.kind != ParsedMediaKind.EPISODE &&
            parsed.kind != ParsedMediaKind.SEASON_PACK
        ) return MediaIdentityResolution(
            IdentityResolutionStatus.NO_MATCH, reason = "Filename does not contain a supported movie or TV identity."
        )
        val expectedType = if (parsed.kind == ParsedMediaKind.MOVIE) TmdbMediaType.MOVIE else TmdbMediaType.TV
        val typed = results.filter { it.mediaType == expectedType }
        if (typed.isEmpty()) return MediaIdentityResolution(
            if (results.isEmpty()) IdentityResolutionStatus.NO_MATCH else IdentityResolutionStatus.TYPE_MISMATCH,
            reason = "No TMDB results of the expected media type."
        )
        val wanted = normalize(parsed.title.orEmpty())
        if (wanted.isBlank()) return MediaIdentityResolution(
            IdentityResolutionStatus.NO_MATCH, reason = "Could not extract a usable title from the filename."
        )
        val exact = typed.filter { normalize(it.title) == wanted }
        if (exact.isEmpty()) return MediaIdentityResolution(
            IdentityResolutionStatus.NO_MATCH, reason = "No exact normalized title match; manual review required."
        )
        val mapped = exact.map {
            MediaIdentityCandidate(it.id, it.mediaType, it.title, it.year?.toIntOrNull())
        }
        if (parsed.kind == ParsedMediaKind.MOVIE && parsed.year != null) {
            val yearMatches = mapped.filter { it.year == parsed.year }
            if (yearMatches.isEmpty()) return MediaIdentityResolution(
                IdentityResolutionStatus.YEAR_MISMATCH, candidates = mapped,
                reason = "Title matched, but no TMDB result has the filename year " + parsed.year + "."
            )
            if (yearMatches.size == 1) return MediaIdentityResolution(
                IdentityResolutionStatus.MATCHED, yearMatches.single(), yearMatches,
                "Exact title and year match."
            )
            return MediaIdentityResolution(
                IdentityResolutionStatus.AMBIGUOUS, candidates = yearMatches,
                reason = "Multiple TMDB entries share the exact title and year."
            )
        }
        if (mapped.size == 1) return MediaIdentityResolution(
            IdentityResolutionStatus.MATCHED, mapped.single(), mapped,
            "One exact title match. Confirm the series before importing."
        )
        return MediaIdentityResolution(
            IdentityResolutionStatus.AMBIGUOUS, candidates = mapped,
            reason = "Multiple TMDB entries share this exact title."
        )
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
}
