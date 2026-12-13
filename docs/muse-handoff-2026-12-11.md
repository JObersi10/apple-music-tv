# Muse handoff — Apple Music TV, 2026-12-11

Branch `feat/radio-artist-shazam-v2`. Fire TV **192.168.0.13:5555** (Mac 192.168.0.6; proxy may be DOWN).
Build (NO Kotlin daemon — it dies with NoClassDefFoundError on the SABRENT drive):

```
cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:assembleDebug -Pkotlin.compiler.execution.strategy=in-process --console=plain
```
Install + VERIFY (plain streamed install fails "no space"):
```
adb -s 192.168.0.13:5555 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s 192.168.0.13:5555 shell dumpsys package com.applemusicktv | grep lastUpdateTime   # must match device clock
adb -s 192.168.0.13:5555 shell monkey -p com.applemusicktv -c android.intent.category.LAUNCHER 1   # relaunch
```
**ALWAYS read the build result before installing** — a failed build silently leaves a stale APK that installs "Success". Grep the output for `^e: file` + `BUILD SUCCESSFUL`.
Device log (proxy down): `curl -s http://192.168.0.13:8080/logs | tr '\\n' '\n'` — filter AMIX/CFXO/AMVOL.

## State: UNCOMMITTED edits sit on top of commit `ec11adc`. Do NOT `git add -A`. Do NOT commit `docs/lossless-work-archive-2026-12-10.md`. Never commit secrets (.env, auth-state.json, local.properties, *.jks, *.har).

---
## TASK 1 — FINISH AutoMix "both songs converge tempo" (half-wired, needs completion)
I added `autoMixSpeedPair(outBpm, inBpm, stretchCap)` to `PlayerViewModel.kt` (just below `autoMixSpeed`) — returns `(outSpeed, inSpeed)`, both songs meet at the geometric-mean tempo (each stretches √ratio). **It is NOT wired yet.** In the AutoMix fade loop (search `if (!tempoLocked) {` inside the `for (i in 1..steps)` equal-power block, ~line 3737), REPLACE the single `autoMixSpeed(...)`/`cfExo.setPlaybackParameters` block with:
- `val pair = autoMixSpeedPair(outBpm, inBpm, mixPlan.stretchCap)`
- if non-null: apply `inSpeed` to `cfExo` (resample if `abs(inSpeed-1)<=0.01`, else Sonic) AND `outSpeed` to `oldPlayer` (pitch-preserve, it's fading out). Set `amSpeedPlayer = cfExo; amResample = ...; tempoLocked = true`. Log `tempo lock (both converge): out=$outBpm×outSpeed in=$inBpm×inSpeed`.
- `oldPlayer` is released at swap → no restore needed for it; `cfExo` (new main) glides back via existing `restoreAutoMixSpeed()`.
Keep `autoMixSpeed` too (or delete if now unused — it currently stays referenced only if you leave the old path).

## TASK 2 — AutoMix tempo locks LATE (~2.9s into a 6s fade)
Log showed `tempo lock` firing 2.9s after `fade start`, via the **onset** estimator (src=onset), because the skip-target song's Spotify BPM wasn't in `audioFeaturesCache`. `prefetchAudioFeatures(song)` already runs in `prefetchSong`, but a SKIP (`next()` → mix-now) fades to `nextSong` whose features may not be cached. Ensure `prefetchAudioFeatures(nextSong)` is called when mix-now ARMS (search `mix-now armed`), so API BPM is ready and the lock is instant. Verify `repo.audioFeatures()` actually returns a BPM (needs proxy up / Spotify match).

## TASK 3 — AutoMix transition length not honoring 6s
`amFadeMs = autoMixTransitionMs` (fed by `autoMixPrefs.transitionMs`, line ~714). Log showed the fade running ~13.5s with a 6s setting → it's using the 10s default. Confirm the Settings stepper actually writes `transitionMs` and that `fadeDurationMs = remaining.coerceIn(300, mixPlan.fadeCapMs ?: (amFadeMs + AUTOMIX_BEAT_ARM_MS))` isn't being overridden by `mixPlan.fadeCapMs`. The ~4.2s pre-wait (cold incoming decrypt) also eats the budget — prefetch the skip target's AUDIO so cfExo is ready instantly.

## TASK 4 — "Mixing" pill should pop in smoothly
`NowPlayingScreen.kt`, `MixingPill` + the `mixingFade` (`animateFloatAsState(if (mixingNow) 1f else 0f, tween(250))`) and its height-lerp Box (~line 599-614). Make it fade+scale in smoothly (add a scale from ~0.9→1 alongside alpha, longer/eased tween) so it doesn't pop.

## TASK 5 — Shelf focus: going all the way RIGHT then back doesn't rest at the same spot (every row)
`HomeScreenV2.kt` `MinimalBringIntoViewSpec` (~line 116) is edge-only → path-dependent rest offset. Make focus deterministic: anchor the focused item's leading edge to a fixed inset (contentPadding start = 24dp) every time, so arrowing right then back always rests each card (incl. the first) at the same x. Apply to the home album rows (line ~218) AND the generic `Shelf`/`SongGridRow` in `AmComponents.kt` (`AmMinimalBringIntoViewSpec`). Test with D-pad on a long row. (Known issue: memory `uneven-vertical-focus`.)

## TASK 6 — Artist page immersive hero (ArtistDetailScreenV2.kt) — "not fully covered" + "not implemented well"
Intended behaviour (user's words): focusing the top-3 hero buttons shows the FULL bright artist photo filling the WHOLE viewport, NO songs in view; pressing Down scrolls Top Songs up and the hero dims (scroll-dim) + slight Ken-Burns zoom; title/genre/buttons sit lower. Current edit set `heroItemH = maxHeight`, `backdropH = 0.88×maxHeight`, bottom-only gradient, `graphicsLayer` zoom on `darkFrac`, controls `bottom=48`. User says the photo isn't FULLY covering (backdrop 0.88 leaves a gap — try backdropH = maxHeight, ContentScale.Crop, align top) and the reveal-on-scroll "isn't implemented well". Iterate on-device: the hero image must bleed to all edges when focused; songs only appear after Down. Watch `darkFrac` (firstVisibleItemIndex>0 → 1, else offset/700).

## TASK 7 — Motion artwork: FULL rewrite (all three), its OWN build loop, don't rush
`NowPlayingScreen.kt` `MotionCover` + the breathe/idle logic on the cover Column. User wants ALL of:
 (a) **idle breathe/grow feel** — how cover scales/moves as controls fade in/out;
 (b) **the video (SurfaceView) should actually move/scale WITH the cover** — the documented hard one: SurfaceView can't follow a Compose graphicsLayer on this MTK box, every past attempt DRIFTED (pivot/units mismatch). Current shipped hack: breathe the whole Column + FADE MotionCover out as idle rises (video never shown mid-mistransform). User wants it to genuinely move with the breathe while staying on the SurfaceView overlay plane. Leads: drive the SurfaceView's OWN `view.translationY`/`scaleX/Y` (NOT a Compose layer) off the exact idle fraction, pivot matched to the Compose cover's measured bounds; or `setZOrderMediaOverlay(true)` + move the parent container. Measure drift on-device.
 (c) **load lifecycle** — black frame → first decoded frame → when it swaps in over the static cover, fade timing. Keep `setShutterBackgroundColor(BLACK)`, `ready` flips on first frame; do NOT use TRANSPARENT shutter (green YUV flash). (NOT the fetching — that's fine.)
Device is MTK Fire TV, SDK 30, ~1.7GB RAM, weak GPU — keep it cheap. Trust the eyes, `gfxinfo` over-reports jank here.

## STILL-OPEN (lower priority, context)
- Held/screamed word (e.g. Heavy Is The Crown "…foooor") looks steppy/"2fps" — user says NOT device lag; it's ONLY very-long held words. Don't blind-patch the renderer; needs that track on-device. (`LyricsAnimator`/`LyricsRenderer`.)
- AutoMix vocal-out (song 1 vocals duck first) was just shipped — verify it sounds right (`VocalAttenuationProcessor.duckOverride`, ramped in the fade loop).

Commit only when the user says so. Use `meta/muse-ember-1.1:free` only (no billing). Caveman replies: short, direct, no emojis.

---

## SESSION LOG — execution by Muse Ember (same session, appended live)

Build env note: use the handoff commands above (`-Pkotlin.compiler.execution.strategy=in-process`, `--no-streaming` install, dumpsys verify, relaunch). Do NOT `git add -A`; do NOT commit `docs/lossless-work-archive-2026-12-10.md`.

- [x] **TASK 1 DONE (code)** — `autoMixSpeedPair` wired in the equal-power fade loop: cfExo gets `inSpeed` (resample ≤1%, else Sonic), oldPlayer gets `outSpeed` pitch-preserved; log `tempo lock (both converge): out=…×… in=…×… src=api|onset`. `autoMixSpeed` kept (now unused — warning only). No-lock log line now reports pair tolerance instead of hardcoded ±8%.
- [x] **TASK 2 DONE (code)** — `prefetchAudioFeatures(nextSong)` + `prefetchSong(nextSong)` (decrypt warm) at BOTH mix-now arm sites (`requestAutoMixNow` and `next()` skip path). Verified `repo.audioFeatures()` already returns null unless `bpm > 0` — no change needed there; prefetch success now logs `audio features cached: bpm=…`.
- [x] **TASK 3 DONE (code)** — Stepper verified correct (`cycleTransitionMs` writes `transition_ms`, flow collected). Root causes were additive: `+AUTOMIX_BEAT_ARM_MS` lengthened the fade cap, and pre-wait+settle stacked on top. Fixes: fade cap = `amFadeMs` exactly; pre-wait subtracted from effective fade (300ms grace, min 1200/600ms); settle 10×100ms → 6×60ms. Skip-target audio warm via TASK 2.
- [x] **TASK 4 DONE (code)** — Mixing pill: `mixingFade` tween 250ms → 450ms FastOutSlowIn; entrance scale 0.90→1.00 rides the fade inside `MixingPill` (multiplies the pulse scale).
- [x] **TASK 5 DONE (code)** — Both bring-into-view specs (`HomeScreenV2.MinimalBringIntoViewSpec`, `AmComponents.AmMinimalBringIntoViewSpec`) now anchor leading edge at fixed inset (`containerSize * 0.025f` ≈ 24dp @1080p) with 2px deadzone — path-independent rest. NEEDS on-device D-pad pass (long row, right-then-back, first card).
- [x] **TASK 6 DONE (code, first pass)** — `backdropH = maxHeight` (full bleed, Crop, TopCenter); dim/zoom now driven by `darkAnim = animateFloatAsState(darkFrac, tween(600))` so focus-jump scrolls fade instead of snapping; Ken-Burns pivot at top (`TransformOrigin(0.5,0)`). NEEDS on-device iteration (hero bleed, Down reveals songs).
- [x] **TASK 7 MotionCover rewrite (code)** — done in two build loops. (1) Motion scale now mirrors static total scale at every idle: `1.02 × (1+0.01·idle)` (was constant 1.02 → ~1% static rim at idle). Outline insets by scale compensation (`dim·(s−1)/(2s)`, radius `/s`, fed by `lagState.curScale`) so scaled visible rect lands exactly on Box bounds (fixes corner poke). Holder forced to SETTLED measured size (300ms-delayed in the measuredSize effect) — fixes ExoPlayer native-size holder leaving the frame inset ("black frame"). Video stays visible through idle (already no fade-out). `setShutterBackgroundColor` does not exist in Media3 1.8 — green-frame guard remains `effAlpha=0` until `onRenderedFirstFrame`. (2) **Velocity lead REMOVED** (user feedback on 18:19 build: plane zoomed too fast, static showed behind, read as offset): scale = mirrored rest scale exactly; zoom carried by real layout size only.
- [x] **BUILD+INSTALL verified ×2** — loop1 (Tasks 1–6) `lastUpdateTime 2026-12-11 18:19:28`; loop2 (Task 7 + no-lead) `18:22:18`, app relaunched clean (pid up, :8080 log live, no fatal lines). Build cmd used as specified; `BUILD SUCCESSFUL` grepped before each install.
- [ ] **Device-test with user (pending)** — tempo lock logs (both-converge + src=api needs proxy up), 6s transition wall-time, Mixing pill entrance, shelf rest-x right-then-back, artist hero bleed/reveal, motion fill + no-lead zoom registration + offset check, idle transition feel, vocal-out duck sound, cluster/Sing detector from earlier tree work.

### TASK 7 round 2 (user screencaps + logs, same day)

- **Measured (on-device screencap analysis):** video 486x486, view/holder 475x475; content anchored top-left, ~13px black short on right+bottom (regular mode). Root cause: ExoPlayer renderer fixes holder to VIDEO size; SurfaceView buffer then sits top-left in the smaller view.
- **Fixes applied:** (1) velocity lead removed (plane was racing static, rim showed behind); (2) settled-holder-resize REMOVED (caused visible pop-resize at settle); (3) rebind-on-size-change removed (bind once on ready); (4) `holder.setSizeFromLayout()` — buffer follows view layout, renderer crops into it; (5) **fixed-layout-size motion plane**: MotionCover now laid out at REGULAR cover size, centred in the animating cover Box, zoom carried purely by view transform (`zoom = coverSz/npCoverSz`, times mirrored 1.02 overscan × (1+0.01idle)) — no per-frame buffer realloc during grow, which was the "resizes like 3x / choppy" pop. Transition stays animated (transform), not abrupt.
- Diagnostics kept (throttled): `MOTION surfaceChanged frame=… view=…`, `MOTION videoSize=…` in logcat.
- Build note: SABRENT drive briefly disconnected (~/.gradle symlinks there) — gradle wrapper lock errors; waited, rebuilt fine. Do not run gradlew from other dirs; kill stale daemons only.
- [ ] User device-check: motion fill (right/bottom border gone?), zoom smoothness in/out of idle, no offset, no pop-resize at settle.
- [x] **USER VALIDATED (19:05 build, `lastUpdateTime 19:05:36`):** "it loads good now" + motion looks WAY better than previous builds. That build = fitScale-by-measured-width (update block) + no-crop buffer on NP path + target-clipped outline + fixed-layout transform zoom + no velocity lead. DO NOT churn MotionCover further unless user reports regression. (Optional hardening if it ever regresses: also apply fit-scale inside the measuredSize LaunchedEffect — update{}-only application was suspected fragile, but user-validated as-is; leave it.)

### Round 3 (same evening, build `19:18:28` verified installed)

- Logs captured BEFORE install (user request): both-converge locks firing (`19:11:41 out=115.4×0.991 in=113.2×1.010 src=onset`); Sing detector retunes `100–12000Hz` → `100–6400Hz` at mix 0.90 then OFF; no errors. One anomaly noted: 19:14 dynamic fade measured ~9.4s wall vs 6s setting (suspect delay overshoot under device load — watch next test).
- **Guest queue buffer (user bug: switched songs, no music):** live log `19:15:59 playQueueItem Master of Puppets [standalone]` then silence — cold decrypt (~14s) after pause+clear. Fix: `playQueueItemBuffered()` — guest tap-to-play (playFromUserQueue + playMainQueueAt) now decrypts foreground FIRST while current song keeps playing (25s bound), then switches. Guards: aborts if playGen moved (user action / natural advance) or AutoMix already flipped to that song. Crossfade teardown on switch is the existing playQueueItem path (safe). Logs: `[GUEST] buffering … / buffer ready|timeout: …`.
- **Artist page:** initial Play focus no longer scrolls (bringIntoView suppressed 900ms via NoOp spec around hero); Play auto-grab only on FIRST entry (saveable flag) so Back from a child artist restores scroll + doesn't yank cursor to top.
- **Home shelves:** end padding 0→24dp (matches start); focus spec deadzone ~⅓ card in both Minimal specs (scrolling felt less smooth — scroll-adjust every focus step was the cause).
- **Sing:** kept as-is per user, labelled "(Experimental)" in DevMenu; NP toggle focused colors brightened (highlight reads now). Crunchy audio note: Sing was OFF/mix 0 during the report — if crunch persists with Sing off, it's not Sing.
- [ ] User device-test: guest tap-to-play cold song (old song keeps playing during `[GUEST] buffering`, switches when ready), AutoMix during guest buffer wait, artist open (no auto-scroll) + back-from-artist cursor, Home shelf right padding + scroll smoothness, Sing highlight + label.

### Startup research (2026-12-11, READ-ONLY — Claude to implement/diagnose further)

Cold start measured twice: **`am start -W` TotalTime 9116ms / 8970ms** (consistent, not variance).
Timeline from pid logcat (21:23:36.65 START):

- **+0.0s** process spawn fast. **+2.4s silence** — class-load/Hilt/Coil init on unoptimized debug dex ("Unquickening 14 vdex", SnapshotStateList lock-verification warnings). Release+R8+baseline profiles is the lever here.
- **+2.8s** main ExoPlayer init (FFmpeg renderers). System-thread MPB_DRM **HEVC 4K codec-query bursts at +2.2s and +7.2s** — video renderer factory probing on audio-only players (main + a second player build). `BeatAwareRenderersFactory` (audio players only) should get `setEnableVideoRenderers(false)`; MV player has its own factory, unaffected.
- **+2.5s main-thread block** (239 skipped frames): `PlayerViewModel.restoreState()` runs in `viewModelScope` (Main) — first `prefs.getString` synchronously parses **player_state.xml (198KB)** on main, then Moshi-parses queue JSON on main. Fix direction: IO/Default dispatcher for parse, publish state after.
- **AppShell eagerly constructs 6 VMs** at first composition (lines 58–86: player, nav, mv, library, home, onboarding). `MusicVideoViewModel` field-init does synchronous HDCP/display binder probes (`displaySig()` ×3 + ceiling, log at +6.7s) — defer to first MV play or lazy VM. `LibraryViewModel.init` calls `loadCache()` **synchronously** (parses library_cache.xml on main) — move off-init/async like HomeVM already does.
- **+5.7–7.7s** TLS trust traces (bearer scrape on IO threads — overlaps, probably not first-frame-blocking; verify no sync `getBearer()` in any init path: all call sites found are in IO/suspend contexts).
- **Displayed +9.1s**; home recommendations land ~+11s (after first frame, fine).

Suggested order for Claude: (1) video-renderers-off on BeatAware factory, re-measure; (2) restoreState → IO + lazy/deferred main player build; (3) mvVm lazy + HDCP probe deferred; (4) LibraryVM loadCache async; (5) release build comparison. Re-measure `am start -W` after each.

### Round 4 (evening builds 20:41 / 20:46 / 20:51 / 20:53 / 20:58 — all verified via dumpsys)

- **Artist auto-scroll:** initial Play focus no longer scrolls the page (bringIntoView suppressed around the hero). Gemini-reviewed refinement adopted: suppression flips after 2 frames post-focus (`withFrameNanos` ×2) instead of a fixed 900ms timer. Back-from-child-artist: Play auto-grab only on FIRST entry (saveable flag) — scroll position preserved, cursor no longer yanked to top.
- **Home shelves:** right padding now matches left (24dp end on album rows); focus-spec deadzone ~⅓ card in both Minimal specs (scrolling felt less smooth — per-step scroll-adjust was the cause).
- **Queue hold-OK reorder FIXED** (build 20:46:55): old handler let the pickup hold's own KeyUp toggle the move off instantly, and key-repeats mimicked drops. Rewrote as pickup/drop state machine in `QueuePanel` (NowPlayingScreen.kt): hold OK 450ms → pick up (`pickupHeld` swallows that hold's repeats + KeyUp), Up/Down moves (hold repeats), fresh OK press drops on KeyUp (consumed, no click-through select), Back drops, touch mirrors via onLongClick/onClick + pickupHeld. Short tap still plays.
- **AutoMix amplification ("fried speakers" after AutoMix):** beat-aligned decks sum correlated peaks past 1.0 at the equal-power midpoint → clipping crunch. Fix in fade loop: 0.85× headroom on BOTH deck volumes during the AM overlap; existing settle restores incoming to 1.0. (Build 20:41:50.)
- **Motion artwork — fit-scale saga, NOT fully closed:** screencap frame-diff (20:48, build 20:46) proved motion rect 481×480 vs cover 545×545 (~31px static frame all sides, static-but-smaller). Root causes stacked: SurfaceView measures to holder/video size not layout; `update{}` fit-scale can run once pre-layout (width=0) and never again at rest. Fixes landed across builds: fixed layout size + transform-only zoom (no buffer realloc pops), no velocity lead, `setSizeFromLayout` NOT called on NP path (buffer = native video size, no crop), outline clipped to target cover rect, and (build 20:51:49) fit-scale ALSO applied in the `measuredSize` LaunchedEffect (keyed on targetSizePx) with `breatheScale`/`lagState` moved above the effect. Diagnostic build 20:53:43 adds throttled `MOTIONFIT` logcat lines (vw/target/fit <6 per song) — **pending: user to open NP with a motion song for 10s so MOTIONFIT + screencap-diff can confirm the inset is actually gone.** User at 19:05 said "loads good now / WAY better" for one song, then reported "same issue back" at 20:48 for another — treat as song-dependent until MOTIONFIT data lands. Do not churn further without that data.
- **Loading spinner FIXED** (build 20:58:57): `playQueueItem` sets `isLoading=true` for the standalone decrypt wait, but poll immediately overwrote it (cleared player sits at STATE_IDLE, not BUFFERING). Poll now counts `awaitingSongStart != null` as loading (cleared on STATE_READY <2s).
- **Guest queue buffer** (build 19:18, see Round 3) + **Sing labelled "(Experimental)"** in DevMenu (DSP unchanged per user), NP toggle focused colors brightened. Crunchy-audio note: user reported crunch while Sing was OFF/mix 0.0 — if it persists with Sing off, suspect the AutoMix midpoint clipping above (now headroom-capped) or track masters (leveling off).
- **Tablet (USB `G0W0T9058267F346`, Fire HD `karnak`):** installed 20:39 (build 19:18) and 20:58 (build 20:58) — both Success; tablet clock skews ~18min vs Mac (don't trust its lastUpdateTime wall time, check APK mtime). USB drops intermittently (device not found between sessions — replug). Leave tablet installs as-is unless user asks.
- **Fire TV storage cleanup (no apps deleted):** 570MB → 802MB free via `pm trim-caches 2000M` + deleting our `clear_*.mp4` decrypt cache (~150MB, regenerates ~14s/song on next play) + removing /sdcard screencap leftovers. Note: `run-as rm cache/clear_*.mp4` glob does NOT expand (toybox) — use `find cache -name 'clear_*.mp4' -delete` via `sh -c`. Install gotcha: `INSTALL_FAILED_INSUFFICIENT_STORAGE` while app running → `am force-stop` first, then install succeeds. Device still 84% full — rest is system/apps data, untouched per user.
### Round 5 (Claude, 22:08) — MOTION ARTWORK cold-start bars: ROOT CAUSE FOUND, fix NOT landed
On a **cold start, the FIRST motion-artwork song** shows **black bars on right+bottom** and looks **low-res** (static covers are fine; later motion songs fine). Confirmed on-device (Måneskin tracks).
**ROOT CAUSE:** `MotionCover` fit effect `LaunchedEffect(measuredSize, ready, targetSizePx, refitTick)` early-returns on `measuredSize.width <= 0`. On cold start NP's layout isn't settled when the SurfaceView is built, so `measuredSize` stays 0 → the fit (`v.scaleX/Y = (targetSizePx/vw)*breatheScale`) NEVER runs → video sits at native ~486px top-left inside the 545px cover = bars; low-res = that small buffer. PROOF: **`MOTIONFIT` logcat prints NOTHING** on a bars'd song (the log is inside the effect, after the early-return) — so the effect body never executes.
**ATTEMPTED (didn't work, uncommitted on `be3bdd3`):** added `refitTick` bumped twice after `onRenderedFirstFrame` to re-run the fit — but it still hits the `measuredSize<=0` early-return, so no effect. Harmless but ineffective; revert or keep.
**REAL FIX (device session, MOTIONFIT-verified):** don't gate the fit on `measuredSize`. Use the view's own post-layout width (`v.width`) or the known layout px (`.size(npCoverSz)` → px) as the authoritative size; drop the `measuredSize<=0` early-return (or also fire the effect from the SurfaceView's `addOnLayoutChangeListener`). Then `fit = targetSizePx / realWidth` lands on the first frame. Verify MOTIONFIT prints `vw/target/fit` on the FIRST motion song after a cold start and screencap-diff shows no inset. Also check the 720/2.5Mbps selector isn't the low-res cause once fit is correct.

- **[ ] User device-test:** queue hold-OK pickup/move/drop; motion inset on a fresh song (MOTIONFIT capture); artist open no-scroll + back cursor; Home shelf right padding + smoothness; guest cold tap-to-play; AutoMix loudness during locked fade (headroom); loading spinner during cold decrypt; Sing highlight.

## TODO (later) — Explicit (E) badge on tracks
Apple exposes `contentRating: "explicit"` on songs, but our `Song` model does NOT carry it (only
`SongInfo.contentRating` exists, used in Get Info). To show an "E" badge:
1. Add `contentRating: String? = null` (or `isExplicit: Boolean`) to `data class Song`.
2. Map it everywhere Song is built: proxy DTO mappers (server returns `attributes.contentRating`)
   AND the standalone `DirectAppleApi`/`DirectMusicDataSource` mappers. Apple value = "explicit".
3. Render a small ⅇ/"E" box in track rows: Library songs, Album/Playlist tracklists, Search song
   rows, the NP QueueRow, and optionally next to the Now Playing title. One shared composable
   (e.g. `ExplicitBadge`) reused everywhere; gate on `song.contentRating == "explicit"`.
Cross-cutting (~10 files) but mechanical. Not a DRM signal — explicit tracks only fail on-device
when the Apple ID has the Explicit-Content restriction ON (separate from the badge).
