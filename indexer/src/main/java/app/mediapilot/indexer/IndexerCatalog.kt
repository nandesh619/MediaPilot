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
            val providers = listOf(YtsApiProvider(), KnabenApiProvider(), PirateBayApiProvider()) +
                PublicHtmlProviders.providers()
            val descriptors = providers.flatMap { provider ->
                provider.supportedMedia.map { media ->
                    IndexerDescriptor(
                        id = provider.id,
                        displayName = provider.displayName,
                        category = if (media == MediaType.MOVIE) IndexerCategory.MOVIES else IndexerCategory.TV_SHOWS,
                        mediaType = media,
                    )
                }
            }.distinctBy { "${it.id}:${it.category}" }
            return IndexerCatalog(descriptors, providers.associateBy { it.id })
        }
    }
}
