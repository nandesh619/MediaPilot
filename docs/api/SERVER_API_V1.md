# MediaPilot Server API v1

The :server Android library hosts this API through Ktor on port 8787; the Android app starts and controls its foreground services. The API is designed for the browser dashboard and the separate Kodi-based MediaPilot TV client. It does not require Linux, Docker, Jellyfin, or another server process.

## Authentication and authorization

The preferred client authentication mechanism is an account session:

- `GET /api/v1/auth/status` is public and reports whether initial Root enrollment has happened.
- `POST /api/v1/auth/enroll-root` performs one-time Root enrollment and requires the legacy owner token in `X-MediaPilot-Token`.
- `POST /api/v1/auth/login` accepts username and password and returns a Bearer session token and expiry.
- Protected routes accept `Authorization: Bearer <session-token>`. Expired, revoked or disabled-account sessions are rejected.
- `GET /api/v1/auth/me` returns the current account and session; `POST /api/v1/auth/logout` revokes the supplied session.

A temporary compatibility path still accepts the owner-held `X-MediaPilot-Token` on routes using the shared authorization helper. That legacy credential is treated as Root. Do not distribute it to normal clients; migrate clients to individual Bearer sessions. The compatibility path must be retired before an untrusted multi-user deployment.

Roles are enforced by the Android server, not merely by hiding web navigation:

- **Root:** full server administration, user management, indexer and server settings, diagnostics, and all permitted media.
- **Normal User:** browse, request and access resources they own; NSFW access is controlled by the Root-managed per-account `nsfw_allowed` flag.
- **Restricted User:** ordinary user access, but NSFW catalogue, search, request and playback are denied regardless of the NSFW flag.

The server currently listens on the LAN over HTTP. Do not forward port 8787 to the public internet. Bearer tokens and the legacy owner token are credentials; use only on a trusted network until secure pairing/TLS is implemented.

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

| Method | Path | Access | Purpose |
|---|---|---|---|
| GET | `/api/v1/auth/status` | Public | Check initial Root enrollment state |
| POST | `/api/v1/auth/enroll-root` | Legacy Root token | One-time Root enrollment |
| POST | `/api/v1/auth/login` | Public | Create a Bearer session |
| GET | `/api/v1/auth/me` | User session | Read current account and session |
| POST | `/api/v1/auth/logout` | Bearer session | Revoke current session |
| GET / POST | `/api/v1/admin/users` | Root | List or create users |
| PATCH | `/api/v1/admin/users/{id}/access` | Root | Update enabled and NSFW permission |
| DELETE | `/api/v1/admin/users/{id}` | Root | Delete a non-Root account |
| GET | `/api/v1/health` | Authorized | Server and torrent-engine health |
| GET | `/api/v1/search?q=...&type=movie` or `type=tv` | Authorized | Search TMDB; adult results remain permission-filtered |
| GET | `/api/v1/metadata/{type}/{id}` | Authorized | Read metadata for one movie or TV item |
| GET / PUT | `/api/v1/playback/{id}` | Authorized, NSFW-filtered | Read or update per-user playback state |
| GET | `/api/v1/settings` | Root | Read server-wide release defaults |
| PUT | `/api/v1/settings` | Root | Save server-wide release defaults |
| GET | `/api/v1/storage` | Root | Read library and download storage availability |
| GET | `/api/v1/downloads` | Authorized, ownership-filtered | Read torrent queue and transfer state |
| POST | `/api/v1/downloads/{id}/pause` | Authorized, ownership-checked | Pause one torrent |
| POST | `/api/v1/downloads/{id}/resume` | Authorized, ownership-checked | Resume one torrent |
| POST | `/api/v1/downloads/pause-all` | Root | Pause unfinished torrents |
| POST | `/api/v1/downloads/resume-all` | Root | Resume user-paused torrents |
| POST | `/api/v1/downloads/{id}/remove` | Authorized, ownership-checked | Remove a torrent with an explicit data decision |
| GET | `/api/v1/wanted` | Authorized, ownership-filtered | List wanted-title monitors |
| DELETE | `/api/v1/wanted/{id}` | Authorized, ownership-checked | Detach or remove a wanted monitor |
| GET | `/api/v1/indexers` | Root | List built-in indexers and health |
| POST | `/api/v1/indexers/{id}/enabled` | Root | Enable or disable an indexer |
| POST | `/api/v1/indexers/test` | Root | Run provider health checks |
| GET | `/api/v1/library` | Authorized, NSFW-filtered | Search and page through imported library items |
| GET | `/api/v1/library/{id}` | Authorized, NSFW-filtered | Read one catalogue item |
| PATCH | `/api/v1/library/{id}/classification` | Root | Set safe/NSFW classification |
| GET / HEAD | `/api/v1/library/{id}/stream` | Authorized, NSFW-filtered | Stream media and inspect byte-range headers |
| GET | `/api/v1/diagnostics` | Root | Read recent torrent-engine diagnostics |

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

`GET /api/v1/library/{id}/stream` streams the file associated with an existing library catalogue ID. The client should send `Authorization: Bearer <session-token>`. The extracted :server route delegates account, NSFW classification and SAF document lookup to the Android service adapter in MediaPilotWebService; clients cannot submit arbitrary file paths or document URIs. The legacy owner token in `X-MediaPilot-Token` is accepted temporarily by the compatibility authorization path and is treated as Root. The route resolves the SAF document URI from the server-side catalogue; clients cannot submit an arbitrary URI or filesystem path.

- Only catalogue items marked available and backed by a readable `content://` document with a known length can be streamed.
- `Accept-Ranges: bytes` is returned. A request without a supported byte range returns `200 OK` and the complete representation.
- A valid single `Range: bytes=start-end`, open-ended range, or suffix range returns `206 Partial Content`, with `Content-Length` and `Content-Range`.
- An unsatisfiable or malformed byte range, or a multiple-range request, returns `416 Range Not Satisfiable` with `Content-Range: bytes */{length}`.
- Unknown range units are ignored and result in a full `200 OK` response.
- Responses use the SAF provider MIME type when available, otherwise `application/octet-stream`. The response is marked `Cache-Control: private, no-store`.
- A storage provider that cannot expose a seekable length is rejected with `409 MEDIA_LENGTH_UNKNOWN`. A disconnected or failing provider can interrupt an in-progress stream; clients should surface the playback error and retry after storage is available.

The implementation uses bounded reads and seeks to the requested offset. `HEAD` ignores any `Range` header (Range applies to GET), returns `200 OK` with the full representation `Content-Length`, `Content-Type` and `Accept-Ranges: bytes`, and sends no media body. Real playback, seek, and removable-volume disconnect/reconnect behavior still require validation on Android hardware. The route resolves the caller's account principal and checks the catalogue item's server-side NSFW classification before returning media. Restricted users are denied NSFW items; Normal users require the Root-managed NSFW permission; Root has full access. The legacy owner token is treated as Root until that compatibility path is retired.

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

Existing discovery endpoints under `/api/*` remain available for the current web page during migration. These routes accept account Bearer sessions and the temporary legacy owner token; role and NSFW checks are applied by the server. New management clients should use `/api/v1/*`. Future breaking changes require a new version prefix; additive fields may be introduced within v1.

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


## Transport and token lifecycle

The Android host currently binds to the local network over HTTP on port 8787. This is a trusted-LAN-only deployment assumption, not transport encryption. Do not expose or port-forward this service to the public internet or use it on an untrusted Wi-Fi network. Bearer credentials can be observed by a network attacker on an untrusted network; TLS or a secure pairing/tunnel layer is required before such use.

Session tokens are random, returned only at login or rotation, and persisted server-side only as SHA-256 fingerprints. Rotation is atomic: the old token is revoked in the same database transaction that creates its replacement. Logout, account disable and account deletion revoke sessions. Clients should rotate before expiry and discard the old token as soon as the replacement is received.
