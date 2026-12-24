package app.mediapilot.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

enum class CatalogAvailability { AVAILABLE, STORAGE_OFFLINE, MISSING }

/** UNKNOWN is the safe migration default until Root explicitly classifies an item. */
enum class NsfwClassification { UNKNOWN, SAFE, NSFW }

data class LibraryCatalogItem(
    val id: String,
    val tmdbId: Int?,
    val mediaType: String,
    val title: String,
    val year: Int?,
    val relativePath: String,
    val documentUri: String,
    val volumeId: String?,
    val availability: CatalogAvailability = CatalogAvailability.AVAILABLE,
    val nsfwClassification: NsfwClassification = NsfwClassification.UNKNOWN,
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Durable index of successfully imported media. It stores SAF document URIs,
 * not filesystem paths, so removable volumes can be revalidated after reconnect.
 */
class LibraryCatalogStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                id TEXT NOT NULL PRIMARY KEY,
                tmdb_id INTEGER,
                media_type TEXT NOT NULL,
                title TEXT NOT NULL,
                year INTEGER,
                relative_path TEXT NOT NULL,
                document_uri TEXT NOT NULL,
                volume_id TEXT,
                availability TEXT NOT NULL,
                nsfw_classification TEXT NOT NULL DEFAULT 'UNKNOWN',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX library_catalog_tmdb ON $TABLE(tmdb_id, media_type)")
        db.execSQL("CREATE INDEX library_catalog_availability ON $TABLE(availability)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 1) onCreate(db)
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE $TABLE ADD COLUMN nsfw_classification TEXT NOT NULL DEFAULT 'UNKNOWN'")
        }
    }

    fun upsert(item: LibraryCatalogItem) {
        require(item.id.isNotBlank() && item.title.isNotBlank()) { "Catalog identity and title are required." }
        require(item.mediaType == "movie" || item.mediaType == "tv") { "Unsupported media type." }
        require(item.relativePath.isNotBlank() && item.documentUri.isNotBlank()) {
            "A library path and SAF document URI are required."
        }
        writableDatabase.insertWithOnConflict(
            TABLE, null, item.toValues(), SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun get(id: String): LibraryCatalogItem? =
        readableDatabase.query(TABLE, null, "id = ?", arrayOf(id), null, null, null)
            .use { if (it.moveToFirst()) it.toItem() else null }

    fun list(availability: CatalogAvailability? = null): List<LibraryCatalogItem> {
        val selection = availability?.let { "availability = ?" }
        val args = availability?.let { arrayOf(it.name) }
        return readableDatabase.query(
            TABLE, null, selection, args, null, null, "title COLLATE NOCASE ASC"
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toItem()) }
        }
    }

    fun updateNsfwClassification(id: String, classification: NsfwClassification): Boolean {
        val values = ContentValues().apply {
            put("nsfw_classification", classification.name)
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update(TABLE, values, "id = ?", arrayOf(id)) == 1
    }

    fun updateAvailability(id: String, availability: CatalogAvailability): Boolean {
        val values = ContentValues().apply {
            put("availability", availability.name)
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update(TABLE, values, "id = ?", arrayOf(id)) == 1
    }

    fun updateVolumeAvailability(volumeId: String, availability: CatalogAvailability): Int {
        val values = ContentValues().apply {
            put("availability", availability.name)
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update(TABLE, values, "volume_id = ?", arrayOf(volumeId))
    }

    private fun LibraryCatalogItem.toValues() = ContentValues().apply {
        put("id", id)
        if (tmdbId == null) putNull("tmdb_id") else put("tmdb_id", tmdbId)
        put("media_type", mediaType)
        put("title", title)
        if (year == null) putNull("year") else put("year", year)
        put("relative_path", relativePath)
        put("document_uri", documentUri)
        put("volume_id", volumeId)
        put("availability", availability.name)
        put("nsfw_classification", nsfwClassification.name)
        put("updated_at", updatedAt)
    }

    private fun Cursor.toItem() = LibraryCatalogItem(
        id = getString(getColumnIndexOrThrow("id")),
        tmdbId = getInt(getColumnIndexOrThrow("tmdb_id")).takeUnless {
            isNull(getColumnIndexOrThrow("tmdb_id"))
        },
        mediaType = getString(getColumnIndexOrThrow("media_type")),
        title = getString(getColumnIndexOrThrow("title")),
        year = getInt(getColumnIndexOrThrow("year")).takeUnless { isNull(getColumnIndexOrThrow("year")) },
        relativePath = getString(getColumnIndexOrThrow("relative_path")),
        documentUri = getString(getColumnIndexOrThrow("document_uri")),
        volumeId = getString(getColumnIndexOrThrow("volume_id")),
        availability = CatalogAvailability.valueOf(getString(getColumnIndexOrThrow("availability"))),
        nsfwClassification = runCatching { NsfwClassification.valueOf(getString(getColumnIndexOrThrow("nsfw_classification"))) }.getOrDefault(NsfwClassification.UNKNOWN),
        updatedAt = getLong(getColumnIndexOrThrow("updated_at"))
    )

    companion object {
        private const val DATABASE_NAME = "mediapilot_library_catalog.db"
        private const val DATABASE_VERSION = 2
        private const val TABLE = "library_catalog"
    }
}
