package app.mediapilot.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseParserTest {
    @Test
    fun parsesCommonMovieRelease() {
        val parsed = ReleaseParser.parse("Example.Movie.2025.1080p.BluRay.x265.DTS-HD.MA.English-HDT")
        assertEquals("1080p", parsed.resolution)
        assertEquals("BluRay", parsed.source)
        assertEquals("HEVC", parsed.videoCodec)
        assertTrue(parsed.audioCodecs.contains("DTS-HD/TrueHD"))
        assertTrue(parsed.audioLanguages.contains("English"))
        assertEquals("HDT", parsed.releaseGroup)
        assertFalse(ReleaseParser.isDisallowedQuality(parsed))
    }

    @Test
    fun parsesIndianMultiAudioAndTvEpisode() {
        val parsed = ReleaseParser.parse("Sample.Show.S02E03.720p.WEB-DL.x264.Hindi.English.Dual.Audio-GRP")
        assertEquals("720p", parsed.resolution)
        assertEquals("WEB-DL", parsed.source)
        assertEquals("AVC", parsed.videoCodec)
        assertTrue(parsed.audioLanguages.containsAll(setOf("Hindi", "English")))
        assertTrue(parsed.isMultiAudio)
        assertEquals(2, parsed.season)
        assertEquals(3, parsed.episode)
        assertEquals("GRP", parsed.releaseGroup)
    }

    @Test
    fun marksPoorSourcesAsDisallowed() {
        val parsed = ReleaseParser.parse("Film.2025.HDTS.720p")
        assertTrue(ReleaseParser.isDisallowedQuality(parsed))
        assertTrue(parsed.releaseFlags.contains("TS"))
    }

    @Test
    fun doesNotInventUnknownMetadata() {
        val parsed = ReleaseParser.parse("A title with no technical tags")
        assertEquals(null, parsed.resolution)
        assertEquals(null, parsed.source)
        assertEquals(null, parsed.videoCodec)
        assertTrue(parsed.audioLanguages.isEmpty())
        assertFalse(parsed.isMultiAudio)
    }

    @Test
    fun parsesAv1And4kAlias() {
        val parsed = ReleaseParser.parse("Film.4K.WEB-DL.AV1.AAC")
        assertEquals("2160p", parsed.resolution)
        assertEquals("AV1", parsed.videoCodec)
        assertTrue(parsed.audioCodecs.contains("AAC"))
    }
    @Test
    fun doesNotTreatLanguageWordsInMovieTitleAsAudioTags() {
        val parsed = ReleaseParser.parse("The English Patient 1996 1080p WEB-DL Hindi")
        assertEquals(setOf("Hindi"), parsed.audioLanguages)
    }

}
