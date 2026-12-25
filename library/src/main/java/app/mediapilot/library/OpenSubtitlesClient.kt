package app.mediapilot.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class SubtitleMediaKind { MOVIE, EPISODE }

data class SubtitleSearchQuery(
    val tmdbId: Int,
    val kind: SubtitleMediaKind,
    val filename: String,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val movieHash: String? = null
) {
    init {
        require(tmdbId > 0) { "A valid TMDB ID is required." }
        require(filename.isNotBlank()) { "A video filename is required." }
        if (kind == SubtitleMediaKind.EPISODE) {
            require(seasonNumber != null && seasonNumber >= 0) { "Episode subtitles require a season number." }
            require(episodeNumber != null && episodeNumber >= 0) { "Episode subtitles require an episode number." }
        }
    }
}

data class SubtitleCandidate(
    val fileId: Long,
    val language: String,
    val release: String,
    val fileName: String,
    val downloadCount: Long,
    val trustedUploader: Boolean,
    val hearingImpaired: Boolean,
    val foreignPartsOnly: Boolean,
    val machineTranslated: Boolean,
    val aiTranslated: Boolean,
    val format: String
)

/**
 * OpenSubtitles.com REST client. Search is deliberately locked to English and
 * excludes machine-translated and foreign-parts-only results. The API key is
 * supplied by configuration; it is never embedded in source code.
 */
class OpenSubtitlesClient(
    private val apiKey: String,
    private val userAgent: String = "MediaPilot Android v0.4.0"
) {
    init {
        require(apiKey.isNotBlank()) { "Configure an OpenSubtitles.com API key first." }
        require(userAgent.isNotBlank()) { "A provider User-Agent is required." }
    }

    suspend fun findBest(query: SubtitleSearchQuery): SubtitleCandidate? = withContext(Dispatchers.IO) {
        val params = sortedMapOf(
            "languages" to "en",
            "machine_translated" to "exclude",
            "query" to query.filename,
            "type" to if (query.kind == SubtitleMediaKind.MOVIE) "movie" else "episode"
        )
        if (query.kind == SubtitleMediaKind.MOVIE) {
            params["tmdb_id"] = query.tmdbId.toString()
        } else {
            params["parent_tmdb_id"] = query.tmdbId.toString()
            params["season_number"] = query.seasonNumber.toString()
            params["episode_number"] = query.episodeNumber.toString()
        }
        query.movieHash?.takeIf { it.isNotBlank() }?.let { params["moviehash"] = it.lowercase() }
        val url = API_BASE + "/subtitles?" + params.entries.joinToString("&") {
            encode(it.key) + "=" + encode(it.value)
        }
        val response = request(url, "GET")
        val rows = response.optJSONArray("data") ?: return@withContext null
        val candidates = buildList {
            for (index in 0 until rows.length()) {
                val attributes = rows.optJSONObject(index)?.optJSONObject("attributes") ?: continue
                if (!attributes.optString("language").equals("en", ignoreCase = true)) continue
                if (attributes.optBoolean("machine_translated", false)) continue
                if (attributes.optBoolean("foreign_parts_only", false)) continue
                val files = attributes.optJSONArray("files") ?: continue
                val file = (0 until files.length()).asSequence()
                    .mapNotNull { files.optJSONObject(it) }
                    .firstOrNull { it.optLong("file_id", 0L) > 0L } ?: continue
                val fileName = file.optString("file_name")
                val format = fileName.substringAfterLast('.', "").lowercase()
                if (format !in SUPPORTED_FORMATS) continue
                add(
                    SubtitleCandidate(
                        fileId = file.optLong("file_id"),
                        language = "en",
                        release = attributes.optString("release"),
                        fileName = fileName,
                        downloadCount = attributes.optLong("download_count", 0L),
                        trustedUploader = attributes.optBoolean("from_trusted", false),
                        hearingImpaired = attributes.optBoolean("hearing_impaired", false),
                        foreignPartsOnly = false,
                        machineTranslated = false,
                        aiTranslated = attributes.optBoolean("ai_translated", false),
                        format = format
                    )
                )
            }
        }
        candidates.maxWithOrNull(
            compareBy<SubtitleCandidate> { it.trustedUploader }
                .thenBy { !it.hearingImpaired }
                .thenBy { it.aiTranslated }
                .thenBy { it.downloadCount }
        )
    }

    /** Resolves the provider's short-lived file URL and downloads the subtitle bytes. */
    suspend fun download(candidate: SubtitleCandidate): ByteArray = withContext(Dispatchers.IO) {
        require(candidate.language == "en") { "Only English subtitles are allowed." }
        require(candidate.fileId > 0L) { "Invalid subtitle file ID." }
        val body = JSONObject().put("file_id", candidate.fileId).put("sub_format", "srt")
        val response = request(API_BASE + "/download", "POST", body.toString())
        val link = response.optString("link").takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("Subtitle provider did not return a valid download URL.")
        val bytes = requestBytes(link)
        require(bytes.isNotEmpty()) { "Subtitle provider returned an empty file." }
        val text = bytes.toString(Charsets.UTF_8).trimStart('\uFEFF').trim()
        require(text.isNotBlank() && !text.startsWith("PK")) {
            "Subtitle response is empty or archived in an unsupported format."
        }
        bytes
    }

    private fun request(url: String, method: String, body: String? = null): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("Api-Key", apiKey)
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val payload = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("OpenSubtitles request failed (HTTP $code).")
            return JSONObject(payload)
        } finally {
            connection.disconnect()
        }
    }

    private fun requestBytes(url: String): ByteArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Subtitle file download failed (HTTP $code).")
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val API_BASE = "https://api.opensubtitles.com/api/v1"
        private val SUPPORTED_FORMATS = setOf("srt", "ass", "ssa", "vtt", "sub", "idx")
    }
}
