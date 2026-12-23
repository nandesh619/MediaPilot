package app.mediapilot.library

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportJobStoreTest {
    private fun newStore(name: String): ImportJobStore {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(name)
        return ImportJobStore(context)
    }

    private fun sampleJob(id: String = "import-test-1") = ImportJob(
        id = id,
        sourcePath = "/storage/emulated/0/Download/source.mkv",
        destinationTreeUri = "content://com.android.externalstorage.documents/tree/primary%3AMovies",
        relativePath = "Movies/Test/Test.mkv",
        sourceSizeBytes = 4096L,
        sourceModifiedAt = 123456L,
        sourceVolumeId = "primary",
        destinationVolumeId = "primary"
    )

    @Test
    fun jobSurvivesStoreCloseAndReopen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("mediapilot_import_jobs.db")
        val first = ImportJobStore(context)
        val job = sampleJob()
        first.enqueue(job)
        first.close()

        val reopened = ImportJobStore(context)
        try {
            assertEquals(job, reopened.get(job.id))
            assertEquals(listOf(job), reopened.listRecoverable())
        } finally {
            reopened.close()
        }
    }

    @Test
    fun transitionUsesExpectedStateAndRejectsStaleUpdate() {
        val store = newStore("mediapilot_import_jobs.db")
        try {
            val job = sampleJob()
            store.enqueue(job)
            assertTrue(store.transition(job.id, ImportJobState.QUEUED, ImportJobState.COPYING))
            assertFalse(store.transition(job.id, ImportJobState.QUEUED, ImportJobState.COPYING))
            assertEquals(ImportJobState.COPYING, store.get(job.id)?.state)
        } finally {
            store.close()
        }
    }

    @Test
    fun recoveryMarksInFlightJobsForReviewButKeepsQueuedJobs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("mediapilot_import_jobs.db")
        val store = ImportJobStore(context)
        try {
            val copying = sampleJob("copying-job")
            val queued = sampleJob("queued-job")
            store.enqueue(copying)
            store.enqueue(queued)
            assertTrue(store.transition(copying.id, ImportJobState.QUEUED, ImportJobState.COPYING))

            assertEquals(1, store.recoverInterruptedJobs())
            assertEquals(ImportJobState.NEEDS_REVIEW, store.get(copying.id)?.state)
            assertEquals(ImportJobState.QUEUED, store.get(queued.id)?.state)
            assertNotNull(store.get(copying.id)?.lastError)
        } finally {
            store.close()
        }
    }

    @Test
    fun retryIncrementsAttemptCount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("mediapilot_import_jobs.db")
        val store = ImportJobStore(context)
        try {
            val job = sampleJob()
            store.enqueue(job)
            assertTrue(store.transition(job.id, ImportJobState.QUEUED, ImportJobState.COPYING))
            assertTrue(store.incrementAttemptAndRetry(job.id, ImportJobState.COPYING))
            val saved = store.get(job.id)
            assertEquals(ImportJobState.RETRY_PENDING, saved?.state)
            assertEquals(1, saved?.attemptCount)
        } finally {
            store.close()
        }
    }
}
