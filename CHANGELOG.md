# Changelog

All notable user-facing changes, newest first. Versions match the
[GitHub releases](https://github.com/JObersi10/apple-music-tv/releases).

## [Unreleased]

### Added
- **Native lossless/Atmos decrypt, on-device, no PC needed** — a from-scratch Kotlin port of the
  FairPlay provisioning + key-exchange + CBCS segment decrypt chain (no mitm, no third-party
  server), with a cold-start speedup (the FPS certificate fetch and the first audio segment
  download now happen *during* the key exchange instead of after it).
- **Account manager** — multiple Apple Music accounts, switch without restarting the app; expired
  sessions surface as a notification + an "(expired)" label instead of failing silently.
- **In-app language override** (Settings → System) for previewing a community translation without
  digging through Fire TV's own system settings — now a proper dropdown, and the same dropdown
  component is reusable for any future closed-set setting (a theme picker, etc).
- **Loudness Cap** (Settings → Audio) — a flat trim on non-Atmos playback so a format fallback
  away from Atmos (a native-acquire miss, a DRM retry) doesn't suddenly play louder.
- Album pages now theme their backdrop from Apple's own editorial hero colour when available
  (falls back to the existing artwork-palette extraction); playlist pages, which had **no**
  colour backdrop at all, got the same treatment.

### Fixed
- A skip-triggered AutoMix crossfade could silently **skip the next track entirely**: a format
  fallback's extra decrypt time ran the beat-match prep past the song's natural end, the prep
  aborted, and the hard "song ended" advance landed past the track instead of on it. AutoMix now
  skips its own prep (BPM probe + tempo-lock) under 5s of remaining runtime and does a plain
  crossfade instead.
- Now Playing's seek bar occasionally lost its duration row mid chrome-fade-out (a size-shrinking
  layout and its fade animation shared one render layer, which clipped to the shrunk size).
- The Atmos/Lossless/Hi-Res quality badge now sits lower and fades/slides with the rest of the
  chrome instead of a separate scale-pop.
- Tapping the already-active account no longer force-restarts the app.
- Playlist pages: the Play/Shuffle row was painting a flat background over the new colour
  backdrop, blotting it out.
- Artist page: Left/Right could trigger the same vertical "snap back to the hero" the page does
  when you leave it going Up/Down, because the last-pressed-direction tracking didn't reset on a
  horizontal press. Fixed.
- Now Playing: the play button no longer visibly "sinks" into place for a beat after returning
  from idle — the controls' own fade and the block's reflow were on two different timings.
- Synced lyrics (and the 3-dot wait indicator) no longer micro-jitter once a second during long
  holds or gaps — the smoothed playback clock was re-snapping to the exact server position every
  tick instead of blending it in.
- Lyrics now render uncapped on phones/tablets and stronger TV boxes (the ~31fps throttle built
  for this generation of Fire TV now only applies to Fire TV / low-RAM devices).
- The Settings accent-colour picker now actually reaches every screen live — it was a plain
  `StateFlow` read inside Compose UI, which doesn't trigger recomposition on its own, so most
  screens only picked up a new colour after an unrelated recompose (e.g. leaving and re-entering).
  Also fixed `AmTokens.Color.Accent`, used across every v2 screen, which was a frozen literal
  (ignored the picker entirely).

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
