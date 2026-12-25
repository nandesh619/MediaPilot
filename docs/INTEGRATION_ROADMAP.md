# MediaPilot integration roadmap

Updated: 2026-12-25

This document tracks the open feature work before integration. It is deliberately conservative: an open PR or a green unit-test build does not by itself prove end-to-end or physical-device readiness.

## Integration principles

- Do not merge stacked PRs out of dependency order.
- Keep the existing Android server and the separately built Kodi client separate.
- Preserve Root / Normal / Restricted access rules and enforce NSFW restrictions server-side.
- Keep the Realme Pad as the 24x7 host; do not introduce mandatory PC/cloud services.
- Never skip failing tests to obtain a green build.
- Validate SAF, removable storage and playback on real hardware before calling those paths complete.

## Workstreams and dependency order

| Workstream | PRs / branches | Current assessment | Required exit criteria |
|---|---|---|---|
| Role policy and accounts | #46 -> #47 -> #48 -> #49 -> #51 -> #52 | Implemented across stacked branches; not integrated into main | Cross-account HTTP tests; login/session persistence; Root deletion; NSFW API and media-delivery tests; verify compatibility-token retirement plan |
| Storage selection | #26 | Feature foundation | Persisted SAF grants; internal/microSD/USB selection and reconnect tests on Realme Pad |
| Completed-torrent import | #27 -> #28 -> #29 | Staged pipeline | Completed torrent creates durable jobs; verified move; rename/catalogue registration; recovery after interruption; no source loss |
| Streaming | #25 -> #43 -> #44 -> #45 | Contract and route work staged | Authenticated range requests, correct 200/206/416, SAF read handling, real playback/seek tests |
| Discover | #30 -> #31 and #32 | Discovery filters and NSFW work staged | Ensure browser and native Discover details expose resolution/audio selection and connect to the automatic release workflow; enforce role/NSFW policy |
| Web monitoring | #53 | Server metrics implemented; device validation pending | CPU/RAM/storage values render from host; removable volumes report truthful states on target Android version |
| Indexer transport | #54 | Native transport foundation; CI retry requested after Build #501 failure | Migrate providers safely; deterministic local-server tests for cookies/retry/timeouts; RSS/API fallbacks only for reliable permitted endpoints; real provider checks |

## CI failure record: Build #501

Build #501 failed in `:library:testDebugUnitTest`: 41 tests ran, 9 failed. The nine failures share a Robolectric `MavenArtifactFetcher` failure with an underlying `java.io.IOException` while fetching the Android runtime artifact. Kotlin compilation of the providers and app continued; APK packaging was skipped because the test task failed.

A failed-job rerun was requested and the same workflow run subsequently completed successfully. This confirms the retry passed, but does not prove the original dependency-fetch issue cannot recur. If it repeats, inspect the full Robolectric fetch exception and test report, then pin/cache the exact Robolectric Android runtime artifact or correct repository configuration. Do not disable Robolectric tests or mark them passed.

## Suggested integration sequence

1. Stabilize CI and the native indexer transport branch (#54).
2. Integrate account and authorization chain (#46-#52) and add HTTP-level cross-account tests.
3. Integrate storage selection and completed-torrent import (#26-#29).
4. Integrate streaming contracts and SAF delivery (#25, #43-#45).
5. Integrate Discover filters/NSFW work (#30-#32), then verify the resolution/audio-to-download workflow.
6. Integrate dashboard monitoring (#53) and validate on the Realme Pad.
7. Run a full regression build and device acceptance pass.

## Status discipline

- **Implemented** means source code exists on a PR branch.
- **CI green** means the exact commit's workflow passed.
- **Integrated** means the change is present on the agreed integration branch after dependency review.
- **Device verified** means tested on the Realme Pad / actual client hardware.

No PR is considered merged by this roadmap. Existing PRs remain open until their dependencies, tests and integration are reviewed.


## PR overlap audit (2026-12-25)

The current `feature/native-indexer-transport` branch already contains the substantive source changes from PRs #25-#39 and #43-#54, including the queue-write regression correction from PR #40. These PRs must not be merged into this branch a second time. Their presence is not a claim that every workflow is complete or device-verified.

- **PR #40:** Queue regression test correction is already present in `TorrentQueueStoreTest.kt`; no additional cherry-pick is required.
- **PR #41:** Its removable-storage test plan was missing from the integration branch. The plan has now been added at `docs/testing/REMOVABLE_STORAGE_TEST_PLAN.md`. The plan is a device-validation checklist, not evidence of a successful physical-device test.
- **PR #42:** Do not copy its API documentation verbatim. It states that accounts, NSFW enforcement and streaming are not implemented, which is stale and contradicts the current code. Rewrite the security/compatibility section against current routes and tests before adopting any of its documentation.
- **PR #55:** Roadmap documentation is represented here; this is not a product feature.

## Duplicate-merge rule

Before merging any outstanding PR, compare its head against this integration branch and inspect changed files. If its implementation is already present, close it as already incorporated only after verifying its unique commits contain no additional changes. Do not merge a stacked PR solely because it remains open.


## Stability-first phase (approved 2026-12-25)

The next development phase is stability-first. Do not start broad new product features until the current integration candidate has a clean regression baseline.

### Immediate verified status
- **PR #56 — optional persistent device login:** its exact head commit `ad3aa19b4592abd96517bf6633f336fc013b4b6e` passed Android CI Build #504. Unit tests, debug APK build, build naming and artifact upload all succeeded. PR remains open/draft and has not been merged.
- **PR #54 — native indexer transport:** Build #501 passed on retry. Keep the earlier Robolectric artifact-fetch IOException on the watch list; do not suppress those tests.
- **PR #53 — host monitoring:** Build #491 passed. Physical Realme Pad validation remains required.
- **PR #55:** documentation-only integration roadmap; keep it separate from product feature changes.

### Stability gates, in order
1. Establish a fresh full CI run on the exact integration candidate SHA and retain the build artifact.
2. Run account/session regression tests, including persistent login enabled/disabled, force-close restoration, logout revocation, disabled-account revocation and Root/Normal/Restricted cross-account API denial tests.
3. Run storage/import regression tests for SAF permission loss, reconnect, interrupted copy, hash verification and source preservation. Keep physical microSD/USB checks as explicit device gates.
4. Run streaming regression tests for authorization, byte ranges (200/206/416), seeking and SAF read errors.
5. Run Discover-to-download contract tests for resolution/audio filters, automatic release selection and NSFW role restrictions.
6. Run provider transport tests for cookies, retry limits, timeout, HTTP error handling and challenge detection. Add deterministic local HTTP test fixtures rather than relying on public indexers in unit tests.
7. Only after all software gates pass, produce a release-candidate APK and perform Realme Pad acceptance tests.

### Change control
- No PR merges, closures or branch deletions are authorized by this roadmap.
- Do not claim device verification from CI.
- Do not bypass failing tests. Separate reproducible code failures from transient dependency-fetch failures and retain logs.
- Every follow-up change should be a small, reviewable PR with a CI run on its exact head SHA.


## Server/API/streaming integration batch (2026-12-25)

The current integration batch carries the playback payload validation from PR #73 and introduces the :server Android library.

- :server owns Ktor engine start/stop and the extracted /api/v1/library/{id}/stream GET/HEAD route.
- MediaPilotWebService in :server supplies account-session, catalogue classification and SAF document resolution through MediaStreamResolver. The reusable route module owns HTTP status/header/range semantics and bounded streaming.
- Route tests use Ktor's in-memory test host for full GET, partial GET, unsatisfiable ranges, HEAD, unauthorized requests and missing catalogue items.
- MediaByteRangeParser is moved into :server; the app's existing parser regression tests continue to exercise it through the module dependency.
- All Ktor route definitions and Android server orchestration now live in the :server Android library: MediaPilotWebService, MediaPilotTorrentService, MonitoringWorker, RssMonitorWorker and MonitorRecordStore were moved out of :app. The module depends on the domain/provider/torrent/library modules and has no Activity/UI dependency. MediaStreamResolver remains the boundary for SAF/account-specific streaming lookup. Issue #15 is source-extracted; keep it open until exact-head CI and the remaining route regression coverage pass.
- HTTP range streaming source support is implemented for catalogue-backed SAF content:// documents. Real device validation is still required for providers that do not expose seekable file descriptors, drive disconnect during reads, large-file seeking and Kodi client behavior.
- Issue #16 remains open until the real account database/ownership/Restricted-user checks are exercised through HTTP, the full Range matrix is covered at route level, and physical Kodi seek plus SAF disconnect/reconnect checks pass.
- Issue #17 documentation is updated in this batch, but the issue should remain open until the full API/module extraction status is reviewed against the resulting source.


### Follow-up after module extraction

- The complete Android server runtime and service classes are now physically under server/src/main; app/src/main no longer contains Ktor routes, server services, or monitor workers.
- The :server manifest declares both foreground services. The app manifest retains only the launcher Activity and application metadata.
- The service-to-Activity notification action uses an explicit component name so the server library does not depend on the app module.
- Remaining acceptance work is test and device validation, not another source-level package move.
