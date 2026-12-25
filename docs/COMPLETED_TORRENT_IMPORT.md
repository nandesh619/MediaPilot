# Completed torrent import lifecycle

1. A completed torrent remains in libtorrent until the foreground service sees a selected, writable SAF library tree.
2. The service walks the torrent's isolated download directory and writes one durable import-journal row per readable payload file. Job IDs are stable for the same source path, size, and modification time, so repeated polling is safe.
3. Only after the enqueue pass succeeds does the service pause and remove the completed torrent handle without asking libtorrent to delete its files. The torrent queue and resume record are then removed; payload files remain on app-private download storage until the mover verifies their SAF copies.
4. The existing import recovery coordinator copies each source file to a temporary SAF destination, verifies SHA-256, finalizes the destination name, verifies the final file again, and only then deletes the source.
5. If the destination is not selected or is offline, the service leaves the torrent active and the downloaded data untouched. If a copy is interrupted, the durable journal keeps the job for retry or review.

## Current limitations

- Import preserves the torrent's relative file/folder layout under a sanitized torrent-name directory. TMDB-based movie/episode renaming and catalogue registration are not part of this lifecycle yet.
- All readable files are imported, not only video files; this preserves subtitles and sidecar metadata.
- A device-level test is still required for internal storage, microSD, USB reconnects, and provider-specific SAF behavior.
