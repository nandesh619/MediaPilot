package app.mediapilot.server

import android.content.Context
import app.mediapilot.library.NsfwClassification
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MediaPilotAuthorizationRegressionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun principal(
        id: String,
        role: MediaPilotRole,
        nsfwAllowed: Boolean = false,
        enabled: Boolean = true
    ) = MediaPilotPrincipal(id, role, nsfwAllowed, enabled)

    @Test fun onlyEnabledRootCanManageUsersAndServer() {
        val root = principal("root", MediaPilotRole.ROOT)
        val normal = principal("normal", MediaPilotRole.NORMAL_USER, nsfwAllowed = true)
        val restricted = principal("restricted", MediaPilotRole.RESTRICTED_USER)
        val disabledRoot = principal("disabled-root", MediaPilotRole.ROOT, enabled = false)

        assertTrue(MediaPilotAccessPolicy.canManageUsers(root))
        assertTrue(MediaPilotAccessPolicy.canManageServer(root))
        listOf(normal, restricted, disabledRoot).forEach {
            assertFalse(MediaPilotAccessPolicy.canManageUsers(it))
            assertFalse(MediaPilotAccessPolicy.canManageServer(it))
        }
    }

    @Test fun restrictedUserCannotBrowseRequestOrPlayNsfwEvenWhenFlagIsSet() {
        val restricted = principal("restricted", MediaPilotRole.RESTRICTED_USER, nsfwAllowed = true)
        assertFalse(MediaPilotAccessPolicy.canBrowse(restricted, true))
        assertFalse(MediaPilotAccessPolicy.canRequest(restricted, true))
        assertFalse(MediaPilotAccessPolicy.canPlay(restricted, true))
        assertFalse(MediaPilotCatalogAccessPolicy.canAccess(restricted, NsfwClassification.NSFW))
        assertFalse(MediaPilotCatalogAccessPolicy.canAccess(restricted, NsfwClassification.UNKNOWN))
    }

    @Test fun normalUserNsfwPermissionControlsBrowseRequestPlayAndCatalog() {
        val denied = principal("normal-denied", MediaPilotRole.NORMAL_USER)
        val allowed = principal("normal-allowed", MediaPilotRole.NORMAL_USER, nsfwAllowed = true)
        assertFalse(MediaPilotAccessPolicy.canBrowse(denied, true))
        assertFalse(MediaPilotAccessPolicy.canRequest(denied, true))
        assertFalse(MediaPilotAccessPolicy.canPlay(denied, true))
        assertFalse(MediaPilotCatalogAccessPolicy.canAccess(denied, NsfwClassification.NSFW))
        assertTrue(MediaPilotAccessPolicy.canBrowse(allowed, true))
        assertTrue(MediaPilotAccessPolicy.canRequest(allowed, true))
        assertTrue(MediaPilotAccessPolicy.canPlay(allowed, true))
        assertTrue(MediaPilotCatalogAccessPolicy.canAccess(allowed, NsfwClassification.NSFW))
    }

    @Test fun disabledAndUnknownRolePrincipalsFailClosed() {
        MediaPilotRole.entries.forEach { role ->
            val disabled = principal("disabled-${role.name}", role, nsfwAllowed = true, enabled = false)
            assertFalse(MediaPilotAccessPolicy.canBrowse(disabled, false))
            assertFalse(MediaPilotAccessPolicy.canRequest(disabled, true))
            assertFalse(MediaPilotAccessPolicy.canPlay(disabled, false))
            assertFalse(MediaPilotCatalogAccessPolicy.canAccess(disabled, NsfwClassification.SAFE))
        }
        assertNull(MediaPilotRole.parse("OWNER"))
        assertNull(MediaPilotRole.parse(null))
    }

    @Test fun deletingAccountDetachesOnlyItsDownloadAndWantedOwnership() = runBlocking {
        context.deleteDatabase("mediapilot_resource_ownership.db")
        val ownership = MediaPilotResourceOwnershipStore(context)
        try {
            ownership.assign("shared-download", OwnedResourceType.DOWNLOAD, "alice")
            ownership.assign("shared-download", OwnedResourceType.DOWNLOAD, "bob")
            ownership.assign("alice-wanted", OwnedResourceType.WANTED, "alice")
            ownership.assign("bob-wanted", OwnedResourceType.WANTED, "bob")

            ownership.withResourceLock {
                assertEquals(2, ownership.removeAllForOwnerLocked("alice"))
            }

            assertFalse(ownership.canAccess("shared-download", OwnedResourceType.DOWNLOAD, "alice", false))
            assertTrue(ownership.canAccess("shared-download", OwnedResourceType.DOWNLOAD, "bob", false))
            assertTrue(ownership.hasOwners("shared-download", OwnedResourceType.DOWNLOAD))
            assertFalse(ownership.hasOwners("alice-wanted", OwnedResourceType.WANTED))
            assertTrue(ownership.canAccess("bob-wanted", OwnedResourceType.WANTED, "bob", false))
        } finally {
            ownership.close()
            context.deleteDatabase("mediapilot_resource_ownership.db")
        }
    }
}
