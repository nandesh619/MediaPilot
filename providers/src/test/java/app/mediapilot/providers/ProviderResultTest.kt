package app.mediapilot.providers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderResultTest {
    @Test fun explicitNsfwProviderFlagIsPreserved() {
        val result = ProviderResult(
            providerId = "custom-indexer",
            releaseTitle = "A release",
            magnetUri = "magnet:?xt=urn:btih:abc",
            nsfw = true
        )
        assertTrue(result.isNsfw)
    }

    @Test fun adultProviderAndReleaseMarkersAreDetected() {
        assertTrue(ProviderResult("xxx-indexer", "A release", magnetUri = "magnet:?xt=urn:btih:abc").isNsfw)
        assertTrue(ProviderResult("indexer", "A.Title.XXX.1080p", magnetUri = "magnet:?xt=urn:btih:abc").isNsfw)
        assertTrue(ProviderResult("indexer", "A.NSFW.Release", magnetUri = "magnet:?xt=urn:btih:abc").isNsfw)
    }

    @Test fun ordinaryReleasesRemainStandard() {
        assertFalse(ProviderResult("1337x", "Interstellar.2014.1080p", magnetUri = "magnet:?xt=urn:btih:abc").isNsfw)
    }
}
