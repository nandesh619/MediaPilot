# Changelog

All notable MediaPilot changes are recorded here.

## [0.2.0] - Discovery UI milestone

- Replaced the foundation placeholder with a three-section app shell: Discover, Downloads and Settings.
- Added a movie/TV selector and title input on the Discover screen.
- Added clear in-app messaging that live TMDB and provider search are not connected yet.
- Added build version, CI build number and short commit SHA to Settings.
- Search, download, storage and Jellyfin actions remain pending their integration milestones.

## [0.1.0] - Foundation

- Created the standalone Android multi-module project.
- Established built-in provider contracts for movie and TV torrent search.
- Defined normalized provider results and per-provider health states.
- Added concurrent provider search coordination, per-provider timeouts, failure isolation, and result deduplication.
- Added unit tests for provider failure isolation and disabled-provider behavior.
- Confirmed that external Prowlarr and Jackett services are not required.
- Added traceable build metadata and CI artifact naming.
