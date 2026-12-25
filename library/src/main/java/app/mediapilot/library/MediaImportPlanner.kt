package app.mediapilot.library

import app.mediapilot.tmdb.TmdbEpisode
import app.mediapilot.tmdb.TmdbTitle

enum class MediaImportPlanStatus { READY, NEEDS_REVIEW, NOT_MEDIA }

data class MediaImportPlan(
    val status: MediaImportPlanStatus,
    val relativePath: String,
    val tmdbId: Int? = null,
    val mediaType: String? = null,
    val displayTitle: String? = null,
    val year: Int? = null,
    val season: Int? = null,
    val episodes: List<Int> = emptyList(),
    val reviewReason: String? = null
)

/**
 * Converts a parsed torrent file into a safe library path.
 *
 * The planner never guesses identity: only an exact, unambiguous TMDB title
 * match is eligible for canonical naming. Unknown, ambiguous, and season-pack
 * files retain their original relative path and are marked for review.
 */
object MediaImportPlanner {
    fun plan(
        originalRelativePath: String,
        parsed: ParsedMediaFile,
        tmdbResults: List<TmdbTitle>,
        seasonEpisodes: List<TmdbEpisode> = emptyList(),
        isNsfw: Boolean = false
    ): MediaImportPlan {
        require(originalRelativePath.isNotBlank()) { "Original path is required." }

        if (parsed.kind == ParsedMediaKind.UNKNOWN || parsed.title.isNullOrBlank()) {
            return review(originalRelativePath, "Filename could not be identified as a movie or episode.")
        }

        val identity = MediaIdentityResolver.resolve(parsed, tmdbResults)
        if (identity.status != IdentityResolutionStatus.MATCHED || identity.selected == null) {
            return review(originalRelativePath, identity.reason)
        }

        val selected = identity.selected
        return when (parsed.kind) {
            ParsedMediaKind.MOVIE -> {
                val year = selected.year ?: parsed.year
                    ?: return review(originalRelativePath, "TMDB did not provide a release year.")
                MediaImportPlan(
                    status = MediaImportPlanStatus.READY,
                    relativePath = libraryPath(
                        MediaNamingStrategy.moviePath(MovieIdentity(selected.title, year), parsed.extension),
                        isNsfw, "Movies"
                    ),
                    tmdbId = selected.tmdbId,
                    mediaType = "movie",
                    displayTitle = selected.title,
                    year = year
                )
            }
            ParsedMediaKind.EPISODE -> {
                val episodeResolution = MediaEpisodeMetadataResolver.resolve(parsed, seasonEpisodes)
                if (episodeResolution.status != EpisodeMetadataStatus.MATCHED) {
                    return review(originalRelativePath, episodeResolution.reason)
                }
                val episode = episodeResolution.episodes.singleOrNull()
                    ?: return review(originalRelativePath, "Multi-episode releases need manual path review.")
                MediaImportPlan(
                    status = MediaImportPlanStatus.READY,
                    relativePath = libraryPath(
                        MediaNamingStrategy.episodePath(SeriesIdentity(selected.title), episode, parsed.extension),
                        isNsfw, "Shows"
                    ),
                    tmdbId = selected.tmdbId,
                    mediaType = "tv",
                    displayTitle = selected.title,
                    season = episode.season,
                    episodes = listOf(episode.episode)
                )
            }
            ParsedMediaKind.SEASON_PACK -> review(
                originalRelativePath,
                "Season packs require a content scan before individual episodes can be named."
            )
            ParsedMediaKind.UNKNOWN -> review(originalRelativePath, "Unsupported media file.")
        }
    }

    private fun libraryPath(path: String, isNsfw: Boolean, standardRoot: String): String =
        "${if (isNsfw) "NSFW" else standardRoot}/$path"

    private fun review(path: String, reason: String) = MediaImportPlan(
        status = MediaImportPlanStatus.NEEDS_REVIEW,
        relativePath = path,
        reviewReason = reason
    )
}
