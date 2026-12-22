package app.mediapilot.torrent

import java.io.File
import java.io.FileOutputStream

/** Crash-tolerant storage for libtorrent's bencoded fast-resume data. */
class TorrentResumeStore(private val directory: File) {
    fun save(id: String, bytes: ByteArray) {
        require(id.matches(Regex("[a-fA-F0-9]+"))) { "Invalid torrent identity" }
        check(directory.exists() || directory.mkdirs()) { "Unable to create resume directory" }
        val destination = fileFor(id)
        val temporary = File(directory, destination.name + ".tmp")
        FileOutputStream(temporary).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
        if (!temporary.renameTo(destination)) {
            check(destination.delete() || !destination.exists()) { "Unable to replace old resume data" }
            check(temporary.renameTo(destination)) { "Unable to commit resume data" }
        }
    }

    fun load(id: String): ByteArray? {
        require(id.matches(Regex("[a-fA-F0-9]+"))) { "Invalid torrent identity" }
        val destination = fileFor(id)
        val temporary = File(directory, destination.name + ".tmp")
        if (!destination.isFile && temporary.isFile) {
            check(temporary.renameTo(destination)) { "Unable to recover interrupted resume write" }
        } else if (destination.isFile && temporary.exists()) {
            check(temporary.delete()) { "Unable to remove stale resume temp file" }
        }
        return destination.takeIf { it.isFile }?.readBytes()
    }

    fun delete(id: String) {
        require(id.matches(Regex("[a-fA-F0-9]+"))) { "Invalid torrent identity" }
        val destination = fileFor(id)
        val temporary = File(directory, destination.name + ".tmp")
        check(!destination.exists() || destination.delete()) { "Unable to delete resume data" }
        check(!temporary.exists() || temporary.delete()) { "Unable to delete temporary resume data" }
    }

    internal fun fileFor(id: String) = File(directory, id.lowercase() + ".resume")
}
