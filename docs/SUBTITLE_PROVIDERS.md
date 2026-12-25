# No-account subtitle providers

MediaPilot's initial subtitle sources are public websites that can be searched and downloaded without registration. Do not require usernames, passwords, API keys, paid subscriptions, or account tokens.

## Initial provider targets

| Provider | Content focus | Access model | Implementation priority |
| --- | --- | --- | --- |
| TVSubtitles | TV episodes | Public website scraping | High |
| YIFY Subtitles | Movies | Public website scraping | High |
| SubF2M | Movies and TV | Public website scraping | High |
| AnimeTosho | Anime episodes | Public feed and public subtitle attachments | Anime-only |

These are implementation targets, not a claim that adapters are already working. Website availability, markup, download behavior, and regional access must be checked during adapter implementation and CI/device testing. Keep provider health and last error separate so one blocked or unavailable site does not stop the others.

## Explicit exclusions

- OpenSubtitles.com account/API-key flow.
- Addic7ed and other providers requiring a user account.
- Any provider whose usable download path requires login, a paid plan, API credentials, cookies, or a CAPTCHA-solving service.
- No account creation or automated sign-up on the user's behalf.

If a provider offers an optional account feature but its public no-login path works, use only that public path.

## Architecture and behavior

- Each website gets an independent `SubtitleProvider` adapter.
- Implement adapters independently; do not copy Bazarr/Subliminal source code. Bazarr is GPL-3.0 licensed and is a behavioral reference only.
- Search in English first. Reject non-English, machine-translated, and foreign-parts-only candidates where those properties are exposed.
- Match movies and episodes using TMDB identity, title/year, season/episode, release name, and video hash when available. Do not trust title-only matches without a confidence threshold.
- Normalize results, deduplicate them across providers, and rank centrally. Prefer exact release/hash matches, trusted/high-rated results, then matching video metadata.
- Download to a temporary file, validate subtitle text/archive format and size, then write beside the media using `MediaNamingStrategy.subtitlePath` and SAF document-tree permissions.
- Never overwrite an existing subtitle silently. A provider failure or disconnected storage must not interrupt media import or delete the video.
- Respect website terms, robots/rate limits, and server backoff. Do not bypass authentication, paywalls, CAPTCHA, or access controls.

## Current implementation status

- Provider interface and registry are present.
- The previous OpenSubtitles-only prototype is removed because it depends on an account/API-key path outside the selected scope.
- TVSubtitles, YIFY Subtitles, SubF2M, and AnimeTosho are targets only; their Kotlin adapters, parser fixtures/tests, provider health handling, safe SAF writer, and post-import trigger remain to be implemented.
