# MediaPilot removable-storage validation plan

This procedure validates the Android Storage Access Framework (SAF) path used by MediaPilot with both microSD and USB-attached HDD storage. Run it on each supported Android device/OS combination. Emulator-only results do not count as device validation.

## Safety rules

- Use disposable test media and a separate test destination folder.
- Never unplug a drive while Android is actively writing unless the test explicitly calls for an interrupted-copy scenario.
- A disconnected volume must become unavailable; it must not be treated as an empty folder.
- MediaPilot must retain source files until the destination copy has been verified.
- Do not format, repartition, or repair a user's storage as part of these tests.

## Test matrix

| ID | Setup / action | Expected result |
|---|---|---|
| SD-01 | Insert microSD, choose a directory through the system folder picker, grant read/write access, restart MediaPilot. | Persisted tree grant is present and storage reports available. |
| SD-02 | Remove the microSD after setup, then refresh storage status. | Storage reports unavailable/offline; configured tree is retained; no catalogue entries are deleted. |
| SD-03 | Reinsert the same microSD and refresh status. | The same tree becomes available again without asking the user to reselect it. |
| SD-04 | Reinsert a different card with a similar folder name. | Old tree remains unavailable; MediaPilot does not silently bind to the replacement card. User must select a new tree. |
| USB-01 | Attach a powered USB HDD through a supported USB host/PD hub, choose a destination folder, restart the app. | Persisted tree is available after restart. |
| USB-02 | Disconnect the USB cable during idle monitoring. | Storage becomes unavailable; pending import jobs remain durable and source payloads remain intact. |
| USB-03 | Reconnect the same HDD. | Storage returns to available and queued NEEDS_STORAGE jobs become eligible for recovery. |
| COPY-01 | Import a test file and compare source/destination SHA-256. | Destination is finalized only after the hashes match; source is removed only after final verification. |
| COPY-02 | Create a destination file with the target name before import. | Import enters review/conflict state; existing destination and source are preserved. |
| COPY-03 | Disconnect storage during copy. | Copy fails safely; source remains; partial temporary destination is reported for review or safely cleaned up. |
| COPY-04 | Kill the app during copy, after verification, and after rename in separate runs. | Recovery does not overwrite existing files or blindly replay an ambiguous finalization; uncertain jobs become NEEDS_REVIEW. |
| GRANT-01 | Revoke MediaPilot's SAF access in Android settings. | Storage reports permission_missing; pending jobs remain and source data is retained. |
| GRANT-02 | Select a new folder after grant revocation. | New permission is persisted and future jobs use the new destination. |

## Evidence to record

For every run, capture:
- Device model, Android version and storage type.
- Filesystem and volume label shown by Android.
- MediaPilot build number and Git SHA.
- Storage API state before disconnect, while disconnected and after reconnect.
- Import job state and last error.
- Source and destination file sizes and SHA-256 values.
- Whether the source was retained or deleted.

## Release gate

A storage path is not declared device-verified until SD-01 through SD-03, USB-01 through USB-03, COPY-01 through COPY-04 and GRANT-01 through GRANT-02 pass on physical hardware. Record SD and USB results independently; success with one does not prove the other.