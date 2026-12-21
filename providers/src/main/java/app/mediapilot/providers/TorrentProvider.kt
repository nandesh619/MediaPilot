package app.mediapilot.providers

/** Implementations are independent; one provider failure must not fail the whole search. */
interface TorrentProvider {
    val id: String
    val displayName: String
    val supportedMedia: Set<MediaType>
    suspend fun search(query: MediaQuery): List<ProviderResult>
}
