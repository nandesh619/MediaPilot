package app.mediapilot.torrent

import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.TorrentFlags
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Process-wide libtorrent session facade.
 *
 * Keep one instance alive from the download foreground service. All blocking
 * native/session operations are dispatched to Dispatchers.IO.
 */
class MediaPilotTorrentEngine(
    private val session: SessionManager = SessionManager()
) {
    @Volatile
    private var started = false

    suspend fun start() = withContext(Dispatchers.IO) {
        if (!started) {
            session.start()
            started = true
        }
    }

    suspend fun addMagnet(magnetUri: String, saveDirectory: File) =
        withContext(Dispatchers.IO) {
            check(started) { "Torrent engine is not started" }
            require(magnetUri.startsWith("magnet:?", ignoreCase = true)) {
                "Invalid magnet URI"
            }
            if (!saveDirectory.exists() && !saveDirectory.mkdirs()) {
                error("Unable to create download directory: $saveDirectory")
            }
            require(saveDirectory.isDirectory) { "Download path is not a directory" }
            session.download(magnetUri, saveDirectory, TorrentFlags.AUTO_MANAGED)
        }

    suspend fun fetchMagnetMetadata(
        magnetUri: String,
        timeoutSeconds: Int,
        temporaryDirectory: File
    ): ByteArray? = withContext(Dispatchers.IO) {
        check(started) { "Torrent engine is not started" }
        require(timeoutSeconds in 5..180) { "Metadata timeout must be 5–180 seconds" }
        if (!temporaryDirectory.exists() && !temporaryDirectory.mkdirs()) {
            error("Unable to create metadata directory: $temporaryDirectory")
        }
        session.fetchMagnet(magnetUri, timeoutSeconds, temporaryDirectory)
    }

    suspend fun activeTorrentCount(): Int = withContext(Dispatchers.IO) {
        if (started) session.torrentHandles.size else 0
    }

    suspend fun downloadRateBytesPerSecond(): Long = withContext(Dispatchers.IO) {
        if (started) session.downloadRate() else 0L
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        if (started) {
            session.stop()
            started = false
        }
    }

    fun isStarted(): Boolean = started
}
