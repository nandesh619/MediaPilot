package app.mediapilot.torrent

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TorrentResumeStoreTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun savesAndLoadsResumeBytes() {
        val store = TorrentResumeStore(File(temporaryFolder.root, "resume"))
        val bytes = byteArrayOf(100, 4, 105, 49, 101)

        store.save("abcdef012345", bytes)

        assertArrayEquals(bytes, store.load("abcdef012345"))
    }

    @Test fun recoversInterruptedResumeWriteWhenPrimaryIsMissing() {
        val directory = File(temporaryFolder.root, "resume")
        assertTrue(directory.mkdirs())
        val temporary = File(directory, "abcdef012345.resume.tmp")
        val bytes = byteArrayOf(100, 4, 105, 49, 101)
        temporary.writeBytes(bytes)

        val store = TorrentResumeStore(directory)

        assertArrayEquals(bytes, store.load("abcdef012345"))
        assertTrue(File(directory, "abcdef012345.resume").isFile)
        assertFalse(temporary.exists())
    }

    @Test fun discardsEmptyCommittedResumeSnapshot() {
        val directory = File(temporaryFolder.root, "resume")
        assertTrue(directory.mkdirs())
        val committed = File(directory, "abcdef012345.resume")
        assertTrue(committed.createNewFile())

        val store = TorrentResumeStore(directory)

        assertNull(store.load("abcdef012345"))
        assertFalse(committed.exists())
    }

    @Test fun prefersCommittedSnapshotAndRemovesStaleTemporaryFile() {
        val directory = File(temporaryFolder.root, "resume")
        val store = TorrentResumeStore(directory)
        val committedBytes = byteArrayOf(1, 2, 3)
        store.save("abcdef012345", committedBytes)
        val temporary = File(directory, "abcdef012345.resume.tmp")
        temporary.writeBytes(byteArrayOf(9, 9, 9))

        assertArrayEquals(committedBytes, store.load("abcdef012345"))
        assertFalse(temporary.exists())
    }

    @Test fun deleteRemovesCommittedAndTemporarySnapshots() {
        val directory = File(temporaryFolder.root, "resume")
        val store = TorrentResumeStore(directory)
        store.save("abcdef012345", byteArrayOf(1, 2, 3))
        val temporary = File(directory, "abcdef012345.resume.tmp")
        temporary.writeBytes(byteArrayOf(4, 5, 6))

        store.delete("abcdef012345")

        assertFalse(File(directory, "abcdef012345.resume").exists())
        assertFalse(temporary.exists())
        assertNull(store.load("abcdef012345"))
    }

    @Test fun deletesResumeData() {
        val store = TorrentResumeStore(File(temporaryFolder.root, "resume"))
        store.save("abcdef012345", byteArrayOf(1, 2, 3))

        store.delete("abcdef012345")

        assertNull(store.load("abcdef012345"))
    }
}
