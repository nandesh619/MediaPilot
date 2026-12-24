package app.mediapilot.indexer

import app.mediapilot.providers.*

/**
 * One shared in-app indexer registry. Every enabled public provider belongs to
 * the same pool; media compatibility is handled by each provider adapter.
 */
class IndexerCatalog(
    private val entries: List<IndexerDescriptor>,
    private val implementations: Map<String, TorrentProvider>,
) {
    /** The optional argument is retained for source compatibility; it never partitions providers. */
    fun descriptors(category: IndexerCategory? = null): List<IndexerDescriptor> =
        entries.distinctBy { it.id }

    /** Returns the same unified provider pool for every legacy category argument. */
    fun providersFor(category: IndexerCategory): List<TorrentProvider> = providers()

    fun providers(): List<TorrentProvider> = entries.asSequence()
        .filter { it.isFree && !it.requiresAuthentication }
        .mapNotNull { implementations[it.id] }
        .distinctBy { it.id }
        .toList()

    companion object {
        fun builtIn(): IndexerCatalog {
            val generalProviders = listOf(YtsApiProvider(), KnabenApiProvider(), PirateBayApiProvider()) +
                PublicHtmlProviders.providers()
            val adultProviders = listOf(FreeJavTorrentProvider())
            val allProviders = (generalProviders + adultProviders).distinctBy { it.id }
            val descriptors = allProviders.map { provider ->
                IndexerDescriptor(
                    id = provider.id,
                    displayName = provider.displayName,
                    category = IndexerCategory.ALL,
                    // Retained as descriptive metadata only; search uses the provider's declared support.
                    mediaType = provider.supportedMedia.first(),
                )
            }
            return IndexerCatalog(descriptors, allProviders.associateBy { it.id })
        }
    }
}
