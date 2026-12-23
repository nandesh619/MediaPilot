package app.mediapilot.library

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaFilenameParserTest {
    @Test fun parsesMovieTitleAndYear() {
        val parsed = MediaFilenameParser.parse("Interstellar.2014.1080p.BluRay.x265.mkv")
        assertEquals(ParsedMediaKind.MOVIE, parsed.kind)
        assertEquals("Interstellar", parsed.title)
        assertEquals(2014, parsed.year)
        assertEquals("1080p", parsed.resolution)
    }

    @Test fun parsesStandardEpisode() {
        val parsed = MediaFilenameParser.parse("Breaking.Bad.S01E02.720p.WEB-DL.mkv")
        assertEquals(ParsedMediaKind.EPISODE, parsed.kind)
        assertEquals("Breaking Bad", parsed.title)
        assertEquals(1, parsed.season)
        assertEquals(listOf(2), parsed.episodes)
    }

    @Test fun parsesAlternateEpisodeNumbering() {
        val parsed = MediaFilenameParser.parse("Show.Name.2x05.mkv")
        assertEquals(ParsedMediaKind.EPISODE, parsed.kind)
        assertEquals("Show Name", parsed.title)
        assertEquals(2, parsed.season)
        assertEquals(listOf(5), parsed.episodes)
    }

    @Test fun parsesMultiEpisodeRelease() {
        val parsed = MediaFilenameParser.parse("Show.Name.S01E02-E03.1080p.mkv")
        assertEquals(ParsedMediaKind.EPISODE, parsed.kind)
        assertEquals(listOf(2, 3), parsed.episodes)
    }

    @Test fun detectsSeasonPackWithoutInventingEpisode() {
        val parsed = MediaFilenameParser.parse("Show.Name.S02.1080p.WEB-DL.mkv")
        assertEquals(ParsedMediaKind.SEASON_PACK, parsed.kind)
        assertEquals(2, parsed.season)
        assertEquals(emptyList<Int>(), parsed.episodes)
    }

    @Test fun ignoresNonVideoFiles() {
        assertEquals(ParsedMediaKind.UNKNOWN, MediaFilenameParser.parse("Movie.en.srt").kind)
    }
}
