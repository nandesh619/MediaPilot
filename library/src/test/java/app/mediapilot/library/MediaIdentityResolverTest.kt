package app.mediapilot.library

import app.mediapilot.tmdb.TmdbMediaType
import app.mediapilot.tmdb.TmdbTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class MediaIdentityResolverTest {
    private fun movie(id: Int, title: String, year: String) = TmdbTitle(
        id, TmdbMediaType.MOVIE, title, year, "", null, 0.0
    )
    private fun tv(id: Int, title: String, year: String) = TmdbTitle(
        id, TmdbMediaType.TV, title, year, "", null, 0.0
    )

    @Test fun resolvesMovieByExactTitleAndYear() {
        val parsed = MediaFilenameParser.parse("Dune.2021.1080p.BluRay.mkv")
        val result = MediaIdentityResolver.resolve(
            parsed, listOf(movie(1, "Dune", "1984"), movie(2, "Dune", "2021"))
        )
        assertEquals(IdentityResolutionStatus.MATCHED, result.status)
        assertEquals(2, result.selected?.tmdbId)
    }

    @Test fun refusesMovieWhenYearDoesNotMatch() {
        val parsed = MediaFilenameParser.parse("Dune.2021.1080p.BluRay.mkv")
        val result = MediaIdentityResolver.resolve(parsed, listOf(movie(1, "Dune", "1984")))
        assertEquals(IdentityResolutionStatus.YEAR_MISMATCH, result.status)
        assertNotNull(result.candidates.singleOrNull())
    }

    @Test fun refusesAmbiguousTvTitle() {
        val parsed = MediaFilenameParser.parse("The.Office.S01E01.720p.WEB-DL.mkv")
        val result = MediaIdentityResolver.resolve(
            parsed, listOf(tv(10, "The Office", "2001"), tv(11, "The Office", "2005"))
        )
        assertEquals(IdentityResolutionStatus.AMBIGUOUS, result.status)
    }

    @Test fun rejectsWrongMediaType() {
        val parsed = MediaFilenameParser.parse("Dune.2021.1080p.BluRay.mkv")
        val result = MediaIdentityResolver.resolve(parsed, listOf(tv(10, "Dune", "2021")))
        assertEquals(IdentityResolutionStatus.TYPE_MISMATCH, result.status)
    }

    @Test fun normalizesPunctuationAndAccents() {
        val parsed = MediaFilenameParser.parse("Amelie.2001.1080p.BluRay.mkv")
        val result = MediaIdentityResolver.resolve(parsed, listOf(movie(1, "Amélie", "2001")))
        assertEquals(IdentityResolutionStatus.MATCHED, result.status)
    }
}
