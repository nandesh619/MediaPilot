package app.mediapilot.providers

/**
 * Metadata inferred from a release name. Unknown fields stay null; the parser never guesses.
 */
data class ReleaseMetadata(
    val resolution: String? = null,
    val source: String? = null,
    val videoCodec: String? = null,
    val audioCodecs: Set<String> = emptySet(),
    val audioLanguages: Set<String> = emptySet(),
    val isMultiAudio: Boolean = false,
    val releaseFlags: Set<String> = emptySet(),
    val releaseGroup: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

object ReleaseParser {
    private val resolutionPatterns = listOf(
        Regex("(?i)(?<![a-z0-9])2160p(?![a-z0-9])") to "2160p",
        Regex("(?i)(?<![a-z0-9])1080p(?![a-z0-9])") to "1080p",
        Regex("(?i)(?<![a-z0-9])720p(?![a-z0-9])") to "720p",
        Regex("(?i)(?<![a-z0-9])576p(?![a-z0-9])") to "576p",
        Regex("(?i)(?<![a-z0-9])480p(?![a-z0-9])") to "480p",
        Regex("(?i)(?<![a-z0-9])4k(?![a-z0-9])") to "2160p",
    )
    private val sourcePatterns = listOf(
        "BluRay" to Regex("(?i)(?<![a-z0-9])(?:blu[ ._-]?ray|bdrip|brrip)(?![a-z0-9])"),
        "WEB-DL" to Regex("(?i)(?<![a-z0-9])web[ ._-]?dl(?![a-z0-9])"),
        "WEBRip" to Regex("(?i)(?<![a-z0-9])web[ ._-]?rip(?![a-z0-9])"),
        "HDTV" to Regex("(?i)(?<![a-z0-9])hdtv(?![a-z0-9])"),
        "DVDRip" to Regex("(?i)(?<![a-z0-9])dvd[ ._-]?rip(?![a-z0-9])"),
        "CAM" to Regex("(?i)(?<![a-z0-9])(?:hd)?cam(?![a-z0-9])"),
        "TELESYNC" to Regex("(?i)(?<![a-z0-9])(?:hd)?ts(?![a-z0-9])"),
        "DVDScr" to Regex("(?i)(?<![a-z0-9])dvd[ ._-]?scr(?![a-z0-9])"),
    )
    private val flagPatterns = mapOf(
        "CAM" to Regex("(?i)(?<![a-z0-9])(?:hd)?cam(?![a-z0-9])"),
        "TS" to Regex("(?i)(?<![a-z0-9])(?:hd)?ts(?![a-z0-9])"),
        "TELESYNC" to Regex("(?i)(?<![a-z0-9])telesync(?![a-z0-9])"),
        "TELECINE" to Regex("(?i)(?<![a-z0-9])tc(?![a-z0-9])"),
        "DVDSCR" to Regex("(?i)(?<![a-z0-9])dvd[ ._-]?scr(?![a-z0-9])"),
        "WORKPRINT" to Regex("(?i)(?<![a-z0-9])workprint(?![a-z0-9])"),
        "LOW_QUALITY" to Regex("(?i)(?<![a-z0-9])(?:screener|scr)(?![a-z0-9])"),
    )
    private val languageAliases = mapOf(
        "English" to listOf("english", "eng"),
        "Hindi" to listOf("hindi", "hin"),
        "Marathi" to listOf("marathi", "mar"),
        "Telugu" to listOf("telugu", "tel"),
        "Tamil" to listOf("tamil", "tam"),
        "Malayalam" to listOf("malayalam", "mal"),
        "Bengali" to listOf("bengali", "ben"),
        "Japanese" to listOf("japanese", "jpn"),
        "Korean" to listOf("korean", "kor"),
        "Spanish" to listOf("spanish", "spa"),
        "French" to listOf("french", "fre", "fra"),
        "German" to listOf("german", "ger", "deu"),
        "Chinese" to listOf("chinese", "chi", "zho"),
        "Russian" to listOf("russian", "rus"),
        "Arabic" to listOf("arabic", "ara"),
    )

    fun parse(releaseTitle: String): ReleaseMetadata {
        val title = releaseTitle.trim()
        if (title.isEmpty()) return ReleaseMetadata()

        val resolution = resolutionPatterns.firstOrNull { it.first.containsMatchIn(title) }?.second
        val source = sourcePatterns.firstOrNull { it.second.containsMatchIn(title) }?.first
        val codec = when {
            Regex("(?i)(?<![a-z0-9])(?:x265|h\\.265|hevc)(?![a-z0-9])").containsMatchIn(title) -> "HEVC"
            Regex("(?i)(?<![a-z0-9])(?:x264|h\\.264|avc)(?![a-z0-9])").containsMatchIn(title) -> "AVC"
            Regex("(?i)(?<![a-z0-9])av1(?![a-z0-9])").containsMatchIn(title) -> "AV1"
            else -> null
        }
        val audioCodecs = buildSet {
            if (Regex("(?i)(?<![a-z0-9])(?:truehd|dts[ ._-]?hd(?:[ ._-]?ma)?)(?![a-z0-9])").containsMatchIn(title)) add("DTS-HD/TrueHD")
            if (Regex("(?i)(?<![a-z0-9])(?:dts|dtshd)(?![a-z0-9])").containsMatchIn(title)) add("DTS")
            if (Regex("(?i)(?<![a-z0-9])(?:eac3|ddp?5?1|ac3)(?![a-z0-9])").containsMatchIn(title)) add("Dolby Digital")
            if (Regex("(?i)(?<![a-z0-9])(?:aac|aac2\\.0)(?![a-z0-9])").containsMatchIn(title)) add("AAC")
            if (Regex("(?i)(?<![a-z0-9])flac(?![a-z0-9])").containsMatchIn(title)) add("FLAC")
        }
        // Audio-language labels belong to the release metadata tail, not the work's
        // title. Otherwise a title such as "The English Patient" is misread as English audio.
        val audioMetadataStart = listOfNotNull(
            resolutionPatterns.firstOrNull { it.first.containsMatchIn(title) }
                ?.let { it.first.find(title)?.range?.first },
            sourcePatterns.firstOrNull { it.second.containsMatchIn(title) }
                ?.let { it.second.find(title)?.range?.first },
            Regex("(?i)(?<![a-z0-9])(?:x265|h\\\\.265|hevc|x264|h\\\\.264|avc|av1)(?![a-z0-9])")
                .find(title)?.range?.first
        ).minOrNull()
        val audioMetadata = audioMetadataStart?.let { title.substring(it) }.orEmpty()
        val languages = languageAliases.filterValues { aliases ->
            aliases.any { alias ->
                Regex("(?i)(?<![a-z])" + Regex.escape(alias) + "(?![a-z])")
                    .containsMatchIn(audioMetadata)
            }
        }.keys
        val multiAudio = Regex("(?i)(?<![a-z0-9])(?:multi[ ._-]?audio|dual[ ._-]?audio|multi)(?![a-z0-9])").containsMatchIn(title)
        val flags = flagPatterns.filterValues { it.containsMatchIn(title) }.keys
        val episode = Regex("(?i)(?:S(\\d{1,2})[ ._-]*E(\\d{1,3})|(\\d{1,2})x(\\d{1,3}))").find(title)
        val releaseGroup = Regex("-([A-Za-z0-9][A-Za-z0-9._]{1,30})$").find(title)?.groupValues?.get(1)
            ?.takeUnless { it.equals("rarbg", true) && title.length < 10 }

        return ReleaseMetadata(
            resolution = resolution,
            source = source,
            videoCodec = codec,
            audioCodecs = audioCodecs,
            audioLanguages = languages,
            isMultiAudio = multiAudio || languages.size > 1,
            releaseFlags = flags,
            releaseGroup = releaseGroup,
            season = (episode?.groupValues?.get(1)?.takeIf { it.isNotBlank() } ?: episode?.groupValues?.get(3))?.toIntOrNull(),
            episode = (episode?.groupValues?.get(2)?.takeIf { it.isNotBlank() } ?: episode?.groupValues?.get(4))?.toIntOrNull(),
        )
    }

    fun isDisallowedQuality(metadata: ReleaseMetadata): Boolean =
        metadata.releaseFlags.any { it in setOf("CAM", "TS", "TELESYNC", "TELECINE", "DVDSCR", "WORKPRINT", "LOW_QUALITY") }
}
