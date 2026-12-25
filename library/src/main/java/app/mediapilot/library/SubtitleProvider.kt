package app.mediapilot.library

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

/** Runs enabled providers independently; one provider failure must not stop others. */
class SubtitleProviderRegistry(providers: List<SubtitleProvider>) {
    private val registered = providers.associateBy { it.id }

    init {
        require(registered.size == providers.size) { "Subtitle provider IDs must be unique." }
    }

    fun all(): List<SubtitleProvider> = registered.values.toList()

    fun enabled(ids: Set<String>): List<SubtitleProvider> =
        ids.mapNotNull(registered::get)
}
