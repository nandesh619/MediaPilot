package app.mediapilot.library

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/** Public, no-account SubF2M website adapter. It never attempts CAPTCHA bypass. */
class SubF2MProvider : SubtitleProvider {
    override val id = "subf2m"
    override val displayName = "SubF2M"

    override suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate> {
        val searchUrl = "$BASE/subtitles/searchbytitle?query=" + encode(query.title) + "&l="
        val searchDoc = getDocument(searchUrl)
        val titlePages = searchDoc.select("li div.title a[href]")
            .mapNotNull { anchor ->
                val text = anchor.text().trim()
                val href = anchor.absUrl("href")
                if (text.isBlank() || href.isBlank()) null else text to href
            }
            .filter { (text, _) ->
                normalize(query.title) in normalize(text) &&
                    (query.year == null || text.contains(query.year.toString()))
            }
            .take(4)

        val results = mutableListOf<SubtitleCandidate>()
        for ((_, titleUrl) in titlePages) {
            val page = getDocument("$titleUrl/english")
            page.select("li.item").forEach { item ->
                val release = item.text().replace(Regex("\\s+"), " ").trim()
                if (release.isBlank() || !matchesEpisode(release, query)) return@forEach
                val detail = item.selectFirst("a.download.icon-download[href]")?.absUrl("href")
                    ?: return@forEach
                results += SubtitleCandidate(
                    providerId = id,
                    id = detail,
                    language = "en",
                    releaseName = release.take(300),
                    downloadReference = detail
                )
            }
        }
        return results.distinctBy { it.downloadReference }.take(30)
    }

    override suspend fun download(candidate: SubtitleCandidate): SubtitleDownload {
        require(candidate.providerId == id) { "Subtitle belongs to another provider." }
        val detail = getDocument(candidate.downloadReference)
        val downloadUrl = detail.selectFirst("a#downloadButton[href]")?.absUrl("href")
            ?: error("SubF2M download link was not found.")
        val bytes = getBytes(downloadUrl)
        val (subtitle, extension) = unzip(bytes)
        require(subtitle.isNotEmpty() && subtitle.size <= MAX_BYTES) { "Invalid SubF2M subtitle payload." }
        return SubtitleDownload(subtitle, "subtitle.en.$extension", extension, "en")
    }

    private suspend fun getDocument(address: String) = withContext(Dispatchers.IO) {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 12_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
            connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            val code = connection.responseCode
            require(code in 200..299) { "SubF2M returned HTTP $code." }
            Jsoup.parse(connection.inputStream, "UTF-8", address)
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun getBytes(address: String) = withContext(Dispatchers.IO) {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val code = connection.responseCode
            require(code in 200..299) { "SubF2M subtitle download failed (HTTP $code)." }
            require(connection.contentLengthLong <= MAX_BYTES) { "Subtitle exceeds size limit." }
            connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= MAX_BYTES) { "Subtitle exceeds size limit." }
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun unzip(bytes: ByteArray): Pair<ByteArray, String> {
        if (bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4b.toByte()) {
            return bytes to "srt"
        }
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val extension = entry.name.substringAfterLast('.', "").lowercase()
                if (extension !in FORMATS) continue
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= MAX_BYTES) { "Subtitle exceeds size limit." }
                    out.write(buffer, 0, count)
                }
                return out.toByteArray() to extension
            }
        }
        error("SubF2M archive contains no supported subtitle.")
    }

    private fun matchesEpisode(release: String, query: SubtitleSearchQuery): Boolean {
        if (query.mediaType == SubtitleMediaType.MOVIE) return true
        val season = query.season ?: return false
        val episode = query.episode ?: return false
        val patterns = listOf(
            Regex("(?i)\\bS0?" + season + "E0?" + episode + "\\b"),
            Regex("(?i)\\b" + season + "x0?" + episode + "\\b"),
            Regex("(?i)\\bseason\\s+0?" + season + "\\b.*\\bepisode\\s+0?" + episode + "\\b")
        )
        return patterns.any { it.containsMatchIn(release) }
    }

    private fun normalize(value: String) = value.lowercase()
        .replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        private const val BASE = "https://subf2m.co"
        private const val USER_AGENT = "MediaPilot/0.4.0 (Android subtitle provider)"
        private const val MAX_BYTES = 5 * 1024 * 1024
        private val FORMATS = setOf("srt", "ass", "ssa", "vtt", "sub")
    }
}
