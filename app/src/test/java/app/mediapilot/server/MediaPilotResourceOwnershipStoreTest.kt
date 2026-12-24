package app.mediapilot.server

import android.content.Context
import android.content.ContentValues
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MediaPilotResourceOwnershipStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun resourceIsVisibleOnlyToItsOwnersOrRoot() {
        context.deleteDatabase("mediapilot_resource_ownership.db")
        val store = MediaPilotResourceOwnershipStore(context)
        store.assign("hash-1", OwnedResourceType.DOWNLOAD, "alice")
        store.assign("hash-1", OwnedResourceType.DOWNLOAD, "bob")
        assertTrue(store.canAccess("hash-1", OwnedResourceType.DOWNLOAD, "alice", false))
        assertTrue(store.canAccess("hash-1", OwnedResourceType.DOWNLOAD, "bob", false))
        assertFalse(store.canAccess("hash-1", OwnedResourceType.DOWNLOAD, "carol", false))
        assertTrue(store.canAccess("hash-1", OwnedResourceType.DOWNLOAD, "carol", true))
        assertFalse(store.canAccess("unknown", OwnedResourceType.DOWNLOAD, "alice", false))
        assertEquals(setOf("alice", "bob"), store.ownersOf("hash-1", OwnedResourceType.DOWNLOAD))
        store.close()
        context.deleteDatabase("mediapilot_resource_ownership.db")
    }

    @Test fun removingOneOwnerPreservesOtherOwnersAndResource() {
        context.deleteDatabase("mediapilot_resource_ownership.db")
        val store = MediaPilotResourceOwnershipStore(context)
        store.assign("hash-2", OwnedResourceType.DOWNLOAD, "alice")
        store.assign("hash-2", OwnedResourceType.DOWNLOAD, "bob")
        assertTrue(store.removeOwner("hash-2", OwnedResourceType.DOWNLOAD, "alice"))
        assertFalse(store.canAccess("hash-2", OwnedResourceType.DOWNLOAD, "alice", false))
        assertTrue(store.canAccess("hash-2", OwnedResourceType.DOWNLOAD, "bob", false))
        assertTrue(store.hasOwners("hash-2", OwnedResourceType.DOWNLOAD))
        assertTrue(store.removeOwner("hash-2", OwnedResourceType.DOWNLOAD, "bob"))
        assertFalse(store.hasOwners("hash-2", OwnedResourceType.DOWNLOAD))
        store.close()
        context.deleteDatabase("mediapilot_resource_ownership.db")
    }

    @Test fun versionOneDatabaseMigratesExistingOwner() {
        context.deleteDatabase("mediapilot_resource_ownership.db")
        val legacy = context.openOrCreateDatabase("mediapilot_resource_ownership.db", Context.MODE_PRIVATE, null)
        legacy.execSQL("CREATE TABLE resource_ownership (resource_id TEXT NOT NULL, resource_type TEXT NOT NULL, owner_id TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(resource_id, resource_type))")
        legacy.execSQL("CREATE INDEX resource_owner_lookup ON resource_ownership(owner_id, resource_type)")
        legacy.execSQL("INSERT INTO resource_ownership VALUES ('hash-legacy', 'DOWNLOAD', 'alice', 1)")
        legacy.version = 1
        legacy.close()

        val migrated = MediaPilotResourceOwnershipStore(context)
        assertTrue(migrated.canAccess("hash-legacy", OwnedResourceType.DOWNLOAD, "alice", false))
        assertFalse(migrated.canAccess("hash-legacy", OwnedResourceType.DOWNLOAD, "bob", false))
        migrated.assign("hash-legacy", OwnedResourceType.DOWNLOAD, "bob")
        assertEquals(setOf("alice", "bob"), migrated.ownersOf("hash-legacy", OwnedResourceType.DOWNLOAD))
        migrated.close()
        context.deleteDatabase("mediapilot_resource_ownership.db")
    }
}
