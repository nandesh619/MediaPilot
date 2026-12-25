# Headless subtitle pipeline

Subtitle discovery and saving run inside the MediaPilot headless server after a video import is completed. The Android control UI and Kodi client do not scrape subtitle sites.

## Implemented in this branch

- OpenSubtitles.com REST provider with API-key authentication.
- Optional OpenSubtitles account login to use the user's download allowance; API-key-only mode remains supported subject to anonymous limits.
- English-only search by title, year, TMDB ID and episode coordinates.
- Filters machine-translated and foreign-parts-only entries.
- Ranks exact movie-hash matches first when a provider supplies that metadata, then rating.
- Supports direct subtitle downloads and ZIP archives containing SRT/ASS/SSA/VTT/SUB.
- Limits subtitle payloads to 5 MiB and verifies saved bytes with SHA-256.
- Saves beside the imported video through the existing SAF library tree. Existing subtitles are never overwritten.
- Retries provider failures after six hours and no-match results after 24 hours. Subtitle failure never rolls back or deletes the imported video.
- Stores the API key and optional account credentials encrypted using an Android Keystore AES-GCM key.

## Configure OpenSubtitles

The Root account can read provider status:

`GET /api/v1/admin/subtitles/opensubtitles`

Configure or update credentials:

`PUT /api/v1/admin/subtitles/opensubtitles`

JSON body:

```json
{
  "api_key": "YOUR_OPEN_SUBTITLES_API_KEY",
  "username": "OPTIONAL_ACCOUNT_USERNAME",
  "password": "OPTIONAL_ACCOUNT_PASSWORD"
}
```

The API key is required. Username and password are optional. Without account login, OpenSubtitles applies its anonymous download allowance. Credentials are encrypted at rest and never returned by the status endpoint.

## Provider roadmap and current availability

| Provider | Current status | Notes |
| --- | --- | --- |
| OpenSubtitles.com | Implemented | API key required; account login optional |
| SubF2M | Implemented; CI pending | Public English page search and archive download; needs live-device validation |
| YTS Subtitles | Not implemented | Movie-focused public website; markup/download flow needs adapter |
| TVSubtitles | Deferred | Its search endpoints have been reported removed/unstable; do not count it as available until verified |
| AnimeTosho | Archive only / excluded from live providers | New content updates stopped in May 2026; not a reliable live subtitle source |

Do not display a provider as active until its adapter, parser tests and download path are implemented and verified. Public website scraping must respect site terms, rate limits and access controls. Do not bypass login walls, paywalls, CAPTCHA or anti-bot controls.

## Remaining work

- Add parser fixtures and live-device tests for SubF2M; website markup can change.
- Implement and test the YTS Subtitles adapter independently.
- Add provider health and per-provider enable/disable controls.
- Add download fixtures and real-device validation on removable SAF storage.
- Add UI fields to the Root dashboard for configuring OpenSubtitles without exposing secrets in API responses.
