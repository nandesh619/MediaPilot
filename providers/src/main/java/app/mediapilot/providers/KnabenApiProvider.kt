package app.mediapilot.providers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Knaben public API adapter, independently adapted from the MIT-licensed
 * TorrentSearch project (Copyright (c) 2026 Prajwal Chapagain).
 *
 * Only movie and TV category IDs are requested. XXX and unrelated categories
 * are deliberately excluded from MediaPilot's general discovery search.
 */
class KnabenApiProvider(
    private val apiUrl: String = "https://api.knaben.org/v1",
    private val connectTimeoutMillis: Int = 7_000,
) : TorrentProvider {
    override val id = "knaben"
    override val displayName = "Knaben"
    override val supportedMedia = setOf(MediaType.MOVIE, MediaType.TV)

    override suspend fun search(query: MediaQuery): List<ProviderResult> =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("query", buildQuery(query))
                .put("size", 100)
                .put("order_by", "seeders")
                .put("order_direction", "desc")
                .put("hide_unsafe", true)
                .put("hide_xxx", true)
                .put("categories", JSONArray().put(
                    if (query.mediaType == MediaType.MOVIE) 3_000_000 else 2_000_000
                ))
            parse(post(body.toString()))
        }

    internal fun buildQuery(query: MediaQuery): String = buildString {
        append(query.title.trim())
        query.year?.takeIf { query.mediaType == MediaType.MOVIE }?.let { append(' ').append(it) }
        if (query.mediaType == MediaType.TV) {
            query.season?.let { append(" S").append(it.toString().padStart(2, '0')) }
            query.episode?.let { append("E").append(it.toString().padStart(2, '0')) }
        }
    }

    internal fun parse(response: String): List<ProviderResult> {
        val hits = JSONObject(response).optJSONArray("hits") ?: return emptyList()
        return buildList {
            for (i in 0 until hits.length()) {
                val item = hits.optJSONObject(i) ?: continue
                val title = (item.optString("title") ?: "").trim()
                val magnet = (item.optString("magnetUrl") ?: "").trim()
                if (title.isBlank() || !magnet.startsWith("magnet:?", ignoreCase = true)) continue
                val hash = (item.optString("hash") ?: "")
                    .ifBlank { extractHash(magnet).orEmpty() }
                    .takeIf { it.matches(Regex("(?i)^[a-f0-9]{40}$")) }
                add(
                    ProviderResult(
                        providerId = id,
                        releaseTitle = title,
                        magnetUri = magnet,
                        infoHash = hash?.lowercase(),
                        sizeBytes = item.optLong("bytes").takeIf { it > 0 },
                        seeders = item.optInt("seeders", -1).takeIf { it >= 0 },
                        leechers = item.optInt("peers", -1).takeIf { it >= 0 },
                    )
                )
            }
        }
    }

    private fun extractHash(magnet: String): String? =
        Regex("(?i)urn:btih:([a-f0-9]{40})").find(magnet)?.groupValues?.getOrNull(1)

    private fun post(payload: String): String {
        val connection = URL(apiUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = connectTimeoutMillis
            connection.readTimeout = connectTimeoutMillis
            connection.doOutput = true
            connection.setRequestProperty("User-Agent", "MediaPilot/0.5")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "Knaben API returned HTTP $code" }
            return response
        } finally {
            connection.disconnect()
        }
    }
}
