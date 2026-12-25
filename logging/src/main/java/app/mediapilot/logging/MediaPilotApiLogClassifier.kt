package app.mediapilot.logging

data class MediaPilotApiLogEvent(val source: String, val level: String)

/** Classifies API activity without recording query strings, credentials, or request bodies. */
fun classifyMediaPilotApiEvent(method: String, path: String, status: Int): MediaPilotApiLogEvent {
    val normalizedPath = path.substringBefore('?').lowercase()
    val normalizedMethod = method.uppercase()
    val source = when {
        normalizedPath.startsWith("/api/v1/auth/") || normalizedPath.startsWith("/api/v1/admin/") -> "SECURITY"
        normalizedPath.contains("/playback/") -> "PLAYBACK"
        normalizedPath.endsWith("/stream") -> "STREAMING"
        normalizedPath == "/api/v1/storage" || normalizedPath.contains("/storage/") -> "STORAGE"
        normalizedPath.contains("/import") -> "IMPORT"
        normalizedPath.contains("/library/") && normalizedMethod in setOf("POST", "PUT", "PATCH", "DELETE") -> "LIBRARY"
        normalizedPath.startsWith("/api/v1/downloads") || normalizedPath == "/api/download" || normalizedPath == "/api/auto-download" -> "DOWNLOAD"
        normalizedPath == "/api/v1/search" || normalizedPath == "/api/releases" || normalizedPath.startsWith("/api/v1/indexers") -> "PROVIDER"
        normalizedPath.startsWith("/api/v1/wanted") -> "MONITOR"
        else -> "HTTP"
    }
    val level = when {
        status >= 500 -> "ERROR"
        status >= 400 -> "WARN"
        else -> "INFO"
    }
    return MediaPilotApiLogEvent(source, level)
}
