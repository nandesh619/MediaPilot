package app.mediapilot.logging

import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPilotLogFormattingTest {
    @Test fun displayTimeIncludesExplicitIndiaTimezone() {
        val text = MediaPilotLogStore.Entry(0L, "INFO", "TEST", "hello").displayTime()
        assertTrue(text.endsWith("IST"))
        assertTrue(text.startsWith("1970-01-01 05:30:00"))
    }

    @Test fun sensitiveLinksAndTokensAreRedacted() {
        val safe = sanitizeMediaPilotLogMessage(
            "tracker https://tracker.example/announce?passkey=secret magnet:?xt=urn:btih:abc Bearer private-token"
        )
        assertTrue(safe.contains("[url redacted]"))
        assertTrue(safe.contains("[magnet redacted]"))
        assertTrue(safe.contains("Bearer [redacted]"))
        assertTrue(!safe.contains("secret"))
        assertTrue(!safe.contains("private-token"))
        val oneLine = sanitizeMediaPilotLogMessage("first\\nsecond\\tthird")
        assertTrue(!oneLine.contains("\\n"))
        assertTrue(!oneLine.contains("\\t"))
    }
}
