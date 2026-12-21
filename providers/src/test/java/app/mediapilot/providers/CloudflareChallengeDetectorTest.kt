package app.mediapilot.providers

import org.jsoup.Jsoup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudflareChallengeDetectorTest {
    @Test
    fun detectsCommonCloudflareInterstitial() {
        val document = Jsoup.parse(
            """<html><head><title>Just a moment...</title></head>
                <body><div id="cf-browser-verification">Checking your browser</div></body></html>"""
        )
        assertTrue(CloudflareChallengeDetector.isChallenge(document))
    }

    @Test
    fun doesNotFlagNormalSearchResults() {
        val document = Jsoup.parse(
            """<html><head><title>Search results</title></head>
                <body><h1>Results</h1><div class="result">Example release</div></body></html>"""
        )
        assertFalse(CloudflareChallengeDetector.isChallenge(document))
    }
}
