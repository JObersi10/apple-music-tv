# Changelog

All notable user-facing changes, newest first. Versions match the
[GitHub releases](https://github.com/JObersi10/apple-music-tv/releases).

## [2.0] — 2026-12-13

The big release since 1.2 — radio, a new lyrics engine, Sing, AutoMix, and a large
playback/polish pass.

### Added
- **Radio tab** — Apple Music radio shelves plus a keyless internet-radio directory, with
  **Shazam** song ID for whatever's streaming.
- **Apple Music Sing** — attenuate the lead vocal to sing along, with an adjustable amount
  and an optional "only while a line is sung" mode.
- **AutoMix** — beat-matched, tempo-locked crossfades between tracks.
- **Spicy Lyrics as the primary source** + a new **Lyrics Renderer v2** (Canvas engine:
  gradient wipe, spring motion, glow, lava-lamp background). Now the default.
- **Lyric translation** under each line, and a **pronunciation** line (romaji / pinyin) with a
  **downloadable Japanese kanji pack**.
- **Uploaded & iTunes-Match songs play** (server and on-device).
- **Music videos stream through the PC server** when reachable — removes the cross-tab picture
  bleed.
- **Guest queue** — friends scan a QR to add / reorder songs, with TV-side permission levels.
- **Artist page V2** — wide editorial hero, bio, top songs, latest release, similar artists.
- **Game controller support** with **rumble to the bass** (toggle / R3); tab, transport and
  menu mapping.
- **Settings redesigned** as a tvOS split-view (categorised sidebar + content pane).
- **Automatic PC-server rediscovery** (mDNS) when its address changes.
- **Touch support** across the app, and it **installs on phones / tablets**.
- **Now Playing fullscreen**, Picture-in-Picture, low-power **quit-on-exit**, and i18n
  infrastructure (community translations).

### Fixed
- Matched / iTunes-Match songs no longer skip; song start through the server is ~8× faster.
- Radio → playlist add; radio restore on reopen; live radio metadata on Now Playing.
- Motion album art smooth and full quality; a failed track resumes where it was, not 0:00.
- Lyric translation fade, held-word clipping, one-frame flash, and unsynced auto-scroll.

## [1.2] — 2026-08-31

- **Fully standalone by default** — catalog, library, search, lyrics, artwork, and audio
  decryption all on-device, no computer needed.
- **Playback** — live radio + stations, dead library songs play, volume leveling, gapless +
  crossfade, add to library / playlist.
- **Now Playing** — beat-reactive dynamic background, Projector mode, ambient screensaver (or
  full black), big-screen word-synced lyrics, scrub bar, sleep timer.
- **Music videos** — videos and interviews play, grouped, and show on artist pages.
- **Library** — revamped with left-sidebar categories, per-playlist sort memory, pin playlists.
- **Browse & Listen Now** — revamped with real Apple editorial shelves (Top Picks, Featured,
  Find Your Mood, genre / mood / decade tiles) and personalization that persists.
- **Settings** — revamped (background mode, lyrics size, motion & art options, beat intensity,
  crossfade, standalone toggle, A/V sync, in-app updater).
- **Low Power Mode** and general performance (smoother scrolling, off-main-thread caching).

## [1.1] — 2026-08-19

- New Now Playing backgrounds: Dynamic, Projector, and Black, with truer cover colours and
  steadier beat reaction.
- New settings: beat intensity, orb speed, lyrics size, artwork corners, motion artwork,
  reduce motion, and Low Power Mode.
- **In-app updates** — check, download, and install from Settings, with a beta channel.
- Fixed a lyrics-focus crash; capped the artwork cache; smoother, lighter backgrounds.

## [1.0] — 2026-08-10

First full release — a native Apple Music client for Fire TV, Google TV, and Android TV.

- Listen Now, Browse, Library (playlists / albums / artists / songs), and Search.
- **On-device playback** via Widevine — full-quality streams, not previews.
- **Word-by-word synced lyrics** (Apple TTML, lrclib fallback) with a karaoke wipe,
  edge-fade scrolling, and next-song prefetch; Full-Screen Lyrics mode.
- Ambient screensaver, background play, Picture-in-Picture.
- Animated colour-pool background that pulses to the bass; motion album art where available.
- Crossfade, shuffle / repeat, sleep timer, long-press queue menu, media-key support.

## [0.5-beta.1] — 2026-07-01

- First public open-source beta: the TV APK plus a PC proxy server (setup in the README).
