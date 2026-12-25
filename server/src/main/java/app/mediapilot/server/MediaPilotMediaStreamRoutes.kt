package app.mediapilot.server

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.InputStream

/**
 * The app supplies authorization/catalogue/storage resolution. This module owns
 * HTTP semantics and streams only the requested bytes; it never accepts a path
 * or document URI from the client.
 */
fun interface MediaStreamResolver {
    suspend fun resolve(call: ApplicationCall, id: String): MediaStreamResolution
}

sealed interface MediaStreamResolution {
    data object AlreadyResponded : MediaStreamResolution

    data class Rejected(
        val status: HttpStatusCode,
        val code: String,
        val message: String
    ) : MediaStreamResolution

    data class Available(
        val length: Long,
        val contentType: ContentType,
        val openStreamAt: (Long) -> InputStream
    ) : MediaStreamResolution
}

fun Route.mediaStreamRoutes(resolver: MediaStreamResolver) {
    head("/api/v1/library/{id}/stream") {
        respondMediaStream(call, resolver, headOnly = true)
    }
    get("/api/v1/library/{id}/stream") {
        respondMediaStream(call, resolver, headOnly = false)
    }
}

private suspend fun respondMediaStream(
    call: ApplicationCall,
    resolver: MediaStreamResolver,
    headOnly: Boolean
) {
    val id = call.parameters["id"].orEmpty()
    if (id.isBlank()) {
        call.respondApiError(HttpStatusCode.BadRequest, "INVALID_LIBRARY_ID", "A library item id is required")
        return
    }

    val resolution = try {
        resolver.resolve(call, id)
    } catch (error: Exception) {
        call.respondApiError(
            HttpStatusCode.InternalServerError,
            if (headOnly) "MEDIA_HEAD_FAILED" else "MEDIA_STREAM_FAILED",
            error.message ?: "Could not access media"
        )
        return
    }

    when (resolution) {
        MediaStreamResolution.AlreadyResponded -> return
        is MediaStreamResolution.Rejected -> {
            call.respondApiError(resolution.status, resolution.code, resolution.message)
            return
        }
        is MediaStreamResolution.Available -> Unit
    }

    val media = resolution as MediaStreamResolution.Available
    if (media.length < 0L) {
        call.respondApiError(HttpStatusCode.Conflict, "MEDIA_LENGTH_UNKNOWN", "The storage provider does not expose a seekable file length")
        return
    }

    call.response.headers.append(HttpHeaders.AcceptRanges, "bytes")
    call.response.headers.append(HttpHeaders.CacheControl, "private, no-store")
    call.response.headers.append(HttpHeaders.ContentType, media.contentType.toString())

    // HEAD describes the complete representation and intentionally ignores Range.
    if (headOnly) {
        call.response.headers.append(HttpHeaders.ContentLength, media.length.toString())
        call.respondOutputStream(media.contentType, HttpStatusCode.OK) { }
        return
    }

    val plan = MediaByteRangeParser.responsePlan(
        call.request.headers[HttpHeaders.Range],
        media.length
    )
    if (plan.contentRange != null) {
        call.response.headers.append(HttpHeaders.ContentRange, plan.contentRange)
    }
    if (plan.statusCode == 416) {
        call.response.headers.append(HttpHeaders.ContentLength, "0")
        call.respond(HttpStatusCode(416, "Range Not Satisfiable"))
        return
    }

    call.response.headers.append(HttpHeaders.ContentLength, plan.contentLength.toString())
    val start = plan.range?.start ?: 0L
    val responseStatus = if (plan.statusCode == 206) HttpStatusCode.PartialContent else HttpStatusCode.OK
    call.respondOutputStream(media.contentType, responseStatus) {
        withContext(Dispatchers.IO) {
            media.openStreamAt(start).use { input ->
                val buffer = ByteArray(64 * 1024)
                var remaining = plan.contentLength
                while (remaining > 0L) {
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read < 0) throw EOFException("Media file ended before the requested range")
                    if (read == 0) continue
                    write(buffer, 0, read)
                    remaining -= read
                }
            }
        }
    }
}

private suspend fun ApplicationCall.respondApiError(
    status: HttpStatusCode,
    code: String,
    message: String
) {
    val escaped = message
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\r", "\\r")
        .replace("\n", "\\n")
    respondText(
        """{"api_version":"v1","error":{"code":"$code","message":"$escaped"}}""",
        ContentType.Application.Json,
        status
    )
}
