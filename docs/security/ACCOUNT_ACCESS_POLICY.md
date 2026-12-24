# Server account and NSFW authorization design

## Roles

MediaPilot uses three server-defined roles:

- **Root** — full server administration, user management, and access to all media.
- **Normal User** — can browse, request, and play ordinary media. NSFW access is controlled by a separate per-user permission.
- **Restricted User** — can browse, request, and play ordinary media, but is always denied NSFW catalogue visibility, search results, requests, and playback.

Restricted is a hard deny. A stale or accidentally enabled NSFW flag must never grant a Restricted User access.

## Authorization rules

The server must authorize each operation against the authenticated principal and the media classification:

| Operation | Root | Normal User | Restricted User |
|---|---|---|---|
| Ordinary catalogue/search | Allow | Allow | Allow |
| Ordinary request/playback | Allow | Allow | Allow |
| NSFW catalogue/search | Allow | Per-user permission | Deny |
| NSFW request/playback | Allow | Per-user permission | Deny |
| Manage server/users | Allow | Deny | Deny |

Disabled accounts are denied all operations, including ordinary media.

The policy implementation lives in `app/src/main/java/app/mediapilot/server/MediaPilotAccessPolicy.kt`. It is intentionally independent of HTTP and persistence so it can be unit-tested and reused at every server boundary.

## Enforcement points required before multi-user release

1. Authenticate a named account and resolve its current role and NSFW permission on every request.
2. Filter catalogue listing and pagination **before** calculating totals or returning items.
3. Apply the same filter to TMDB discovery/search and built-in indexer/release search results.
4. Check the target media classification before accepting a request or starting an automatic download.
5. Re-check authorization when opening a stream; never rely on a prior catalogue response or client-provided NSFW flag.
6. Restrict user creation, role changes, NSFW permission changes, account disabling, and token/session revocation to Root.
7. Keep the bootstrap owner credential recoverable only through a local, explicit setup/recovery flow; never ship a default password.

## Current implementation boundary

This change introduces and tests the role/access policy only. It does **not** yet replace the existing shared `X-MediaPilot-Token`, persist user accounts, classify catalogue items as NSFW, or wire authorization into HTTP routes. Until those follow-up changes land, the existing server remains single-token and must not be exposed to untrusted users or treated as enforcing per-user NSFW restrictions.
