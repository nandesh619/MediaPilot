package app.mediapilot.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaByteRangeParserTest {
    private fun range(header: String, length: Long): MediaByteRange {
        val result = MediaByteRangeParser.parse(header, length)
        assertTrue("Expected satisfiable range, got $result", result is MediaRangeResult.Satisfiable)
        return (result as MediaRangeResult.Satisfiable).range
    }

    @Test fun parsesClosedRange() {
        assertEquals(MediaByteRange(10, 19), range("bytes=10-19", 100))
    }

    @Test fun parsesOpenEndedRange() {
        assertEquals(MediaByteRange(90, 99), range("bytes=90-", 100))
    }

    @Test fun parsesSuffixRange() {
        assertEquals(MediaByteRange(90, 99), range("bytes=-10", 100))
    }

    @Test fun suffixLargerThanResourceReturnsWholeResource() {
        assertEquals(MediaByteRange(0, 9), range("bytes=-100", 10))
    }

    @Test fun clampsEndToResourceLength() {
        assertEquals(MediaByteRange(90, 99), range("bytes=90-500", 100))
    }

    @Test fun rejectsMalformedAndUnsatisfiableRanges() {
        listOf(
            "items=0-1", "bytes=-0", "bytes=100-", "bytes=9-2",
            "bytes=abc-def", "bytes=0-1,4-5", "bytes=1-2-3", "bytes=-"
        ).forEach { header ->
            assertEquals(header, MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse(header, 100))
        }
        assertEquals(MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse("bytes=0-", 0))
    }

    @Test fun absentHeaderMeansFullResponse() {
        assertEquals(MediaRangeResult.NotRequested, MediaByteRangeParser.parse(null, 100))
        assertEquals(MediaRangeResult.NotRequested, MediaByteRangeParser.parse("", 100))
    }

    @Test fun supportsLongOffsetsAndContentRange() {
        val parsed = range("bytes=5000000000-5000000010", 6000000000L)
        assertEquals(11L, parsed.length)
        assertEquals("bytes 5000000000-5000000010/6000000000", parsed.contentRange(6000000000L))
    }

    @Test fun rejectsNumericOverflow() {
        assertEquals(
            MediaRangeResult.Unsatisfiable,
            MediaByteRangeParser.parse("bytes=999999999999999999999-", Long.MAX_VALUE)
        )
    }
}
