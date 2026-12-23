package app.mediapilot.indexer

import app.mediapilot.providers.*

/**
 * Single in-app indexer registry. Existing adapters remain in :providers while
 * migration proceeds incrementally, preserving the current search implementation.
 */
class IndexerCatalog(
    private val entries: List<IndexerDescriptor>,
    private val implementations: Map<String, TorrentProvider>,
) {
    fun descriptors(category: IndexerCategory? = null): List<IndexerDescriptor> =
        entries.filter { category == null || it.category == category }

    fun providersFor(category: IndexerCategory): List<TorrentProvider> =
        entries.asSequence()
            .filter { it.category == category && it.isFree && !it.requiresAuthentication }
            .mapNotNull { implementations[it.id] }
            .distinctBy { it.id }
            .toList()

    companion object {
        fun builtIn(): IndexerCatalog {
            val generalProviders = listOf(YtsApiProvider(), KnabenApiProvider(), PirateBayApiProvider()) +
                PublicHtmlProviders.providers()
            val adultProviders = listOf(FreeJavTorrentProvider())
            val generalDescriptors = generalProviders.flatMap { provider ->
                provider.supportedMedia.map { media ->
                    IndexerDescriptor(
                        id = provider.id,
                        displayName = provider.displayName,
                        category = if (media == MediaType.MOVIE) IndexerCategory.MOVIES else IndexerCategory.TV_SHOWS,
                        mediaType = media,
                    )
                }
            }
            val adultDescriptors = adultProviders.map { provider ->
                IndexerDescriptor(
                    id = provider.id,
                    displayName = provider.displayName,
                    category = IndexerCategory.NSFW,
                    mediaType = MediaType.MOVIE,
                )
            }
            val allProviders = generalProviders + adultProviders
            return IndexerCatalog(
                (generalDescriptors + adultDescriptors).distinctBy { "${it.id}:${it.category}" },
                allProviders.associateBy { it.id },
            )
        }
    }
}
