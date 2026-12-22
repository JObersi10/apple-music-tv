# Changelog

All notable user-facing changes, newest first. Versions match the
[GitHub releases](https://github.com/JObersi10/apple-music-tv/releases).

## [Unreleased]

### Added
- **Native ALAC decode** — the bundled FFmpeg decoder is now built with ALAC support (it was
  AAC-only), and the app's own capability check was also fixed to actually probe for it instead
  of only checking for a hardware decoder this device doesn't have, so native-lossless ALAC files
  play instead of ending instantly.
- **"Load highest quality first" now upgrades in place** — if its wait window expires before the
  native-lossless file is ready, playback starts on AAC and silently swaps to the finished
  lossless/Atmos file once it lands, instead of staying on AAC for the rest of the track.
- Library Pins: a small pin badge now marks items pinned **locally**, distinguishing them from
  pins synced from your real Apple Music account.
- Play history now reports directly to Apple from the device — no PC proxy required.
- **Motion artwork quality** setting (Settings → Playback): 540p/720p/1080p, to trade quality for
  less decode load on weaker boxes.
- Search screen's **Browse Categories** grid now matches the real Apple Music app: a single flat
  grid of Apple's actual curated categories (Pop, Hits, Hip-Hop, Country, seasonal spotlights,
  etc.), fetched live from the same feed the official app uses — not the Browse tab's full A-Z
  genre list.
- Rich curator pages (e.g. Apple Music Classical) now show Apple's own big spotlight cards at the
  top — same card style the Browse "New" shelf already uses — instead of treating every shelf the
  same small-tile way. That editorial content existed on Apple's side already; it was just being
  silently skipped.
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
- **A library-space track's Widevine license request could be rejected outright** ("No value for
  license") because the request always claimed catalog namespace regardless of which one the
  track actually resolved against — now sends the real namespace it was actually found in.
- Rapid skipping left every skipped-past song's native-lossless download still running
  concurrently in the background, competing for bandwidth/CPU with the song actually playing.
  Skipping now cancels stale acquires for anything that isn't the current or next song, and that
  cancellation now actually stops the in-flight segment download instead of only abandoning the
  result (it kept downloading in the background regardless). An intentionally-cancelled acquire
  no longer counts as a failure, so the song isn't penalized with an hour-long retry cooldown.
- **Wrong-language lyrics** — Spicy Lyrics' Spotify-track matching could pick a same-duration
  cover/remix over the real song purely because its runtime happened to line up slightly better,
  with no check that the result was actually the right song (surfaced as Korean lyrics on an
  English track). An exact title match is now preferred over a loose substring match.
- Settings buttons (Playback/Audio/System/Logs categories): the label was pinned to the top of
  the button instead of centered; the first fix for this accidentally made the button swallow all
  available row width, squeezing an adjacent label (e.g. "App version") down to nothing.
- Artist page: scrolling down was noticeably laggier than the rest of the app — a scroll-driven
  dim overlay was recomposing on every animation frame instead of just redrawing, which also
  fixed a related recomposition cost on this screen.
- Artist page: pressing Down from the hero (Shuffle/Play/Radio) could do **nothing at all** — the
  very next row sits entirely below the fold on a full-bleed hero, so it was never composed, and
  a focus jump to an uncomposed target silently no-ops. Now scrolls first, then moves focus.
- That same fix then visibly "chopped" going down into Top Songs (never going back up) — the first
  time that row's images compose, they were competing with the scroll's own animation frames for
  the same budget. Swapped the animated scroll for an instant jump, since there was nothing to
  visually animate in the first place once the row needs to cold-compose anyway.
- Artist page's Top Songs grid showed a sliver of a clipped 4th column at the right edge — its
  column width was computed from a device metric that didn't always match the real on-screen
  width; now measured directly.
- Now Playing's Get Info could still show "On-device (MUT Fallback)" for a track that was
  genuinely playing Atmos or Lossless, specifically when it arrived via the emergency "song ended
  mid-crossfade" path rather than a normal crossfade finish.
- Settings → Logs: app and network log lines were three separate, non-interleaved lists (each
  only locally newest-first), so app log lines could be buried far from where they actually
  happened; now one true timeline, sorted by real timestamp. The pane also had no way to scroll
  it with the remote at all — Up/Down just moved focus elsewhere on the page.
- Now Playing's seek bar visibly bounced/glitched at its rounded corners when focused — an
  underdamped spring overshot past its target size every time, now critically damped.
- Now Playing: returning from idle was an abrupt ~240ms snap rather than a visible fade; it's now
  long enough to actually read as a fade, with the surrounding layout's own return-from-idle timing
  kept in sync with it (letting them drift apart was what caused the controls to visibly "jump"
  relative to the rest of the screen).
- Now Playing's idle↔active transition could look like a single jarring jump instead of a slide on
  this device — confirmed via frame-by-frame capture that this screen's steady-state render cost
  (lyrics renderer + background effects) was dropping frames during the transition. The lyrics
  renderer's glow/blur now steps down for just that transition window, giving the chrome animation
  a clean frame budget without touching normal playback.
- A class of artwork URLs (some editorial curator art) carried a literal, never-filled-in crop-mode
  placeholder in their template — any artwork using it 404'd. Affected both the server and the
  on-device (standalone) code paths.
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
- Artist page scrolling, several layered issues:
  - Left/Right could trigger the same vertical "snap back to the hero" the page does when you
    leave it going Up/Down, because the last-pressed-direction tracking didn't reset on a
    horizontal press.
  - A focus-search race where the very first Down press after opening the page (from the hero
    controls) could silently do nothing — only a later press worked, because the flag guarding
    it flipped on the user's own first keypress instead of once the page actually settled.
  - The same nested-scrollable "bounces a bit vertically" issue already known from Home's
    shelves (a horizontal move inside a nested row shouldn't need any vertical scroll, but a
    stale/rounding delta from the nested coordinate system could still trigger one) — gave the
    page's scroll spec the same dead-zone tolerance Home/Browse already use for this.
- Now Playing: the play button no longer visibly "sinks" into place for a beat after returning
  from idle — the controls' own fade and the surrounding block's reflow were on two different
  timings, now synced.
- Synced lyrics (and the 3-dot wait indicator) no longer micro-jitter once a second during long
  holds or gaps — the smoothed playback clock was re-snapping to the exact server position every
  tick instead of blending it in.
- Lyrics now render uncapped on phones/tablets and stronger TV boxes (the ~31fps throttle built
  for this generation of Fire TV now only applies to Fire TV / low-RAM devices).
- The Settings accent-colour picker now actually reaches every screen live — it was a plain
  `StateFlow` read inside Compose UI, which doesn't trigger recomposition on its own, so most
  screens only picked up a new colour after an unrelated recompose (e.g. leaving and re-entering).
  Also fixed `AmTokens.Color.Accent`, used across every v2 screen, which was a frozen literal
  (ignored the picker entirely), and the artist hero's Play/Shuffle/Station buttons, whose
  focused colour was hardcoded red regardless of the picker.
- Artist page hero motion video quality — the shared motion-cover player's resolution cap was a
  square 720×720 bound (tuned for the small Now Playing cover), which rejected a 1280×720 16:9
  rendition outright and forced a much smaller fallback on the full-bleed hero banner.
- Now Playing's Get Info "Source" row couldn't tell a real native Lossless/Atmos file apart from
  an on-device AAC fallback — both showed as the same "on-device" label; now distinguishes
  "On-device (Lossless/Atmos)" from "On-device (MUT Fallback)".
- The first song played after restoring state (app cold-start, still paused) paid its full
  decrypt cost — a failed native-tier acquire attempt plus the AAC fallback decrypt — entirely
  as a foreground wait once you pressed Play. Every later song hides that same cost behind the
  *previous* track's playback via prefetch; the restored song had nothing to hide behind. It now
  starts warming its own decrypt while still paused, before you ever press Play.
- Fixed `parsePlayTarget` (the `--es play` intent automation surface) silently failing on a bare
  library song id (`i.xxx`), logged as "unparsed target".
- Loudness Cap moved from Settings → Audio into the Quality section (next to the Atmos/quality
  toggles it actually affects), and is now tier-aware — it protects whichever tier you actually
  requested (Atmos, or Lossless/Hi-Res when Atmos is off), not only Atmos specifically.
- Account switcher is now a real multi-screen flow (account list → add-account type picker →
  native/token/computer instructions) instead of one dense scrolling dialog, and auto-switches
  into a newly-added account once it's signed in instead of leaving you to tap it yourself.
- Onboarding, the account switcher, and the `:8080` phone page now consistently lead with
  native sign-in as the recommended option (the only one that unlocks Lossless/Hi-Res/Atmos and
  needs no typing on the TV), with matching terminology across all three instead of each one
  using its own jargon for the same three sign-in paths.

### Added
- **`docs/CONTROLS.md`** — remote/D-pad mapping, game-controller mapping, the `--es play`/
  `--es cmd` intent-automation surface, and a user-facing troubleshooting FAQ, linked from the
  README.

### Fixed
- Account switcher: the "Add account" type-choice screen wasn't grabbing focus when it appeared
  (Compose doesn't move focus to new content on its own when the previously-focused button
  leaves composition) — the cursor visibly vanished until you pressed an arrow key. Fixed.
- Account switcher's MUT screen: renamed back to "MUT token", and added a QR code (+ the same
  phone-paste flow native sign-in already uses) so a long token can be typed on the phone instead
  of the TV remote — the label/token fields on the TV stay too, this is in addition to them.
- **Lyrics credit links were completely dead** — tapping "Made by @…"/"Uploaded by @…" in a
  Spicy Lyrics credit did nothing at all, even though the hit-testing, trusted-host filtering and
  avatar loading all worked; no screen ever wired up the piece that actually opens the link. Now
  shows a confirm dialog, then opens the profile.
- **Volume Leveling could apply the wrong gain after a quality-tier fallback** — its per-track
  cache was keyed by song id alone, so a measurement taken while a song played in one format
  (say, a 6-channel Atmos decode) could get wrongly reused when that same song later played in a
  genuinely different format (say, a 2-channel AAC fallback). Now also keyed by channel count.
- **"Quit on exit (Low Power)" didn't do anything** — the toggle and its description existed, but
  the actual exit action never read it and always just backgrounded the app. Now ends the process
  when the toggle is on, as advertised.
- **Seek-bar timestamps could vanish mid-fade** — the row holding the elapsed/remaining time was
  measured with a shrinking bounding box as the on-screen controls faded, on the assumption the
  shrink would only ever bite once the row was already invisible. It didn't: the time could
  disappear while the bar itself was still clearly visible. Fixed by letting only opacity (never
  layout size) drive the fade, so nothing can be measured away.
- **Apple-sourced Pins never showed up without the PC proxy running** — the feature was built
  proxy-only from day one; it now also works fully on-device (standalone).
- **Lyrics credits could be hidden even when attribution is required** — the Lyrics Credits
  toggle could suppress the provider/uploader/maker even for a Spicy Lyrics community sync, which
  Spicy's terms require always showing. The toggle still works for sources that don't carry that
  requirement; it can no longer hide required attribution.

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
