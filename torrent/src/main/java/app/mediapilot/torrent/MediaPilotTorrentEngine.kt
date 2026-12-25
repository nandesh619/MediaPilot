package app.mediapilot.torrent

import com.frostwire.jlibtorrent.AddTorrentParams
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.SessionHandle
import com.frostwire.jlibtorrent.TorrentFlags
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.AlertListener
import com.frostwire.jlibtorrent.alerts.Alert
import com.frostwire.jlibtorrent.alerts.AlertType
import com.frostwire.jlibtorrent.alerts.SaveResumeDataAlert
import com.frostwire.jlibtorrent.alerts.SaveResumeDataFailedAlert
import com.frostwire.jlibtorrent.alerts.TrackerErrorAlert
import com.frostwire.jlibtorrent.alerts.TrackerWarningAlert
import com.frostwire.jlibtorrent.alerts.TorrentErrorAlert
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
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

data class CompletedTorrentDownload(
    val id: String,
    val name: String,
    val directory: File,
    val isNsfw: Boolean = false
)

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
    val state: TorrentState = TorrentState.QUEUED,
    val error: String? = null
)

internal fun restoreFailureKey(entryId: String, canonicalId: String?): String =
    canonicalId?.takeIf { it.isNotBlank() }?.lowercase() ?: entryId.lowercase()

internal fun resumeSnapshotMatchesTorrent(
    resumeInfoValid: Boolean,
    resumeInfoHash: String?,
    canonicalTorrentId: String
): Boolean = resumeInfoValid &&
    !resumeInfoHash.isNullOrBlank() &&
    resumeInfoHash.equals(canonicalTorrentId, ignoreCase = true)

class MediaPilotTorrentEngine(
    private val session: SessionManager = SessionManager(),
    private val queueStore: TorrentQueueStore,
    private val resumeStore: TorrentResumeStore
) {
    private val sessionMutex = Mutex()
    @Volatile private var started = false
    private val restoreFailures = ConcurrentHashMap<String, String>()
    private data class ProgressMark(val bytes: Long, val changedAt: Long)
    private val progressMarks = ConcurrentHashMap<String, ProgressMark>()
    private val diagnosticLines = java.util.concurrent.ConcurrentLinkedDeque<String>()
    @Volatile private var shutdownResumeLatch: CountDownLatch? = null
    private val shutdownResumePending = ConcurrentHashMap.newKeySet<String>()
    private fun finishShutdownResume(id: String) {
        if (shutdownResumePending.remove(id)) shutdownResumeLatch?.countDown()
    }
    private fun recordDiagnostic(message: String) {
        diagnosticLines.addFirst(message)
        while (diagnosticLines.size > 100) diagnosticLines.pollLast()
    }
    fun diagnostics(): List<String> = diagnosticLines.toList()

    /** Adds service-loop failures to the same Root-visible diagnostics feed. */
    fun recordServiceDiagnostic(message: String) = recordDiagnostic("Service recovery · $message")
    private val stallTimeoutMillis = 90_000L
    private val resumeAlertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.SAVE_RESUME_DATA.swig(),
            AlertType.SAVE_RESUME_DATA_FAILED.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.TRACKER_ERROR.swig(),
            AlertType.TRACKER_WARNING.swig(),
            AlertType.TORRENT_ERROR.swig()
        )

        override fun alert(alert: Alert<*>) {
            if (alert is SaveResumeDataAlert) {
                try {
                    val id = alert.handle().infoHash().toHex().lowercase()
                    val bytes = AddTorrentParams.writeResumeData(alert.params()).bencode()
                    resumeStore.save(id, bytes)
                    restoreFailures.remove(id)
                } catch (failure: Exception) {
                    restoreFailures["resume-save"] = failure.message ?: failure.javaClass.simpleName
                    recordDiagnostic("Resume save failed: " + (failure.message ?: failure.javaClass.simpleName))
                } finally {
                    runCatching { finishShutdownResume(alert.handle().infoHash().toHex()) }
                }
            } else if (alert is SaveResumeDataFailedAlert) {
                val id = runCatching { alert.handle().infoHash().toHex().lowercase() }.getOrNull()
                val detail = alert.error().message()
                recordDiagnostic("Resume data failed · " + alert.torrentName() + " · " + detail)
                if (id != null) finishShutdownResume(id)
                if (id != null) restoreFailures[id] = detail
            } else if (alert is TrackerErrorAlert) {
                recordDiagnostic("Tracker error · " + alert.torrentName() + " · " + alert.trackerUrl() + " · " + alert.errorMessage())
            } else if (alert is TrackerWarningAlert) {
                recordDiagnostic("Tracker warning · " + alert.torrentName() + " · " + alert.message())
            } else if (alert is TorrentErrorAlert) {
                val detail = alert.error().message()
                recordDiagnostic("Torrent error · " + alert.torrentName() + " · " + detail)
                runCatching { alert.handle().infoHash().toHex() }.getOrNull()?.let { restoreFailures[it] = detail }
            }
        }
    }

    suspend fun start() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) {
                // Treat native startup and listener registration as one guarded
                // initialization step. If either throws after libtorrent has partially
                // initialized, attempt native teardown even though started is still false.
                try {
                    session.start()
                    session.addListener(resumeAlertListener)
                    started = true
                } catch (startupFailure: Exception) {
                    runCatching { session.removeListener(resumeAlertListener) }
                    try {
                        session.stop()
                    } catch (cleanupFailure: Exception) {
                        startupFailure.addSuppressed(cleanupFailure)
                        recordDiagnostic(
                            "Partial session startup cleanup failed: " +
                                (cleanupFailure.message ?: cleanupFailure.javaClass.simpleName)
                        )
                    } finally {
                        started = false
                    }
                    throw IllegalStateException(
                        "Unable to start torrent session",
                        startupFailure
                    )
                }
                val persistedEntries = try {
                    queueStore.load()
                } catch (failure: Exception) {
                    runCatching { session.removeListener(resumeAlertListener) }
                    try {
                        session.stop()
                    } finally {
                        started = false
                    }
                    throw IllegalStateException("Unable to read the saved torrent queue", failure)
                }
                persistedEntries.forEach { entry ->
                    runCatching { canonicalTorrentId(entry.magnetUri) }.onFailure { failure ->
                        recordDiagnostic("Queue entry has an invalid torrent identity · ${entry.id} · " +
                            (failure.message ?: failure.javaClass.simpleName))
                    }
                }
                val canonicalEntries = canonicalTorrentQueueEntries(
                    persistedEntries,
                    ::canonicalTorrentId
                )
                canonicalEntries.forEach { entry ->
                    try {
                        if (persistedEntries.none { it.id.equals(entry.id, true) }) {
                            queueStore.upsert(entry)
                        }
                        persistedEntries.filter { old ->
                            !old.id.equals(entry.id, true) &&
                                runCatching { canonicalTorrentId(old.magnetUri) == entry.id }.getOrDefault(false)
                        }.forEach { old -> queueStore.remove(old.id) }
                    } catch (failure: Exception) {
                        recordDiagnostic("Queue identity reconciliation failed · ${entry.id} · " +
                            (failure.message ?: failure.javaClass.simpleName))
                    }
                }
                canonicalEntries.forEach { entry ->
                    try {
                        val canonicalId = entry.id
                        val alreadyActive = session.torrentHandles.any {
                            it.isValid && it.infoHash().toHex().equals(canonicalId, true)
                        }
                        if (!alreadyActive) {
                            val directory = File(entry.saveDirectory)
                            if (!directory.exists() && !directory.mkdirs()) {
                                error("Unable to restore download directory: $directory")
                            }
                            val resumeFile = resumeStore.fileFor(canonicalId)
                            val resumeBytes = resumeStore.load(canonicalId)
                            val resumeParams = resumeBytes?.let { bytes ->
                                runCatching { AddTorrentParams.readResumeData(bytes) }
                                    .onFailure { failure ->
                                        recordDiagnostic(
                                            "Invalid resume snapshot · $canonicalId · " +
                                                (failure.message ?: failure.javaClass.simpleName)
                                        )
                                        runCatching { resumeStore.delete(canonicalId) }
                                    }.getOrNull()
                            }
                            val resumeInfo = resumeParams?.torrentInfo()
                            val resumeHash = resumeParams?.let { params ->
                                runCatching { params.getInfoHashes().getBest().toHex() }.getOrNull()
                            }
                            val resumeMatchesTorrent = resumeSnapshotMatchesTorrent(
                                resumeInfoValid = resumeInfo?.isValid == true,
                                resumeInfoHash = resumeHash,
                                canonicalTorrentId = canonicalId
                            )
                            if (resumeMatchesTorrent && resumeFile.isFile) {
                                session.download(
                                    resumeInfo!!,
                                    directory,
                                    resumeFile,
                                    null,
                                    null,
                                    TorrentFlags.AUTO_MANAGED
                                )
                            } else {
                                if (resumeBytes != null && !resumeMatchesTorrent) {
                                    recordDiagnostic("Resume snapshot identity mismatch · $canonicalId")
                                    runCatching { resumeStore.delete(canonicalId) }
                                }
                                session.download(entry.magnetUri, directory, TorrentFlags.AUTO_MANAGED)
                            }
                        }
                        if (entry.paused) {
                            session.torrentHandles.firstOrNull {
                                it.isValid && it.infoHash().toHex().equals(canonicalId, true)
                            }?.let { restored ->
                                restored.unsetFlags(TorrentFlags.AUTO_MANAGED)
                                restored.pause()
                            }
                        }
                        restoreFailures.remove(canonicalId)
                    } catch (failure: Exception) {
                        val failureId = runCatching { canonicalTorrentId(entry.magnetUri) }.getOrNull()
                        restoreFailures[restoreFailureKey(entry.id, failureId)] =
                            failure.message ?: failure.javaClass.simpleName
                        recordDiagnostic("Queue restore failed · ${entry.id} · " +
                            (failure.message ?: failure.javaClass.simpleName))
                    }
                }
            }
        }
    }

    /**
     * saveDirectory is the downloads root. Every magnet gets a deterministic,
     * isolated child directory so similarly named torrents cannot collide.
     */
    suspend fun addMagnet(magnetUri: String, saveDirectory: File, isNsfw: Boolean = false): String = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            check(started) { "Torrent engine is not started" }
            require(magnetUri.startsWith("magnet:?", ignoreCase = true)) { "Invalid magnet URI" }

            // Registration policy checks both canonical queue identity and active handles.
            TorrentQueueRegistration(
                canonicalId = ::canonicalTorrentId,
                load = queueStore::load,
                upsert = queueStore::upsert,
                remove = queueStore::remove,
                isActive = { id ->
                    session.torrentHandles.any {
                        it.isValid && it.infoHash().toHex().equals(id, true)
                    }
                },
                activate = { entry ->
                    try {
                        session.download(entry.magnetUri, File(entry.saveDirectory), TorrentFlags.AUTO_MANAGED)
                    } catch (failure: Exception) {
                        recordDiagnostic("Torrent activation deferred · ${entry.id} · " +
                            (failure.message ?: failure.javaClass.simpleName))
                        throw IllegalStateException(
                            "Torrent saved in queue but could not start yet; it will retry after service restart",
                            failure
                        )
                    }
                }
            ).register(magnetUri, saveDirectory, isNsfw)
        }
    }

    /** Requests asynchronous fast-resume snapshots for torrents whose state changed. */
    suspend fun saveResumeData() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock
            session.torrentHandles.forEach { handle ->
                if (handle.isValid) {
                    val status = handle.status(TorrentHandle.QUERY_NAME)
                    if (status.hasMetadata() && handle.needSaveResumeData()) {
                        handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
                    }
                }
            }
        }
    }

    suspend fun snapshots(): List<TorrentSnapshot> = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            if (!started) return@withLock emptyList()
            val activeSnapshots = session.torrentHandles.mapNotNull { handle ->
                if (!handle.isValid) return@mapNotNull null
                val status = handle.status(TorrentHandle.QUERY_NAME)
                val id = handle.infoHash().toHex().lowercase().lowercase().lowercase()
                val flags = status.flags()
                val pausedFlag = flags.and_(TorrentFlags.PAUSED).nonZero()
                val autoManaged = flags.and_(TorrentFlags.AUTO_MANAGED).nonZero()
                val userPaused = pausedFlag && !autoManaged
                val finished = status.isFinished()
                val name = status.name().takeIf { it.isNotBlank() } ?: "Fetching torrent metadata…"
                val now = System.currentTimeMillis()
                val previousMark = progressMarks[id]
                val progressMark = if (previousMark == null || status.totalDone() > previousMark.bytes) {
                    ProgressMark(status.totalDone(), now).also { progressMarks[id] = it }
                } else previousMark
                val state = when {
                    restoreFailures.containsKey(id) -> TorrentState.ERROR
                    userPaused -> TorrentState.USER_PAUSED
                    finished && status.isSeeding() -> TorrentState.SEEDING
                    finished -> TorrentState.FINISHED
                    !status.hasMetadata() -> TorrentState.METADATA
                    status.downloadRate() > 0 -> TorrentState.DOWNLOADING
                    status.numPeers() == 0 -> TorrentState.QUEUED
                    now - progressMark.changedAt >= stallTimeoutMillis -> TorrentState.STALLED
                    else -> TorrentState.QUEUED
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
                    state = state,
                    error = restoreFailures[id]
                )
            }
            val activeIds = activeSnapshots.mapTo(mutableSetOf()) { it.id.lowercase() }
            val failedQueueSnapshots = queueStore.load().mapNotNull { entry ->
                val id = entry.id.lowercase()
                val failure = restoreFailures[id] ?: return@mapNotNull null
                if (id in activeIds) return@mapNotNull null
                TorrentSnapshot(
                    id = id,
                    name = "Restore failed · $id",
                    progress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    downloadRate = 0L,
                    uploadRate = 0L,
                    peers = 0,
                    paused = entry.paused,
                    finished = false,
                    state = TorrentState.ERROR,
                    error = failure
                )
            }
            activeSnapshots + failedQueueSnapshots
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

    /** Pause every unfinished torrent and persist each user's pause choice. */
    suspend fun pauseAll() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            check(started) { "Torrent engine is not started" }
            val entries = queueStore.load().associateBy { it.id.lowercase() }
            session.torrentHandles.forEach { handle ->
                if (handle.isValid && !handle.status(TorrentHandle.QUERY_NAME).isFinished()) {
                    val id = handle.infoHash().toHex()
                    handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                    handle.pause()
                    entries[id.lowercase()]?.let { queueStore.upsert(it.copy(paused = true)) }
                }
            }
        }
    }

    /** Resume every user-paused torrent and persist the resumed state. */
    suspend fun resumeAll() = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            check(started) { "Torrent engine is not started" }
            val entries = queueStore.load().associateBy { it.id.lowercase() }
            session.torrentHandles.forEach { handle ->
                if (handle.isValid && !handle.status(TorrentHandle.QUERY_NAME).isFinished()) {
                    val id = handle.infoHash().toHex()
                    val flags = handle.status(TorrentHandle.QUERY_NAME).flags()
                    if (flags.and_(TorrentFlags.PAUSED).nonZero()) {
                        handle.setFlags(TorrentFlags.AUTO_MANAGED)
                        handle.resume()
                        entries[id.lowercase()]?.let { queueStore.upsert(it.copy(paused = false)) }
                    }
                }
            }
        }
    }

    /** Ask trackers and DHT for fresh peers without changing the user's pause choice. */
    suspend fun retryConnections(id: String) = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            check(started) { "Torrent engine is not started" }
            val handle = findHandleLocked(id) ?: error("Torrent no longer exists")
            val status = handle.status(TorrentHandle.QUERY_NAME)
            check(!status.isFinished()) { "This torrent is already complete" }
            val flags = status.flags()
            val paused = flags.and_(TorrentFlags.PAUSED).nonZero()
            check(!paused) { "Resume this torrent before retrying connections" }
            handle.forceReannounce()
            handle.forceDHTAnnounce()
            progressMarks[id] = ProgressMark(status.totalDone(), System.currentTimeMillis())
        }
    }

    /**
     * Returns the isolated on-disk directory for a completed torrent. This does
     * not pause, remove, or mutate the torrent; callers must enqueue durable
     * imports before releasing its handle.
     */
    suspend fun completedDownload(id: String): CompletedTorrentDownload? = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            check(started) { "Torrent engine is not started" }
            val handle = findHandleLocked(id) ?: return@withLock null
            val status = handle.status(TorrentHandle.QUERY_NAME)
            if (!status.isFinished() || !status.hasMetadata()) return@withLock null
            val entry = queueStore.load().firstOrNull { it.id.equals(id, true) }
                ?: return@withLock null
            CompletedTorrentDownload(
                id = id,
                name = status.name().takeIf { it.isNotBlank() } ?: id,
                directory = File(entry.saveDirectory),
                isNsfw = entry.isNsfw
            )
        }
    }

    /**
     * Stops seeding and releases a completed torrent handle without deleting its
     * payload. Call only after all files have durable import-journal entries.
     */
    suspend fun releaseCompletedDownload(id: String): Boolean = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: return@withLock false
            check(handle.status(TorrentHandle.QUERY_NAME).isFinished()) {
                "Cannot release an incomplete torrent."
            }
            handle.pause()
            session.remove(handle)
            queueStore.remove(id)
            resumeStore.delete(id)
            restoreFailures.remove(id)
            progressMarks.remove(id)
            true
        }
    }

    suspend fun remove(id: String, deleteFiles: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        sessionMutex.withLock {
            val handle = findHandleLocked(id) ?: return@withLock false
            if (deleteFiles) {
                session.remove(handle, SessionHandle.DELETE_FILES)
            } else {
                session.remove(handle)
            }
            queueStore.remove(id)
            resumeStore.delete(id)
            restoreFailures.remove(id)
            progressMarks.remove(id)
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
                try {
                    val handles = session.torrentHandles.filter { handle ->
                        handle.isValid && handle.status(TorrentHandle.QUERY_NAME).hasMetadata()
                    }
                    session.pause()
                    val latch = CountDownLatch(handles.size)
                    shutdownResumeLatch = latch
                    shutdownResumePending.clear()
                    handles.forEach { handle ->
                        val id = runCatching { handle.infoHash().toHex().lowercase() }.getOrNull()
                        if (id == null) {
                            latch.countDown()
                        } else {
                            shutdownResumePending.add(id)
                            try {
                                handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
                            } catch (failure: Exception) {
                                finishShutdownResume(id)
                                recordDiagnostic("Resume request failed · $id · " +
                                    (failure.message ?: failure.javaClass.simpleName))
                            }
                        }
                    }
                    if (handles.isNotEmpty()) {
                        val completed = runCatching { latch.await(8, TimeUnit.SECONDS) }.getOrDefault(false)
                        if (!completed) {
                            recordDiagnostic("Shutdown resume save timed out · " +
                                shutdownResumePending.size + " torrent(s) pending")
                        }
                    }
                } finally {
                    shutdownResumePending.clear()
                    shutdownResumeLatch = null
                    runCatching { session.removeListener(resumeAlertListener) }
                    try {
                        session.stop()
                    } catch (shutdownFailure: Exception) {
                        recordDiagnostic(
                            "Native session shutdown failed: " +
                                (shutdownFailure.message ?: shutdownFailure.javaClass.simpleName)
                        )
                        throw shutdownFailure
                    } finally {
                        started = false
                    }
                }
            }
        }
    }

    fun isStarted(): Boolean = started

    private fun canonicalTorrentId(magnetUri: String): String {
        require(magnetUri.startsWith("magnet:?", ignoreCase = true)) { "Invalid magnet URI" }
        val parsed = AddTorrentParams.parseMagnetUri(magnetUri)
        val bestHash = parsed.getInfoHashes().getBest()
        val canonical = bestHash.toHex()
        require(canonical.isNotBlank()) { "Magnet does not contain a supported info hash" }
        return canonical.lowercase()
    }
}
