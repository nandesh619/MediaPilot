# Built-in provider source audit

Sources inspected: the supplied five-definition Cardigann archive, the full Indexers definition archive, and the separate TorrentSearch Android source archive.

| Provider | Declared type | Movie | TV | XXX | Search transport | MediaPilot status |
| --- | --- | ---: | ---: | ---: | --- | --- |
| 1337x | Public | Yes | Yes | Yes | HTML; magnet/.torrent on details page | Detail-page adapter pending |
| YTS | Public | Yes | No | No | JSON API v2 | Adapter implemented |
| LimeTorrents | Public | Yes | Yes | No | HTML; download link on details page | Detail-page adapter pending |
| The Pirate Bay | Public | Yes | Yes | Yes | apibay JSON API | Adapter implemented |
| Torrent Downloads | Public | Yes | Yes | No | HTML; download link on details page | Detail-page adapter pending |

Category support comes from the supplied Cardigann definitions. The definitions include additional non-video categories; MediaPilot must restrict its query flow to movies and TV and must not surface music, games, books, software or other categories.

YTS is movie-only. The Pirate Bay source maps movie, TV and XXX categories; the current MediaPilot app search flow supports movies and TV only. 1337x, LimeTorrents and Torrent Downloads require a second request to their detail page to extract the download link, so the existing one-page HTML adapter is insufficient and these providers are not marked as working.

Torrent Downloads' definition includes a FlareSolverr hint. MediaPilot's Cloudflare handling is detection-only and does not bypass challenges. Domains and availability may change; this audit is a snapshot, not proof of live reachability. TorrentSearch is a separate Android project; no wholesale application code was copied.

Validation still required: parser fixtures for all providers, category mapping tests, real-device search smoke tests and current-domain checks before enabling providers by default.
