package app.mediapilot.library

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

/**
 * Persist SAF tree access returned by ACTION_OPEN_DOCUMENT_TREE.
 * Store the returned URI in app settings only after this succeeds.
 */
object SafStorageAccess {
    fun persistTreePermission(
        resolver: ContentResolver,
        treeUri: Uri,
        grantedFlags: Int
    ): Boolean {
        val readWrite = grantedFlags and
            (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (readWrite and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0 ||
            readWrite and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0
        ) return false

        return try {
            resolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            hasWritableTreeAccess(resolver, treeUri)
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun hasWritableTreeAccess(resolver: ContentResolver, treeUri: Uri): Boolean {
        val tree = DocumentFile.fromTreeUri(resolver, treeUri) ?: return false
        return try {
            tree.exists() && tree.isDirectory && tree.canWrite()
        } catch (_: SecurityException) {
            false
        }
    }
}
