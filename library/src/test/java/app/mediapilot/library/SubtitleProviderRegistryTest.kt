package app.mediapilot.library

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleProviderRegistryTest {
    private fun candidate(
        provider: String,
        id: String,
        language: String = "en",
        rating: Double? = 8.0,
        hash: Boolean = false
    ) = SubtitleCandidate(
        providerId = provider,
        id = id,
        language = language,
        releaseName = "Film.2024.1080p.WEB",
        downloadReference = "https://example.invalid/$id",
        rating = rating,
        exactHashMatch = hash
    )

    @Test
    fun searchKeepsHealthyProviderResultsWhenAnotherProviderFails() = runBlocking {
        val healthy = object : SubtitleProvider {
            override val id = "public"
            override val displayName = "Public source"
            override suspend fun search(query: SubtitleSearchQuery) = listOf(candidate(id, "1"))
            override suspend fun download(candidate: SubtitleCandidate) =
                SubtitleDownload(byteArrayOf(1), "Film.en.srt", "srt", "en")
        }
        val broken = object : SubtitleProvider {
            override val id = "broken"
            override val displayName = "Broken source"
            override suspend fun search(query: SubtitleSearchQuery): List<SubtitleCandidate> =
                error("temporarily unavailable")
            override suspend fun download(candidate: SubtitleCandidate): SubtitleDownload =
                error("not used")
        }

        val result = SubtitleProviderRegistry(listOf(healthy, broken)).search(
            SubtitleSearchQuery(SubtitleMediaType.MOVIE, "Film", year = 2024)
        )

        assertEquals(1, result.candidates.size)
        assertEquals("public", result.candidates.single().providerId)
        assertEquals(1, result.failures.size)
        assertEquals("broken", result.failures.single().providerId)
    }

    @Test
    fun filtersWrongLanguageAndNonStandardTranslations() = runBlocking {
        val provider = object : SubtitleProvider {
            override val id = "public"
            override val displayName = "Public source"
            override suspend fun search(query: SubtitleSearchQuery) = listOf(
                candidate(id, "english"),
                candidate(id, "hindi", "hi"),
                candidate(id, "translated").copy(machineTranslated = true),
                candidate(id, "foreign").copy(foreignPartsOnly = true)
            )
            override suspend fun download(candidate: SubtitleCandidate) =
                SubtitleDownload(byteArrayOf(1), "Film.en.srt", "srt", "en")
        }

        val result = SubtitleProviderRegistry(listOf(provider)).search(
            SubtitleSearchQuery(SubtitleMediaType.MOVIE, "Film")
        )

        assertEquals(listOf("english"), result.candidates.map { it.id })
    }

    @Test
    fun exactHashMatchWinsWhenDuplicateReleaseAppears() = runBlocking {
        val first = object : SubtitleProvider {
            override val id = "first"
            override val displayName = "First"
            override suspend fun search(query: SubtitleSearchQuery) = listOf(candidate(id, "a", rating = 9.0))
            override suspend fun download(candidate: SubtitleCandidate) =
                SubtitleDownload(byteArrayOf(1), "Film.en.srt", "srt", "en")
        }
        val second = object : SubtitleProvider {
            override val id = "second"
            override val displayName = "Second"
            override suspend fun search(query: SubtitleSearchQuery) = listOf(candidate(id, "b", rating = 7.0, hash = true))
            override suspend fun download(candidate: SubtitleCandidate) =
                SubtitleDownload(byteArrayOf(1), "Film.en.srt", "srt", "en")
        }

        val result = SubtitleProviderRegistry(listOf(first, second)).search(
            SubtitleSearchQuery(SubtitleMediaType.MOVIE, "Film")
        )

        assertEquals(1, result.candidates.size)
        assertEquals("second", result.candidates.single().providerId)
        assertTrue(result.failures.isEmpty())
    }

    @Test
    fun providerDefaultsToNoAuthentication() {
        val provider = object : SubtitleProvider {
            override val id = "public"
            override val displayName = "Public"
            override suspend fun search(query: SubtitleSearchQuery) = emptyList<SubtitleCandidate>()
            override suspend fun download(candidate: SubtitleCandidate) =
                SubtitleDownload(byteArrayOf(1), "Film.en.srt", "srt", "en")
        }
        assertEquals(SubtitleProviderAuthentication.NONE, provider.authentication)
        assertFalse(provider.authentication == SubtitleProviderAuthentication.ACCOUNT_AND_API_KEY)
    }
}
