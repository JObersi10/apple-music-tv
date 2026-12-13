# Apple Music TV — V2 Overview

Everything added on branch `feat/radio-artist-shazam-v2` (228 commits ahead of `main`, PR #5 → reverted → **PR #7**). This is the "V2" of the app: a near-complete rebuild of Now Playing, lyrics, playback, discovery and input. Grouped by subsystem.

## Lyrics (the biggest area)
- **Spicy Lyrics as primary source** — anonymous Spotify-id match → `api.spicylyrics.org` word-synced lyrics, then Apple, then lrclib. Text-only Apple results fall back to lrclib (synced) first.
- **V2 Canvas renderer** (ported from spicy-player, now the default; V1 retired) — karaoke word-wipe, held-word swell + per-letter glow, background-vocal lines, duet/right-aligned alternate vocals, 3-dot interludes.
- **Translation** — per-line gloss under each lyric (Apple native → Google fallback, one-line-per-request so alignment is correct), fades in on arrival, "translate non-Latin only" scope, bg-vocal lines translated too.
- **Pronunciation / romanization** — romaji/pinyin/Korean/Cyrillic/Greek; **downloadable Kuromoji pack** for Japanese kanji readings (streamed from Maven Central on first enable, ~33MB kept out of the APK).
- **Glow** real-fix (white caster + BlendMode.Clear rim so the halo renders every frame), tracks brightness, off in Low Power.
- **Scroll** — smooth/early-scroll/seek-fade settings, D-pad line-select + OK-to-seek, auto-scroll for unsynced lyrics in time with the song, CJK romaji line-wrap so it doesn't clip.
- **Lava Lamp** Now Playing background (ported kawarp AGSL; cheap blur path for SDK < 33).
- Credits footer (written-by / provided-by / community / uploader) with toggle; per-song lyrics-source picker.

## Now Playing
- Immersive redesign — Lyrics/Queue switcher, grouped ⋯ menu (quick-toggle strip + labelled sections), queue + guest-queue redesign, Up-Next contrast.
- **Motion cover** — animated album art as a SurfaceView on the overlay plane (good fps on the MTK GPU); square + tall variants; Apple `bgColor` seeds the background.
- **Dynamic background** — palette-extracted color blobs, beat-reactive bloom; Lava Lamp mode.
- Beat pulse, loading ring, scrub progress bar, sleep timer, Love/Dislike, Get Info (full credits).

## Playback engine
- **AutoMix** — beat-matched, equal-power crossfade auto-DJ: tempo-locks the next track (±intensity), equal-power curve, dynamic/early/end start points, double-FF hard-cut override, per-deck vocal gate, "Mixing" glow pill. (Tempo-match glide back to 1× now ~1.4s.)
- **Apple Music Sing** — centre-channel vocal attenuation (mid/side biquad), amount slider, adaptive vocal-range detector, Experimental label. **"Sing only on vocals"** — gates attenuation by synced-lyric timings so instrumentals stay full.
- **Volume leveling** — ReplayGain-style constant per-track gain (measure once, apply flat).
- **Crossfade** (gapless-aware), prefetch toggle, autoplay (∞), background-play / quit-on-exit (Low Power).
- **Standalone (on-device) playback** — CENC decrypt on-device, catalog-copy fallback for dead library rows, stutter→proxy failsafe, resume at failure position.
- **Uploaded / iTunes-Match playback** — plays the user's own unprotected library files directly (server + on-device).
- **Music video via proxy** — licenses + decrypts + muxes to a plain MP4, killing the secure-surface library bleed.
- **Play reporting** — JSPLAY start/stop to Apple's web-player activity endpoint (from HAR), with album/playlist container; toggle in Settings.

## Discovery / screens
- **Radio tab** — Apple Music Radio editorial shelves + keyless internet-radio directory (radio-browser.info), country chips, song-ID via Shazam for streams with no metadata.
- **Categories / multirooms** — genre/mood/decade tile grid, curator pages, immersive category hero.
- **Artist page** — immersive hero (custom logo, hero video poster-first), top songs, albums, similar artists.
- **Home / Browse (V2)** — Top Picks, Playlists Made for You, real Featured spotlight, Heavy Rotation, auto-refresh, centered focus-scroll.
- **Pins** — a Library top shelf; pin albums/playlists/artists/songs.
- **Guest Queue** — QR on the TV, phones scan to search/add/reorder with permission levels.
- **Shared design system** — `AmComponents` / `AmTokens`, tvOS split-view Settings.

## Input / platform
- **Touch support** — full tap + long-press sweep (phones / Switch / LineageOS / cursor), edge-to-edge immersive, responsive onboarding; app installs on phones/tablets (leanback not required).
- **Game controller** — tab cycling, play/pause, seek, menu; **rumble to the bass** (auto-detects a gamepad motor).
- **mDNS auto-discovery** — finds the proxy on the LAN when its IP changes (fixes getting stuck in standalone).
- **Media / lock-screen controls** — ForwardingPlayer + MediaSession, per-route A/V offset.
- **Phone sign-in relay** (`:8080/signin`) — type email/password/2FA on the phone into the on-TV WebView; HTTPS with a baked cert; relay text never logged.

## Server (proxy)
- Byte-range ctrp download (~8× faster cold start), codec-probe remux, AAC-256 asset selection, lossless/Atmos probed (FairPlay-only over the Widevine path — AAC is what's deliverable).
- Lyrics (Spicy/Apple/lrclib + translation), motion art, categories/multirooms/rooms/groupings, station next-tracks, album music-videos, Shazam identify, Apple-status.

---

*Device target: Fire TV / Android TV (tested on an SDK-30 MTK Fire TV, ~1.7GB RAM). Build publishes a rolling `dev` pre-release APK via GitHub Actions on every push.*
