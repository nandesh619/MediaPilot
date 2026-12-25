package app.mediapilot.server

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

data class MediaPilotAccount(
    val id: String, val username: String, val displayName: String, val role: MediaPilotRole,
    val nsfwAllowed: Boolean, val enabled: Boolean, val createdAt: Long, val updatedAt: Long
) {
    fun principal() = MediaPilotPrincipal(id, role, nsfwAllowed, enabled)
}

data class MediaPilotSession(
    val id: String, val account: MediaPilotAccount, val createdAt: Long, val expiresAt: Long
)

/**
 * Local durable account/session store. Password material and bearer tokens are
 * never stored in plaintext. Callers must enforce MediaPilotAccessPolicy.
 */
class MediaPilotAccountStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE accounts (
            id TEXT NOT NULL PRIMARY KEY,
            username TEXT NOT NULL COLLATE NOCASE UNIQUE,
            display_name TEXT NOT NULL,
            role TEXT NOT NULL,
            nsfw_allowed INTEGER NOT NULL DEFAULT 0,
            enabled INTEGER NOT NULL DEFAULT 1,
            password_algorithm TEXT NOT NULL,
            password_iterations INTEGER NOT NULL,
            password_salt TEXT NOT NULL,
            password_hash TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        )""".trimIndent())
        db.execSQL("""CREATE TABLE sessions (
            id TEXT NOT NULL PRIMARY KEY,
            account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
            token_hash TEXT NOT NULL UNIQUE,
            created_at INTEGER NOT NULL,
            expires_at INTEGER NOT NULL,
            revoked_at INTEGER
        )""".trimIndent())
        db.execSQL("CREATE INDEX sessions_account ON sessions(account_id, revoked_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // New database at v1. Future changes must use additive migrations.
    }

    fun createAccount(
        username: String, displayName: String, role: MediaPilotRole, password: CharArray,
        nsfwAllowed: Boolean = false
    ): MediaPilotAccount {
        val normalized = username.trim().lowercase()
        require(normalized.matches(Regex("[a-z0-9][a-z0-9._-]{2,31}"))) {
            "Username must be 3–32 characters using letters, numbers, dot, underscore or hyphen."
        }
        require(displayName.isNotBlank()) { "Display name is required." }
        require(role != MediaPilotRole.ROOT || !nsfwAllowed) { "Root NSFW access is implicit." }
        val effectiveNsfwAllowed = role == MediaPilotRole.NORMAL_USER && nsfwAllowed
        val digest = MediaPilotCredentialSecurity.hashPassword(password)
        val now = System.currentTimeMillis()
        val account = MediaPilotAccount(UUID.randomUUID().toString(), normalized, displayName.trim(),
            role, effectiveNsfwAllowed, true, now, now)
        val values = ContentValues().apply {
            put("id", account.id); put("username", account.username); put("display_name", account.displayName)
            put("role", account.role.name); put("nsfw_allowed", if (account.nsfwAllowed) 1 else 0)
            put("enabled", 1); put("password_algorithm", digest.algorithm)
            put("password_iterations", digest.iterations); put("password_salt", digest.salt)
            put("password_hash", digest.hash); put("created_at", now); put("updated_at", now)
        }
        writableDatabase.insertOrThrow("accounts", null, values)
        return account
    }

    /** Create the one and only initial Root account atomically. */
    @Synchronized
    fun enrollInitialRoot(username: String, displayName: String, password: CharArray): MediaPilotAccount {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val rootExists = db.rawQuery("SELECT 1 FROM accounts WHERE role = ? LIMIT 1", arrayOf(MediaPilotRole.ROOT.name))
                .use { it.moveToFirst() }
            check(!rootExists) { "Root account has already been enrolled." }
            val account = createAccount(username, displayName, MediaPilotRole.ROOT, password, nsfwAllowed = false)
            db.setTransactionSuccessful()
            return account
        } finally {
            db.endTransaction()
        }
    }

    fun hasRootAccount(): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM accounts WHERE role = ? LIMIT 1", arrayOf(MediaPilotRole.ROOT.name))
            .use { it.moveToFirst() }

    fun authenticate(username: String, password: CharArray): MediaPilotAccount? {
        val stored = readableDatabase.query("accounts", null, "username = ?",
            arrayOf(username.trim().lowercase()), null, null, null).use {
            if (it.moveToFirst()) it.toAccountAndDigest() else null
        } ?: return null
        if (!stored.first.enabled) return null
        return if (MediaPilotCredentialSecurity.verifyPassword(password, stored.second)) stored.first else null
    }

    /** The bearer token is returned once; only its SHA-256 fingerprint is persisted. */
    /** The bearer token is returned once; only its SHA-256 fingerprint is persisted. */
    @Synchronized
    fun createSession(accountId: String, lifetimeMillis: Long = DEFAULT_SESSION_LIFETIME): Pair<MediaPilotSession, String> {
        require(lifetimeMillis in 60_000L..MAX_SESSION_LIFETIME) { "Invalid session lifetime." }
        val db = writableDatabase
        db.beginTransaction()
        try {
            // Read enabled state inside the same write transaction as session creation.
            // This serializes against disable/revoke so a race cannot resurrect a session.
            val account = getAccount(accountId) ?: throw IllegalArgumentException("Account does not exist.")
            require(account.enabled) { "Disabled accounts cannot create sessions." }
            val token = MediaPilotCredentialSecurity.newSessionToken()
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            val expires = now + lifetimeMillis
            val values = ContentValues().apply {
                put("id", id); put("account_id", accountId)
                put("token_hash", MediaPilotCredentialSecurity.fingerprintSessionToken(token))
                put("created_at", now); put("expires_at", expires); putNull("revoked_at")
            }
            db.insertOrThrow("sessions", null, values)
            db.setTransactionSuccessful()
            return MediaPilotSession(id, account, now, expires) to token
        } finally {
            db.endTransaction()
        }
    }

    fun resolveSession(token: String, now: Long = System.currentTimeMillis()): MediaPilotSession? {
        if (token.isBlank()) return null
        val hash = MediaPilotCredentialSecurity.fingerprintSessionToken(token)
        return readableDatabase.rawQuery(
            """SELECT s.id AS session_id, s.created_at AS session_created_at,
                s.expires_at AS session_expires_at, a.*
                FROM sessions s JOIN accounts a ON a.id = s.account_id
                WHERE s.token_hash = ? AND s.revoked_at IS NULL AND s.expires_at > ?""".trimIndent(),
            arrayOf(hash, now.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val account = cursor.toAccount()
            if (!account.enabled) null else MediaPilotSession(
                cursor.getString(cursor.getColumnIndexOrThrow("session_id")), account,
                cursor.getLong(cursor.getColumnIndexOrThrow("session_created_at")),
                cursor.getLong(cursor.getColumnIndexOrThrow("session_expires_at")))
        }
    }

    fun revokeSession(token: String): Boolean {
        if (token.isBlank()) return false
        val values = ContentValues().apply { put("revoked_at", System.currentTimeMillis()) }
        return writableDatabase.update("sessions", values, "token_hash = ? AND revoked_at IS NULL",
            arrayOf(MediaPilotCredentialSecurity.fingerprintSessionToken(token))) == 1
    }

    /**
     * Atomically invalidates the presented bearer token and issues its replacement.
     * The old token cannot be reused after a successful rotation, including across
     * concurrent requests.
     */
    @Synchronized
    fun rotateSession(token: String, now: Long = System.currentTimeMillis()): Pair<MediaPilotSession, String>? {
        if (token.isBlank()) return null
        val db = writableDatabase
        db.beginTransaction()
        try {
            val oldHash = MediaPilotCredentialSecurity.fingerprintSessionToken(token)
            val active = db.rawQuery(
                """SELECT s.id AS session_id, s.created_at AS session_created_at,
                    s.expires_at AS session_expires_at, a.*
                    FROM sessions s JOIN accounts a ON a.id = s.account_id
                    WHERE s.token_hash = ? AND s.revoked_at IS NULL AND s.expires_at > ?""".trimIndent(),
                arrayOf(oldHash, now.toString())
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val account = cursor.toAccount()
                    if (!account.enabled) null else MediaPilotSession(
                        cursor.getString(cursor.getColumnIndexOrThrow("session_id")),
                        account,
                        cursor.getLong(cursor.getColumnIndexOrThrow("session_created_at")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("session_expires_at"))
                    )
                } else null
            } ?: return null

            val revoked = db.update(
                "sessions",
                ContentValues().apply { put("revoked_at", now) },
                "id = ? AND revoked_at IS NULL",
                arrayOf(active.id)
            )
            if (revoked != 1) return null

            val replacementToken = MediaPilotCredentialSecurity.newSessionToken()
            val replacement = MediaPilotSession(
                id = UUID.randomUUID().toString(),
                account = active.account,
                createdAt = now,
                expiresAt = now + DEFAULT_SESSION_LIFETIME
            )
            db.insertOrThrow("sessions", null, ContentValues().apply {
                put("id", replacement.id)
                put("account_id", active.account.id)
                put("token_hash", MediaPilotCredentialSecurity.fingerprintSessionToken(replacementToken))
                put("created_at", replacement.createdAt)
                put("expires_at", replacement.expiresAt)
                putNull("revoked_at")
            })
            db.setTransactionSuccessful()
            return replacement to replacementToken
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun updateAccountAccess(accountId: String, enabled: Boolean, nsfwAllowed: Boolean): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val account = getAccount(accountId) ?: return false
            if (account.role == MediaPilotRole.ROOT && !enabled) {
                val activeRoots = db.rawQuery(
                    "SELECT COUNT(*) FROM accounts WHERE role = ? AND enabled = 1",
                    arrayOf(MediaPilotRole.ROOT.name)
                ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                check(activeRoots > 1) { "Cannot disable the last active Root account." }
            }
            val values = ContentValues().apply {
                put("enabled", if (enabled) 1 else 0)
                put("nsfw_allowed", if (account.role == MediaPilotRole.NORMAL_USER && nsfwAllowed) 1 else 0)
                put("updated_at", System.currentTimeMillis())
            }
            val changed = db.update("accounts", values, "id = ?", arrayOf(accountId)) == 1
            if (changed && !enabled) revokeAllSessions(accountId)
            db.setTransactionSuccessful()
            return changed
        } finally {
            db.endTransaction()
        }
    }

    /** Permanently delete a non-Root account and revoke its sessions atomically. */
    @Synchronized
    fun deleteUserAccount(accountId: String): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val account = getAccount(accountId) ?: return false
            require(account.role != MediaPilotRole.ROOT) { "Root accounts cannot be deleted here." }
            db.delete("sessions", "account_id = ?", arrayOf(accountId))
            val deleted = db.delete("accounts", "id = ? AND role != ?", arrayOf(accountId, MediaPilotRole.ROOT.name)) == 1
            db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    fun getAccount(id: String): MediaPilotAccount? =
        readableDatabase.query("accounts", null, "id = ?", arrayOf(id), null, null, null)
            .use { if (it.moveToFirst()) it.toAccount() else null }

    fun listAccounts(): List<MediaPilotAccount> =
        readableDatabase.query("accounts", null, null, null, null, null, "created_at ASC")
            .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.toAccount()) } }

    private fun revokeAllSessions(accountId: String) {
        val values = ContentValues().apply { put("revoked_at", System.currentTimeMillis()) }
        writableDatabase.update("sessions", values, "account_id = ? AND revoked_at IS NULL", arrayOf(accountId))
    }

    private data class AccountAndDigest(val first: MediaPilotAccount, val second: MediaPilotCredentialSecurity.PasswordDigest)

    private fun Cursor.toAccountAndDigest() = AccountAndDigest(toAccount(),
        MediaPilotCredentialSecurity.PasswordDigest(
            getString(getColumnIndexOrThrow("password_algorithm")),
            getInt(getColumnIndexOrThrow("password_iterations")),
            getString(getColumnIndexOrThrow("password_salt")),
            getString(getColumnIndexOrThrow("password_hash"))))

    private fun Cursor.toAccount() = MediaPilotAccount(
        id = getString(getColumnIndexOrThrow("id")),
        username = getString(getColumnIndexOrThrow("username")),
        displayName = getString(getColumnIndexOrThrow("display_name")),
        role = MediaPilotRole.parse(getString(getColumnIndexOrThrow("role")))
            ?: throw IllegalStateException("Unknown stored role; access denied."),
        nsfwAllowed = getInt(getColumnIndexOrThrow("nsfw_allowed")) == 1,
        enabled = getInt(getColumnIndexOrThrow("enabled")) == 1,
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        updatedAt = getLong(getColumnIndexOrThrow("updated_at"))
    )

    companion object {
        private const val DATABASE_NAME = "mediapilot_accounts.db"
        private const val DATABASE_VERSION = 1
        const val DEFAULT_SESSION_LIFETIME = 30L * 24 * 60 * 60 * 1000
        const val MAX_SESSION_LIFETIME = 90L * 24 * 60 * 60 * 1000
    }
}
