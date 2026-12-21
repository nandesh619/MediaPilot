# Changelog

All notable MediaPilot changes are recorded here.

## [0.1.0] - Foundation

- Created the standalone Android multi-module project.
- Established built-in provider contracts for movie and TV torrent search.
- Defined normalized provider results and per-provider health states.
- Added concurrent provider search coordination, per-provider timeouts, failure isolation, and result deduplication.
- Added unit tests for provider failure isolation and disabled-provider behavior.
- Confirmed that external Prowlarr and Jackett services are not required.
- Added traceable build metadata and CI artifact naming.
