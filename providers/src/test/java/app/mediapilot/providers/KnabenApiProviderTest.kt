package app.mediapilot.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KnabenApiProviderTest {
    private val provider = KnabenApiProvider()

    @Test fun movieQueryIncludesYear() {
        assertEquals("Example Movie 2024", provider.buildQuery(MediaQuery("Example Movie", 2024, MediaType.MOVIE)))
    }

    @Test fun tvQueryIncludesSeasonAndEpisode() {
        assertEquals("Example Show S02E03", provider.buildQuery(MediaQuery("Example Show", mediaType = MediaType.TV, season = 2, episode = 3)))
    }

    @Test fun parsesMagnetAndPeerMetadata() {
        val json = """{"hits":[{"title":"Example Movie 2024 1080p WEB-DL","magnetUrl":"magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Example","bytes":1234567890,"seeders":42,"peers":7}]}"""
        val results = provider.parse(json)
        assertEquals(1, results.size)
        assertEquals("knaben", results.single().providerId)
        assertEquals("0123456789abcdef0123456789abcdef01234567", results.single().infoHash)
        assertEquals(42, results.single().seeders)
        assertEquals(7, results.single().leechers)
        assertEquals(1234567890L, results.single().sizeBytes)
    }

    @Test fun prefersLivePeerCountsAndFallsBackWhenZero() {
        val json = """{"hits":[
          {"title":"Live counts","magnetUrl":"magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567","seeders":10,"liveSeeders":28,"peers":4,"livePeers":9},
          {"title":"Cached fallback","magnetUrl":"magnet:?xt=urn:btih:1123456789abcdef0123456789abcdef01234567","seeders":10,"liveSeeders":0,"peers":4,"livePeers":0}
        ]}"""
        val results = provider.parse(json)
        assertEquals(28, results[0].seeders)
        assertEquals(9, results[0].leechers)
        assertEquals(10, results[1].seeders)
        assertEquals(4, results[1].leechers)
    }

    @Test fun acceptsHttpsDownloadLinkWhenMagnetIsUnavailable() {
        val json = """{"hits":[{"title":"Link result","magnetUrl":null,"link":"https://knaben.eu/live/dl/example","hash":"0123456789abcdef0123456789abcdef01234567","seeders":5}]}"""
        val result = provider.parse(json).single()
        assertEquals(null, result.magnetUri)
        assertEquals("https://knaben.eu/live/dl/example", result.torrentUrl)
    }

    @Test fun rejectsNonHttpsDownloadLinks() {
        val json = """{"hits":[{"title":"Unsafe link","magnetUrl":null,"link":"http://example.com/file.torrent"}]}"""
        assertTrue(provider.parse(json).isEmpty())
    }

    @Test fun ignoresMalformedResults() {
        val json = """{"hits":[{"title":"No link","magnetUrl":""},{"title":"Bad link","magnetUrl":"https://example.com/file.torrent"}]}"""
        assertTrue(provider.parse(json).isEmpty())
    }

    @Test fun missingHealthRemainsUnknown() {
        val json = """{"hits":[{"title":"Unknown peers","magnetUrl":"magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"}]}"""
        assertEquals(null, provider.parse(json).single().seeders)
    }
}
