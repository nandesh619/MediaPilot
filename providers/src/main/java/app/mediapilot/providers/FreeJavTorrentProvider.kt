package app.mediapilot.providers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Public Japanese-movie category from the bundled Free JAV Torrent definition.
 * Only public search pages are used; no account or challenge bypass is attempted.
 */
class FreeJavTorrentProvider : TorrentProvider {
    override val id = "freejavtorrent"
    override val displayName = "Free JAV Torrent"
    override val supportedMedia = setOf(MediaType.MOVIE)

    override suspend fun search(query: MediaQuery): List<ProviderResult> {
        require(query.mediaType in supportedMedia)
        val term = buildString {
            append(query.title.trim())
            query.year?.let { append(' ').append(it) }
        }
        val encoded = URLEncoder.encode(term, StandardCharsets.UTF_8.name())
        val document = withContext(Dispatchers.IO) {
            Jsoup.connect("https://www.freejavtorrent.com/s.php?search=$encoded")
                .userAgent("MediaPilot/0.5 (Android; provider search)")
                .timeout(8_000)
                .get()
        }
        if (CloudflareChallengeDetector.isChallenge(document)) {
            throw CloudflareChallengeException(displayName)
        }
        val rows = document.select("div.image-wrapper")
        if (rows.isEmpty()) {
            throw ProviderResponseValidationException(displayName, document.title(), 0)
        }
        return rows.mapNotNull { row ->
            val titleLink = row.selectFirst("a.overlay") ?: return@mapNotNull null
            val title = titleLink.text().trim()
            val href = titleLink.attr("href")
            val id = Regex("-(\\d+)\\.html(?:$|\\?)").find(href)?.groupValues?.get(1)
                ?: return@mapNotNull null
            if (title.isBlank()) return@mapNotNull null
            ProviderResult(
                providerId = this@FreeJavTorrentProvider.id,
                releaseTitle = title,
                torrentUrl = "https://www.freejavtorrent.com/dl.php?t=$id",
                sizeBytes = Regex("""\\[(\\d+(?:\\.\\d+)?\\s?[KMGT]B)\\]""")
                    .find(title)?.groupValues?.get(1)?.let(::parseSize),
                seeders = 1,
                leechers = 1,
            )
        }
    }

    private fun parseSize(raw: String): Long? {
        val match = Regex("""(?i)(\\d+(?:\\.\\d+)?)\\s?([KMGT])B""").find(raw) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val power = when (match.groupValues[2].uppercase()) {
            "K" -> 1; "M" -> 2; "G" -> 3; "T" -> 4; else -> return null
        }
        return (value * 1024.0.pow(power)).toLong()
    }

    private fun Double.pow(power: Int): Double = (1..power).fold(1.0) { acc, _ -> acc * this }
}
