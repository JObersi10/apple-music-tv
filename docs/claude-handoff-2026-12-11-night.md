# For Claude — everything Muse did since the last handoff (2026-12-11 night)

Supersedes/extends `docs/claude-handoff-orpheon-vocals.md`. User granted Muse build
perms this session ("he isn't working" — Claude was unavailable), so **Muse built
and installed**; your lane is now device-verify + commit (only on user say-so).

## Installed builds (Fire TV 192.168.1.246, dumpsys-verified)
- 21:23:08 — deadzone replication + planner-lite + Sing gate fixes (first attempt hit
  INSTALL_FAILED_INSUFFICIENT_STORAGE; `pm trim-caches 2G` freed space, retry Success).
- 21:24:37 — motion-overlay lag fix on top. Root `AppleMusicTV-debug.apk` refreshed
  to this build. `assembleDebug` GREEN both times (compile error en route: missing
  ExperimentalFoundationApi opt-in at new spec call sites — fixed with file-level
  `@file:OptIn` in the 4 touched files).

## 1. Planner-lite AutoMix (user-directed: "what you think is best, best-sounding AutoMix")
No ONNX/decode/full Orpheon engine (see `docs/orpheon-automix-research.md`). In
`PlayerViewModel.kt`, natural fires only (mixNow/skip/wand untouched):
- `MixPlanLite`/`planMixLite()`: entry offset into B (≤30 s, B's first vocal lands ≥1 s
  after A's last sung end in the fade window, never into the vocal), 5 s fade cap on
  semitone key clash (dist 1/6/11) with vocals in window, stretch cap ±6% over vocal
  windows (`autoMixSpeed(…, stretchCap)`), outgoing duck ×0.55 smoothed while both
  decks are in sung spans (fade loop `duckGain`). Fail-open everywhere.
  Log: `AMIX plan: entry+… fadeCap=… keyDist=… duck=… stretchCap=…`.
- Plus earlier vocal defer (in previous handoff).

## 2. Idle-transition focus bug (NowPlayingScreen.kt)
Regular→idle was interrupted because the 1.7 s focus park on Play/Pause tripped the
root `onFocusChanged` wake → chromeVisible=true → snap-back. Fix:
`parkSuppressWakeUntilMs` (+1500 ms) set before both programmatic parks (idle park +
per-song play focus); root wake ignores focus entries inside the window. Nav-key and
touch wakes unchanged.

## 3. Sing audit + gate-leak fixes
User pasted an external spec recommending a Media3 mid-side processor. Verdict: ours
already exceeds it — `VocalAttenuationProcessor` is band-limited mid subtraction
(120 Hz–9 kHz Butterworth cascade on the mid only), per-sample mix ramp, soft-clip,
stereo-only, true pass-through when off, per-track Apple gate, low-power auto-off,
vertical slider (NP) + Settings toggle. No JS anywhere.
Two real bugs fixed (gate = `Song.isVocalAttenuationAllowed`):
- `playSong()` never set `allowed` — previous track's gate leaked into single-song play. Now set.
- Fade-promoted songs never pass `playQueueItem` — `flipDisplay()` now commits nextSong's gate.
Open notes (not bugs today): 24-bit PCM → NOT_SET (streams are AAC→16-bit here);
`allowed` is companion-shared across decks, so during a fade the incoming deck uses the
outgoing gate until the flip — intentional.

## 4. Home deadzone replicated to New / Videos / Radio
Home's fix (centered 32% anchor spec + 12% deadzone) now shared in AmComponents as
`AmCenteredBringIntoViewSpec` / `AmMinimalBringIntoViewSpec` (Home keeps its private
copies — deliberate duplication, don't refactor blind). Applied:
- New = BrowseScreenV2: Centered around LazyColumn; Minimal inside ShelfRowV2,
  SpotlightRowV2, VideoRowV2; SongGridRow's LazyRow also Minimal (shared with ArtistDetail).
- Videos tab = CategoryScreen (grouping-34): Centered around LazyColumn; Minimal around
  each section's Column (covers both video and album LazyRows).
- Radio = RadioScreen: Centered around LazyColumn; Minimal around AppleShelf (both rows).

## 5. Motion artwork lag on regular→idle zoom (NowPlayingScreen.kt MotionCover)
Cause: `exo.setVideoSurfaceView()` + `requestLayout()` ran EVERY FRAME during the grow
(in `update` and in `LaunchedEffect(measuredSize, ready)`), forcing decoder-surface
resize/re-render churn so the overlay plane trailed the static cover.
Fix: no rebinding in `update`; LaunchedEffect binds once when `ready` (first frame),
keeps pivot/scale/outline. Layout bounds already track the growing Box; SurfaceHolder
callbacks handle buffer resizes.

## Verify on device (user is testing now — ask for their results first)
1. Wobble: horizontal card-to-card moves on New/Videos/Radio no longer bob the column.
2. Motion: video stays locked to static cover through the whole idle grow/shrink.
3. Planner-lite: `:8080` AMIX plan/tempo-lock/vocal-defer lines; B sometimes starts
   past its intro with lyrics still in sync after flip; duck audible on double-vocal overlaps.
4. Sing: toggle + slider on a gate=false track stays clean; single-song play respects gate.
5. Idle park: cursor on seek/⋯, wait for idle — settle completes, no snap-back at ~1.7 s;
   first nav press reveals chrome with Play highlighted.

## Git state — nothing committed by Muse
Modified: PlayerViewModel, NowPlayingScreen, AmComponents, BrowseScreenV2,
CategoryScreen, RadioScreen (+ pre-existing batch: HomeScreenV2/ViewModel, ProxyApi,
MusicRepository, InAppWebServer, DirectAppleApi, DirectMusicDataSource, AddTracksBody,
ic_mic_badge_ellipsis). Untracked docs: this file, orpheon research, orpheon handoff,
lossless archive. Commit only on user say-so; the PlayerViewModel diff mixes several
features — commit by hunk if separated.
