package app.mediapilot.server

import java.util.ArrayDeque

/** Process-local login throttle. Buckets are keyed by the connecting peer address. */
class MediaPilotLoginRateLimiter(
    private val maxFailures: Int = 8,
    private val windowMillis: Long = 15 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val failures = LinkedHashMap<String, ArrayDeque<Long>>()

    @Synchronized
    fun retryAfterMillis(key: String): Long? {
        val now = clock()
        val attempts = bucket(key, now)
        if (attempts.size < maxFailures) return null
        return (attempts.first() + windowMillis - now).coerceAtLeast(1L)
    }

    @Synchronized
    fun recordFailure(key: String) {
        val now = clock()
        bucket(key, now).addLast(now)
        while (failures.size > MAX_BUCKETS) failures.remove(failures.keys.first())
    }

    @Synchronized
    fun recordSuccess(key: String) {
        failures.remove(key)
    }

    private fun bucket(key: String, now: Long): ArrayDeque<Long> {
        val attempts = failures.getOrPut(key) { ArrayDeque() }
        while (attempts.isNotEmpty() && now - attempts.first() >= windowMillis) attempts.removeFirst()
        if (attempts.isEmpty()) failures.remove(key)
        return failures.getOrPut(key) { ArrayDeque() }
    }

    companion object {
        private const val MAX_BUCKETS = 2048
        val processWide = MediaPilotLoginRateLimiter()
    }
}
