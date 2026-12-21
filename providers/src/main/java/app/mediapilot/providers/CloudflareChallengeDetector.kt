package app.mediapilot.providers

import org.jsoup.nodes.Document
import java.util.Locale

/**
 * Identifies common Cloudflare interstitials. This is detection only:
 * MediaPilot does not attempt to bypass access controls or solve challenges.
 */
object CloudflareChallengeDetector {
    private val titleMarkers = listOf(
        "just a moment",
        "attention required",
        "checking your browser",
        "verify you are human",
    )
    private val bodyMarkers = listOf(
        "cf-browser-verification",
        "challenge-platform",
        "cf-chl-",
        "cloudflare ray id",
        "enable javascript and cookies to continue",
    )

    fun isChallenge(document: Document): Boolean {
        val title = document.title().lowercase(Locale.ROOT)
        val body = document.body()?.text().orEmpty().lowercase(Locale.ROOT)
        val html = document.html().lowercase(Locale.ROOT)
        return titleMarkers.any(title::contains) ||
            bodyMarkers.any { marker -> body.contains(marker) || html.contains(marker) }
    }
}

/** Raised when a provider returns a Cloudflare browser-verification page instead of results. */
class CloudflareChallengeException(providerName: String) :
    IllegalStateException("$providerName returned a Cloudflare challenge page; automatic search is unavailable.")
