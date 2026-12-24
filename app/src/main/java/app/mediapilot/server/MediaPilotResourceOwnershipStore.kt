package app.mediapilot.server

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

enum class OwnedResourceType { DOWNLOAD, WANTED }

class MediaPilotResourceOwnershipStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "mediapilot_resource_ownership.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE resource_ownership (resource_id TEXT NOT NULL, resource_type TEXT NOT NULL, owner_id TEXT NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY(resource_id, resource_type))")
        db.execSQL("CREATE INDEX resource_owner_lookup ON resource_ownership(owner_id, resource_type)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
    @Synchronized fun assign(resourceId: String, type: OwnedResourceType, ownerId: String) {
        require(resourceId.isNotBlank() && ownerId.isNotBlank())
        val values = ContentValues().apply {
            put("resource_id", resourceId); put("resource_type", type.name)
            put("owner_id", ownerId); put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("resource_ownership", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun ownerOf(resourceId: String, type: OwnedResourceType): String? =
        readableDatabase.query("resource_ownership", arrayOf("owner_id"), "resource_id = ? AND resource_type = ?", arrayOf(resourceId, type.name), null, null, null)
            .use { if (it.moveToFirst()) it.getString(0) else null }
    fun canAccess(resourceId: String, type: OwnedResourceType, userId: String, isRoot: Boolean): Boolean =
        isRoot || ownerOf(resourceId, type) == userId
    fun remove(resourceId: String, type: OwnedResourceType): Boolean =
        writableDatabase.delete("resource_ownership", "resource_id = ? AND resource_type = ?", arrayOf(resourceId, type.name)) > 0
}
