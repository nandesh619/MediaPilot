package app.mediapilot.library

import app.mediapilot.tmdb.TmdbEpisode
import app.mediapilot.tmdb.TmdbMediaType
import app.mediapilot.tmdb.TmdbTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class MediaImportPlannerTest {
    private fun title(type: TmdbMediaType, name: String, year: String? = null) = TmdbTitle(
        id = 42, mediaType = type, title = name, year = year, overview = "",
        posterPath = null, voteAverage = 0.0
    )

    @Test fun exactMovieMatchUsesCanonicalMovieFolder() {
        val parsed = MediaFilenameParser.parse("Dune.2021.1080p.WEB-DL.mkv")
        val plan = MediaImportPlanner.plan(
            "Dune.2021.1080p.WEB-DL.mkv", parsed,
            listOf(title(TmdbMediaType.MOVIE, "Dune", "2021"))
        )
        assertEquals(MediaImportPlanStatus.READY, plan.status)
        assertEquals("Movies/Dune (2021)/Dune (2021).mkv", plan.relativePath)
        assertEquals(42, plan.tmdbId)
    }

    @Test fun exactEpisodeMatchUsesCanonicalSeasonAndEpisodePath() {
        val parsed = MediaFilenameParser.parse("Example.Show.S01E02.1080p.mkv")
        val plan = MediaImportPlanner.plan(
            "Example.Show.S01E02.1080p.mkv", parsed,
            listOf(title(TmdbMediaType.TV, "Example Show")),
            listOf(TmdbEpisode(7, 1, 2, "The Second", null, ""))
        )
        assertEquals(MediaImportPlanStatus.READY, plan.status)
        assertEquals("Shows/Example Show/Season 01/Example Show - S01E02 - The Second.mkv", plan.relativePath)
    }

    @Test fun nsfwMovieUsesDedicatedNsfwRoot() {
        val parsed = MediaFilenameParser.parse("Example.Adult.Title.2024.1080p.mkv")
        val plan = MediaImportPlanner.plan(
            "Example.Adult.Title.2024.1080p.mkv", parsed,
            listOf(title(TmdbMediaType.MOVIE, "Example Adult Title", "2024")),
            isNsfw = true
        )
        assertEquals(MediaImportPlanStatus.READY, plan.status)
        assertEquals("NSFW/Example Adult Title (2024)/Example Adult Title (2024).mkv", plan.relativePath)
    }

    @Test fun nsfwEpisodeUsesDedicatedNsfwRoot() {
        val parsed = MediaFilenameParser.parse("Example.Show.S01E02.1080p.mkv")
        val plan = MediaImportPlanner.plan(
            "Example.Show.S01E02.1080p.mkv", parsed,
            listOf(title(TmdbMediaType.TV, "Example Show")),
            listOf(TmdbEpisode(7, 1, 2, "The Second", null, "")),
            isNsfw = true
        )
        assertEquals(MediaImportPlanStatus.READY, plan.status)
        assertEquals("NSFW/Example Show/Season 01/Example Show - S01E02 - The Second.mkv", plan.relativePath)
    }

    @Test fun ambiguousIdentityRetainsOriginalPathForReview() {
        val parsed = MediaFilenameParser.parse("Dune.2021.1080p.mkv")
        val plan = MediaImportPlanner.plan(
            "Dune.2021.1080p.mkv", parsed,
            listOf(title(TmdbMediaType.MOVIE, "Dune", "2021"), title(TmdbMediaType.MOVIE, "Dune", "2021"))
        )
        assertEquals(MediaImportPlanStatus.NEEDS_REVIEW, plan.status)
        assertEquals("Dune.2021.1080p.mkv", plan.relativePath)
        assertNotNull(plan.reviewReason)
    }

    @Test fun seasonPackIsNeverExpandedByGuessing() {
        val parsed = MediaFilenameParser.parse("Example.Show.S01.1080p.mkv")
        val plan = MediaImportPlanner.plan(
            "Example.Show.S01.1080p.mkv", parsed,
            listOf(title(TmdbMediaType.TV, "Example Show"))
        )
        assertEquals(MediaImportPlanStatus.NEEDS_REVIEW, plan.status)
        assertEquals("Example.Show.S01.1080p.mkv", plan.relativePath)
    }
}
