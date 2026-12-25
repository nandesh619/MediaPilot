package app.mediapilot.library

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class CompletedTorrentImportEnqueuerTest {
    @Test
    fun enqueuesAllReadableFilesWithStableIdsAndTorrentScopedPaths() {
        val root = Files.createTempDirectory("mediapilot-complete").toFile()
        try {
            val movie = File(root, "Movie.mkv").apply { writeText("video") }
            File(root, "Subs").mkdir()
            File(root, "Subs/en.srt").writeText("subtitle")
            val jobs = linkedMapOf<String, ImportJob>()
            val enqueuer = CompletedTorrentImportEnqueuer(
                CompletedImportJobStore { job -> jobs.putIfAbsent(job.id, job) == null }
            )

            val first = enqueuer.enqueue("abc123", "A Movie: 2026", root, Uri.parse("content://tree/library"))
            val second = enqueuer.enqueue("abc123", "A Movie: 2026", root, Uri.parse("content://tree/library"))

            assertEquals(2, first)
            assertEquals(0, second)
            assertEquals(2, jobs.size)
            assertTrue(jobs.values.any { it.sourcePath == movie.absolutePath })
            assertTrue(jobs.values.all { it.relativePath.startsWith("A Movie 2026/") })
            assertTrue(jobs.values.all { it.destinationTreeUri == "content://tree/library" })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun emptyDirectoryIsRejectedSoTorrentIsNotReleasedWithoutImportJobs() {
        val root = Files.createTempDirectory("mediapilot-empty").toFile()
        try {
            val enqueuer = CompletedTorrentImportEnqueuer(CompletedImportJobStore { true })
            val failure = runCatching {
                enqueuer.enqueue("abc123", "Empty", root, Uri.parse("content://tree/library"))
            }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
        } finally {
            root.deleteRecursively()
        }
    }
}
