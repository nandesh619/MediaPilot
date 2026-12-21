# Changelog

All notable MediaPilot changes are recorded here.

## [0.3.0] - TMDB discovery integration

- Added TMDB movie and TV title search using the TMDB v3 search endpoints.
- Added local device storage for the user's TMDB API key; no key is embedded in source or APK.
- Added search loading, error and empty-result states.
- Added poster, title, year, rating and overview result cards.
- Added network permission and poster image loading.
- Release-provider search and download actions are not connected yet.

## [0.2.0] - Discovery UI milestone

- Replaced the foundation placeholder with a three-section app shell: Discover, Downloads and Settings.
- Added a movie/TV selector and title input on the Discover screen.
- Added build version, CI build number and short commit SHA to Settings.

## [0.1.0] - Foundation

- Created the standalone Android multi-module project.
- Established built-in provider contracts for movie and TV torrent search.
- Defined normalized provider results and per-provider health states.
- Added concurrent provider search coordination, per-provider timeouts, failure isolation, and result deduplication.
- Added unit tests for provider failure isolation and disabled-provider behavior.
- Confirmed that external Prowlarr and Jackett services are not required.
- Added traceable build metadata and CI artifact naming.
