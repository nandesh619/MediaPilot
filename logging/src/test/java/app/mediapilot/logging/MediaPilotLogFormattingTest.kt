package app.mediapilot.logging

import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPilotLogFormattingTest {
    @Test fun displayTimeIncludesExplicitIndiaTimezone() {
        val text = MediaPilotLogStore.Entry(0L, "INFO", "TEST", "hello").displayTime()
        assertTrue(text.endsWith("IST"))
        assertTrue(text.startsWith("1970-01-01 05:30:00"))
    }
}
