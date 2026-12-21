# Changelog

All notable MediaPilot changes are recorded here.

## [0.4.0] - Title selection milestone

- TMDB result cards are now selectable.
- Added a title details screen with poster, title, year, rating, overview, TMDB ID and media type.
- Added navigation back to search results.
- Added an explicit release-discovery handoff state; live provider adapters are not yet connected.

## [0.3.0] - TMDB discovery integration

- Added TMDB movie and TV title search using the TMDB v3 search endpoints.
- Added local device storage for the user's TMDB API key.
- Added search loading, error and empty-result states.
- Added poster, title, year, rating and overview result cards.

## [0.2.0] - Discovery UI milestone

- Added Discover, Downloads and Settings app sections.
- Added movie/TV selector and title input.
- Added build identity to Settings.

## [0.1.0] - Foundation

- Created the standalone Android multi-module project.
- Established built-in provider contracts for movie and TV torrent search.
- Added concurrent provider search coordination, per-provider timeouts, failure isolation, result deduplication and unit tests.
- Confirmed no external Prowlarr or Jackett dependency.
- Added traceable build metadata and CI artifact naming.
