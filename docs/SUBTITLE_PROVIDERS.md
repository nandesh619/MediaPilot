# Subtitle providers

MediaPilot supports public no-account sources and optional credentialed sources. Public providers remain usable when no subtitle account is configured. Credentialed providers must be independently enabled and configured by the user.

## Provider targets

| Provider | Content focus | Access model | Priority |
| --- | --- | --- | --- |
| TVSubtitles | TV episodes | Public website scraping | High |
| YIFY Subtitles | Movies | Public website scraping | High |
| SubF2M | Movies and TV | Public website scraping | High |
| AnimeTosho | Anime episodes | Public feed and public subtitle attachments | Anime-only |
| OpenSubtitles.com | Movies and TV | User account plus API key; authenticated API | Optional |

The first four are no-account targets. OpenSubtitles.com is included as an optional authenticated provider; it is not an anonymous source and must not be required for the others to work. The user supplies their own account/API credentials. Do not create accounts automatically.

These are implementation targets, not a claim that adapters are already working. Verify current API access, account requirements, quotas, terms, markup, download behavior, and regional access during implementation and testing.

## Authentication and configuration

- Each provider declares its authentication requirement: NONE or ACCOUNT_AND_API_KEY.
- Keep public providers functional when OpenSubtitles is unconfigured, rate-limited, unavailable, or authentication fails.
- Store OpenSubtitles credentials in encrypted app-private settings; never hardcode, log, export, or include them in CI artifacts.
- Respect OpenSubtitles API terms, rate limits, attribution requirements, and account limits. Do not share credentials between users.
- Do not add other paid-only or account-required sources unless explicitly approved.

## Architecture and behavior

- Each website/API gets an independent SubtitleProvider adapter.
- Implement adapters independently; do not copy Bazarr/Subliminal source code. Bazarr is GPL-3.0 licensed and is a behavioral reference only.
- Search English subtitles first. Reject non-English, machine-translated, and foreign-parts-only candidates where those properties are exposed.
- Match movies and episodes using TMDB identity, title/year, season/episode, release name, and video hash when available. Do not trust title-only matches without a confidence threshold.
- Normalize results, deduplicate them across providers, and rank centrally. Prefer exact release/hash matches, trusted/high-rated results, then matching video metadata.
- Download to a temporary file, validate subtitle text/archive format and size, then write beside the media using MediaNamingStrategy.subtitlePath and SAF document-tree permissions.
- Never overwrite an existing subtitle silently. A provider failure, authentication failure, or disconnected storage must not interrupt media import or delete the video.
- Respect website terms, robots/rate limits, and server backoff. Do not bypass authentication, paywalls, CAPTCHA, or access controls.

## Current implementation status

- Provider interface, registry, and authentication requirement metadata are present.
- TVSubtitles, YIFY Subtitles, SubF2M, AnimeTosho, and OpenSubtitles.com are provider targets only. Their Kotlin adapters, parser/API tests, provider health handling, credential settings, safe SAF writer, and post-import trigger remain to be implemented.
