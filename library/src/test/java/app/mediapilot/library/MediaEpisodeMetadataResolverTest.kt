package app.mediapilot.library

import app.mediapilot.tmdb.TmdbEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaEpisodeMetadataResolverTest {
    private fun episode(number: Int, name: String, season: Int = 1) = TmdbEpisode(
        id = 100 + number, seasonNumber = season, episodeNumber = number,
        name = name, airDate = "2020-01-01", overview = ""
    )

    @Test fun resolvesEpisodeAndUsesTmdbEpisodeName() {
        val parsed = MediaFilenameParser.parse("Example.Show.S01E02.1080p.WEB-DL.mkv")
        val result = MediaEpisodeMetadataResolver.resolve(parsed, listOf(episode(1, "Pilot"), episode(2, "The First Day")))
        assertEquals(EpisodeMetadataStatus.MATCHED, result.status)
        assertEquals("The First Day", result.episodes.single().episodeTitle)
        assertEquals(2, result.episodes.single().episode)
    }

    @Test fun resolvesMultiEpisodeReleaseInFilenameOrder() {
        val parsed = MediaFilenameParser.parse("Example.Show.S01E02-E03.1080p.WEB-DL.mkv")
        val result = MediaEpisodeMetadataResolver.resolve(parsed, listOf(episode(3, "Three"), episode(2, "Two")))
        assertEquals(EpisodeMetadataStatus.MATCHED, result.status)
        assertEquals(listOf("Two", "Three"), result.episodes.map { it.episodeTitle })
    }

    @Test fun doesNotGuessMissingEpisodeMetadata() {
        val parsed = MediaFilenameParser.parse("Example.Show.S01E09.1080p.WEB-DL.mkv")
        val result = MediaEpisodeMetadataResolver.resolve(parsed, listOf(episode(1, "Pilot")))
        assertEquals(EpisodeMetadataStatus.EPISODE_NOT_FOUND, result.status)
        assertTrue(result.episodes.isEmpty())
    }

    @Test fun seasonPackRequiresActualFileContentScan() {
        val parsed = MediaFilenameParser.parse("Example.Show.S01.1080p.WEB-DL.mkv")
        val result = MediaEpisodeMetadataResolver.resolve(parsed, listOf(episode(1, "Pilot"), episode(2, "The First Day")))
        assertEquals(EpisodeMetadataStatus.SEASON_PACK_REQUIRES_CONTENT_SCAN, result.status)
        assertEquals(2, result.availableSeasonEpisodes.size)
        assertTrue(result.episodes.isEmpty())
    }

    @Test fun rejectsWrongSeasonMetadata() {
        val parsed = MediaFilenameParser.parse("Example.Show.S02E01.1080p.WEB-DL.mkv")
        val result = MediaEpisodeMetadataResolver.resolve(parsed, listOf(episode(1, "Pilot", season = 1)))
        assertEquals(EpisodeMetadataStatus.SEASON_MISMATCH, result.status)
    }
}
