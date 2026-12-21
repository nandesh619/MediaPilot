package app.mediapilot.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiTorrentProviderTest {
    @Test
    fun ytsParsesMovieTorrentsAndMetadata() {
        val body = """{"data":{"movies":[{"title":"Example","title_long":"Example (2026)","torrents":[{"hash":"0123456789abcdef0123456789abcdef01234567","quality":"1080p","type":"web","size_bytes":1610612736,"seeds":51,"peers":4}]}]}}"""
        val result = YtsApiProvider().parse(body).single()
        assertEquals("yts", result.providerId)
        assertEquals(1_610_612_736L, result.sizeBytes)
        assertEquals(51, result.seeders)
        assertTrue(result.magnetUri!!.startsWith("magnet:?xt=urn:btih:"))
    }

    @Test
    fun pirateBayParsesOnlyVideoCategories() {
        val body = """[
          {"name":"Example.Movie.2026.1080p","info_hash":"0123456789abcdef0123456789abcdef01234567","category":"207","size":"1000","seeders":"20","leechers":"3"},
          {"name":"Example Album","info_hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","category":"101","size":"2000","seeders":"8","leechers":"1"}
        ]"""
        val results = PirateBayApiProvider().parse(body)
        assertEquals(1, results.size)
        assertEquals("Example.Movie.2026.1080p", results.single().releaseTitle)
        assertEquals(20, results.single().seeders)
    }

    @Test
    fun ytsReturnsEmptyWhenNoMovieArrayExists() {
        assertTrue(YtsApiProvider().parse("""{"data":{"movie_count":0}}""").isEmpty())
    }
}
