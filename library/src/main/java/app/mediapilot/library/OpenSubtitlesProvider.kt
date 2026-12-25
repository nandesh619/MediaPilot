package app.mediapilot.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/**
 * OpenSubtitles.com REST adapter. API keys and optional user credentials are
 * injected by the headless server; they are never embedded in the APK.
 */
class OpenSubtitlesProvider(
    private val apiKey: String,
    private val username: String? = null,
    private val password: String? = null,
    private val userAgent: String = "MediaPilot v0.4.0"
) : SubtitleProvider {
    override val id: String = "opensubtitles"
    override val displayName: String = "OpenSubtitles.com"
    override val authentication: SubtitleProviderAuthentication =
        SubtitleProviderAuthentication.API_KEY

    private val authMutex = Mutex()
    @Volatile private var bearerToken: String? = null
    @Volatile private var apiBase = DEFAULT_BASE

    init {
        require(apiKey.isNotBlank()) { "OpenSubtitles API key is required." }
        require(userAgent.isNotBlank()) { "OpenSubtitles User-Agent is required." }
    }

    override suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate> {
        ensureLoginIfConfigured()
        val params = linkedMapOf(
            "languages" to query.languages.joinToString(","),
            "order_by" to "download_count",
            "order_direction" to "desc",
            "page" to "1"
        )
        if (query.title.isNotBlank()) params["query"] = query.title
        query.imdbId?.removePrefix("tt")?.takeIf { it.isNotBlank() }?.let { params["imdb_id"] = it }
        query.tmdbId?.let { params["tmdb_id"] = it.toString() }
        query.year?.let { params["year"] = it.toString() }
        if (query.mediaType == SubtitleMediaType.EPISODE) {
            query.season?.let { params["season_number"] = it.toString() }
            query.episode?.let { params["episode_number"] = it.toString() }
        }
        query.videoHash?.takeIf { it.isNotBlank() }?.let { params["moviehash"] = it }

        val url = "$apiBase/subtitles?" + params.entries.joinToString("&") {
            encode(it.key) + "=" + encode(it.value)
        }
        val body = request("GET", url, null, authenticated = bearerToken != null)
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        return buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val attributes = item.optJSONObject("attributes") ?: continue
                val language = attributes.optString("language")
                if (!query.languages.any { it.equals(language, true) }) continue
                val files = attributes.optJSONArray("files") ?: continue
                for (j in 0 until files.length()) {
                    val file = files.optJSONObject(j) ?: continue
                    val fileId = file.optLong("file_id", -1L)
                    if (fileId <= 0L) continue
                    val feature = attributes.optJSONObject("feature_details")
                    val release = attributes.optString("release")
                        .takeIf { it.isNotBlank() && it != "null" }
                        ?: feature?.optString("movie_name")?.takeIf { it.isNotBlank() }
                        ?: query.releaseName ?: query.title
                    add(
                        SubtitleCandidate(
                            providerId = id,
                            id = fileId.toString(),
                            language = language,
                            releaseName = release,
                            downloadReference = fileId.toString(),
                            rating = attributes.optDouble("ratings", Double.NaN).takeUnless { it.isNaN() },
                            hearingImpaired = attributes.optBoolean("hearing_impaired"),
                            machineTranslated = attributes.optBoolean("machine_translated"),
                            foreignPartsOnly = attributes.optBoolean("foreign_parts_only"),
                            exactHashMatch = attributes.optBoolean("moviehash_match")
                        )
                    )
                }
            }
        }
    }

    override suspend fun download(candidate: SubtitleCandidate): SubtitleDownload {
        require(candidate.providerId == id) { "Subtitle belongs to another provider." }
        val fileId = candidate.downloadReference.toLongOrNull()
            ?: throw IllegalArgumentException("Invalid OpenSubtitles file ID.")
        val requestBody = JSONObject().put("file_id", fileId).toString()
        val response = request("POST", "$apiBase/download", requestBody, authenticated = bearerToken != null)
        val link = JSONObject(response).optString("link")
        require(link.startsWith("https://")) { "OpenSubtitles returned an invalid download URL." }
        val bytes = downloadBytes(link)
        val (subtitleBytes, extension) = unpackIfZip(bytes)
        require(subtitleBytes.isNotEmpty()) { "OpenSubtitles returned an empty subtitle." }
        require(subtitleBytes.size <= MAX_SUBTITLE_BYTES) { "Subtitle exceeds the size limit." }
        return SubtitleDownload(
            bytes = subtitleBytes,
            fileName = "subtitle.en.$extension",
            format = extension,
            language = candidate.language
        )
    }

    private suspend fun ensureLoginIfConfigured() {
        if (username.isNullOrBlank() || password.isNullOrBlank() || bearerToken != null) return
        authMutex.withLock {
            if (bearerToken != null) return
            val response = request(
                "POST", "$DEFAULT_BASE/login",
                JSONObject().put("username", username).put("password", password).toString(),
                authenticated = false
            )
            val json = JSONObject(response)
            bearerToken = json.optString("token").takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("OpenSubtitles login did not return a token.")
            val host = json.optString("base_url").takeIf { it.isNotBlank() }
            if (host != null) {
                require(host.matches(Regex("[A-Za-z0-9.-]+"))) { "Invalid OpenSubtitles API host." }
                apiBase = "https://$host/api/v1"
            }
        }
    }

    private suspend fun request(
        method: String,
        address: String,
        payload: String?,
        authenticated: Boolean
    ): String = withContext(Dispatchers.IO) {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Api-Key", apiKey)
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Accept", "application/json")
            if (authenticated) bearerToken?.let {
                connection.setRequestProperty("Authorization", "Bearer $it")
            }
            if (payload != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                if (code == 401 && authenticated) bearerToken = null
                throw IllegalStateException("OpenSubtitles request failed (HTTP $code).")
            }
            body
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun downloadBytes(address: String): ByteArray = withContext(Dispatchers.IO) {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = true
            val code = connection.responseCode
            require(code in 200..299) { "Subtitle file download failed (HTTP $code)." }
            require(connection.contentLengthLong <= MAX_SUBTITLE_BYTES) { "Subtitle exceeds the size limit." }
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_SUBTITLE_BYTES) { "Subtitle exceeds the size limit." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun unpackIfZip(bytes: ByteArray): Pair<ByteArray, String> {
        if (bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4b.toByte()) {
            return bytes to "srt"
        }
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val extension = entry.name.substringAfterLast('.', "").lowercase()
                if (extension !in SUPPORTED_FORMATS) continue
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_SUBTITLE_BYTES) { "Subtitle exceeds the size limit." }
                    output.write(buffer, 0, count)
                }
                return output.toByteArray() to extension
            }
        }
        throw IllegalArgumentException("OpenSubtitles ZIP contains no supported subtitle file.")
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        private const val DEFAULT_BASE = "https://api.opensubtitles.com/api/v1"
        private const val MAX_SUBTITLE_BYTES = 5 * 1024 * 1024
        private val SUPPORTED_FORMATS = setOf("srt", "ass", "ssa", "vtt", "sub")
    }
}
