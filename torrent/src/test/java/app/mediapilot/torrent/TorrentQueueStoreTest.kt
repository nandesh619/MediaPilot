package app.mediapilot.torrent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class TorrentQueueStoreTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun persistsAndReloadsQueueEntries() {
        val file = File(temporaryFolder.root, "queue.properties")
        val store = TorrentQueueStore(file)
        val entry = TorrentQueueEntry(
            id = "abc123",
            magnetUri = "magnet:?xt=urn:btih:abc123&dn=Example",
            saveDirectory = File(temporaryFolder.root, "downloads/abc123").absolutePath,
            paused = true,
            addedAtEpochMillis = 123456L
        )

        store.upsert(entry)

        assertEquals(listOf(entry), TorrentQueueStore(file).load())
    }

    @Test fun upsertReplacesExistingEntryWithSameId() {
        val store = TorrentQueueStore(File(temporaryFolder.root, "queue.properties"))
        store.upsert(TorrentQueueEntry("id", "magnet:?xt=urn:btih:id", "/downloads/id", false, 1L))
        store.upsert(TorrentQueueEntry("id", "magnet:?xt=urn:btih:id", "/downloads/id", true, 2L))

        val entries = store.load()
        assertEquals(1, entries.size)
        assertTrue(entries.single().paused)
        assertEquals(2L, entries.single().addedAtEpochMillis)
    }

    @Test fun removeIsCaseInsensitiveAndSurvivesReload() {
        val file = File(temporaryFolder.root, "queue.properties")
        val store = TorrentQueueStore(file)
        store.upsert(TorrentQueueEntry("AbC", "magnet:?xt=urn:btih:abc", "/downloads/abc"))

        store.remove("abc")

        assertTrue(TorrentQueueStore(file).load().isEmpty())
        assertFalse(file.readText().contains("magnet:?"))
    }

    @Test fun malformedQueueCountFailsLoudlyInsteadOfLookingEmpty() {
        val file = File(temporaryFolder.root, "queue.properties")
        file.writeText("torrent.0.id=abc123\\n")
        try {
            TorrentQueueStore(file).load()
            fail("Expected malformed queue to be rejected")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("count"))
        }
    }

    @Test fun recoversCommittedTempWhenPrimaryQueueIsMissing() {
        val file = File(temporaryFolder.root, "queue.properties")
        val temp = File(temporaryFolder.root, "queue.properties.tmp")
        val store = TorrentQueueStore(file)
        store.upsert(TorrentQueueEntry("recover-me", "magnet:?xt=urn:btih:recoverme", "/downloads/recover-me"))
        temp.writeText(file.readText())
        assertTrue(file.delete())

        val recovered = TorrentQueueStore(file).load()

        assertEquals("recover-me", recovered.single().id)
        assertTrue(file.isFile)
        assertFalse(temp.exists())
    }

    @Test fun upsertTreatsTorrentIdsCaseInsensitively() {
        val file = File(temporaryFolder.root, "queue.properties")
        val store = TorrentQueueStore(file)
        store.upsert(TorrentQueueEntry("AbC123", "magnet:?xt=urn:btih:abc123", "/downloads/old", false, 1L))

        store.upsert(TorrentQueueEntry("abc123", "magnet:?xt=urn:btih:abc123", "/downloads/new", true, 2L))

        val entries = TorrentQueueStore(file).load()
        assertEquals(1, entries.size)
        assertEquals("abc123", entries.single().id)
        assertEquals("/downloads/new", entries.single().saveDirectory)
        assertTrue(entries.single().paused)
    }

    @Test fun failedQueueWritePreservesPreviouslyCommittedEntry() {
        val file = File(temporaryFolder.root, "queue.properties")
        val store = TorrentQueueStore(file)
        val original = TorrentQueueEntry("original", "magnet:?xt=urn:btih:original", "/downloads/original")
        store.upsert(original)

        // Obstruct the temp path after the primary file is committed. The next
        // write must fail safely without changing the last committed queue.
        val tempAsDirectory = File(temporaryFolder.root, "queue.properties.tmp")
        assertTrue(tempAsDirectory.mkdir())
        assertTrue(File(tempAsDirectory, "keep").createNewFile())
        try {
            store.upsert(TorrentQueueEntry("new", "magnet:?xt=urn:btih:new", "/downloads/new"))
            fail("Expected the queue write to fail")
        } catch (expected: IllegalStateException) {
            // Recovery refuses to delete an unexpected non-empty temp directory.
        }

        // Read the committed primary directly: store.load() intentionally attempts
        // temp recovery and would encounter the obstruction created above.
        val committed = java.util.Properties().apply {
            file.inputStream().use { load(it) }
        }
        assertEquals("1", committed.getProperty("count"))
        assertEquals("original", committed.getProperty("torrent.0.id"))
        assertEquals("magnet:?xt=urn:btih:original", committed.getProperty("torrent.0.magnet"))
        assertEquals("/downloads/original", committed.getProperty("torrent.0.directory"))
    }

    @Test fun missingFileLoadsAsEmptyQueue() {
        assertTrue(TorrentQueueStore(File(temporaryFolder.root, "missing.properties")).load().isEmpty())
    }
}
