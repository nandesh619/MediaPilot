package app.mediapilot.library

import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.nio.file.Files

/**
 * Creates durable SAF import jobs for every regular file in a completed torrent's
 * isolated download directory. The caller must release the torrent handle only
 * after this method returns successfully.
 */
class CompletedTorrentImportEnqueuer(
    private val store: CompletedImportJobStore
) {
    fun enqueue(
        torrentId: String,
        torrentName: String,
        sourceDirectory: File,
        destinationTreeUri: Uri,
        isNsfw: Boolean = false
    ): Int {
        require(torrentId.isNotBlank()) { "Torrent ID is required." }
        require(sourceDirectory.isDirectory && sourceDirectory.canRead()) {
            "Completed torrent directory is missing or unreadable."
        }
        require(destinationTreeUri.toString().isNotBlank()) { "Library destination is required." }

        val root = safeSegment(torrentName).ifBlank { torrentId }
        val canonicalRoot = sourceDirectory.canonicalFile.toPath()
        val files = sourceDirectory.walkTopDown()
            .onEnter { it == sourceDirectory || (!Files.isSymbolicLink(it.toPath()) && !it.name.startsWith(".")) }
            .filter { file ->
                file.isFile && file.canRead() && !file.name.startsWith(".") &&
                    !Files.isSymbolicLink(file.toPath()) &&
                    runCatching { file.canonicalFile.toPath().startsWith(canonicalRoot) }.getOrDefault(false)
            }
            .sortedBy { it.relativeTo(sourceDirectory).invariantSeparatorsPath }
            .toList()
        require(files.isNotEmpty()) { "Completed torrent contains no readable files." }

        var queued = 0
        files.forEach { file ->
            val relative = file.relativeTo(sourceDirectory).invariantSeparatorsPath
            val relativePath = "$root/$relative"
            val jobId = stableJobId(file)
            val job = ImportJob(
                id = jobId,
                sourcePath = file.absolutePath,
                destinationTreeUri = destinationTreeUri.toString(),
                relativePath = relativePath,
                sourceSizeBytes = file.length(),
                sourceModifiedAt = file.lastModified(),
                isNsfw = isNsfw
            )
            if (store.enqueueIfAbsent(job)) queued++
        }
        return queued
    }

    private fun safeSegment(value: String): String =
        value.map { if (it in charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|') || it.code < 32) ' ' else it }
            .joinToString("")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .take(100)

    private fun stableJobId(file: File): String {
        val identity = "${file.absolutePath}\u0000${file.length()}\u0000${file.lastModified()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/** Narrow interface keeps the enqueuer independently testable. */
fun interface CompletedImportJobStore {
    fun enqueueIfAbsent(job: ImportJob): Boolean
}
