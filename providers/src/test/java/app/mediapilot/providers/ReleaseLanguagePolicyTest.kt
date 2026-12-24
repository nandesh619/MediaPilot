package app.mediapilot.providers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseLanguagePolicyTest {
    @Test fun englishTitlePrefersEnglishAndEnglishHindi() {
        assertEquals(5, ReleaseLanguagePolicy.score(setOf("English", "Hindi"), "en").value)
        assertEquals(4, ReleaseLanguagePolicy.score(setOf("English"), "en").value)
        assertTrue(ReleaseLanguagePolicy.score(setOf("English"), "en").verified)
    }

    @Test fun koreanTitlePrefersEnglishOrHindiAndKeepsKoreanAsFallback() {
        assertEquals(5, ReleaseLanguagePolicy.score(setOf("English", "Hindi", "Korean"), "ko").value)
        assertEquals(4, ReleaseLanguagePolicy.score(setOf("Hindi"), "ko").value)
        assertEquals(2, ReleaseLanguagePolicy.score(setOf("Korean"), "ko").value)
    }

    @Test fun southIndianTitlePrefersOriginalPlusHindi() {
        assertEquals(5, ReleaseLanguagePolicy.score(setOf("Telugu", "Hindi"), "te").value)
        assertEquals(4, ReleaseLanguagePolicy.score(setOf("Telugu"), "te").value)
    }

    @Test fun otherForeignTitlePrefersOriginalPlusCompanion() {
        assertEquals(5, ReleaseLanguagePolicy.score(setOf("Japanese", "English"), "ja").value)
        assertEquals(4, ReleaseLanguagePolicy.score(setOf("Japanese"), "ja").value)
    }

    @Test fun otherForeignTitleUsesSelectedCompanionLanguage() {
        assertEquals(5, ReleaseLanguagePolicy.score(setOf("Japanese", "Hindi"), "ja", "Hindi").value)
        assertEquals(4, ReleaseLanguagePolicy.score(setOf("Japanese"), "ja", "Hindi").value)
        assertEquals(3, ReleaseLanguagePolicy.score(setOf("English"), "ja", "Hindi").value)
    }

    @Test fun southIndianAndKoreanRulesAreIndependentOfCompanionSetting() {
        assertEquals(5, ReleaseLanguagePolicy.score(setOf("Telugu", "Hindi"), "te", "English").value)
        assertEquals(5, ReleaseLanguagePolicy.score(setOf("English", "Hindi"), "ko", "English").value)
        assertEquals(2, ReleaseLanguagePolicy.score(setOf("Korean"), "ko", "Hindi").value)
    }

    @Test fun missingLanguageTagsRemainManualOnly() {
        val score = ReleaseLanguagePolicy.score(emptySet(), "en")
        assertFalse(score.verified)
        assertEquals(0, score.value)
    }
}
