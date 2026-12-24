package app.mediapilot.server

import android.content.Context
import android.content.ContentValues
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking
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


    @Test fun ownershipAttachWaitsForAtomicRemovalDecision() {
        context.deleteDatabase("mediapilot_resource_ownership.db")
        val first = MediaPilotResourceOwnershipStore(context)
        val second = MediaPilotResourceOwnershipStore(context)
        first.assign("hash-lock", OwnedResourceType.DOWNLOAD, "alice")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val attached = AtomicBoolean(false)
        val remover = Thread {
            runBlocking { first.withResourceLock {
                first.removeOwnerLocked("hash-lock", OwnedResourceType.DOWNLOAD, "alice")
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
                assertFalse(first.hasOwners("hash-lock", OwnedResourceType.DOWNLOAD))
            } }
        }
        val requester = Thread {
            entered.await(2, TimeUnit.SECONDS)
            second.assign("hash-lock", OwnedResourceType.DOWNLOAD, "bob")
            attached.set(true)
        }
        remover.start()
        requester.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        Thread.sleep(50)
        assertFalse("new owner must not attach during the removal decision", attached.get())
        release.countDown()
        remover.join(2_000)
        requester.join(2_000)
        assertTrue(attached.get())
        assertEquals(setOf("bob"), second.ownersOf("hash-lock", OwnedResourceType.DOWNLOAD))
        first.close()
        second.close()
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
