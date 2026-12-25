package app.mediapilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.ktor.server.application.*
import io.ktor.server.response.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.http.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import app.mediapilot.providers.*
import app.mediapilot.indexer.IndexerCategory
import app.mediapilot.indexer.IndexerCatalog
import app.mediapilot.library.LibraryCatalogStore
import app.mediapilot.library.SafStorageAccess
import app.mediapilot.server.MediaPilotAccount
import app.mediapilot.server.MediaPilotAccountStore
import app.mediapilot.server.MediaPilotRole
import app.mediapilot.server.MediaPilotSession
import app.mediapilot.server.MediaPilotPrincipal
import app.mediapilot.library.NsfwClassification
import app.mediapilot.server.MediaPilotAccessPolicy
import app.mediapilot.server.MediaPilotCatalogAccessPolicy
import app.mediapilot.server.MediaPilotResourceOwnershipStore
import app.mediapilot.server.MediaPilotLoginRateLimiter
import app.mediapilot.server.MediaPilotPlaybackStateStore
import app.mediapilot.server.MediaPilotPlaybackStatus
import app.mediapilot.server.parseMediaPilotPlaybackRequest
import app.mediapilot.server.MediaPilotApiContract
import app.mediapilot.server.MediaPilotServerRuntime
import app.mediapilot.server.MediaStreamResolver
import app.mediapilot.server.MediaStreamResolution
import app.mediapilot.server.mediaStreamRoutes
import app.mediapilot.server.CpuCounters
import app.mediapilot.server.CpuUsageCalculator
import app.mediapilot.server.OwnedResourceType
import app.mediapilot.logging.MediaPilotLogStore
import app.mediapilot.logging.classifyMediaPilotApiEvent
import androidx.documentfile.provider.DocumentFile
import android.net.Uri
import android.os.StatFs
import android.app.ActivityManager
import android.os.Environment
import kotlin.math.max
import kotlinx.coroutines.flow.collect
import java.io.File

private data class TmdbMediaMetadata(val adult: Boolean, val canonicalTitle: String, val year: Int?)

class MediaPilotWebService : Service() {
    private var server: MediaPilotServerRuntime? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        MediaPilotLogStore(this).record("INFO", "WEB_SERVER", "Web server service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val stoppingServer = server
            server = null
            try {
                stoppingServer?.stop(500, 1000)
            } catch (failure: Exception) {
                android.util.Log.w("MediaPilotWebService", "Web server stop reported an error", failure)
            } finally {
                getSharedPreferences("mediapilot", MODE_PRIVATE).edit()
                    .putBoolean(RUNNING_PREF, false).apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification())
        val tokenPrefs = getSharedPreferences("mediapilot", MODE_PRIVATE)
        if (tokenPrefs.getString(TOKEN_PREF, null).isNullOrBlank()) {
            val generated = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(java.security.SecureRandom().generateSeed(32))
            tokenPrefs.edit().putString(TOKEN_PREF, generated).apply()
            MediaPilotLogStore(this).record("INFO", "WEB_SERVER", "Owner access token generated")
        }
        MediaPilotLogStore(this).record("INFO", "WEB_SERVER", "Starting local web server")
        if (server == null) {
            server = runCatching { MediaPilotServerRuntime(PORT).start {
                routing {
                    intercept(ApplicationCallPipeline.Call) {
                        val path = call.request.path()
                        val method = call.request.httpMethod.value
                        val startedAt = System.currentTimeMillis()
                        try {
                            proceed()
                            if (path.startsWith("/api/") && path != "/api/v1/logs") {
                                val status = call.response.status()?.value ?: 200
                                val event = classifyMediaPilotApiEvent(method, path, status)
                                MediaPilotLogStore(this@MediaPilotWebService).record(
                                    event.level,
                                    event.source,
                                    "$method $path → $status · ${System.currentTimeMillis() - startedAt} ms"
                                )
                            }
                        } catch (failure: Throwable) {
                            val event = classifyMediaPilotApiEvent(method, path, 500)
                            MediaPilotLogStore(this@MediaPilotWebService).record(
                                "ERROR", event.source, "$method $path failed · ${failure.javaClass.simpleName}"
                            )
                            throw failure
                        }
                    }
                    get("/") { call.respondText(assets.open("mediapilot-web.html").bufferedReader().use { it.readText() }, ContentType.Text.Html) }

                    get("/api/v1/auth/status") {
                        // Public setup probe reveals only whether first Root enrollment has happened.
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        try {
                            call.respondText(
                                JSONObject().put("api_version", "v1")
                                    .put("root_enrolled", store.hasRootAccount())
                                    .put("enrollment_requires_legacy_token", true).toString(),
                                ContentType.Application.Json
                            )
                        } finally {
                            store.close()
                        }
                    }
                    // One-time enrollment is protected by the existing owner-held server token.
                    post("/api/v1/auth/enroll-root") {
                        if (!requireAuthorization(call)) return@post
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                        if (body == null) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_BODY", "A valid JSON body is required")
                            return@post
                        }
                        val password = body.optString("password").toCharArray()
                        try {
                            val account = store.enrollInitialRoot(
                                body.optString("username"), body.optString("display_name"), password
                            )
                            call.respondText(
                                JSONObject().put("api_version", "v1").put("account", account.toPublicJson()).toString(),
                                ContentType.Application.Json, HttpStatusCode.Created
                            )
                        } catch (error: IllegalStateException) {
                            respondApiError(call, HttpStatusCode.Conflict, "ROOT_ALREADY_ENROLLED", error.message ?: "Root is already enrolled")
                        } catch (error: IllegalArgumentException) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_ACCOUNT", error.message ?: "Invalid account details")
                        } catch (error: Exception) {
                            if (error.javaClass.simpleName.contains("Constraint")) {
                                respondApiError(call, HttpStatusCode.Conflict, "USERNAME_EXISTS", "Username is already in use")
                            } else {
                                respondApiError(call, HttpStatusCode.InternalServerError, "ENROLLMENT_FAILED", "Could not create the Root account")
                            }
                        } finally {
                            password.fill(0.toChar())
                            store.close()
                        }
                    }
                    post("/api/v1/auth/login") {
                        val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                        if (body == null) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_BODY", "A valid JSON body is required")
                            return@post
                        }
                        val peer = call.request.local.remoteHost.ifBlank { "unknown-peer" }
                        val limiter = MediaPilotLoginRateLimiter.processWide
                        val retryAfter = limiter.retryAfterMillis(peer)
                        if (retryAfter != null) {
                            call.response.headers.append(HttpHeaders.RetryAfter, ((retryAfter + 999) / 1000).toString())
                            respondApiError(call, HttpStatusCode.TooManyRequests, "LOGIN_RATE_LIMITED", "Too many failed sign-in attempts. Try again later.")
                            return@post
                        }
                        val password = body.optString("password").toCharArray()
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        try {
                            val account = store.authenticate(body.optString("username"), password)
                            if (account == null) {
                                limiter.recordFailure(peer)
                                respondApiError(call, HttpStatusCode.Unauthorized, "INVALID_CREDENTIALS", "Username or password is incorrect")
                                return@post
                            }
                            limiter.recordSuccess(peer)
                            val (session, token) = store.createSession(account.id)
                            call.respondText(
                                JSONObject().put("api_version", "v1").put("token", token)
                                    .put("token_type", "Bearer").put("expires_at", session.expiresAt)
                                    .put("account", account.toPublicJson()).toString(),
                                ContentType.Application.Json
                            )
                        } finally {
                            password.fill(0.toChar())
                            store.close()
                        }
                    }
                    get("/api/v1/auth/me") {
                        val session = requireUserSession(call) ?: return@get
                        call.respondText(
                            JSONObject().put("api_version", "v1").put("account", session.account.toPublicJson())
                                .put("session", JSONObject().put("id", session.id).put("expires_at", session.expiresAt)).toString(),
                            ContentType.Application.Json
                        )
                    }
                    post("/api/v1/auth/logout") {
                        val token = bearerToken(call) ?: run {
                            respondApiError(call, HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid Bearer session is required")
                            return@post
                        }
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        try {
                            if (!store.revokeSession(token)) {
                                respondApiError(call, HttpStatusCode.Unauthorized, "INVALID_SESSION", "Session is expired or already revoked")
                            } else {
                                call.respondText(JSONObject().put("api_version", "v1").put("status", "logged_out").toString(), ContentType.Application.Json)
                            }
                        } finally {
                            store.close()
                        }
                    }
                    post("/api/v1/auth/rotate") {
                        val token = bearerToken(call) ?: run {
                            respondApiError(call, HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid Bearer session is required")
                            return@post
                        }
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        try {
                            val rotated = store.rotateSession(token)
                            if (rotated == null) {
                                respondApiError(call, HttpStatusCode.Unauthorized, "INVALID_SESSION", "Session is expired, revoked, or disabled")
                            } else {
                                val (session, replacementToken) = rotated
                                call.respondText(
                                    JSONObject().put("api_version", "v1").put("token", replacementToken)
                                        .put("token_type", "Bearer").put("expires_at", session.expiresAt)
                                        .put("account", session.account.toPublicJson()).toString(),
                                    ContentType.Application.Json
                                )
                            }
                        } finally {
                            store.close()
                        }
                    }
                    get("/api/v1/admin/users") {
                        val session = requireRootSession(call) ?: return@get
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        try {
                            call.respondText(
                                JSONObject().put("api_version", "v1").put("users",
                                    JSONArray().apply { store.listAccounts().forEach { put(it.toPublicJson()) } }).toString(),
                                ContentType.Application.Json
                            )
                        } finally {
                            store.close()
                        }
                    }
                    post("/api/v1/admin/users") {
                        val session = requireRootSession(call) ?: return@post
                        val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                        if (body == null) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_BODY", "A valid JSON body is required")
                            return@post
                        }
                        val role = MediaPilotRole.parse(body.optString("role"))
                        if (role != MediaPilotRole.NORMAL_USER && role != MediaPilotRole.RESTRICTED_USER) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_ROLE", "Only NORMAL_USER and RESTRICTED_USER accounts can be created here")
                            return@post
                        }
                        val password = body.optString("password").toCharArray()
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        try {
                            val account = store.createAccount(
                                body.optString("username"), body.optString("display_name"), role!!, password,
                                nsfwAllowed = role == MediaPilotRole.NORMAL_USER && body.optBoolean("nsfw_allowed", false)
                            )
                            call.respondText(
                                JSONObject().put("api_version", "v1").put("account", account.toPublicJson()).toString(),
                                ContentType.Application.Json, HttpStatusCode.Created
                            )
                        } catch (error: IllegalArgumentException) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_ACCOUNT", error.message ?: "Invalid account details")
                        } catch (error: Exception) {
                            if (error.javaClass.simpleName.contains("Constraint")) {
                                respondApiError(call, HttpStatusCode.Conflict, "USERNAME_EXISTS", "Username is already in use")
                            } else {
                                respondApiError(call, HttpStatusCode.InternalServerError, "ACCOUNT_CREATE_FAILED", "Could not create account")
                            }
                        } finally {
                            password.fill(0.toChar())
                            store.close()
                        }
                    }
                    delete("/api/v1/admin/users/{id}") {
                        val session = requireRootSession(call) ?: return@delete
                        val id = call.parameters["id"].orEmpty()
                        if (id.isBlank()) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_USER_ID", "A user id is required")
                            return@delete
                        }
                        if (id == session.account.id) {
                            respondApiError(call, HttpStatusCode.Conflict, "CANNOT_DELETE_SELF", "You cannot delete the account you are currently using")
                            return@delete
                        }
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        val ownership = MediaPilotResourceOwnershipStore(this@MediaPilotWebService)
                        try {
                            val target = store.getAccount(id)
                            if (target == null) {
                                respondApiError(call, HttpStatusCode.NotFound, "USER_NOT_FOUND", "Account does not exist")
                                return@delete
                            }
                            if (target.role == MediaPilotRole.ROOT) {
                                respondApiError(call, HttpStatusCode.Conflict, "ROOT_DELETE_FORBIDDEN", "Root accounts cannot be deleted through user management")
                                return@delete
                            }
                            ownership.withResourceLock {
                                ownership.removeAllForOwnerLocked(id)
                                check(store.deleteUserAccount(id)) { "Account could not be deleted." }
                            }
                            call.respondText(
                                JSONObject().put("api_version", "v1").put("status", "deleted").put("user_id", id)
                                    .put("ownership_detached", true).toString(),
                                ContentType.Application.Json
                            )
                        } catch (error: Exception) {
                            respondApiError(call, HttpStatusCode.InternalServerError, "USER_DELETE_FAILED", error.message ?: "Could not delete user")
                        } finally {
                            ownership.close()
                            store.close()
                        }
                    }
                    patch("/api/v1/admin/users/{id}/access") {
                        val session = requireRootSession(call) ?: return@patch
                        val id = call.parameters["id"].orEmpty()
                        val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                        if (id.isBlank() || body == null || !body.has("enabled") || !body.has("nsfw_allowed")) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_ACCESS_UPDATE", "Provide enabled and nsfw_allowed")
                            return@patch
                        }
                        if (body.opt("enabled") !is Boolean || body.opt("nsfw_allowed") !is Boolean) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_ACCESS_UPDATE", "enabled and nsfw_allowed must be booleans")
                            return@patch
                        }
                        val store = MediaPilotAccountStore(this@MediaPilotWebService)
                        try {
                            val existing = store.getAccount(id)
                            if (existing == null) {
                                respondApiError(call, HttpStatusCode.NotFound, "USER_NOT_FOUND", "Account does not exist")
                                return@patch
                            }
                            if (existing.role == MediaPilotRole.ROOT && !body.getBoolean("enabled") &&
                                store.listAccounts().count { it.role == MediaPilotRole.ROOT && it.enabled } <= 1) {
                                respondApiError(call, HttpStatusCode.Conflict, "LAST_ROOT_ACCOUNT", "The last Root account cannot be disabled")
                                return@patch
                            }
                            store.updateAccountAccess(id, body.getBoolean("enabled"), body.getBoolean("nsfw_allowed"))
                            val updated = store.getAccount(id) ?: existing
                            call.respondText(JSONObject().put("api_version", "v1").put("account", updated.toPublicJson()).toString(), ContentType.Application.Json)
                        } finally {
                            store.close()
                        }
                    }
                    get("/api/status") {
                        if (!authorized(call.request.headers["X-MediaPilot-Token"])) {
                            call.respond(HttpStatusCode.Unauthorized, "Unauthorized")
                        } else {
                            call.respondText(
                                JSONObject().put("service", "MediaPilot Web").put("status", "running").toString(),
                                ContentType.Application.Json
                            )
                        }
                    }
                    get("/api/v1/search") {
                        if (!requireAuthorization(call)) return@get
                        val query = call.request.queryParameters["q"].orEmpty().trim()
                        val type = call.request.queryParameters["type"].orEmpty()
                        if (query.isBlank() || query.length > 200 || type !in listOf("movie", "tv")) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_SEARCH_QUERY", "Provide q (1–200 characters) and type=movie or tv")
                            return@get
                        }
                        val principal = resolvePrincipal(call) ?: return@get
                        val adultAllowed = MediaPilotAccessPolicy.canAccessMedia(principal, isNsfw = true)
                        val includeAdult = adultAllowed &&
                            (principal.role == MediaPilotRole.ROOT || call.request.queryParameters["include_adult"] == "true")
                        proxyTmdb(call, "/search/$type", mapOf(
                            "query" to query,
                            "include_adult" to includeAdult.toString()
                        ), apiVersioned = true)
                    }
                    get("/api/v1/metadata/{type}/{id}") {
                        if (!requireAuthorization(call)) return@get
                        val type = call.parameters["type"].orEmpty()
                        val id = call.parameters["id"]?.toIntOrNull()
                        if (type !in listOf("movie", "tv") || id == null || id <= 0) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_METADATA_ID", "Provide type=movie or tv and a positive numeric id")
                            return@get
                        }
                        proxyTmdb(
                            call,
                            "/$type/$id",
                            mapOf("append_to_response" to "credits,videos,watch/providers"),
                            enforceAdultAccess = true,
                            apiVersioned = true
                        )
                    }
                    get("/api/v1/playback/{id}") {
                        val principal = resolvePrincipal(call)
                        if (principal == null) {
                            respondApiError(call, HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid Bearer session or legacy owner token is required")
                            return@get
                        }
                        val id = call.parameters["id"].orEmpty()
                        if (id.isBlank()) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_MEDIA_ID", "A library media id is required")
                            return@get
                        }
                        val catalog = LibraryCatalogStore(this@MediaPilotWebService)
                        try {
                            val item = catalog.get(id)
                            if (item == null || !MediaPilotCatalogAccessPolicy.canAccess(principal, item.nsfwClassification)) {
                                respondApiError(call, HttpStatusCode.NotFound, "MEDIA_NOT_FOUND", "Media item does not exist")
                                return@get
                            }
                            val state = MediaPilotPlaybackStateStore(this@MediaPilotWebService).get(principal.userId, id)
                            val response = JSONObject().put("api_version", "v1").put("media_id", id)
                            if (state == null) {
                                response.put("state", JSONObject.NULL)
                            } else {
                                response.put("state", JSONObject()
                                    .put("status", state.status.name.lowercase())
                                    .put("position_ms", state.positionMs)
                                    .put("duration_ms", state.durationMs)
                                    .put("updated_at", state.updatedAt))
                            }
                            call.respondText(response.toString(), ContentType.Application.Json)
                        } finally {
                            catalog.close()
                        }
                    }
                    put("/api/v1/playback/{id}") {
                        val principal = resolvePrincipal(call)
                        if (principal == null) {
                            respondApiError(call, HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid Bearer session or legacy owner token is required")
                            return@put
                        }
                        val id = call.parameters["id"].orEmpty()
                        val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                        val playbackRequest = parseMediaPilotPlaybackRequest(body)
                        if (id.isBlank() || playbackRequest == null) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_PLAYBACK_STATE", "Provide a valid status and integer position_ms/duration_ms with position_ms between zero and duration_ms")
                            return@put
                        }
                        val status = playbackRequest.status
                        val position = playbackRequest.positionMs
                        val duration = playbackRequest.durationMs
                        if (position < 0L || duration < 0L || position > duration) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_PLAYBACK_STATE", "status must be playing, paused or stopped and position_ms must be within duration_ms")
                            return@put
                        }
                        val catalog = LibraryCatalogStore(this@MediaPilotWebService)
                        try {
                            val item = catalog.get(id)
                            if (item == null || !MediaPilotCatalogAccessPolicy.canAccess(principal, item.nsfwClassification)) {
                                respondApiError(call, HttpStatusCode.NotFound, "MEDIA_NOT_FOUND", "Media item does not exist")
                                return@put
                            }
                            val saved = try {
                                MediaPilotPlaybackStateStore(this@MediaPilotWebService)
                                    .put(principal.userId, id, status, position, duration)
                            } catch (error: IllegalArgumentException) {
                                respondApiError(call, HttpStatusCode.BadRequest, "INVALID_PLAYBACK_STATE", error.message ?: "Invalid playback state")
                                return@put
                            }
                            call.respondText(
                                JSONObject().put("api_version", "v1").put("media_id", id)
                                    .put("state", JSONObject().put("status", saved.status.name.lowercase())
                                        .put("position_ms", saved.positionMs).put("duration_ms", saved.durationMs)
                                        .put("updated_at", saved.updatedAt)).toString(),
                                ContentType.Application.Json
                            )
                        } finally {
                            catalog.close()
                        }
                    }
                    get("/api/search") {
                        if (!requireAuthorization(call)) return@get
                        val query = call.request.queryParameters["q"].orEmpty().trim()
                        val type = call.request.queryParameters["type"].orEmpty()
                        if (query.isBlank() || type !in listOf("movie", "tv")) {
                            call.respond(HttpStatusCode.BadRequest, "Provide q and type=movie or tv")
                            return@get
                        }
                        val principal = resolvePrincipal(call) ?: return@get
                        val adultAllowed = MediaPilotAccessPolicy.canAccessMedia(principal, isNsfw = true)
                        // Root search includes adult results by default. Normal users must
                        // explicitly request them and still need the per-account permission.
                        val includeAdult = adultAllowed &&
                            (principal.role == MediaPilotRole.ROOT || call.request.queryParameters["include_adult"] == "true")
                        proxyTmdb(call, "/search/$type", mapOf("query" to query, "include_adult" to includeAdult.toString()))
                    }
                    get("/api/discover") {
                        if (!requireAuthorization(call)) return@get
                        val type = call.request.queryParameters["type"].orEmpty().ifBlank { "movie" }
                        if (type !in listOf("movie", "tv")) {
                            call.respond(HttpStatusCode.BadRequest, "type must be movie or tv")
                            return@get
                        }
                        val params = linkedMapOf<String, String>(
                            "include_adult" to "false",
                            "include_video" to "false",
                            "sort_by" to "popularity.desc",
                            "page" to (call.request.queryParameters["page"]?.toIntOrNull()?.coerceIn(1, 500) ?: 1).toString()
                        )
                        val genres = call.request.queryParameters["with_genres"]?.takeIf { it.matches(Regex("[0-9,]+")) }
                        if (genres != null) params["with_genres"] = genres
                        var year = call.request.queryParameters["year"]?.toIntOrNull()
                        if (year != null && year in 1900..2100) {
                            params[if (type == "movie") "primary_release_year" else "first_air_date_year"] = year.toString()
                        }
                        val minRating = call.request.queryParameters["min_rating"]?.toDoubleOrNull()
                        if (minRating != null && minRating in 0.0..10.0) params["vote_average.gte"] = minRating.toString()
                        val minVotes = call.request.queryParameters["min_votes"]?.toIntOrNull()
                        if (minVotes != null && minVotes in 0..1000000) params["vote_count.gte"] = minVotes.toString()
                        val language = call.request.queryParameters["original_language"]?.takeIf { it.matches(Regex("[a-z]{2}")) }
                        if (language != null) params["with_original_language"] = language
                        val runtimeMin = call.request.queryParameters["runtime_min"]?.toIntOrNull()
                        val runtimeMax = call.request.queryParameters["runtime_max"]?.toIntOrNull()
                        if (type == "movie") {
                            if (runtimeMin != null && runtimeMin in 1..600) params["with_runtime.gte"] = runtimeMin.toString()
                            if (runtimeMax != null && runtimeMax in 1..600) params["with_runtime.lte"] = runtimeMax.toString()
                        }
                        val sort = call.request.queryParameters["sort_by"]
                            ?.takeIf { it in listOf("popularity.desc", "vote_average.desc", "primary_release_date.desc", "primary_release_date.asc", "vote_count.desc") }
                            ?: "popularity.desc"
                        params["sort_by"] = sort
                        proxyTmdb(call, "/discover/$type", params)
                    }
                    get("/api/trending") {
                        if (!requireAuthorization(call)) return@get
                        val type = call.request.queryParameters["type"].orEmpty().ifBlank { "movie" }
                        if (type !in listOf("movie", "tv")) {
                            call.respond(HttpStatusCode.BadRequest, "type must be movie or tv")
                            return@get
                        }
                        proxyTmdb(call, "/trending/$type/week", emptyMap())
                    }
                    get("/api/details") {
                        if (!requireAuthorization(call)) return@get
                        val type = call.request.queryParameters["type"].orEmpty()
                        val id = call.request.queryParameters["id"]?.toIntOrNull()
                        if (type !in listOf("movie", "tv") || id == null || id <= 0) {
                            call.respond(HttpStatusCode.BadRequest, "Provide a valid type and id")
                            return@get
                        }
                        proxyTmdb(call, "/$type/$id", mapOf("append_to_response" to "credits,videos,watch/providers"), enforceAdultAccess = true)
                    }
                    get("/api/releases") {
                        if (!requireAuthorization(call)) return@get
                        var title = call.request.queryParameters["title"].orEmpty().trim()
                        val type = call.request.queryParameters["type"].orEmpty()
                        val resolution = call.request.queryParameters["resolution"].orEmpty()
                        val language = call.request.queryParameters["language"].orEmpty()
                        val originalLanguage = call.request.queryParameters["original_language"]
                        var year = call.request.queryParameters["year"]?.toIntOrNull()
                        val rawCategory = call.request.queryParameters["category"] ?: type
                        val principal = resolvePrincipal(call) ?: return@get
                        if (rawCategory.equals("nsfw", ignoreCase = true) && !MediaPilotCatalogAccessPolicy.canAccess(principal, NsfwClassification.NSFW)) {
                            respondApiError(call, HttpStatusCode.Forbidden, "NSFW_ACCESS_DENIED", "This account is not permitted to search NSFW releases")
                            return@get
                        }
                        if (principal.role != MediaPilotRole.ROOT) {
                            val tmdbId = call.request.queryParameters["tmdb_id"]?.toIntOrNull() ?: 0
                            val metadata = lookupTmdbMetadata(type, tmdbId)
                            if (metadata == null) {
                                respondApiError(call, HttpStatusCode.BadRequest, "TMDB_VERIFICATION_REQUIRED", "A valid TMDB id is required and its metadata must be verifiable before release search")
                                return@get
                            }
                            if (metadata.adult && !MediaPilotCatalogAccessPolicy.canAccess(principal, NsfwClassification.NSFW)) {
                                respondApiError(call, HttpStatusCode.Forbidden, "NSFW_ACCESS_DENIED", "This account is not permitted to search releases for this title")
                                return@get
                            }
                            title = metadata.canonicalTitle
                            if (metadata.year != null) year = metadata.year
                        }
                        val category = IndexerCategory.fromApi(rawCategory)
                        if (title.isBlank() || type !in listOf("movie", "tv") || category == null ||
                            resolution !in listOf("2160p", "1080p", "720p", "576p", "480p") ||
                            language !in listOf("English", "Hindi")) {
                            call.respond(HttpStatusCode.BadRequest, "Invalid title, category, resolution or audio preference")
                            return@get
                        }
                        try {
                            val mediaType = if (type == "movie") MediaType.MOVIE else MediaType.TV
                            val enabledIds = enabledIndexerIds()
                            val providers = IndexerCatalog.builtIn().providersFor(category)
                                .filter { it.id in enabledIds && mediaType in it.supportedMedia }
                            val coordinator = ProviderSearchCoordinator(providers)
                            val found = mutableListOf<ProviderResult>()
                            val health = JSONArray()
                            coordinator.search(MediaQuery(title, year, mediaType)).collect { event ->
                                when (event) {
                                    is ProviderSearchEvent.Results -> found.addAll(event.results)
                                    is ProviderSearchEvent.Finished -> health.put(JSONObject()
                                        .put("provider", event.providerId)
                                        .put("health", event.status.health.name.lowercase())
                                        .put("error", event.status.lastError ?: JSONObject.NULL))
                                }
                            }
                            val preferences = ReleaseMatchPreferences(
                                    resolution, language,
                                    originalLanguage = originalLanguage,
                                    expectedTitle = title,
                                    year = year,
                                    mediaType = mediaType
                                )
                            val ranked = ReleaseMatcher.rank(found, preferences)
                            val rows = JSONArray()
                            ranked.forEachIndexed { index, match ->
                                rows.put(JSONObject()
                                    .put("rank", index + 1)
                                    .put("provider", match.result.providerId)
                                    .put("title", match.result.releaseTitle)
                                    .put("magnet", match.result.magnetUri ?: JSONObject.NULL)
                                    .put("resolution", match.metadata.resolution)
                                    .put("source", match.metadata.source)
                                    .put("language_verified", match.languageVerified)
                                    .put("language_reason", match.languageReason)
                                    .put("seeders", match.result.seeders ?: 0)
                                    .put("leechers", match.result.leechers ?: 0)
                                    .put("size_bytes", match.result.sizeBytes ?: JSONObject.NULL))
                            }
                            call.respondText(JSONObject().put("category", category.name.lowercase()).put("results", rows).put("provider_status", health).toString(), ContentType.Application.Json)
                        } catch (error: Exception) {
                            call.respond(HttpStatusCode.BadGateway, error.message ?: "Release search failed")
                        }
                    }
                    post("/api/auto-download") {
                        if (!requireAuthorization(call)) return@post
                        try {
                            val body = JSONObject(call.receiveText())
                            var title = body.optString("title").trim()
                            val type = body.optString("type")
                            val resolution = body.optString("resolution")
                            val language = body.optString("language")
                            val originalLanguage = body.optString("original_language").takeIf { it.isNotBlank() }
                            var isNsfwDownload = body.optString("category").equals("nsfw", ignoreCase = true)
                            var year = body.optString("year").toIntOrNull()
                            val rawCategory = body.optString("category").ifBlank { type }
                            val principal = resolvePrincipal(call) ?: return@post
                            if (rawCategory.equals("nsfw", ignoreCase = true) && !MediaPilotCatalogAccessPolicy.canAccess(principal, NsfwClassification.NSFW)) {
                                respondApiError(call, HttpStatusCode.Forbidden, "NSFW_ACCESS_DENIED", "This account is not permitted to request NSFW downloads")
                                return@post
                            }
                            // A Normal/Restricted account must tie a request to a TMDB
                            // record so the server, not the client, decides adult status.
                            if (principal.role != MediaPilotRole.ROOT) {
                                val tmdbId = body.optInt("tmdb_id", 0)
                                if (tmdbId <= 0) {
                                    respondApiError(call, HttpStatusCode.BadRequest, "TMDB_ID_REQUIRED", "A valid TMDB id is required for user download requests")
                                    return@post
                                }
                                val metadata = lookupTmdbMetadata(type, tmdbId)
                                if (metadata == null) {
                                    respondApiError(call, HttpStatusCode.BadGateway, "TMDB_METADATA_UNAVAILABLE", "Could not verify media classification; request denied")
                                    return@post
                                }
                                if (metadata.adult && !MediaPilotCatalogAccessPolicy.canAccess(principal, NsfwClassification.NSFW)) {
                                    respondApiError(call, HttpStatusCode.Forbidden, "NSFW_ACCESS_DENIED", "This account is not permitted to request this title")
                                    return@post
                                }
                                title = metadata.canonicalTitle
                                isNsfwDownload = metadata.adult || isNsfwDownload
                                if (metadata.year != null) year = metadata.year
                            }
                            val category = IndexerCategory.fromApi(rawCategory)
                            if (title.isBlank() || type !in listOf("movie", "tv") || category == null ||
                                resolution !in listOf("2160p", "1080p", "720p", "576p", "480p") ||
                                language !in listOf("English", "Hindi")) {
                                call.respond(HttpStatusCode.BadRequest, "Invalid title, category, resolution or audio preference")
                                return@post
                            }
                            val engine = MediaPilotTorrentService.engine
                                ?: run {
                                    call.respond(HttpStatusCode.ServiceUnavailable, "Torrent service is starting. Try again shortly.")
                                    return@post
                                }
                            val mediaType = if (type == "movie") MediaType.MOVIE else MediaType.TV
                            val enabledIds = enabledIndexerIds()
                            val providers = IndexerCatalog.builtIn().providersFor(category)
                                .filter { it.id in enabledIds && mediaType in it.supportedMedia }
                            val coordinator = ProviderSearchCoordinator(providers)
                            val found = mutableListOf<ProviderResult>()
                            coordinator.search(MediaQuery(title, year, mediaType)).collect { event ->
                                if (event is ProviderSearchEvent.Results) found.addAll(event.results)
                            }
                            val ranked = ReleaseMatcher.rank(
                                found,
                                ReleaseMatchPreferences(resolution, language, originalLanguage = originalLanguage)
                            )
                            val best = ranked.firstOrNull { it.languageVerified && !it.result.magnetUri.isNullOrBlank() }
                                ?: run {
                                    val monitorId = java.util.UUID.randomUUID().toString()
                                    val monitored = JSONObject()
                                        .put("id", monitorId)
                                        .put("title", title)
                                        .put("type", type)
                                        .put("category", category.name.lowercase())
                                        .put("resolution", resolution)
                                        .put("language", language)
                                        .put("original_language", originalLanguage ?: "")
                                        .put("year", year ?: 0)
                                        .put("monitored", true)
                                        .put("owner_user_id", principal.userId)
                                        .put("attempts", 0)
                                        .put("state", "waiting")
                                        .put("created_at", System.currentTimeMillis())
                                    MediaPilotResourceOwnershipStore(this@MediaPilotWebService).use { ownership ->
                                        ownership.withResourceLock {
                                            MonitoringWorker.saveAndSchedule(this@MediaPilotWebService, monitored)
                                            ownership.assignLocked(monitorId, OwnedResourceType.WANTED, principal.userId)
                                        }
                                    }
                                    call.respondText(
                                        JSONObject().put("status", "monitored")
                                            .put("message", "No suitable release found. MediaPilot will search again automatically.")
                                            .put("monitor_id", monitorId).toString(),
                                        ContentType.Application.Json
                                    )
                                    return@post
                                }
                            val torrentId = MediaPilotResourceOwnershipStore(this@MediaPilotWebService).use { ownership ->
                                ownership.withResourceLock {
                                    val addedId = engine.addMagnet(best.result.magnetUri!!, File(filesDir, "downloads"), isNsfw = isNsfwDownload)
                                    // Legacy queue rows may predate account ownership. Preserve Root
                                    // ownership before attaching the requesting account to that hash.
                                    if (!ownership.hasOwners(addedId, OwnedResourceType.DOWNLOAD) &&
                                        principal.role != MediaPilotRole.ROOT
                                    ) {
                                        ownership.assignLocked(addedId, OwnedResourceType.DOWNLOAD, "legacy-owner")
                                    }
                                    ownership.assignLocked(addedId, OwnedResourceType.DOWNLOAD, principal.userId)
                                    addedId
                                }
                            }
                            MonitorRecordStore.markManualGrab(
                                this@MediaPilotWebService, title, type, year, best.result.releaseTitle
                            )
                            call.respondText(
                                JSONObject().put("status", "added")
                                    .put("title", best.result.releaseTitle)
                                    .put("provider", best.result.providerId)
                                    .put("resolution", best.metadata.resolution)
                                    .put("language", best.languageReason)
                                    .toString(),
                                ContentType.Application.Json
                            )
                        } catch (error: Exception) {
                            call.respond(HttpStatusCode.BadGateway, error.message ?: "Could not find or add the best release")
                        }
                    }
                    post("/api/download") {
                        if (!requireRootAuthorization(call)) return@post
                        try {
                            val body = JSONObject(call.receiveText())
                            val magnet = body.optString("magnet").trim()
                            if (!magnet.startsWith("magnet:?", ignoreCase = true)) {
                                call.respond(HttpStatusCode.BadRequest, "A valid magnet link is required")
                                return@post
                            }
                            val engine = MediaPilotTorrentService.engine
                                ?: run {
                                    call.respond(HttpStatusCode.ServiceUnavailable, "Torrent service is starting. Try again shortly.")
                                    return@post
                                }
                            val principal = resolvePrincipal(call)
                                ?: run { respondApiError(call, HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid account session is required"); return@post }
                            val isNsfw = body.optBoolean("is_nsfw", false)
                            val torrentId = engine.addMagnet(magnet, File(filesDir, "downloads"), isNsfw = isNsfw)
                            MediaPilotResourceOwnershipStore(this@MediaPilotWebService).use { ownership ->
                                ownership.withResourceLock {
                                    ownership.assignLocked(torrentId, OwnedResourceType.DOWNLOAD, principal.userId)
                                }
                            }
                            call.respondText(JSONObject().put("status", "added").put("id", torrentId).toString(), ContentType.Application.Json)
                        } catch (error: Exception) {
                            call.respond(HttpStatusCode.BadGateway, error.message ?: "Could not add download")
                        }
                    }
                    get("/api/recommendations") {
                        if (!requireAuthorization(call)) return@get
                        val type = call.request.queryParameters["type"].orEmpty()
                        val id = call.request.queryParameters["id"]?.toIntOrNull()
                        if (type !in listOf("movie", "tv") || id == null || id <= 0) {
                            call.respond(HttpStatusCode.BadRequest, "Provide a valid type and id")
                            return@get
                        }
                        proxyTmdb(call, "/$type/$id/recommendations", emptyMap())
                    }

                    get("/api/v1/wanted") {
                        val session = requireUserSession(call) ?: return@get
                        val isRoot = session.account.role == MediaPilotRole.ROOT
                        val all = MonitorRecordStore.list(this@MediaPilotWebService)
                        val filtered = JSONArray()
                        MediaPilotResourceOwnershipStore(this@MediaPilotWebService).use { ownership ->
                            for (index in 0 until all.length()) {
                                val row = all.optJSONObject(index) ?: continue
                                if (ownership.canAccess(row.optString("id"), OwnedResourceType.WANTED, session.account.id, isRoot)) filtered.put(row)
                            }
                        }
                        call.respondText(JSONObject().put("api_version", "v1").put("wanted", filtered).toString(), ContentType.Application.Json)
                    }
                    delete("/api/v1/wanted/{id}") {
                        val session = requireUserSession(call) ?: return@delete
                        val id = call.parameters["id"].orEmpty()
                        if (id.isBlank()) { respondApiError(call, HttpStatusCode.BadRequest, "INVALID_ID", "A wanted item id is required"); return@delete }
                        val ownership = MediaPilotResourceOwnershipStore(this@MediaPilotWebService)
                        val allowed = ownership.canAccess(id, OwnedResourceType.WANTED, session.account.id, session.account.role == MediaPilotRole.ROOT)
                        if (!allowed) { ownership.close(); respondApiError(call, HttpStatusCode.NotFound, "WANTED_NOT_FOUND", "Wanted item does not exist"); return@delete }
                        val isRoot = session.account.role == MediaPilotRole.ROOT
                        val outcome = ownership.withResourceLock {
                            if (!isRoot) {
                                ownership.removeOwnerLocked(id, OwnedResourceType.WANTED, session.account.id)
                                if (ownership.hasOwners(id, OwnedResourceType.WANTED)) {
                                    "detached"
                                } else {
                                    val removed = MonitorRecordStore.remove(this@MediaPilotWebService, id)
                                    if (removed) ownership.removeLocked(id, OwnedResourceType.WANTED)
                                    else ownership.assignLocked(id, OwnedResourceType.WANTED, session.account.id)
                                    if (removed) "removed" else "missing"
                                }
                            } else {
                                val removed = MonitorRecordStore.remove(this@MediaPilotWebService, id)
                                if (removed) ownership.removeLocked(id, OwnedResourceType.WANTED)
                                if (removed) "removed" else "missing"
                            }
                        }
                        ownership.close()
                        when (outcome) {
                            "detached" -> call.respondText(JSONObject().put("api_version", "v1").put("status", "detached").put("id", id)
                                .put("message", "This account was detached. The wanted monitor remains for its other requester(s).").toString(), ContentType.Application.Json)
                            "removed" -> call.respondText(JSONObject().put("api_version", "v1").put("status", "removed").put("id", id).toString(), ContentType.Application.Json)
                            else -> respondApiError(call, HttpStatusCode.NotFound, "WANTED_NOT_FOUND", "Wanted item does not exist")
                        }
                    }
                    get("/api/v1/indexers") {
                        if (!requireRootAuthorization(call)) return@get
                        val catalog = IndexerCatalog.builtIn()
                        val rows = JSONArray()
                        catalog.descriptors().forEach { item ->
                            rows.put(JSONObject()
                                .put("id", item.id)
                                .put("name", item.displayName)
                                .put("category", item.category.name.lowercase())
                                .put("media_type", if (item.mediaType == MediaType.MOVIE) "movie" else "tv")
                                .put("free", item.isFree)
                                .put("requires_authentication", item.requiresAuthentication)
                                 .put("enabled", indexerPreferences().getBoolean("enabled_" + item.id, item.isFree && !item.requiresAuthentication))
                                .put("health", indexerPreferences().getString("health_" + item.id, "not_checked"))
                                .put("last_checked", indexerPreferences().getLong("checked_" + item.id, 0L))
                                .put("last_error", indexerPreferences().getString("error_" + item.id, "")))
                        }
                        call.respondText(
                            JSONObject().put("api_version", "v1").put("indexers", rows).toString(),
                            ContentType.Application.Json
                        )
                    }
                    post("/api/v1/indexers/{id}/enabled") {
                        if (!requireRootAuthorization(call)) return@post
                        val id = call.parameters["id"].orEmpty()
                        val known = IndexerCatalog.builtIn().descriptors().any { it.id == id }
                        if (!known) {
                            respondApiError(call, HttpStatusCode.NotFound, "INDEXER_NOT_FOUND", "Unknown indexer id")
                            return@post
                        }
                        val body = JSONObject(call.receiveText())
                        if (!body.has("enabled")) {
                            respondApiError(call, HttpStatusCode.BadRequest, "MISSING_ENABLED", "Provide enabled=true or false")
                            return@post
                        }
                        val enabled = body.optBoolean("enabled")
                        indexerPreferences().edit().putBoolean("enabled_" + id, enabled).apply()
                        call.respondText(JSONObject().put("api_version", "v1").put("id", id).put("enabled", enabled).toString(), ContentType.Application.Json)
                    }
                    post("/api/v1/indexers/test") {
                        if (!requireRootAuthorization(call)) return@post
                        val catalog = IndexerCatalog.builtIn()
                        val prefs = indexerPreferences()
                        val providers = catalog.providers().filter { prefs.getBoolean("enabled_" + it.id, true) }
                        val coordinator = ProviderSearchCoordinator(providers, timeoutMillis = 10000)
                        val statuses = JSONArray()
                        for (mediaType in listOf(MediaType.MOVIE, MediaType.TV)) {
                            coordinator.search(MediaQuery("MediaPilotHealthCheck", mediaType = mediaType)).collect { event ->
                                if (event is ProviderSearchEvent.Finished) {
                                    val status = event.status
                                    prefs.edit()
                                        .putString("health_" + status.providerId, status.health.name.lowercase())
                                        .putLong("checked_" + status.providerId, System.currentTimeMillis())
                                        .putString("error_" + status.providerId, status.lastError ?: "")
                                        .apply()
                                    statuses.put(JSONObject().put("id", status.providerId).put("media_type", mediaType.name.lowercase()).put("health", status.health.name.lowercase()).put("error", status.lastError ?: JSONObject.NULL))
                                }
                            }
                        }
                        call.respondText(JSONObject().put("api_version", "v1").put("checked_at", System.currentTimeMillis()).put("results", statuses).toString(), ContentType.Application.Json)
                    }
                    get("/api/v1/storage") {
                        if (!requireRootAuthorization(call)) return@get
                        val libraryPrefs = getSharedPreferences("mediapilot_library", MODE_PRIVATE)
                        val rawTree = libraryPrefs.getString("library_tree_uri", null)
                        val library = JSONObject().put("configured", !rawTree.isNullOrBlank())
                        if (rawTree.isNullOrBlank()) {
                            library.put("state", "not_configured").put("available", false).put("folder_name", JSONObject.NULL)
                        } else {
                            val treeUri = runCatching { Uri.parse(rawTree) }.getOrNull()
                            val inspected = treeUri?.let { runCatching { SafStorageAccess.inspectTree(this@MediaPilotWebService, it) }.getOrNull() }
                            val folderName = treeUri?.let { runCatching { DocumentFile.fromTreeUri(this@MediaPilotWebService, it)?.name }.getOrNull() }
                            library.put("state", inspected?.state?.name?.lowercase() ?: "unavailable")
                                .put("available", inspected?.isAvailable == true)
                                .put("folder_name", folderName ?: JSONObject.NULL)
                        }
                        val downloadDirectory = File(filesDir, "downloads")
                        val downloadStorage = JSONObject()
                            .put("mode", "app_private_internal")
                            .put("configured", true)
                            .put("available", downloadDirectory.parentFile?.canWrite() == true)
                            .put("used_bytes", downloadDirectory.walkTopDown().filter { it.isFile }.sumOf { it.length() })
                        runCatching {
                            val stat = StatFs(downloadDirectory.parentFile?.absolutePath ?: filesDir.absolutePath)
                            downloadStorage.put("available_bytes", stat.availableBytes)
                        }
                        call.respondText(
                            JSONObject().put("api_version", "v1")
                                .put("library", library)
                                .put("downloads", downloadStorage)
                                .toString(),
                            ContentType.Application.Json
                        )
                    }
                    get("/api/v1/settings/tmdb") {
                        if (!requireRootAuthorization(call)) return@get
                        val configured = !getSharedPreferences("mediapilot", MODE_PRIVATE)
                            .getString("tmdb_api_key", "").isNullOrBlank()
                        call.respondText(
                            JSONObject().put("api_version", "v1").put("configured", configured).toString(),
                            ContentType.Application.Json
                        )
                    }
                    put("/api/v1/settings/tmdb") {
                        if (!requireRootAuthorization(call)) return@put
                        val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                        if (body == null || !body.has("api_key") || body.opt("api_key") !is String) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_TMDB_SETTINGS", "Provide api_key as a string")
                            return@put
                        }
                        val apiKey = body.optString("api_key").trim()
                        if (apiKey.length > 256) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_TMDB_KEY", "TMDB API key is too long")
                            return@put
                        }
                        if (apiKey.isNotEmpty()) {
                            val connection = try {
                                (URL("https://api.themoviedb.org/3/configuration?api_key=" +
                                    URLEncoder.encode(apiKey, "UTF-8")).openConnection() as HttpURLConnection).apply {
                                    requestMethod = "GET"
                                    connectTimeout = 8000
                                    readTimeout = 10000
                                }
                            } catch (_: Exception) {
                                respondApiError(call, HttpStatusCode.BadGateway, "TMDB_VALIDATION_FAILED", "Could not reach TMDB to validate this key")
                                return@put
                            }
                            val valid = try { connection.responseCode in 200..299 } catch (_: Exception) { false }
                            connection.disconnect()
                            if (!valid) {
                                respondApiError(call, HttpStatusCode.BadRequest, "TMDB_KEY_REJECTED", "TMDB rejected this API key")
                                return@put
                            }
                        }
                        getSharedPreferences("mediapilot", MODE_PRIVATE).edit()
                            .putString("tmdb_api_key", apiKey).apply()
                        call.respondText(
                            JSONObject().put("api_version", "v1")
                                .put("configured", apiKey.isNotEmpty()).put("status", "saved").toString(),
                            ContentType.Application.Json
                        )
                    }
                    get("/api/v1/settings") {
                        if (!requireRootAuthorization(call)) return@get
                        val prefs = serverSettingsPreferences()
                        call.respondText(
                            JSONObject().put("api_version", "v1")
                                .put("default_resolution", prefs.getString("default_resolution", "1080p"))
                                .put("default_audio_language", prefs.getString("default_audio_language", "English"))
                                .toString(),
                            ContentType.Application.Json
                        )
                    }
                    put("/api/v1/settings") {
                        if (!requireRootAuthorization(call)) return@put
                        val body = try {
                            JSONObject(call.receiveText())
                        } catch (_: Exception) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_SETTINGS_BODY", "A valid JSON settings object is required")
                            return@put
                        }
                        val prefs = serverSettingsPreferences()
                        val resolution = if (body.has("default_resolution")) body.optString("default_resolution") else prefs.getString("default_resolution", "1080p").orEmpty()
                        val audioLanguage = if (body.has("default_audio_language")) body.optString("default_audio_language") else prefs.getString("default_audio_language", "English").orEmpty()
                        if (resolution !in listOf("2160p", "1080p", "720p", "576p", "480p")) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_DEFAULT_RESOLUTION", "default_resolution must be 2160p, 1080p, 720p, 576p or 480p")
                            return@put
                        }
                        if (audioLanguage !in listOf("English", "Hindi")) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_DEFAULT_AUDIO_LANGUAGE", "default_audio_language must be English or Hindi")
                            return@put
                        }
                        prefs.edit().putString("default_resolution", resolution)
                            .putString("default_audio_language", audioLanguage).apply()
                        call.respondText(
                            JSONObject().put("api_version", "v1")
                                .put("default_resolution", resolution)
                                .put("default_audio_language", audioLanguage)
                                .put("status", "saved").toString(),
                            ContentType.Application.Json
                        )
                    }
                    get("/api/v1/health") {
                        if (!requireAuthorization(call)) return@get
                        val engine = MediaPilotTorrentService.engine
                        val memoryManager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
                        val memoryInfo = ActivityManager.MemoryInfo()
                        memoryManager.getMemoryInfo(memoryInfo)
                        val runtime = Runtime.getRuntime()
                        val appUsedMemory = max(0L, runtime.totalMemory() - runtime.freeMemory())
                        val cpu = readCpuUsagePercent()
                        val storageStat = StatFs(filesDir.absolutePath)
                        val volumes = JSONArray()
                        val externalDirectories = runCatching { getExternalFilesDirs(null).toList() }
                            .getOrElse { emptyList() }
                        externalDirectories.forEachIndexed { index, directory ->
                            val removable = directory != null && Environment.isExternalStorageRemovable(directory)
                            val mounted = directory != null && directory.exists() && directory.canRead()
                            val row = JSONObject()
                                .put("kind", if (removable) "removable" else if (index == 0) "primary_external" else "external")
                                .put("state", if (directory == null) "unavailable" else if (mounted) "mounted" else "disconnected")
                                .put("available", mounted)
                                .put("path_available", directory != null)
                            if (mounted && directory != null) {
                                runCatching {
                                    val stat = StatFs(directory.absolutePath)
                                    row.put("total_bytes", stat.totalBytes).put("available_bytes", stat.availableBytes)
                                }
                            }
                            volumes.put(row)
                        }
                        // SAF tree grants are independent of app-specific external-files
                        // paths; report the actual selected library destination separately.
                        val selectedTree = getSharedPreferences("mediapilot_library", MODE_PRIVATE)
                            .getString("library_tree_uri", null)
                        val libraryStorage = if (selectedTree.isNullOrBlank()) {
                            JSONObject().put("selected", false).put("state", "not_configured")
                        } else {
                            val status = SafStorageAccess.inspectTree(this@MediaPilotWebService, Uri.parse(selectedTree))
                            JSONObject().put("selected", true)
                                .put("state", status.state.name.lowercase())
                                .put("readable", status.canRead)
                                .put("writable", status.canWrite)
                                .put("available", status.isAvailable)
                        }
                        call.respondText(
                            JSONObject().put("api_version", "v1").put("service", "mediapilot")
                                .put("status", if (engine?.isStarted() == true) "running" else "starting")
                                .put("torrent_engine_started", engine?.isStarted() == true)
                                .put("timestamp", System.currentTimeMillis())
                                .put("cpu", JSONObject().put("usage_percent", cpu ?: JSONObject.NULL))
                                .put("memory", JSONObject().put("app_used_bytes", appUsedMemory)
                                    .put("app_max_bytes", runtime.maxMemory())
                                    .put("system_available_bytes", memoryInfo.availMem)
                                    .put("system_total_bytes", memoryInfo.totalMem))
                                .put("storage", JSONObject().put("total_bytes", storageStat.totalBytes)
                                    .put("available_bytes", storageStat.availableBytes)
                                    .put("used_bytes", storageStat.totalBytes - storageStat.availableBytes))
                                .put("volumes", volumes).put("library_storage", libraryStorage).toString(),
                            ContentType.Application.Json
                        )
                    }
                    get("/api/v1/downloads") {
                        val session = requireUserSession(call) ?: return@get
                        val engine = MediaPilotTorrentService.engine
                        if (engine == null) {
                            respondApiError(call, HttpStatusCode.ServiceUnavailable, "ENGINE_STARTING", "Torrent engine is starting")
                            return@get
                        }
                        try {
                            val rows = JSONArray()
                            val isRoot = session.account.role == MediaPilotRole.ROOT
                            MediaPilotResourceOwnershipStore(this@MediaPilotWebService).use { ownership ->
                            engine.snapshots().filter { item -> ownership.canAccess(item.id, OwnedResourceType.DOWNLOAD, session.account.id, isRoot) }.forEach { item ->
                                rows.put(JSONObject().put("id", item.id).put("name", item.name)
                                    .put("state", item.state.name.lowercase()).put("progress", item.progress)
                                    .put("downloaded_bytes", item.downloadedBytes).put("total_bytes", item.totalBytes)
                                    .put("download_rate_bytes_per_second", item.downloadRate)
                                    .put("upload_rate_bytes_per_second", item.uploadRate).put("peers", item.peers)
                                    .put("paused", item.paused).put("finished", item.finished)
                                    .put("error", item.error ?: JSONObject.NULL))
                            }
                            }
                            call.respondText(JSONObject().put("api_version", "v1").put("downloads", rows).toString(), ContentType.Application.Json)
                        } catch (error: Exception) {
                            respondApiError(call, HttpStatusCode.InternalServerError, "DOWNLOAD_LIST_FAILED", error.message ?: "Could not read downloads")
                        }
                    }
                    post("/api/v1/downloads/{id}/pause") {
                        val session = requireUserSession(call) ?: return@post
                        val id = call.parameters["id"].orEmpty()
                        val ownership = MediaPilotResourceOwnershipStore(this@MediaPilotWebService)
                        val allowed = ownership.canAccess(id, OwnedResourceType.DOWNLOAD, session.account.id, session.account.role == MediaPilotRole.ROOT)
                        ownership.close()
                        if (!allowed) { respondApiError(call, HttpStatusCode.NotFound, "DOWNLOAD_NOT_FOUND", "Download does not exist"); return@post }
                        val engine = MediaPilotTorrentService.engine
                        if (id.isBlank() || engine == null) { respondApiError(call, if (id.isBlank()) HttpStatusCode.BadRequest else HttpStatusCode.ServiceUnavailable, if (id.isBlank()) "INVALID_ID" else "ENGINE_STARTING", "A valid torrent id and running engine are required"); return@post }
                        try { engine.pause(id); call.respondText(JSONObject().put("api_version", "v1").put("status", "paused").put("id", id).toString(), ContentType.Application.Json) }
                        catch (error: Exception) { respondApiError(call, HttpStatusCode.Conflict, "PAUSE_FAILED", error.message ?: "Could not pause torrent") }
                    }
                    post("/api/v1/downloads/{id}/resume") {
                        val session = requireUserSession(call) ?: return@post
                        val id = call.parameters["id"].orEmpty()
                        val ownership = MediaPilotResourceOwnershipStore(this@MediaPilotWebService)
                        val allowed = ownership.canAccess(id, OwnedResourceType.DOWNLOAD, session.account.id, session.account.role == MediaPilotRole.ROOT)
                        ownership.close()
                        if (!allowed) { respondApiError(call, HttpStatusCode.NotFound, "DOWNLOAD_NOT_FOUND", "Download does not exist"); return@post }
                        val engine = MediaPilotTorrentService.engine
                        if (id.isBlank() || engine == null) { respondApiError(call, if (id.isBlank()) HttpStatusCode.BadRequest else HttpStatusCode.ServiceUnavailable, if (id.isBlank()) "INVALID_ID" else "ENGINE_STARTING", "A valid torrent id and running engine are required"); return@post }
                        try { engine.resume(id); call.respondText(JSONObject().put("api_version", "v1").put("status", "resumed").put("id", id).toString(), ContentType.Application.Json) }
                        catch (error: Exception) { respondApiError(call, HttpStatusCode.Conflict, "RESUME_FAILED", error.message ?: "Could not resume torrent") }
                    }
                    post("/api/v1/downloads/pause-all") {
                        if (!requireRootAuthorization(call)) return@post
                        val engine = MediaPilotTorrentService.engine
                        if (engine == null) {
                            respondApiError(call, HttpStatusCode.ServiceUnavailable, "ENGINE_STARTING", "Torrent engine is starting")
                            return@post
                        }
                        try {
                            engine.pauseAll()
                            call.respondText(JSONObject().put("api_version", "v1").put("status", "paused").toString(), ContentType.Application.Json)
                        } catch (error: Exception) {
                            respondApiError(call, HttpStatusCode.Conflict, "PAUSE_ALL_FAILED", error.message ?: "Could not pause downloads")
                        }
                    }
                    post("/api/v1/downloads/resume-all") {
                        if (!requireRootAuthorization(call)) return@post
                        val engine = MediaPilotTorrentService.engine
                        if (engine == null) {
                            respondApiError(call, HttpStatusCode.ServiceUnavailable, "ENGINE_STARTING", "Torrent engine is starting")
                            return@post
                        }
                        try {
                            engine.resumeAll()
                            call.respondText(JSONObject().put("api_version", "v1").put("status", "resumed").toString(), ContentType.Application.Json)
                        } catch (error: Exception) {
                            respondApiError(call, HttpStatusCode.Conflict, "RESUME_ALL_FAILED", error.message ?: "Could not resume downloads")
                        }
                    }
                    post("/api/v1/downloads/{id}/remove") {
                        val session = requireUserSession(call) ?: return@post
                        val id = call.parameters["id"].orEmpty()
                        val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                        if (id.isBlank() || body == null || !body.has("delete_files") || body.opt("delete_files") !is Boolean) { respondApiError(call, HttpStatusCode.BadRequest, "REMOVAL_CHOICE_REQUIRED", "Explicitly provide delete_files=true or false. No files were changed."); return@post }
                        val ownership = MediaPilotResourceOwnershipStore(this@MediaPilotWebService)
                        val allowed = ownership.canAccess(id, OwnedResourceType.DOWNLOAD, session.account.id, session.account.role == MediaPilotRole.ROOT)
                        if (!allowed) { ownership.close(); respondApiError(call, HttpStatusCode.NotFound, "DOWNLOAD_NOT_FOUND", "Download does not exist"); return@post }
                        val engine = MediaPilotTorrentService.engine
                        if (engine == null) { ownership.close(); respondApiError(call, HttpStatusCode.ServiceUnavailable, "ENGINE_STARTING", "Torrent engine is starting"); return@post }
                        try {
                            val deleteFiles = body.getBoolean("delete_files")
                            val isRoot = session.account.role == MediaPilotRole.ROOT
                            val outcome = ownership.withResourceLock {
                                if (!isRoot) {
                                    ownership.removeOwnerLocked(id, OwnedResourceType.DOWNLOAD, session.account.id)
                                    if (ownership.hasOwners(id, OwnedResourceType.DOWNLOAD)) {
                                        "detached"
                                    } else if (!engine.remove(id, deleteFiles)) {
                                        ownership.assignLocked(id, OwnedResourceType.DOWNLOAD, session.account.id)
                                        "missing"
                                    } else {
                                        ownership.removeLocked(id, OwnedResourceType.DOWNLOAD)
                                        "removed"
                                    }
                                } else if (!engine.remove(id, deleteFiles)) {
                                    "missing"
                                } else {
                                    ownership.removeLocked(id, OwnedResourceType.DOWNLOAD)
                                    "removed"
                                }
                            }
                            when (outcome) {
                                "detached" -> call.respondText(JSONObject().put("api_version", "v1").put("status", "detached").put("id", id)
                                    .put("downloaded_files_deleted", false)
                                    .put("message", "This account was detached. The shared download continues for its other requester(s).").toString(), ContentType.Application.Json)
                                "missing" -> respondApiError(call, HttpStatusCode.NotFound, "TORRENT_NOT_FOUND", "Torrent does not exist")
                                else -> call.respondText(JSONObject().put("api_version", "v1").put("status", "removed").put("id", id)
                                    .put("downloaded_files_deleted", deleteFiles).toString(), ContentType.Application.Json)
                            }
                        } catch (error: Exception) { respondApiError(call, HttpStatusCode.Conflict, "REMOVE_FAILED", error.message ?: "Could not remove torrent") }
                        finally { ownership.close() }
                    }
                    get("/api/v1/library") {
                        if (!requireAuthorization(call)) return@get
                        val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 50
                        val offset = call.request.queryParameters["offset"]?.toIntOrNull() ?: 0
                        val query = call.request.queryParameters["q"].orEmpty().trim()
                        val availability = call.request.queryParameters["availability"]
                            ?.takeIf { it.isNotBlank() }
                            ?.let { value ->
                                runCatching {
                                    app.mediapilot.library.CatalogAvailability.valueOf(value.uppercase())
                                }.getOrNull()
                            }
                        if (limit !in 1..100 || offset < 0 ||
                            (call.request.queryParameters["availability"]?.isNotBlank() == true && availability == null)
                        ) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_LIBRARY_QUERY",
                                "limit must be 1..100, offset must be non-negative, and availability must be available, storage_offline or missing")
                            return@get
                        }
                        val principal = resolvePrincipal(call) ?: return@get
                        val catalog = app.mediapilot.library.LibraryCatalogStore(this@MediaPilotWebService)
                        try {
                            val all = catalog.list(availability).filter { MediaPilotCatalogAccessPolicy.canAccess(principal, it.nsfwClassification) }
                            val filtered = if (query.isBlank()) all else all.filter {
                                it.title.contains(query, ignoreCase = true) ||
                                    it.relativePath.contains(query, ignoreCase = true)
                            }
                            val page = filtered.drop(offset).take(limit)
                            val rows = JSONArray()
                            page.forEach { item ->
                                rows.put(JSONObject()
                                    .put("id", item.id)
                                    .put("tmdb_id", item.tmdbId ?: JSONObject.NULL)
                                    .put("media_type", item.mediaType)
                                    .put("title", item.title)
                                    .put("year", item.year ?: JSONObject.NULL)
                                    .put("relative_path", item.relativePath)
                                    .put("availability", item.availability.name.lowercase())
                                    .put("nsfw_classification", item.nsfwClassification.name.lowercase())
                                    .put("updated_at", item.updatedAt))
                            }
                            call.respondText(
                                JSONObject().put("api_version", "v1")
                                    .put("total", filtered.size)
                                    .put("limit", limit).put("offset", offset)
                                    .put("items", rows).toString(),
                                ContentType.Application.Json
                            )
                        } catch (error: Exception) {
                            respondApiError(call, HttpStatusCode.InternalServerError, "LIBRARY_LIST_FAILED",
                                error.message ?: "Could not read library catalogue")
                        } finally {
                            catalog.close()
                        }
                    }
                    get("/api/v1/library/{id}") {
                        if (!requireAuthorization(call)) return@get
                        val id = call.parameters["id"].orEmpty()
                        if (id.isBlank()) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_LIBRARY_ID", "A library item id is required")
                            return@get
                        }
                        val principal = resolvePrincipal(call) ?: return@get
                        val catalog = app.mediapilot.library.LibraryCatalogStore(this@MediaPilotWebService)
                        try {
                            val item = catalog.get(id)
                            if (item == null || !MediaPilotCatalogAccessPolicy.canAccess(principal, item.nsfwClassification)) {
                                respondApiError(call, HttpStatusCode.NotFound, "LIBRARY_ITEM_NOT_FOUND", "Library item does not exist")
                            } else {
                                call.respondText(
                                    JSONObject().put("api_version", "v1")
                                        .put("item", JSONObject()
                                            .put("id", item.id)
                                            .put("tmdb_id", item.tmdbId ?: JSONObject.NULL)
                                            .put("media_type", item.mediaType)
                                            .put("title", item.title)
                                            .put("year", item.year ?: JSONObject.NULL)
                                            .put("relative_path", item.relativePath)
                                            .put("availability", item.availability.name.lowercase())
                                            .put("nsfw_classification", item.nsfwClassification.name.lowercase())
                                            .put("updated_at", item.updatedAt))
                                        .toString(),
                                    ContentType.Application.Json
                                )
                            }
                        } catch (error: Exception) {
                            respondApiError(call, HttpStatusCode.InternalServerError, "LIBRARY_ITEM_FAILED",
                                error.message ?: "Could not read library item")
                        } finally {
                            catalog.close()
                        }
                    }
                    /**
                     * Streams a catalogued SAF document. A single HTTP Range header
                     * allows seeking without loading the whole media file into memory.
                     * The document URI is resolved from the catalog, never from input.
                     */
                    patch("/api/v1/library/{id}/classification") {
                        val root = requireRootSession(call) ?: return@patch
                        val id = call.parameters["id"].orEmpty()
                        val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                        val classification = runCatching {
                            NsfwClassification.valueOf(body?.optString("classification")?.uppercase().orEmpty())
                        }.getOrNull()
                        if (id.isBlank() || classification == null) {
                            respondApiError(call, HttpStatusCode.BadRequest, "INVALID_CLASSIFICATION", "Provide a library id and classification: safe or nsfw")
                            return@patch
                        }
                        val catalog = LibraryCatalogStore(this@MediaPilotWebService)
                        try {
                            if (!catalog.updateNsfwClassification(id, classification)) {
                                respondApiError(call, HttpStatusCode.NotFound, "LIBRARY_ITEM_NOT_FOUND", "Library item does not exist")
                            } else {
                                call.respondText(
                                    JSONObject().put("api_version", "v1").put("id", id)
                                        .put("classification", classification.name.lowercase()).toString(),
                                    ContentType.Application.Json
                                )
                            }
                        } finally {
                            catalog.close()
                        }
                    }
                    mediaStreamRoutes(MediaStreamResolver { call, id ->
                        if (!requireAuthorization(call)) {
                            return@MediaStreamResolver MediaStreamResolution.AlreadyResponded
                        }
                        val principal = resolvePrincipal(call)
                            ?: return@MediaStreamResolver MediaStreamResolution.AlreadyResponded
                        val catalog = LibraryCatalogStore(this@MediaPilotWebService)
                        try {
                            val item = catalog.get(id)
                            if (item == null || !MediaPilotCatalogAccessPolicy.canAccess(principal, item.nsfwClassification)) {
                                return@MediaStreamResolver MediaStreamResolution.Rejected(
                                    HttpStatusCode.NotFound, "LIBRARY_ITEM_NOT_FOUND", "Library item does not exist"
                                )
                            }
                            if (item.availability != app.mediapilot.library.CatalogAvailability.AVAILABLE) {
                                return@MediaStreamResolver MediaStreamResolution.Rejected(
                                    HttpStatusCode.ServiceUnavailable, "MEDIA_UNAVAILABLE",
                                    "The media storage is not currently available"
                                )
                            }
                            val uri = Uri.parse(item.documentUri)
                            if (uri.scheme != "content") {
                                return@MediaStreamResolver MediaStreamResolution.Rejected(
                                    HttpStatusCode.Conflict, "INVALID_MEDIA_DOCUMENT",
                                    "The catalogued media document cannot be opened"
                                )
                            }
                            val descriptor = try { contentResolver.openFileDescriptor(uri, "r") } catch (_: Exception) { null }
                            if (descriptor == null) {
                                catalog.updateAvailability(id, app.mediapilot.library.CatalogAvailability.STORAGE_OFFLINE)
                                return@MediaStreamResolver MediaStreamResolution.Rejected(
                                    HttpStatusCode.ServiceUnavailable, "MEDIA_STORAGE_OFFLINE",
                                    "Reconnect the media storage and refresh the library"
                                )
                            }
                            val length = descriptor.use { it.statSize }
                            if (length < 0L) {
                                return@MediaStreamResolver MediaStreamResolution.Rejected(
                                    HttpStatusCode.Conflict, "MEDIA_LENGTH_UNKNOWN",
                                    "The storage provider does not expose a seekable file length"
                                )
                            }
                            val mime = contentResolver.getType(uri)
                                ?.let { runCatching { ContentType.parse(it) }.getOrNull() }
                                ?: ContentType.Application.OctetStream
                            MediaStreamResolution.Available(length, mime) { offset ->
                                val live = contentResolver.openFileDescriptor(uri, "r")
                                    ?: throw java.io.IOException("Media storage disconnected before streaming")
                                val input = android.os.ParcelFileDescriptor.AutoCloseInputStream(live)
                                try {
                                    input.channel.position(offset)
                                } catch (error: Exception) {
                                    input.close()
                                    throw error
                                }
                                input
                            }
                        } finally {
                            catalog.close()
                        }
                    })
                    get("/api/v1/diagnostics") {
                        if (!requireRootAuthorization(call)) return@get
                        val rows = JSONArray()
                        MediaPilotTorrentService.engine?.diagnostics().orEmpty().forEach { rows.put(it) }
                        call.respondText(JSONObject().put("api_version", "v1").put("entries", rows).toString(), ContentType.Application.Json)
                    }
                    get("/api/v1/logs") {
                        if (requireRootSession(call) == null) return@get
                        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 2000) ?: 500
                        val entries = JSONArray().apply {
                            MediaPilotLogStore(this@MediaPilotWebService).read(limit).forEach { entry ->
                                put(JSONObject().put("timestamp", entry.timestamp).put("level", entry.level)
                                    .put("source", entry.source).put("message", entry.message)
                                    .put("display_time", entry.displayTime()))
                            }
                        }
                        call.respondText(JSONObject().put("api_version", "v1").put("entries", entries).toString(), ContentType.Application.Json)
                    }
                    delete("/api/v1/logs") {
                        if (requireRootSession(call) == null) return@delete
                        MediaPilotLogStore(this@MediaPilotWebService).clear()
                        MediaPilotLogStore(this@MediaPilotWebService).record("WARN", "AUDIT", "Root cleared the event log")
                        call.respondText(JSONObject().put("api_version", "v1").put("status", "cleared").toString(), ContentType.Application.Json)
                    }
                }
            } }.getOrElse { failure ->
                android.util.Log.e("MediaPilotWebService", "Web server failed to start", failure)
                MediaPilotLogStore(this).record("ERROR", "WEB_SERVER", "Server start failed: ${failure.message ?: failure.javaClass.simpleName}")
                getSharedPreferences("mediapilot", MODE_PRIVATE).edit().putBoolean(RUNNING_PREF, false).apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            getSharedPreferences("mediapilot", MODE_PRIVATE).edit().putBoolean(RUNNING_PREF, true).apply()
            MediaPilotLogStore(this).record("INFO", "WEB_SERVER", "Web server listening on port $PORT")
        }
        return START_STICKY
    }


    private fun bearerToken(call: ApplicationCall): String? {
        val header = call.request.headers[HttpHeaders.Authorization] ?: return null
        if (!header.startsWith("Bearer ", ignoreCase = true)) return null
        return header.substringAfter(' ').trim().takeIf { it.isNotBlank() }
    }

    private suspend fun requireUserSession(call: ApplicationCall): MediaPilotSession? {
        val token = bearerToken(call)
        if (token == null) {
            respondApiError(call, HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid Bearer session is required")
            return null
        }
        val store = MediaPilotAccountStore(this)
        return try {
            store.resolveSession(token) ?: run {
                respondApiError(call, HttpStatusCode.Unauthorized, "INVALID_SESSION", "Session is expired, revoked, or disabled")
                null
            }
        } finally {
            store.close()
        }
    }

    private suspend fun requireRootSession(call: ApplicationCall): MediaPilotSession? {
        val session = requireUserSession(call) ?: return null
        if (!MediaPilotAccessPolicy.canManageUsers(session.account.principal())) {
            respondApiError(call, HttpStatusCode.Forbidden, "ROOT_REQUIRED", "Only the Root account can manage users")
            return null
        }
        return session
    }

    private fun MediaPilotAccount.toPublicJson() = JSONObject()
        .put("id", id)
        .put("username", username)
        .put("display_name", displayName)
        .put("role", role.name.lowercase())
        .put("nsfw_allowed", nsfwAllowed)
        .put("enabled", enabled)
        .put("created_at", createdAt)
        .put("updated_at", updatedAt)

    private suspend fun respondApiError(call: ApplicationCall, status: HttpStatusCode, code: String, message: String) {
        call.respondText(
            MediaPilotApiContract.errorEnvelope(code, message).toString(),
            ContentType.Application.Json,
            status
        )
    }

    /**
     * All protected routes accept an account Bearer session. The legacy shared
     * token remains a temporary owner credential for existing clients and is
     * treated as Root; remove this compatibility path before multi-user rollout.
     */
    private fun resolvePrincipal(call: ApplicationCall): MediaPilotPrincipal? {
        val token = bearerToken(call)
        if (token != null) {
            val store = MediaPilotAccountStore(this)
            return try { store.resolveSession(token)?.account?.principal() } finally { store.close() }
        }
        if (authorized(call.request.headers["X-MediaPilot-Token"])) {
            return MediaPilotPrincipal("legacy-owner", MediaPilotRole.ROOT, nsfwAllowed = true)
        }
        return null
    }

    private suspend fun requireRootAuthorization(call: ApplicationCall): Boolean {
        val principal = resolvePrincipal(call)
        if (principal == null) {
            respondApiError(call, HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid account session is required")
            return false
        }
        if (!MediaPilotAccessPolicy.canManageServer(principal)) {
            respondApiError(call, HttpStatusCode.Forbidden, "ROOT_REQUIRED", "Root access is required for server administration")
            return false
        }
        return true
    }

    private suspend fun requireAuthorization(call: ApplicationCall): Boolean {
        if (resolvePrincipal(call) != null) return true
        if (call.request.path().startsWith("/api/v1/")) {
            respondApiError(call, HttpStatusCode.Unauthorized, "UNAUTHORIZED", "A valid Bearer session or legacy owner token is required")
        } else {
            call.respond(HttpStatusCode.Unauthorized, "Unauthorized")
        }
        return false
    }

    /** Returns null unless TMDB supplies an authoritative adult flag and canonical title. */
    private fun lookupTmdbMetadata(type: String, tmdbId: Int): TmdbMediaMetadata? {
        if (type !in listOf("movie", "tv") || tmdbId <= 0) return null
        val apiKey = getSharedPreferences("mediapilot", MODE_PRIVATE).getString("tmdb_api_key", "").orEmpty()
        if (apiKey.isBlank()) return null
        val connection = try {
            (URL("https://api.themoviedb.org/3/$type/$tmdbId?api_key=" + URLEncoder.encode(apiKey, "UTF-8"))
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
            }
        } catch (_: Exception) { return null }
        return try {
            if (connection.responseCode !in 200..299) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            if (!json.has("adult")) return null
            val canonicalTitle = if (type == "movie") {
                json.optString("title").ifBlank { json.optString("original_title") }
            } else {
                json.optString("name").ifBlank { json.optString("original_name") }
            }
            if (canonicalTitle.isBlank()) return null
            val date = if (type == "movie") json.optString("release_date") else json.optString("first_air_date")
            TmdbMediaMetadata(json.optBoolean("adult"), canonicalTitle, date.take(4).toIntOrNull())
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun proxyTmdb(
        call: ApplicationCall,
        path: String,
        parameters: Map<String, String>,
        enforceAdultAccess: Boolean = false,
        apiVersioned: Boolean = false
    ) {
        val apiKey = getSharedPreferences("mediapilot", MODE_PRIVATE)
            .getString("tmdb_api_key", "").orEmpty()
        if (apiKey.isBlank()) {
            if (apiVersioned) {
                respondApiError(call, HttpStatusCode.PreconditionFailed, "TMDB_KEY_MISSING", "Add your TMDB API key in MediaPilot Settings")
            } else {
                call.respond(HttpStatusCode.PreconditionFailed, "Add your TMDB API key in MediaPilot Settings")
            }
            return
        }
        try {
            val query = (parameters + ("api_key" to apiKey)).entries.joinToString("&") {
                "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
            }
            val connection = (URL("https://api.themoviedb.org/3$path?$query").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 15000
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val message = runCatching { JSONObject(body).optString("status_message") }.getOrNull()
                    val upstreamMessage = message?.takeIf { it.isNotBlank() } ?: "TMDB request failed (HTTP $code)"
                    if (apiVersioned) {
                        respondApiError(call, HttpStatusCode.BadGateway, "UPSTREAM_TMDB_ERROR", upstreamMessage)
                    } else {
                        call.respond(HttpStatusCode.BadGateway, upstreamMessage)
                    }
                } else {
                    if (enforceAdultAccess) {
                        val adult = runCatching { JSONObject(body).optBoolean("adult", false) }.getOrDefault(false)
                        val principal = resolvePrincipal(call)
                        if (adult && (principal == null || !MediaPilotCatalogAccessPolicy.canAccess(principal, NsfwClassification.NSFW))) {
                            respondApiError(call, HttpStatusCode.NotFound, "MEDIA_NOT_FOUND", "Media item does not exist")
                            return
                        }
                    }
                    if (apiVersioned) {
                        call.respondText(
                            JSONObject().put("api_version", "v1").put("data", JSONObject(body)).toString(),
                            ContentType.Application.Json
                        )
                    } else {
                        call.respondText(body, ContentType.Application.Json)
                    }
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            if (apiVersioned) {
                respondApiError(call, HttpStatusCode.BadGateway, "UPSTREAM_TMDB_ERROR", "TMDB request failed")
            } else {
                call.respond(HttpStatusCode.BadGateway, error.message ?: "TMDB request failed")
            }
        }
    }

    private fun readCpuUsagePercent(): Double? {
        return runCatching {
            val current = File("/proc/stat").bufferedReader().useLines { lines ->
                CpuUsageCalculator.parseProcStat(lines.firstOrNull { it.startsWith("cpu ") }.orEmpty())
            } ?: return null
            val prefs = getSharedPreferences("mediapilot_health", MODE_PRIVATE)
            val previous = CpuCounters(
                idle = prefs.getLong("cpu_idle", -1L),
                total = prefs.getLong("cpu_total", -1L)
            ).takeIf { it.idle >= 0L && it.total >= 0L }
            prefs.edit().putLong("cpu_idle", current.idle).putLong("cpu_total", current.total).apply()
            CpuUsageCalculator.usagePercent(previous, current)
        }.getOrNull()
    }

    private fun serverSettingsPreferences() =
        getSharedPreferences("mediapilot_server_settings", MODE_PRIVATE)

    private fun indexerPreferences() =
        getSharedPreferences("mediapilot_indexers", MODE_PRIVATE)

    private fun enabledIndexerIds(): Set<String> {
        val prefs = indexerPreferences()
        return IndexerCatalog.builtIn().providers()
            .filter { provider ->
                val descriptor = IndexerCatalog.builtIn().descriptors().firstOrNull { it.id == provider.id }
                prefs.getBoolean("enabled_" + provider.id, descriptor?.let { it.isFree && !it.requiresAuthentication } ?: false)
            }
            .map { it.id }.toSet()
    }

    private fun authorized(supplied: String?): Boolean {
        val expected = getSharedPreferences("mediapilot", MODE_PRIVATE)
            .getString(TOKEN_PREF, null) ?: return false
        return supplied != null && supplied == expected
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("MediaPilot Web is running")
            .setContentText("Discovery and media management available on port $PORT")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "MediaPilot Web", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        val stoppingServer = server
        server = null
        try {
            stoppingServer?.stop(500, 1000)
        } catch (failure: Exception) {
            MediaPilotLogStore(this).record("ERROR", "WEB_SERVER", "Web server shutdown failed: ${failure.javaClass.simpleName}")
            android.util.Log.w("MediaPilotWebService", "Web server shutdown reported an error", failure)
        } finally {
            MediaPilotLogStore(this).record("INFO", "WEB_SERVER", "Web server service stopped")
            getSharedPreferences("mediapilot", MODE_PRIVATE).edit()
                .putBoolean(RUNNING_PREF, false).apply()
            super.onDestroy()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PORT = 8787
        const val TOKEN_PREF = "web_access_token"
        const val RUNNING_PREF = "web_running"
        const val ACTION_STOP = "app.mediapilot.action.STOP_WEB"
        private const val CHANNEL_ID = "mediapilot_web"
        private const val NOTIFICATION_ID = 8787

        private val WEB_PAGE = """
<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="theme-color" content="#10151f"><title>MediaPilot</title>
<style>
:root{color-scheme:dark;--bg:#10151f;--panel:#1b2535;--muted:#aab7c9;--accent:#c8f29b;--line:#334258}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:#f4f6fa;font:15px system-ui,-apple-system,sans-serif}
header{position:fixed;inset:0 auto 0 0;width:238px;z-index:8;background:#121a27;border-right:1px solid var(--line);padding:22px 16px;display:flex;flex-direction:column;gap:24px}
.brand{font-size:22px;font-weight:750;letter-spacing:-.5px}.brand span{color:var(--accent)}
nav{display:flex;flex-direction:column;gap:8px;overflow:auto;margin:0}nav button,.chip{background:transparent;color:var(--muted);border:1px solid transparent;border-radius:12px;padding:12px 14px;text-align:left;white-space:nowrap}
nav button.active,.primary{background:var(--accent);color:#152033;border-color:var(--accent)}
main{max-width:1180px;margin:0 0 0 238px;padding:24px 28px 60px}.menu-toggle{display:none}.hero{padding:22px;border-radius:20px;background:linear-gradient(120deg,#243b56,#20283b 65%,#29334a);margin-bottom:26px}
h1{font-size:clamp(27px,5vw,42px);margin:0 0 8px;letter-spacing:-1px}.muted{color:var(--muted)}.search{display:flex;gap:9px;margin-top:18px;flex-wrap:wrap}.search #q{order:1;flex:1;min-width:180px}.search #type{order:2;min-width:125px}.search .primary{order:3}.filter-row{display:flex;align-items:center;gap:9px;margin-top:12px;color:var(--muted);font-size:14px}.filter-row input{min-width:auto;accent-color:var(--accent)}
input,select{background:#111a28;border:1px solid var(--line);color:white;border-radius:11px;padding:12px;font:inherit;min-width:0}
#q{flex:1;min-width:180px}button{cursor:pointer;font:inherit;border-radius:11px;padding:11px 15px;border:1px solid var(--line);background:var(--panel);color:white}
button:disabled{opacity:.5;cursor:wait}.section-head{display:flex;align-items:end;justify-content:space-between;margin:28px 0 14px;gap:12px}
h2{font-size:21px;margin:0}.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(145px,1fr));gap:16px}
.poster{border:0;background:none;padding:0;text-align:left;min-width:0}.poster img{display:block;width:100%;aspect-ratio:2/3;object-fit:cover;border-radius:13px;background:#263449}
.poster .name{display:block;font-weight:650;margin-top:8px;line-height:1.25}.poster .meta{display:block;color:var(--muted);font-size:13px;margin-top:4px}
#status{min-height:24px;color:var(--muted);margin:12px 0}.token{display:flex;gap:8px;flex-wrap:wrap;margin:16px 0}.token input{flex:1;min-width:220px}
.detail{display:grid;grid-template-columns:minmax(150px,260px) 1fr;gap:24px;background:var(--panel);padding:20px;border-radius:18px}
.detail img{width:100%;border-radius:12px}.detail h2{font-size:30px;margin:4px 0 10px}.detail p{line-height:1.55}
.backdrop{width:100%;max-height:390px;object-fit:cover;border-radius:16px;margin-bottom:18px}.release-panel{margin-top:18px;padding:14px;background:#111a28;border:1px solid var(--line);border-radius:14px}.release-panel h3{margin:0 0 12px}.release-controls{display:flex;gap:8px;flex-wrap:wrap}.release-controls select{flex:1;min-width:110px}.release-list{display:grid;gap:10px;margin-top:12px}.release-card{padding:12px;border:1px solid var(--line);border-radius:12px}.release-card b{display:block;line-height:1.4}.release-card p{font-size:13px;margin:7px 0}.release-card button{margin-top:6px}.subsection{margin:24px 0}.subsection h3{margin:0 0 12px;font-size:19px}.people{display:grid;grid-template-columns:repeat(auto-fill,minmax(105px,1fr));gap:12px}.person{background:var(--panel);border-radius:12px;overflow:hidden}.person img{width:100%;aspect-ratio:2/3;object-fit:cover}.person div{padding:8px;font-size:13px}.person b{display:block}.season{padding:12px;background:var(--panel);border-radius:12px}.season b{display:block}.trailer{display:inline-block;color:var(--accent);padding:10px 0}
.pills{display:flex;flex-wrap:wrap;gap:7px;margin:12px 0}.pill{border:1px solid var(--line);padding:5px 9px;border-radius:999px;color:var(--muted);font-size:12px}
.filter-panel{display:grid;grid-template-columns:repeat(auto-fit,minmax(145px,1fr));gap:12px;padding:16px;margin:16px 0 24px;background:linear-gradient(145deg,#102d37,#172634);border:1px solid #176477;border-radius:18px;box-shadow:0 12px 32px #00151d55}.filter-panel .field{display:grid;gap:6px}.filter-panel label{font-size:12px;color:var(--muted);font-weight:650}.filter-panel select,.filter-panel input{width:100%}.genre-picks{grid-column:1/-1;display:flex;flex-wrap:wrap;gap:7px}.genre-picks label{display:flex;align-items:center;gap:6px;padding:7px 10px;border:1px solid var(--line);border-radius:999px;background:#101a27;color:#eaf7fa;font-size:12px}.genre-picks input{accent-color:#00c5d8;min-width:auto}.filter-actions{grid-column:1/-1;display:flex;justify-content:flex-end;gap:8px;flex-wrap:wrap}.filter-panel .primary,nav button.active,.brand span{--accent:#00c5d8}.filter-panel .primary{background:#00c5d8;border-color:#00c5d8;color:#05212a}.filter-toggle{display:flex;align-items:center;justify-content:space-between;gap:10px;margin:18px 0 8px}.filter-toggle button{border-color:#176477;color:#7ceafa}.hidden{display:none!important}.empty{padding:25px;border:1px dashed var(--line);border-radius:14px;color:var(--muted)}
@media(max-width:760px){header{width:238px;transform:translateX(-100%);transition:transform .2s ease;box-shadow:12px 0 32px #0008}header.open{transform:translateX(0)}main{margin:0;padding:70px 18px 60px}.menu-toggle{display:block;position:fixed;z-index:7;top:12px;left:12px;padding:9px 13px;background:#1b2535;border:1px solid var(--line)}.detail{grid-template-columns:110px 1fr;padding:13px;gap:13px}.detail h2{font-size:22px}.grid{grid-template-columns:repeat(3,minmax(0,1fr));gap:11px}}
</style></head><body>
<header><div class="brand">Media<span>Pilot</span></div><nav aria-label="Main navigation">
<button class="active" data-view="dashboard">Dashboard</button><button data-view="discover">Discover</button><button data-view="movies">Movies</button><button data-view="tv">TV Shows</button><button data-view="search">Search</button>
</nav></header>
<button class="menu-toggle" id="menuToggle" aria-label="Open navigation">☰</button><main>
<div class="token" id="connectionPanel"><input id="token" type="password" autocomplete="off" placeholder="MediaPilot access token"><button id="saveToken">Connect</button></div>
<div id="status" role="status">Enter your access token to connect.</div>
<section id="dashboard"><div class="hero"><h1>MediaPilot Server</h1><div class="muted">Your Android media server is running on this device.</div></div><div class="grid" id="serverStats"><div class="empty">Connect to load server status.</div></div><div class="section-head"><h2>Downloads</h2><button id="refreshDownloads">Refresh</button></div><div id="downloadControls" class="token"><button id="pauseAll">Pause all</button><button id="resumeAll">Resume all</button></div><div id="downloadQueue" class="release-list"><div class="empty">No queue data yet.</div></div><div class="section-head"><h2>Server diagnostics</h2></div><div id="diagnostics" class="empty">Connect to load diagnostics.</div></section>
<section id="discoverPanel" class="hidden"><section class="hero"><h1>Find your next favourite.</h1><div class="muted">Discover movies and series, explore details and get recommendations.</div>
<form class="search" id="search"><input id="q" placeholder="Search movies and TV shows…" required><select id="type" aria-label="Search category"><option value="movie">Movies</option><option value="tv">TV Shows</option><option value="nsfw">NSFW</option></select><button class="primary">Search</button></form></section>
<div class="filter-toggle"><div><h2>Discover filters</h2><div class="muted">Find titles by genre, year, rating and language.</div></div><button type="button" id="toggleFilters">Hide filters</button></div>
<section class="filter-panel" id="discoverFilters">
 <div class="field"><label for="filterYear">Release year</label><input id="filterYear" type="number" min="1900" max="2100" placeholder="Any year"></div>
 <div class="field"><label for="filterRating">Minimum rating</label><select id="filterRating"><option value="">Any rating</option><option value="5">5+ / 10</option><option value="6">6+ / 10</option><option value="7">7+ / 10</option><option value="8">8+ / 10</option><option value="9">9+ / 10</option></select></div>
 <div class="field"><label for="filterVotes">Minimum votes</label><select id="filterVotes"><option value="">Any votes</option><option value="50">50+</option><option value="100">100+</option><option value="500">500+</option><option value="1000">1,000+</option></select></div>
 <div class="field"><label for="filterLanguage">Original language</label><select id="filterLanguage"><option value="">Any language</option><option value="en">English</option><option value="hi">Hindi</option><option value="ko">Korean</option><option value="ja">Japanese</option><option value="te">Telugu</option><option value="ta">Tamil</option><option value="mr">Marathi</option><option value="es">Spanish</option><option value="fr">French</option></select></div>
 <div class="field" id="runtimeMinField"><label for="runtimeMin">Runtime minimum</label><select id="runtimeMin"><option value="">Any</option><option value="60">60 min</option><option value="90">90 min</option><option value="120">120 min</option></select></div>
 <div class="field" id="runtimeMaxField"><label for="runtimeMax">Runtime maximum</label><select id="runtimeMax"><option value="">Any</option><option value="120">120 min</option><option value="150">150 min</option><option value="180">180 min</option><option value="240">240 min</option></select></div>
 <div class="field"><label for="filterSort">Sort results</label><select id="filterSort"><option value="popularity.desc">Most popular</option><option value="vote_average.desc">Highest rated</option><option value="vote_count.desc">Most votes</option><option value="primary_release_date.desc">Newest first</option><option value="primary_release_date.asc">Oldest first</option></select></div>
 <div class="field"><label for="filterType">Discover type</label><select id="filterType"><option value="movie">Movies</option><option value="tv">TV Shows</option></select></div>
 <div class="genre-picks" id="genrePicks">
  <label><input type="checkbox" value="28">Action</label><label><input type="checkbox" value="12">Adventure</label><label><input type="checkbox" value="16">Animation</label><label><input type="checkbox" value="35">Comedy</label><label><input type="checkbox" value="80">Crime</label><label><input type="checkbox" value="18">Drama</label><label><input type="checkbox" value="14">Fantasy</label><label><input type="checkbox" value="27">Horror</label><label><input type="checkbox" value="10749">Romance</label><label><input type="checkbox" value="878">Sci-Fi</label><label><input type="checkbox" value="53">Thriller</label><label><input type="checkbox" value="10752">War</label>
 </div>
 <div class="filter-actions"><button type="button" id="clearFilters">Clear filters</button><button type="button" class="primary" id="applyFilters">Apply filters</button></div>
</section>
<section id="home"><div class="section-head"><h2>Trending movies</h2></div><div id="trendingMovies" class="grid"></div><div class="section-head"><h2>Trending TV</h2></div><div id="trendingTv" class="grid"></div></section>
<section id="resultsSection" class="hidden"><div class="section-head"><h2 id="resultsTitle">Search results</h2></div><div id="results" class="grid"></div></section>
<section id="detailSection" class="hidden"></section></section>
</main>
<script>
const $=s=>document.querySelector(s),token=$('#token'),status=$('#status');let currentView='dashboard',downloadTimer=null;
token.value=localStorage.getItem('mediapilot_token')||'';
function api(path){return fetch(path,{headers:{'X-MediaPilot-Token':token.value.trim()}}).then(async r=>{if(!r.ok)throw Error(r.status===401?'Invalid access token':await r.text());return r.json()})}
function apiV1(path,options={}){return fetch('/api/v1'+path,{...options,headers:{'X-MediaPilot-Token':token.value.trim(),'Content-Type':'application/json',...(options.headers||{})}}).then(async r=>{const data=await r.json().catch(()=>({}));if(!r.ok)throw Error(data.error?.message||data.message||'Request failed ('+r.status+')');return data})}
function bytes(n){if(!n)return '0 B';const u=['B','KB','MB','GB','TB'];let i=0,v=n;while(v>=1024&&i<u.length-1){v/=1024;i++}return v.toFixed(i?1:0)+' '+u[i]}
function renderDownloads(rows){const root=$('#downloadQueue');root.replaceChildren();if(!rows.length){root.innerHTML='<div class="empty">No downloads in queue.</div>';return}rows.forEach(item=>{const card=document.createElement('div');card.className='release-card';const name=document.createElement('b');name.textContent=item.name||item.id;const meta=document.createElement('p');meta.className='muted';meta.textContent=item.state+' · '+Math.round(item.progress*100)+'% · '+bytes(item.downloaded_bytes)+' / '+bytes(item.total_bytes)+' · ↓ '+bytes(item.download_rate_bytes_per_second)+'/s · '+item.peers+' peers';const bar=document.createElement('div');bar.style.cssText='height:7px;background:#334258;border-radius:8px;overflow:hidden';const fill=document.createElement('div');fill.style.cssText='height:100%;width:'+Math.max(0,Math.min(100,item.progress*100))+'%;background:#c8f29b';bar.append(fill);const actions=document.createElement('div');actions.className='release-controls';if(!item.finished){const toggle=document.createElement('button');toggle.textContent=item.paused?'Resume':'Pause';toggle.addEventListener('click',async()=>{try{await apiV1('/downloads/'+encodeURIComponent(item.id)+'/'+(item.paused?'resume':'pause'),{method:'POST'});await refreshDashboard()}catch(e){status.textContent=e.message}});actions.append(toggle)}const remove=document.createElement('button');remove.textContent='Remove';remove.addEventListener('click',async()=>{if(!confirm('Remove this torrent from MediaPilot? Cancel keeps it in the queue.'))return;const deleteFiles=confirm('Delete downloaded data too? OK = delete files. Cancel = keep downloaded files.');try{await apiV1('/downloads/'+encodeURIComponent(item.id)+'/remove',{method:'POST',body:JSON.stringify({delete_files:deleteFiles})});await refreshDashboard()}catch(e){status.textContent=e.message}});actions.append(remove);card.append(name,meta,bar,actions);root.append(card)})}
async function refreshDashboard(){try{const [health,queue,diag]=await Promise.all([apiV1('/health'),apiV1('/downloads'),apiV1('/diagnostics')]);const stats=$('#serverStats');stats.replaceChildren();const cpu=health.cpu?.usage_percent,mem=health.memory||{},disk=health.storage||{};const cards=[['Server',health.status],['Torrent engine',health.torrent_engine_started?'Running':'Starting'],['CPU',cpu==null?'Measuring…':Number(cpu).toFixed(1)+'%'],['Memory',mem.system_total_bytes?bytes(mem.system_total_bytes-mem.system_available_bytes)+' / '+bytes(mem.system_total_bytes):'Unavailable'],['Storage',disk.total_bytes?bytes(disk.total_bytes-disk.available_bytes)+' / '+bytes(disk.total_bytes):'Unavailable'],['Downloads',String(queue.downloads.length)],['Active',String(queue.downloads.filter(x=>!x.paused&&!x.finished).length)]];cards.forEach(([label,value])=>{const el=document.createElement('div');el.className='release-card';const b=document.createElement('b');b.textContent=value;const p=document.createElement('p');p.className='muted';p.textContent=label;el.append(b,p);stats.append(el)});if(health.volumes?.length){const box=document.createElement('div');box.className='release-card';const heading=document.createElement('b');heading.textContent='External volumes';box.append(heading);health.volumes.forEach(v=>{const p=document.createElement('p');p.className='muted';p.textContent=v.kind+': '+v.state+(v.available_bytes!=null?' · '+bytes(v.available_bytes)+' free':'');box.append(p)});stats.append(box)}renderDownloads(queue.downloads);$('#diagnostics').textContent=(diag.entries||[]).slice(0,12).join('\\n')||'No recent diagnostics.';status.textContent='Connected · API v1'}catch(e){status.textContent=e.message}}
$('#refreshDownloads').addEventListener('click',refreshDashboard);$('#pauseAll').addEventListener('click',async()=>{try{await apiV1('/downloads/pause-all',{method:'POST'});await refreshDashboard()}catch(e){status.textContent=e.message}});$('#resumeAll').addEventListener('click',async()=>{try{await apiV1('/downloads/resume-all',{method:'POST'});await refreshDashboard()}catch(e){status.textContent=e.message}});
function titleName(x,type){return x.title||x.name||(type==='movie'?'Untitled movie':'Untitled show')}
function posterCard(x,type){const b=document.createElement('button');b.className='poster';const img=document.createElement('img');img.loading='lazy';img.alt='';img.src=x.poster_path?'https://image.tmdb.org/t/p/w500'+x.poster_path:(x.poster||'');const name=document.createElement('span');name.className='name';name.textContent=titleName(x,type);const meta=document.createElement('span');meta.className='meta';const date=x.release_date||x.first_air_date||x.year||'';meta.textContent=[date.slice(0,4),x.vote_average?'★ '+Number(x.vote_average).toFixed(1):''].filter(Boolean).join(' · ');b.append(img,name,meta);b.addEventListener('click',()=>showDetails(x.id,type==='nsfw'?'movie':type));return b}
function renderGrid(node,items,type){node.replaceChildren();items=items.filter(x=>type==='nsfw'?x.adult:!x.adult);if(!items.length){node.innerHTML='<div class="empty">No titles found.</div>';return}items.forEach(x=>node.append(posterCard(x,type)))}
async function loadTrending(type,node){try{const data=await api('/api/trending?type='+type);renderGrid(node,data.results||[],type)}catch(e){status.textContent=e.message}}
async function loadDiscover(){
 const type=$('#filterType').value;
 const params=new URLSearchParams({type,sort_by:$('#filterSort').value});
 const year=$('#filterYear').value.trim(),rating=$('#filterRating').value,votes=$('#filterVotes').value,language=$('#filterLanguage').value;
 if(year)params.set('year',year);if(rating)params.set('min_rating',rating);if(votes)params.set('min_votes',votes);if(language)params.set('original_language',language);
 const genres=[...document.querySelectorAll('#genrePicks input:checked')].map(x=>x.value);if(genres.length)params.set('with_genres',genres.join(','));
 if(type==='movie'){if($('#runtimeMin').value)params.set('runtime_min',$('#runtimeMin').value);if($('#runtimeMax').value)params.set('runtime_max',$('#runtimeMax').value)}
 $('#home').classList.add('hidden');$('#detailSection').classList.add('hidden');$('#resultsSection').classList.remove('hidden');
 $('#resultsTitle').textContent='Discover '+(type==='movie'?'Movies':'TV Shows');status.textContent='Applying filters…';
 try{const data=await api('/api/discover?'+params.toString());renderGrid($('#results'),data.results||[],type);status.textContent=(data.total_results||0)+' titles found · Page '+(data.page||1)}catch(e){status.textContent=e.message}
}
$('#applyFilters').addEventListener('click',loadDiscover);
$('#toggleFilters').addEventListener('click',()=>{const panel=$('#discoverFilters');panel.classList.toggle('hidden');$('#toggleFilters').textContent=panel.classList.contains('hidden')?'Show filters':'Hide filters'});
$('#clearFilters').addEventListener('click',()=>{$('#filterYear').value='';$('#filterRating').value='';$('#filterVotes').value='';$('#filterLanguage').value='';$('#runtimeMin').value='';$('#runtimeMax').value='';$('#filterSort').value='popularity.desc';document.querySelectorAll('#genrePicks input').forEach(x=>x.checked=false);loadDiscover()});
$('#filterType').addEventListener('change',()=>{const movie=$('#filterType').value==='movie';$('#runtimeMinField').classList.toggle('hidden',!movie);$('#runtimeMaxField').classList.toggle('hidden',!movie)});
async function connect(){localStorage.setItem('mediapilot_token',token.value.trim());try{await apiV1('/health');$('#connectionPanel').classList.add('hidden');status.textContent='Connected to MediaPilot';await refreshDashboard();if(downloadTimer)clearInterval(downloadTimer);downloadTimer=setInterval(()=>{if(currentView==='dashboard'&&token.value.trim())refreshDashboard()},5000)}catch(e){$('#connectionPanel').classList.remove('hidden');status.textContent=e.message}}
$('#saveToken').addEventListener('click',connect);if(token.value)connect();
$('#menuToggle').addEventListener('click',()=>document.querySelector('header').classList.toggle('open'));document.querySelectorAll('nav button').forEach(b=>b.addEventListener('click',()=>{document.querySelector('header').classList.remove('open');document.querySelectorAll('nav button').forEach(x=>x.classList.toggle('active',x===b));currentView=b.dataset.view;$('#dashboard').classList.toggle('hidden',currentView!=='dashboard');$('#discoverPanel').classList.toggle('hidden',currentView==='dashboard');if(currentView==='dashboard'){refreshDashboard();return}$('#detailSection').classList.add('hidden');$('#resultsSection').classList.add('hidden');$('#home').classList.toggle('hidden',currentView==='search');if(currentView==='discover')loadDiscover();if(currentView==='movies'){loadTrending('movie',$('#trendingMovies'));$('#filterType').value='movie'}if(currentView==='tv'){loadTrending('tv',$('#trendingTv'));$('#filterType').value='tv'};if(currentView==='search'){$('#home').classList.add('hidden');$('#resultsSection').classList.remove('hidden');$('#resultsTitle').textContent='Search for a title'}}));
$('#search').addEventListener('submit',async e=>{e.preventDefault();const q=$('#q').value.trim(),type=$('#type').value;if(!q)return;const mediaType=type==='nsfw'?'movie':type;$('#home').classList.add('hidden');$('#detailSection').classList.add('hidden');$('#resultsSection').classList.remove('hidden');$('#resultsTitle').textContent='Results for “'+q+'”'+(type==='nsfw'?' · NSFW':'');status.textContent='Searching…';try{const adult=type==='nsfw'?'&include_adult=true':'';const data=await api('/api/search?q='+encodeURIComponent(q)+'&type='+mediaType+adult);renderGrid($('#results'),data.results||[],type);status.textContent=(data.results||[]).filter(x=>type==='nsfw'?x.adult:!x.adult).length+' results'}catch(err){status.textContent=err.message}});
async function showDetails(id,type){
 status.textContent='Loading title details…';$('#home').classList.add('hidden');$('#resultsSection').classList.add('hidden');
 const section=$('#detailSection');section.classList.remove('hidden');section.replaceChildren();
 try{
  const d=await api('/api/details?type='+type+'&id='+id);
  const addSection=(title)=>{const s=document.createElement('section');s.className='subsection';const h=document.createElement('h3');h.textContent=title;s.append(h);section.append(s);return s};
  if(d.backdrop_path){const bg=document.createElement('img');bg.className='backdrop';bg.src='https://image.tmdb.org/t/p/w1280'+d.backdrop_path;bg.alt='';section.append(bg)}
  const wrap=document.createElement('div');wrap.className='detail';
  const img=document.createElement('img');img.src=d.poster_path?'https://image.tmdb.org/t/p/w500'+d.poster_path:'';img.alt=titleName(d,type);
  const info=document.createElement('div');const h=document.createElement('h2');h.textContent=titleName(d,type);
  const meta=document.createElement('div');meta.className='pills';
  const runtime=type==='movie'?(d.runtime?d.runtime+' min':''):(d.number_of_seasons?d.number_of_seasons+' seasons':'');
  [d.release_date||d.first_air_date,d.vote_average?'★ '+Number(d.vote_average).toFixed(1)+'/10':'',d.original_language?.toUpperCase(),runtime,d.status].filter(Boolean).forEach(v=>{const p=document.createElement('span');p.className='pill';p.textContent=v;meta.append(p)});
  const genres=document.createElement('div');genres.className='pills';(d.genres||[]).forEach(g=>{const p=document.createElement('span');p.className='pill';p.textContent=g.name;genres.append(p)});
  const overview=document.createElement('p');overview.textContent=d.overview||'No overview available.';
  const releasePanel=document.createElement('div');releasePanel.className='release-panel';
  const releaseTitle=document.createElement('h3');releaseTitle.textContent='Find a release';
  const controls=document.createElement('div');controls.className='release-controls';
  const quality=document.createElement('select');['2160p','1080p','720p','576p','480p'].forEach(v=>{const o=document.createElement('option');o.value=v;o.textContent=v;quality.append(o)});quality.value='1080p';
  const audio=document.createElement('select');['English','Hindi'].forEach(v=>{const o=document.createElement('option');o.value=v;o.textContent=v;audio.append(o)});
  const find=document.createElement('button');find.className='primary';find.textContent='Download';
  const releaseStatus=document.createElement('p');releaseStatus.className='muted';
  const releaseList=document.createElement('div');releaseList.className='release-list';
  controls.append(quality,audio,find);releasePanel.append(releaseTitle,controls,releaseStatus,releaseList);
  find.addEventListener('click',async()=>{find.disabled=true;find.textContent='Finding best match…';releaseList.replaceChildren();releaseStatus.textContent='Searching providers and selecting the best suitable release…';try{
   const response=await fetch('/api/auto-download',{method:'POST',headers:{'Content-Type':'application/json','X-MediaPilot-Token':token.value.trim()},body:JSON.stringify({title:titleName(d,type),type,tmdb_id:d.id,resolution:quality.value,language:audio.value,original_language:d.original_language||'',year:(d.release_date||d.first_air_date||'').slice(0,4)})});
   const data=await response.json().catch(()=>({}));
   if(!response.ok)throw Error(data.message||data.error||'No suitable release found');
   if(data.status==='monitored'){releaseStatus.textContent='No suitable release yet. This title is now monitored; MediaPilot will retry automatically.';find.textContent='Monitoring enabled'}else{releaseStatus.textContent='Added to downloads: '+data.title+' · '+data.provider+' · '+(data.resolution||quality.value)+' · '+(data.language||audio.value);find.textContent='Added to downloads'}
  }catch(e){releaseStatus.textContent=e.message;find.textContent='Try download again'}finally{find.disabled=false}});

  const back=document.createElement('button');back.textContent='← Back to results';back.addEventListener('click',()=>{section.classList.add('hidden');$('#resultsSection').classList.remove('hidden')});
  info.append(h,meta,genres,overview,releasePanel,back);wrap.append(img,info);section.append(wrap);
  const cast=(d.credits?.cast||[]).slice(0,12);
  if(cast.length){const s=addSection('Cast');const grid=document.createElement('div');grid.className='people';cast.forEach(p=>{const card=document.createElement('div');card.className='person';const photo=document.createElement('img');photo.loading='lazy';photo.src=p.profile_path?'https://image.tmdb.org/t/p/w342'+p.profile_path:'';photo.alt='';const text=document.createElement('div');const name=document.createElement('b');name.textContent=p.name||'Unknown';const role=document.createElement('span');role.className='muted';role.textContent=p.character||'';text.append(name,role);card.append(photo,text);grid.append(card)});s.append(grid)}
  const crew=(d.credits?.crew||[]).filter(p=>['Director','Creator','Executive Producer','Writer'].includes(p.job)).slice(0,8);
  if(crew.length){const s=addSection(type==='tv'?'Creators & crew':'Director & crew');const p=document.createElement('p');p.textContent=crew.map(x=>x.name+' — '+x.job).join(' · ');s.append(p)}
  const videos=(d.videos?.results||[]).filter(v=>v.site==='YouTube'&&['Trailer','Teaser'].includes(v.type));
  if(videos.length){const s=addSection('Trailers');videos.slice(0,3).forEach(v=>{const a=document.createElement('a');a.className='trailer';a.href='https://www.youtube.com/watch?v='+encodeURIComponent(v.key);a.target='_blank';a.rel='noopener noreferrer';a.textContent='▶ '+(v.name||v.type);s.append(a,document.createElement('br'))})}
  const region=d['watch/providers']?.results?.IN;
  if(region){const s=addSection('Where to watch · India');['flatrate','rent','buy','free'].forEach(kind=>{const list=region[kind]||[];if(list.length){const p=document.createElement('p');p.textContent=kind[0].toUpperCase()+kind.slice(1)+': '+list.map(x=>x.provider_name).join(', ');s.append(p)}});if(region.link){const a=document.createElement('a');a.href=region.link;a.target='_blank';a.rel='noopener noreferrer';a.textContent='View availability';s.append(a)}}
  if(type==='tv'&&(d.seasons||[]).length){const s=addSection('Seasons');(d.seasons||[]).filter(x=>x.season_number>0).forEach(x=>{const row=document.createElement('div');row.className='season';const b=document.createElement('b');b.textContent=x.name||('Season '+x.season_number);const p=document.createElement('span');p.className='muted';p.textContent=(x.episode_count||0)+' episodes'+(x.air_date?' · '+x.air_date:'');row.append(b,p);s.append(row)})}
  const recHead=addSection('You might also like');const recGrid=document.createElement('div');recGrid.className='grid';recHead.append(recGrid);
  const rec=await api('/api/recommendations?type='+type+'&id='+id);renderGrid(recGrid,rec.results||[],type);status.textContent='';
 }catch(e){status.textContent=e.message}
}
</script></body></html>
        """.trimIndent()
    }
}
