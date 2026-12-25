package app.mediapilot.server

import org.json.JSONObject

/** Shared wire-format primitives for the versioned LAN API. */
object MediaPilotApiContract {
    const val VERSION = "v1"

    fun errorEnvelope(code: String, message: String): JSONObject {
        require(code.matches(Regex("[A-Z][A-Z0-9_]{1,63}"))) { "API error code must be stable machine-readable text." }
        require(message.isNotBlank()) { "API error message is required." }
        return JSONObject()
            .put("api_version", VERSION)
            .put("error", JSONObject().put("code", code).put("message", message))
    }
}
