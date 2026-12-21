package app.mediapilot.torrent

import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.TorrentFlags
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class TorrentSnapshot(
    val id: String,
    val name: String,
    val progress: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val downloadRate: Long,
    val uploadRate: Long,
    val peers: Int,
    val seeds: Int,
    val paused: Boolean,
    val finished: Boolean
)

class MediaPilotTorrentEngine(
    private val session: SessionManager = SessionManager()
) {
    @Volatile private var started = false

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
            if (!handle.isValid) return@mapNotNull null
            val status = handle.status()
            val hash = handle.infoHash().toHex()
            TorrentSnapshot(
                id = hash,
                name = status.name().ifBlank { "Fetching torrent metadata…" },
                progress = status.progress().coerceIn(0f, 1f),
                downloadedBytes = status.totalDone(),
                totalBytes = status.totalWanted(),
                downloadRate = status.downloadRate().toLong(),
                uploadRate = status.uploadRate().toLong(),
                peers = status.numPeers(),
                seeds = status.numSeeds(),
                paused = status.isPaused(),
                finished = status.isFinished()
            )
        }
    }

    suspend fun pauseTorrent(id: String) = withContext(Dispatchers.IO) {
        findHandle(id)?.pause()
    }

    suspend fun resumeTorrent(id: String) = withContext(Dispatchers.IO) {
        findHandle(id)?.resume()
    }

    suspend fun removeTorrent(id: String, deleteFiles: Boolean = false) = withContext(Dispatchers.IO) {
        val handle = findHandle(id) ?: return@withContext
        if (deleteFiles) {
            session.remove(handle, com.frostwire.jlibtorrent.swig.remove_flags_t())
        } else {
            session.remove(handle)
        }
    }

    private fun findHandle(id: String) =
        if (started) session.torrentHandles.firstOrNull {
            it.isValid && it.infoHash().toHex().equals(id, ignoreCase = true)
        } else null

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
            started = false
        }
    }

    fun isStarted(): Boolean = started
}
