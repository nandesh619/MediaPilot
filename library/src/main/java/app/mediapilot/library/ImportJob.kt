package app.mediapilot.library

import java.util.UUID

enum class ImportJobState {
    QUEUED,
    COPYING,
    VERIFYING,
    FINALIZING,
    COMPLETED,
    RETRY_PENDING,
    NEEDS_STORAGE,
    NEEDS_REVIEW,
    FAILED
}

/**
 * Durable description of one media import. Source and destination are recorded
 * before any file operation starts so an interrupted import is never forgotten.
 */
data class ImportJob(
    val id: String = UUID.randomUUID().toString(),
    val sourcePath: String,
    val destinationTreeUri: String,
    val relativePath: String,
    val state: ImportJobState = ImportJobState.QUEUED,
    val sourceSizeBytes: Long,
    val sourceModifiedAt: Long,
    val sourceVolumeId: String? = null,
    val destinationVolumeId: String? = null,
    val destinationUri: String? = null,
    val attemptCount: Int = 0,
    val retryAfterAt: Long = 0L,
    val lastError: String? = null,
    val metadataJson: String? = null,
    val isNsfw: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt
)

object ImportJobStateMachine {
    private val transitions = mapOf(
        ImportJobState.QUEUED to setOf(
            ImportJobState.COPYING, ImportJobState.NEEDS_STORAGE, ImportJobState.FAILED
        ),
        ImportJobState.COPYING to setOf(
            ImportJobState.VERIFYING, ImportJobState.RETRY_PENDING,
            ImportJobState.NEEDS_STORAGE, ImportJobState.NEEDS_REVIEW, ImportJobState.FAILED
        ),
        ImportJobState.VERIFYING to setOf(
            ImportJobState.FINALIZING, ImportJobState.RETRY_PENDING,
            ImportJobState.NEEDS_STORAGE, ImportJobState.NEEDS_REVIEW, ImportJobState.FAILED
        ),
        ImportJobState.FINALIZING to setOf(
            ImportJobState.COMPLETED, ImportJobState.RETRY_PENDING, ImportJobState.NEEDS_REVIEW, ImportJobState.FAILED
        ),
        ImportJobState.RETRY_PENDING to setOf(
            ImportJobState.COPYING, ImportJobState.NEEDS_STORAGE,
            ImportJobState.NEEDS_REVIEW, ImportJobState.FAILED
        ),
        ImportJobState.NEEDS_STORAGE to setOf(
            ImportJobState.RETRY_PENDING, ImportJobState.NEEDS_REVIEW, ImportJobState.FAILED
        ),
        // A recovery verifier may confirm that finalization completed before the crash.
        ImportJobState.NEEDS_REVIEW to setOf(
            ImportJobState.RETRY_PENDING, ImportJobState.COMPLETED, ImportJobState.FAILED
        ),
        ImportJobState.COMPLETED to emptySet(),
        ImportJobState.FAILED to emptySet()
    )

    fun canTransition(from: ImportJobState, to: ImportJobState): Boolean =
        to in transitions.getValue(from)

    /**
     * In-flight jobs can safely retry through the digest-reconciling mover.
     * If source cleanup already happened before the crash, the coordinator sees
     * the missing source and escalates to NEEDS_REVIEW without touching destination.
     */
    fun recoveryStateAfterProcessDeath(state: ImportJobState): ImportJobState? =
        when (state) {
            ImportJobState.COPYING,
            ImportJobState.VERIFYING,
            ImportJobState.FINALIZING -> ImportJobState.RETRY_PENDING
            else -> null
        }
}
