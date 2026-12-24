# SAF removable-storage recovery verification

## Scope

This procedure validates MediaPilot's persisted Storage Access Framework (SAF)
tree grants and crash-safe import recovery on Android 13 / Realme Pad. Run it
for both a microSD card and a powered external USB HDD connected through the
tablet's USB hub.

## Safety invariants

- A saved tree URI is retained when its volume is disconnected. Offline storage
  is shown as unavailable; it is not treated as an empty or deleted library.
- Imports are copied to a hidden `.mediapilot-part` file first.
- A partial temporary file may be removed and recopied, but the source is never
  removed as part of temporary-file cleanup.
- An existing final destination is accepted only when its SHA-256 matches the
  source. A different destination is never overwritten.
- The final destination is re-read and SHA-256 verified after rename. The source
  is rechecked immediately before deletion.
- If the source is already missing after a process crash, the job is sent to
  NEEDS_REVIEW rather than assuming the destination is valid.

## Device test matrix

Perform each scenario with a disposable test video and record the source and
destination file sizes plus SHA-256 values where available.

1. **Tree selection and persisted grant**
   - Select a writable folder on microSD in Library Storage settings.
   - Confirm it reports available with read/write access.
   - Force-stop and relaunch MediaPilot; confirm the folder remains selected.
   - Repeat with a folder on the external USB HDD.
2. **Disconnect and reconnect**
   - Queue an import to the removable volume, then disconnect it before the
     import starts.
   - Confirm the job moves to NEEDS_STORAGE and the selected tree remains saved.
   - Reconnect the same volume and allow recovery to run.
   - Confirm the job resumes and produces exactly one complete library file.
3. **Interrupted partial copy**
   - Begin a large test-file import and terminate the app during copying.
   - Relaunch with the destination volume connected.
   - Confirm startup changes the in-flight journal state to RETRY_PENDING.
   - Confirm an incomplete temporary file is removed and recopied, or remains
     untouched with the source preserved if the provider refuses deletion.
4. **Interrupted complete temporary copy**
   - Arrange termination after the temporary file has been fully copied and
     verified but before rename.
   - Relaunch and confirm the matching temporary file is reused, finalized, and
     verified without creating a second copy.
5. **Interrupted after rename**
   - Arrange termination after the final rename but before the job journal is
     marked COMPLETED.
   - Relaunch and confirm the existing final file is accepted only if its
     SHA-256 matches the source; then source cleanup and journal completion occur.
6. **Conflicting destination**
   - Place different content at the planned final path.
   - Confirm the import moves to NEEDS_REVIEW and neither file is overwritten
     nor the source deleted.
7. **Source changed or missing**
   - Modify the source after queueing, then run recovery; confirm NEEDS_REVIEW.
   - Separately simulate a source missing after an interrupted finalization;
     confirm NEEDS_REVIEW and no automatic deletion or overwrite.

## Evidence to attach to the PR

- Device model, Android version, and storage provider/filesystem details.
- Pass/fail result for every scenario above.
- Relevant Root diagnostics and import-job state transitions.
- Before/after source and destination SHA-256 values for copy/recovery tests.
- Confirmation that repeated recovery runs do not create duplicate library files.

Do not mark hardware acceptance complete based only on Robolectric/unit tests.
