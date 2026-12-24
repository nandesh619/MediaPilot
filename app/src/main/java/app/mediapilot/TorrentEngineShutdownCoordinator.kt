package app.mediapilot

/**
 * Serializes process-wide torrent engine ownership across Android Service recreation.
 *
 * The native stop call runs off the main thread and may outlive the Service instance.
 * A replacement engine must not be created until that shutdown thread has exited.
 */
internal class TorrentEngineShutdownCoordinator {
    private var shutdownThread: Thread? = null

    @Synchronized
    fun registerShutdown(thread: Thread): Boolean {
        val current = shutdownThread
        if (current != null && current.isAlive) return false
        shutdownThread = thread
        return true
    }

    fun awaitPreviousShutdown(timeoutMs: Long): Boolean {
        require(timeoutMs >= 0L) { "Shutdown wait timeout cannot be negative" }
        val previous = synchronized(this) { shutdownThread } ?: return true
        if (previous !== Thread.currentThread()) previous.join(timeoutMs)
        val finished = !previous.isAlive
        if (finished) completeShutdown(previous)
        return finished
    }

    @Synchronized
    fun completeShutdown(thread: Thread) {
        if (shutdownThread === thread) shutdownThread = null
    }
}
