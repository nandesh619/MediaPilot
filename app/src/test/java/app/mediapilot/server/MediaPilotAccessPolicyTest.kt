package app.mediapilot.server

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPilotAccessPolicyTest {
    private fun principal(
        role: MediaPilotRole,
        nsfwAllowed: Boolean = false,
        enabled: Boolean = true
    ) = MediaPilotPrincipal("user-1", role, nsfwAllowed, enabled)

    @Test fun rootCanManageServerAndUsersAndAccessNsfw() {
        val root = principal(MediaPilotRole.ROOT)
        assertTrue(MediaPilotAccessPolicy.canManageServer(root))
        assertTrue(MediaPilotAccessPolicy.canManageUsers(root))
        assertTrue(MediaPilotAccessPolicy.canBrowse(root, true))
        assertTrue(MediaPilotAccessPolicy.canRequest(root, true))
        assertTrue(MediaPilotAccessPolicy.canPlay(root, true))
    }

    @Test fun normalUserNeedsExplicitNsfwPermission() {
        val denied = principal(MediaPilotRole.NORMAL_USER)
        val allowed = principal(MediaPilotRole.NORMAL_USER, nsfwAllowed = true)
        assertFalse(MediaPilotAccessPolicy.canBrowse(denied, true))
        assertFalse(MediaPilotAccessPolicy.canRequest(denied, true))
        assertFalse(MediaPilotAccessPolicy.canPlay(denied, true))
        assertTrue(MediaPilotAccessPolicy.canBrowse(allowed, true))
        assertTrue(MediaPilotAccessPolicy.canRequest(allowed, true))
        assertTrue(MediaPilotAccessPolicy.canPlay(allowed, true))
        assertFalse(MediaPilotAccessPolicy.canManageUsers(allowed))
    }

    @Test fun restrictedUserNeverGetsNsfwEvenIfFlagIsTrue() {
        val restricted = principal(MediaPilotRole.RESTRICTED_USER, nsfwAllowed = true)
        assertFalse(MediaPilotAccessPolicy.canBrowse(restricted, true))
        assertFalse(MediaPilotAccessPolicy.canRequest(restricted, true))
        assertFalse(MediaPilotAccessPolicy.canPlay(restricted, true))
        assertFalse(MediaPilotAccessPolicy.canManageServer(restricted))
    }

    @Test fun allEnabledRolesCanAccessOrdinaryMedia() {
        MediaPilotRole.entries.forEach { role ->
            assertTrue(MediaPilotAccessPolicy.canBrowse(principal(role), false))
            assertTrue(MediaPilotAccessPolicy.canRequest(principal(role), false))
            assertTrue(MediaPilotAccessPolicy.canPlay(principal(role), false))
        }
    }

    @Test fun disabledAccountsCannotAccessAnything() {
        MediaPilotRole.entries.forEach { role ->
            val disabled = principal(role, nsfwAllowed = true, enabled = false)
            assertFalse(MediaPilotAccessPolicy.canManageServer(disabled))
            assertFalse(MediaPilotAccessPolicy.canBrowse(disabled, false))
            assertFalse(MediaPilotAccessPolicy.canBrowse(disabled, true))
            assertFalse(MediaPilotAccessPolicy.canRequest(disabled, false))
            assertFalse(MediaPilotAccessPolicy.canPlay(disabled, false))
        }
    }

    @Test fun unknownRoleFailsClosed() {
        assertNull(MediaPilotRole.parse("OWNER"))
        assertNull(MediaPilotRole.parse(null))
        assertTrue(MediaPilotRole.parse("root") == MediaPilotRole.ROOT)
    }
}
