package app.mediapilot.providers

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderSearchCoordinatorTest {
    @Test
    fun providerFailureDoesNotStopOtherProvider() = runBlocking {
        val good = object : TorrentProvider {
            override val id = "good"
            override val displayName = "Good"
            override val supportedMedia = setOf(MediaType.MOVIE)
            override suspend fun search(query: MediaQuery) = listOf(
                ProviderResult(id, "Example.2026.1080p", magnetUri = "magnet:?xt=urn:btih:abc")
            )
        }
        val bad = object : TorrentProvider {
            override val id = "bad"
            override val displayName = "Bad"
            override val supportedMedia = setOf(MediaType.MOVIE)
            override suspend fun search(query: MediaQuery): List<ProviderResult> {
                error("simulated provider failure")
            }
        }
        val events = ProviderSearchCoordinator(listOf(good, bad))
            .search(MediaQuery("Example", 2026, MediaType.MOVIE)).toList()
        assertTrue(events.any { it is ProviderSearchEvent.Results && it.providerId == "good" })
        assertTrue(events.any {
            it is ProviderSearchEvent.Finished && it.providerId == "bad" &&
                it.status.health == ProviderHealth.UNAVAILABLE
        })
    }

    @Test
    fun disabledProvidersAreNotQueried() = runBlocking {
        var called = false
        val provider = object : TorrentProvider {
            override val id = "disabled"
            override val displayName = "Disabled"
            override val supportedMedia = setOf(MediaType.MOVIE)
            override suspend fun search(query: MediaQuery): List<ProviderResult> {
                called = true
                return emptyList()
            }
        }
        ProviderSearchCoordinator(listOf(provider))
            .search(MediaQuery("Example", mediaType = MediaType.MOVIE), emptySet()).toList()
        assertEquals(false, called)
    }
    @Test
    fun unrecognisedProviderResponseIsDegraded() = runBlocking {
        val provider = object : TorrentProvider {
            override val id = "layout-changed"
            override val displayName = "Layout changed"
            override val supportedMedia = setOf(MediaType.MOVIE)
            override suspend fun search(query: MediaQuery): List<ProviderResult> {
                throw ProviderResponseValidationException(displayName)
            }
        }
        val events = ProviderSearchCoordinator(listOf(provider))
            .search(MediaQuery("Example", mediaType = MediaType.MOVIE)).toList()
        val status = events.filterIsInstance<ProviderSearchEvent.Finished>().single().status
        assertEquals(ProviderHealth.DEGRADED, status.health)
        assertTrue(status.lastError.orEmpty().contains("unrecognised"))
    }

    @Test
    fun cloudflareChallengeIsReportedAsBlocked() = runBlocking {
        val blocked = object : TorrentProvider {
            override val id = "blocked"
            override val displayName = "Blocked"
            override val supportedMedia = setOf(MediaType.MOVIE)
            override suspend fun search(query: MediaQuery): List<ProviderResult> {
                throw CloudflareChallengeException(displayName)
            }
        }
        val events = ProviderSearchCoordinator(listOf(blocked))
            .search(MediaQuery("Example", mediaType = MediaType.MOVIE)).toList()
        val status = events.filterIsInstance<ProviderSearchEvent.Finished>().single().status
        assertEquals(ProviderHealth.BLOCKED, status.health)
        assertTrue(status.lastError.orEmpty().contains("Cloudflare"))
    }

    @Test
    fun identicalReleaseIsDeduplicatedAcrossProviders() = runBlocking {
        fun provider(id: String) = object : TorrentProvider {
            override val id = id
            override val displayName = id
            override val supportedMedia = setOf(MediaType.MOVIE)
            override suspend fun search(query: MediaQuery) = listOf(
                ProviderResult(id, "Example.2026.1080p", magnetUri = "magnet:?xt=urn:btih:abcdef123456")
            )
        }
        val events = ProviderSearchCoordinator(listOf(provider("one"), provider("two")))
            .search(MediaQuery("Example", 2026, MediaType.MOVIE)).toList()
        val results = events.filterIsInstance<ProviderSearchEvent.Results>().flatMap { it.results }
        assertEquals(1, results.size)
        assertEquals(2, events.filterIsInstance<ProviderSearchEvent.Finished>().size)
    }

}
