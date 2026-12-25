package app.mediapilot.library

import android.net.Uri
import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ImportRecoveryCoordinatorIntegrationTest {
    private val context: Context get() = org.robolectric.RuntimeEnvironment.getApplication()

    @Test
    fun queuedImportWaitsForStorageThenCompletesAfterReconnect() = runBlocking<Unit> {
        val source = tempSource("movie.mkv")
        val repo = FakeRepository(jobFor(source))
        var available = false
        var moveCalls = 0
        val coordinator = ImportRecoveryCoordinator(context, repo, FakeMover { _, _, _ ->
            moveCalls++
            SafMoveResult(SafMoveStatus.MOVED, null, "verified")
        }, ImportStorageInspector { uri ->
            SafStorageStatus(uri, if (available) SafStorageState.AVAILABLE else SafStorageState.OFFLINE_OR_UNREADABLE, available, available)
        })

        val waiting = coordinator.runOnce()
        assertEquals(1, waiting.waitingForStorage)
        assertEquals(ImportJobState.NEEDS_STORAGE, repo.job.state)
        assertEquals(0, moveCalls)
        assertTrue(source.exists())

        available = true
        val completed = coordinator.runOnce()
        assertEquals(1, completed.completed)
        assertEquals(ImportJobState.COMPLETED, repo.job.state)
        assertEquals(1, moveCalls)
        assertTrue(source.exists())
        source.delete()
    }

    @Test
    fun changedSourceIsSentToReviewAndNeverMoved() = runBlocking<Unit> {
        val source = tempSource("changed.mkv")
        val repo = FakeRepository(jobFor(source).copy(sourceSizeBytes = source.length() + 1))
        var moveCalls = 0
        val summary = coordinator(repo, FakeMover { _, _, _ ->
            moveCalls++
            SafMoveResult(SafMoveStatus.MOVED, null, "unexpected")
        }).runOnce()
        assertEquals(1, summary.needsReview)
        assertEquals(ImportJobState.NEEDS_REVIEW, repo.job.state)
        assertEquals(0, moveCalls)
        assertTrue(source.exists())
        source.delete()
    }

    @Test
    fun copyFailureSchedulesRetryAndIncrementsAttempt() = runBlocking<Unit> {
        val source = tempSource("retry.mkv")
        val repo = FakeRepository(jobFor(source))
        val summary = coordinator(repo, FakeMover { _, _, _ ->
            SafMoveResult(SafMoveStatus.COPY_FAILED, null, "temporary I/O failure")
        }).runOnce()
        assertEquals(1, summary.failed)
        assertEquals(ImportJobState.RETRY_PENDING, repo.job.state)
        assertEquals(1, repo.job.attemptCount)
        assertTrue(source.exists())
        source.delete()
    }

    @Test
    fun destinationConflictRequiresReviewAndPreservesSource() = runBlocking<Unit> {
        val source = tempSource("conflict.mkv")
        val repo = FakeRepository(jobFor(source))
        val summary = coordinator(repo, FakeMover { _, _, _ ->
            SafMoveResult(SafMoveStatus.DESTINATION_EXISTS, null, "destination exists")
        }).runOnce()
        assertEquals(1, summary.needsReview)
        assertEquals(ImportJobState.NEEDS_REVIEW, repo.job.state)
        assertTrue(source.exists())
        source.delete()
    }

    private fun coordinator(repo: FakeRepository, mover: ImportFileMover) =
        ImportRecoveryCoordinator(context, repo, mover, ImportStorageInspector { uri ->
            SafStorageStatus(uri, SafStorageState.AVAILABLE, true, true)
        })

    private fun tempSource(fileName: String): File =
        File.createTempFile(fileName.substringBefore('.'), "." + fileName.substringAfterLast('.')).apply {
            writeText("sample media bytes")
        }

    private fun jobFor(file: File) = ImportJob(
        sourcePath = file.absolutePath,
        destinationTreeUri = "content://test/tree/media",
        relativePath = "Movies/" + file.name,
        sourceSizeBytes = file.length(),
        sourceModifiedAt = file.lastModified()
    )

    private class TwoJobRepository(first: ImportJob, second: ImportJob) : ImportJobRepository {
        private val jobs = linkedMapOf(first.id to first, second.id to second)
        override fun listRecoverable() = jobs.values.filter { it.state in setOf(
            ImportJobState.QUEUED, ImportJobState.RETRY_PENDING, ImportJobState.NEEDS_STORAGE, ImportJobState.NEEDS_REVIEW
        ) }
        override fun get(id: String) = jobs[id]
        override fun transition(id: String, expected: ImportJobState, next: ImportJobState, lastError: String?, destinationUri: String?): Boolean {
            val old = jobs[id] ?: return false
            if (old.state != expected || !ImportJobStateMachine.canTransition(expected, next)) return false
            jobs[id] = old.copy(state = next, lastError = lastError, destinationUri = destinationUri ?: old.destinationUri)
            return true
        }
        override fun incrementAttemptAndRetry(id: String, expected: ImportJobState, lastError: String?): Boolean {
            val old = jobs[id] ?: return false
            if (old.state != expected) return false
            jobs[id] = old.copy(state = ImportJobState.RETRY_PENDING, attemptCount = old.attemptCount + 1, lastError = lastError)
            return true
        }
    }

    private class FakeMover(
        private val action: suspend (File, Uri, String) -> SafMoveResult
    ) : ImportFileMover {
        override suspend fun moveVerified(sourceFile: File, destinationTreeUri: Uri, relativePath: String) =
            action(sourceFile, destinationTreeUri, relativePath)
    }

    private class FakeRepository(initial: ImportJob) : ImportJobRepository {
        var job: ImportJob = initial

        override fun listRecoverable() =
            if (job.state in setOf(ImportJobState.QUEUED, ImportJobState.RETRY_PENDING, ImportJobState.NEEDS_STORAGE, ImportJobState.NEEDS_REVIEW)) listOf(job) else emptyList()

        override fun get(id: String): ImportJob? = job.takeIf { it.id == id }

        override fun transition(id: String, expected: ImportJobState, next: ImportJobState, lastError: String?, destinationUri: String?): Boolean {
            if (job.id != id || job.state != expected || !ImportJobStateMachine.canTransition(expected, next)) return false
            job = job.copy(state = next, lastError = lastError, destinationUri = destinationUri ?: job.destinationUri, updatedAt = System.currentTimeMillis())
            return true
        }

        override fun incrementAttemptAndRetry(id: String, expected: ImportJobState, lastError: String?): Boolean {
            if (job.id != id || job.state != expected || !ImportJobStateMachine.canTransition(expected, ImportJobState.RETRY_PENDING)) return false
            job = job.copy(state = ImportJobState.RETRY_PENDING, attemptCount = job.attemptCount + 1, lastError = lastError, updatedAt = System.currentTimeMillis())
            return true
        }
    }
}
