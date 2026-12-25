# MediaPilot source audit and implementation roadmap

**Audit date:** 2026-12-24  
**Repository:** `nandesh619/MediaPilot`  
**Audited ref:** `main`  
**Purpose:** Evolve the existing Android app into a reliable native MediaPilot Server and later a separate Kodi-based MediaPilot TV client. This is an incremental plan, not a rewrite proposal.

## Executive decision

Preserve the existing application and its seven Gradle modules. Do not restructure modules merely to match an earlier six-module proposal. Stabilize the current download/service lifecycle first, then extract server concerns behind stable interfaces. Keep the TV client in a separate repository and do not embed Kodi in the Android server.

This was a targeted source audit of the repository's Gradle configuration, manifest, README, Ktor service, torrent service, torrent engine, queue/resume stores and import-job store. It was not a full checkout/build/device test. Findings below distinguish verified source facts from work that still needs runtime verification.

## Verified current state

| Area | Source evidence | Finding |
|---|---|---|
| Gradle structure | `settings.gradle.kts` | Seven modules: `:app`, `:core`, `:tmdb`, `:providers`, `:indexer`, `:torrent`, `:library`. |
| Android baseline | `app/build.gradle.kts` | minSdk 28, compileSdk/targetSdk 35, Java 17, Kotlin 2.2.20, versionName 0.4.0 and versionCode 4. Build number and git SHA are injected as BuildConfig fields. |
| Stable signing | `app/build.gradle.kts` | CI signing is conditional on four environment variables. The audit did not inspect CI secrets or verify that release artifacts use a stable key. |
| Provider/indexer | `:providers`, `:indexer` build files and Ktor service | Built-in provider search and indexer catalog are wired into release search and auto-download routes. |
| Torrent engine | `MediaPilotTorrentEngine.kt` | A single SessionManager-backed engine has a mutex, persisted queue, resume-data store, pause/resume/remove and snapshot APIs. |
| Queue persistence | `TorrentQueueStore.kt` | File-backed Properties queue with temp-file write, fsync and atomic-move fallback. |
| Resume persistence | `TorrentResumeStore.kt` and engine | Bencoded fast-resume snapshots are stored per torrent; periodic and shutdown save paths exist. Runtime reliability is not proven by source inspection. |
| Torrent service | `MediaPilotTorrentService.kt` | Service owns engine creation and calls start; returns START_STICKY; periodically snapshots and requests resume saves. |
| Web service | `MediaPilotWebService.kt` | Ktor CIO binds to 0.0.0.0:8787 and exposes TMDB discovery, release search, auto-download and recommendation routes. |
| Auth | `MediaPilotWebService.kt` | Protected API routes use X-MediaPilot-Token. The root HTML route is public. Token comparison and transport security need hardening before broader network exposure. |
| Import journal | `ImportJobStore.kt` | Uses SQLiteOpenHelper, not Room. It has transactional state transitions and interrupted-job classification. |
| Room/DataStore | `:core/build.gradle.kts` | The inspected core module only declares core-ktx; Room and DataStore are not present in its dependency configuration. README's Room/DataStore description is therefore stale or aspirational. |
| SAF dependencies | `:library/build.gradle.kts` | AndroidX DocumentFile is declared. Full SAF implementation and removable-volume behaviour were not exhaustively audited. |
| Streaming | `MediaPilotWebService.kt` | No media-file streaming or HTTP Range endpoint was present in the inspected complete route definition. This remains future work. |
| Kodi client | Current Gradle modules and inspected app manifest | No Kodi client module or client implementation was found in the inspected project structure. Keep it separate. |

## Findings and priority

### P0 — Fix before expanding server functionality

1. **Torrent service failure/recovery path is incomplete.** The service's long-running coroutine catches an exception, updates a notification and exits the loop. The service can remain alive/START_STICKY while its engine loop has stopped. Add explicit engine health state, bounded retry/backoff, restart policy and diagnostics. Do not silently swallow the failure.
2. **Torrent engine shutdown is not wired from service destruction.** The engine exposes a suspend `stop()` that pauses the session, requests resume data and stops libtorrent. The inspected service `onDestroy()` cancels its scope and closes the import store but does not call engine.stop(). Add deterministic, bounded shutdown handling and test process/service termination.
3. **Engine lifetime must remain singular.** Keep one engine owned by the torrent service. Verify repeated start commands, service recreation and UI rotation cannot create overlapping SessionManager instances or race queue restoration.
4. **Validate add/queue atomicity.** `addMagnet()` downloads into libtorrent before persisting the queue entry. If persistence fails after the session accepts the magnet, the active torrent may not be recoverable after process death. Define rollback or durable pre-registration semantics and test disk-full/permission failures.
5. **Verify the actual storage path.** The web auto-download and manual download routes currently pass `File(filesDir, "downloads")` to the engine. That is app-private storage. Do not claim microSD/USB destination support for active torrent downloads until the actual storage pipeline and migration/reconnect flow are proven.

### P1 — Required for a dependable server

6. **Extract server code without changing behaviour.** Move Ktor routing and API implementation out of the Android app module into a new `:server` module only after route tests exist. The Android service should own lifecycle; the server module should own routes and HTTP behaviour. Keep app wiring thin.
7. **Define a versioned LAN API.** Add API versioning, explicit DTOs, consistent error objects, health/readiness endpoints and compatibility tests. Separate internal domain types from JSON response construction.
8. **Harden LAN security.** Generate high-entropy tokens, store them securely, support rotation/revocation, avoid exposing sensitive operations through unauthenticated routes, and document that plain HTTP bearer tokens are only appropriate on a trusted LAN. Add pairing for the future TV client.
9. **Build storage abstraction and recovery.** Use a storage interface that supports app-private files and SAF document URIs. Persist URI grants, identify removable volumes, classify missing media as unavailable (not deleted), and test disconnect/reconnect during copy and playback.
10. **Add HTTP Range streaming.** Implement GET/HEAD, 200/206/416 semantics, Content-Length, Content-Range, Accept-Ranges, cancellation and long-file offsets. Support ContentResolver/file-descriptor access rather than assuming every source is a filesystem File.
11. **Make database strategy explicit.** Keep the existing import journal safe. Decide whether Room is needed for broader library/catalog state; do not migrate SQLite or queue properties files until a schema, backup and migration plan exists.
12. **Test background execution on Android 13/14/15.** Validate specialUse foreground-service declarations, notification permission, service starts from UI, process kill, reboot policy and user-visible controls. Do not add BOOT_COMPLETED handling until the product's explicit opt-in and Android restrictions are designed.

### P2 — TV client and quality improvements

13. Build a separate MediaPilot TV repository from the Kodi Android baseline; use a skin/add-on to connect to the versioned LAN API. No Kodi dependency in the server app.
14. Add client pairing/discovery (mDNS only as convenience; manual IP/token fallback required).
15. Add library browsing, artwork/metadata, playback launch, progress/watch-state sync and multi-client session handling.
16. Add backup/restore for settings, wanted list, provider config and database metadata. Never include media payloads by default.
17. Update README and developer docs so module responsibilities, implemented features and known limitations match the code.

## Recommended module direction

Keep the current seven modules in the short term:

- `:app`: Compose UI, Android service lifecycle, dependency wiring.
- `:core`: shared domain models and interfaces (do not claim Room/DataStore until actually added).
- `:tmdb`: TMDB API and metadata.
- `:providers`: provider contracts and adapters.
- `:indexer`: indexer catalog/configuration.
- `:torrent`: libtorrent engine, queue and resume persistence.
- `:library`: library/import/storage/Jellyfin functionality.

Add `:server` when extraction begins. Do not merge `:providers` and `:indexer` just to reduce module count. Do not add Room as a dependency solely to satisfy documentation.

## Implementation sequence / acceptance gates

### Milestone A — Download lifecycle hardening
- Engine lifecycle tests: start twice, restore, pause/resume, remove keep/delete, stop and restart.
- Service coroutine failure test and retry/backoff.
- Ensure service destruction invokes bounded engine shutdown and resume save.
- Add failure-injection tests for queue persistence and resume-data writes.
- Device test: screen rotation, app backgrounding, process kill, reboot and low-storage behaviour.
- Gate: no duplicate session; queue/pause state restored; no silent data deletion; downloads remain recoverable.

### Milestone B — Storage correctness
- Audit all SAF code and permission persistence.
- Test microSD and powered USB HDD selection, disconnect/reconnect and safe import.
- Ensure active download path and library destination are distinct concepts.
- Gate: unavailable volume never causes library data to be marked deleted; interrupted copy is recoverable and source remains intact.

### Milestone C — Server API extraction
- Add API contract tests before moving routes.
- Create `:server`, move route code and keep service lifecycle in `:app`.
- Add API versioning, auth rotation and structured errors.
- Gate: existing API behaviour remains compatible and all route tests pass.

### Milestone D — Streaming and TV client
- Implement and test HTTP Range before connecting Kodi.
- Build the separate Kodi client and pairing flow.
- Gate: Kodi can browse library and Direct Play/seek supported media over LAN without transcoding.

### Milestone E — Operations and polish
- Backup/restore, diagnostics, version compatibility, long-duration tests.
- Gate: 72-hour server soak test and repeatable update without losing app data/downloads.

## Immediate GitHub backlog

Create focused issues in this order:

1. **P0: Make torrent service recover from engine-loop failures** — retry/backoff, visible engine state and diagnostic cause; test that a transient exception does not leave a dead service loop.
2. **P0: Stop libtorrent deterministically when torrent service is destroyed** — invoke engine.stop() safely with bounded shutdown; test resume data and no orphaned session.
3. **P0: Make magnet add and queue persistence crash-safe** — resolve the gap between session.download() and queueStore.upsert(); test persistence failure.
4. **P1: Audit and harden SAF/removable storage lifecycle** — prove actual microSD/USB paths, persisted grants and reconnect behaviour.
5. **P1: Define versioned MediaPilot LAN API contract and tests** — DTOs, errors, auth and compatibility.
6. **P1: Extract Ktor routes into a dedicated server module** — only after API tests; keep Android lifecycle in app.
7. **P1: Implement authenticated HTTP Range media streaming** — GET/HEAD/206/416 and SAF-compatible reads.
8. **P2: Update README and architecture docs to match implementation** — remove stale claims about Room/DataStore and initial skeleton; document seven modules and current limitations.
9. **P2: Create separate MediaPilot TV Kodi client project** — defer until server API and streaming gates pass.

## Explicit non-goals

- No rewrite of the Android app.
- No Docker, Termux or external Arr dependency.
- No embedded Kodi runtime in the server APK.
- No transcoding requirement in the first TV-client release.
- No large module consolidation before a demonstrated need.
- No destructive migration of existing downloads, settings or databases.

## Audit limitations

This audit did not run Gradle, unit tests, instrumentation tests or device tests. It did not exhaustively inspect every provider adapter, every SAF implementation, all WorkManager workers, all CI workflows or every UI flow. Treat service lifecycle, storage support and recovery as source-level risks requiring tests, not as confirmed runtime failures. The next audit pass should run the full CI suite and inspect the remaining source tree and workflow definitions.
