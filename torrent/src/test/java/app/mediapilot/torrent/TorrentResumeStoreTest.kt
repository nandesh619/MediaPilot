package app.mediapilot.torrent

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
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

    @Test fun deletesResumeData() {
        val store = TorrentResumeStore(File(temporaryFolder.root, "resume"))
        store.save("abcdef012345", byteArrayOf(1, 2, 3))

        store.delete("abcdef012345")

        assertNull(store.load("abcdef012345"))
    }
}
