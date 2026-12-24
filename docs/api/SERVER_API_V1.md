# MediaPilot Server API v1

The Android application hosts this API directly through Ktor on port 8787. The API is designed for the browser dashboard and the separate Kodi-based MediaPilot TV client. It does not require Linux, Docker, Jellyfin, or another server process.

## Authentication

Every `/api/v1/**` route requires the `X-MediaPilot-Token` header. The token is generated and stored locally by the Android app. Treat it as a password.

The server currently listens on the local network over HTTP. Do not forward port 8787 to the public internet or use this API on an untrusted network. TLS / secure pairing is a separate hardening task.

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


## Security and compatibility boundaries

- The current v1 implementation uses one server-wide access token in the `X-MediaPilot-Token` header. It does not yet provide named accounts, per-client credentials, token rotation/revocation, or Root / Normal / Restricted roles.
- The current transport is plain HTTP on the trusted LAN. Do not expose port 8787 through router port-forwarding, public reverse proxies, guest Wi-Fi, or other untrusted networks. Header authentication does not encrypt credentials or media.
- NSFW authorization is not yet a complete per-user server-side policy. Do not treat the current v1 discovery endpoints as safe for Restricted accounts. Multi-user role enforcement must be completed before household accounts are enabled.
- No playback or media-file delivery route is part of the current v1 contract. A client must not infer a streaming URL from a catalogue document URI; SAF URIs remain private to the Android host.

### Validation rules

Management clients must:
1. Send the access token on every v1 request, including read-only requests.
2. Treat a 401 response as an authentication failure and stop retrying with the same invalid token.
3. Treat 400 responses as caller/input errors, 404 as missing resources, 409 as state conflicts, 503 as temporary service unavailability, and 500/502 as server or upstream failures.
4. Parse the stable `error.code` field; the human-readable `error.message` is diagnostic text and may change.
5. Never assume a missing optional field is an empty string, zero, or false unless the endpoint explicitly documents that default.

### Planned compatibility boundary

The following capabilities are intentionally not advertised as implemented in v1 yet: multi-user account management, per-user NSFW policy, credential rotation/revocation, metadata/search DTO stabilization for Kodi, playback sessions, and authenticated media streaming. They require explicit endpoint definitions and tests before a client depends on them.

Breaking changes require a new `/api/v2` prefix. Additive optional response fields may be introduced in v1. Existing v1 field meanings and the explicit `delete_files` removal decision must not be changed in-place.
