# Torrent service shutdown verification

## Automated coverage

Run the Android unit tests, including
`TorrentEngineShutdownCoordinatorTest`. The tests verify that a replacement
service cannot acquire native-engine ownership while the previous shutdown
thread is still alive, that a timed-out wait does not release ownership, and
that ownership can be acquired after shutdown completes.

## Realme Pad verification (pending)

On the rooted Realme Pad running Android 13:

1. Start MediaPilot and begin at least one active torrent with metadata available.
2. Stop the torrent service through the app/system lifecycle and confirm the
   process remains responsive while native shutdown runs off the main thread.
3. Immediately restart the service. Confirm it waits for the previous shutdown
   and does not create a second libtorrent session.
4. Inspect Root-visible torrent diagnostics for resume-data save success or
   explicit failure/timeout entries.
5. Force-stop MediaPilot during an active download, relaunch it, and confirm
   the queue restores once with the saved resume data where available.
6. Repeat start/stop twice and confirm no orphaned session, duplicate handle,
   ANR, or lost queue entry.
7. If native shutdown remains active beyond the 30-second handoff wait, confirm
   the app reports that a replacement session was blocked rather than starting
   a second native session.

Record device model, Android build, app build/SHA, observed diagnostics, and
whether each step passed. Automated CI does not replace this device check.
