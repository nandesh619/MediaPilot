package app.mediapilot.providers

/**
 * Scores release audio tags against the title's TMDB original language and the
 * user's English/Hindi preference. Unknown tags remain manually selectable but
 * are never eligible for automatic grabbing.
 */
object ReleaseLanguagePolicy {
    private val southIndian = setOf("ta", "te", "ml", "kn")
    private val aliases = mapOf(
        "en" to setOf("english"),
        "hi" to setOf("hindi"),
        "ko" to setOf("korean"),
        "ta" to setOf("tamil"),
        "te" to setOf("telugu"),
        "ml" to setOf("malayalam"),
        "kn" to setOf("kannada"),
        "ja" to setOf("japanese"),
        "es" to setOf("spanish"),
        "fr" to setOf("french"),
        "de" to setOf("german"),
        "zh" to setOf("chinese"),
        "ru" to setOf("russian"),
        "ar" to setOf("arabic"),
        "bn" to setOf("bengali"),
        "mr" to setOf("marathi")
    )

    data class Score(val value: Int, val verified: Boolean, val reason: String)

    fun score(
        audioLanguages: Set<String>,
        originalLanguage: String?,
        preferredCompanion: String = "English"
    ): Score {
        if (audioLanguages.isEmpty()) return Score(0, false, "Audio language not tagged")
        val normalized = audioLanguages.map { it.trim().lowercase() }.toSet()
        val original = originalLanguage?.lowercase()?.take(2)
        val english = contains(normalized, "en")
        val hindi = contains(normalized, "hi")
        val originalPresent = original != null && contains(normalized, original)
        val companionCode = if (preferredCompanion.equals("Hindi", true)) "hi" else "en"
        val companionPresent = if (companionCode == "hi") hindi else english

        return when {
            original == "en" -> when {
                english && hindi -> Score(5, true, "English + Hindi")
                english -> Score(4, true, "English")
                else -> Score(-1, true, "Does not include English audio")
            }
            original == "ko" -> when {
                english && hindi -> Score(5, true, "English + Hindi (Korean title)")
                english || hindi -> Score(4, true, "English/Hindi (Korean title)")
                contains(normalized, "ko") -> Score(2, true, "Korean audio fallback")
                else -> Score(-1, true, "No preferred Korean-title audio")
            }
            original in southIndian -> when {
                originalPresent && hindi -> Score(5, true, "Original + Hindi")
                originalPresent -> Score(4, true, "Original language")
                hindi -> Score(2, true, "Hindi fallback")
                else -> Score(-1, true, "Missing original/Hindi audio")
            }
            original == null -> if (companionPresent) {
                Score(4, true, preferredCompanion)
            } else {
                Score(-1, true, "Does not include selected audio language")
            }
            originalPresent && companionPresent -> Score(5, true, "Original + $preferredCompanion")
            originalPresent -> Score(4, true, "Original language")
            english || hindi -> Score(3, true, "English/Hindi")
            else -> Score(-1, true, "No preferred audio language")
        }
    }

    private fun contains(tags: Set<String>, code: String): Boolean {
        val names = aliases[code].orEmpty()
        return tags.any { tag ->
            tag == code || tag in names || tag.startsWith("$code ") ||
                names.any { name -> tag.contains(name) }
        }
    }
}
