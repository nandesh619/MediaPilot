package app.mediapilot.providers

sealed interface ProviderSearchEvent {
    data class Results(val providerId: String, val results: List<ProviderResult>) : ProviderSearchEvent
    data class Finished(val providerId: String, val status: ProviderStatus) : ProviderSearchEvent
}
