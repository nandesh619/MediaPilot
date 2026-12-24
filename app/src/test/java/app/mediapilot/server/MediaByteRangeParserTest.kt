package app.mediapilot.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaByteRangeParserTest {
    @Test fun noRangeRequestsFullRepresentation() {
        assertEquals(MediaRangeResult.FullResponse, MediaByteRangeParser.parse(null, 100L))
        assertEquals(MediaRangeResult.FullResponse, MediaByteRangeParser.parse("items=0-1", 100L))
    }

    @Test fun parsesClosedAndOpenEndedRanges() {
        assertEquals(
            MediaRangeResult.Partial(MediaByteRange(10L, 19L)),
            MediaByteRangeParser.parse("bytes=10-19", 100L)
        )
        assertEquals(
            MediaRangeResult.Partial(MediaByteRange(90L, 99L)),
            MediaByteRangeParser.parse("bytes=90-", 100L)
        )
    }

    @Test fun parsesSuffixAndClampsEndToRepresentationLength() {
        assertEquals(
            MediaRangeResult.Partial(MediaByteRange(90L, 99L)),
            MediaByteRangeParser.parse("bytes=-10", 100L)
        )
        assertEquals(
            MediaRangeResult.Partial(MediaByteRange(90L, 99L)),
            MediaByteRangeParser.parse("bytes=90-999", 100L)
        )
    }

    @Test fun supportsOffsetsBeyondTwoGiB() {
        val start = 3_000_000_000L
        val result = MediaByteRangeParser.parse("bytes=$start-", 4_000_000_000L)
        assertTrue(result is MediaRangeResult.Partial)
        assertEquals(start, (result as MediaRangeResult.Partial).range.start)
    }

    @Test fun rejectsInvalidAndMultipleRangesAsUnsatisfiable() {
        listOf("bytes=", "bytes=-0", "bytes=100-", "bytes=20-10", "bytes=0-1,4-5")
            .forEach { header ->
                assertEquals(MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse(header, 100L))
            }
        assertEquals(MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse("bytes=0-", 0L))
    }
}
