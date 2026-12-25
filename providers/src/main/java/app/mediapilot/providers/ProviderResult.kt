package app.mediapilot.providers

/** A provider result. Keep the original release title for quality parsing and user review. */
data class ProviderResult(
    val providerId: String,
    val releaseTitle: String,
    val magnetUri: String? = null,
    val torrentUrl: String? = null,
    val infoHash: String? = null,
    val sizeBytes: Long? = null,
    val seeders: Int? = null,
    val leechers: Int? = null,
    /** Explicit adult classification supplied by an indexer/provider when available. */
    val nsfw: Boolean = false,
) {
    /** Conservative fallback for providers whose category metadata is not exposed. */
    val isNsfw: Boolean
        get() = nsfw || providerId.contains("xxx", ignoreCase = true) ||
            providerId.contains("adult", ignoreCase = true) ||
            Regex("(?i)(^|[ ._-])(xxx|nsfw|adult)(?=$|[ ._-])").containsMatchIn(releaseTitle)
    init {
        require(providerId.isNotBlank()) { "providerId must not be blank" }
        require(releaseTitle.isNotBlank()) { "releaseTitle must not be blank" }
        require(magnetUri != null || torrentUrl != null) {
            "A result must contain a magnet URI or torrent URL"
        }
    }
}
