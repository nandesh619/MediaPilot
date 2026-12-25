# Subtitle provider integration

MediaPilot uses a provider adapter model inspired by the way Bazarr separates subtitle sources. A provider is an independent source and can use a public web page, account login, API key, cookies, or a documented API. MediaPilot must not assume every source is a REST API.

## Design rules

- Provider implementations live behind the `SubtitleProvider` contract in the library module.
- Provider failures are isolated: one unavailable site must not cancel searches against other enabled providers.
- Credentials are provider-specific. The provider contract describes the authentication type; credential storage and UI configuration are separate work.
- Search results are normalized into `SubtitleCandidate` and ranked centrally, not by provider-specific UI code.
- The automatic download policy currently targets English subtitles. Reject machine-translated and foreign-parts-only results where the provider exposes those flags.
- A downloaded subtitle must be validated before it is written beside its video. Use the existing `MediaNamingStrategy.subtitlePath` naming rule and SAF document-tree permissions for removable storage.
- Never overwrite an existing subtitle silently. Keep the existing file unless an explicit replacement policy is implemented.
- Do not bundle or copy Bazarr/Subliminal provider source code into MediaPilot. Bazarr is GPL-licensed; use it as a behavioral reference and implement adapters independently, with a license review before importing any third-party code.

## Current implementation status

- The provider contract and registry are in place.
- The OpenSubtitles client is still a prototype and is not yet a complete authenticated provider adapter.
- Provider login/session handling, additional scraping providers, persistent credential settings, SAF subtitle writing, automatic post-import triggering, and device-level tests remain outstanding.
