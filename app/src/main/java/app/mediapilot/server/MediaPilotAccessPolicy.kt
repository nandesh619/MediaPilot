package app.mediapilot.server

/**
 * Server-side access model. Call this policy before returning catalogue/search
 * results, accepting requests, or opening a media stream. UI filtering is not
 * an authorization boundary.
 */
enum class MediaPilotRole {
    ROOT,
    NORMAL_USER,
    RESTRICTED_USER;

    companion object {
        /** Unknown persisted values fail closed instead of silently becoming normal users. */
        fun parse(value: String?): MediaPilotRole? =
            entries.firstOrNull { it.name == value?.trim()?.uppercase() }
    }
}

data class MediaPilotPrincipal(
    val userId: String,
    val role: MediaPilotRole,
    val nsfwAllowed: Boolean,
    val enabled: Boolean = true
) {
    init {
        require(userId.isNotBlank()) { "A principal must have a stable user id." }
    }
}

object MediaPilotAccessPolicy {
    fun canManageServer(principal: MediaPilotPrincipal): Boolean =
        principal.enabled && principal.role == MediaPilotRole.ROOT

    fun canManageUsers(principal: MediaPilotPrincipal): Boolean =
        canManageServer(principal)

    fun canAccessMedia(principal: MediaPilotPrincipal, isNsfw: Boolean): Boolean {
        if (!principal.enabled) return false
        if (!isNsfw) return true

        return when (principal.role) {
            MediaPilotRole.ROOT -> true
            MediaPilotRole.NORMAL_USER -> principal.nsfwAllowed
            // Restricted users are denied regardless of the stored flag.
            MediaPilotRole.RESTRICTED_USER -> false
        }
    }

    fun canBrowse(principal: MediaPilotPrincipal, isNsfw: Boolean): Boolean =
        canAccessMedia(principal, isNsfw)

    fun canRequest(principal: MediaPilotPrincipal, isNsfw: Boolean): Boolean =
        canAccessMedia(principal, isNsfw)

    fun canPlay(principal: MediaPilotPrincipal, isNsfw: Boolean): Boolean =
        canAccessMedia(principal, isNsfw)
}
