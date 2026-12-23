package app.mediapilot.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseMatcherTest {
    private val preferences = ReleaseMatchPreferences("1080p", "Hindi")

    private fun result(title: String, seeders: Int?, size: Long, leechers: Int? = 2) = ProviderResult(
        providerId = "test",
        releaseTitle = title,
        magnetUri = "magnet:?xt=urn:btih:" + title.hashCode().toString(16),
        sizeBytes = size,
        seeders = seeders,
        leechers = leechers,
    )

    @Test
    fun hardFiltersResolutionLanguageAndPoorSources() {
        val results = listOf(
            result("Film.720p.BluRay.Hindi", 100, 700),
            result("Film.1080p.BluRay.English", 100, 700),
            result("Film.1080p.HDTS.Hindi", 100, 700),
            result("Film.1080p.WEB-DL.Hindi", 20, 900),
        )
        val ranked = ReleaseMatcher.rank(results, preferences)
        assertEquals(1, ranked.size)
        assertEquals("Film.1080p.WEB-DL.Hindi", ranked.single().result.releaseTitle)
    }

    @Test
    fun rejectsUnknownOrZeroSeederHealth() {
        val results = listOf(
            result("Film.1080p.BluRay.Hindi", null, 500),
            result("Film.1080p.BluRay.Hindi", 0, 400),
        )
        assertEquals(0, ReleaseMatcher.rank(results, preferences).size)
        assertNull(ReleaseMatcher.bestOrNull(results, preferences))
    }

    @Test
    fun smallestFileWinsWhenSwarmAndSourceQualityAreEqual() {
        val larger = result("Film.1080p.WEB-DL.Hindi", 30, 900)
        val smaller = result("Film.1080p.WEB-DL.Hindi", 30, 500)
        val ranked = ReleaseMatcher.rank(listOf(larger, smaller), preferences)
        assertEquals(smaller, ranked.first().result)
    }

    @Test
    fun healthierSwarmRanksAheadOfSmallerRelease() {
        val smallWeak = result("Film.1080p.WEB-DL.Hindi", 8, 300, 40)
        val largeHealthy = result("Film.1080p.WEB-DL.Hindi", 80, 1400, 10)
        val ranked = ReleaseMatcher.rank(listOf(smallWeak, largeHealthy), preferences)
        assertEquals(largeHealthy, ranked.first().result)
    }

    @Test
    fun healthierSwarmOutranksBetterAudioCombination() {
        val betterAudioButWeakSwarm = result("Film.1080p.WEB-DL.English.Hindi", 2, 900, 20)
        val healthySwarmWithEnglish = result("Film.1080p.WEB-DL.English", 100, 1400, 15)
        val ranked = ReleaseMatcher.rank(
            listOf(betterAudioButWeakSwarm, healthySwarmWithEnglish),
            ReleaseMatchPreferences("1080p", "English", originalLanguage = "ko")
        )
        assertEquals(healthySwarmWithEnglish, ranked.first().result)
    }

    @Test
    fun filtersToExactRequestedTvEpisode() {
        val results = listOf(
            result("Show.S02E04.1080p.WEB-DL.Hindi", 50, 800),
            result("Show.S02E05.1080p.WEB-DL.Hindi", 90, 700),
            result("Show.2x05.1080p.WEB-DL.Hindi", 70, 600),
        )
        val ranked = ReleaseMatcher.rank(
            results,
            ReleaseMatchPreferences("1080p", "Hindi", season = 2, episode = 5)
        )
        assertEquals(2, ranked.size)
        assertEquals("Show.S02E05.1080p.WEB-DL.Hindi", ranked.first().result.releaseTitle)
    }
    @Test
    fun automaticMovieMatchRequiresWholeTitleAndExactYear() {
        val results = listOf(
            result("The English Patient 1996 1080p WEB-DL Hindi", 50, 900),
            result("The English Patient 2001 1080p WEB-DL Hindi", 100, 700),
            result("The English Patients 1996 1080p WEB-DL Hindi", 100, 600),
            result("The English Patient 1996 720p WEB-DL Hindi", 100, 500),
        )
        val ranked = ReleaseMatcher.rank(
            results,
            ReleaseMatchPreferences(
                "1080p", "Hindi",
                expectedTitle = "The English Patient",
                year = 1996,
                mediaType = MediaType.MOVIE
            )
        )
        assertEquals(1, ranked.size)
        assertEquals("The English Patient 1996 1080p WEB-DL Hindi", ranked.single().result.releaseTitle)
        assertEquals(setOf("Hindi"), ranked.single().metadata.audioLanguages)
    }

    @Test
    fun wholeTokenTitleDoesNotMatchLongerWord() {
        val results = listOf(
            result("Young Sheldon S01E01 1080p WEB-DL Hindi", 100, 900),
            result("You S01E01 1080p WEB-DL Hindi", 50, 800),
        )
        val ranked = ReleaseMatcher.rank(
            results,
            ReleaseMatchPreferences(
                "1080p", "Hindi", season = 1, episode = 1,
                expectedTitle = "You", mediaType = MediaType.TV
            )
        )
        assertEquals(1, ranked.size)
        assertEquals("You S01E01 1080p WEB-DL Hindi", ranked.single().result.releaseTitle)
    }

}
