package app.mediapilot.providers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** YTS public JSON API adapter. This source is movie-only. */
class YtsApiProvider(
    private val apiHost: String = "https://movies-api.accel.li",
    private val connectTimeoutMillis: Int = 7_000,
) : TorrentProvider {
    override val id = "yts"
    override val displayName = "YTS"
    override val supportedMedia = setOf(MediaType.MOVIE)

    override suspend fun search(query: MediaQuery): List<ProviderResult> {
        require(query.mediaType == MediaType.MOVIE) { "YTS supports movies only" }
        val term = buildString { append(query.title.trim()); query.year?.let { append(' ').append(it) } }
        val url = "$apiHost/api/v2/list_movies.json?limit=50&sort_by=date_added&order_by=desc&query_term=" +
            HtmlTorrentProvider.encodeQuery(term)
        return parse(withContext(Dispatchers.IO) { get(url) })
    }

    fun parse(body: String): List<ProviderResult> {
        val movies = JSONObject(body).optJSONObject("data")?.optJSONArray("movies") ?: return emptyList()
        val results = mutableListOf<ProviderResult>()
        for (i in 0 until movies.length()) {
            val movie = movies.optJSONObject(i) ?: continue
            val torrents = movie.optJSONArray("torrents") ?: continue
            for (j in 0 until torrents.length()) {
                val torrent = torrents.optJSONObject(j) ?: continue
                val hash = torrent.optString("hash").trim()
                if (hash.isBlank()) continue
                val title = "${movie.optString("title_long", movie.optString("title"))} ${torrent.optString("quality")} ${torrent.optString("type")} YTS".trim()
                results += ProviderResult(
                    providerId = id, releaseTitle = title,
                    magnetUri = "magnet:?xt=urn:btih:$hash&dn=" + HtmlTorrentProvider.encodeQuery(title),
                    infoHash = hash.lowercase(),
                    sizeBytes = torrent.optLong("size_bytes").takeIf { it > 0 },
                    seeders = torrent.optInt("seeds").takeIf { it >= 0 },
                    leechers = torrent.optInt("peers").takeIf { it >= 0 },
                )
            }
        }
        return results
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = connectTimeoutMillis
            connection.setRequestProperty("User-Agent", "MediaPilot/0.5")
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "YTS API returned HTTP $code" }
            return response
        } finally { connection.disconnect() }
    }
}
