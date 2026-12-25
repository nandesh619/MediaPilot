package app.mediapilot.library

import android.content.Context
import android.net.Uri
import org.json.JSONObject

enum class SubtitleImportStatus { SAVED, ALREADY_EXISTS, NO_MATCH, NOT_CONFIGURED, FAILED }

/** Runs after a video import is complete; subtitle errors never roll back media import. */
class SubtitleImportCoordinator(context: Context) {
    private val credentials = SubtitleCredentialStore(context)
    private val writer = SafSubtitleFileWriter(context)

    fun isConfigured(): Boolean = !credentials.get("opensubtitles_api_key").isNullOrBlank()

    suspend fun process(
        job: ImportJob,
        metadata: JSONObject
    ): SubtitleImportStatus {
        val apiKey = credentials.get("opensubtitles_api_key")
            ?: return SubtitleImportStatus.NOT_CONFIGURED
        val username = credentials.get("opensubtitles_username")
        val password = credentials.get("opensubtitles_password")
        return try {
            val providers = listOf<SubtitleProvider>(SubF2MProvider(), OpenSubtitlesProvider(apiKey, username, password))
            val registry = SubtitleProviderRegistry(providers)
            val mediaType = when (metadata.optString("media_type")) {
                "movie" -> SubtitleMediaType.MOVIE
                "tv" -> SubtitleMediaType.EPISODE
                else -> return SubtitleImportStatus.NO_MATCH
            }
            val season = metadata.optInt("season", -1).takeIf { it >= 0 }
            val episode = metadata.optJSONArray("episodes")?.optInt(0, -1)?.takeIf { it >= 0 }
            if (mediaType == SubtitleMediaType.EPISODE && (season == null || episode == null)) {
                return SubtitleImportStatus.NO_MATCH
            }
            val query = SubtitleSearchQuery(
                mediaType = mediaType,
                title = metadata.optString("title"),
                year = metadata.optInt("year", -1).takeIf { it > 0 },
                tmdbId = metadata.optInt("tmdb_id", -1).takeIf { it > 0 },
                season = season,
                episode = episode,
                releaseName = job.relativePath.substringAfterLast('/').substringBeforeLast('.'),
                languages = setOf("en")
            )
            val candidates = registry.search(query).candidates
            val best = candidates.sortedWith(
                compareByDescending<SubtitleCandidate> { it.exactHashMatch }
                    .thenByDescending { it.rating ?: -1.0 }
            ).firstOrNull() ?: return SubtitleImportStatus.NO_MATCH
            val provider = providers.first { it.id == best.providerId }
            val download = provider.download(best)
            when (writer.writeBesideVideo(
                Uri.parse(job.destinationTreeUri), job.relativePath, "en", download
            )) {
                SubtitleWriteStatus.SAVED -> SubtitleImportStatus.SAVED
                SubtitleWriteStatus.ALREADY_EXISTS -> SubtitleImportStatus.ALREADY_EXISTS
            }
        } catch (failure: kotlinx.coroutines.CancellationException) {
            throw failure
        } catch (_: Exception) {
            SubtitleImportStatus.FAILED
        }
    }
}
