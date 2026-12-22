package app.mediapilot.torrent

import com.frostwire.jlibtorrent.AddTorrentParams
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.SessionHandle
import com.frostwire.jlibtorrent.TorrentFlags
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.alerts.Alert
import com.frostwire.jlibtorrent.alerts.AlertListener
import com.frostwire.jlibtorrent.alerts.AlertType
import com.frostwire.jlibtorrent.alerts.SaveResumeDataAlert
import com.frostwire.jlibtorrent.alerts.SaveResumeDataFailedAlert
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class TorrentState {
    ERROR, USER_PAUSED, QUEUED, CHECKING, METADATA, DOWNLOADING, STALLED, SEEDING, FINISHED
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
    private val pendingResumeSaves = java.util.concurrent.ConcurrentHashMap<String, CountDownLatch>()

    private val resumeDataListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.SAVE_RESUME_DATA.swig(),
            AlertType.SAVE_RESUME_DATA_FAILED.swig()
        )

        override fun alert(alert: Alert<*>) {
            when (alert) {
                is SaveResumeDataAlert -> {
                    runCatching {
                        val id = alert.handle().infoHash().toHex()
                        val encoded = Base64.getEncoder().encodeToString(
                            AddTorrentParams.writeResumeData(alert.params()).bencode()
                        )
                        queueStore.load().firstOrNull { it.id.equals(id, true) }?.let { entry ->
                            queueStore.upsert(entry.copy(resumeDataBase64 = encoded))
                        }
                    }
                    pendingResumeSaves.remove(runCatching { alert.handle().infoHash().toHex() }.getOrNull())?.countDown()
                }
                is SaveResumeDataFailedAlert -> {
                    val id = runCatching { alert.handle().infoHash().toHex() }.getOrNull()
                    if (id != null) pendingResumeSaves.remove(id)?.countDown()
                }
            }
        }
    }

    suspend fun start() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) {
                session.addListener(resumeDataListener)
                try {
                    session.start()
                    started = true
                    queueStore.load().forEach { entry ->
                        val alreadyActive = session.torrentHandles.any {
                            it.isValid && it.infoHash().toHex().equals(entry.id, true)
                        }
                        if (!alreadyActive) {
                            val directory = File(entry.saveDirectory)
                            if (!directory.exists() && !directory.mkdirs()) {
                                error("Unable to restore download directory: $directory")
                            }
                            var restoredFromFastResume = false
                            val resumeBytes = entry.resumeDataBase64?.let {
                                runCatching { Base64.getDecoder().decode(it) }.getOrNull()
                            }
                            if (resumeBytes != null) {
                                runCatching {
                                    val params = AddTorrentParams.readResumeData(resumeBytes)
                                    val torrentInfo = params.torrentInfo()
                                    if (torrentInfo != null && torrentInfo.isValid) {
                                        val resumeFile = File(directory, ".mediapilot-${entry.id}.fastresume.tmp")
                                        try {
                                            resumeFile.writeBytes(resumeBytes)
                                            session.download(
                                                torrentInfo, directory, resumeFile, null, null,
                                                TorrentFlags.AUTO_MANAGED
                                            )
                                            restoredFromFastResume = true
                                        } finally {
                                            resumeFile.delete()
                                        }
                                    }
                                }
                            }
                            if (!restoredFromFastResume) {
                                session.download(entry.magnetUri, directory, TorrentFlags.AUTO_MANAGED)
                            }
                            val restoreDeadline = System.nanoTime() + 15_000_000_000L
                            var restored: TorrentHandle? = null
                            while (restored == null && System.nanoTime() < restoreDeadline) {
                                restored = session.torrentHandles.firstOrNull {
                                    it.isValid && it.infoHash().toHex().equals(entry.id, true)
                                }
                                if (restored == null) delay(100)
                            }
                            if (restored == null) {
                                throw IllegalStateException("Torrent restore timed out for ${entry.id}")
                            }
                            if (entry.paused) {
                                restored.unsetFlags(TorrentFlags.AUTO_MANAGED)
                                restored.pause()
                            }
                        }
                    }
                } catch (error: Exception) {
                    runCatching { session.stop() }
                    session.removeListener(resumeDataListener)
                    started = false
                    throw error
                }
            }
        }
    }

    /** saveDirectory is the downloads root; each magnet gets an isolated child directory. */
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
            queueStore.upsert(TorrentQueueEntry(
                id = actualId, magnetUri = magnetUri,
                saveDirectory = torrentDirectory.absolutePath, paused = false
            ))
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
                    id, name, status.progress().coerceIn(0f, 1f), status.totalDone(),
                    status.totalWanted(), status.downloadRate().toLong(),
                    status.uploadRate().toLong(), status.numPeers(), userPaused, finished, state
                )
            }
        }
    }

    suspend fun pause(id: String) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: error("Torrent no longer exists")
            handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
            handle.pause()
            queueStore.load().firstOrNull { it.id.equals(id, true) }?.let { queueStore.upsert(it.copy(paused = true)) }
        }
    }

    suspend fun resume(id: String) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: error("Torrent no longer exists")
            handle.setFlags(TorrentFlags.AUTO_MANAGED)
            handle.resume()
            queueStore.load().firstOrNull { it.id.equals(id, true) }?.let { queueStore.upsert(it.copy(paused = false)) }
        }
    }

    suspend fun pauseAll() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock
            session.torrentHandles.filter { it.isValid }.forEach { handle ->
                val id = handle.infoHash().toHex()
                handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                handle.pause()
                queueStore.load().firstOrNull { it.id.equals(id, true) }?.let { queueStore.upsert(it.copy(paused = true)) }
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
                queueStore.load().firstOrNull { it.id.equals(id, true) }?.let { queueStore.upsert(it.copy(paused = false)) }
            }
        }
    }

    suspend fun remove(id: String, deleteFiles: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: return@withLock false
            if (deleteFiles) session.remove(handle, SessionHandle.DELETE_FILES) else session.remove(handle)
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
                val handles = session.torrentHandles.filter { it.isValid }
                val waiters = handles.associate { handle ->
                    handle.infoHash().toHex() to CountDownLatch(1)
                }
                pendingResumeSaves.putAll(waiters)
                handles.forEach { handle ->
                    runCatching { handle.saveResumeData(TorrentHandle.FLUSH_DISK_CACHE) }
                        .onFailure { pendingResumeSaves.remove(handle.infoHash().toHex())?.countDown() }
                }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
                waiters.values.forEach { latch ->
                    val remaining = deadline - System.nanoTime()
                    if (remaining > 0) runCatching { latch.await(remaining, TimeUnit.NANOSECONDS) }
                }
                pendingResumeSaves.clear()
                session.stop()
                session.removeListener(resumeDataListener)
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
        val digest = MessageDigest.getInstance("SHA-256").digest(magnetUri.trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
