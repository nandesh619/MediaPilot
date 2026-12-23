package app.mediapilot.indexer

import app.mediapilot.providers.MediaType

data class IndexerDescriptor(
    val id: String,
    val displayName: String,
    val category: IndexerCategory,
    val mediaType: MediaType,
    val isFree: Boolean = true,
    val requiresAuthentication: Boolean = false,
)
