package app.mediapilot.library

import app.mediapilot.tmdb.TmdbEpisode

enum class EpisodeMetadataStatus {
    MATCHED,
    NOT_TV_FILE,
    SEASON_MISMATCH,
    EPISODE_NOT_FOUND,
    SEASON_PACK_REQUIRES_CONTENT_SCAN
}

data class EpisodeMetadataResolution(
    val status: EpisodeMetadataStatus,
    val episodes: List<EpisodeIdentity> = emptyList(),
    val availableSeasonEpisodes: List<TmdbEpisode> = emptyList(),
    val reason: String
)

/**
 * Maps filename episode numbers to TMDB's canonical episode names.
 * A season pack is deliberately not expanded into guessed files: its actual
 * contents must be scanned before individual files can be assigned.
 */
object MediaEpisodeMetadataResolver {
    fun resolve(
        parsed: ParsedMediaFile,
        seasonEpisodes: List<TmdbEpisode>
    ): EpisodeMetadataResolution {
        if (parsed.kind != ParsedMediaKind.EPISODE && parsed.kind != ParsedMediaKind.SEASON_PACK) {
            return EpisodeMetadataResolution(
                EpisodeMetadataStatus.NOT_TV_FILE,
                reason = "Filename is not a recognized TV episode or season pack."
            )
        }
        val season = parsed.season ?: return EpisodeMetadataResolution(
            EpisodeMetadataStatus.SEASON_MISMATCH,
            reason = "Season number is missing from the filename."
        )
        val validSeason = seasonEpisodes.filter { it.seasonNumber == season }
            .distinctBy { it.episodeNumber }
            .sortedBy { it.episodeNumber }
        if (validSeason.isEmpty()) return EpisodeMetadataResolution(
            EpisodeMetadataStatus.SEASON_MISMATCH,
            reason = "TMDB returned no episode metadata for season $season."
        )
        if (parsed.kind == ParsedMediaKind.SEASON_PACK) return EpisodeMetadataResolution(
            EpisodeMetadataStatus.SEASON_PACK_REQUIRES_CONTENT_SCAN,
            availableSeasonEpisodes = validSeason,
            reason = "Season metadata is available, but the pack's files must be scanned before mapping episodes."
        )
        if (parsed.episodes.isEmpty()) return EpisodeMetadataResolution(
            EpisodeMetadataStatus.EPISODE_NOT_FOUND,
            reason = "No episode numbers were parsed from the filename."
        )
        val byNumber = validSeason.associateBy { it.episodeNumber }
        val missing = parsed.episodes.distinct().filterNot { byNumber.containsKey(it) }
        if (missing.isNotEmpty()) return EpisodeMetadataResolution(
            EpisodeMetadataStatus.EPISODE_NOT_FOUND,
            availableSeasonEpisodes = validSeason,
            reason = "TMDB has no matching episode metadata for: " + missing.joinToString(", ")
        )
        val mapped = parsed.episodes.distinct().map { number ->
            val episode = byNumber.getValue(number)
            EpisodeIdentity(season, number, episode.name)
        }
        return EpisodeMetadataResolution(
            EpisodeMetadataStatus.MATCHED,
            episodes = mapped,
            availableSeasonEpisodes = validSeason,
            reason = "Episode numbers matched TMDB; canonical episode names are ready for library naming."
        )
    }
}
