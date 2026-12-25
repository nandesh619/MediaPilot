package app.mediapilot.library

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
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

data class SafMoveResult(val status: SafMoveStatus, val destinationUri: Uri? = null, val detail: String)

/**
 * Imports a completed torrent file into a SAF tree. Existing final/temp files are
 * reconciled by SHA-256; no existing destination is overwritten.
 */
class SafMediaFileMover(private val context: Context) : ImportFileMover {
    private val resolver = context.contentResolver

    override suspend fun moveVerified(sourceFile: File, destinationTreeUri: Uri, relativePath: String): SafMoveResult =
        withContext(Dispatchers.IO) {
            val segments = validateRelativePath(relativePath)
                ?: return@withContext SafMoveResult(SafMoveStatus.COPY_FAILED, detail = "Destination path is invalid.")
            if (!sourceFile.exists() || !sourceFile.isFile || !sourceFile.canRead()) {
                return@withContext SafMoveResult(SafMoveStatus.SOURCE_MISSING, detail = "Source is missing or unreadable.")
            }
            val sourceLength = sourceFile.length()
            val sourceModifiedAt = sourceFile.lastModified()
            val sourceDigest = try { digestFile(sourceFile) } catch (error: Exception) {
                return@withContext SafMoveResult(SafMoveStatus.COPY_FAILED, detail = error.message ?: "Could not read source.")
            }
            // The initial digest is authoritative; subsequent checks use the file snapshot.
            // This avoids rereading multi-gigabyte sources several extra times during one move.
            val sourceStillMatches = {
                sourceSnapshotUnchanged(sourceFile, sourceLength, sourceModifiedAt)
            }

            val root = try { DocumentFile.fromTreeUri(context, destinationTreeUri) } catch (_: RuntimeException) { null }
                ?: return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Selected storage folder is unavailable.")
            val rootWritable = try { root.exists() && root.isDirectory && root.canWrite() } catch (_: RuntimeException) { false }
            if (!rootWritable) return@withContext SafMoveResult(
                SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Selected storage folder is offline or not writable."
            )

            var parent = root
            for (segment in segments.dropLast(1)) {
                val existing = try { parent.findFile(segment) } catch (_: RuntimeException) {
                    return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Could not inspect destination folder.")
                }
                parent = when {
                    existing == null -> try { parent.createDirectory(segment) } catch (_: RuntimeException) { null }
                    existing.isDirectory -> existing
                    else -> return@withContext SafMoveResult(SafMoveStatus.DESTINATION_EXISTS, detail = "A file blocks destination folder '$segment'.")
                } ?: return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Could not access or create destination folder '$segment'.")
            }

            val fileName = segments.last()
            val tempName = ".$fileName.mediapilot-part"
            val existingDestination = try { parent.findFile(fileName) } catch (_: RuntimeException) {
                return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Could not inspect final destination.")
            }
            // Crash after rename but before journal commit: accept only byte-identical final content.
            if (existingDestination != null) {
                if (!existingDestination.isFile) return@withContext SafMoveResult(
                    SafMoveStatus.DESTINATION_EXISTS, existingDestination.uri, "A non-file item occupies the destination; source was retained."
                )
                val matches = runCatching { MessageDigest.isEqual(sourceDigest, digestUri(existingDestination.uri)) }.getOrDefault(false)
                if (!matches) return@withContext SafMoveResult(
                    SafMoveStatus.DESTINATION_EXISTS, existingDestination.uri, "Destination has different content; source was retained."
                )
                if (!sourceStillMatches()) return@withContext SafMoveResult(
                    SafMoveStatus.VERIFICATION_FAILED, existingDestination.uri, "Source changed during reconciliation; both copies were retained."
                )
                if (!sourceFile.delete()) return@withContext SafMoveResult(
                    SafMoveStatus.SOURCE_DELETE_FAILED, existingDestination.uri, "Matching destination is verified, but source cleanup failed."
                )
                return@withContext SafMoveResult(SafMoveStatus.MOVED, existingDestination.uri, "Existing destination matched source SHA-256; import reconciled.")
            }

            var temp = try { parent.findFile(tempName) } catch (_: RuntimeException) {
                return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Could not inspect temporary destination.")
            }
            // Reuse a complete interrupted copy; remove a partial temp and recopy from source.
            if (temp != null) {
                val existingTemp = temp!!
                val complete = existingTemp.isFile && runCatching {
                    MessageDigest.isEqual(sourceDigest, digestUri(existingTemp.uri))
                }.getOrDefault(false)
                if (!complete) {
                    val removed = runCatching { existingTemp.delete() }.getOrDefault(false)
                    if (!removed) return@withContext SafMoveResult(
                        SafMoveStatus.FINALIZE_FAILED, existingTemp.uri, "Incomplete temporary copy could not be removed; source was retained."
                    )
                    temp = null
                }
            }
            if (temp == null) {
                if (!sourceStillMatches()) return@withContext SafMoveResult(
                    SafMoveStatus.VERIFICATION_FAILED, detail = "Source changed before copy; source was retained."
                )
                temp = try { parent.createFile("application/octet-stream", tempName) } catch (_: RuntimeException) { null }
                    ?: return@withContext SafMoveResult(SafMoveStatus.DESTINATION_UNAVAILABLE, detail = "Could not create temporary destination file.")
                try {
                    FileInputStream(sourceFile).use { input ->
                        if (!sourceStillMatches()) throw IllegalStateException("Source changed before copy started.")
                        resolver.openOutputStream(temp!!.uri, "w")?.use { output ->
                            input.copyTo(output, 64 * 1024)
                            output.flush()
                        } ?: throw FileNotFoundException("Cannot open destination for writing.")
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) { runCatching { temp?.delete() }; throw error }
                    val failedTemp = temp
                    val removed = runCatching { failedTemp?.delete() == true }.getOrDefault(false)
                    return@withContext SafMoveResult(
                        SafMoveStatus.COPY_FAILED, if (removed) null else failedTemp?.uri,
                        (error.message ?: "Copy failed; source was retained.") + if (removed) "" else " Temporary data could not be removed."
                    )
                }
            }

            val workingTemp = temp ?: return@withContext SafMoveResult(
                SafMoveStatus.FINALIZE_FAILED, detail = "Temporary destination could not be established; source was retained."
            )
            val copiedDigest = try { digestUri(workingTemp.uri) } catch (error: Exception) {
                return@withContext SafMoveResult(SafMoveStatus.VERIFICATION_FAILED, workingTemp.uri, error.message ?: "Temporary copy could not be read.")
            }
            if (!MessageDigest.isEqual(sourceDigest, copiedDigest) || !sourceStillMatches()) {
                val removed = runCatching { workingTemp.delete() }.getOrDefault(false)
                return@withContext SafMoveResult(
                    SafMoveStatus.VERIFICATION_FAILED, if (removed) null else workingTemp.uri,
                    "Temporary copy or source verification failed; source was retained."
                )
            }
            val destinationAppeared = try { parent.findFile(fileName) != null } catch (_: RuntimeException) { true }
            if (destinationAppeared || !runCatching { workingTemp.renameTo(fileName) }.getOrDefault(false)) {
                return@withContext SafMoveResult(SafMoveStatus.FINALIZE_FAILED, workingTemp.uri, "Verified temporary copy remains; source was retained.")
            }
            val finalFile = try { parent.findFile(fileName) } catch (_: RuntimeException) { null }
            if (finalFile == null || !finalFile.isFile) return@withContext SafMoveResult(
                SafMoveStatus.FINALIZE_FAILED, workingTemp.uri, "Final destination could not be confirmed; source was retained."
            )
            val finalDigest = try { digestUri(finalFile.uri) } catch (error: Exception) {
                return@withContext SafMoveResult(SafMoveStatus.VERIFICATION_FAILED, finalFile.uri, error.message ?: "Final destination could not be re-read.")
            }
            if (!MessageDigest.isEqual(sourceDigest, finalDigest) || !sourceStillMatches()) {
                return@withContext SafMoveResult(SafMoveStatus.VERIFICATION_FAILED, finalFile.uri, "Final destination or source changed; source was retained.")
            }
            if (!sourceFile.delete()) return@withContext SafMoveResult(
                SafMoveStatus.SOURCE_DELETE_FAILED, finalFile.uri, "Destination is verified, but source deletion failed."
            )
            SafMoveResult(SafMoveStatus.MOVED, finalFile.uri, "Destination verified and source removed.")
        }

    companion object {
        internal fun validateRelativePath(relativePath: String): List<String>? {
            if (relativePath.isBlank() || relativePath.startsWith('/') || relativePath.endsWith('/')) return null
            val segments = relativePath.split('/')
            if (segments.any { segment ->
                    segment.isBlank() || segment == "." || segment == ".." ||
                        segment.contains('\\') || segment.contains('\u0000')
                }) return null
            return segments
        }
    }

    private fun sourceSnapshotUnchanged(file: File, length: Long, modifiedAt: Long): Boolean =
        file.exists() && file.isFile && file.length() == length && file.lastModified() == modifiedAt

    private fun digestFile(file: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; md.update(buffer, 0, count) }
        }
        return md.digest()
    }

    private fun digestUri(uri: Uri): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; md.update(buffer, 0, count) }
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
