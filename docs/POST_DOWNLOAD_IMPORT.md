# Completed download import and library routing

MediaPilot does not keep completed torrents seeding. Once every readable payload file has a durable import-job entry, the completed torrent is paused and its torrent session/queue entry is released without asking libtorrent to delete the payload. The import worker then moves the payload into the selected SAF library tree.

## Destination layout

- Standard movies: `Movies/<Movie Title> (<Year>)/<Movie Title> (<Year>).<ext>`
- Standard TV: `Shows/<Series>/Season NN/<Series> - SxxExx - <Episode>.<ext>`
- NSFW movies: `NSFW/<Movie Title> (<Year>)/<Movie Title> (<Year>).<ext>`
- NSFW TV: `NSFW/<Series>/Season NN/<Series> - SxxExx - <Episode>.<ext>`

NSFW classification is carried from the provider result through the persisted torrent queue and import journal into the library catalogue. Providers can set the explicit `nsfw` flag; provider IDs and release-title markers (XXX, NSFW, Adult) are a conservative fallback. Only explicitly classified NSFW downloads use adult-inclusive TMDB search.

## Data safety

The import journal is committed before the torrent handle is released. The SAF mover copies into a temporary destination, verifies SHA-256, finalizes and re-verifies the destination, and only then deletes the source download. If storage is offline, a copy fails, a destination conflicts, or verification fails, the source is retained and the job remains recoverable or requires review. No existing destination is overwritten.

## Validation boundary

Unit tests cover destination planning, NSFW classification and queue persistence. Realme Pad tests are still required for actual microSD/USB SAF behavior, interrupted moves, no-seeding behavior with libtorrent, and Kodi library visibility.
