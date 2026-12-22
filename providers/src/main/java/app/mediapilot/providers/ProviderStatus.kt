package app.mediapilot.providers

enum class ProviderHealth { UNKNOWN, HEALTHY, DEGRADED, BLOCKED, UNAVAILABLE }

data class ProviderStatus(
    val providerId: String,
    val health: ProviderHealth = ProviderHealth.UNKNOWN,
    val consecutiveFailures: Int = 0,
    val lastSuccessEpochMillis: Long? = null,
    val lastError: String? = null,
)
