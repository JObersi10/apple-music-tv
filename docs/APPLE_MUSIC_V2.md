# Apple Music TV — v2.0

A native Android TV / Fire TV Apple Music client. Jetpack Compose for TV, Media3 ExoPlayer, Hilt. Pairs with a Bun + Hono proxy that wraps Apple Music's web APIs (scraped auth — no Apple Developer account), and also plays fully on-device ("standalone") once a track is reachable.

Version 2.0 (versionCode 6). This is the first release tag off the long-lived `feat/radio-artist-shazam-v2` line — essentially everything below is what "2.0" is.

---

## Lyrics
- **Word-synced lyrics** from **Spicy Lyrics** (keyless Spotify-id match) → Apple → lrclib fallback, with a dedicated path that prefers a *synced* source over Apple's unsynced text.
- **V2 Canvas renderer** (ported from the Spicy player): per-word karaoke wipe, held-word swell + glow, background-vocal lines, duet/alternate L/R alignment, sustained-line overlap, 30fps cap tuned for the Fire TV GPU.
- **Translation** — any source, drawn as a dim static gloss under each line; Off→language stepper + "only non-Latin lines" scope.
- **Pronunciation / romanization** — Japanese (downloadable Kuromoji kanji pack), kana, pinyin, Korean, Cyrillic, Greek; shown under the line.
- **Credits footer** (written-by / provided-by / community uploader), toggleable.
- **Lava Lamp** animated lyrics background, D-pad lyric scrub + select, auto-scroll (synced *and* unsynced), early-scroll, seek-fade.

## Now Playing
- **Dynamic color background** — palette extracted from the artwork, 4 beat-reactive gradient blobs (bass-onset detection), no pixelated image.
- **Motion artwork** — animated album cover (square + tall variants) on a hardware SurfaceView overlay; v2.0 fixes the regular→idle **zoom jump** (fixed surface buffer, no realloc).
- **Apple Music Sing** — real-time center-vocal attenuation with an adjustable amount slider; optional "only on vocals" mode that ducks only while a synced lyric line is sung.
- **AutoMix** — beat-matched, equal-power crossfade between tracks with tempo-lock (±8%, pitch-preserving) and a fast glide back to 1×.
- **Crossfade / gapless** — 5s equal-power crossfade, gapless for same-album consecutive tracks, midpoint display flip, beat hand-off.
- Progress scrubbing, sleep timer, beat-pulse intensity, love/dislike, add-to-playlist, get-info, go-to-artist/album, screensaver.

## Playback
- **Full-stream decrypt** via the proxy (Widevine `ctrp` → seekable remuxed MP4, byte-range fast cold start) **or** fully **on-device (standalone)** — HLS CENC rewritten for ExoPlayer + Google provisioning, ~1s starts.
- **Uploaded / iTunes-Match songs** play (direct unprotected asset detection).
- **Music videos via proxy** (decrypt + mux) — kills the secure-surface library bleed.
- **Play reporting / scrobble** to Apple listening history (web-player path), with playlist/album container context and a user toggle.
- Decrypt prioritization, prefetch, stutter fallback, dead-track catalog-copy fallback, withdrawn-track skipping.

## Radio
- **Radio tab** — Apple Music Radio editorial shelves **+** a keyless internet-radio directory (radio-browser.info).
- **Song ID for internet radio** via Shazam (`shazamio`) — live track + artwork shown in Now Playing.

## Discovery & screens
- **Home / Browse (V2)** — personalized Top Picks, Playlists Made for You, real Featured spotlight, categories/moods/decades tile grid, curator & multiroom pages, grouping/music-video shelves, Daily Top 100, periodic self-refresh.
- **Artist page** — immersive full-viewport hero (custom logo + poster-first hero video crossfade), top songs, albums, similar artists.
- **Search** — catalog + categories + "more to explore" editorial links.
- **Library** — left section sidebar, pins shelf (long-press to pin anything), sort, persistent cache.
- **Pins**, **Recently Played / Heavy Rotation** leads, **Guest Queue** (scan a QR to add/reorder/control from a phone, with TV-side permission levels).

## Input & platform
- **Game controller** mapping (tab cycling, menu, play/pause, seek) + optional **rumble-to-bass**.
- **Touch support** (phones / Switch / LineageOS / cursor) — installable and usable off-TV.
- **Media notification / lock-screen controls** (safe non-auto-start service).
- **Server auto-discovery (mDNS)** + network retry resilience.
- **tvOS-style split-view Settings**; **QR-first onboarding** with a phone sign-in relay (HTTPS) and the AM MUT Extractor companion.

## v2.0 polish (this release)
- Sing "only on vocals" lyric-gating; full-fill rounded Sing pill.
- Nav bar **liquid-glass** (translucent pill, artwork color shows through).
- Focus **rest-position / scroll smoothness** fix (no parabola snap, first card never clips).
- Album top **color bleed** behind the nav bar.
- **Motion zoom jump** fix on cold/fresh load.
- AutoMix tempo-match glide shortened; grouped playback settings.

---

### Build & distribution
- Debug: `./gradlew :app:assembleDebug` (in-process Kotlin daemon flag for reliability).
- Release: `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release.apk` (signed with the committed debug keystore so it installs in place).
- Proxy: `cd server && bun run src/index.ts`.
- minSdk 23, compileSdk 35, 1080p, tested on a Fire TV (Android 11 / SDK 30, ~1.7 GB RAM).
