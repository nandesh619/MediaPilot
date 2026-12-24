package app.mediapilot.providers

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeIndexerHttpClientTest {
    @Test
    fun rejectsPlainHttpBeforeOpeningConnection() = runBlocking {
        val client = NativeIndexerHttpClient(maxRetries = 0)
        try {
            client.get("http://example.org/indexer")
            throw AssertionError("Expected HTTPS validation to reject plain HTTP")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("HTTPS"))
        }
    }

    @Test
    fun rejectsInvalidTimeoutAndRetryConfiguration() {
        try {
            NativeIndexerHttpClient(connectTimeoutMillis = 100)
            throw AssertionError("Expected invalid timeout to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().isNotBlank())
        }

        try {
            NativeIndexerHttpClient(maxRetries = 4)
            throw AssertionError("Expected excessive retry count to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().isNotBlank())
        }
    }

    @Test
    fun acceptsBoundedConfiguration() {
        val client = NativeIndexerHttpClient(
            connectTimeoutMillis = 2_000,
            readTimeoutMillis = 3_000,
            maxRetries = 2,
        )
        assertEquals(NativeIndexerHttpClient::class, client::class)
    }
}
