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

A failed-job rerun was requested. This is consistent with a transient dependency fetch issue, but it is not yet proven. If it repeats, inspect the full Robolectric fetch exception and test report, then pin/cache the exact Robolectric Android runtime artifact or correct repository configuration. Do not disable Robolectric tests or mark them passed.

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
