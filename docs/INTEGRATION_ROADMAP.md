# MediaPilot integration roadmap

Updated: 2026-12-25 (after Batch 18)

This roadmap separates code implementation, exact-commit CI, integration, and physical-device acceptance. A green CI run does not prove Realme Pad, removable-storage, or Kodi behavior.

## Architecture constraints

- MediaPilot remains an independent native Android media server; do not couple it to Haven, Docker, Linux, Jellyfin, or a PC host.
- Android :server owns Ktor routes, torrent/web services, workers and Android adapters. :app owns the Android UI and service controls.
- The browser UI is the management client. Kodi is a separate TV client; Direct Play is the initial playback target. No server-side transcoding.
- Root, Normal User and Restricted User authorization must be enforced by server APIs and media delivery. Restricted users must never discover, request or play NSFW content.
- SAF microSD/USB operations must preserve source data until destination verification succeeds. Completed downloads must not continue seeding.

## Latest implementation and CI status

| Work | Current evidence | Remaining gate |
|---|---|---|
| Server module and HTTP streaming (PR #74) | Merged into integration branch; extracted GET/HEAD stream route and Ktor route tests | Real account/session/ownership authorization through service routes; SAF provider disconnect/read failures; Realme Pad and Kodi seek tests |
| Playback API validation (PR #73) | Its validation/docs changes were carried into PR #74; PR #73 remains open but is superseded in substance | Confirm no unique changes remain, then close as superseded after review |
| Persistent logging (PR #75) | Exact head CI Build #761 passed | Review; device persistence, crash logging, rotation, export/clear and Root-only authorization |
| Logging coverage (PR #76) | Exact head CI Build #811 passed; includes PR #75 ancestry and subsequent logging/import changes | Review and integrate only once; device validation for worker, crash, SAF and role events |
| Completed-download library routing (PR #77) | Merged into PR #76 branch; exact head Build #809 passed | PR #76 currently contains the merged Batch 18 commit; verify final integration after PR #76 is accepted; physical import/recovery/no-seeding tests |
| Torrent resume reconciliation (PR #66) | Open branch is 43 commits behind integration and has no workflow run on its current head | Rebase/reapply only its four unique file changes onto current integration; run exact-head CI; test force-close/restart on device |
| CI trigger update (PR #68) | Open PR targeting main | Verify current workflow triggers and exact-head CI; avoid merging if already present |
| Older account/storage/indexer/discover PRs | Earlier roadmap audit indicates substantial overlap across historical feature branches | Compare each unique change against current integration before any cherry-pick; do not merge stale branches wholesale |

## Code-level work still required

1. **Authorization integration tests**
   - Exercise actual Ktor service routes with Root, Normal and Restricted sessions.
   - Verify session expiry/revocation and disabled-account denial.
   - Verify NSFW catalogue filtering and stream delivery, not just hidden UI elements.
   - Verify Root-only logs endpoints and account-management operations.
2. **Streaming regression**
   - Test authenticated GET and HEAD through the real account/catalogue/SAF adapters.
   - Cover full, closed, open-ended and suffix ranges; malformed and unsatisfiable ranges; 64-bit offsets; missing items; revoked sessions; Restricted NSFW denial; offline storage and read errors.
3. **Torrent recovery**
   - Reconcile PR #66's unique changes against the current integration branch.
   - Test process death during magnet registration, resume-data persistence, pause state, duplicate prevention and recovery.
4. **Import and catalogue**
   - Test durable import enqueueing, verified copy, rename, catalogue registration, interrupted moves, reconnect and source preservation.
   - Confirm completed torrents are released without seeding and that explicit keep/delete behavior remains intact for user-initiated removal.
5. **Indexer transport**
   - Finish remaining provider migrations using the shared transport.
   - Add deterministic local HTTP tests for cookies, retry limits, timeouts, HTTP errors and Cloudflare challenge detection. Do not claim challenge bypass.
6. **Discover-to-download**
   - Verify resolution and audio-language preferences flow from Discover into automatic release selection.
   - Verify Korean, South Indian, English and other foreign-language rules, plus NSFW role boundaries.
7. **Monitoring and dashboard**
   - Verify host CPU/RAM/storage metrics, removable-volume state and live dashboard data.
   - Finish page-by-page API wiring and error/empty/loading states.
8. **Kodi client**
   - Implement and validate the separate MediaPilot Kodi add-on and Netflix-style skin against the LAN API.
   - Verify Direct Play, seeking, resume position and storage-offline behavior.

## Physical-device acceptance (cannot be proven by CI)

Run these on the Realme Pad (Android 13) with the intended microSD and powered USB HDD:

- Install/update APK without losing app data or signing identity.
- Force-stop, crash and reboot during active downloads; verify queue and resume recovery.
- Disconnect/reconnect microSD and USB during import; verify no source loss, duplicate import or corrupt destination.
- Confirm Movies/<Title> (Year)/, Shows/<Series>/Season NN/ and separate NSFW/ routing.
- Confirm completed torrents do not seed after durable import enqueue.
- Verify log persistence, rotation, export, clear and role restrictions.
- Play through Kodi over LAN; test Direct Play, byte-range seeking, large files and disconnect/reconnect.

## Integration and release gates

- Do not merge stacked or stale PRs without checking ancestry, unique diffs and exact-head CI.
- PR #76 contains PR #75's history and Batch 18 (PR #77) was merged into PR #76's branch. Review this integration chain as one candidate; avoid separately merging duplicate changes.
- PR #74 is already merged into integration. PR #73's fixes were carried into #74; review for any unique delta before closing it.
- Do not merge any remaining PR without explicit user authorization.
- Do not call a feature complete until source, tests, exact-head CI, integration and applicable device checks are separately recorded.
- Produce a release-candidate APK only after software gates pass; label device acceptance as pending until actually performed.
