package app.mediapilot.tmdb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class TmdbMediaType { MOVIE, TV }

data class TmdbTitle(
    val id: Int,
    val mediaType: TmdbMediaType,
    val title: String,
    val year: String?,
    val overview: String,
    val posterPath: String?,
    val voteAverage: Double,
    val originalLanguage: String? = null,
    /** True when this title came from the dedicated adult search mode. */
    val isNsfwSearch: Boolean = false
) {
    val posterUrl: String?
        get() = posterPath?.let { "https://image.tmdb.org/t/p/w500$it" }
}


data class TmdbEpisode(
    val id: Int,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val name: String,
    val airDate: String?,
    val overview: String
)

class TmdbClient {
    suspend fun validateApiKey(apiKey: String): Boolean =
        withContext(Dispatchers.IO) {
            require(apiKey.isNotBlank()) { "Enter your TMDB API key." }
            val url = URL("https://api.themoviedb.org/3/configuration?api_key=${URLEncoder.encode(apiKey.trim(), "UTF-8")}")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 12000
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val message = runCatching { JSONObject(body).optString("status_message") }.getOrNull()
                    throw IllegalArgumentException(message?.takeIf { it.isNotBlank() }
                        ?: "TMDB rejected this API key (HTTP $code).")
                }
                true
            } finally {
                connection.disconnect()
            }
        }

    suspend fun search(apiKey: String, query: String, mediaType: TmdbMediaType, includeAdult: Boolean = false): List<TmdbTitle> =
        withContext(Dispatchers.IO) {
            require(apiKey.isNotBlank()) { "Add your TMDB API key in Settings first." }
            require(query.isNotBlank()) { "Enter a title to search." }
            val endpoint = if (mediaType == TmdbMediaType.MOVIE) "movie" else "tv"
            val encoded = URLEncoder.encode(query.trim(), "UTF-8")
            val url = URL("https://api.themoviedb.org/3/search/$endpoint?api_key=${URLEncoder.encode(apiKey.trim(), \"UTF-8\")}&query=$encoded&include_adult=$includeAdult")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 12000
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream.bufferedReader().use { it.readText() }
                if (code !in 200..299) {
                    val message = runCatching { JSONObject(body).optString("status_message") }.getOrNull()
                    throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "TMDB request failed (HTTP $code).")
                }
                val results = JSONObject(body).optJSONArray("results") ?: return@withContext emptyList()
                buildList {
                    for (index in 0 until results.length()) {
                        val item = results.optJSONObject(index) ?: continue
                        val name = if (mediaType == TmdbMediaType.MOVIE) item.optString("title") else item.optString("name")
                        if (name.isBlank()) continue
                        val date = if (mediaType == TmdbMediaType.MOVIE) item.optString("release_date") else item.optString("first_air_date")
                        add(
                            TmdbTitle(
                                id = item.optInt("id"),
                                mediaType = mediaType,
                                title = name,
                                year = date.take(4).takeIf { it.length == 4 },
                                overview = item.optString("overview"),
                                posterPath = item.optString("poster_path").takeIf { it.isNotBlank() && it != "null" },
                                voteAverage = item.optDouble("vote_average", 0.0),
                                originalLanguage = item.optString("original_language").takeIf { it.isNotBlank() && it != "null" },
                                isNsfwSearch = includeAdult
                            )
                        )
                    }
                }
            } finally {
                connection.disconnect()
            }
        }

    /** Fetches authoritative episode numbers and names for a TV season from TMDB. */
    suspend fun getSeasonEpisodes(
        apiKey: String,
        seriesId: Int,
        seasonNumber: Int
    ): List<TmdbEpisode> = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) { "Add your TMDB API key in Settings first." }
        require(seriesId > 0) { "Invalid TMDB series ID." }
        require(seasonNumber >= 0) { "Season number cannot be negative." }
        val key = URLEncoder.encode(apiKey.trim(), "UTF-8")
        val url = URL("https://api.themoviedb.org/3/tv/$seriesId/season/$seasonNumber?api_key=$key")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 12000
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = runCatching { JSONObject(body).optString("status_message") }.getOrNull()
                throw IllegalStateException(
                    message?.takeIf { it.isNotBlank() } ?: "TMDB season lookup failed (HTTP $code)."
                )
            }
            val episodes = JSONObject(body).optJSONArray("episodes") ?: return@withContext emptyList()
            buildList {
                for (index in 0 until episodes.length()) {
                    val item = episodes.optJSONObject(index) ?: continue
                    val number = item.optInt("episode_number", -1)
                    val name = item.optString("name")
                    if (number < 0 || name.isBlank()) continue
                    add(
                        TmdbEpisode(
                            id = item.optInt("id"),
                            seasonNumber = item.optInt("season_number", seasonNumber),
                            episodeNumber = number,
                            name = name,
                            airDate = item.optString("air_date").takeIf { it.isNotBlank() && it != "null" },
                            overview = item.optString("overview")
                        )
                    )
                }
            }.sortedBy { it.episodeNumber }
        } finally {
            connection.disconnect()
        }
    }

}
