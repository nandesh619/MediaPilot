# MediaPilot Web UI v1

## Direction
Minimal dark server-management interface with a blue accent and balanced information density.

## Design tokens
- Background: #0B111A
- Surface: #111B28
- Raised surface: #172435
- Border: #26384C
- Primary blue: #299BEE
- Text: #EDF4FB
- Muted text: #91A2B6
- Success: #22C55E
- Warning: #F59E0B
- Error: #EF4444
- Radius: 8–12px

## Navigation
Workspace: Dashboard, Discover, Movies, TV Shows, NSFW.
Automation: Downloads, Wanted, Indexers, Activity.
System: Settings.

## Page responsibilities
- Dashboard: server state, library/download/wanted/storage summaries, recent activity, server health and mounted volumes.
- Discover: TMDB discovery/search, filters, title details, recommendations and release selection.
- Movies and TV Shows: catalog-backed library, availability, monitoring and metadata.
- NSFW: separate adult catalogue and visibility controls.
- Downloads: queue, progress, speed, pause/resume and explicit keep/delete removal choice.
- Wanted: monitored titles, preferences, retry schedule and last search result.
- Indexers: built-in provider health, categories, enablement and test controls.
- Activity: searchable event history and provider/system errors.
- Settings: quality, audio language, storage roots, server access and security.

## Interaction and data rules
1. The MediaPilot API is the source of truth. Never display sample counts as live values.
2. Show loading, empty, error and offline states explicitly.
3. Distinguish a missing file from a disconnected storage volume.
4. Torrent removal must require an explicit keep/delete data choice every time.
5. Automatic release selection is the default; manual release selection remains available.
6. Use the existing API contract where possible. Add endpoints only for real gaps.
7. The UI must work on desktop and mobile browsers on the LAN.

## Implementation sequence
1. Shared shell, tokens, navigation and responsive behaviour.
2. Dashboard connected to health, downloads and diagnostics endpoints.
3. Discover and title details connected to existing TMDB proxy endpoints.
4. Library, availability and storage status.
5. Downloads and explicit removal dialog.
6. Wanted, indexers and activity.
7. Settings and end-to-end responsive testing.

## Current prototype status
web/index.html is a visual and navigation prototype. Its placeholder states are deliberately labelled and are not live API data. It must be wired to the existing MediaPilot API before being used as the production page.
