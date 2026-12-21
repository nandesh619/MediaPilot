package app.mediapilot.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseMatcherTest {
    private val preferences = ReleaseMatchPreferences("1080p", "Hindi")

    private fun result(title: String, seeders: Int?, size: Long) = ProviderResult(
        providerId = "test",
        releaseTitle = title,
        magnetUri = "magnet:?xt=urn:btih:" + title.hashCode().toString(16),
        sizeBytes = size,
        seeders = seeders,
        leechers = 2,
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
    fun swarmHealthThenSourceQualityThenSizeDetermineOrder() {
        val smallButWeak = result("Film.1080p.WEBRip.Hindi", 5, 300)
        val largerBluRay = result("Film.1080p.BluRay.Hindi", 80, 1400)
        val smallerWebDl = result("Film.1080p.WEB-DL.Hindi", 80, 800)

        val ranked = ReleaseMatcher.rank(listOf(smallButWeak, largerBluRay, smallerWebDl), preferences)
        // Same swarm health: BluRay outranks WEB-DL even though the latter is smaller.
        assertEquals(largerBluRay, ranked[0].result)
        assertEquals(smallerWebDl, ranked[1].result)
        assertEquals(smallButWeak, ranked[2].result)
    }

    @Test
    fun smallestFileWinsOnlyWhenHealthAndQualityAreEqual() {
        val larger = result("Film.1080p.WEB-DL.Hindi", 30, 900)
        val smaller = result("Film.1080p.WEB-DL.Hindi", 30, 500)
        val ranked = ReleaseMatcher.rank(listOf(larger, smaller), preferences)
        assertEquals(smaller, ranked.first().result)
    }
}
