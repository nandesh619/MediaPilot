package app.mediapilot.torrent

import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.SessionHandle
import com.frostwire.jlibtorrent.TorrentFlags
import com.frostwire.jlibtorrent.TorrentHandle
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class TorrentState {
    ERROR,
    USER_PAUSED,
    QUEUED,
    CHECKING,
    METADATA,
    DOWNLOADING,
    STALLED,
    SEEDING,
    FINISHED
}

data class TorrentSnapshot(
    val id: String,
    val name: String,
    val progress: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val downloadRate: Long,
    val uploadRate: Long,
    val peers: Int,
    val paused: Boolean,
    val finished: Boolean,
    val state: TorrentState = TorrentState.QUEUED
)

class MediaPilotTorrentEngine(
    private val session: SessionManager = SessionManager(),
    private val queueStore: TorrentQueueStore
) {
    private val sessionMutex = Mutex()
    @Volatile private var started = false

    suspend fun start() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) {
                session.start()
                started = true
                queueStore.load().forEach { entry ->
                    val alreadyActive = session.torrentHandles.any {
                        it.infoHash().toHex().equals(entry.id, true)
                    }
                    if (!alreadyActive) {
                        val directory = File(entry.saveDirectory)
                        if (!directory.exists() && !directory.mkdirs()) {
                            error("Unable to restore download directory: $directory")
                        }
                        session.download(entry.magnetUri, directory, TorrentFlags.AUTO_MANAGED)
                        // Magnet additions are asynchronous. Wait for libtorrent to publish
                        // the handle before applying the persisted paused state.
                        val restoreDeadline = System.nanoTime() + 15_000_000_000L
                        var restored: TorrentHandle? = null
                        while (restored == null && System.nanoTime() < restoreDeadline) {
                            restored = session.torrentHandles.firstOrNull {
                                it.isValid && it.infoHash().toHex().equals(entry.id, true)
                            }
                            if (restored == null) delay(100)
                        }
                        if (restored == null) {
                            throw IllegalStateException("Torrent restore timed out for ${'
                    }
                }
            }
        }
    }

    /**
     * saveDirectory is the downloads root. Every magnet gets a deterministic,
     * isolated child directory so similarly named torrents cannot collide.
     */
    suspend fun addMagnet(magnetUri: String, saveDirectory: File) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            check(started) { "Torrent engine is not started" }
            require(magnetUri.startsWith("magnet:?", ignoreCase = true)) { "Invalid magnet URI" }
            val torrentId = torrentDirectoryId(magnetUri)
            val torrentDirectory = File(saveDirectory, torrentId)
            if (!torrentDirectory.exists() && !torrentDirectory.mkdirs()) {
                error("Unable to create download directory: $torrentDirectory")
            }
            require(torrentDirectory.isDirectory) { "Download path is not a directory" }
            session.download(magnetUri, torrentDirectory, TorrentFlags.AUTO_MANAGED)
            val actualId = session.torrentHandles.firstOrNull {
                it.infoHash().toHex().equals(torrentId, true)
            }?.infoHash()?.toHex() ?: torrentId
            queueStore.upsert(
                TorrentQueueEntry(
                    id = actualId,
                    magnetUri = magnetUri,
                    saveDirectory = torrentDirectory.absolutePath,
                    paused = false
                )
            )
        }
    }

    suspend fun snapshots(): List<TorrentSnapshot> = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock emptyList()
            session.torrentHandles.mapNotNull { handle ->
                if (!handle.isValid) return@mapNotNull null
                val status = handle.status(TorrentHandle.QUERY_NAME)
                val id = handle.infoHash().toHex()
                val flags = status.flags()
                val pausedFlag = flags.and_(TorrentFlags.PAUSED).nonZero()
                val autoManaged = flags.and_(TorrentFlags.AUTO_MANAGED).nonZero()
                val userPaused = pausedFlag && !autoManaged
                val finished = status.isFinished()
                val name = status.name().takeIf { it.isNotBlank() } ?: "Fetching torrent metadata…"
                val state = when {
                    userPaused -> TorrentState.USER_PAUSED
                    finished && status.isSeeding() -> TorrentState.SEEDING
                    finished -> TorrentState.FINISHED
                    !status.hasMetadata() -> TorrentState.METADATA
                    status.downloadRate() > 0 -> TorrentState.DOWNLOADING
                    status.numPeers() == 0 -> TorrentState.QUEUED
                    else -> TorrentState.STALLED
                }
                TorrentSnapshot(
                    id = id,
                    name = name,
                    progress = status.progress().coerceIn(0f, 1f),
                    downloadedBytes = status.totalDone(),
                    totalBytes = status.totalWanted(),
                    downloadRate = status.downloadRate().toLong(),
                    uploadRate = status.uploadRate().toLong(),
                    peers = status.numPeers(),
                    paused = userPaused,
                    finished = finished,
                    state = state
                )
            }
        }
    }

    suspend fun pause(id: String) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: error("Torrent no longer exists")
            handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
            handle.pause()
            queueStore.load().firstOrNull { it.id.equals(id, true) }?.let {
                queueStore.upsert(it.copy(paused = true))
            }
        }
    }

    suspend fun resume(id: String) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: error("Torrent no longer exists")
            handle.setFlags(TorrentFlags.AUTO_MANAGED)
            handle.resume()
            queueStore.load().firstOrNull { it.id.equals(id, true) }?.let {
                queueStore.upsert(it.copy(paused = false))
            }
        }
    }

    suspend fun pauseAll() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock
            session.torrentHandles.filter { it.isValid }.forEach { handle ->
                val id = handle.infoHash().toHex()
                handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                handle.pause()
                queueStore.load().firstOrNull { it.id.equals(id, true) }?.let {
                    queueStore.upsert(it.copy(paused = true))
                }
            }
        }
    }

    suspend fun resumeAll() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock
            session.torrentHandles.filter { it.isValid }.forEach { handle ->
                val id = handle.infoHash().toHex()
                handle.setFlags(TorrentFlags.AUTO_MANAGED)
                handle.resume()
                queueStore.load().firstOrNull { it.id.equals(id, true) }?.let {
                    queueStore.upsert(it.copy(paused = false))
                }
            }
        }
    }

    suspend fun remove(id: String, deleteFiles: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: return@withLock false
            if (deleteFiles) session.remove(handle, SessionHandle.DELETE_FILES)
            else session.remove(handle)
            queueStore.remove(id)
            true
        }
    }

    private fun findHandleLocked(id: String) =
        session.torrentHandles.firstOrNull { it.isValid && it.infoHash().toHex().equals(id, true) }

    suspend fun activeTorrentCount(): Int = withContext(Dispatchers.IO) {
        sessionMutex.withLock { if (started) session.torrentHandles.size else 0 }
    }

    suspend fun downloadRateBytesPerSecond(): Long = withContext(Dispatchers.IO) {
        sessionMutex.withLock { if (started) session.downloadRate() else 0L }
    }

    suspend fun uploadRateBytesPerSecond(): Long = withContext(Dispatchers.IO) {
        sessionMutex.withLock { if (started) session.uploadRate() else 0L }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (started) {
                session.stop()
                started = false
            }
        }
    }

    fun isStarted(): Boolean = started

    private fun torrentDirectoryId(magnetUri: String): String {
        val exactTopic = Regex("(?:^|&)xt=urn:btih:([^&]+)", RegexOption.IGNORE_CASE)
            .find(magnetUri.substringAfter("?", ""))
            ?.groupValues?.getOrNull(1)
            ?: Regex("(?:^|&)xt=urn:btmh:([^&]+)", RegexOption.IGNORE_CASE)
                .find(magnetUri.substringAfter("?", ""))
                ?.groupValues?.getOrNull(1)
        val safeTopic = exactTopic?.lowercase()?.filter { it.isLetterOrDigit() }
        if (!safeTopic.isNullOrBlank()) return safeTopic
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(magnetUri.trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
}{entry.id}")
                        }
                        if (entry.paused) {
                            restored.unsetFlags(TorrentFlags.AUTO_MANAGED)
                            restored.pause()
                        }
                    }
                }
            }
        }
    }

    /**
     * saveDirectory is the downloads root. Every magnet gets a deterministic,
     * isolated child directory so similarly named torrents cannot collide.
     */
    suspend fun addMagnet(magnetUri: String, saveDirectory: File) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            check(started) { "Torrent engine is not started" }
            require(magnetUri.startsWith("magnet:?", ignoreCase = true)) { "Invalid magnet URI" }
            val torrentId = torrentDirectoryId(magnetUri)
            val torrentDirectory = File(saveDirectory, torrentId)
            if (!torrentDirectory.exists() && !torrentDirectory.mkdirs()) {
                error("Unable to create download directory: $torrentDirectory")
            }
            require(torrentDirectory.isDirectory) { "Download path is not a directory" }
            session.download(magnetUri, torrentDirectory, TorrentFlags.AUTO_MANAGED)
            val actualId = session.torrentHandles.firstOrNull {
                it.infoHash().toHex().equals(torrentId, true)
            }?.infoHash()?.toHex() ?: torrentId
            queueStore.upsert(
                TorrentQueueEntry(
                    id = actualId,
                    magnetUri = magnetUri,
                    saveDirectory = torrentDirectory.absolutePath,
                    paused = false
                )
            )
        }
    }

    suspend fun snapshots(): List<TorrentSnapshot> = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock emptyList()
            session.torrentHandles.mapNotNull { handle ->
                if (!handle.isValid) return@mapNotNull null
                val status = handle.status(TorrentHandle.QUERY_NAME)
                val id = handle.infoHash().toHex()
                val flags = status.flags()
                val pausedFlag = flags.and_(TorrentFlags.PAUSED).nonZero()
                val autoManaged = flags.and_(TorrentFlags.AUTO_MANAGED).nonZero()
                val userPaused = pausedFlag && !autoManaged
                val finished = status.isFinished()
                val name = status.name().takeIf { it.isNotBlank() } ?: "Fetching torrent metadata…"
                val state = when {
                    userPaused -> TorrentState.USER_PAUSED
                    finished && status.isSeeding() -> TorrentState.SEEDING
                    finished -> TorrentState.FINISHED
                    !status.hasMetadata() -> TorrentState.METADATA
                    status.downloadRate() > 0 -> TorrentState.DOWNLOADING
                    status.numPeers() == 0 -> TorrentState.QUEUED
                    else -> TorrentState.STALLED
                }
                TorrentSnapshot(
                    id = id,
                    name = name,
                    progress = status.progress().coerceIn(0f, 1f),
                    downloadedBytes = status.totalDone(),
                    totalBytes = status.totalWanted(),
                    downloadRate = status.downloadRate().toLong(),
                    uploadRate = status.uploadRate().toLong(),
                    peers = status.numPeers(),
                    paused = userPaused,
                    finished = finished,
                    state = state
                )
            }
        }
    }

    suspend fun pause(id: String) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: error("Torrent no longer exists")
            handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
            handle.pause()
            queueStore.load().firstOrNull { it.id.equals(id, true) }?.let {
                queueStore.upsert(it.copy(paused = true))
            }
        }
    }

    suspend fun resume(id: String) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: error("Torrent no longer exists")
            handle.setFlags(TorrentFlags.AUTO_MANAGED)
            handle.resume()
            queueStore.load().firstOrNull { it.id.equals(id, true) }?.let {
                queueStore.upsert(it.copy(paused = false))
            }
        }
    }

    suspend fun pauseAll() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock
            session.torrentHandles.filter { it.isValid }.forEach { handle ->
                val id = handle.infoHash().toHex()
                handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                handle.pause()
                queueStore.load().firstOrNull { it.id.equals(id, true) }?.let {
                    queueStore.upsert(it.copy(paused = true))
                }
            }
        }
    }

    suspend fun resumeAll() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock
            session.torrentHandles.filter { it.isValid }.forEach { handle ->
                val id = handle.infoHash().toHex()
                handle.setFlags(TorrentFlags.AUTO_MANAGED)
                handle.resume()
                queueStore.load().firstOrNull { it.id.equals(id, true) }?.let {
                    queueStore.upsert(it.copy(paused = false))
                }
            }
        }
    }

    suspend fun remove(id: String, deleteFiles: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: return@withLock false
            if (deleteFiles) session.remove(handle, SessionHandle.DELETE_FILES)
            else session.remove(handle)
            queueStore.remove(id)
            true
        }
    }

    private fun findHandleLocked(id: String) =
        session.torrentHandles.firstOrNull { it.isValid && it.infoHash().toHex().equals(id, true) }

    suspend fun activeTorrentCount(): Int = withContext(Dispatchers.IO) {
        sessionMutex.withLock { if (started) session.torrentHandles.size else 0 }
    }

    suspend fun downloadRateBytesPerSecond(): Long = withContext(Dispatchers.IO) {
        sessionMutex.withLock { if (started) session.downloadRate() else 0L }
    }

    suspend fun uploadRateBytesPerSecond(): Long = withContext(Dispatchers.IO) {
        sessionMutex.withLock { if (started) session.uploadRate() else 0L }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (started) {
                session.stop()
                started = false
            }
        }
    }

    fun isStarted(): Boolean = started

    private fun torrentDirectoryId(magnetUri: String): String {
        val exactTopic = Regex("(?:^|&)xt=urn:btih:([^&]+)", RegexOption.IGNORE_CASE)
            .find(magnetUri.substringAfter("?", ""))
            ?.groupValues?.getOrNull(1)
            ?: Regex("(?:^|&)xt=urn:btmh:([^&]+)", RegexOption.IGNORE_CASE)
                .find(magnetUri.substringAfter("?", ""))
                ?.groupValues?.getOrNull(1)
        val safeTopic = exactTopic?.lowercase()?.filter { it.isLetterOrDigit() }
        if (!safeTopic.isNullOrBlank()) return safeTopic
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(magnetUri.trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
