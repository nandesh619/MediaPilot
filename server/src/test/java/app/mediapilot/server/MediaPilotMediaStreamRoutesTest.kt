package app.mediapilot.server

import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import io.ktor.server.routing.routing
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class MediaPilotMediaStreamRoutesTest {
    private val payload = "0123456789".toByteArray()

    private fun resolver(authorized: Boolean = true) = MediaStreamResolver { _, id ->
        when {
            !authorized -> MediaStreamResolution.Rejected(
                HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid session is required"
            )
            id == "adult" -> MediaStreamResolution.Rejected(
                HttpStatusCode.NotFound, "LIBRARY_ITEM_NOT_FOUND", "Media does not exist"
            )
            id == "offline" -> MediaStreamResolution.Rejected(
                HttpStatusCode.ServiceUnavailable, "MEDIA_STORAGE_OFFLINE", "Media storage is unavailable"
            )
            id == "missing" -> MediaStreamResolution.Rejected(
                HttpStatusCode.NotFound, "LIBRARY_ITEM_NOT_FOUND", "Media does not exist"
            )
            else -> MediaStreamResolution.Available(
                length = payload.size.toLong(),
                contentType = io.ktor.http.ContentType.Video.MP4,
                openStreamAt = { offset ->
                    ByteArrayInputStream(payload.copyOfRange(offset.toInt(), payload.size))
                }
            )
        }
    }

    @Test fun fullGetStreamsTheCompleteRepresentation() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }
        val response = client.get("/api/v1/library/movie-1/stream")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("bytes", response.headers[HttpHeaders.AcceptRanges])
        assertEquals(payload.size.toString(), response.headers[HttpHeaders.ContentLength])
        assertArrayEquals(payload, response.bodyAsText().toByteArray())
    }

    @Test fun rangeGetStreamsOnlyRequestedBytes() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }
        val response = client.get("/api/v1/library/movie-1/stream") {
            header(HttpHeaders.Range, "bytes=3-6")
        }
        assertEquals(HttpStatusCode.PartialContent, response.status)
        assertEquals("bytes 3-6/10", response.headers[HttpHeaders.ContentRange])
        assertEquals("4", response.headers[HttpHeaders.ContentLength])
        assertArrayEquals("3456".toByteArray(), response.bodyAsText().toByteArray())
    }

    @Test fun unsatisfiableRangeReturns416() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }
        val response = client.get("/api/v1/library/movie-1/stream") {
            header(HttpHeaders.Range, "bytes=99-100")
        }
        assertEquals(HttpStatusCode(416, "Range Not Satisfiable"), response.status)
        assertEquals("bytes */10", response.headers[HttpHeaders.ContentRange])
        assertEquals("", response.bodyAsText())
    }

    @Test fun headReturnsFullLengthAndIgnoresRange() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }
        val response = client.head("/api/v1/library/movie-1/stream") {
            header(HttpHeaders.Range, "bytes=3-6")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("10", response.headers[HttpHeaders.ContentLength])
        assertEquals("bytes", response.headers[HttpHeaders.AcceptRanges])
        assertEquals("", response.bodyAsText())
    }

    @Test fun unauthorizedAndMissingItemsDoNotStream() = testApplication {
        application {
            routing {
                mediaStreamRoutes(resolver(authorized = false))
            }
        }
        val response = client.get("/api/v1/library/movie-1/stream")
        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertTrue(response.bodyAsText().contains("UNAUTHORIZED"))
    }

    @Test fun missingItemReturnsNotFound() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }
        val response = client.get("/api/v1/library/missing/stream")
        assertEquals(HttpStatusCode.NotFound, response.status)
        assertTrue(response.bodyAsText().contains("LIBRARY_ITEM_NOT_FOUND"))
    }

    @Test fun restrictedCatalogueItemIsIndistinguishableFromMissingItem() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }
        val response = client.get("/api/v1/library/adult/stream")
        assertEquals(HttpStatusCode.NotFound, response.status)
        assertTrue(response.bodyAsText().contains("LIBRARY_ITEM_NOT_FOUND"))
    }

    @Test fun offlineStorageReturnsServiceUnavailable() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }
        val response = client.get("/api/v1/library/offline/stream")
        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        assertTrue(response.bodyAsText().contains("MEDIA_STORAGE_OFFLINE"))
    }

    @Test fun openEndedAndSuffixRangesStreamExpectedBytes() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }

        val openEnded = client.get("/api/v1/library/movie-1/stream") {
            header(HttpHeaders.Range, "bytes=7-")
        }
        assertEquals(HttpStatusCode.PartialContent, openEnded.status)
        assertEquals("bytes 7-9/10", openEnded.headers[HttpHeaders.ContentRange])
        assertArrayEquals("789".toByteArray(), openEnded.bodyAsText().toByteArray())

        val suffix = client.get("/api/v1/library/movie-1/stream") {
            header(HttpHeaders.Range, "bytes=-3")
        }
        assertEquals(HttpStatusCode.PartialContent, suffix.status)
        assertEquals("bytes 7-9/10", suffix.headers[HttpHeaders.ContentRange])
        assertArrayEquals("789".toByteArray(), suffix.bodyAsText().toByteArray())
    }

    @Test fun malformedAndMultipleRangesAreRejected() = testApplication {
        application { routing { mediaStreamRoutes(resolver()) } }

        val malformed = client.get("/api/v1/library/movie-1/stream") {
            header(HttpHeaders.Range, "bytes=not-a-range")
        }
        assertEquals(HttpStatusCode(416, "Range Not Satisfiable"), malformed.status)

        val multiple = client.get("/api/v1/library/movie-1/stream") {
            header(HttpHeaders.Range, "bytes=0-1,4-5")
        }
        assertEquals(HttpStatusCode(416, "Range Not Satisfiable"), multiple.status)
    }

    @Test fun routePreservesOffsetsBeyondTwoGigabytes() = testApplication {
        val expectedOffset = 4_999_999_998L
        var actualOffset = -1L
        val largeResolver = MediaStreamResolver { _, _ ->
            MediaStreamResolution.Available(
                length = 5_000_000_000L,
                contentType = io.ktor.http.ContentType.Video.MP4,
                openStreamAt = { offset ->
                    actualOffset = offset
                    ByteArrayInputStream("XY".toByteArray())
                }
            )
        }
        application { routing { mediaStreamRoutes(largeResolver) } }
        val response = client.get("/api/v1/library/large/stream") {
            header(HttpHeaders.Range, "bytes=4999999998-4999999999")
        }
        assertEquals(HttpStatusCode.PartialContent, response.status)
        assertEquals("bytes 4999999998-4999999999/5000000000", response.headers[HttpHeaders.ContentRange])
        assertEquals(expectedOffset, actualOffset)
        assertArrayEquals("XY".toByteArray(), response.bodyAsText().toByteArray())
    }
}
