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
interface ImportJobRepository {
    fun listRecoverable(): List<ImportJob>
    fun get(id: String): ImportJob?
    fun transition(
        id: String,
        expected: ImportJobState,
        next: ImportJobState,
        lastError: String? = null,
        destinationUri: String? = null
    ): Boolean
    fun incrementAttemptAndRetry(id: String, expected: ImportJobState, lastError: String? = null): Boolean
}

fun interface ImportStorageInspector {
    fun inspect(treeUri: Uri): SafStorageStatus
}

interface ImportFileMover {
    suspend fun moveVerified(sourceFile: File, destinationTreeUri: Uri, relativePath: String): SafMoveResult
}

class ImportRecoveryCoordinator(
    private val context: Context,
    private val store: ImportJobRepository,
    private val mover: ImportFileMover = SafMediaFileMover(context),
    private val storageInspector: ImportStorageInspector = ImportStorageInspector { uri ->
        SafStorageAccess.inspectTree(context, uri)
    }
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
                    val status = try {
                        storageInspector.inspect(Uri.parse(job.destinationTreeUri))
                    } catch (error: Exception) {
                        store.transition(
                            job.id, job.state, ImportJobState.NEEDS_STORAGE,
                            lastError = "Could not inspect destination storage: ${error.message ?: error.javaClass.simpleName}"
                        )
                        waitingForStorage++
                        return@forEach
                    }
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
                        failed++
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
                        // Recheck the queued snapshot immediately before handing the file to the mover.
                        if (!source.exists() || !source.isFile || !source.canRead() ||
                            source.length() != current.sourceSizeBytes || source.lastModified() != current.sourceModifiedAt
                        ) {
                            store.transition(
                                current.id, ImportJobState.COPYING, ImportJobState.NEEDS_REVIEW,
                                lastError = "Import source changed immediately before copy; source was retained."
                            )
                            needsReview++
                            return@forEach
                        }
                        mover.moveVerified(
                            source, Uri.parse(current.destinationTreeUri), current.relativePath
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        store.incrementAttemptAndRetry(current.id, ImportJobState.COPYING, error.message ?: error.javaClass.simpleName)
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
                            store.incrementAttemptAndRetry(current.id, ImportJobState.COPYING, result.detail)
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
