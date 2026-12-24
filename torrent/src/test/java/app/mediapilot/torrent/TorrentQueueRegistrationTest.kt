package app.mediapilot.torrent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TorrentQueueRegistrationTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun canonical(magnet: String): String =
        magnet.substringAfter("btih:").substringBefore('&').lowercase()

    @Test
    fun queueWriteFailureNeverActivatesNativeTorrent() {
        val committed = mutableListOf<TorrentQueueEntry>()
        var activated = false
        val registration = TorrentQueueRegistration(
            canonicalId = ::canonical,
            load = { committed.toList() },
            upsert = { throw IllegalStateException("simulated disk failure") },
            remove = { id -> committed.removeAll { it.id == id } },
            isActive = { false },
            activate = { activated = true }
        )

        assertThrows(IllegalStateException::class.java) {
            registration.register(
                "magnet:?xt=urn:btih:abc123",
                File(temporaryFolder.root, "downloads")
            )
        }
        assertTrue(committed.isEmpty())
        assertFalse(activated)
    }

    @Test
    fun duplicateMagnetWithDifferentTrackersUsesOneQueueRowAndOneNativeActivation() {
        val committed = mutableListOf<TorrentQueueEntry>()
        val active = mutableSetOf<String>()
        var activations = 0
        val registration = TorrentQueueRegistration(
            canonicalId = ::canonical,
            load = { committed.toList() },
            upsert = { entry ->
                committed.removeAll { it.id.equals(entry.id, true) }
                committed.add(entry)
            },
            remove = { id -> committed.removeAll { it.id.equals(id, true) } },
            isActive = { it in active },
            activate = { entry -> activations++; active += entry.id }
        )
        val downloads = File(temporaryFolder.root, "downloads")

        val first = registration.register(
            "magnet:?xt=urn:btih:ABC123&dn=Movie&tr=udp%3A%2F%2Ftracker.one",
            downloads
        )
        val second = registration.register(
            "magnet:?xt=urn:btih:abc123&dn=Movie&tr=udp%3A%2F%2Ftracker.two",
            downloads
        )

        assertEquals("abc123", first)
        assertEquals(first, second)
        assertEquals(1, committed.size)
        assertEquals(1, activations)
    }

    @Test
    fun failedNativeActivationKeepsCommittedQueueIntentForRestart() {
        val committed = mutableListOf<TorrentQueueEntry>()
        val registration = TorrentQueueRegistration(
            canonicalId = ::canonical,
            load = { committed.toList() },
            upsert = { committed.add(it) },
            remove = { id -> committed.removeAll { it.id == id } },
            isActive = { false },
            activate = { throw IllegalStateException("native engine unavailable") }
        )

        assertThrows(IllegalStateException::class.java) {
            registration.register(
                "magnet:?xt=urn:btih:restart123",
                File(temporaryFolder.root, "downloads")
            )
        }

        assertEquals(1, committed.size)
        assertEquals("restart123", committed.single().id)
    }

    @Test
    fun restartRestorePlanDeduplicatesCanonicalHashesAndPrefersCanonicalRow() {
        val legacy = TorrentQueueEntry(
            "legacy-id",
            "magnet:?xt=urn:btih:abc123&dn=Old",
            "/downloads/legacy",
            paused = false,
            addedAtEpochMillis = 1L
        )
        val canonical = TorrentQueueEntry(
            "abc123",
            "magnet:?xt=urn:btih:abc123&dn=New",
            "/downloads/canonical",
            paused = true,
            addedAtEpochMillis = 2L
        )

        val restorePlan = canonicalTorrentQueueEntries(
            listOf(legacy, canonical),
            ::canonical
        )

        assertEquals(1, restorePlan.size)
        assertEquals("abc123", restorePlan.single().id)
        assertEquals("/downloads/canonical", restorePlan.single().saveDirectory)
        assertTrue(restorePlan.single().paused)
    }
}
