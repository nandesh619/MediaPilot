package app.mediapilot.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Small durable import-job journal. SQLite transactions protect state changes
 * across process death; this store deliberately does not perform file I/O.
 */
class ImportJobStore(context: Context) : ImportJobRepository, CompletedImportJobStore,
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                id TEXT NOT NULL PRIMARY KEY,
                source_path TEXT NOT NULL,
                destination_tree_uri TEXT NOT NULL,
                relative_path TEXT NOT NULL,
                state TEXT NOT NULL,
                source_size_bytes INTEGER NOT NULL,
                source_modified_at INTEGER NOT NULL,
                source_volume_id TEXT,
                destination_volume_id TEXT,
                destination_uri TEXT,
                attempt_count INTEGER NOT NULL DEFAULT 0,
                retry_after_at INTEGER NOT NULL DEFAULT 0,
                last_error TEXT,
                metadata_json TEXT,
                is_nsfw INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX import_jobs_state_updated ON $TABLE(state, updated_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 1) {
            onCreate(db)
        } else {
            if (oldVersion < 2) db.execSQL("ALTER TABLE $TABLE ADD COLUMN metadata_json TEXT")
            if (oldVersion < 3) db.execSQL("ALTER TABLE $TABLE ADD COLUMN is_nsfw INTEGER NOT NULL DEFAULT 0")
            if (oldVersion < 4) db.execSQL("ALTER TABLE $TABLE ADD COLUMN retry_after_at INTEGER NOT NULL DEFAULT 0")
        }
    }

    fun enqueue(job: ImportJob): ImportJob {
        require(job.sourcePath.isNotBlank()) { "Source path is required." }
        require(job.destinationTreeUri.isNotBlank()) { "Destination tree URI is required." }
        require(job.relativePath.isNotBlank()) { "Destination relative path is required." }
        require(job.state == ImportJobState.QUEUED) { "New import jobs must start queued." }
        writableDatabase.insertOrThrow(TABLE, null, job.toValues())
        return job
    }

    /**
     * Idempotent enqueue for completed torrent scans. A repeated service poll or
     * process restart must not create duplicate jobs for the same stable file ID.
     */
    override fun enqueueIfAbsent(job: ImportJob): Boolean {
        require(job.sourcePath.isNotBlank()) { "Source path is required." }
        require(job.destinationTreeUri.isNotBlank()) { "Destination tree URI is required." }
        require(job.relativePath.isNotBlank()) { "Destination relative path is required." }
        require(job.state == ImportJobState.QUEUED) { "New import jobs must start queued." }
        return writableDatabase.insertWithOnConflict(
            TABLE, null, job.toValues(), SQLiteDatabase.CONFLICT_IGNORE
        ) != -1L
    }

    fun listQueuedJobs(): List<ImportJob> =
        readableDatabase.query(TABLE, null, "state = ?", arrayOf(ImportJobState.QUEUED.name),
            null, null, "created_at ASC").use { it.toImportJobs() }

    fun listCompletedJobs(): List<ImportJob> =
        readableDatabase.query(TABLE, null, "state = ?", arrayOf(ImportJobState.COMPLETED.name),
            null, null, "updated_at ASC").use { it.toImportJobs() }

    /** Queued and completed jobs whose TMDB identity has not yet been resolved. */
    fun listJobsNeedingMetadata(): List<ImportJob> =
        readableDatabase.query(
            TABLE, null,
            "metadata_json IS NULL AND state IN (?, ?, ?, ?)",
            arrayOf(
                ImportJobState.QUEUED.name,
                ImportJobState.RETRY_PENDING.name,
                ImportJobState.NEEDS_STORAGE.name,
                ImportJobState.COMPLETED.name
            ),
            null, null, "created_at ASC"
        ).use { it.toImportJobs() }

    /** Persist identification/review state in the same durable journal as the file move. */
    fun updateMetadataJson(id: String, metadataJson: String): Boolean {
        require(metadataJson.isNotBlank()) { "Metadata JSON is required." }
        val values = ContentValues().apply {
            put("metadata_json", metadataJson)
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update(TABLE, values, "id = ?", arrayOf(id)) == 1
    }

    fun updateQueuedRelativePath(id: String, relativePath: String): Boolean {
        require(relativePath.isNotBlank()) { "Planned destination path is required." }
        val values = ContentValues().apply {
            put("relative_path", relativePath)
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update(
            TABLE, values, "id = ? AND state IN (?, ?, ?)",
            arrayOf(
                id,
                ImportJobState.QUEUED.name,
                ImportJobState.RETRY_PENDING.name,
                ImportJobState.NEEDS_STORAGE.name
            )
        ) == 1
    }

    override fun get(id: String): ImportJob? =
        readableDatabase.query(TABLE, null, "id = ?", arrayOf(id), null, null, null)
            .use { cursor -> if (cursor.moveToFirst()) cursor.toImportJob() else null }

    override fun listRecoverable(): List<ImportJob> {
        val states = arrayOf(
            ImportJobState.QUEUED.name,
            ImportJobState.RETRY_PENDING.name,
            ImportJobState.NEEDS_STORAGE.name,
            ImportJobState.NEEDS_REVIEW.name
        )
        val placeholders = states.joinToString(",") { "?" }
        return readableDatabase.query(
            TABLE, null, "(state IN ($placeholders) AND (state != ? OR retry_after_at <= ?))", states + arrayOf(ImportJobState.RETRY_PENDING.name, System.currentTimeMillis().toString()), null, null, "updated_at ASC"
        ).use { cursor -> cursor.toImportJobs() }
    }

    /**
     * Compare-and-set transition: a stale worker cannot overwrite a newer state.
     * Returns false when the job is missing or its current state differs.
     */
    override fun transition(
        id: String,
        expected: ImportJobState,
        next: ImportJobState,
        lastError: String?,
        destinationUri: String?
    ): Boolean {
        require(ImportJobStateMachine.canTransition(expected, next)) {
            "Invalid import transition: $expected -> $next"
        }
        val values = ContentValues().apply {
            put("state", next.name)
            if (next != ImportJobState.RETRY_PENDING) put("retry_after_at", 0L)
            put("updated_at", System.currentTimeMillis())
            put("last_error", lastError)
            if (destinationUri != null) put("destination_uri", destinationUri)
        }
        return writableDatabase.update(
            TABLE, values, "id = ? AND state = ?", arrayOf(id, expected.name)
        ) == 1
    }

    /**
     * Called at startup. In-flight jobs return to RETRY_PENDING so the mover can
     * reconcile a verified temp/final copy by digest. If source cleanup already
     * completed before the crash, the retry detects the missing source and moves
     * the job to NEEDS_REVIEW. This classification never touches source files.
     */
    fun recoverInterruptedJobs(): Int {
        val db = writableDatabase
        var recovered = 0
        db.beginTransaction()
        try {
            val active = listOf(
                ImportJobState.COPYING,
                ImportJobState.VERIFYING,
                ImportJobState.FINALIZING
            )
            active.forEach { state ->
                val values = ContentValues().apply {
                    put("state", ImportJobState.RETRY_PENDING.name)
                    put("last_error", "Import interrupted; retry will reconcile any existing destination by SHA-256.")
                    put("updated_at", System.currentTimeMillis())
                }
                recovered += db.update(TABLE, values, "state = ?", arrayOf(state.name))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return recovered
    }

    override fun incrementAttemptAndRetry(id: String, expected: ImportJobState, lastError: String?): Boolean {
        require(ImportJobStateMachine.canTransition(expected, ImportJobState.RETRY_PENDING))
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = db.query(TABLE, arrayOf("attempt_count"), "id = ? AND state = ?",
                arrayOf(id, expected.name), null, null, null).use {
                if (it.moveToFirst()) it.getInt(0) else return false
            }
            val nextAttempt = current + 1
            val nextState = if (nextAttempt >= MAX_AUTOMATIC_ATTEMPTS) {
                ImportJobState.NEEDS_REVIEW
            } else {
                ImportJobState.RETRY_PENDING
            }
            val values = ContentValues().apply {
                put("state", nextState.name)
                put("attempt_count", nextAttempt)
                val delayMs = (30_000L * (1L shl (nextAttempt - 1).coerceIn(0, 6))).coerceAtMost(30 * 60_000L)
                put("retry_after_at", if (nextState == ImportJobState.RETRY_PENDING) System.currentTimeMillis() + delayMs else 0L)
                put("last_error", lastError ?: "Import attempt $nextAttempt failed.")
                put("updated_at", System.currentTimeMillis())
            }
            val changed = db.update(TABLE, values, "id = ? AND state = ?", arrayOf(id, expected.name)) == 1
            if (changed) db.setTransactionSuccessful()
            return changed
        } finally {
            db.endTransaction()
        }
    }

    private fun ImportJob.toValues() = ContentValues().apply {
        put("id", id)
        put("source_path", sourcePath)
        put("destination_tree_uri", destinationTreeUri)
        put("relative_path", relativePath)
        put("state", state.name)
        put("source_size_bytes", sourceSizeBytes)
        put("source_modified_at", sourceModifiedAt)
        put("source_volume_id", sourceVolumeId)
        put("destination_volume_id", destinationVolumeId)
        put("destination_uri", destinationUri)
        put("attempt_count", attemptCount)
        put("retry_after_at", retryAfterAt)
        put("last_error", lastError)
        put("metadata_json", metadataJson)
        put("is_nsfw", if (isNsfw) 1 else 0)
        put("created_at", createdAt)
        put("updated_at", updatedAt)
    }

    private fun Cursor.toImportJobs(): List<ImportJob> = buildList {
        while (moveToNext()) add(toImportJob())
    }

    private fun Cursor.toImportJob() = ImportJob(
        id = getString(getColumnIndexOrThrow("id")),
        sourcePath = getString(getColumnIndexOrThrow("source_path")),
        destinationTreeUri = getString(getColumnIndexOrThrow("destination_tree_uri")),
        relativePath = getString(getColumnIndexOrThrow("relative_path")),
        state = ImportJobState.valueOf(getString(getColumnIndexOrThrow("state"))),
        sourceSizeBytes = getLong(getColumnIndexOrThrow("source_size_bytes")),
        sourceModifiedAt = getLong(getColumnIndexOrThrow("source_modified_at")),
        sourceVolumeId = getStringOrNull("source_volume_id"),
        destinationVolumeId = getStringOrNull("destination_volume_id"),
        destinationUri = getStringOrNull("destination_uri"),
        attemptCount = getInt(getColumnIndexOrThrow("attempt_count")),
        retryAfterAt = getLong(getColumnIndexOrThrow("retry_after_at")),
        lastError = getStringOrNull("last_error"),
        metadataJson = getStringOrNull("metadata_json"),
        isNsfw = getInt(getColumnIndexOrThrow("is_nsfw")) != 0,
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        updatedAt = getLong(getColumnIndexOrThrow("updated_at"))
    )

    private fun Cursor.getStringOrNull(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    companion object {
        private const val MAX_AUTOMATIC_ATTEMPTS = 5
        private const val DATABASE_NAME = "mediapilot_import_jobs.db"
        private const val DATABASE_VERSION = 4
        private const val TABLE = "import_jobs"
    }
}
