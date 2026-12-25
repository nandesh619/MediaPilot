package app.mediapilot.library

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ImportJobStoreStabilityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun freshStore(): ImportJobStore {
        context.deleteDatabase("mediapilot_import_jobs.db")
        return ImportJobStore(context)
    }

    private fun job(id: String, state: ImportJobState = ImportJobState.QUEUED) = ImportJob(
        id = id,
        sourcePath = "/tmp/$id.mkv",
        destinationTreeUri = "content://test/tree/media",
        relativePath = "Movies/$id.mkv",
        state = state,
        sourceSizeBytes = 1234,
        sourceModifiedAt = 5678
    )

    @Test fun repeatedCompletedTorrentScanDoesNotCreateDuplicateImportJob() {
        val store = freshStore()
        try {
            assertTrue(store.enqueueIfAbsent(job("stable-file-id")))
            assertFalse(store.enqueueIfAbsent(job("stable-file-id")))
            assertEquals(1, store.listRecoverable().size)
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_import_jobs.db")
        }
    }

    @Test fun staleWorkerCannotOverwriteNewerJobState() {
        val store = freshStore()
        try {
            store.enqueue(job("compare-and-set"))
            assertTrue(store.transition("compare-and-set", ImportJobState.QUEUED, ImportJobState.COPYING))
            assertFalse(store.transition("compare-and-set", ImportJobState.QUEUED, ImportJobState.FAILED))
            assertEquals(ImportJobState.COPYING, store.get("compare-and-set")?.state)
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_import_jobs.db")
        }
    }

    @Test fun startupMovesInterruptedJobsToRetryPendingWithoutTouchingSourceRecord() {
        val store = freshStore()
        try {
            listOf(ImportJobState.COPYING, ImportJobState.VERIFYING, ImportJobState.FINALIZING)
                .forEach { state -> store.enqueue(job("interrupted-${state.name}", state = ImportJobState.QUEUED)) }
            store.transition("interrupted-COPYING", ImportJobState.QUEUED, ImportJobState.COPYING)
            store.transition("interrupted-VERIFYING", ImportJobState.QUEUED, ImportJobState.COPYING)
            store.transition("interrupted-VERIFYING", ImportJobState.COPYING, ImportJobState.VERIFYING)
            store.transition("interrupted-FINALIZING", ImportJobState.QUEUED, ImportJobState.COPYING)
            store.transition("interrupted-FINALIZING", ImportJobState.COPYING, ImportJobState.VERIFYING)
            store.transition("interrupted-FINALIZING", ImportJobState.VERIFYING, ImportJobState.FINALIZING)

            assertEquals(3, store.recoverInterruptedJobs())
            listOf("interrupted-COPYING", "interrupted-VERIFYING", "interrupted-FINALIZING").forEach { id ->
                val recovered = store.get(id)!!
                assertEquals(ImportJobState.RETRY_PENDING, recovered.state)
                assertEquals("/tmp/$id.mkv", recovered.sourcePath)
            }
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_import_jobs.db")
        }
    }

    @Test fun failedCopyRetryIncrementsAttemptAndPersistsRetryState() {
        val store = freshStore()
        try {
            store.enqueue(job("retry-job"))
            assertTrue(store.transition("retry-job", ImportJobState.QUEUED, ImportJobState.COPYING))
            assertTrue(store.incrementAttemptAndRetry("retry-job", ImportJobState.COPYING))
            val saved = store.get("retry-job")!!
            assertEquals(ImportJobState.RETRY_PENDING, saved.state)
            assertEquals(1, saved.attemptCount)
            assertTrue(saved.retryAfterAt > System.currentTimeMillis())
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_import_jobs.db")
        }
    }

    @Test fun retryDeadlineAndErrorSurviveStoreReopen() {
        val store = freshStore()
        store.enqueue(job("retry-persist"))
        store.transition("retry-persist", ImportJobState.QUEUED, ImportJobState.COPYING)
        store.incrementAttemptAndRetry("retry-persist", ImportJobState.COPYING, "USB temporarily disconnected")
        val expected = store.get("retry-persist")!!
        store.close()

        val reopened = ImportJobStore(context)
        try {
            val saved = reopened.get("retry-persist")!!
            assertEquals(expected.retryAfterAt, saved.retryAfterAt)
            assertEquals("USB temporarily disconnected", saved.lastError)
        } finally {
            reopened.close()
            context.deleteDatabase("mediapilot_import_jobs.db")
        }
    }

    @Test fun fifthFailedAttemptMovesJobToNeedsReview() {
        val store = freshStore()
        try {
            store.enqueue(job("five-failures"))
            repeat(5) { index ->
                val state = if (index == 0) ImportJobState.QUEUED else ImportJobState.RETRY_PENDING
                assertTrue(store.transition("five-failures", state, ImportJobState.COPYING))
                assertTrue(store.incrementAttemptAndRetry("five-failures", ImportJobState.COPYING, "failure $index"))
            }
            val saved = store.get("five-failures")!!
            assertEquals(5, saved.attemptCount)
            assertEquals(ImportJobState.NEEDS_REVIEW, saved.state)
            assertEquals(0L, saved.retryAfterAt)
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_import_jobs.db")
        }
    }

    @Test fun metadataAndDestinationPathSurviveStoreReopen() {
        val store = freshStore()
        store.enqueue(job("metadata-job"))
        assertTrue(store.updateMetadataJson("metadata-job", "{\"tmdb_id\":123}"))
        assertTrue(store.updateQueuedRelativePath("metadata-job", "Movies/Resolved Title (2024).mkv"))
        store.close()

        val reopened = ImportJobStore(context)
        try {
            val saved = reopened.get("metadata-job")!!
            assertEquals("{\"tmdb_id\":123}", saved.metadataJson)
            assertEquals("Movies/Resolved Title (2024).mkv", saved.relativePath)
        } finally {
            reopened.close()
            context.deleteDatabase("mediapilot_import_jobs.db")
        }
    }
}
