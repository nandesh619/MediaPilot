package app.mediapilot.library

import java.util.Locale

enum class ParsedMediaKind { MOVIE, EPISODE, SEASON_PACK, UNKNOWN }

data class ParsedMediaFile(
    val originalName: String,
    val extension: String,
    val kind: ParsedMediaKind,
    val title: String?,
    val year: Int? = null,
    val season: Int? = null,
    val episodes: List<Int> = emptyList(),
    val resolution: String? = null
)

object MediaFilenameParser {
    private val videoExtensions = setOf("mkv", "mp4", "avi", "mov", "m4v", "ts", "webm")
    private val resolutionRegex = Regex("(?i)(2160p|1080p|720p|576p|480p)")
    private val episodeRegex = Regex("(?i)[. _-]S(\\d{1,2})E(\\d{1,3})(?:[-.]?E(\\d{1,3}))*")
    private val episodeStartRegex = Regex("(?i)[. _-]S(\\d{1,2})E(\\d{1,3})((?:[-.]?E\\d{1,3})*)")
    private val alternateEpisodeRegex = Regex("(?i)[. _-](\\d{1,2})x(\\d{1,3})")
    private val seasonRegex = Regex("(?i)[. _-]S(\\d{1,2})(?=[. _-]|$)")
    private val yearRegex = Regex("(?:^|[. _-])((?:19|20)\\d{2})(?=[. _-]|$)")
    private val releaseTailRegex = Regex("(?i)(?:2160p|1080p|720p|576p|480p|480i|2160i|4k|8k|bluray|blu-ray|brrip|bdrip|web-?dl|webrip|hdtv|dvdrip|hdrip|remux|x264|x265|h\\.?264|h\\.?265|hevc|av1|aac|ac3|eac3|dts|truehd| Atmos|proper|repack|limited|extended|unrated|hdr10|hdr|dv|10bit|8bit).*")
    private val multiEpisodeSuffixRegex = Regex("(?i)(?:[-.]?E(\\d{1,3}))")

    fun parse(fileName: String): ParsedMediaFile {
        val cleanName = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = cleanName.lastIndexOf('.')
        val extension = if (dot > 0) cleanName.substring(dot + 1).lowercase(Locale.ROOT) else ""
        val stem = if (dot > 0) cleanName.substring(0, dot) else cleanName
        if (extension !in videoExtensions) {
            return ParsedMediaFile(cleanName, extension, ParsedMediaKind.UNKNOWN, null)
        }

        val episodeMatch = episodeStartRegex.find(stem)
        if (episodeMatch != null) {
            val season = episodeMatch.groupValues[1].toIntOrNull()
            val firstEpisode = episodeMatch.groupValues[2].toIntOrNull()
            val additional = multiEpisodeSuffixRegex.findAll(episodeMatch.groupValues[3])
                .mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
            val title = cleanTitle(stem.substring(0, episodeMatch.range.first))
            return ParsedMediaFile(
                cleanName, extension, ParsedMediaKind.EPISODE, title,
                season = season, episodes = listOfNotNull(firstEpisode) + additional,
                resolution = resolutionRegex.find(stem)?.value?.lowercase(Locale.ROOT)
            )
        }

        val alternate = alternateEpisodeRegex.find(stem)
        if (alternate != null) {
            return ParsedMediaFile(
                cleanName, extension, ParsedMediaKind.EPISODE,
                cleanTitle(stem.substring(0, alternate.range.first)),
                season = alternate.groupValues[1].toIntOrNull(),
                episodes = listOfNotNull(alternate.groupValues[2].toIntOrNull()),
                resolution = resolutionRegex.find(stem)?.value?.lowercase(Locale.ROOT)
            )
        }

        val seasonPack = seasonRegex.find(stem)
        if (seasonPack != null) {
            return ParsedMediaFile(
                cleanName, extension, ParsedMediaKind.SEASON_PACK,
                cleanTitle(stem.substring(0, seasonPack.range.first)),
                season = seasonPack.groupValues[1].toIntOrNull(),
                resolution = resolutionRegex.find(stem)?.value?.lowercase(Locale.ROOT)
            )
        }

        val yearMatch = yearRegex.find(stem)
        if (yearMatch != null) {
            return ParsedMediaFile(
                cleanName, extension, ParsedMediaKind.MOVIE,
                cleanTitle(stem.substring(0, yearMatch.range.first)),
                year = yearMatch.groupValues[1].toIntOrNull(),
                resolution = resolutionRegex.find(stem)?.value?.lowercase(Locale.ROOT)
            )
        }

        return ParsedMediaFile(
            cleanName, extension, ParsedMediaKind.UNKNOWN, cleanTitle(stem),
            resolution = resolutionRegex.find(stem)?.value?.lowercase(Locale.ROOT)
        )
    }

    private fun cleanTitle(raw: String): String? {
        val withoutReleaseTail = releaseTailRegex.replace(raw, "")
        val normalized = withoutReleaseTail
            .replace(Regex("[._]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', '_', '.')
        return normalized.takeIf { it.isNotBlank() }
    }
}
