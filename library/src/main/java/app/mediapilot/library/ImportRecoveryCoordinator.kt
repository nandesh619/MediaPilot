package app.mediapilot.library

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Drives durable import jobs and safely retries work after storage returns.
 *
 * Jobs interrupted while copying/finalizing are deliberately left in NEEDS_REVIEW:
 * a previous run may have completed a rename or source cleanup before its journal
 * update. Those jobs must be reconciled explicitly rather than blindly replayed.
 */
class ImportRecoveryCoordinator(
    private val context: Context,
    private val store: ImportJobStore,
    private val mover: SafMediaFileMover = SafMediaFileMover(context)
) {
    private val runMutex = Mutex()

    suspend fun runOnce(): ImportRecoverySummary = runMutex.withLock {
        var completed = 0
        var waitingForStorage = 0
        var needsReview = 0
        var failed = 0

        store.listRecoverable().forEach { job ->
            when (job.state) {
                ImportJobState.NEEDS_REVIEW -> needsReview++
                ImportJobState.QUEUED,
                ImportJobState.RETRY_PENDING,
                ImportJobState.NEEDS_STORAGE -> {
                    val status = SafStorageAccess.inspectTree(
                        context, Uri.parse(job.destinationTreeUri)
                    )
                    if (!status.isAvailable) {
                        if (job.state != ImportJobState.NEEDS_STORAGE) {
                            store.transition(
                                job.id, job.state, ImportJobState.NEEDS_STORAGE,
                                lastError = "Destination storage unavailable: ${status.state}"
                            )
                        }
                        waitingForStorage++
                        return@forEach
                    }

                    if (job.state == ImportJobState.NEEDS_STORAGE &&
                        !store.transition(
                            job.id, ImportJobState.NEEDS_STORAGE, ImportJobState.RETRY_PENDING,
                            lastError = null
                        )
                    ) return@forEach

                    val current = store.get(job.id) ?: return@forEach
                    if (current.state !in setOf(ImportJobState.QUEUED, ImportJobState.RETRY_PENDING)) {
                        return@forEach
                    }
                    if (!store.transition(current.id, current.state, ImportJobState.COPYING)) {
                        return@forEach
                    }

                    val source = File(current.sourcePath)
                    if (!source.exists() || !source.isFile || !source.canRead()) {
                        store.transition(
                            current.id, ImportJobState.COPYING, ImportJobState.NEEDS_REVIEW,
                            lastError = "Import source is missing or unreadable; source was not removed."
                        )
                        needsReview++
                        return@forEach
                    }
                    if (source.length() != current.sourceSizeBytes ||
                        source.lastModified() != current.sourceModifiedAt
                    ) {
                        store.transition(
                            current.id, ImportJobState.COPYING, ImportJobState.NEEDS_REVIEW,
                            lastError = "Import source changed since the job was queued; source was retained."
                        )
                        needsReview++
                        return@forEach
                    }

                    val result = try {
                        mover.moveVerified(
                            source, Uri.parse(current.destinationTreeUri), current.relativePath
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        store.incrementAttemptAndRetry(current.id, ImportJobState.COPYING)
                        failed++
                        return@forEach
                    }

                    when (result.status) {
                        SafMoveStatus.MOVED -> {
                            val advanced = store.transition(
                                current.id, ImportJobState.COPYING, ImportJobState.VERIFYING
                            ) && store.transition(
                                current.id, ImportJobState.VERIFYING, ImportJobState.FINALIZING,
                                destinationUri = result.destinationUri?.toString()
                            ) && store.transition(
                                current.id, ImportJobState.FINALIZING, ImportJobState.COMPLETED
                            )
                            if (advanced) completed++ else needsReview++
                        }
                        SafMoveStatus.DESTINATION_UNAVAILABLE -> {
                            store.transition(
                                current.id, ImportJobState.COPYING, ImportJobState.NEEDS_STORAGE,
                                lastError = result.detail
                            )
                            waitingForStorage++
                        }
                        SafMoveStatus.SOURCE_MISSING,
                        SafMoveStatus.DESTINATION_EXISTS,
                        SafMoveStatus.VERIFICATION_FAILED,
                        SafMoveStatus.FINALIZE_FAILED,
                        SafMoveStatus.SOURCE_DELETE_FAILED -> {
                            store.transition(
                                current.id, ImportJobState.COPYING, ImportJobState.NEEDS_REVIEW,
                                lastError = result.detail,
                                destinationUri = result.destinationUri?.toString()
                            )
                            needsReview++
                        }
                        SafMoveStatus.COPY_FAILED -> {
                            store.incrementAttemptAndRetry(current.id, ImportJobState.COPYING)
                            failed++
                        }
                    }
                }
                else -> Unit
            }
        }
        ImportRecoverySummary(completed, waitingForStorage, needsReview, failed)
    }
}

data class ImportRecoverySummary(
    val completed: Int,
    val waitingForStorage: Int,
    val needsReview: Int,
    val failed: Int
)
