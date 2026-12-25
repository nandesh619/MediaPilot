package app.mediapilot.server

import android.content.Context
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MediaPilotPlaybackStateStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun playbackStatePersistsPerAccountAndMedia() {
        context.getSharedPreferences("mediapilot_playback_state", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val store = MediaPilotPlaybackStateStore(context)
        try {
            val saved = store.put(
                accountId = "alice",
                mediaId = "library-item-1",
                status = MediaPilotPlaybackStatus.PAUSED,
                positionMs = 42_000L,
                durationMs = 120_000L,
                now = 1234L
            )
            assertEquals(MediaPilotPlaybackStatus.PAUSED, saved.status)
            assertEquals(saved, store.get("alice", "library-item-1"))
            assertNull(store.get("bob", "library-item-1"))
            assertNull(store.get("alice", "another-item"))
        } finally {
            context.getSharedPreferences("mediapilot_playback_state", Context.MODE_PRIVATE)
                .edit().clear().commit()
        }
    }

    @Test fun playbackMillisParserAcceptsOnlyExactLongIntegers() {
        assertEquals(1234L, parseIntegralPlaybackMillis(1234))
        assertEquals(1234L, parseIntegralPlaybackMillis(1234.0))
        assertNull(parseIntegralPlaybackMillis(1234.5))
        assertNull(parseIntegralPlaybackMillis(Double.NaN))
        assertNull(parseIntegralPlaybackMillis("1234"))
        assertNull(parseIntegralPlaybackMillis(java.math.BigDecimal("9223372036854775808")))
    }

    @Test fun playbackPutPayloadRequiresKnownStatusAndExactNonNegativePositions() {
        val valid = parseMediaPilotPlaybackRequest(
            JSONObject("""{"status":"paused","position_ms":1200,"duration_ms":9000}""")
        )
        assertNotNull(valid)
        assertEquals(MediaPilotPlaybackStatus.PAUSED, valid?.status)
        assertEquals(1200L, valid?.positionMs)
        assertEquals(9000L, valid?.durationMs)

        assertNull(parseMediaPilotPlaybackRequest(JSONObject("""{"status":"paused","position_ms":1200.5,"duration_ms":9000}""")))
        assertNull(parseMediaPilotPlaybackRequest(JSONObject("""{"status":"unknown","position_ms":1200,"duration_ms":9000}""")))
        assertNull(parseMediaPilotPlaybackRequest(JSONObject("""{"status":"playing","position_ms":-1,"duration_ms":9000}""")))
        assertNull(parseMediaPilotPlaybackRequest(JSONObject("""{"status":"playing","position_ms":9001,"duration_ms":9000}""")))
        assertNull(parseMediaPilotPlaybackRequest(JSONObject("""{"status":"playing","position_ms":"1200","duration_ms":9000}""")))
        assertNull(parseMediaPilotPlaybackRequest(null))
    }

    @Test fun invalidPlaybackPositionIsRejected() {
        val store = MediaPilotPlaybackStateStore(context)
        assertThrows(IllegalArgumentException::class.java) {
            store.put("alice", "library-item-1", MediaPilotPlaybackStatus.PLAYING, 121L, 120L)
        }
    }
}
