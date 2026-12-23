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

    @Test fun categorySelectionDoesNotLeakAcrossGroups() {
        val movie = FakeProvider("movie-index", "Movie Index", setOf(MediaType.MOVIE))
        val tv = FakeProvider("tv-index", "TV Index", setOf(MediaType.TV))
        val adult = FakeProvider("adult-index", "Adult Index", setOf(MediaType.MOVIE))
        val catalog = IndexerCatalog(
            listOf(
                IndexerDescriptor("movie-index", "Movie Index", IndexerCategory.MOVIES, MediaType.MOVIE),
                IndexerDescriptor("tv-index", "TV Index", IndexerCategory.TV_SHOWS, MediaType.TV),
                IndexerDescriptor("adult-index", "Adult Index", IndexerCategory.NSFW, MediaType.MOVIE),
            ),
            listOf(movie, tv, adult).associateBy { it.id },
        )
        assertEquals(listOf("movie-index"), catalog.providersFor(IndexerCategory.MOVIES).map { it.id })
        assertEquals(listOf("tv-index"), catalog.providersFor(IndexerCategory.TV_SHOWS).map { it.id })
        assertEquals(listOf("adult-index"), catalog.providersFor(IndexerCategory.NSFW).map { it.id })
    }

    @Test fun adultSourcesNeverAppearInNormalMovieGroup() {
        val adult = FakeProvider("adult-index", "Adult Index", setOf(MediaType.MOVIE))
        val catalog = IndexerCatalog(
            listOf(IndexerDescriptor("adult-index", "Adult Index", IndexerCategory.NSFW, MediaType.MOVIE)),
            mapOf(adult.id to adult),
        )
        assertTrue(catalog.providersFor(IndexerCategory.MOVIES).isEmpty())
        assertEquals(1, catalog.providersFor(IndexerCategory.NSFW).size)
    }

    @Test fun apiCategoryParsingIsExplicit() {
        assertEquals(IndexerCategory.NSFW, IndexerCategory.fromApi("nsfw"))
        assertEquals(IndexerCategory.MOVIES, IndexerCategory.fromApi("movie"))
        assertEquals(IndexerCategory.TV_SHOWS, IndexerCategory.fromApi("tv"))
        assertNull(IndexerCategory.fromApi("unknown"))
    }
}
