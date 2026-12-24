package app.mediapilot.server

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaStreamResponsePlanTest {
    @Test fun fullResponseHasNoContentRangeAndExactRepresentationLength() {
        val plan = MediaByteRangeParser.responsePlan(null, 8_000_000_000L)
        assertEquals(200, plan.statusCode)
        assertEquals(8_000_000_000L, plan.contentLength)
        assertEquals(null, plan.contentRange)
        assertEquals(null, plan.range)
    }

    @Test fun partialResponseLengthMatchesInclusiveRange() {
        val plan = MediaByteRangeParser.responsePlan("bytes=100-199", 1000L)
        assertEquals(206, plan.statusCode)
        assertEquals(100L, plan.contentLength)
        assertEquals("bytes 100-199/1000", plan.contentRange)
        assertEquals(MediaByteRange(100L, 199L), plan.range)
    }

    @Test fun unsatisfiableRangeHasZeroLengthAndWildcardContentRange() {
        val plan = MediaByteRangeParser.responsePlan("bytes=1000-", 1000L)
        assertEquals(416, plan.statusCode)
        assertEquals(0L, plan.contentLength)
        assertEquals("bytes */1000", plan.contentRange)
        assertEquals(null, plan.range)
    }

    @Test fun openEndedRangeRunsToLastByte() {
        val plan = MediaByteRangeParser.responsePlan("bytes=5-", 9L)
        assertEquals(206, plan.statusCode)
        assertEquals(4L, plan.contentLength)
        assertEquals("bytes 5-8/9", plan.contentRange)
    }

    @Test fun suffixRangeSelectsLastRequestedBytes() {
        val plan = MediaByteRangeParser.responsePlan("bytes=-3", 9L)
        assertEquals(206, plan.statusCode)
        assertEquals(3L, plan.contentLength)
        assertEquals("bytes 6-8/9", plan.contentRange)
    }
}
