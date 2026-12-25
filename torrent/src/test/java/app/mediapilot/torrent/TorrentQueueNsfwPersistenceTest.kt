package app.mediapilot.torrent

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class TorrentQueueNsfwPersistenceTest {
    @Test fun nsfwClassificationSurvivesQueueReload() {
        val directory = createTempDir(prefix = "mediapilot-queue-test")
        try {
            val store = TorrentQueueStore(File(directory, "queue.properties"))
            store.upsert(TorrentQueueEntry(
                id = "0123456789abcdef",
                magnetUri = "magnet:?xt=urn:btih:0123456789abcdef",
                saveDirectory = File(directory, "downloads").absolutePath,
                isNsfw = true
            ))
            assertEquals(true, store.load().single().isNsfw)
        } finally {
            directory.deleteRecursively()
        }
    }
}
