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
        assertEquals(
            MediaRangeResult.Partial(MediaByteRange(0L, 99L)),
            MediaByteRangeParser.parse("bytes=-1000", 100L)
        )
    }

    @Test fun supportsOffsetsBeyondTwoGiB() {
        val start = 3_000_000_000L
        val result = MediaByteRangeParser.parse("bytes=$start-", 4_000_000_000L)
        assertTrue(result is MediaRangeResult.Partial)
        assertEquals(start, (result as MediaRangeResult.Partial).range.start)
    }

    @Test fun buildsFullResponsePlanWithoutRange() {
        assertEquals(
            MediaStreamResponsePlan(200, 100L, null, null),
            MediaByteRangeParser.responsePlan(null, 100L)
        )
    }

    @Test fun buildsPartialResponsePlanWithExactHeaders() {
        assertEquals(
            MediaStreamResponsePlan(206, 10L, "bytes 10-19/100", MediaByteRange(10L, 19L)),
            MediaByteRangeParser.responsePlan("bytes=10-19", 100L)
        )
        assertEquals(
            MediaStreamResponsePlan(206, 10L, "bytes 90-99/100", MediaByteRange(90L, 99L)),
            MediaByteRangeParser.responsePlan("bytes=-10", 100L)
        )
    }

    @Test fun buildsUnsatisfiableResponsePlan() {
        assertEquals(
            MediaStreamResponsePlan(416, 0L, "bytes */100", null),
            MediaByteRangeParser.responsePlan("bytes=100-", 100L)
        )
    }

    @Test fun treatsZeroLengthRepresentationAsUnsatisfiableForByteRanges() {
        assertEquals(MediaRangeResult.FullResponse, MediaByteRangeParser.parse(null, 0L))
        assertEquals(MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse("bytes=0-", 0L))
        assertEquals(
            MediaStreamResponsePlan(416, 0L, "bytes */0", null),
            MediaByteRangeParser.responsePlan("bytes=0-", 0L)
        )
    }

    @Test fun acceptsCaseInsensitiveBytesUnitAndClampsOpenEndedSuffix() {
        assertEquals(
            MediaRangeResult.Partial(MediaByteRange(10L, 19L)),
            MediaByteRangeParser.parse("BYTES=10-19", 20L)
        )
        assertEquals(
            MediaRangeResult.Partial(MediaByteRange(0L, 19L)),
            MediaByteRangeParser.parse("bytes=-999", 20L)
        )
    }

    @Test fun rejectsInvalidAndMultipleRangesAsUnsatisfiable() {
        listOf("bytes=", "bytes=-0", "bytes=100-", "bytes=20-10", "bytes=0-1,4-5")
            .forEach { header ->
                assertEquals(MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse(header, 100L))
            }
        assertEquals(MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse("bytes=0-", 0L))
    }
    @Test fun responsePlanClampsRequestedEndAndKeepsExactLength() {
        assertEquals(
            MediaStreamResponsePlan(206, 10L, "bytes 90-99/100", MediaByteRange(90L, 99L)),
            MediaByteRangeParser.responsePlan("bytes=90-9999", 100L)
        )
    }

    @Test fun suffixLargerThanFileReturnsWholeFileAsPartialResponse() {
        assertEquals(
            MediaStreamResponsePlan(206, 5L, "bytes 0-4/5", MediaByteRange(0L, 4L)),
            MediaByteRangeParser.responsePlan("bytes=-500", 5L)
        )
    }

    @Test fun rejectsOverflowingOffsetsAndMalformedRangeNumbers() {
        listOf(
            "bytes=999999999999999999999-",
            "bytes=0-999999999999999999999",
            "bytes=-999999999999999999999",
            "bytes=abc-def"
        ).forEach { header ->
            assertEquals(MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse(header, 100L))
            assertEquals(416, MediaByteRangeParser.responsePlan(header, 100L).statusCode)
        }
    }

    @Test fun rejectsWhitespaceAndRepeatedSeparatorsInsideRange() {
        listOf("bytes=1--2", "bytes=1-2-3", "bytes= - ", "bytes=1 -x")
            .forEach { header ->
                assertEquals(MediaRangeResult.Unsatisfiable, MediaByteRangeParser.parse(header, 100L))
            }
    }

    @Test fun rangePlanForSingleByteAtEndIsValid() {
        assertEquals(
            MediaStreamResponsePlan(206, 1L, "bytes 99-99/100", MediaByteRange(99L, 99L)),
            MediaByteRangeParser.responsePlan("bytes=99-99", 100L)
        )
    }

}
