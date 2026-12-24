package app.mediapilot.server

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MediaPilotResourceOwnershipStoreTest {
    @Test fun resourceIsVisibleOnlyToOwnerOrRoot() {
        val context = RuntimeEnvironment.getApplication() as Context
        context.deleteDatabase("mediapilot_resource_ownership.db")
        val store = MediaPilotResourceOwnershipStore(context)
        store.assign("hash-1", OwnedResourceType.DOWNLOAD, "alice")
        assertTrue(store.canAccess("hash-1", OwnedResourceType.DOWNLOAD, "alice", false))
        assertFalse(store.canAccess("hash-1", OwnedResourceType.DOWNLOAD, "bob", false))
        assertTrue(store.canAccess("hash-1", OwnedResourceType.DOWNLOAD, "bob", true))
        assertFalse(store.canAccess("unknown", OwnedResourceType.DOWNLOAD, "alice", false))
        store.close()
        context.deleteDatabase("mediapilot_resource_ownership.db")
    }
}
