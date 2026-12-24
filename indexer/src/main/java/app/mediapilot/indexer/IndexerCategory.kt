package app.mediapilot.indexer

/** Single user-facing indexer pool. Media type is a query concern, not a provider group. */
enum class IndexerCategory {
    ALL;

    companion object {
        /** Legacy API values are accepted for compatibility but resolve to the shared pool. */
        fun fromApi(value: String?): IndexerCategory? = when (value?.lowercase()) {
            "all", "movie", "movies", "tv", "tv_show", "tv_shows", "nsfw" -> ALL
            else -> null
        }
    }
}
