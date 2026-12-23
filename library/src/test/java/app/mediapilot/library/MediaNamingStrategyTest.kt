package app.mediapilot.library

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaNamingStrategyTest {
    @Test fun namesMovieFolderAndFile() {
        assertEquals(
            "Interstellar (2014)/Interstellar (2014).mkv",
            MediaNamingStrategy.moviePath(MovieIdentity("Interstellar", 2014), "mkv")
        )
    }

    @Test fun namesEpisodeWithSeasonFolder() {
        assertEquals(
            "Breaking Bad/Season 01/Breaking Bad - S01E02 - Better Call Saul.mkv",
            MediaNamingStrategy.episodePath(
                SeriesIdentity("Breaking Bad"),
                EpisodeIdentity(1, 2, "Better Call Saul"),
                "mkv"
            )
        )
    }

    @Test fun namesMultiEpisodeRelease() {
        assertEquals(
            "Show/Season 01/Show - S01E02-E03.mkv",
            MediaNamingStrategy.multiEpisodePath(SeriesIdentity("Show"), 1, listOf(3, 2), "mkv")
        )
    }

    @Test fun namesSubtitleBesideVideo() {
        assertEquals(
            "Movies/Film (2024)/Film (2024).hi.srt",
            MediaNamingStrategy.subtitlePath("Movies/Film (2024)/Film (2024).mkv", "hi", "srt")
        )
    }
}
