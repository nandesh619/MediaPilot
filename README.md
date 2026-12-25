# MediaPilot

MediaPilot is a native Android media automation server with a browser-based management interface. The Android app is the always-on host; the web UI is the main management client.

The target host is the rooted Realme Pad (Android 13). MediaPilot is independent of Haven and does not require Docker, Linux, Jellyfin, or a separate PC server.

## Architecture

- **Android server:** the :server Android library contains the Ktor runtime, all LAN API route definitions, torrent/web foreground services, monitor workers and Android account/catalogue/SAF adapters. The :app module contains the launcher Activity and Compose UI and controls those services. The server module has no Activity/UI dependency.
- **Web management client:** served by the Android host and used for discovery, library, downloads, wanted items, indexers, accounts and settings.
- **TV playback client:** Kodi is a separate client. MediaPilot's responsibility is the server-side library and HTTP streaming contract required for Direct Play and seeking; Kodi itself is not developed inside this repository.
- **Playback:** Direct Play is the initial target. Server-side transcoding is not part of the current scope.

## Main capabilities

- TMDB-backed movie and TV search and Seerr-style Discover filters.
- One built-in indexer pool for Movies, TV and NSFW categories.
- Resolution and title-aware audio-language release matching.
- Automatic release selection and persistent wanted-title monitoring.
- libtorrent-based downloads, foreground service, durable queue and resume snapshots.
- SAF library-folder selection for internal, microSD and USB-attached storage.
- Completed-torrent import jobs, verified file movement, conservative rename planning and library catalogue.
- Account roles: Root, Normal User and Restricted User, with server-side NSFW authorization.
- Persistent timestamped logs for API requests, server/torrent lifecycle and provider diagnostics; Root-only Web viewer with filters and export, plus Android log history and copy.
- Authenticated library browsing and HTTP byte-range media streaming (200/206/416, HEAD metadata and 64-bit offsets); route-level tests cover the extracted HTTP streaming module. Physical Kodi seeking and SAF-provider behavior still require device verification.

## Gradle modules

| Module | Responsibility |
| --- | --- |
| `:app` | Android application, launcher Activity, Compose screens and service controls |
| `:core` | Shared domain and application primitives |
| `:tmdb` | TMDB client, metadata and release matching support |
| `:providers` | Torrent-provider contracts and provider adapters |
| `:indexer` | Built-in indexer catalogue, categories and provider registration |
| `:torrent` | libtorrent integration, queue and resume persistence |
| `:library` | SAF storage, import jobs, file verification and library catalogue |
| `:server` | Ktor engine, all API routes, torrent/web foreground services, monitor workers and server orchestration |
| `:logging` | Bounded persistent JSONL event journal, timestamp formatting and log export support |

## Development targets

- Realme Pad (2021), MediaTek MT6768, Android 13 — primary server host.
- Android TV devices — separate Kodi client target.
- Samsung Galaxy S23 Ultra — browser-based management client.

Minimum Android API: 28. Compile/target SDK: 35. Java/Kotlin toolchain: 17.

## Build and test

Run the Android unit-test suite and debug build from the repository root:

```bash
./gradlew testDebugUnitTest assembleDebug
```

CI build artifacts are not proof of physical-device behaviour. Keep the Realme Pad validation gates for torrent restart/force-close recovery, SAF microSD/USB reconnect, authenticated playback and seeking.

## Implementation status

The integration roadmap is tracked in [docs/INTEGRATION_ROADMAP.md](docs/INTEGRATION_ROADMAP.md). It distinguishes source implementation, exact-commit CI success, integration and physical-device verification.

The current architecture is an Android-hosted server with a separate browser client and a separate Kodi playback client. Do not reintroduce Jellyfin as a server dependency or move server work into the Kodi client.
