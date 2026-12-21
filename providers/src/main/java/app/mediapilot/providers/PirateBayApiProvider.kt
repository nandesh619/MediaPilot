package app.mediapilot.providers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/** The Pirate Bay public apibay JSON endpoint adapter. */
class PirateBayApiProvider(
    private val apiHost: String = "https://apibay.org",
    private val connectTimeoutMillis: Int = 7_000,
) : TorrentProvider {
    override val id = "thepiratebay"
    override val displayName = "The Pirate Bay"
    override val supportedMedia = setOf(MediaType.MOVIE, MediaType.TV)

    override suspend fun search(query: MediaQuery): List<ProviderResult> {
        val text = HtmlTorrentProvider.buildQueryText(query)
        val url = "$apiHost/q.php?q=" + HtmlTorrentProvider.encodeQuery(text)
        return parse(withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = connectTimeoutMillis
                connection.readTimeout = connectTimeoutMillis
                connection.setRequestProperty("User-Agent", "MediaPilot/0.5")
                connection.setRequestProperty("Accept", "application/json")
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                check(code in 200..299) { "The Pirate Bay API returned HTTP $code" }
                response
            } finally { connection.disconnect() }
        })
    }

    fun parse(body: String): List<ProviderResult> {
        val rows = JSONArray(body)
        val results = mutableListOf<ProviderResult>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val hash = row.optString("info_hash").trim()
            val title = row.optString("name").trim()
            if (hash.isBlank() || title.isBlank() || title.equals("No results returned", true)) continue
            val category = row.optString("category").toIntOrNull()
            if (category != null && category !in ALLOWED_VIDEO_CATEGORIES) continue
            results += ProviderResult(
                providerId = id, releaseTitle = title,
                magnetUri = "magnet:?xt=urn:btih:$hash&dn=" + HtmlTorrentProvider.encodeQuery(title),
                infoHash = hash.lowercase(),
                sizeBytes = row.optLong("size").takeIf { it > 0 },
                seeders = row.optInt("seeders").takeIf { it >= 0 },
                leechers = row.optInt("leechers").takeIf { it >= 0 },
            )
        }
        return results
    }

    companion object {
        private val ALLOWED_VIDEO_CATEGORIES = (200..212).toSet()
    }
}
