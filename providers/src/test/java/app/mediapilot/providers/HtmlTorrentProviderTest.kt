package app.mediapilot.providers

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlTorrentProviderTest {
    private val provider = HtmlTorrentProvider(
        id = "fixture",
        displayName = "Fixture provider",
        supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
        searchUrl = { "https://example.org/search?q=" + HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(it)) },
        selectors = HtmlTorrentProvider.Selectors(
            resultRow = ".result",
            title = ".title",
            magnetLink = "a.magnet",
            size = ".size",
            seeders = ".seeders",
            leechers = ".leechers",
        ),
    )

    @Test
    fun parsesMagnetHashSizeAndPeerCounts() {
        val html = """
            <div class="result">
              <span class="title">Example.Movie.2026.1080p</span>
              <a class="magnet" href="magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Example"></a>
              <span class="size">1.5 GiB</span>
              <span class="seeders">42</span><span class="leechers">7</span>
            </div>
        """.trimIndent()
        val result = provider.parse(Jsoup.parse(html)).single()
        assertEquals("Example.Movie.2026.1080p", result.releaseTitle)
        assertEquals(1_610_612_736L, result.sizeBytes)
        assertEquals(42, result.seeders)
        assertEquals(7, result.leechers)
        assertEquals("0123456789abcdef0123456789abcdef01234567", result.infoHash)
    }

    @Test
    fun rejectsUnrecognisedEmptySearchPage() {
        val document = Jsoup.parse("<html><body><p>Unexpected response</p></body></html>")
        try {
            provider.validateSearchResponse(document)
            throw AssertionError("Expected response validation failure")
        } catch (expected: ProviderResponseValidationException) {
            assertTrue(expected.message.orEmpty().contains("unrecognised"))
        }
    }

    @Test
    fun acceptsExplicitEmptyResultsMarker() {
        val emptyProvider = HtmlTorrentProvider(
            id = "empty-check",
            displayName = "Empty check",
            supportedMedia = setOf(MediaType.MOVIE),
            searchUrl = { "https://example.org/search" },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = ".result",
                title = ".title",
                magnetLink = "a.magnet",
                emptyResultsMarker = ".no-results",
            ),
        )
        val document = Jsoup.parse("<div class='no-results'>No matching releases</div>")
        emptyProvider.validateSearchResponse(document)
        assertTrue(emptyProvider.parse(document).isEmpty())
    }

    @Test
    fun rejectsMatchedRowsWhenNoUsableReleaseCanBeParsed() {
        val document = Jsoup.parse(
            """<div class="result"><span class="wrong-title">Changed layout</span></div>"""
        )
        try {
            provider.validateParsedResults(document, parsedResultCount = 0)
            throw AssertionError("Expected response validation failure")
        } catch (expected: ProviderResponseValidationException) {
            assertTrue(expected.message.orEmpty().contains("matched rows: 1"))
            assertTrue(expected.message.orEmpty().contains("Fixture provider"))
        }
    }

    @Test
    fun ignoresRowsWithoutDownloadLink() {
        val result = provider.parse(Jsoup.parse("""<div class="result"><span class="title">No link</span></div>"""))
        assertTrue(result.isEmpty())
    }

    @Test
    fun resolvesMagnetFromSecondStageDetailsPage() {
        val twoStage = HtmlTorrentProvider(
            id = "two-stage",
            displayName = "Two stage fixture",
            supportedMedia = setOf(MediaType.MOVIE),
            searchUrl = { "https://example.org/search" },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = ".result",
                title = ".title",
                magnetLink = "a.magnet",
                size = ".size",
                seeders = ".seeders",
                leechers = ".leechers",
                detailsLink = "a.details",
            ),
        )
        val search = Jsoup.parse(
            """<div class="result"><span class="title">Film.2026.1080p</span><a class="details" href="/torrent/123">Details</a><span class="size">2 GB</span><span class="seeders">1,234 seeders</span></div>""",
            "https://example.org/search",
        )
        val detail = Jsoup.parse(
            """<a href="magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Film">Magnet</a>"""
        )
        val row = search.selectFirst(".result")!!
        val result = twoStage.parseDetails(row, detail)!!
        assertEquals("Film.2026.1080p", result.releaseTitle)
        assertEquals("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Film", result.magnetUri)
        assertEquals(2L * 1024 * 1024 * 1024, result.sizeBytes)
        assertEquals(1234, result.seeders)
    }

    @Test
    fun resolvesTorrentFileFromDetailsPage() {
        val twoStage = HtmlTorrentProvider(
            id = "two-stage",
            displayName = "Two stage fixture",
            supportedMedia = setOf(MediaType.MOVIE),
            searchUrl = { "https://example.org/search" },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = ".result",
                title = ".title",
                magnetLink = ".not-present",
                detailsLink = "a.details",
                detailMagnetLink = "a.magnet",
                detailTorrentLink = "a.download",
            ),
        )
        val row = Jsoup.parse("""<div class="result"><span class="title">Film</span></div>""").selectFirst(".result")!!
        val detail = Jsoup.parse("""<a class="download" href="/files/film.torrent">Download torrent</a>""", "https://example.org/torrent/1")
        assertEquals("https://example.org/files/film.torrent", twoStage.parseDetails(row, detail)!!.torrentUrl)
    }

    @Test
    fun buildsSeasonEpisodeQuery() {
        val query = MediaQuery("Sample Show", 2024, MediaType.TV, season = 2, episode = 3)
        assertEquals("Sample Show 2024 S02 E03", HtmlTorrentProvider.buildQueryText(query))
    }
}
