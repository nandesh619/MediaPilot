# MediaPilot

Native Android media discovery and download automation.

MediaPilot is a standalone Kotlin/Jetpack Compose app for discovering movies and TV, selecting releases, managing torrent downloads, organizing media, and requesting Jellyfin library refreshes.

## V1 scope

- Built-in movie and TV torrent providers; no mandatory Prowlarr or Jackett.
- TMDB metadata and release-quality selection.
- Magnet links and `.torrent` imports.
- libtorrent4j-based download engine with persistent queue and resume support.
- SAF-based removable-storage destinations, with internal staging for active downloads.
- Jellyfin server integration; playback remains in the official Jellyfin client.

## Modules

| Module | Responsibility |
| --- | --- |
| `:app` | Compose UI, navigation, application wiring |
| `:core` | Domain models, Room, DataStore, download state |
| `:tmdb` | TMDB client, release parsing and quality scoring |
| `:providers` | Built-in torrent provider contracts and adapters |
| `:torrent` | libtorrent4j integration and foreground download service |
| `:library` | SAF storage, file organization, Jellyfin API |

## Development targets

- Realme Pad (2021), Android 13
- Samsung Galaxy S23 Ultra, stock Android

Minimum Android API: 28. Compile/target SDK: 35.

## Status

Initial repository and build skeleton. Torrent engine integration and device validation are not yet complete.
