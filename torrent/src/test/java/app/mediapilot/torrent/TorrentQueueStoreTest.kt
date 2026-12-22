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

    @Test fun missingFileLoadsAsEmptyQueue() {
        assertTrue(TorrentQueueStore(File(temporaryFolder.root, "missing.properties")).load().isEmpty())
    }
}
