package app.mediapilot.torrent

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/** A small crash-recoverable, file-backed registry of torrents needed to reconstruct the queue. */
data class TorrentQueueEntry(
    val id: String,
    val magnetUri: String,
    val saveDirectory: String,
    val paused: Boolean = false,
    val addedAtEpochMillis: Long = System.currentTimeMillis(),
    val isNsfw: Boolean = false
)

class TorrentQueueStore(private val file: File) {
    private val lock = Any()
    private val temporaryFile get() = File(file.parentFile, file.name + ".tmp")

    fun load(): List<TorrentQueueEntry> = synchronized(lock) {
        recoverInterruptedWrite()
        if (!file.isFile) return@synchronized emptyList()
        val properties = Properties()
        FileInputStream(file).use(properties::load)
        val rawCount = properties.getProperty("count")
            ?: error("Torrent queue is missing its count; refusing to treat it as empty")
        val count = rawCount.toIntOrNull()
            ?: error("Torrent queue has an invalid count: $rawCount")
        require(count >= 0) { "Torrent queue count cannot be negative" }
        val seenIds = mutableSetOf<String>()
        (0 until count).map { index ->
            val prefix = "torrent.$index."
            val id = properties.getProperty(prefix + "id")
                ?: error("Torrent queue entry $index is missing its id")
            val magnet = properties.getProperty(prefix + "magnet")
                ?: error("Torrent queue entry $index is missing its magnet URI")
            val directory = properties.getProperty(prefix + "directory")
                ?: error("Torrent queue entry $index is missing its save directory")
            require(id.isNotBlank()) { "Torrent queue entry $index has a blank id" }
            require(magnet.startsWith("magnet:?", ignoreCase = true)) {
                "Torrent queue entry $index has an invalid magnet URI"
            }
            require(directory.isNotBlank()) { "Torrent queue entry $index has a blank save directory" }
            require(seenIds.add(id.lowercase())) {
                "Torrent queue contains duplicate torrent id: $id"
            }
            val pausedValue = properties.getProperty(prefix + "paused") ?: "false"
            require(pausedValue == "true" || pausedValue == "false") {
                "Torrent queue entry $index has an invalid paused state"
            }
            val rawAddedAt = properties.getProperty(prefix + "addedAt")
            val addedAt = if (rawAddedAt == null) 0L else rawAddedAt.toLongOrNull()
                ?: error("Torrent queue entry $index has an invalid addedAt timestamp")
            require(addedAt >= 0L) { "Torrent queue entry $index has a negative addedAt timestamp" }
            TorrentQueueEntry(
                id = id,
                magnetUri = magnet,
                saveDirectory = directory,
                paused = pausedValue.toBoolean(),
                addedAtEpochMillis = addedAt,
                isNsfw = properties.getProperty(prefix + "nsfw", "false").toBooleanStrictOrNull()
                    ?: error("Torrent queue entry $index has an invalid NSFW classification")
            )
        }
    }

    fun upsert(entry: TorrentQueueEntry) = synchronized(lock) {
        // Info-hash identity is case-insensitive. Collapse legacy mixed-case
        // records before writing so one torrent can never occupy two queue rows.
        val entries = load().associateBy { it.id.lowercase() }.toMutableMap()
        entries[entry.id.lowercase()] = entry
        write(entries.values.sortedBy { it.addedAtEpochMillis })
    }

    fun remove(id: String) = synchronized(lock) {
        val entries = load().filterNot { it.id.equals(id, ignoreCase = true) }
        write(entries)
    }

    private fun recoverInterruptedWrite() {
        val temp = temporaryFile
        if (!file.exists() && temp.isFile) {
            moveIntoPlace(temp)
        } else if (file.exists() && temp.exists()) {
            // The primary file is the last committed version; an uncommitted temp is stale.
            check(temp.delete()) { "Unable to remove stale torrent queue temp file" }
        }
    }

    private fun write(entries: List<TorrentQueueEntry>) {
        file.parentFile?.let { parent ->
            check(parent.exists() || parent.mkdirs()) { "Unable to create queue directory: $parent" }
        }
        val properties = Properties().apply {
            setProperty("count", entries.size.toString())
            entries.forEachIndexed { index, entry ->
                val prefix = "torrent.$index."
                setProperty(prefix + "id", entry.id)
                setProperty(prefix + "magnet", entry.magnetUri)
                setProperty(prefix + "directory", entry.saveDirectory)
                setProperty(prefix + "paused", entry.paused.toString())
                setProperty(prefix + "addedAt", entry.addedAtEpochMillis.toString())
                setProperty(prefix + "nsfw", entry.isNsfw.toString())
            }
        }
        val temp = temporaryFile
        FileOutputStream(temp).use { output ->
            properties.store(output, "MediaPilot torrent queue")
            output.flush()
            output.fd.sync()
        }
        moveIntoPlace(temp)
    }

    private fun moveIntoPlace(source: File) {
        try {
            Files.move(
                source.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            // Same-directory rename is the fallback on filesystems without atomic move support.
            check(source.renameTo(file)) { "Unable to commit torrent queue file" }
        }
    }
}
