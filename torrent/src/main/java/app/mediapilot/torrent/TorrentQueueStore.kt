package app.mediapilot.torrent

import java.io.File
import java.util.Properties

/** A small atomic, file-backed registry of torrents needed to reconstruct the queue. */
data class TorrentQueueEntry(
    val id: String,
    val magnetUri: String,
    val saveDirectory: String,
    val paused: Boolean = false,
    val addedAtEpochMillis: Long = System.currentTimeMillis(),
    /** Optional SAF tree URI for removable or user-selected storage. */
    val storageTreeUri: String? = null,
    /** Optional validated libtorrent resume blob, Base64 encoded. */
    val resumeDataBase64: String? = null
)

class TorrentQueueStore(private val file: File) {
    private val lock = Any()

    fun load(): List<TorrentQueueEntry> = synchronized(lock) {
        if (!file.isFile) return@synchronized emptyList()
        val properties = Properties()
        file.inputStream().use(properties::load)
        val count = properties.getProperty("count")?.toIntOrNull()?.coerceIn(0, 10000) ?: 0
        (0 until count).mapNotNull { index ->
            val prefix = "torrent.$index."
            val id = properties.getProperty(prefix + "id") ?: return@mapNotNull null
            val magnet = properties.getProperty(prefix + "magnet") ?: return@mapNotNull null
            val directory = properties.getProperty(prefix + "directory") ?: return@mapNotNull null
            if (id.isBlank() || !magnet.startsWith("magnet:?", true) || directory.isBlank()) {
                return@mapNotNull null
            }
            TorrentQueueEntry(
                id = id,
                magnetUri = magnet,
                saveDirectory = directory,
                paused = properties.getProperty(prefix + "paused").toBoolean(),
                addedAtEpochMillis = properties.getProperty(prefix + "addedAt")?.toLongOrNull()
                    ?: 0L,
                storageTreeUri = properties.getProperty(prefix + "storageTreeUri")?.takeIf { it.isNotBlank() },
                resumeDataBase64 = properties.getProperty(prefix + "resumeData")?.takeIf { it.isNotBlank() }
            )
        }
    }

    fun upsert(entry: TorrentQueueEntry) = synchronized(lock) {
        val entries = load().associateBy { it.id.lowercase() }.toMutableMap()
        entries[entry.id.lowercase()] = entry
        write(entries.values.sortedBy { it.addedAtEpochMillis })
    }

    fun remove(id: String) = synchronized(lock) {
        val entries = load().filterNot { it.id.equals(id, ignoreCase = true) }
        write(entries)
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
                entry.storageTreeUri?.let { setProperty(prefix + "storageTreeUri", it) }
                entry.resumeDataBase64?.let { setProperty(prefix + "resumeData", it) }
            }
        }
        val temporary = File(file.parentFile, file.name + ".tmp")
        temporary.outputStream().use { properties.store(it, "MediaPilot torrent queue") }
        if (file.exists() && !file.delete()) {
            temporary.delete()
            error("Unable to replace torrent queue file")
        }
        if (!temporary.renameTo(file)) {
            temporary.delete()
            error("Unable to commit torrent queue file")
        }
    }
}
