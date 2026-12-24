package app.mediapilot.indexer

import app.mediapilot.providers.MediaType
import app.mediapilot.providers.MediaQuery
import app.mediapilot.providers.ProviderResult
import app.mediapilot.providers.TorrentProvider
import org.junit.Assert.*
import org.junit.Test

class IndexerCatalogTest {
    private class FakeProvider(
        override val id: String,
        override val displayName: String,
        override val supportedMedia: Set<MediaType>,
    ) : TorrentProvider {
        override suspend fun search(query: MediaQuery): List<ProviderResult> = emptyList()
    }

    @Test fun everyLegacyCategoryReturnsTheSameUnifiedPool() {
        val movie = FakeProvider("movie-index", "Movie Index", setOf(MediaType.MOVIE))
        val tv = FakeProvider("tv-index", "TV Index", setOf(MediaType.TV))
        val adult = FakeProvider("adult-index", "Adult Index", setOf(MediaType.MOVIE))
        val catalog = IndexerCatalog(
            listOf(
                IndexerDescriptor("movie-index", "Movie Index", IndexerCategory.ALL, MediaType.MOVIE),
                IndexerDescriptor("tv-index", "TV Index", IndexerCategory.ALL, MediaType.TV),
                IndexerDescriptor("adult-index", "Adult Index", IndexerCategory.ALL, MediaType.MOVIE),
            ),
            listOf(movie, tv, adult).associateBy { it.id },
        )
        val expected = listOf("movie-index", "tv-index", "adult-index")
        assertEquals(expected, catalog.providersFor(IndexerCategory.ALL).map { it.id })
        assertEquals(expected, catalog.providers().map { it.id })
        assertEquals(3, catalog.descriptors().size)
    }

    @Test fun duplicateDescriptorsCollapseToOneProvider() {
        val provider = FakeProvider("shared", "Shared", setOf(MediaType.MOVIE, MediaType.TV))
        val catalog = IndexerCatalog(
            listOf(
                IndexerDescriptor("shared", "Shared", IndexerCategory.ALL, MediaType.MOVIE),
                IndexerDescriptor("shared", "Shared", IndexerCategory.ALL, MediaType.TV),
            ),
            mapOf(provider.id to provider),
        )
        assertEquals(1, catalog.providers().size)
        assertEquals(1, catalog.descriptors().size)
    }

    @Test fun legacyApiCategoriesResolveToAll() {
        listOf("all", "movie", "tv", "nsfw").forEach {
            assertEquals(IndexerCategory.ALL, IndexerCategory.fromApi(it))
        }
        assertNull(IndexerCategory.fromApi("unknown"))
    }
}
