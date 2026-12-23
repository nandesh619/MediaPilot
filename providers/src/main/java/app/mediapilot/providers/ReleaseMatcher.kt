package app.mediapilot.providers

/**
 * User-selected constraints stay deliberately small: resolution and audio language.
 * TV season/episode are supplied by the title screen when the user selects an episode.
 */
data class ReleaseMatchPreferences(
    val resolution: String,
    val audioLanguage: String,
    val season: Int? = null,
    val episode: Int? = null,
) {
    init {
        require(resolution.isNotBlank())
        require(audioLanguage.isNotBlank())
        require(season == null || season > 0)
        require(episode == null || episode > 0)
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
     * Unknown resolution/language/episode metadata is not guessed. Releases must meet
     * the selected constraints, have a known non-zero swarm, and avoid poor-source flags.
     * Ranking favours healthy swarms, then source quality, then the smallest known file.
     */
    fun rank(
        results: List<ProviderResult>,
        preferences: ReleaseMatchPreferences,
    ): List<RankedRelease> {
        val language = preferences.audioLanguage.trim()
        return deduplicate(results).mapNotNull { result ->
            val metadata = ReleaseParser.parse(result.releaseTitle)
            if (!metadata.resolution.equals(preferences.resolution.trim(), ignoreCase = true)) return@mapNotNull null
            if (metadata.audioLanguages.none { it.equals(language, ignoreCase = true) }) return@mapNotNull null
            if (preferences.season != null && metadata.season != preferences.season) return@mapNotNull null
            if (preferences.episode != null && metadata.episode != preferences.episode) return@mapNotNull null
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
                .thenByDescending { swarmRatio(it.result.seeders, it.result.leechers) }
                .thenByDescending { it.qualityTier }
                .thenBy { it.result.sizeBytes ?: Long.MAX_VALUE }
                .thenBy { it.result.releaseTitle.lowercase() }
        )
    }


    /**
     * Collapse the same payload returned by multiple indexers. Prefer the copy with
     * the healthiest swarm; fall back to normalized release title + known size.
     */
    fun deduplicate(results: List<ProviderResult>): List<ProviderResult> {
        fun key(result: ProviderResult): String {
            val hash = result.infoHash?.lowercase()
                ?: Regex("(?i)xt=urn:btih:([a-z0-9]{32,40})").find(result.magnetUri.orEmpty())?.groupValues?.get(1)?.lowercase()
            if (!hash.isNullOrBlank()) return "hash:$hash"
            val normalizedTitle = result.releaseTitle.lowercase()
                .replace(Regex("[^a-z0-9]+"), " ")
                .replace(Regex("\\b(?:proper|repack|internal)\\b"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            return "title:$normalizedTitle:size:" + (result.sizeBytes?.toString() ?: "unknown")
        }
        return results.groupBy(::key).values.map { copies ->
            copies.maxWithOrNull(
                compareBy<ProviderResult> { it.seeders ?: -1 }
                    .thenBy { swarmRatio(it.seeders, it.leechers) }
            )!!
        }
    }

    private fun swarmRatio(seeders: Int?, leechers: Int?): Double {
        val seed = (seeders ?: 0).coerceAtLeast(0).toDouble()
        val leech = (leechers ?: 0).coerceAtLeast(0).toDouble()
        return seed / (leech + 1.0)
    }

    fun bestOrNull(
        results: List<ProviderResult>,
        preferences: ReleaseMatchPreferences,
    ): RankedRelease? = rank(results, preferences).firstOrNull()
}
