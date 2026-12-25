package app.mediapilot

internal data class TorrentServiceRetry(
    val attempt: Int,
    val delayMs: Long
)

/** Pure retry policy so recovery limits and backoff remain deterministic and testable. */
internal class TorrentServiceRecoveryPolicy(
    val maxAttempts: Int = 8,
    private val initialDelayMs: Long = 2_000L,
    private val maxDelayMs: Long = 60_000L
) {
    init {
        require(maxAttempts > 0)
        require(initialDelayMs > 0L)
        require(maxDelayMs >= initialDelayMs)
    }

    private var failures = 0

    fun nextRetry(): TorrentServiceRetry? {
        if (failures >= maxAttempts) return null
        failures += 1
        val multiplier = 1L shl (failures - 1).coerceAtMost(30)
        val delay = if (initialDelayMs > maxDelayMs / multiplier) {
            maxDelayMs
        } else {
            (initialDelayMs * multiplier).coerceAtMost(maxDelayMs)
        }
        return TorrentServiceRetry(failures, delay)
    }

    fun resetAfterHealthyPeriod() {
        failures = 0
    }

    internal fun failureCount(): Int = failures
}
