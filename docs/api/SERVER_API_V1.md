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
