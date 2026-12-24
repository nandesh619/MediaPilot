package app.mediapilot.server

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

enum class OwnedResourceType { DOWNLOAD, WANTED }

/**
 * A resource may be requested by several accounts. Each account gets its own
 * ownership row; removing one request must not revoke another account's access.
 */
class MediaPilotResourceOwnershipStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "mediapilot_resource_ownership.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        createOwnershipTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.beginTransaction()
            try {
                db.execSQL("ALTER TABLE resource_ownership RENAME TO resource_ownership_v1")
                db.execSQL("DROP INDEX IF EXISTS resource_owner_lookup")
                createOwnershipTable(db)
                db.execSQL("""
                    INSERT OR IGNORE INTO resource_ownership(resource_id, resource_type, owner_id, created_at)
                    SELECT resource_id, resource_type, owner_id, created_at FROM resource_ownership_v1
                """.trimIndent())
                db.execSQL("DROP TABLE resource_ownership_v1")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun createOwnershipTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE resource_ownership (resource_id TEXT NOT NULL, resource_type TEXT NOT NULL, owner_id TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(resource_id, resource_type, owner_id))")
        db.execSQL("CREATE INDEX resource_owner_lookup ON resource_ownership(owner_id, resource_type)")
        db.execSQL("CREATE INDEX resource_lookup ON resource_ownership(resource_id, resource_type)")
    }

    /**
     * Serializes ownership transitions across store instances in this process.
     * Callers must hold this lock across the owner check and resource mutation.
     */
    fun <T> withResourceLock(block: () -> T): T = synchronized(OWNERSHIP_LOCK) { block() }

    fun assign(resourceId: String, type: OwnedResourceType, ownerId: String) =
        withResourceLock {
            require(resourceId.isNotBlank() && ownerId.isNotBlank())
            val values = ContentValues().apply {
                put("resource_id", resourceId)
                put("resource_type", type.name)
                put("owner_id", ownerId)
                put("created_at", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict("resource_ownership", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }

    fun ownersOf(resourceId: String, type: OwnedResourceType): Set<String> =
        readableDatabase.query(
            "resource_ownership", arrayOf("owner_id"),
            "resource_id = ? AND resource_type = ?", arrayOf(resourceId, type.name),
            null, null, null
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    fun hasOwners(resourceId: String, type: OwnedResourceType): Boolean =
        readableDatabase.query(
            "resource_ownership", arrayOf("owner_id"),
            "resource_id = ? AND resource_type = ?", arrayOf(resourceId, type.name),
            null, null, null, "1"
        ).use { it.moveToFirst() }

    fun canAccess(resourceId: String, type: OwnedResourceType, userId: String, isRoot: Boolean): Boolean =
        isRoot || ownersOf(resourceId, type).contains(userId)

    /** Detach one account. Returns true when that account had an ownership row. */
    fun removeOwner(resourceId: String, type: OwnedResourceType, ownerId: String): Boolean =
        withResourceLock {
            writableDatabase.delete(
                "resource_ownership",
                "resource_id = ? AND resource_type = ? AND owner_id = ?",
                arrayOf(resourceId, type.name, ownerId)
            ) > 0
        }

    /** Remove all ownership rows, for a Root-level resource deletion. */
    fun remove(resourceId: String, type: OwnedResourceType): Boolean =
        withResourceLock {
            writableDatabase.delete(
                "resource_ownership", "resource_id = ? AND resource_type = ?",
                arrayOf(resourceId, type.name)
            ) > 0
        }

    companion object {
        private val OWNERSHIP_LOCK = Any()
    }
}
