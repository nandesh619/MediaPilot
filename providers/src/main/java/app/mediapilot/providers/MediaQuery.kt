package app.mediapilot.providers

/** A normalized search request shared by all built-in providers. */
data class MediaQuery(
    val title: String,
    val year: Int? = null,
    val mediaType: MediaType,
    val season: Int? = null,
    val episode: Int? = null,
)

enum class MediaType { MOVIE, TV }
