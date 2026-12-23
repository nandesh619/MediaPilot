package app.mediapilot.indexer

/** User-facing provider groups; adult sources are isolated from regular searches. */
enum class IndexerCategory {
    MOVIES, TV_SHOWS, NSFW;

    companion object {
        fun fromApi(value: String?): IndexerCategory? = when (value?.lowercase()) {
            "movie", "movies" -> MOVIES
            "tv", "tv_show", "tv_shows" -> TV_SHOWS
            "nsfw" -> NSFW
            else -> null
        }
    }
}
