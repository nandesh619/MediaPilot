package app.mediapilot.torrent

import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.TorrentFlags
import com.frostwire.jlibtorrent.SessionHandle
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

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
    val finished: Boolean
)

class MediaPilotTorrentEngine(
    private val session: SessionManager = SessionManager()
) {
    @Volatile private var started = false
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()

    suspend fun start() = withContext(Dispatchers.IO) {
        if (!started) {
            session.start()
            started = true
        }
    }

    suspend fun addMagnet(magnetUri: String, saveDirectory: File) = withContext(Dispatchers.IO) {
        check(started) { "Torrent engine is not started" }
        require(magnetUri.startsWith("magnet:?", ignoreCase = true)) { "Invalid magnet URI" }
        if (!saveDirectory.exists() && !saveDirectory.mkdirs()) {
            error("Unable to create download directory: $saveDirectory")
        }
        require(saveDirectory.isDirectory) { "Download path is not a directory" }
        session.download(magnetUri, saveDirectory, TorrentFlags.AUTO_MANAGED)
    }

    suspend fun snapshots(): List<TorrentSnapshot> = withContext(Dispatchers.IO) {
        if (!started) return@withContext emptyList()
        session.torrentHandles.mapNotNull { handle ->
            try {
                if (!handle.isValid) return@mapNotNull null
                val s = handle.status(com.frostwire.jlibtorrent.TorrentHandle.QUERY_NAME)
                val name = s.name().takeIf { it.isNotBlank() } ?: "Fetching torrent metadata…"
                TorrentSnapshot(
                    id = handle.infoHash().toHex(),
                    name = name,
                    progress = s.progress().coerceIn(0f, 1f),
                    downloadedBytes = s.totalDone(),
                    totalBytes = s.totalWanted(),
                    downloadRate = s.downloadRate().toLong(),
                    uploadRate = s.uploadRate().toLong(),
                    peers = s.numPeers(),
                    paused = pausedIds.contains(handle.infoHash().toHex()),
                    finished = s.isFinished() || s.isSeeding()
                )
            } catch (_: Exception) { null }
        }
    }

    suspend fun pause(id: String) = withContext(Dispatchers.IO) {
        (findHandle(id) ?: error("Torrent no longer exists")).pause()
        pausedIds.add(id.lowercase())
    }

    suspend fun resume(id: String) = withContext(Dispatchers.IO) {
        (findHandle(id) ?: error("Torrent no longer exists")).resume()
        pausedIds.remove(id.lowercase())
    }

    suspend fun remove(id: String, deleteFiles: Boolean = false) = withContext(Dispatchers.IO) {
        val handle = findHandle(id) ?: return@withContext
        pausedIds.remove(id.lowercase())
        if (deleteFiles) session.remove(handle, SessionHandle.DELETE_FILES)
        else session.remove(handle)
    }

    private fun findHandle(id: String) =
        session.torrentHandles.firstOrNull { it.isValid && it.infoHash().toHex().equals(id, true) }

    suspend fun activeTorrentCount(): Int = withContext(Dispatchers.IO) {
        if (started) session.torrentHandles.size else 0
    }

    suspend fun downloadRateBytesPerSecond(): Long = withContext(Dispatchers.IO) {
        if (started) session.downloadRate() else 0L
    }

    suspend fun uploadRateBytesPerSecond(): Long = withContext(Dispatchers.IO) {
        if (started) session.uploadRate() else 0L
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        if (started) {
            session.stop()
            pausedIds.clear()
            started = false
        }
    }

    fun isStarted(): Boolean = started
}

object MediaPilotTorrentEngineProvider {
    val instance: MediaPilotTorrentEngine by lazy { MediaPilotTorrentEngine() }
}
