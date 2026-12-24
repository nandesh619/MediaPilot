# MediaPilot removable-storage validation plan

Validate Android SAF with microSD and USB-attached storage on each supported physical device. Emulator-only results do not count.

## Safety
- Use disposable test media and a separate test destination.
- Do not unplug storage during active writes except in the explicit interruption test.
- A disconnected volume must be unavailable, not treated as an empty folder.
- Retain source files until destination copy verification succeeds.
- Never format or repartition user storage as part of testing.

## Test matrix
| ID | Action | Expected result |
|---|---|---|
| SD-01 | Select microSD folder, grant SAF access, restart app | Grant persists and storage is available |
| SD-02 | Remove microSD and refresh | Offline state; grant retained; catalogue unchanged |
| SD-03 | Reinsert same card | Same folder becomes available without reselection |
| SD-04 | Insert different card with similar folder name | Old tree remains unavailable; no silent rebinding |
| USB-01 | Select folder on powered USB HDD and restart | Persisted grant remains available |
| USB-02 | Disconnect USB while idle | Offline state; jobs and source payloads retained |
| USB-03 | Reconnect same HDD | Storage available; NEEDS_STORAGE jobs recoverable |
| COPY-01 | Import and compare source/destination SHA-256 | Finalize only after verification |
| COPY-02 | Pre-create destination name | Review/conflict; preserve source and destination |
| COPY-03 | Disconnect during copy | Safe failure; source retained; partial destination handled safely |
| COPY-04 | Kill app at copy/finalize phases | No overwrite or blind replay; uncertain jobs need review |
| GRANT-01 | Revoke SAF grant in Android settings | permission_missing; pending jobs and source retained |
| GRANT-02 | Select new folder after revocation | New grant persists for future jobs |

## Evidence
Record device/Android version, storage type and volume label, build number/SHA, API states before/during/after disconnect, import job state, source/destination sizes and hashes, and source retention.

## Release gate
Do not mark a storage path device-verified until SD-01..03, USB-01..03, COPY-01..04 and GRANT-01..02 pass on physical hardware. SD and USB must be recorded independently.
