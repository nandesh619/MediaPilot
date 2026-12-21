package app.mediapilot.providers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Configurable adapter for providers whose public search results are HTML.
 *
 * Provider-specific URLs and selectors must be supplied by an audited source
 * definition; this class deliberately contains no hard-coded indexer domains.
 */
class HtmlTorrentProvider(
    override val id: String,
    override val displayName: String,
    override val supportedMedia: Set<MediaType>,
    private val searchUrl: (MediaQuery) -> String,
    private val selectors: Selectors,
    private val connectTimeoutMillis: Int = 7_000,
    private val userAgent: String = DEFAULT_USER_AGENT,
) : TorrentProvider {

    data class Selectors(
        val resultRow: String,
        val title: String,
        val magnetLink: String,
        val torrentLink: String? = null,
        val size: String? = null,
        val seeders: String? = null,
        val leechers: String? = null,
    )

    init {
        require(id.isNotBlank())
        require(displayName.isNotBlank())
        require(supportedMedia.isNotEmpty())
        require(connectTimeoutMillis in 1_000..30_000)
    }

    override suspend fun search(query: MediaQuery): List<ProviderResult> {
        require(query.mediaType in supportedMedia) { "$displayName does not support ${query.mediaType}" }
        val url = searchUrl(query)
        require(url.startsWith("https://")) { "Provider search URL must use HTTPS" }
        val document = withContext(Dispatchers.IO) {
            Jsoup.connect(url)
                .userAgent(userAgent)
                .timeout(connectTimeoutMillis)
                .get()
        }
        if (CloudflareChallengeDetector.isChallenge(document)) {
            throw CloudflareChallengeException(displayName)
        }
        return parse(document)
    }

    /** Kept public so selector mappings can be verified against saved HTML fixtures. */
    fun parse(document: Document): List<ProviderResult> =
        document.select(selectors.resultRow).mapNotNull { row -> parseRow(row) }

    private fun parseRow(row: Element): ProviderResult? {
        val title = row.selectFirst(selectors.title)?.text()?.trim().orEmpty()
        if (title.isBlank()) return null

        val magnet = selectors.magnetLink.takeIf { it.isNotBlank() }
            ?.let { row.selectFirst(it)?.attr("href") }
            ?.takeIf { it.startsWith("magnet:?") }

        val torrent = selectors.torrentLink
            ?.let { row.selectFirst(it)?.absUrl("href") }
            ?.takeIf { it.startsWith("https://") }

        if (magnet == null && torrent == null) return null

        val hash = magnet?.let(INFO_HASH_REGEX::find)?.groupValues?.getOrNull(1)?.lowercase()
        return ProviderResult(
            providerId = id,
            releaseTitle = title,
            magnetUri = magnet,
            torrentUrl = torrent,
            infoHash = hash,
            sizeBytes = selectors.size?.let { row.selectFirst(it)?.text()?.let(::parseSize) },
            seeders = selectors.seeders?.let { row.selectFirst(it)?.text()?.toIntOrNull()?.coerceAtLeast(0) },
            leechers = selectors.leechers?.let { row.selectFirst(it)?.text()?.toIntOrNull()?.coerceAtLeast(0) },
        )
    }

    private fun parseSize(raw: String): Long? {
        val match = SIZE_REGEX.find(raw.trim()) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = match.groupValues[2].uppercase()
        val multiplier = when (unit) {
            "B" -> 1.0
            "KB", "KIB" -> 1024.0
            "MB", "MIB" -> 1024.0 * 1024
            "GB", "GIB" -> 1024.0 * 1024 * 1024
            "TB", "TIB" -> 1024.0 * 1024 * 1024 * 1024
            else -> return null
        }
        return (amount * multiplier).takeIf { it <= Long.MAX_VALUE }?.toLong()
    }

    companion object {
        private const val DEFAULT_USER_AGENT = "MediaPilot/0.5 (Android; provider search)"
        private val SIZE_REGEX = Regex("""(?i)(\d+(?:\.\d+)?)\s*(B|KB|KiB|MB|MiB|GB|GiB|TB|TiB)""")
        private val INFO_HASH_REGEX = Regex("""(?i)urn:btih:([a-f0-9]{40}|[a-z2-7]{32})""")

        fun encodeQuery(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8.name())

        fun buildQueryText(query: MediaQuery): String = buildString {
            append(query.title.trim())
            query.year?.let { append(' ').append(it) }
            if (query.mediaType == MediaType.TV) {
                query.season?.let { append(" S").append(it.toString().padStart(2, '0')) }
                query.episode?.let { append(" E").append(it.toString().padStart(2, '0')) }
            }
        }
    }
}
