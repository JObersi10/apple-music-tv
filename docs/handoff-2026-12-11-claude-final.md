# FINAL HANDOFF — 2026-12-11 session (Now Playing / Sing / AutoMix / logs)

_For the next Claude session. Written at the user's request after a long diagnostic +
build session on the Fire TV. **The user MUST personally test everything in §6 on the
device before any of this is called done.** Branch: `feat/radio-artist-shazam-v2`
(ahead of origin by 2). Nothing below is committed yet._

## 0. State of the world right now

- **Installed on TV (`192.168.0.13:5555`, build verified `lastUpdateTime=2026-12-11 15:46:06`):**
  the slow-word letter-animation fix (§2.5) **only**. That build was made from a tree where
  the bottom-right cluster experiment had been removed, so the TV currently has **no cluster**.
- **In the working tree, NOT built, NOT installed (uncompiled — first build is a real test):**
  1. `media/VocalAttenuationProcessor.kt` — vocal-range detector (§2.8)
  2. `ui/viewmodel/PlayerViewModel.kt` — `sungNow` hint for the detector (+5 lines)
  3. `ui/screens/NowPlayingScreen.kt` — Sing slider 36dp wide (§2.6) + bottom-right cluster re-added cleanly (§2.10)
  4. `lyrics/spicy/animation/LyricsAnimator.kt` — slow-word fix (already installed, §2.5)
- **User has two open visual bugs to fix next (§3B/§3C): motion artwork not filling the cover
  when it loads, and the idle↔regular transition still feeling off.** Both are diagnosed in
  §3 with suspected causes — implementation was deliberately left to this handoff.
- **Network changed:** Fire TV is now `192.168.0.13` (old `192.168.1.246` is dead),
  this Mac is `192.168.0.6`. The proxy server is **not currently running**, and the app's
  build-time proxy URL still says `http://192.168.1.236:3000/` — see §3D.

## 1. How to work with this device (cheat sheet)

```bash
adb connect 192.168.0.13:5555
# App log (in-app server, plain HTTP — TLS init fails on-device, known):
curl -s http://192.168.0.13:8080/logs        # [AMIX] [SING] [CLUSTER] [VOL] [FMT]…
curl -s http://192.168.0.13:8080/netlogs      # Retrofit network log
curl -s http://192.168.0.13:8081              # live event stream (remote keys etc.)
# Build + install + VERIFY (installs have silently not landed before — always dumpsys):
cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleDebug --no-daemon
adb -s 192.168.0.13:5555 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s 192.168.0.13:5555 shell dumpsys package com.applemusicktv | grep lastUpdateTime
# On-device prefs (debug build, run-as works):
adb -s 192.168.0.13:5555 shell run-as com.applemusicktv cat shared_prefs/player_state.xml
adb -s 192.168.0.13:5555 shell run-as com.applemusicktv cat shared_prefs/automix_prefs.xml
```

Gotchas: never `git add -A` (`temp/` is git-ignored scratch with a live Chrome profile
history — see CLAUDE.md). The MTK GPU rasteriser streaks under heavy blur/shadow work —
prefer scrims over real blur effects. `logcat --pid` is near-useless here (Amazon system
spam rotates the buffer in seconds); the `:8080/logs` ring buffer is the real log.

## 2. What was diagnosed / done this session

### 2.1 Fire TV log health check — app healthy, device stressed
- App: **no crashes/ANRs/errors** in the session log. Playback, prefetch (N+1/N+2),
  translation, AutoMix, menus all working. Standalone AAC path carrying playback.
- Netlog errors benign: ratings 404s = unrated songs; one transient storefront 502;
  lyrics 404 on an instrumental-ish track (PPPP).
- Device: load avg ~12.7, swap 798/819 MB used, ~38 MB RAM free, storage 87% (653 MB free).
  App PSS ~246 MB (162 MB swapped). Mostly Amazon system churn, but expect general sluggishness.
- `Server DOWN — standalone` flaps occasionally; harmless while standalone is enabled.

### 2.2 "Vocal AutoMix" wiring — correct
- **Sing processor** (`VocalAttenuationProcessor`, in all 3 players via
  `BeatAwareRenderersFactory`, after `BeatProcessor`): gated by toggle × per-track
  `isVocalAttenuationAllowed` × Low Power, mix persisted, logger wired. Zero `[SING]`
  lines earlier simply meant **Sing was off** (`sing_enabled=false`, mix stored 0.7).
- Caveat noted: the per-track gate is a shared static, so mid-crossfade both decks briefly
  share the incoming track's gate at the display flip (ramped, click-free).
- **Vocal-aware AutoMix planner** (`planMixLite` in `PlayerViewModel`: sung-span ducking,
  entry offset, key-clash fade cap, stretch cap; plus poll-loop vocal-defer) is wired and
  fail-open, but rarely engages: needs incoming lyrics cached + first sung line inside the
  fade window; user mix-now skips bypass it by design. No `plan:`/`vocal defer` lines seen.

### 2.3 Tempo matching — wired but starved ("I don't really see it in action")
Device settings: AutoMix **on**, point **Dynamic**, tempo-lock **on**, transition **6 s**,
stretch **±4%**. Four fades on 2026-12-11 afternoon:

| Time | Trigger | Out → In BPM (onset) | Result |
|---|---|---|---|
| 15:35:01 | dynamic | 146.3 → 100.0 | no lock |
| 15:37:21 | skip mix-now | 146.3 → 142.9 | **lock, speed 1.024 (onset)** |
| 15:39:43 | skip mix-now | 100.0 → 127.7 | no lock |
| 15:41:58 | dynamic | 127.7 → 76.9 | no lock |

Causes: (1) **Spotify API BPM never arrives** — lock log says `src=onset` even on the success;
the proxy is unreachable (see §3D), so `audioFeaturesCache` stays empty and only the wandering
on-device onset estimate is used (out-BPM read 125 at fade start, 146 by fade end).
(2) **±4% tolerance** is tight for random pairs. (The "beyond ±8%" log text is stale.)
Fix path: §3D, then consider raising DevMenu AutoMix Intensity to ±8%/±12%.

### 2.4 Dynamic AutoMix start point — works
Fired twice (mix-in at 30.2 s and 38.7 s remaining; past 75%, energy decayed from peak,
not over a sung line), END-window fallback intact. `autoMixPoint == DYNAMIC`, `dynamicFiredSongId`
once-per-song guard all behaving.

### 2.5 Slow-word "PowerPoint" animation — FIXED, INSTALLED, needs eyeball
Symptom: a really slow/held sung word animated in choppy steps while the rest of the display glided.
Cause: `LyricsAnimator.animateLetters` keyed the emphasis swell/glow off the **integer** active-letter
index + a sawtooth percentage that resets 1→0 at every letter slice, so the bump hopped letter-to-letter.
Fix (in tree + installed 15:46:06): continuous letter position (`index + fraction`), per-letter phase
`u = letterPos − k`, falloff distance from the letter centre (`|u − 0.5|`) — bump now sweeps smoothly.
Gradient fill per letter was already value-continuous and is unchanged.
**User still must verify on a held word** (≥1 s words get letter-split; `letterDurationThresholdMs`).

### 2.6 Sing slider — narrower (visual, as corrected by user)
`SingAmountSlider` in `NowPlayingScreen.kt`: **50dp → 36dp wide** (height stays 110dp, corner radius
18dp = exact pill at 36dp wide), call-site offset 62dp → **48dp** so the gap to the cover stays ~12dp.
In tree, not built. (An audio-band change made under a misreading — 120–9k → 250–5k Hz — was fully
reverted; verified zero diff on `VocalAttenuationProcessor` at that point, before §2.8 landed.)

### 2.7 Volume scare — not Sing, track master + leveling off (NOTE FOR LATER)
User: previous song good volume, current one really quiet. Verified live: Sing amount was 0.0
(pass-through), volume leveling **off** (`volume_leveling=false` → `GainProcessor` pass-through),
Bluetooth `STREAM_MUSIC` at **15/15 max**, no audio-focus duck. Conclusion: quiet master, played as-is.
**Later idea (noted, not scheduled):** first-listen leveling — measure integrated RMS during the
existing prefetch decode (`AMCENC` pass) so even first plays start levelled, instead of the current
design (first listen flat → measured gain applies from next play, ≤2× boost, `GainProcessor`).

### 2.8 Sing vocal-range detector — IMPLEMENTED in tree, not built
User asked: can it detect what vocal range the song goes to, and narrow to that? Yes — done:
- `VocalAttenuationProcessor.feedDetector()`: one-pole LP bank at edges
  `[100, 200, 400, 800, 1600, 3200, 6400, 12000]` Hz on **mid and side**; per-band (7) squared
  energies over ~50 ms windows; centre-only energy `√mid − √side` per band (voice is centre-panned,
  same trick as the vocal orb in `BeatProcessor.feedBands`).
- Learning gate: only while singing — new companion flag `VocalAttenuationProcessor.sungNow`
  (`true`/`false` from timed-lyric sung spans, `null` = unusable timings → falls back to the
  voice-likelihood envelope ratio). `PlayerViewModel.pollProgress` publishes it next to the
  existing `overSungLine` computation. EMA profile α=0.03/window (~1.7 s).
- Retune (`maybeRetuneBand()`, ~every 1 s evaluated, ≥3 s between retunes, >25% hysteresis):
  active bands = profile > 30% of peak; HP/LP corners retuned via new `applyBand()` (filter state
  kept to avoid clicks) to cover the active range **plus one band of margin each side**, clamped
  HP 80–800 Hz / LP 2400–14000 Hz. Starts wide (120 Hz–9 kHz) per track; `onFlush` resets detector
  + wide band. Logs `[SING] vocal range ~…Hz-…Hz — Sing band narrowed` on each retune.
- Zero cost when Sing is off (detector only runs inside the active processing loop).
- Watch for: pumping/clicks at retune moments, detector learning centre-panned instruments when
  sung-span hints are absent (ratio gate is a heuristic), crossfade deck learning the outgoing
  song's hint (shared static, brief).

### 2.10 Bottom-right cluster buttons — RE-ADDED cleanly, in tree, not built
User reversed the earlier "leave it out": implement it back, more cleanly, with the lyrics behind
the buttons blurred a lot. (Supersedes `docs/nowplaying-bottomright-cluster-plan.md`.)
- **One pill container** at `BottomEnd` (end 48dp, bottom **112dp** — clears the
  `NextUpToast` zone at end 30/bottom 52): 70%-black scrim (`0xB3000000`) + 1dp hairline
  border + 6dp padding — reads as heavy frosted blur over the lyrics at zero GPU cost.
  Intentionally **not** a real backdrop blur: this MTK rasteriser streaks at far less.
- Buttons (44dp, transparent, focus-lighten + 1.08× scale, via new `NpClusterButton`):
  **Lyrics** (only when lyrics present → fullscreen), **Add** (`showAddTo`), **Info** (`showGetInfo`).
  Same state hoisting + `CLUSTER …` log lines as the experiment. Hamburger/`Panel` button kept.
- Explicit D-pad chain (geometric search eats Right-from-Next into the lyrics panel):
  Next → Lyrics/Add → Info → **⋯** (`moreFocus` requester added to the ⋯ button); Left walks back.
- Fades with chrome (`chromeAlpha`), mode-0 only.
- **Must test on device:** look of the scrim over moving lyrics, full focus-chain pass with the
  remote (incl. no-lyrics case and idle-wake parking on ▶/⏸), track-end moment vs NextUpToast.

## 3. PENDING — for Claude to implement/verify (planning done, code NOT done)

### 3A. Lyrics/Queue switcher buttons (NEW, user-specified 2026-12-11)
Apple Music style, from the user's inspo frame: **two buttons below the right panel**
(under the seek-bar line, bottom-right screen corner — in our layout that means bottom-right
of the whole NP screen, below/next to the cluster zone; final placement to eyeball):
- Left: **Lyrics** button (quote-bubble glyph `Glyph.LYRICS`); Right: **Queue** button
  (list glyph `Glyph.QUEUE` / `TransportIcon.Panel` art).
- **Active one is filled**: light-grey rounded-square tile with dark icon (inspo shows the
  lyrics button active like this); inactive is a plain white icon, no tile.
- Behaviour: toggles the existing right-panel state (`showQueue` in `NowPlayingScreen`,
  today flipped only by the Menu key + hint text "Lyrics • Menu = Queue"). Same shared
  frosted-scrim treatment as the cluster (§2.10) so it reads as one system; fades with chrome.
- Focus: needs an explicit neighbour in the chain (suggest: cluster Info ↓ or Next ↓ into the
  switcher row; Left/right between the two buttons; Up returns to cluster/panel). Decide on
  device — the chain Next → cluster → ⋯ must not strand focus.
- Keep the panel hint text consistent once the buttons exist (hint may become redundant).

### 3B. Motion artwork "still not filled" when it loads (user report, unfixed)
**Screenshot evidence (user capture 2026-12-11, "The Manifesto" — motion loop is a poppy-field
scene):** the loaded motion video renders as a smaller picture inset inside the cover with a
**black frame on all four sides** (~3–4% inset), instead of filling the square edge-to-edge.
Separately, at the **top-right corner the black plane pokes OUTSIDE the cover's rounded
corner** (small square tip past the radius). So two faults compound: (a) video/surface does
not fill the box, and (b) the scaled plane escapes the rounded outline at the corners.
Prime suspects, in order: (1) ExoPlayer sets the `SurfaceHolder` to a fixed size from the
video's native dimensions, overriding `fillMaxSize` measurement — surface stays smaller than
the Box (the `measuredSize` effect deliberately never `requestLayout`s/rebinds after first
frame, so a stale-sized buffer persists; `holder.setSizeFromLayout(true)` / fixing the holder
size to the measured view size on `surfaceChanged` is the likely repair);
(2) `SCALE_TO_FIT_WITH_CROPPING` has no visible effect under a fixed-size holder;
(3) constant `breatheScale = 1.02f` × velocity-lead (clamp can also dip scale to ~0.98×)
scales the outline with the view, so corners overshoot the Box's rounded clip.
In `MotionCover` (`NowPlayingScreen.kt` ~line 1408) + its call site (~line 502-508):
- Static cover: `AsyncImage` with `scaleX/Y = 1.02f` inside a Box-scale of
  `1f + 0.01f * coverGrow` — so the static image is effectively **1.02× at regular,
  ~1.03× at idle**.
- Motion plane: constant `breatheScale = 1.02f` × velocity-lead `lead` clamped **[0.96, 1.04]**
  — at idle (velocity → 0) it's 1.02× vs static's ~1.03×, so a static rim can show around the
  video: literally "not filled", worst at idle. During transitions `lead` can dip to 0.96 → 0.98×.
- Outline is `setRoundRect(0, 0, v.width, v.height - 1, radiusPx)` with `clipToOutline` —
  correct for the green chroma row, but the plane is a SurfaceFlinger layer **not clipped by
  the Compose Box**, so scale/corner mismatches show directly.
- `LaunchedEffect(measuredSize, ready)` deliberately does **not** rebind/`requestLayout`
  during the grow (pc: rebinding every frame caused visible lag). If the surface was created
  at stale/zero bounds, the holder buffer may stay sized to the old bounds — check
  `SurfaceHolder` resize behaviour on the **portrait motion variant** call path too.
- Video scaling is `VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING` (should fill, no bars) —
  verify it actually applies with `setVideoSurfaceView` + holder sizing on this box.
- **Fix directions to try:** force the holder to the view's measured size
  (`setSizeFromLayout(true)` or `setFixedSize(w, h)` in a holder callback on size settle),
  ensure the `AndroidView` SurfaceView gets `MATCH_PARENT` params, rebind once when `ready`
  first flips (already does) + on measured-size settle after grow ends; make motion scale
  track the static's effective scale exactly (`1.02f * (1f + 0.01f * idle)`) or drop plane
  overscan to 1.0 and let video cropping fill; clamp `lead` ≥ 1.0 at rest.
- **Test:** regular + idle, landscape video on square box, portrait variant, screensaver
  (`onTop=true`), track change while motion is loading. Screenshot compare static vs motion edges.

### 3C. Idle ↔ regular animation "still off" (user report, unfixed)
Two clocks are fighting in `NowPlayingScreen` (~lines 183-206, 375, 431, 454, 609-618, 712-721):
- `idle` (drives `chromeAlpha`): **240 ms wake / 1600 ms settle**, `FastOutSlowInEasing`.
  Chrome alpha **and the transport/progress height-collapse** (`layout{}` scaling height by
  `chromeAlpha`) ride this clock.
- `coverGrow`: **1000 ms symmetric** `CubicBezier(0.45,0,0.55,1)`, drives cover size lerp
  (`npCoverSz → npCoverIdleSz`), top-spacer weight lerp (4.1 → 1.8), and the cover Box scale.
- Desync by construction: waking, chrome snaps in over 240 ms while the cover is still
  travelling back for ~1 s; going idle, the cover lands at 1 s while chrome is still
  collapsing for 1.6 s — the block re-centres in two overlapping moves instead of one.
- **Fix direction:** one master transition clock for size + spacer + chrome alpha/height
  (retune durations so both directions use the same feel, e.g. ~350 ms wake / ~900 ms settle
  on the single float), or derive `coverGrow` from `idle` with a remap. `MotionCover`'s
  velocity-lead reads `coverGrow`'s derivative — keep that working under the unified clock.
- **Test:** screen-record several idle→wake and wake→idle cycles; check title/artist block
  doesn't jump, cover+motion stay registered frame-by-frame, focus parks on ▶/⏸ on wake.

### 3D. Proxy resurrection (blocks real tempo-lock, §2.3)
1. Start the server on this Mac: `cd server && bun run src/index.ts` (nothing is listening
   on `:3000` right now; old IP `192.168.1.236` is unreachable).
2. On the TV: DevMenu → PC server IP → `192.168.0.6` (runtime override; the build-time
   `proxyBaseUrl` in `android/local.properties` is stale — update it too for future builds).
3. Verify `curl http://192.168.0.13:8080/netlogs` shows `/api/audiofeatures/…` calls, then an
   `[AMIX] tempo lock: … src=api` line. Only then judge tempo-lock quality / ±% setting.

## 4. Files changed in tree (uncommitted)

| File | Change |
|---|---|
| `media/VocalAttenuationProcessor.kt` | §2.8 vocal-range detector + `applyBand()` retune |
| `ui/viewmodel/PlayerViewModel.kt` | §2.8 `sungNow` hint (+5 lines in `pollProgress`) |
| `ui/screens/NowPlayingScreen.kt` | §2.6 slider 36dp; §2.10 cluster + `NpClusterButton` + focus chain |
| `lyrics/spicy/animation/LyricsAnimator.kt` | §2.5 slow-word continuous letter position (**installed**) |

## 5. Decisions / preferences established (don't relitigate)
- Slider stays, **no −/+ buttons**; Sing toggle stays in ⋯, pill/slider on NP while Sing on.
- Cluster keeps the hamburger/`Panel` transport button (Google TV path untouched).
- No real GPU backdrop blur on this chip — scrim approximation is the house style.
- Tempo-lock only ever stretches the **incoming** track; ≤1% uses resample, else Sonic;
  glides back to 1× after the swap (`restoreAutoMixSpeed`).
- AutoMix "Dynamic" must never cut before the last quarter of the track (75% floor).

## 6. MUST-TEST CHECKLIST (user: "I still MUST test" — do not skip)

- [ ] Build tree as-is (expect possible first-build fixes in detector/cluster), install, dumpsys-verify fresh `lastUpdateTime`
- [ ] **Slow word:** held word (≥1 s) — letter swell/glow now glides instead of hopping (§2.5, already installed, verify visually)
- [ ] **Sing detector:** Sing on a vocal track; watch `:8080/logs` for `[SING] vocal range ~…` narrowing over ~10–30 s; no clicks/pumping at retunes; vocals still attenuate; intro (no singing) doesn't teach it the kick
- [ ] **Sing slider:** 36dp pill look next to cover; focus/edit (OK → arrows → OK) still works; % label fits at 100%
- [ ] **Cluster:** look over moving lyrics (70% scrim), all 3 buttons open the right dialogs (`CLUSTER …` in :8081 log), fade-out on idle
- [ ] **Cluster focus chain:** Next →(Right) Lyrics/Add → Info →(Right) ⋯; Left walks back; no-lyrics song (Lyrics button absent); idle-wake still parks on ▶/⏸; Up from cluster behaviour
- [ ] **Motion fill (§3B):** motion video edge-to-edge on the cover in regular AND idle, portrait variant, screensaver
- [ ] **Idle animation (§3C):** record transitions; single coherent move, no double-jump of the title block, motion/static stay registered
- [ ] **Lyrics/Queue switcher (§3A):** once built — active tile states, focus in/out, hint text
- [ ] **Tempo lock (§3D):** with proxy up, locked fades show `src=api`; try ±8% if locks stay rare
- [ ] **Volume:** quiet vs loud master with leveling off (known, §2.7); optionally A/B leveling on

## 7. Suggested order for Claude

1. Build + install current tree; fix any compile errors; run §6 tests that don't need new code.
2. §3D proxy (5 min, unblocks tempo judgement).
3. §3B motion fill (small, well-understood), §3C idle clock (small, one-file), each with device verification.
4. §3A Lyrics/Queue switcher (new UI, needs the focus-chain pass anyway).
5. Commit in small pieces (detector / cluster+slider / slow-word fix are separable);
   never `git add -A`.
