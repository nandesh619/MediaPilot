# Persistent accounts and authentication foundation

This change introduces local account persistence and cryptographic primitives. It does not yet switch HTTP authorization from the legacy shared token to user sessions.

## Account model
- Stable UUID account IDs and case-insensitive unique usernames.
- Roles use ROOT, NORMAL_USER, and RESTRICTED_USER.
- Account enablement and NSFW permission are persisted independently.
- Restricted users are always stored with NSFW permission disabled; MediaPilotAccessPolicy remains the final authorization decision.
- Unknown role values fail closed when records are read.

## Credential handling
- Passwords require at least 12 characters.
- Passwords use PBKDF2-HMAC-SHA256 with a unique random 128-bit salt, 600,000 iterations, and a 256-bit derived key.
- Plaintext passwords are never written to the database.
- Session tokens contain 256 bits of cryptographically secure randomness. Only SHA-256 fingerprints are stored.
- Session records have expiry and revocation. Disabling an account revokes all its active sessions.
- Default session lifetime is 30 days; the store caps requested lifetimes at 90 days.

## Deliberate integration boundary
The current web service still authorizes requests with X-MediaPilot-Token. This foundation does not create a default Root account, expose account-management routes, or accept session tokens on existing routes. Those steps require explicit first-run local Root enrollment and route-by-route principal enforcement; enabling sessions before that enforcement would create a false sense of multi-user security.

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

Root enrollment is intentionally gated by the existing server token, which is already held by the server owner. The first-Root creation is transactional so two simultaneous enrollment requests cannot create two Root accounts. The account-management API requires a Root session, not the legacy shared token.

Existing catalogue, search, download, and streaming endpoints still use the legacy shared token in this phase. Session support is not yet a complete replacement for that authorization model. Do not expose the server port to the public internet.
