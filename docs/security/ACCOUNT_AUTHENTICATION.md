# Persistent accounts and authentication foundation

This implementation adds persistent accounts, session authentication, native account management, and catalogue-level NSFW classification. The legacy shared owner token remains as a compatibility path and is treated as a Root-equivalent credential; it must be retired before untrusted multi-user rollout.

## Account model
- Stable UUID account IDs and case-insensitive unique usernames.
- Roles use ROOT, NORMAL_USER, and RESTRICTED_USER.
- Account enablement and NSFW permission are persisted independently.
- Restricted users are always stored with NSFW permission disabled; MediaPilotAccessPolicy remains the final authorization decision.
- Unknown role values fail closed when records are read.

## Credential handling
- New passwords require at least 6 characters; existing password hashes remain valid.
- Passwords use PBKDF2-HMAC-SHA256 with a unique random 128-bit salt, 600,000 iterations, and a 256-bit derived key.
- Plaintext passwords are never written to the database.
- Session tokens contain 256 bits of cryptographically secure randomness. Only SHA-256 fingerprints are stored.
- Session records have expiry and revocation. Disabling an account revokes all its active sessions.
- Default session lifetime is 30 days; the store caps requested lifetimes at 90 days.

## Deliberate integration boundary
Protected API routes now accept Authorization: Bearer <token> and resolve the token to an enabled, unexpired account session. The legacy X-MediaPilot-Token remains accepted as a temporary owner credential and resolves to a Root-equivalent principal. This compatibility path bypasses per-user restrictions by design and is not suitable for sharing with Normal or Restricted users. Root-only account administration and NSFW classification endpoints require a real Root bearer session.

## Next required work
1. Add a local first-run Root enrollment flow with no default credentials.
2. Add login/logout and Root-only account-management endpoints.
3. Resolve bearer sessions into principals and enforce role policy on every catalogue, search, request, and stream path.
4. Add NSFW classification to catalogue records and re-check permissions at media delivery.
5. Add integration tests for persistence, expiry/revocation, and authorization across every API route.


## HTTP endpoints added in the follow-up batch

All endpoints are under `/api/v1`.

| Method | Endpoint | Authentication | Purpose |
|---|---|---|---|
| GET | `/auth/status` | Legacy `X-MediaPilot-Token` | Reports whether initial Root enrollment has happened |
| POST | `/auth/enroll-root` | Legacy `X-MediaPilot-Token` | Atomically creates the first and only Root account |
| POST | `/auth/login` | Public; username/password | Creates a user session and returns its bearer token once |
| GET | `/auth/me` | `Authorization: Bearer <token>` | Returns the current account and session expiry |
| POST | `/auth/logout` | `Authorization: Bearer <token>` | Revokes the current session |
| GET | `/admin/users` | Root bearer session | Lists account metadata (never password material) |
| POST | `/admin/users` | Root bearer session | Creates Normal or Restricted users |
| PATCH | `/admin/users/{id}/access` | Root bearer session | Enables/disables an account and controls NSFW permission |
| DELETE | `/admin/users/{id}` | Root bearer session | Permanently deletes a non-Root account, revokes sessions and detaches ownership |

Root enrollment is intentionally gated by the existing server token, which is already held by the server owner. The first-Root creation is transactional so two simultaneous enrollment requests cannot create two Root accounts. The account-management API requires a Root session, not the legacy shared token.

Protected routes accept Bearer sessions, while the legacy token remains a Root-equivalent compatibility credential. Session support is not yet a complete multi-user authorization model because download ownership and queue isolation are not implemented. Do not expose the server port to the public internet.

## Current route enforcement (incremental)

- Protected routes accept Bearer sessions through the common authorization guard. Existing shared-token clients continue to work as a temporary Root-equivalent owner path.
- Root-only user administration and classification updates require a Root Bearer session.
- The library catalogue database is now schema version 2 with an `nsfw_classification` field: `UNKNOWN`, `SAFE`, or `NSFW`. Existing rows migrate to `UNKNOWN`.
- `UNKNOWN` items are hidden from Restricted users and Normal users without explicit NSFW permission. Root and NSFW-enabled Normal users can see them pending classification.
- Library list, item detail, and stream endpoints all apply the same catalogue policy. Stream authorization happens before opening the SAF document.
- Root can classify a catalogue item using `PATCH /api/v1/library/{id}/classification` with JSON `{"classification":"safe"}` or `{"classification":"nsfw"}`.
- TMDB search forces `include_adult=false` for users without NSFW permission. Root search includes adult results by default; Normal users need the NSFW permission and explicit request. Direct details lookup checks the TMDB `adult` flag before returning the response.
- Release search and automatic-download requests explicitly tagged `category:"nsfw"` are denied unless the account has NSFW permission.

## Remaining security gaps

- The legacy shared token is still accepted by protected routes as Root-equivalent. Anyone holding it has Root-level API access. Do not share it with Restricted or Normal users; do not expose port 8787 to the internet.
- The browser dashboard now uses account login and Bearer sessions. The legacy token is used only once during first-Root enrollment; it is not saved or used for normal browser API requests.
- Request/download ownership and per-user queue visibility are not yet implemented; authenticated users currently share server-level download state.
- NSFW classification is manual. Unknown items are fail-closed for users without NSFW permission, but Root must classify the catalogue.
- Device-level and end-to-end authorization tests remain pending.
- Server settings, indexer administration, storage details, wanted-list administration, diagnostics, and shared download queue controls now require Root authorization.
- Direct magnet injection is Root-only. Normal/Restricted user requests must use the metadata-verified automatic request path.
- Non-Root release searches and automatic download requests require a TMDB id; the server fetches the TMDB record and denies NSFW titles when the account lacks permission.
- Root account creation and access management still require a real Root Bearer session. The old shared token is not accepted by the account-admin endpoints.

## Browser account experience

The MediaPilot website is the primary account interface. It uses the account API and browser-tab session storage:
- First-run setup checks a public endpoint that reveals only whether Root enrollment has happened.
- Initial Root enrollment requires the existing owner-held legacy token once. The website sends it only to the enrollment endpoint and does not persist it.
- Sign-in uses username/password and receives a Bearer session. By default, the website stores the session in sessionStorage. If the user selects “Keep me signed in on this device”, the bearer session is stored in localStorage instead and validated with GET /api/v1/auth/me on page load. Logout clears both stores.
- Logout revokes the server session and clears browser session state.
- Root sees administration, indexer, system and user-management navigation. Root can create Normal/Restricted accounts, disable accounts, and control NSFW permission for Normal accounts.
- Restricted users never receive NSFW navigation. Normal users see it only when server-side NSFW permission is enabled.
- Normal and Restricted accounts are not shown the shared download queue or Root-only diagnostics/storage/indexer controls until per-user queue ownership and isolation are implemented.
- Protected website APIs use Bearer sessions. The website does not save or use the legacy shared owner token after first-time enrollment.

The public GET /api/v1/auth/status endpoint returns only whether a Root account exists. It does not return account details or secrets.

 
## Per-user request and download ownership

- Automatic requests are assigned to the authenticated account. Wanted-title records include the requesting account ID, and a separate SQLite ownership database records wanted and download ownership.
- When a direct automatic request or monitored wanted item adds a torrent, the torrent engine returns its canonical info-hash and the server stores it against the requesting account.
- The downloads endpoint returns all downloads to Root and only owned downloads to Normal/Restricted users. Per-download pause, resume, and remove routes enforce the same owner-or-Root check and return 404 for resources owned by another account.
- Remove still requires an explicit delete_files boolean for every user.
- Wanted-list reads and deletion use the same owner-or-Root rule. Scheduled monitor jobs preserve the requester ID and attach ownership when they later add a torrent.
- Existing queue entries with no ownership record remain Root-only; they are not automatically assigned to a user.
- Global pause-all/resume-all and direct magnet injection remain Root-only.


## Shared request ownership

- A torrent or wanted monitor can have multiple requesting accounts. Ownership rows are keyed by resource, resource type, and account ID.
- When the same magnet is requested by another account, the second account is added as an owner instead of silently losing visibility.
- A Normal or Restricted user removing a shared download/wanted request detaches only their own ownership. The underlying resource continues while another owner remains.
- Root removal deletes the resource for all owners and clears all ownership rows. The caller must still explicitly choose whether downloaded files are deleted.
- Schema v1 ownership rows are migrated into the v2 multi-owner table without losing their original owner.


## Native account sessions and sign-in throttling

- The native Accounts screen now creates a server-compatible bearer session after first Root enrollment or account sign-in. It restores the session on screen entry and validates it against the account database; expired, revoked, or disabled-account sessions are discarded.
- Native bearer tokens are encrypted using AES-GCM with a key held by Android Keystore. Only the IV and ciphertext are stored in app preferences. Sign-out revokes the session before clearing the encrypted token.
- Native account sign-in supports all account roles. Only Root sees account-management controls; Normal and Restricted accounts do not receive those controls.
- Root can permanently delete Normal/Restricted accounts. Deletion revokes that account's sessions and removes only its ownership rows; shared torrents, wanted records and downloaded files are preserved for remaining owners. Root accounts and the currently signed-in Root account cannot be deleted through this endpoint.
- The HTTP login endpoint throttles repeated failures per connecting peer: eight failures within a 15-minute rolling window result in HTTP 429 and a Retry-After header. The limiter is process-local and resets when the service process restarts; a durable distributed limiter remains future hardening before public exposure.

## Shared-resource deletion concurrency

- Shared download and wanted removal now hold one process-wide ownership lock across owner detachment, the last-owner check, and the corresponding torrent/monitor removal.
- Owner assignment and ownership-row deletion use the same lock, preventing a concurrent request from attaching an owner between the final-owner check and resource deletion.
- This is an in-process guarantee. MediaPilot currently runs its embedded server and ownership store in one Android app process; if multi-process service hosting is introduced, this lock must be replaced with a database-transaction-based coordination mechanism.
