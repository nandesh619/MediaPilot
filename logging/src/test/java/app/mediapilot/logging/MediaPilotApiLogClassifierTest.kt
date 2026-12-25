package app.mediapilot.logging

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaPilotApiLogClassifierTest {
    @Test fun authenticationAndAdminRoutesAreSecurityEvents() {
        assertEquals("SECURITY", classifyMediaPilotApiEvent("POST", "/api/v1/auth/login", 401).source)
        assertEquals("SECURITY", classifyMediaPilotApiEvent("PATCH", "/api/v1/admin/users/123/access", 200).source)
        assertEquals("WARN", classifyMediaPilotApiEvent("POST", "/api/v1/auth/login", 401).level)
    }

    @Test fun mediaLifecycleRoutesAreClassified() {
        assertEquals("PLAYBACK", classifyMediaPilotApiEvent("PUT", "/api/v1/playback/movie:1", 200).source)
        assertEquals("STREAMING", classifyMediaPilotApiEvent("GET", "/api/v1/library/movie:1/stream", 206).source)
        assertEquals("STORAGE", classifyMediaPilotApiEvent("GET", "/api/v1/storage", 200).source)
        assertEquals("LIBRARY", classifyMediaPilotApiEvent("PATCH", "/api/v1/library/movie:1/classification", 200).source)
        assertEquals("IMPORT", classifyMediaPilotApiEvent("POST", "/api/v1/import/jobs", 202).source)
        assertEquals("DOWNLOAD", classifyMediaPilotApiEvent("POST", "/api/v1/downloads/abc/pause", 200).source)
        assertEquals("PROVIDER", classifyMediaPilotApiEvent("GET", "/api/v1/search", 200).source)
        assertEquals("MONITOR", classifyMediaPilotApiEvent("GET", "/api/v1/wanted", 200).source)
    }

    @Test fun statusMapsToSeverityAndQueryIsNotNeededForClassification() {
        assertEquals("ERROR", classifyMediaPilotApiEvent("GET", "/api/v1/health", 503).level)
        assertEquals("INFO", classifyMediaPilotApiEvent("GET", "/api/v1/health", 200).level)
    }
}
