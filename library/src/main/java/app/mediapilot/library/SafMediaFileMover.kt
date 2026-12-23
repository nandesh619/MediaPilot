package app.mediapilot.library

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.security.MessageDigest

enum class SafMoveStatus {
    MOVED, SOURCE_MISSING, DESTINATION_UNAVAILABLE, DESTINATION_EXISTS,
    COPY_FAILED, VERIFICATION_FAILED, FINALIZE_FAILED, SOURCE_DELETE_FAILED
}

data class SafMoveResult(
    val status: SafMoveStatus,
    val destinationUri: Uri? = null,
    val detail: String
)

/**
 * Imports a completed torrent file into a user-selected SAF tree.
 * Caller must verify torrent completion and stop/release its handle first.
 * The source is deleted only after destination SHA-256 verification and finalization.
 */
class SafMediaFileMover(context: Context) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    suspend fun moveVerified(
        sourceFile: File,
        destinationTreeUri: Uri,
        relativePath: String
    ): SafMoveResult = withContext(Dispatchers.IO) {
        val segments = relativePath.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." || it.contains('\\') }) {
            return@withContext SafMoveResult(SafMoveStatus.COPY_FAILED, detail = "Destination path is invalid.")
        }
        if (!sourceFile.exists() || !sourceFile.isFile || !sourceFile.canRead()) {
            return@withContext SafMoveResult(SafMoveStatus.SOURCE_MISSING, detail = "Source is missing or unreadable.")
        }

        val root = DocumentFile.fromTreeUri(appContext, destinationTreeUri)
            ?: return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Selected storage folder is unavailable.")
        if (!root.exists() || !root.isDirectory || !root.canWrite()) {
            return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Selected storage folder is offline or not writable.")
        }

        var parent = root
        for (segment in segments.dropLast(1)) {
            val existing = parent.findFile(segment)
            parent = when {
                existing == null -> parent.createDirectory(segment)
                existing.isDirectory -> existing
                else -> return@withContext SafMoveResult(
                    SafMoveStatus.DESTINATION_EXISTS, detail = "A file blocks destination folder '$segment'."
                )
            } ?: return@withContext SafMoveResult(
                SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Could not create destination folder '$segment'."
            )
        }

        val fileName = segments.last()
        if (parent.findFile(fileName) != null) {
            return@withContext SafMoveResult(
                SafMoveStatus.DESTINATION_EXISTS, detail = "Destination already contains '$fileName'; nothing was overwritten."
            )
        }
        val tempName = ".$fileName.mediapilot-part"
        if (parent.findFile(tempName) != null) {
            return@withContext SafMoveResult(
                SafMoveStatus.DESTINATION_EXISTS, detail = "A previous partial copy exists; source was retained for recovery."
            )
        }
        val temp = parent.createFile(mimeType(fileName), tempName)
            ?: return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Could not create temporary destination file.")

        val sourceDigest: ByteArray
        val copiedDigest: ByteArray
        try {
            sourceDigest = digestFile(sourceFile)
            FileInputStream(sourceFile).use { input ->
                resolver.openOutputStream(temp.uri, "w")?.use { output ->
                    input.copyTo(output, 64 * 1024)
                    output.flush()
                } ?: throw FileNotFoundException("Cannot open destination for writing.")
            }
            copiedDigest = digestUri(temp.uri)
            val sourceAfterCopy = digestFile(sourceFile)
            if (!MessageDigest.isEqual(sourceDigest, sourceAfterCopy)) {
                throw IllegalStateException("Source changed during copy; source was retained.")
            }
        } catch (error: Exception) {
            temp.delete()
            return@withContext SafMoveResult(
                SafMoveStatus.COPY_FAILED, detail = error.message ?: "Copy failed; source was retained."
            )
        }

        if (!MessageDigest.isEqual(sourceDigest, copiedDigest)) {
            temp.delete()
            return@withContext SafMoveResult(
                SafMoveStatus.VERIFICATION_FAILED, detail = "SHA-256 verification failed; source was retained."
            )
        }

        if (parent.findFile(fileName) != null || !temp.renameTo(fileName)) {
            return@withContext SafMoveResult(
                SafMoveStatus.FINALIZE_FAILED, destinationUri = temp.uri,
                detail = "Verified temporary copy remains; source was retained."
            )
        }
        val finalFile = parent.findFile(fileName)
        if (finalFile == null || !finalFile.isFile) {
            return@withContext SafMoveResult(
                SafMoveStatus.FINALIZE_FAILED, destinationUri = temp.uri,
                detail = "Final destination could not be confirmed; source was retained."
            )
        }
        val finalDigest = try {
            digestUri(finalFile.uri)
        } catch (error: Exception) {
            return@withContext SafMoveResult(
                SafMoveStatus.VERIFICATION_FAILED, destinationUri = finalFile.uri,
                detail = error.message ?: "Final destination could not be re-read; source was retained."
            )
        }
        if (!MessageDigest.isEqual(sourceDigest, finalDigest)) {
            return@withContext SafMoveResult(
                SafMoveStatus.VERIFICATION_FAILED, destinationUri = finalFile.uri,
                detail = "Final destination changed after rename; source was retained."
            )
        }
        if (!sourceFile.delete()) {
            return@withContext SafMoveResult(
                SafMoveStatus.SOURCE_DELETE_FAILED, destinationUri = finalFile.uri,
                detail = "Destination is verified, but source deletion failed. Review the duplicate source."
            )
        }
        SafMoveResult(SafMoveStatus.MOVED, finalFile.uri, "Destination verified and source removed.")
    }

    private fun digestFile(file: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                md.update(buffer, 0, count)
            }
        }
        return md.digest()
    }

    private fun digestUri(uri: Uri): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                md.update(buffer, 0, count)
            }
        } ?: throw FileNotFoundException("Cannot read destination copy.")
        return md.digest()
    }

    private fun mimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mkv" -> "video/x-matroska"
        "mp4", "m4v" -> "video/mp4"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts" -> "video/mp2t"
        "webm" -> "video/webm"
        else -> "application/octet-stream"
    }
}
