package app.mediapilot.torrent

import java.io.File

/**
 * Keeps durable queue intent ahead of native torrent activation.
 *
 * All callbacks are invoked by the caller while holding the engine's session
 * mutex. Activation failure deliberately leaves the committed queue row intact.
 */
internal class TorrentQueueRegistration(
    private val canonicalId: (String) -> String,
    private val load: () -> List<TorrentQueueEntry>,
    private val upsert: (TorrentQueueEntry) -> Unit,
    private val remove: (String) -> Unit,
    private val isActive: (String) -> Boolean,
    private val activate: (TorrentQueueEntry) -> Unit
) {
    fun register(magnetUri: String, saveDirectory: File, isNsfw: Boolean = false): String {
        val id = canonicalId(magnetUri)
        val existing = load().firstOrNull { entry ->
            runCatching { canonicalId(entry.magnetUri) }.getOrNull() == id
        }
        if (existing != null) {
            val canonicalEntry = existing.copy(id = id, isNsfw = existing.isNsfw || isNsfw)
            if (canonicalEntry != existing) {
                // Persist category changes even when the info-hash is already canonical.
                // Commit the canonical row before removing any legacy identity.
                upsert(canonicalEntry)
                if (!existing.id.equals(id, ignoreCase = true)) remove(existing.id)
            }
            if (!isActive(id)) activate(canonicalEntry)
            return id
        }

        val directory = File(saveDirectory, id)
        if (!directory.exists() && !directory.mkdirs()) {
            error("Unable to create download directory: $directory")
        }
        require(directory.isDirectory) { "Download path is not a directory" }
        val entry = TorrentQueueEntry(
            id = id,
            magnetUri = magnetUri,
            saveDirectory = directory.absolutePath,
            paused = false,
            isNsfw = isNsfw
        )

        // This is the commit point. If persistence throws, activate is never called.
        upsert(entry)
        if (!isActive(id)) activate(entry)
        return id
    }
}

/** Canonicalizes legacy queue rows and returns one durable restore candidate per info hash. */
internal fun canonicalTorrentQueueEntries(
    entries: List<TorrentQueueEntry>,
    canonicalId: (String) -> String
): List<TorrentQueueEntry> {
    val unique = LinkedHashMap<String, TorrentQueueEntry>()
    entries.forEach { entry ->
        val id = runCatching { canonicalId(entry.magnetUri) }.getOrNull() ?: return@forEach
        val normalized = entry.copy(id = id)
        val current = unique[id]
        // Prefer the already-canonical row so migration never overwrites its
        // directory or pause state with an older legacy duplicate.
        if (current == null || entry.id.equals(id, ignoreCase = true)) {
            unique[id] = normalized
        }
    }
    return unique.values.toList()
}
