package app.mediapilot.library

data class MovieIdentity(val title: String, val year: Int)
data class SeriesIdentity(val title: String)
data class EpisodeIdentity(val season: Int, val episode: Int, val episodeTitle: String? = null)

object MediaNamingStrategy {
    fun moviePath(identity: MovieIdentity, extension: String): String {
        val title = safeName(identity.title)
        val folder = "$title (${identity.year})"
        return "$folder/$folder.${safeExtension(extension)}"
    }

    fun episodePath(series: SeriesIdentity, episode: EpisodeIdentity, extension: String): String {
        require(episode.season >= 0 && episode.episode >= 0) { "Season and episode numbers must not be negative." }
        val show = safeName(series.title)
        val seasonFolder = "Season ${episode.season.toString().padStart(2, '0')}"
        val code = "S${episode.season.toString().padStart(2, '0')}E${episode.episode.toString().padStart(2, '0')}"
        val episodeTitle = episode.episodeTitle?.let { " - ${safeName(it)}" }.orEmpty()
        return "$show/$seasonFolder/$show - $code$episodeTitle.${safeExtension(extension)}"
    }

    fun multiEpisodePath(series: SeriesIdentity, season: Int, episodes: List<Int>, extension: String): String {
        require(season >= 0 && episodes.isNotEmpty() && episodes.all { it >= 0 }) {
            "A valid season and at least one non-negative episode are required."
        }
        val show = safeName(series.title)
        val seasonFolder = "Season ${season.toString().padStart(2, '0')}"
        val sorted = episodes.distinct().sorted()
        val first = "S${season.toString().padStart(2, '0')}E${sorted.first().toString().padStart(2, '0')}"
        val suffix = sorted.drop(1).joinToString("") { "-E${it.toString().padStart(2, '0')}" }
        return "$show/$seasonFolder/$show - $first$suffix.${safeExtension(extension)}"
    }

    fun subtitlePath(videoRelativePath: String, language: String, subtitleExtension: String): String {
        val dot = videoRelativePath.lastIndexOf('.')
        require(dot > videoRelativePath.lastIndexOf('/')) { "Video path must include a filename and extension." }
        val base = videoRelativePath.substring(0, dot)
        val lang = language.trim().lowercase().also {
            require(it.matches(Regex("[a-z]{2,3}(?:-[a-z0-9]{2,8})?"))) { "Invalid subtitle language code." }
        }
        return "$base.$lang.${safeExtension(subtitleExtension)}"
    }

    private fun safeName(value: String): String {
        val invalid = setOf('\\', '/', ':', '*', '?', '"', '<', '>', '|')
        val cleaned = value.map { if (it in invalid) ' ' else it }.joinToString("")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
        require(cleaned.isNotBlank() && cleaned != "." && cleaned != "..") {
            "Media name is empty or invalid."
        }
        // Keep individual path segments comfortably below common 255-byte limits.
        val bounded = StringBuilder()
        for (character in cleaned) {
            if ((bounded.toString() + character).toByteArray(Charsets.UTF_8).size > 180) break
            bounded.append(character)
        }
        return bounded.toString().trim().trimEnd('.')
    }

    private fun safeExtension(value: String): String {
        val cleaned = value.trim().removePrefix(".").lowercase()
        require(cleaned.matches(Regex("[a-z0-9]{2,5}"))) { "Invalid file extension." }
        return cleaned
    }
}
