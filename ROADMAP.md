# Roadmap

A living list of planned work, ideas, and known limits for Apple Music TV. Pulled together
from the project notes. Status key:

- `[ ]` planned / not started
- `[~]` partially done or needs verification
- `[research]` needs a probe or capture before it can be built
- `[closed]` decided against or a hard limit (kept for history)

---

## Input & control

- `[ ]` **Intent-based control** (borrowed from AMTV `megarohas/apple-music-android-tv`). Accept simple
  Android intents so voice remotes, Tasker, and scripts can drive playback without the UI:
  `am start -n com.applemusicktv/.MainActivity --es play <ra.…|pl.…|album-id>` and
  `--es cmd next|prev|pause|play|toggle|favorite|unfavorite`. IDs are the ones in Apple Music links.
  Dead simple, enables Google Assistant / automation integration. Wire into `MainActivity`
  `onNewIntent` → the existing `playerVm` / `playStation` / rating calls.
- `[~]` **Touch audit** — tap + long-press sweep is in; D-pad-shaped bits (focus-select, lyric scrub,
  long-press menus) need a touch device to verify. Dead-tap leaves no logcat.
- `[ ]` **Controller rumble to bass** — `RumbleController` exists; verify motor detection on real pads,
  tune amplitude follow.
- `[ ]` **MV player queue D-pad movement** — the music-video player queue isn't navigable by remote yet.
- Accent color picker - Change color accent of the toggles in settings, the colors used in now playing, the playing animation next to now playing on nav bar .etc, sing pill, and the 3 dots page. from the classic apple music red, to the NEW apple music blue. and maybe like violet, spotify green lol
## Now Playing & lyrics

- `[ ]` **Motion Artwork Quality Selector** — a Settings picker (540p / 720p default / 1080p) for the
  motion-art decode tier, to balance sharpness against decoder load. `MotionCover`'s variant selector
  is already height/bitrate/fps capped (384px/700kbps/30fps) for this MTK box; make the cap a user
  choice instead of a fixed constant, default unchanged.
- `[ ]` **Fullscreen ambient motion backdrop** — render the album's motion loop (`/api/motion/:songId`,
  already fetched for `MotionCover`) fullscreen behind the lyrics/queue, under the colour wash, muted +
  looping, only when motion art exists. One decoder; gate behind Low Power off. Must be an opt-in
  Settings toggle (a raw version was disliked as the default — see `docs/apple-apk-findings.md` §2).
- `[~]` **Sing focus / highlight** — the Sing pill D-pad focus chain is built but unverified (compose
  whenever `singEnabled`, `focusEligible` gates `canFocus`). Verify via `NowPlayingFocus` logcat.
- `[ ]` **Held/slow-word one-frame blank** at a fast line flip — a lit held word vanishes ~1 frame then
  returns. Word-level cousin of the fixed line-level flash. Device loop needed; don't blind-patch.
- `[ ]` **Seek-bar horizontal margin cutoff** during the chrome fade — needs a user screencap to locate.
- `[ ]` **Japanese sung-line swell pushes the line below** (romanized + plain) — layout-time vs
  runtime-swell; needs live iteration.
- `[ ]` **Timestamp shows 0:01 at song start** (should be 0:00); scrub should glide, not snap.
- `[ ]` **Early Scroll** (from spicy-lyrics-mobile) — begin scrolling to the next line slightly before it
  goes active; directly targets the "abrupt line move" feel.
- `[ ]` **Translation / romanization display modes** — below vs replace the lead line (port from
  spicy-lyrics-mobile's `translation/` package into the V2 Canvas renderer). Own build + device loop.
- `[ ]` **TTML / "Lyrics Manager" picker** — when a song has lyrics from more than one source
  (Spicy / Apple / lrclib / AMLL TTML DB), let the user pick which to use; remember per song.
- `[research]` **Extra lyric sources** — AMLL TTML DB as a word-synced source; Genius human
  romanizations/translations.
- `[ ]` **Improve queue ↔ lyrics switching** — today it's a Menu-button toggle, which feels clunky.
  Explore a segmented control, a peek/drawer, D-pad tabs, or swipe. UX decision — propose 2–3 options
  before building.
- `[ ]` **Lyrics extras** (from spicy-lyrics-mobile) — release year beside the artist on Now Playing;
  show the big cover when a song has no lyrics (instead of a bare "No Lyrics Found"); a resync button;
  a Like / Add-to-Library action in the transport; Minimal Lyrics mode (hide sung lines).
- `[~]` **Lyrics translation without the proxy** — move the keyless Google call into the app, or ML Kit
  Translate for true offline. Proxy version kept for now.
- `[research]` **Apple's native lyric translations** — Apple returns translations inline (`secondary`
  spans); upgrade `/api/lyrics/:id` to request/parse them, Google as fallback. Exact param needs a probe.

## Audio & playback

- `[research]` **Dolby Atmos / spatial passthrough** — flagged valuable on Fire TV (pass E-AC-3 JOC to a
  capable AVR/soundbar). Blocked on: Atmos is a non-Widevine flavour (FairPlay) we'd have to
  decrypt+remux without transcoding, and no Atmos gear to verify against yet. Park, don't delete.
- `[research]` **Lossless (ALAC)** — same wall: the enhancedHls ALAC/Atmos renditions are FairPlay-only
  (`skd://`, no Widevine session key). A real path needs the native FairPlay stack
  (`docs/fairplay-native-lossless-feasibility.md`) or proof Apple issues a Widevine license for them.
  Honest per-track codec menu today = AAC only.
- `[ ]` **AutoMix options** (Orpheon-style) — Settings → Playback → AutoMix: intensity (±4/8/12%
  stretch), tempo-lock on/off, transition length. The 5 transition shapes (thin/dark/overlap/handover/
  plain) are a bigger band-kill engine for later.
- `[ ]` **AutoMix on skip** — `next()`/`prev()` hard-cut today; make a skip start a beat-matched
  transition (a 2nd skip mid-transition = immediate cut). Needs the crossfade/fade engine callable from
  `next()`, not just the end-of-song window.
- `[~]` **Sound Check / loudness normalization** — not applied on either path; quiet masters stay quiet.
  Unverified lead: `webPlayback` may carry a per-asset gain.
- `[research]` **Mine `chris-elric/Airplay-Speaker`** — an Android/Android-TV Apple Music fork with
  synced lyrics, **Musixmatch** translations, and animated artwork. Check whether its translation
  (Musixmatch) or decrypt approach does anything ours doesn't. (Lossless is still FairPlay-only.)

## Library & social (from the Apple APK)

- `[ ]` **Love / Dislike a song** — `PUT /v1/me/ratings/songs/{id}` body `{"value": 1 | -1}`. A ··· menu
  action + small server route + standalone mirror. High value (dislike tunes recs). Pairs with the
  intent `favorite`/`unfavorite` commands above.
- `[ ]` **Recently Played (tracks) shelf** — `GET /v1/me/recent/played/tracks` (+ `/recent/radio-stations`).
- `[ ]` **Heavy Rotation shelf** — `GET /v1/me/history/heavy-rotation`.
- `[ ]` **Richer recommendations** — `/v1/me/recommendations/modules` + `/suggested`.
- `[ ]` **Profiles (multi-MUT)** — named profiles with avatars, swap active MUT on device + proxy, reload
  home/library. `ProfilePreferences` holding `{name, mut, storefront}`.

## Reporting / scrobble

- `[research]` **Play reporting to Apple history** — the web-player JSPLAY path is built
  (`server/src/routes/report.ts`), device-verify against `/v1/me/recent/played/tracks`. The *native*
  `MZTiltActivity` signed path needs a mitm capture of the official app before it can be replicated.

## Discovery & browse

- `[ ]` **Album hero via editorialArtwork** — request `extend=editorialArtwork` for albums and theme the
  AlbumDetail hero like the artist hero already does (`heroUrl` / gradient / bg colour).
- `[ ]` **Soft margins** — content fades under the top bar.
- `[ ]` **Radio / Videos card-size + accent fine-tuning** vs Home/New shelves.

## Artist / album pages

- `[ ]` **Collapsing artist hero** — keep the photo as a fading backdrop behind Top Songs (Apple style),
  driven by scroll offset, instead of a block that scrolls away. Plus fix the **focus-up trap** (can't
  return UP once focus drops into lower shelves) with a focus restorer / sticky control row. Verify on
  device — TV focus can't be checked blind.
- `[x]` ~~Album "Music Videos" shelf~~ — done (`/api/albums/:id/music-videos`).

## Platform / infra

- `[~]` **i18n string migration** — infra is in (`res/values/strings.xml`, `values-nl/`,
  `docs/CONTRIBUTING-i18n.md`); migrating the rest of the hardcoded strings is mechanical follow-up.
- `[ ]` **True no-PC mode** — standalone covers playback; browse/library/search/lyrics/artwork still need
  the proxy. Finishing means porting `server/src/routes/` (9 route files of amp-api calls + mapping) to
  Kotlin; the hard parts (bearer scrape, webPlayback, Widevine) are already in `AppleDirectClient`.
- `[ ]` **ANR root-cause** — a Now-Playing-entry-during-motion-load ANR was seen once; investigate
  main-thread blockers (CPU blur in composition, decoder prepare, safety-net load churn).
- `[ ]` **Now Playing render perf** — median frame time is poor on this MTK box (lyrics Canvas + Lava
  Lamp + DynamicBackground together). Profile which layer dominates before changing anything.

## Distribution

- `[ ]` **Updated TV icons & banners** — new adaptive launcher icon (`anydpi-v26`), round icon, and
  TV banners across densities (mdpi–xxxhdpi). Holding on the current logo — user plans a logo revamp
  first; redo this once that lands.
- `[ ]` **IzzyOnDroid** — F-Droid-compatible repo that pulls APKs from GitHub releases (auto-updates for
  F-Droid users). Best external channel for a sideloaded TV app.
- `[ ]` Share on r/AndroidTV, r/fireTV, XDA (Fire TV / Android TV), Show HN; get onto an
  awesome-android-tv list.

## Known hardware limits (closed)

- `[closed]` **Music-video picture bleed** on this MTK Fire TV — a latched secure/HDCP compositor buffer
  survives the decoder. Everything app-controllable was tried and failed (`setSecure(false)`, lockCanvas,
  TextureView, L3, track-disable, full codec release). The proxy MV path (`/api/stream/mv/:id`, plain
  non-secure decoder) sidesteps it. Don't re-attempt surface/track/DRM tricks. See memory
  `video-surface-bleed`.
- `[closed]` **MV ~1s reload** when returning to Now Playing — track-disable frees the secure decoder so
  BT audio doesn't stutter; the reacquire costs ~1s. Keeping it warm off-screen stutters Bluetooth, so
  this stays. The proxy MV path largely removes the need.
- `[closed]` **Standalone chop on some encodes** — fMP4 segment gaps the proxy repairs with
  `aresample=async=1`; nothing on-device does that. Standalone stays default-off; a 3-rebuffer fallback
  moves the song to the proxy.
