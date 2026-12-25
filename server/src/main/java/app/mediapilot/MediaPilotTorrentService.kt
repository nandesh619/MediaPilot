package app.mediapilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.app.PendingIntent
import android.os.Build
import android.os.IBinder
import android.net.Uri
import androidx.core.app.NotificationCompat
import app.mediapilot.logging.MediaPilotLogStore
import app.mediapilot.library.ImportJobStore
import app.mediapilot.library.CompletedTorrentImportEnqueuer
import app.mediapilot.library.CompletedImportJobStore
import app.mediapilot.library.SafStorageAccess
import app.mediapilot.library.ImportRecoveryCoordinator
import app.mediapilot.library.MediaFilenameParser
import app.mediapilot.library.MediaImportPlanner
import app.mediapilot.library.MediaImportPlanStatus
import app.mediapilot.library.LibraryCatalogStore
import app.mediapilot.library.NsfwClassification
import app.mediapilot.library.LibraryCatalogItem
import app.mediapilot.library.CatalogAvailability
import app.mediapilot.tmdb.TmdbClient
import app.mediapilot.tmdb.TmdbMediaType
import org.json.JSONArray
import org.json.JSONObject
import app.mediapilot.torrent.MediaPilotTorrentEngine
import app.mediapilot.torrent.TorrentQueueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-lifetime owner for the libtorrent session. The Activity only observes
 * and calls this engine; leaving or recreating a Compose screen cannot destroy it.
 */
class MediaPilotTorrentService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var foregroundActive = false
    private lateinit var importJobStore: ImportJobStore
    private val subtitleProcessingMutex = Mutex()

    override fun onCreate() {
        super.onCreate()
        MediaPilotLogStore(this).record("INFO", "TORRENT_SERVICE", "Torrent service created")
        MediaPilotLogStore(this).record("INFO", "IMPORT", "Import recovery coordinator initialized")
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        foregroundActive = true
        importJobStore = ImportJobStore(this)
        val importRecovery = ImportRecoveryCoordinator(this, importJobStore)
        val completedImportEnqueuer = CompletedTorrentImportEnqueuer(
            CompletedImportJobStore { job -> importJobStore.enqueueIfAbsent(job) }
        )
        serviceScope.launch {
            // A previous Service instance may still be shutting down libtorrent on
            // its dedicated thread. Never construct a replacement SessionManager
            // until that owner has completed shutdown and released the process slot.
            val previousShutdownFinished = withContext(Dispatchers.IO) {
                shutdownCoordinator.awaitPreviousShutdown(SERVICE_SHUTDOWN_WAIT_MS)
            }
            if (!previousShutdownFinished) {
                updateNotificationText(
                    "Torrent engine shutdown is still running. Restart MediaPilot after it finishes."
                )
                return@launch
            }
            val currentEngine = synchronized(MediaPilotTorrentService::class.java) {
                if (engine != null) null else MediaPilotTorrentEngine(
                    queueStore = TorrentQueueStore(java.io.File(filesDir, "torrent-queue.properties")),
                    resumeStore = app.mediapilot.torrent.TorrentResumeStore(java.io.File(filesDir, "torrent-resume"))
                ).also { engine = it }
            }
            if (currentEngine == null) {
                updateNotificationText(
                    "Previous torrent engine did not shut down cleanly. A second native session was blocked."
                )
                return@launch
            }

            // Recover the journal once. The engine itself can then be restarted after
            // transient start/monitoring failures without reopening the SQLite store.
            try {
                importJobStore.recoverInterruptedJobs()
                // Identify queued media before recovery moves files. Also revisit
                // completed jobs so a missing/late TMDB key never loses catalogue metadata.
                planQueuedImports()
                MediaPilotLogStore(this@MediaPilotTorrentService).record("INFO", "IMPORT", "Interrupted import recovery started")
                val summary = importRecovery.runOnce()
                MediaPilotLogStore(this@MediaPilotTorrentService).record("INFO", "IMPORT", "Interrupted import recovery completed · ${summary.failed} failed · ${summary.needsReview} need review")
                registerCompletedImports()
                if (summary.needsReview > 0 || summary.failed > 0) {
                    updateNotificationText("Import recovery: ${summary.needsReview} need review, ${summary.failed} retrying")
                }
            } catch (failure: Exception) {
                MediaPilotLogStore(this@MediaPilotTorrentService).record("ERROR", "IMPORT", "Initial import recovery failed: ${failure.javaClass.simpleName}")
                updateNotificationText("Import recovery needs attention: " +
                    (failure.message ?: failure.javaClass.simpleName))
            }

            val recoveryPolicy = TorrentServiceRecoveryPolicy()
            var lastResumeSaveAt = 0L
            var lastImportRecoveryAt = System.currentTimeMillis()
            var lastLoggedStorageState = ""
            var healthySince = 0L
            var lastLoggedEngineDiagnostic = ""
            while (currentCoroutineContext().isActive) {
                try {
                    currentEngine.start()
                    MediaPilotLogStore(this@MediaPilotTorrentService).record("INFO", "TORRENT_ENGINE", "Native torrent engine started")
                    healthySince = System.currentTimeMillis()
                    while (currentCoroutineContext().isActive) {
                        val torrents = currentEngine.snapshots()
                        val newestDiagnostic = currentEngine.diagnostics().firstOrNull().orEmpty()
                        if (newestDiagnostic.isNotBlank() && newestDiagnostic != lastLoggedEngineDiagnostic) {
                            MediaPilotLogStore(this@MediaPilotTorrentService).recordIfChanged("WARN", "TORRENT_ENGINE", newestDiagnostic)
                            lastLoggedEngineDiagnostic = newestDiagnostic
                        }
                        val activeDownloads = torrents.count { !it.paused && !it.finished }
                        val keepIdle = getSharedPreferences("mediapilot", MODE_PRIVATE)
                            .getBoolean(KEEP_IDLE_SERVICE_PREF, false)
                        if (activeDownloads > 0 || keepIdle) {
                            if (!foregroundActive) {
                                startForeground(NOTIFICATION_ID, buildNotification())
                                foregroundActive = true
                            }
                            updateDownloadNotification(torrents)
                        } else if (foregroundActive) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            foregroundActive = false
                        }
                        val now = System.currentTimeMillis()
                        if (now - healthySince >= HEALTHY_RESET_INTERVAL_MS) {
                            recoveryPolicy.resetAfterHealthyPeriod()
                        }
                        if (now - lastResumeSaveAt >= RESUME_SAVE_INTERVAL_MS) {
                            currentEngine.saveResumeData()
                            lastResumeSaveAt = now
                        }
                        if (now - lastImportRecoveryAt >= IMPORT_RECOVERY_INTERVAL_MS) {
                            // Do not release a completed torrent until every payload file
                            // has a durable import journal entry. If storage is not selected
                            // or is offline, keep the completed torrent and its data intact.
                            runCatching {
                                val selectedTree = getSharedPreferences("mediapilot_library", MODE_PRIVATE)
                                    .getString("library_tree_uri", null)
                                if (!selectedTree.isNullOrBlank()) {
                                    val treeUri = Uri.parse(selectedTree)
                                    val storageStatus = SafStorageAccess.inspectTree(this@MediaPilotTorrentService, treeUri)
                                    val storageState = storageStatus.state.name.lowercase()
                                    if (storageState != lastLoggedStorageState) {
                                        MediaPilotLogStore(this@MediaPilotTorrentService).record(
                                            if (storageStatus.isAvailable) "INFO" else "WARN",
                                            "STORAGE", "Selected library storage state changed: $storageState"
                                        )
                                        lastLoggedStorageState = storageState
                                    }
                                    // Queue against the saved tree even while it is offline. Once the
                                    // journal is durable, release the torrent handle so it cannot seed.
                                    currentEngine.snapshots().filter { it.finished }.forEach { snapshot ->
                                        val completed = currentEngine.completedDownload(snapshot.id) ?: return@forEach
                                        val queued = runCatching {
                                            completedImportEnqueuer.enqueue(
                                                completed.id, completed.name, completed.directory, treeUri, completed.isNsfw
                                            )
                                        }.getOrElse { failure ->
                                            // A payload that cannot be journaled must not seed indefinitely.
                                            currentEngine.pause(completed.id)
                                            MediaPilotLogStore(this@MediaPilotTorrentService).record(
                                                "ERROR", "IMPORT", "Completed payload could not be journaled; torrent paused: ${failure.javaClass.simpleName}"
                                            )
                                            return@forEach
                                        }
                                        if (queued >= 0) {
                                            MediaPilotLogStore(this@MediaPilotTorrentService).record(
                                                "INFO", "IMPORT", "Completed payload journaled; releasing torrent without seeding"
                                            )
                                            currentEngine.releaseCompletedDownload(completed.id)
                                            updateNotificationText("Import queued · ${completed.name}")
                                        }
                                    }
                                } else {
                                    // No destination has been selected yet. Pause finished torrents
                                    // rather than leaving them active in a seeding state.
                                    currentEngine.snapshots().filter { it.finished && !it.paused }.forEach { snapshot ->
                                        currentEngine.pause(snapshot.id)
                                    }
                                    if (lastLoggedStorageState != "not_configured") {
                                        MediaPilotLogStore(this@MediaPilotTorrentService).record(
                                            "WARN", "STORAGE", "Library storage is not configured; completed torrents paused"
                                        )
                                        lastLoggedStorageState = "not_configured"
                                    }
                                }
                                planQueuedImports()
                                importRecovery.runOnce().also { summary ->
                                    MediaPilotLogStore(this@MediaPilotTorrentService).record("INFO", "IMPORT", "Periodic import recovery completed · ${summary.failed} failed · ${summary.needsReview} need review")
                                }
                                registerCompletedImports()
                            }.onFailure { recoveryFailure ->
                                MediaPilotLogStore(this@MediaPilotTorrentService).record("ERROR", "IMPORT", "Periodic import recovery failed: ${recoveryFailure.javaClass.simpleName}")
                                updateNotificationText("Import recovery needs attention: " +
                                    (recoveryFailure.message ?: recoveryFailure.javaClass.simpleName))
                            }
                            lastImportRecoveryAt = now
                        }
                        delay(MONITOR_INTERVAL_MS)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // Keep the service in the foreground while recovering. Do not
                    // create another engine/session; retry the same owner instance.
                    if (!foregroundActive) {
                        startForeground(NOTIFICATION_ID, buildNotification())
                        foregroundActive = true
                    }
                    val detail = failure.message ?: failure.javaClass.simpleName
                    MediaPilotLogStore(this@MediaPilotTorrentService).record("ERROR", "TORRENT_ENGINE", "Engine loop failure: $detail")
                    currentEngine.recordServiceDiagnostic("Engine loop failure: $detail")
                    updateNotificationText("Torrent engine recovering: $detail")
                    // Tear down a partially failed session before retrying start().
                    // stop() resets the engine's started flag even if native shutdown reports an error.
                    runCatching { currentEngine.stop() }
                        .onFailure { stopFailure ->
                            val shutdownDetail = stopFailure.message ?: stopFailure.javaClass.simpleName
                            currentEngine.recordServiceDiagnostic("Recovery shutdown warning: $shutdownDetail")
                            updateNotificationText("Torrent recovery shutdown warning: $shutdownDetail")
                        }
                    val retry = recoveryPolicy.nextRetry()
                    if (retry == null) {
                        val terminal = "Torrent engine recovery stopped after " + recoveryPolicy.maxAttempts +
                            " failed attempts. Restart the download service to try again."
                        currentEngine.recordServiceDiagnostic(terminal)
                        android.util.Log.e("MediaPilotTorrentService", terminal, failure)
                        updateNotificationText(terminal)
                        break
                    }
                    updateNotificationText(
                        "Torrent engine recovery attempt " + retry.attempt + "/" + recoveryPolicy.maxAttempts +
                            " in " + (retry.delayMs / 1000) + "s: " + detail
                    )
                    delay(retry.delayMs)
                }
            }
        }
    }


    private suspend fun planQueuedImports() {
        val pendingJobs = importJobStore.listJobsNeedingMetadata()
        if (pendingJobs.isEmpty()) return
        MediaPilotLogStore(this).record("INFO", "IMPORT", "Media identification started · ${pendingJobs.size} queued jobs")
        val apiKey = getSharedPreferences("mediapilot", MODE_PRIVATE)
            .getString("tmdb_api_key", "").orEmpty().trim()
        val client = TmdbClient()

        pendingJobs.forEach { job ->
            val fileName = job.sourcePath.substringAfterLast('/').substringAfterLast('\\')
            val parsed = MediaFilenameParser.parse(fileName)
            try {
                val parsedTitle = parsed.title?.takeIf { it.isNotBlank() }
                val plan = if (parsed.kind == app.mediapilot.library.ParsedMediaKind.UNKNOWN ||
                    parsedTitle == null
                ) {
                    MediaImportPlanner.plan(job.relativePath, parsed, emptyList(), isNsfw = job.isNsfw)
                } else {
                    // Keep valid media jobs pending until a key is configured. This
                    // allows a later Settings update to identify already-imported files.
                    if (apiKey.isBlank()) return@forEach
                    val mediaType = if (parsed.kind == app.mediapilot.library.ParsedMediaKind.MOVIE) {
                        TmdbMediaType.MOVIE
                    } else {
                        TmdbMediaType.TV
                    }
                    val results = client.search(apiKey, parsedTitle, mediaType, includeAdult = job.isNsfw)
                    val episodes = if (
                        mediaType == TmdbMediaType.TV &&
                        parsed.kind == app.mediapilot.library.ParsedMediaKind.EPISODE
                    ) {
                        val series = app.mediapilot.library.MediaIdentityResolver.resolve(parsed, results).selected
                        val seasonNumber = parsed.season
                        if (series != null && seasonNumber != null) {
                            client.getSeasonEpisodes(apiKey, series.tmdbId, seasonNumber)
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                    MediaImportPlanner.plan(job.relativePath, parsed, results, episodes, isNsfw = job.isNsfw)
                }

                if (plan.status == MediaImportPlanStatus.READY &&
                    job.state in setOf(
                        app.mediapilot.library.ImportJobState.QUEUED,
                        app.mediapilot.library.ImportJobState.RETRY_PENDING,
                        app.mediapilot.library.ImportJobState.NEEDS_STORAGE
                    )
                ) {
                    importJobStore.updateQueuedRelativePath(job.id, plan.relativePath)
                }
                val metadata = JSONObject().apply {
                    put("status", plan.status.name)
                    put("relative_path", plan.relativePath)
                    put("tmdb_id", plan.tmdbId ?: JSONObject.NULL)
                    put("media_type", plan.mediaType ?: JSONObject.NULL)
                    put("title", plan.displayTitle ?: parsedTitle.orEmpty())
                    put("year", plan.year ?: JSONObject.NULL)
                    put("season", plan.season ?: JSONObject.NULL)
                    put("episodes", JSONArray(plan.episodes))
                    put("review_reason", plan.reviewReason ?: JSONObject.NULL)
                    put("catalogued", false)
                }
                importJobStore.updateMetadataJson(job.id, metadata.toString())
            } catch (failure: Exception) {
                MediaPilotLogStore(this).record("ERROR", "IMPORT", "Media identification failed: ${failure.javaClass.simpleName}")
                updateNotificationText("Media identification will retry: " +
                    (failure.message ?: failure.javaClass.simpleName))
            }
        }
    }

    private suspend fun registerCompletedImports() {
        val catalog = LibraryCatalogStore(this)
        val subtitleCoordinator = app.mediapilot.library.SubtitleImportCoordinator(this)
        try {
            importJobStore.listCompletedJobs().forEach { job ->
                val metadata = runCatching { JSONObject(job.metadataJson ?: return@forEach) }
                    .getOrNull() ?: return@forEach
                if (metadata.optString("status") != MediaImportPlanStatus.READY.name) return@forEach
                val tmdbId = metadata.optInt("tmdb_id", -1).takeIf { it > 0 } ?: return@forEach
                val mediaType = metadata.optString("media_type")
                    .takeIf { it == "movie" || it == "tv" } ?: return@forEach
                val destinationUri = job.destinationUri ?: return@forEach
                if (!metadata.optBoolean("catalogued")) {
                    val episode = metadata.optJSONArray("episodes")?.optInt(0) ?: 0
                    val seasonNumber = metadata.optInt("season", -1).takeIf { it >= 0 } ?: 0
                    val itemId = if (mediaType == "movie") {
                        "movie:$tmdbId:${job.id}"
                    } else {
                        "tv:$tmdbId:$seasonNumber:$episode:${job.id}"
                    }
                    catalog.upsert(LibraryCatalogItem(
                        id = itemId,
                        tmdbId = tmdbId,
                        mediaType = mediaType,
                        title = metadata.optString("title"),
                        year = metadata.optInt("year", -1).takeIf { it > 0 },
                        relativePath = job.relativePath,
                        documentUri = destinationUri,
                        volumeId = job.destinationVolumeId,
                        availability = CatalogAvailability.AVAILABLE,
                        nsfwClassification = if (job.isNsfw) NsfwClassification.NSFW else NsfwClassification.SAFE
                    ))
                    metadata.put("catalogued", true)
                    importJobStore.updateMetadataJson(job.id, metadata.toString())
                }

                // Subtitle work is independent of media import/cataloguing. It is
                // retried on a bounded schedule and never changes the completed job.
                if (!subtitleCoordinator.isConfigured()) return@forEach
                val previousStatus = metadata.optString("subtitle_status")
                if (previousStatus == "saved" || previousStatus == "already_exists") return@forEach
                val lastAttempt = metadata.optLong("subtitle_attempted_at", 0L)
                val retryDelay = if (previousStatus == "failed") SUBTITLE_FAILURE_RETRY_MS
                    else SUBTITLE_NO_MATCH_RETRY_MS
                if (lastAttempt > 0L && System.currentTimeMillis() - lastAttempt < retryDelay) return@forEach

                // Persist the attempt marker before launching network work. This keeps
                // the 30-second torrent monitor loop free of subtitle HTTP latency and
                // prevents duplicate jobs if the monitor runs again immediately.
                metadata.put("subtitle_attempted_at", System.currentTimeMillis())
                metadata.put("subtitle_status", "processing")
                importJobStore.updateMetadataJson(job.id, metadata.toString())
                serviceScope.launch {
                    subtitleProcessingMutex.withLock {
                    val result = withTimeoutOrNull(SUBTITLE_PROCESS_TIMEOUT_MS) {
                        subtitleCoordinator.process(job, metadata)
                    } ?: app.mediapilot.library.SubtitleImportStatus.FAILED
                    metadata.put("subtitle_status", when (result) {
                        app.mediapilot.library.SubtitleImportStatus.SAVED -> "saved"
                        app.mediapilot.library.SubtitleImportStatus.ALREADY_EXISTS -> "already_exists"
                        app.mediapilot.library.SubtitleImportStatus.NO_MATCH -> "no_match"
                        app.mediapilot.library.SubtitleImportStatus.FAILED -> "failed"
                        app.mediapilot.library.SubtitleImportStatus.NOT_CONFIGURED -> "not_configured"
                    })
                    metadata.put("subtitle_attempted_at", System.currentTimeMillis())
                    runCatching { importJobStore.updateMetadataJson(job.id, metadata.toString()) }
                    MediaPilotLogStore(this@MediaPilotTorrentService).record(
                        if (result == app.mediapilot.library.SubtitleImportStatus.FAILED) "WARN" else "INFO",
                        "SUBTITLES", "Subtitle processing: ${result.name.lowercase()}"
                    )
                    }
                }
            }
        } finally {
            catalog.close()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        MediaPilotLogStore(this).record("INFO", "TORRENT_SERVICE", "Torrent service stopping")
        val scopeJob = serviceScope.coroutineContext[kotlinx.coroutines.Job]
        // Stop new monitor/save calls before taking the engine mutex for shutdown.
        scopeJob?.cancel()
        val currentEngine = engine
        if (::importJobStore.isInitialized && scopeJob != null) {
            // Close the journal only after its recovery coroutine has completed.
            scopeJob.invokeOnCompletion { importJobStore.close() }
        } else if (::importJobStore.isInitialized) {
            importJobStore.close()
        }
        if (currentEngine != null) {
            // Never block Android's main thread in Service.onDestroy(). Keep shutdown
            // on a dedicated thread so fast-resume alerts can be collected without ANR risk.
            val shutdownThread = Thread({
                try {
                    val stopped = runCatching {
                        runBlocking(Dispatchers.IO) {
                            withTimeoutOrNull(SERVICE_SHUTDOWN_TIMEOUT_MS) {
                                currentEngine.stop()
                                true
                            } ?: false
                        }
                    }.getOrElse { failure ->
                        android.util.Log.e(
                            "MediaPilotTorrentService",
                            "Torrent engine shutdown failed",
                            failure
                        )
                        false
                    }
                    if (stopped) {
                        synchronized(MediaPilotTorrentService::class.java) {
                            if (engine === currentEngine) engine = null
                        }
                    } else {
                        android.util.Log.e(
                            "MediaPilotTorrentService",
                            "Torrent engine shutdown did not complete within the bounded timeout; " +
                                "retaining the engine reference and blocking replacement sessions"
                        )
                    }
                } finally {
                    shutdownCoordinator.completeShutdown(Thread.currentThread())
                }
            }, "MediaPilot-engine-shutdown").apply {
                isDaemon = false
            }
            if (shutdownCoordinator.registerShutdown(shutdownThread)) {
                shutdownThread.start()
            } else {
                android.util.Log.e(
                    "MediaPilotTorrentService",
                    "A previous torrent shutdown is still registered; refusing overlapping shutdown"
                )
            }
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun updateDownloadNotification(torrents: List<app.mediapilot.torrent.TorrentSnapshot>) {
        val currentEngine = engine ?: return
        val downloading = torrents.count { !it.paused && !it.finished }
        val rate = currentEngine.downloadRateBytesPerSecond()
        val text = if (downloading > 0) "$downloading active · ${formatRate(rate)}"
            else if (torrents.isNotEmpty()) "No active downloads · ${torrents.size} in queue"
            else "Ready for downloads"
        updateNotificationText(text)
    }

    private fun formatRate(bytesPerSecond: Long): String = when {
        bytesPerSecond >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0))
        bytesPerSecond >= 1024L -> String.format(java.util.Locale.US, "%.0f KB/s", bytesPerSecond / 1024.0)
        else -> "$bytesPerSecond B/s"
    }

    private fun updateNotificationText(text: String) {
        val openApp = PendingIntent.getActivity(this, 4103,
            Intent().setClassName(packageName, "app.mediapilot.MainActivity").apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MediaPilot · Downloading in background")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\nDownloads continue when you leave MediaPilot."))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MediaPilot · Downloading in background")
            .setContentText("Starting torrent engine…")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MediaPilot downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Keeps user-requested torrent downloads running" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "mediapilot_downloads"
        private const val NOTIFICATION_ID = 4102
        private const val MONITOR_INTERVAL_MS = 1_000L
        private const val RESUME_SAVE_INTERVAL_MS = 60_000L
        private const val IMPORT_RECOVERY_INTERVAL_MS = 30_000L
        private const val SUBTITLE_FAILURE_RETRY_MS = 6 * 60 * 60 * 1000L
        private const val SUBTITLE_NO_MATCH_RETRY_MS = 24 * 60 * 60 * 1000L
        private const val SUBTITLE_PROCESS_TIMEOUT_MS = 60_000L
        private const val HEALTHY_RESET_INTERVAL_MS = 30_000L
        private const val SERVICE_SHUTDOWN_TIMEOUT_MS = 10_000L
        private const val SERVICE_SHUTDOWN_WAIT_MS = 30_000L
        const val KEEP_IDLE_SERVICE_PREF = "keep_torrent_service_idle"

        private val shutdownCoordinator = TorrentEngineShutdownCoordinator()

        @Volatile
        var engine: MediaPilotTorrentEngine? = null
            private set
    }
}
