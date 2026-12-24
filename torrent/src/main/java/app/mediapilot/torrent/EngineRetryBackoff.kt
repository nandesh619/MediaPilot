package app.mediapilot.torrent

/** Bounded exponential retry schedule for transient native-engine failures. */
class EngineRetryBackoff(
    private val initialDelayMillis: Long = 2_000L,
    private val maximumDelayMillis: Long = 60_000L
) {
    init {
        require(initialDelayMillis > 0L)
        require(maximumDelayMillis >= initialDelayMillis)
    }

    private var currentDelayMillis = initialDelayMillis

    @Synchronized
    fun nextDelayMillis(): Long {
        val result = currentDelayMillis
        currentDelayMillis = if (currentDelayMillis >= maximumDelayMillis / 2L) {
            maximumDelayMillis
        } else {
            (currentDelayMillis * 2L).coerceAtMost(maximumDelayMillis)
        }
        return result
    }

    @Synchronized
    fun reset() {
        currentDelayMillis = initialDelayMillis
    }
}
