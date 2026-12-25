package app.mediapilot.library

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

enum class SubtitleMediaType { MOVIE, EPISODE }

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

    fun deduplicationKey(): String =
        "${language.lowercase()}|${releaseName.trim().lowercase().replace(Regex("\\s+"), " ")}"
}

enum class SubtitleProviderAuthentication { NONE, API_KEY, ACCOUNT_AND_API_KEY }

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

private sealed interface ProviderSearchOutcome {
    data class Success(val candidates: List<SubtitleCandidate>) : ProviderSearchOutcome
    data class Failure(val failure: SubtitleProviderFailure) : ProviderSearchOutcome
}

/** Concurrent search with per-provider failure isolation and cross-provider deduplication. */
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
        val outcomes = enabled(enabledIds).map { provider ->
            async {
                try {
                    ProviderSearchOutcome.Success(
                        provider.search(query).filter { candidate ->
                            candidate.providerId == provider.id &&
                                query.languages.any { it.equals(candidate.language, ignoreCase = true) } &&
                                !candidate.machineTranslated &&
                                !candidate.foreignPartsOnly
                        }
                    )
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    ProviderSearchOutcome.Failure(
                        SubtitleProviderFailure(
                            provider.id,
                            failure.message ?: failure.javaClass.simpleName
                        )
                    )
                }
            }
        }.awaitAll()

        val candidates = outcomes.filterIsInstance<ProviderSearchOutcome.Success>()
            .flatMap { it.candidates }
        val failures = outcomes.filterIsInstance<ProviderSearchOutcome.Failure>()
            .map { it.failure }

        val unique = LinkedHashMap<String, SubtitleCandidate>()
        candidates.forEach { candidate ->
            val key = candidate.deduplicationKey()
            val previous = unique[key]
            if (previous == null ||
                (candidate.exactHashMatch && !previous.exactHashMatch) ||
                ((candidate.rating ?: -1.0) > (previous.rating ?: -1.0))
            ) unique[key] = candidate
        }
        SubtitleSearchSummary(unique.values.toList(), failures)
    }
}
