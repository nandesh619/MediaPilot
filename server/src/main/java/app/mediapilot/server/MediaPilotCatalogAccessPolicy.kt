package app.mediapilot.server

import app.mediapilot.library.NsfwClassification

/**
 * Applies catalogue classification to an authenticated principal.
 * UNKNOWN is deliberately hidden from users without explicit NSFW permission:
 * older catalogue rows must never leak into a restricted account by default.
 */
object MediaPilotCatalogAccessPolicy {
    fun canAccess(principal: MediaPilotPrincipal, classification: NsfwClassification): Boolean {
        if (!principal.enabled) return false
        return when (classification) {
            NsfwClassification.SAFE -> true
            NsfwClassification.NSFW -> MediaPilotAccessPolicy.canAccessMedia(principal, isNsfw = true)
            NsfwClassification.UNKNOWN -> principal.role == MediaPilotRole.ROOT ||
                (principal.role == MediaPilotRole.NORMAL_USER && principal.nsfwAllowed)
        }
    }
}
