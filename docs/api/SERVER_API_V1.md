# MediaPilot Server API v1

The Android application hosts this API directly through Ktor on port 8787. The API is designed for the browser dashboard and the separate Kodi-based MediaPilot TV client. It does not require Linux, Docker, Jellyfin, or another server process.

## Authentication

Every `/api/v1/**` route requires the `X-MediaPilot-Token` header. The token is generated and stored locally by the Android app. Treat it as a password.

The server currently listens on the local network over HTTP. Do not forward port 8787 to the public internet or use this API on an untrusted network. TLS / secure pairing is a separate hardening task.

**Current access-control limitation:** authentication is currently a shared server-wide token, not named user accounts or role-based authorization. Root / Normal / Restricted roles and per-user NSFW permissions are not yet implemented. Do not treat catalogue filtering or this shared token as sufficient NSFW access control.

## Response conventions

Successful responses are JSON and include `api_version: "v1"` where defined.

Errors use this envelope:

```json
{
  "api_version": "v1",
  "error": {
    "code": "MACHINE_READABLE_CODE",
    "message": "Human-readable explanation"
  }
}
```

Clients should branch on `error.code`, not parse the message. HTTP status codes remain meaningful.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/v1/health` | Server and torrent-engine health |
| GET | `/api/v1/settings` | Read persisted server-wide release defaults |
| GET | `/api/v1/storage` | Read library and download storage availability |
| PUT | `/api/v1/settings` | Validate and save server-wide release defaults |
| GET | `/api/v1/downloads` | Current torrent queue and transfer state |
| POST | `/api/v1/downloads/{id}/pause` | Pause one torrent |
| POST | `/api/v1/downloads/{id}/resume` | Resume one torrent |
| POST | `/api/v1/downloads/pause-all` | Pause unfinished torrents |
| POST | `/api/v1/downloads/resume-all` | Resume user-paused torrents |
| POST | `/api/v1/downloads/{id}/remove` | Remove a torrent with an explicit data decision |
| GET | `/api/v1/library` | Search and page through imported library items |
| GET | `/api/v1/library/{id}` | Read one imported library item |
| GET | `/api/v1/library/{id}/stream` | Stream an available library item with HTTP byte ranges |
| GET | `/api/v1/diagnostics` | Recent torrent-engine diagnostics |

### Health

`GET /api/v1/health`

Returns `service`, `status`, `torrent_engine_started`, `timestamp` and `api_version`.

### Storage

`GET /api/v1/storage` reports whether the selected Android Storage Access Framework library folder is configured and currently readable/writable. The response includes a safe folder display name and state, but never exposes the persisted document URI. It also reports app-private internal download storage usage and available bytes. The endpoint is read-only: changing a torrent payload destination requires a SAF-compatible torrent storage adapter and must not be simulated by accepting a raw filesystem path from a browser.

### Downloads

`GET /api/v1/downloads`

Returns a `downloads` array. Each item includes the info-hash `id`, `name`, `state`, fractional `progress`, byte counters, transfer rates, peer count, `paused`, `finished` and optional `error`.

### Library catalogue

`GET /api/v1/library`

Returns imported catalogue items from the app's durable library index. Query parameters:

- `q` — optional case-insensitive title or relative-path search.
- `availability` — optional `available`, `storage_offline` or `missing` filter.
- `limit` — optional page size from 1 to 100 (default 50).
- `offset` — optional zero-based offset (default 0).

The response includes `total`, `limit`, `offset` and `items`. Each item includes its stable `id`, optional TMDB ID/year, media type, title, relative path, availability and update timestamp. SAF document URIs are deliberately not exposed.

`GET /api/v1/library/{id}` returns one item in an `item` object, or `404 LIBRARY_ITEM_NOT_FOUND`.

### Media streaming

`GET /api/v1/library/{id}/stream` streams the file associated with an existing library catalogue ID. The client must send the shared `X-MediaPilot-Token` header. The route resolves the SAF document URI from the server-side catalogue; clients cannot submit an arbitrary URI or filesystem path.

- Only catalogue items marked available and backed by a readable `content://` document with a known length can be streamed.
- `Accept-Ranges: bytes` is returned. A request without a supported byte range returns `200 OK` and the complete representation.
- A valid single `Range: bytes=start-end`, open-ended range, or suffix range returns `206 Partial Content`, with `Content-Length` and `Content-Range`.
- An unsatisfiable or malformed byte range, or a multiple-range request, returns `416 Range Not Satisfiable` with `Content-Range: bytes */{length}`.
- Unknown range units are ignored and result in a full `200 OK` response.
- Responses use the SAF provider MIME type when available, otherwise `application/octet-stream`. The response is marked `Cache-Control: private, no-store`.
- A storage provider that cannot expose a seekable length is rejected with `409 MEDIA_LENGTH_UNKNOWN`. A disconnected or failing provider can interrupt an in-progress stream; clients should surface the playback error and retry after storage is available.

The implementation uses bounded reads and seeks to the requested offset. Real playback, seek, and removable-volume disconnect/reconnect behavior still require validation on Android hardware. The endpoint is not a substitute for per-user authorization: all current callers share the server token, so do not expose it to untrusted users.

### Removal safety

`POST /api/v1/downloads/{id}/remove`

The request body MUST explicitly choose whether downloaded data is deleted:

```json
{ "delete_files": false }
```

or

```json
{ "delete_files": true }
```

A missing or non-boolean choice returns `400 REMOVAL_CHOICE_REQUIRED` and does not remove the torrent or its files. The browser must ask the user before sending this request. There is deliberately no default keep/delete behavior.

## Compatibility

Existing discovery endpoints under `/api/*` remain available for the current web page during migration. New management clients must use `/api/v1/*`. Future breaking changes require a new version prefix; additive fields may be introduced within v1.

### Server settings

`GET /api/v1/settings` returns the persisted `default_resolution` and `default_audio_language` values. Defaults are `1080p` and `English`.

`PUT /api/v1/settings` accepts either or both fields:

```json
{
  "default_resolution": "1080p",
  "default_audio_language": "English"
}
```

Resolution must be one of `2160p`, `1080p`, `720p`, `576p`, or `480p`. Audio language must be `English` or `Hindi`. This is the companion-language preference for other foreign-language titles. The release matcher applies title-aware rules: English titles prefer English (English + Hindi ranks highest); Korean titles prefer English or Hindi, with Korean as fallback; South Indian titles prefer original + Hindi, then original; other foreign titles prefer original + the selected companion language. Invalid values return a machine-readable v1 error. Values are stored on the Android host and shared across browser clients. Users can still override resolution and companion language for an individual title.
