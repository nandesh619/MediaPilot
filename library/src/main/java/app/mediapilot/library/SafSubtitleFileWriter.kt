package app.mediapilot.library

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.security.MessageDigest

enum class SubtitleWriteStatus { SAVED, ALREADY_EXISTS }

class SafSubtitleFileWriter(private val context: Context) {
    fun writeBesideVideo(
        treeUri: Uri,
        videoRelativePath: String,
        language: String,
        download: SubtitleDownload
    ): SubtitleWriteStatus {
        val status = SafStorageAccess.inspectTree(context, treeUri)
        check(status.isAvailable && status.canWrite) { "Subtitle library storage is unavailable or read-only." }
        val tree = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("Cannot open subtitle library tree.")
        val segments = videoRelativePath.split('/').filter { it.isNotBlank() }
        require(segments.size >= 2) { "Video path must be inside a library folder." }
        var parent = tree
        segments.dropLast(1).forEach { segment ->
            parent = parent.findFile(segment)?.takeIf { it.isDirectory }
                ?: error("Video parent folder is missing: $segment")
        }
        val videoName = segments.last()
        check(parent.findFile(videoName)?.isFile == true) { "Imported video is not present in the library." }
        val subtitlePath = MediaNamingStrategy.subtitlePath(
            videoRelativePath, language, download.format
        )
        val subtitleName = subtitlePath.substringAfterLast('/')
        if (parent.findFile(subtitleName)?.exists() == true) return SubtitleWriteStatus.ALREADY_EXISTS

        val mime = when (download.format.lowercase()) {
            "srt" -> "application/x-subrip"
            "ass", "ssa" -> "text/plain"
            "vtt" -> "text/vtt"
            "sub" -> "text/plain"
            else -> error("Unsupported subtitle format.")
        }
        val target = parent.createFile(mime, subtitleName)
            ?: error("Could not create subtitle file.")
        try {
            context.contentResolver.openOutputStream(target.uri, "w")!!.use { it.write(download.bytes) }
            val saved = context.contentResolver.openInputStream(target.uri)!!.use { it.readBytes() }
            check(saved.size == download.bytes.size && sha256(saved).contentEquals(sha256(download.bytes))) {
                "Subtitle verification failed."
            }
            return SubtitleWriteStatus.SAVED
        } catch (failure: Exception) {
            target.delete()
            throw failure
        }
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)
}
