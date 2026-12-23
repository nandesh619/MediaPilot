package app.mediapilot.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

enum class SafStorageState {
    AVAILABLE,
    PERMISSION_MISSING,
    OFFLINE_OR_UNREADABLE,
    NOT_A_DIRECTORY,
    READ_ONLY
}

data class SafStorageStatus(
    val treeUri: Uri,
    val state: SafStorageState,
    val canRead: Boolean,
    val canWrite: Boolean
) {
    val isAvailable: Boolean
        get() = state == SafStorageState.AVAILABLE
}

/**
 * Persist and inspect SAF tree grants. A stored URI is not proof that a removable
 * volume is currently mounted: callers must inspect it before every operation
 * and must keep pending jobs intact when the volume is unavailable.
 */
object SafStorageAccess {
    fun persistTreePermission(
        context: Context,
        treeUri: Uri,
        grantedFlags: Int
    ): Boolean {
        val resolver = context.contentResolver
        val readWrite = grantedFlags and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val hasRead = readWrite and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        val hasWrite = readWrite and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
        if (!hasRead || !hasWrite) return false

        return try {
            resolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            inspectTree(context, treeUri).isAvailable
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun inspectTree(context: Context, treeUri: Uri): SafStorageStatus {
        val resolver = context.applicationContext.contentResolver
        val persisted = resolver.persistedUriPermissions.firstOrNull {
            it.uri == treeUri
        }
        val canReadGrant = persisted?.isReadPermission == true
        val canWriteGrant = persisted?.isWritePermission == true
        if (!canReadGrant || !canWriteGrant) {
            return SafStorageStatus(
                treeUri,
                SafStorageState.PERMISSION_MISSING,
                canReadGrant,
                canWriteGrant
            )
        }

        val tree = try {
            DocumentFile.fromTreeUri(context.applicationContext, treeUri)
        } catch (_: SecurityException) {
            null
        } ?: return SafStorageStatus(
            treeUri, SafStorageState.OFFLINE_OR_UNREADABLE, canReadGrant, canWriteGrant
        )

        return try {
            when {
                !tree.exists() -> SafStorageStatus(
                    treeUri, SafStorageState.OFFLINE_OR_UNREADABLE, canReadGrant, canWriteGrant
                )
                !tree.isDirectory -> SafStorageStatus(
                    treeUri, SafStorageState.NOT_A_DIRECTORY, canReadGrant, canWriteGrant
                )
                !tree.canRead() -> SafStorageStatus(
                    treeUri, SafStorageState.OFFLINE_OR_UNREADABLE, canReadGrant, canWriteGrant
                )
                !tree.canWrite() -> SafStorageStatus(
                    treeUri, SafStorageState.READ_ONLY, canReadGrant, false
                )
                else -> SafStorageStatus(treeUri, SafStorageState.AVAILABLE, true, true)
            }
        } catch (_: SecurityException) {
            SafStorageStatus(
                treeUri, SafStorageState.OFFLINE_OR_UNREADABLE, canReadGrant, canWriteGrant
            )
        }
    }

    fun hasWritableTreeAccess(context: Context, treeUri: Uri): Boolean =
        inspectTree(context, treeUri).isAvailable
}
