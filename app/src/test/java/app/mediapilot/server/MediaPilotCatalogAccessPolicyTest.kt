package app.mediapilot.server

import app.mediapilot.library.NsfwClassification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPilotCatalogAccessPolicyTest {
    private fun principal(role: MediaPilotRole, nsfw: Boolean = false, enabled: Boolean = true) =
        MediaPilotPrincipal("test-user", role, nsfw, enabled)

    @Test fun restrictedUserCannotAccessNsfwOrUnclassifiedItems() {
        val user = principal(MediaPilotRole.RESTRICTED_USER, nsfw = true)
        assertTrue(MediaPilotCatalogAccessPolicy.canAccess(user, NsfwClassification.SAFE))
        assertFalse(MediaPilotCatalogAccessPolicy.canAccess(user, NsfwClassification.NSFW))
        assertFalse(MediaPilotCatalogAccessPolicy.canAccess(user, NsfwClassification.UNKNOWN))
    }

    @Test fun normalUserNeedsExplicitPermissionForNsfwAndUnknownItems() {
        val denied = principal(MediaPilotRole.NORMAL_USER)
        val allowed = principal(MediaPilotRole.NORMAL_USER, nsfw = true)
        assertTrue(MediaPilotCatalogAccessPolicy.canAccess(denied, NsfwClassification.SAFE))
        assertFalse(MediaPilotCatalogAccessPolicy.canAccess(denied, NsfwClassification.NSFW))
        assertFalse(MediaPilotCatalogAccessPolicy.canAccess(denied, NsfwClassification.UNKNOWN))
        assertTrue(MediaPilotCatalogAccessPolicy.canAccess(allowed, NsfwClassification.NSFW))
        assertTrue(MediaPilotCatalogAccessPolicy.canAccess(allowed, NsfwClassification.UNKNOWN))
    }

    @Test fun rootCanAccessEveryClassificationButDisabledRootCannot() {
        val root = principal(MediaPilotRole.ROOT)
        val disabled = principal(MediaPilotRole.ROOT, enabled = false)
        NsfwClassification.entries.forEach {
            assertTrue(MediaPilotCatalogAccessPolicy.canAccess(root, it))
            assertFalse(MediaPilotCatalogAccessPolicy.canAccess(disabled, it))
        }
    }
}
