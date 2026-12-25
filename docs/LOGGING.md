## MediaPilot event logging

MediaPilot stores a bounded local event journal in the app's no-backup internal files area (mediapilot-logs/events.jsonl). The active journal is rotated once it reaches approximately 2 MiB; one previous journal is retained. The store is shared by the Android UI and server module.

### Recorded events

- HTTP API method, route path, response status and elapsed time. Routes are categorized as SECURITY, PROVIDER, DOWNLOAD, IMPORT, STORAGE, LIBRARY, PLAYBACK, STREAMING, MONITOR or general HTTP. Query strings, authorization headers and request bodies are deliberately excluded.
- Application process and launcher activity startup, uncaught fatal exceptions, and web-server start/stop requests.
- Wanted-title and RSS background worker start/completion/failure, plus import recovery, media identification and catalogue registration.
- Web and torrent foreground-service lifecycle.
- Native torrent-engine start/recovery events and libtorrent diagnostics observed by the background service; the UI adds a fallback diagnostic only if the engine is not attached to the service.
- Provider search/status diagnostics surfaced by the native search screen.
- Log-clear audit event.

Each record contains a Unix epoch-millisecond timestamp, level, source and bounded message. UI timestamps are rendered in Asia/Kolkata (IST); the stored epoch timestamp remains timezone-independent.

### Access and export

- The Android Logs screen displays recent persistent records and offers refresh, copy/export-to-clipboard and clear.
- The authenticated Web Activity page exposes the log viewer only to the Root account. It supports level/source/text filters, download as a text file and clearing.
- The server API uses GET /api/v1/logs?limit=500 and DELETE /api/v1/logs, both requiring a Root session.
- Clearing writes a new audit record after removing prior history.

### Privacy and limits

Never pass passwords, bearer tokens, magnet links, query strings, media file contents or request bodies to the log store. The journal is local to the Android app and is not uploaded. It is intentionally bounded and is diagnostic history, not a tamper-proof security audit system. API classification tests cover route-to-event mapping; Root-versus-user authorization still depends on the existing Root session guard and requires integration validation. The Web viewer and physical-device storage behavior still require validation on the Realme Pad.
