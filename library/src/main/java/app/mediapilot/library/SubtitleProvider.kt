package app.mediapilot.library

/**
 * Common contract for subtitle sources.
 *
 * Providers may use public HTML pages, account sessions, API keys, cookies,
 * or a documented REST API. Credentials are provider-specific and must be
 * supplied by the caller; implementations must not persist secrets themselves.
 */
interface SubtitleProvider {
    val id: String
    val displayName: String
    val authentication: SubtitleProviderAuthentication

    suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate>

    suspend fun download(candidate: SubtitleCandidate): SubtitleDownload
}

enum class SubtitleProviderAuthentication {
    NONE,
    USERNAME_PASSWORD,
    API_KEY,
    ACCOUNT_AND_API_KEY,
    COOKIES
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

/**
 * Runs enabled providers independently. A provider outage must not prevent
 * other sources from returning candidates.
 */
class SubtitleProviderRegistry(providers: List<SubtitleProvider>) {
    private val registered = providers.associateBy { it.id }

    init {
        require(registered.size == providers.size) { "Subtitle provider IDs must be unique." }
    }

    fun all(): List<SubtitleProvider> = registered.values.toList()

    fun enabled(ids: Set<String>): List<SubtitleProvider> =
        ids.mapNotNull(registered::get)
}
