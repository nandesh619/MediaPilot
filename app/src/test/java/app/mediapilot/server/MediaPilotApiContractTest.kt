package app.mediapilot.server

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaPilotApiContractTest {
    @Test fun errorEnvelopeHasStableVersionCodeAndMessageFields() {
        val envelope = MediaPilotApiContract.errorEnvelope("INVALID_PLAYBACK_STATE", "Playback position is invalid.")
        assertEquals("v1", envelope.getString("api_version"))
        val error = envelope.getJSONObject("error")
        assertEquals("INVALID_PLAYBACK_STATE", error.getString("code"))
        assertEquals("Playback position is invalid.", error.getString("message"))
        assertEquals(setOf("api_version", "error"), envelope.keys().asSequence().toSet())
    }

    @Test fun invalidErrorCodesAndBlankMessagesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MediaPilotApiContract.errorEnvelope("bad code", "Message")
        }
        assertThrows(IllegalArgumentException::class.java) {
            MediaPilotApiContract.errorEnvelope("INVALID_INPUT", " ")
        }
    }
}
