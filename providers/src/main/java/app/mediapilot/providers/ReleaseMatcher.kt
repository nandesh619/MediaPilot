package app.mediapilot.providers

data class ReleaseMatchPreferences(
    val resolution: String,
    val audioLanguage: String,
    val season: Int? = null,
    val episode: Int? = null,
    val originalLanguage: String? = null,
    val expectedTitle: String? = null,
    val year: Int? = null,
    val mediaType: MediaType? = null,
) {
    init {
        require(resolution.isNotBlank())
        require(audioLanguage.isNotBlank())
        require(season == null || season > 0)
        require(episode == null || episode > 0)
        require(year == null || year in 1870..2100)
        require(expectedTitle == null || expectedTitle.isNotBlank())
    }
}

data class RankedRelease(
    val result: ProviderResult,
    val metadata: ReleaseMetadata,
    val qualityTier: Int,
    val languageScore: Int = 0,
    val languageVerified: Boolean = false,
    val languageReason: String = "Audio language not tagged",
)

object ReleaseMatcher {
    private val sourceQuality = mapOf(
        "BluRay" to 5, "WEB-DL" to 4, "WEBRip" to 3, "HDTV" to 2, "DVDRip" to 1
    )

    /**
     * Resolution and episode are hard filters. Known audio tags are checked against
     * title-aware priorities; missing tags remain visible for manual choice only.
     */
    fun rank(results: List<ProviderResult>, preferences: ReleaseMatchPreferences): List<RankedRelease> {
        return deduplicate(results).mapNotNull { result ->
            val metadata = ReleaseParser.parse(result.releaseTitle)
            if (!matchesRequestedTitle(result.releaseTitle, preferences.expectedTitle)) return@mapNotNull null
            if (preferences.mediaType == MediaType.MOVIE && preferences.year != null &&
                !Regex("(?<!\\\\d)" + preferences.year + "(?!\\\\d)").containsMatchIn(result.releaseTitle)
            ) return@mapNotNull null
            if (!metadata.resolution.equals(preferences.resolution.trim(), ignoreCase = true)) return@mapNotNull null
            if (preferences.season != null && metadata.season != preferences.season) return@mapNotNull null
            if (preferences.episode != null && metadata.episode != preferences.episode) return@mapNotNull null
            if (ReleaseParser.isDisallowedQuality(metadata)) return@mapNotNull null
            val seeders = result.seeders ?: return@mapNotNull null
            if (seeders < 1) return@mapNotNull null

            val language = ReleaseLanguagePolicy.score(
                metadata.audioLanguages,
                preferences.originalLanguage,
                preferences.audioLanguage
            )
            if (language.verified && language.value < 0) return@mapNotNull null

            RankedRelease(
                result = result,
                metadata = metadata,
                qualityTier = sourceQuality[metadata.source] ?: 0,
                languageScore = language.value,
                languageVerified = language.verified,
                languageReason = language.reason
            )
        }.sortedWith(
            // Swarm health leads after hard resolution, episode and language eligibility filters.
            // Audio preference must not push a 2-seeder release above a healthy 100-seeder release.
            compareByDescending<RankedRelease> { it.result.seeders ?: 0 }
                .thenByDescending { swarmRatio(it.result.seeders, it.result.leechers) }
                .thenByDescending { it.languageVerified }
                .thenByDescending { it.languageScore }
                .thenByDescending { it.qualityTier }
                .thenBy { it.result.sizeBytes ?: Long.MAX_VALUE }
                .thenBy { it.result.releaseTitle.lowercase() }
        )
    }

    /** Require the requested title as a whole-token phrase; prevents short titles matching longer words. */
    private fun matchesRequestedTitle(releaseTitle: String, expectedTitle: String?): Boolean {
        if (expectedTitle.isNullOrBlank()) return true
        fun tokens(value: String) = value.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() }
        val wanted = tokens(expectedTitle)
        val actual = tokens(releaseTitle)
        if (wanted.isEmpty() || actual.size < wanted.size) return false
        return actual.windowed(wanted.size).any { it == wanted }
    }

    /** Same infohashes collapse to one row; title/size fallback is conservative. */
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
            copies.maxWithOrNull(compareBy<ProviderResult> { it.seeders ?: -1 }
                .thenBy { swarmRatio(it.seeders, it.leechers) })!!
        }
    }

    private fun swarmRatio(seeders: Int?, leechers: Int?): Double {
        val seed = (seeders ?: 0).coerceAtLeast(0).toDouble()
        val leech = (leechers ?: 0).coerceAtLeast(0).toDouble()
        return seed / (leech + 1.0)
    }

    /** Auto-grab is stricter than the manual list: audio tags must be verified. */
    fun bestOrNull(results: List<ProviderResult>, preferences: ReleaseMatchPreferences): RankedRelease? =
        rank(results, preferences).firstOrNull { it.languageVerified }
}
