package app.mediapilot.providers

/**
 * The only user-selected matching preferences in V1 are resolution and audio language.
 * Seeder health and source quality are evaluated automatically.
 */
data class ReleaseMatchPreferences(
    val resolution: String,
    val audioLanguage: String,
) {
    init {
        require(resolution.isNotBlank())
        require(audioLanguage.isNotBlank())
    }
}

data class RankedRelease(
    val result: ProviderResult,
    val metadata: ReleaseMetadata,
    val qualityTier: Int,
)

object ReleaseMatcher {
    private val sourceQuality = mapOf(
        "BluRay" to 5,
        "WEB-DL" to 4,
        "WEBRip" to 3,
        "HDTV" to 2,
        "DVDRip" to 1,
    )

    /**
     * Hard filters first: exact requested resolution/language, no known poor-source flags,
     * and at least one reported seeder. Unknown health is not treated as reliable.
     *
     * Eligible releases are ordered by swarm health, then source quality, then file size.
     * File size is deliberately the final tie-breaker.
     */
    fun rank(
        results: List<ProviderResult>,
        preferences: ReleaseMatchPreferences,
    ): List<RankedRelease> {
        val language = preferences.audioLanguage.trim()
        return results.mapNotNull { result ->
            val metadata = ReleaseParser.parse(result.releaseTitle)
            if (!metadata.resolution.equals(preferences.resolution.trim(), ignoreCase = true)) return@mapNotNull null
            if (metadata.audioLanguages.none { it.equals(language, ignoreCase = true) }) return@mapNotNull null
            if (ReleaseParser.isDisallowedQuality(metadata)) return@mapNotNull null

            val seeders = result.seeders ?: return@mapNotNull null
            if (seeders < 1) return@mapNotNull null

            RankedRelease(
                result = result,
                metadata = metadata,
                qualityTier = sourceQuality[metadata.source] ?: 0,
            )
        }.sortedWith(
            compareByDescending<RankedRelease> { it.result.seeders ?: 0 }
                .thenByDescending { it.qualityTier }
                .thenBy { it.result.sizeBytes ?: Long.MAX_VALUE }
                .thenBy { it.result.releaseTitle.lowercase() }
        )
    }

    fun bestOrNull(
        results: List<ProviderResult>,
        preferences: ReleaseMatchPreferences,
    ): RankedRelease? = rank(results, preferences).firstOrNull()
}
