package app.mediapilot.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Collections

class ProviderSearchCoordinator(
    private val providers: List<TorrentProvider>,
    private val timeoutMillis: Long = 8_000,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    init { require(timeoutMillis > 0) { "timeoutMillis must be positive" } }

    fun search(
        query: MediaQuery,
        enabledProviderIds: Set<String> = providers.map { it.id }.toSet(),
    ): Flow<ProviderSearchEvent> = channelFlow {
        val seenReleaseKeys = Collections.synchronizedSet(mutableSetOf<String>())
        val eligible = providers
            .filter { it.id in enabledProviderIds && query.mediaType in it.supportedMedia }
            .distinctBy { it.id }

        supervisorScope {
            eligible.forEach { provider ->
                launch {
                    try {
                        val results = withTimeout(timeoutMillis) {
                            withContext(dispatcher) { provider.search(query) }
                        }
                        val normalized = results
                            .filter { it.providerId == provider.id }
                            .distinctBy { releaseIdentity(it) }
                            .filter { seenReleaseKeys.add(releaseIdentity(it)) }
                        if (normalized.isNotEmpty()) {
                            send(ProviderSearchEvent.Results(provider.id, normalized))
                        }
                        send(ProviderSearchEvent.Finished(
                            provider.id,
                            ProviderStatus(
                                providerId = provider.id,
                                health = ProviderHealth.HEALTHY,
                                lastSuccessEpochMillis = System.currentTimeMillis(),
                            ),
                        ))
                    } catch (timeout: TimeoutCancellationException) {
                        send(ProviderSearchEvent.Finished(
                            provider.id,
                            ProviderStatus(
                                providerId = provider.id,
                                health = ProviderHealth.DEGRADED,
                                consecutiveFailures = 1,
                                lastError = "Provider timed out",
                            ),
                        ))
                    } catch (invalid: ProviderResponseValidationException) {
                        send(ProviderSearchEvent.Finished(provider.id, ProviderStatus(
                            providerId = provider.id,
                            health = ProviderHealth.DEGRADED,
                            consecutiveFailures = 1,
                            lastError = invalid.message,
                        )))
                    } catch (blocked: CloudflareChallengeException) {
                        send(ProviderSearchEvent.Finished(
                            provider.id,
                            ProviderStatus(
                                providerId = provider.id,
                                health = ProviderHealth.BLOCKED,
                                consecutiveFailures = 1,
                                lastError = blocked.message,
                            ),
                        ))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Throwable) {
                        send(ProviderSearchEvent.Finished(
                            provider.id,
                            ProviderStatus(
                                providerId = provider.id,
                                health = ProviderHealth.UNAVAILABLE,
                                consecutiveFailures = 1,
                                lastError = failure.message ?: failure::class.java.simpleName,
                            ),
                        ))
                    }
                }
            }
        }
    }
}

private fun releaseIdentity(result: ProviderResult): String {
    val hash = result.infoHash?.lowercase()?.takeIf { it.isNotBlank() } ?: result.magnetUri?.let { magnet ->
        Regex("urn:btih:([a-zA-Z0-9]+)", RegexOption.IGNORE_CASE).find(magnet)?.groupValues?.getOrNull(1)?.lowercase()
    }
    if (!hash.isNullOrBlank()) return "hash:$hash"
    val torrent = result.torrentUrl?.substringBefore('?')?.trimEnd('/')?.lowercase()
    if (!torrent.isNullOrBlank()) return "url:$torrent"
    return "magnet:" + result.magnetUri.orEmpty().substringBefore('&').lowercase()
}
