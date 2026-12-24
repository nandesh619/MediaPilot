package app.mediapilot.providers

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Configurable adapter for public HTML torrent providers.
 * Supports direct links in search rows and two-stage details-page links.
 */
class ProviderResponseValidationException(
    providerName: String,
    pageTitle: String? = null,
    matchedRows: Int? = null,
    reason: String = "unrecognised search response",
) : IllegalStateException(buildString {
    append(providerName).append(": ").append(reason)
    matchedRows?.let { append(" (matched rows: ").append(it).append(")") }
    pageTitle?.takeIf { it.isNotBlank() }?.let {
        append("; page title: ").append(it.take(100))
    }
})

class HtmlTorrentProvider(
    override val id: String,
    override val displayName: String,
    override val supportedMedia: Set<MediaType>,
    private val searchUrl: (MediaQuery) -> String,
    private val selectors: Selectors,
    private val connectTimeoutMillis: Int = 7_000,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val httpClient: NativeIndexerHttpClient = NativeIndexerHttpClient(userAgent, connectTimeoutMillis, cookieScope = id),
) : TorrentProvider {

    data class Selectors(
        val resultRow: String,
        val title: String,
        val magnetLink: String,
        val torrentLink: String? = null,
        val size: String? = null,
        val seeders: String? = null,
        val leechers: String? = null,
        val detailsLink: String? = null,
        val detailMagnetLink: String = "a[href^='magnet:']",
        val detailTorrentLink: String? = null,
        val emptyResultsMarker: String? = null,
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
        val document = fetchDocument(url)
        validateSearchResponse(document)
        val rows = document.select(selectors.resultRow)
        val results = mutableListOf<ProviderResult>()
        // Sequential detail lookups are intentionally conservative for public indexers.
        for (row in rows) {
            val direct = parseRow(row)
            if (direct != null) {
                results += direct
                continue
            }
            val detailSelector = selectors.detailsLink ?: continue
            val detailUrl = row.selectFirst(detailSelector)?.absUrl("href")
                ?.takeIf { it.startsWith("https://") } ?: continue
            parseDetails(row, fetchDocument(detailUrl))?.let(results::add)
        }
        validateParsedResults(document, results.size)
        return results
    }

    fun validateSearchResponse(document: Document) {
        if (document.select(selectors.resultRow).isEmpty() &&
            selectors.emptyResultsMarker?.let(document::selectFirst) == null
        ) throw ProviderResponseValidationException(
            displayName,
            document.title(),
            0,
        )
    }

    fun validateParsedResults(document: Document, parsedResultCount: Int) {
        val rowCount = document.select(selectors.resultRow).size
        if (rowCount > 0 && parsedResultCount == 0) {
            throw ProviderResponseValidationException(
                displayName,
                document.title(),
                rowCount,
                "result rows matched but no usable download links were parsed",
            )
        }
    }

    /** Parses rows with a download link already present in the search result. */
    fun parse(document: Document): List<ProviderResult> =
        document.select(selectors.resultRow).mapNotNull(::parseRow)

    /** Parses a search row using its fetched release/details page. */
    fun parseDetails(row: Element, details: Document): ProviderResult? {
        val title = row.selectFirst(selectors.title)?.text()?.trim().orEmpty()
        if (title.isBlank()) return null
        val magnet = details.selectFirst(selectors.detailMagnetLink)
            ?.attr("href")?.takeIf { it.startsWith("magnet:?") }
        val torrent = selectors.detailTorrentLink
            ?.let { details.selectFirst(it)?.absUrl("href") }
            ?.takeIf { it.startsWith("https://") }
        if (magnet == null && torrent == null) return null
        return buildResult(row, title, magnet, torrent)
    }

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
        return buildResult(row, title, magnet, torrent)
    }

    private fun buildResult(row: Element, title: String, magnet: String?, torrent: String?) =
        ProviderResult(
            providerId = id,
            releaseTitle = title,
            magnetUri = magnet,
            torrentUrl = torrent,
            infoHash = magnet?.let(INFO_HASH_REGEX::find)?.groupValues?.getOrNull(1)?.lowercase(),
            sizeBytes = selectors.size?.let { row.selectFirst(it)?.text()?.let(::parseSize) },
            seeders = selectors.seeders?.let { row.selectFirst(it)?.text()?.let(::parseCount) },
            leechers = selectors.leechers?.let { row.selectFirst(it)?.text()?.let(::parseCount) },
        )

    private suspend fun fetchDocument(url: String): Document {
        val document = Jsoup.parse(httpClient.getBody(url), url)
        if (CloudflareChallengeDetector.isChallenge(document)) throw CloudflareChallengeException(displayName)
        return document
    }

    private fun parseCount(raw: String): Int? =
        raw.replace(",", "").trim().takeWhile(Char::isDigit).toIntOrNull()?.coerceAtLeast(0)

    private fun parseSize(raw: String): Long? {
        val match = SIZE_REGEX.find(raw.trim()) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2].uppercase()) {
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
