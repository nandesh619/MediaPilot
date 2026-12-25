package app.mediapilot.library

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

enum class SubtitleMediaType { MOVIE, EPISODE }

/** Metadata sent to every provider by the headless server. */
data class SubtitleSearchQuery(
    val mediaType: SubtitleMediaType,
    val title: String,
    val year: Int? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val releaseName: String? = null,
    val videoHash: String? = null,
    val languages: Set<String> = setOf("en")
) {
    init {
        require(title.isNotBlank()) { "Subtitle search title is required." }
        require(year == null || year in 1870..2200) { "Invalid release year." }
        require(tmdbId == null || tmdbId > 0) { "Invalid TMDB ID." }
        require(mediaType != SubtitleMediaType.EPISODE || (season != null && episode != null)) {
            "Episode searches require season and episode numbers."
        }
        require(languages.isNotEmpty()) { "At least one subtitle language is required." }
    }
}

/** Normalized result; provider-specific raw data must not leak into the pipeline. */
data class SubtitleCandidate(
    val providerId: String,
    val id: String,
    val language: String,
    val releaseName: String,
    val downloadReference: String,
    val rating: Double? = null,
    val hearingImpaired: Boolean = false,
    val machineTranslated: Boolean = false,
    val foreignPartsOnly: Boolean = false,
    val exactHashMatch: Boolean = false
) {
    init {
        require(providerId.isNotBlank() && id.isNotBlank()) { "Subtitle candidate identity is required." }
        require(language.isNotBlank() && releaseName.isNotBlank()) { "Subtitle metadata is incomplete." }
        require(downloadReference.isNotBlank()) { "Subtitle download reference is required." }
        require(rating == null || rating in 0.0..10.0) { "Subtitle rating must be between 0 and 10." }
    }

    /** Stable cross-provider key used to collapse duplicate releases. */
    fun deduplicationKey(): String =
        "${language.lowercase()}|${releaseName.trim().lowercase().replace(Regex("\\s+"), " ")}"
}

/** Authentication requirements declared by each subtitle source. */
enum class SubtitleProviderAuthentication {
    NONE,
    ACCOUNT_AND_API_KEY
}

/** Independent adapter for a subtitle website or API. */
interface SubtitleProvider {
    val id: String
    val displayName: String
    val authentication: SubtitleProviderAuthentication
        get() = SubtitleProviderAuthentication.NONE

    suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate>
    suspend fun download(candidate: SubtitleCandidate): SubtitleDownload
}

data class SubtitleDownload(
    val bytes: ByteArray,
    val fileName: String,
    val format: String,
    val language: String
) {
    init {
        require(bytes.isNotEmpty()) { "Subtitle download is empty." }
        require(fileName.isNotBlank()) { "Subtitle filename is missing." }
        require(language.isNotBlank()) { "Subtitle language is missing." }
        require(format.matches(Regex("[a-z0-9]{2,5}"))) { "Unsupported subtitle format." }
    }
}

data class SubtitleProviderFailure(val providerId: String, val reason: String)

data class SubtitleSearchSummary(
    val candidates: List<SubtitleCandidate>,
    val failures: List<SubtitleProviderFailure>
)

/**
 * Searches providers concurrently but isolates provider failures. A site outage
 * cannot cancel healthy providers. Cancellation of the server job still propagates.
 */
class SubtitleProviderRegistry(providers: List<SubtitleProvider>) {
    private val registered = providers.associateBy { it.id }

    init {
        require(registered.size == providers.size) { "Subtitle provider IDs must be unique." }
        require(providers.all { it.id.isNotBlank() && it.displayName.isNotBlank() }) {
            "Subtitle providers need an ID and display name."
        }
    }

    fun all(): List<SubtitleProvider> = registered.values.toList()

    fun enabled(ids: Set<String>): List<SubtitleProvider> =
        ids.mapNotNull(registered::get)

    suspend fun search(
        query: SubtitleSearchQuery,
        enabledIds: Set<String> = registered.keys
    ): SubtitleSearchSummary = coroutineScope {
        val results = enabled(enabledIds).map { provider ->
            async {
                try {
                    provider.search(query).filter { candidate ->
                        candidate.providerId == provider.id &&
                            candidate.language.equals("en", ignoreCase = true) &&
                            !candidate.machineTranslated &&
                            !candidate.foreignPartsOnly
                    }.map { provider to it }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    emptyList<Pair<SubtitleProvider, SubtitleCandidate>>() to
                        SubtitleProviderFailure(provider.id, failure.message ?: failure.javaClass.simpleName)
                }
            }
        }.awaitAll()

        val candidates = results.flatMap { result ->
            if (result is Pair<*, *>) emptyList() else emptyList()
        }
        // Keep provider failures and candidates in separate, typed collections.
        val allCandidates = mutableListOf<SubtitleCandidate>()
        val failures = mutableListOf<SubtitleProviderFailure>()
        results.forEach { result ->
            when (result) {
                is List<*> -> result.filterIsInstance<Pair<SubtitleProvider, SubtitleCandidate>>()
                    .forEach { allCandidates += it.second }
                is Pair<*, *> -> (result.second as? SubtitleProviderFailure)?.let(failures::add)
            }
        }
        val deduplicated = LinkedHashMap<String, SubtitleCandidate>()
        allCandidates.forEach { candidate ->
            val key = candidate.deduplicationKey()
            val existing = deduplicated[key]
            if (existing == null || candidate.exactHashMatch && !existing.exactHashMatch ||
                (candidate.rating ?: -1.0) > (existing.rating ?: -1.0)
            ) deduplicated[key] = candidate
        }
        SubtitleSearchSummary(deduplicated.values.toList(), failures)
    }
}
