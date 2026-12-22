# MediaPilot Reliability Upgrade

This upgrade is delivered in small, testable stages. Existing working discovery and torrent behaviour must remain intact.

## Stage 1 — Safe removal
- Every Remove action opens a choice dialog.
- Keep data removes the torrent from the engine and queue but preserves downloaded files.
- Delete data removes the torrent and its data.
- Cancel changes nothing.
- The app must never silently choose keep or delete.

## Stage 2 — Foreground download ownership
- Move the jlibtorrent SessionManager into a dedicated Android foreground service.
- The service owns the single engine instance; Compose screens bind to and observe it.
- Show ongoing notification with aggregate progress/rates and Pause all / Resume all actions.
- Stop the service only after the user explicitly stops downloads or no work remains, according to documented policy.
- Keep the LAN web service independent; do not couple web-server lifecycle to torrent lifecycle.

## Stage 3 — Queue and session recovery
- Persist magnet URI, info hash, save destination, paused state, and creation time.
- Persist/restore libtorrent resume data (fast-resume data) when available; validate it and fall back to checking files.
- Restore queue after process death and reboot using an explicit boot-recovery path subject to Android background-start restrictions.
- Never report byte-level resume until device tests confirm it.
- Handle duplicate restore, missing directory, invalid resume data, and unavailable volume safely.

## Stage 4 — Storage management
- Use Storage Access Framework document-tree grants for removable storage.
- Persist URI permissions and resolve the selected destination at service start.
- Detect unavailable/disconnected volumes and pause affected torrents without deleting data.
- Reconnect and revalidate storage before resuming.
- Show destination, available space, and low-space errors.
- Keep app-private storage as a supported default.

## Stage 5 — Queue controls
- Pause all / Resume all.
- Queue ordering and maximum concurrent downloads.
- Global and per-torrent download/upload limits.
- Persist settings and apply them to the engine.
- Ensure limits and queue ordering survive restart.

## Stage 6 — Torrent diagnostics
- Display tracker health/announce errors, seeds, peers, ETA, rates, total uploaded/downloaded, and file list where metadata is available.
- Add explicit retry/recheck actions for stalled/error states.
- Distinguish no peers, tracker failure, metadata pending, storage unavailable, and engine failure.

## Stage 7 — Library organisation
- Only act on completed downloads by default.
- Preview destination and rename/move operations before applying.
- Support Movies and TV Shows folder rules.
- Verify copy/move completion and available space; never delete source until destination is verified.
- Refresh Jellyfin/Emby only when configured and reachable.
- Keep library integration optional and independent from the torrent engine.

## Release gates
- Unit tests for queue persistence, removal decisions, settings, recovery metadata, and path safety.
- CI unit tests and debug APK build must pass.
- Device tests: pause/resume, app backgrounding, screen-off, process kill, reboot, storage disconnect/reconnect, low storage, and both keep/delete removal paths.
- No stage is marked complete based only on compilation. Device-dependent claims require device validation.
