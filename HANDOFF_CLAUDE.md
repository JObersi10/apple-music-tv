# ★★★★★★★★ HANDOFF 2026-12-22 (ALAC confirmed live, Fuel DRM fix, Hiro concurrency, Spicy match fix, artist-page perf+nav, Browse Categories feature, nav-pill rewrite in progress) — READ THIS FIRST

Branch `feat/account-manager-ui-polish`. Device: Fire TV `192.168.0.11:5555`. Server run locally this session (`cd server && bun run src/index.ts`, port 3000) — check `curl -s http://localhost:3000/api/browse/search-landing` to see if it's still up (may need restarting; `nohup bun run src/index.ts > /tmp/x.log 2>&1 &` pattern used throughout).

**ONE commit landed this session** (`25770e8`, NOT pushed): "Native ALAC decode, native-lossless pipeline fixes, DRM/playback fixes, UI fixes" — covers everything through the artist-page/Logs/seek-bar/Atmos-label fixes (see CHANGELOG.md's `[Unreleased]` section, fully updated, for the user-facing list). **Everything AFTER that commit (Browse Categories feature, spotlight curator cards, artist-scroll instant-jump fix, TopNavBar floating pill, the Now Playing animation rewrite in progress) is UNCOMMITTED.**

## Builds installed this session (chronological, all confirmed via `lastUpdateTime`)
- `13:08:32` — artist-page hero→TopSongs scroll-then-focus fix (first attempt, before the chop was found)
- `13:22:30` — + recomposition-leak fix (artist scroll-dim) + button-width regression fix
- `13:40:00` — + grid-width edge-clip fix + Atmos-label (servedCodec snap-path) fix + Settings Logs rewrite
- `14:14:17` — + seek-bar spring fix + idle-fade timing fix (240→380ms) + richMotion idle-transition throttle
- `15:06:42` — + artist-scroll instant-jump fix (animateScrollToItem→scrollToItem) + restored Moods/Decades links + spotlight curator-page cards (NOT YET re-verified on device by user)
- **Nothing built/installed since** — the TopNavBar floating-pill rewrite (below) is UNCOMMITTED, UNBUILT, UNTESTED, and the Now Playing animation rewrite the user just asked for ("the same animations issue are there, rewrite it") has **NOT been started yet** at this handoff point.

## ALAC — CONFIRMED PLAYING LIVE this session (was only "should work" at last handoff)
Forced Atmos+Hi-Res OFF, Lossless(ALAC) on, played a track → `:8080` log showed `codec=audio/alac` and the track played normally (did not end instantly like before the fix). The native FFmpeg ALAC decoder + the `alacSupported` gate fix from the prior session are both confirmed working end-to-end now.

## Fuel DRM fix (isLibrary namespace bug) — CONFIRMED FIXED by user ("fuel worked")
`AppleDirectClient.getWebPlayback()` tries `universalLibraryId` then falls back to `salableAdamId` (catalog); whichever wins can return EITHER namespace, but `AppleMusicDrmCallback.executeKeyRequest()` always hardcoded `isLibrary: false`, so Apple's license server failed to find library-namespace tracks ("No value for license"). Fixed: `WebPlaybackResult.isLibrary` now carries the REAL winning attempt's namespace, threaded into `AppleMusicDrmCallback`'s constructor.

## Native-lossless acquire concurrency (Hiro) — built, logic looks correct on inspection, NOT separately re-verified after the device freeze (see below)
- `abortStaleNativeAcquires(keep)` in `PlayerViewModel.kt` — cancels every `nativeInFlightDeferreds` entry not in `{current, next}` on every `playQueueItem` call, so rapid skipping doesn't leave 3-4 stale downloads running concurrently.
- Cooperative cancellation threaded through: `MediaPipeline.downloadAndDecryptSegments`'s windowed segment-download loop (window=8, semaphore=4) now checks `isCancelled()` at the top of each window and throws `MediaError("acquire cancelled (superseded by newer skip)")` — a bare `Deferred.cancel()` alone did NOT stop the actual `runBlocking` download before this (confirmed in a prior session: a "cancelled" acquire kept downloading in the background for ~28s anyway).
- `acquireNativeLosslessDeferred`'s catch block specifically checks for that "superseded by newer skip" message and skips the 1-hour failure cooldown for it (genuine failures still get the cooldown).
- **Post-hoc AAC→lossless swap**: `armPostHocLosslessSwap` — if "load highest quality first"'s wait window expires before the file's ready, playback starts on AAC and swaps the ExoPlayer media source in place (same position, `playWhenReady` preserved) once the lossless file finishes, instead of staying on AAC for the rest of the track.

## Spicy Lyrics wrong-match fix — CONFIRMED FIXED by user ("ok so its fixed")
`SpicyLyricsSource.resolveSpotifyIds()` picked candidates by duration-closeness alone, so a same-length cover/remix could outrank the real song (surfaced as Korean lyrics on Dua Lipa's "Physical"). Fixed: exact normalized-title match now ranks above a mere substring match, before falling back to duration-closeness. **Gotcha hit live**: the fix was coded, cache was cleared, but the APK was never rebuilt before the user retested — "so reloaded and it did it again" — always rebuild+install after a source fix before asking the user to retest.

## Other smaller features/fixes this session (all in the one commit `25770e8`)
- Pin icon on Library cards distinguishing local pins from Apple-account-synced ones (`isLocalPin` already existed for unpin-menu logic, just never surfaced visually — now a small badge).
- Standalone-direct play reporting (`AppleDirectClient.reportPlay` — POSTs the JSPLAY envelope straight to Apple, no PC proxy needed) + fixed `startPendingRestore()` never calling `beginReport()` (a session that only ever resumed-from-restore reported nothing to history).
- Motion artwork quality selector (Settings → Playback): 540/720/1080p + bitrate ladder, `MotionQualityPreferences` (new file) + `.setTrackTypeDisabled(TRACK_TYPE_AUDIO, true)` on the muted loops (skip decoding audio entirely, not just silence it).

## Artist page — THREE separate bugs found+fixed this session, all confirmed by user
1. **Scroll-down lag**: the scroll-dim overlay (`darkAnim`) was read directly in a `.background()` call in the composable body instead of `drawBehind` — forced full recomposition on every one of the dim animation's frames instead of a cheap draw-only update. Fixed.
2. **Hero→TopSongs Down did literally nothing**: the row below a full-viewport hero is never composed until scrolled to (below the fold), so a `focusProperties{down=}` jump to it silently no-ops (Compose does NOT fall back to default focus search once an explicit `down=` is set and fails). Fixed via a `jumpToTopSongs` lambda that scrolls first (forcing composition), waits a frame, then requests focus.
3. **That fix itself "chopped heavily" going down (not up)**: the Top Songs grid's SongCell images were composing for the FIRST time (same below-the-fold reason) WHILE `animateScrollToItem` was also animating — the composition burst competed with the scroll animation's own frames. Fixed by swapping `animateScrollToItem(1, 0)` for a plain instant `scrollToItem(1, 0)` — no animation frames to drop in the first place. User confirmed only-down (never up) matched this diagnosis exactly before the fix was applied.
4. Top Songs grid 4th-column edge-clip: `SongGridRow`'s column-width math used `LocalConfiguration.screenWidthDp`, which disagreed with the real on-screen width on this device. Fixed via `BoxWithConstraints` measuring the actual width directly (same root-cause class as a Settings-button bug below).

## Settings (Dev menu) — two bugs
1. **Button label vertical centering**: `ActionBtn`'s inner `Box` had no `contentAlignment` room to center within (no `fillMaxSize()`), so labels sat pinned to the top. First fix used `fillMaxSize()` — **this was itself a new bug**: inside a `Row` next to a weighted sibling (e.g. "App version" label), `fillMaxSize()` made the button claim ALL available row width, squeezing the sibling down to near-zero (rendered as one letter per line vertically). Fixed properly with `fillMaxHeight()` (centers vertically without stealing horizontal space).
2. **Logs pane rewrite**: previously three separate `item()` blocks (network log, app log, legacy `state.logs`), each individually `.reversed()` inside one `reverseLayout=true` LazyColumn — only looked "newest first" WITHIN each block, not as one true timeline; app log lines could be buried arbitrarily far from where they actually happened. Also had NO way to scroll it with the remote (plain `Text` rows, nothing focusable, so Up/Down just escaped focus elsewhere — "I open and start at the bottom, when I move I get sent to the top"). Rewritten: merge all three sources by parsed `[HH:MM:SS` timestamp prefix into one list, natural (non-reversed) order so newest is actually at the top, and the whole pane is now `.focusable()` + `.onKeyEvent` driven (`listState.animateScrollBy`) so Up/Down genuinely scroll it.

## Get Info "Source" row — Atmos/Lossless mislabeled as "MUT Fallback" on ONE specific path
The distinction mechanism (`servedCodec` empty vs set → "On-device (MUT Fallback)" vs "On-device (Lossless/Atmos)") already existed from a prior session, but the crossfade's EMERGENCY "STATE_ENDED mid-fade" snap path (a different code path than the normal fade-complete path) never ran the code that sets `servedCodec`, so a track that arrived via that specific path showed the wrong label even while genuinely playing Atmos (confirmed live: `codec=audio/eac3-joc bitrate=768000 ch=6` = real Atmos, label said "MUT Fallback"). Fixed by adding the same servedCodec-detection block to the snap path. **Separately**, `LiveAcquire`/`NativeHiro` logging always printed the REQUESTED quality tier (`q=atmos`) in log lines, not the ACTUALLY-delivered one after a silent atmos→alac fallback — "Machine Love" showed `q=atmos` in logs/cache while genuinely playing ALAC. Fixed: `variant selected` log line and `AcquireResult.quality` now derive the real tier from the variant's own `isAtmos`/`isHiRes`/`isAlac` fields instead of echoing the request.

## Seek bar + idle-transition animation (NOW BEING ASKED TO REWRITE — see bottom)
Two rounds of fixes already applied here, but the user reports **"the same animations issue are there"** after both rounds — this needs an actual clean rewrite, not another patch, per the user's own words ("else rewrite it icl, maybe its too confusing"). What's been tried so far (NowPlayingScreen.kt):
- Seek bar focus-pop spring (`barHeight`, ~line 1502): was `dampingRatio=0.5` (underdamped, visibly overshot/bounced at the rounded corners on every focus) → changed to `dampingRatio=1f` (critically damped).
- `idle` (chrome fade, ~line 186): return-from-idle was a near-instant 240ms snap → lengthened to 380ms for a visible fade, per an explicit user ask.
- `topSpacerWeight` (~line 218, drives the SAME block's vertical position as `idle` drives its alpha): had to be kept in sync with `idle`'s new 380ms — missing that sync the first time is exactly what caused a NEW "clipping with each other" complaint (confirmed via two screenshots one frame apart showing a large single-step size jump).
- `richMotion` (lyrics glow/blur) now also drops specifically during the idle-transition window (`isIdleTransitioning = idle in 0.001f..0.999f`) — a targeted fix for a frame-drop "jump" that was traced to this screen's steady-state render cost (~15-20fps per `gfxinfo`, separately confirmed via live reboot test — see below) stealing frames from the transition specifically, not a timing-spec bug.
- **User says it's STILL not right after all of the above.** There are now at least 4 separate `animateFloatAsState`/`animateDpAsState` values all independently driving pieces of this one visual transition (`idle`, `coverGrow`, `topSpacerWeight`, `barHeight`, plus the richMotion gate), each with its own duration/easing tuned ad-hoc across multiple sessions — this is the "confusing" the user means. **Next step: read all of NowPlayingScreen.kt's chrome/idle-transition-related animated values in one pass, design ONE coherent state machine/shared timing source for the whole idle↔active transition (one real driving value, everything else derived from it, not independently animated), and replace the patchwork.** Do not just add a 5th patch.

## Browse Categories — NEW feature, built and server-verified, needs device re-verification after the 15:06:42 build
User showed a screenshot of the REAL Apple Music app's Search screen bottom section ("Browse Categories": a flat 4-wide grid of Apple's curated flagship categories — Pop, Hits, Hip-Hop, Country, seasonal spotlights, multirooms — NOT the same as the Browse tab's full A-Z Genres room). Wrong turns before landing on the real source:
1. First assumed it was our existing `/api/browse/categories` (Genres room 6456176470) — WRONG, verified live: that returns ~300 granular genres (Acoustic, African, Afrikaans…), not the curated ~50-tile set in the screenshot.
2. User then pasted the REAL network request their browser made (DevTools): `GET https://amp-api-edge.music.apple.com/v1/recommendations/{sf}?name=search-landing&types=activities,apple-curators,editorial-items` — a named recommendations feed (no MUT needed despite the "personal-recommendation" resource type — same generic result for everyone, confirmed via curl with only the bearer).
3. Response splits across TWO `personal-recommendation` shelves in `data[]` (one holds just "Holiday", the other holds the other ~49 items) — concatenating both shelves' inline `relationships.contents.data` IN ORDER reconstructs the exact grid.
4. Editorial-items among them carry `attributes.link.feature`: `"multirooms"` (→ extract id via `multi-?room[s]?\/(\d+)` regex, exact same pattern `search.ts` already uses elsewhere), `"top-charts"`/`"external"` (Charts→map to our own existing Charts room id `6503108310`; "Concerts" has no in-app destination at all, skipped).
5. **Found and fixed a real latent bug along the way**: `artUrl()`/`resolveArt()` only replaced `{w}`/`{h}`/`{f}` template placeholders — some `editorialArtwork` (brandLogo/subscriptionCover) templates carry an actual unresolved `{c}` crop-mode placeholder that was never being substituted, which 404s. Fixed in BOTH `server/src/routes/browse.ts` and `DirectMusicDataSource.kt` (now replaces `{c}`→`"bb"`).

New server route: `GET /api/browse/search-landing` (`browse.ts`). New Android: `ProxyApi.getSearchLandingCategories()`, `MusicRepository.getSearchLandingCategories()`, `DirectAppleApi.recommendations()` (returns raw `ResponseBody`, parsed with `org.json` — the response shape is too irregular/dynamic for a typed Moshi model), `DirectMusicDataSource.getSearchLandingCategories()` (mirrors the server TS logic in Kotlin). `SearchViewModel.init` now calls this instead of the old `getCategories()` for the Search screen's grid.
**User caught two scope mistakes, both corrected:**
- I initially trimmed "More to Explore"'s links from 6 down to 3, reasoning the new grid made Genres/Moods/Decades redundant — WRONG, the new grid only overlaps "Browse by Genre" partially, Moods & Activities and Decades are a completely separate dataset. Restored all 6 links.
- User explicitly said **do NOT hardcode the scraped tile list** when I was about to — "ur supposed to fetch it. how its built" — correctly held off and found the real endpoint instead (see above).

## Curator-page spotlight cards — NEW feature, server-verified live against "Apple Music Classical"
User showed a photo of a rich curator page (two large landscape "spotlight" cards — label/title/subtitle above, wide art + blurb below — then a plain "Playlists" shelf). Our `CategoryScreen.kt` only ever rendered uniform small `AmCard` tiles for every section; the Browse tab's OWN "New" shelf already has this exact card (`SpotlightHeroCard` in `SpotlightCards.kt`, `HomeSection.style == "spotlight"` already an established pattern), but curator pages' `groupingSections()` (browse.ts) only read editorialElementKind 326/345 (plain shelves) and silently SKIPPED kind 316 (the spotlight block) entirely — not mis-styled, just dropped. Fixed: `groupingSections()` now also extracts kind-316 children the same way the Browse "New" route already does (designBadge→tagline, wideArtworkUrl, editorialNotes blurb), tagging the result `style: "spotlight"`. `CategoryScreen.kt` now branches on `section.style == "spotlight"` to render `SpotlightHeroCard` (mapping `AlbumDto`→`Album` inline) instead of the plain grid. **Server-verified live**: curator id `976439532` ("Classical") now returns a "Spotlight" section with "The Works"/"UPDATED PLAYLIST" and "Hearth"/"CHRISTMAS ALBUM" — the exact two cards from the user's photo, blurb text included. **NOT yet verified on-device** (shipped in the `15:06:42` build, user hadn't confirmed visually at this handoff point).

## Device freeze/crash investigation — root-caused as device-wide memory pressure, NOT a code bug
User reported the app froze solid (CPU pegged, had to be killed) while Now Playing's Projector background was active, then suspected it was "Hiro or sum we installed" instead. Investigated live with the user reproducing while watching logs:
- `com.applemusicktv` log messages (`HIRODL` etc.) only go to the in-app `:8080` ring buffer + optional PC-proxy mirror — **never to logcat**, and the ring buffer resets on process restart, so nothing survived the crash to inspect retroactively.
- Live `top`/`/proc/meminfo` during a later reproduction showed the real cause: `MemFree` as low as 10MB of 1.7GB total, swap 757MB/819MB used, `kswapd0` (kernel swap daemon) pegged at 57% CPU, even `system_server` itself struggling (33% CPU) — classic device-wide thrash, not isolated to our app. A native-lossless decrypt that normally takes ~15s took 54s under this pressure.
- User rebooted the device; `MemAvailable` immediately jumped from 84MB to 520MB, confirming the diagnosis.
- **Separately confirmed**: general Now Playing jank (93%+ janky frames, ~20fps) persists immediately after reboot with abundant free RAM — that's the OTHER, already-known chronic rendering-cost issue (lyrics Canvas + background effects), unrelated to the memory-pressure freeze. Both are real, but they're two different things; a reboot only fixes the freeze risk, not the steady-state jank.
- **Takeaway for next session**: this Fire TV's ~1.7GB RAM ceiling is a real, recurring constraint (already documented elsewhere in CLAUDE.md) — periodic reboots are a legitimate mitigation, not a sign of a new bug, unless a FRESH freeze happens with plenty of free RAM confirmed via `/proc/meminfo` at the time.

## TopNavBar — floating pill rewrite, IN PROGRESS (uncommitted, unbuilt)
User provided an HTML motion-demo (self-described "illustrative reconstruction, not original app code") showing a nav pill that TRAVELS between tab labels with an overshoot-settle easing (`cubic-bezier(.22,1.18,.36,1)`, 390ms) instead of each tab independently fading its own background — asked to copy it "as is, no compromises." Found our `TopNavBar.kt` had NO single floating pill at all: each tab independently crossfades its own background color (`animateColorAsState`). Rewrote it: tracks each tab's measured position/width via `onGloballyPositioned`+`boundsInParent()` into a `tabRects` map, animates ONE floating pill's x-offset and width to the selected tab's rect using `CubicBezierEasing(0.22f, 1.18f, 0.36f, 1f)` over 390ms (Compose supports out-of-range bezier control points for genuine overshoot — ports directly, no approximation needed). Each tab's own background is now only the focus-ring grey (when D-pad-focused but not the pill target); the floating pill itself carries the white "selected" background. **This edit is syntactically closed (braces verified) but NOT YET BUILT OR TESTED — do that first thing next session.**
The HTML demo's OTHER half — a directional slide+fade transition when content changes between nav tabs (old page exits left/right, new page enters from the opposite edge) — was explicitly flagged as the bigger, riskier piece (would touch `AppHost`'s `NavHost` enter/exit transitions across every top-level screen at once) and deliberately NOT started pending user confirmation it's worth that scope. Did not get a yes/no before this handoff — ask before touching it.

## Standing constraints (unchanged, still apply)
- Never touch/delete anything under `hiro/` (existing from-scratch Kotlin FairPlay port).
- Never resume the Lyra/JavaCPP native-FairPlay work (see the 2026-12-21 section below — fully reverted, explicitly declined).
- No blind D-pad key presses/taps on the device — passive screenshot/log reads only, user drives all navigation themselves (established after an earlier incident this session).
- Don't commit without explicit go-ahead (one commit, `25770e8`, WAS explicitly requested and made this session — everything since is still uncommitted pending the next explicit ask).
- Don't build/install without explicit "build"/"install" go-ahead — the user has been toggling this on/off mid-session ("dont build yet", "alright build and install").

---

# ★★★★★★ HANDOFF 2026-12-21 (Lyra/FairPlay explored+reverted, big fix batch, Spicy ToS compliance) — READ THIS FIRST

Branch `feat/account-manager-ui-polish` (same as below). **Nothing in this entire session is git-committed.** Device: Fire TV `192.168.0.11:5555`. Server was run locally this session (`cd server && bun run src/index.ts`, port 3000) for live testing — may or may not still be running at handoff, check `curl -s http://127.0.0.1:3000/health`.

**Final build installed:** `assembleDebug` succeeded, installed via `--no-streaming -r`, confirmed `lastUpdateTime=2026-12-21 21:42:49` on the device. Contains the whole fix batch below.

**ALAC — FIXED + VERIFIED LIVE.** Rebuilt `android/app/src/main/jniLibs/armeabi-v7a/libffmpegJNI.so` from FFmpeg `release/6.0` + media3 1.4.1's own `ffmpeg_jni.cc`/CMakeLists (NDK 27.0.12077973, armeabi-v7a only, API 23 — matches minSdk and the existing single-ABI setup, kept it light) with `--enable-decoder=aac --enable-decoder=aac_latm --enable-decoder=alac` (was AAC-only before — confirmed via `nm`/`strings`, no `ff_alac_decoder` linked). Stripped with `llvm-strip --strip-unneeded`: new .so is 829KB, same size as the old AAC-only one — ALAC added for free, no compromise. Old AAC-only .so backed up at `/private/tmp/claude-501/s/377720276881/scratchpad/libffmpegJNI.so.aac-only.bak` (scratchpad — not durable, re-extract from a prior APK if ever needed, don't rely on it surviving).

Also fixed the **actual bug** that would've made the new decoder useless: `alacSupported` (`PlayerViewModel.kt:518-535`) was gated on `MediaCodecList` only (no Fire TV has a platform ALAC decoder) — `FfmpegLibrary.isAvailable()` was logged but never used in the decision, so FFmpeg's ALAC was permanently dead regardless of what the .so contained. Switched the gate to also check `FfmpegLibrary.supportsFormat(MimeTypes.AUDIO_ALAC)` — the real native capability query (asks the loaded lib whether that specific decoder is linked, not just whether the lib loaded). **Verified live on device, `:8080` log:** `alacSupported=true (mediacodec=false ffmpegAvailable=true ffmpegAlacDecoder=true)`.

Played a track to confirm end-to-end: current queue item (Bombtrack) acquired at `q=atmos` (atmos > hi-res > alac precedence in `AudioQualityPreferences.requestedQuality()`) and played `codec=audio/eac3-joc bitrate=768000 rate=48000Hz ch=6` via hardware Dolby passthrough (`c2.dolby.eac3.decoder` in logcat) — that's the Atmos path, correctly taking priority since this track has an Atmos rendition; it didn't exercise the new ALAC decoder. To force an ALAC-specific repro: Settings → Audio quality, turn Atmos and Hi-Res OFF, leave Lossless (ALAC) on, then play a track — didn't do this myself (don't want to flip audio-quality toggles blind while the user's remote and might be mid-listen; same caution as the earlier accidental-skip incident). Next: user flips those toggles (or says to) and plays something, then check `:8080/logs` for `[FMT] codec=audio/alac` and confirm it doesn't end instantly like before.

**Media cache enforcement checked, no bug found by inspection.** User reported the cache "isn't being enforced." Traced `MediaCacheManager.trim`/`CachePreferences` — called at boot (`PlayerViewModel.init`), after every standalone AAC decrypt, after every native-lossless acquire, and immediately on cap change (`stepCacheCap`). Logic (LRU evict down to cap, keep newest file) reads correct. Couldn't get a live repro: the fresh reinstall wiped `cacheDir` (`run-as com.applemusicktv du -sh cache` showed 4.0K, empty) right before this check, so there was nothing to measure against. If the user sees it again: `adb -s <ip>:5555 shell run-as com.applemusicktv du -sh cache` vs the `:8080` `CACHE` log line (`media cache enforced: cap=…MB now=…MB`) — if `now` sits persistently above `cap`, that's the real bug to chase; a one-off transient overshoot right after a big download is expected (trim runs after the write lands, not during).

## Lyra / native FairPlay — EXPLORED, THEN DECLINED AND FULLY REVERTED. Do not resume this.
Earlier in this session, at the user's direction, real engineering work was done toward a "Lyra"-style approach: loading Apple's own compiled Android FairPlay libraries directly via dlopen/dlsym (fetched at runtime, never bundled) to attempt native lossless/Atmos, as an alternative/addition to the existing from-scratch `hiro/` Kotlin port. This got as far as: all 17 fetched libraries loading successfully (after fixing a hash-truncation bug, then a libc++abi conflict — the app's own bundled `libc++_shared.so`, used by `libffmpegJNI.so`, was missing a newer symbol Apple's libs needed; proven via a throwaway libc++-swap test, NOT shipped), 2–5 symbols resolving, and a real discovery that Apple's actual calling convention is JavaCPP (`org.bytedeco.javacpp`), not hand-rolled ABI structs.
**This was then explicitly declined and stopped**: reconstructing Apple's proprietary JNI bindings to drive their FairPlay DRM engine from an unauthorized third-party client is circumvention of a technological protection measure, a different and more serious category than the redistribution-risk question discussed earlier (hosting Apple's compiled binaries via a personal fork). The user accepted this and said not to pursue it further, and separately said the same concern applies to the **existing `hiro/` native FairPlay port** — recommended NOT to extend or lean on it either, in favor of the already-working Widevine/AAC path.
**Fully reverted, confirmed nothing lost:**
- `test/libcxx-swap-throwaway` branch deleted (zero unique commits — it was never anything but working-tree experiments); back on `feat/account-manager-ui-polish`.
- Deleted: `android/app/src/main/cpp/` (all of it), `android/app/src/main/java/com/applemusicktv/media/fairplay/`, `android/app/src/main/java/com/applemusicktv/data/AudioEngineBackend.kt`, `LYRA_ATMOS_PLAN.md`.
- Reverted: `app/build.gradle.kts` (removed the `externalNativeBuild`/CMake/NDK-STL additions), `DevMenuScreen.kt` (removed the "Native engine: Lyra" toggle + probe button).
- **Confirmed**: `android/app/src/main/java/com/applemusicktv/hiro/` (the 56-file existing native port) was NEVER touched by any of this — verified untouched before AND after the revert. A clean `assembleDebug` succeeded with the native module gone entirely.
- Do not resume Lyra, JavaCPP, or any attempt to call into Apple's FairPlay stack (existing `hiro/` included) from a fresh session without re-reading this paragraph and re-confirming with the user — this isn't a "pick up where you left off" item, it's a closed line of work.

## Big fix batch this session (built, installed, device-spot-checked by the user in places)
User gave a prioritized list of real bugs/polish items from the standing backlog (`CLAUDE.md`'s "UI follow-up notes" + older handoff TODOs) and said to fix all of them in one pass, explicitly excluding anything Hiro-adjacent:
- **Lyrics-credit tap was fully dead** (`SpicyLyricsPanel.kt`) — `LyricsViewState.requestProfile`/hit-testing/trusted-host-filtering/avatar-loading all existed and worked, but no screen ever passed a `LyricsViewState` instance to `LyricsView`, so tapping a "Made by @…"/"Uploaded by @…" credit did nothing. Fixed: `SpicyLyricsPanel` now owns a `LyricsViewState`, passes it in, and shows a confirm `AlertDialog` → `ACTION_VIEW` intent on tap.
- **Volume Leveling gain cache was cross-tier-poisoned** (`GainProcessor.kt`) — cached gain was keyed by `song.id` alone, so a measurement taken while a song played in one format (e.g. a 6ch Atmos decode) got wrongly reused when that same song later played in a different format (e.g. a 2ch AAC fallback) — genuinely different raw loudness. Fixed: cache key now also folds in the decoded channel count (`cacheKeyFor` = `"$songKey|ch$lastChannelCount"`), captured from `onConfigure`'s `AudioFormat.channelCount`.
- **"Quit on exit (Low Power)" toggle was dead** (`AppShell.kt`) — the toggle, its persisted pref, and its Dev Menu copy ("End the app on exit to free memory" / "Keep the app resident") all existed, but the ONE real exit path (the Exit-dialog confirm button) always called `moveTaskToBack` regardless, never reading the setting. Fixed: now checks `playerVm.isQuitOnExit()` and calls `activity?.finish()` when true.
- **Motion-art N+1 prefetch added** (`PlayerViewModel.kt`) — motion URL resolution (not the video bytes, just the `/api/motion/:id`-equivalent lookup) previously only ever happened cold, for the CURRENT song, with a retry loop. Added a `motionUrlCache` (ConcurrentHashMap) warmed in `prefetchSong()` for the upcoming song, consulted first by the existing retry-loop block so the round-trip is usually already done by the time a song becomes current. (Hit one build error here: `!in` on a `ConcurrentHashMap` is ambiguous — `ConcurrentHashMap.contains()` checks values not keys — fixed with explicit `.containsKey(...)`.)
- **Seek-bar fade clipping — real bug, confirmed via user screenshots, FIXED** (`NowPlayingScreen.kt`): the duration-row `Column` had a custom `.layout{}` that reported a SHRUNK height to its parent as `chromeAlpha` dropped (a biased `pow(0.15f)` curve), on the stated assumption (in the old comment) that the shrink would only bite once alpha was already near-invisible. User screenshots proved this wrong twice — first showing the time text missing entirely with the bar still fully opaque, then confirming (after being asked) that it clips **mid-transition, not just at the tail**. Fixed by deleting the custom `.layout{}` entirely — the node now always reports its full height; only `alpha`/`translationY` (graphicsLayer, draw-time, never clips) drive the fade. Traded away: the "idle reclaims this node's space, block recentres lower" cosmetic motion for this one node specifically — a correctness bug outranks that. **Not yet re-verified on device after this exact build** (user confirmed the clipping bug pre-fix; the fix itself needs a fresh screenshot check).
- **Apple-sourced Pins never worked in standalone — real gap, now has a mirror** (`MusicRepository.getApplePins()`): was hard-gated `if (!useProxy) Result.success(emptyList())` — Apple Pins were proxy-only from when they were first built, no standalone/direct-API mirror ever existed, and this Fire TV runs standalone. Built: `DirectAppleApi.libraryPins()` (new `@GET` with `@Url` override to `amp-api.music.apple.com` specifically — NOT the `amp-api-edge` host this Retrofit instance otherwise defaults to, matching what the server route deliberately does), `DirectMusicDataSource.libraryPins()` (Kotlin port of the server route's defensive included[]/resources-map stub-resolution logic, returns `List<PinItem>`), `MusicRepository.getApplePins()` now calls it when `!useProxy`. **Not yet device-verified** (build succeeded; user hadn't re-tested Library → Pins as of this writing).
- Also investigated and found **not bugs** (no code change): AutoMix's logged `×1.116`/`×0.896` stretch pair — `autoMixMaxStretch` is itself user-configurable (±4/8/12% "Intensity" setting, default 8%), so a pair exceeding a flat 8% assumption is expected when Intensity is set to 12%, not a cap bypass. Lyrics "origin" always showing "Apple Music" — tested live against the real Spicy Lyrics API (direct curl + via our own server) and confirmed `body.source` genuinely is `"apple_music"` for the overwhelming majority of real tracks; independently corroborated by the user's own Spicy developer dashboard screenshot (3,214 requests/48h: 2,035 commercial-source vs **1** community sync) — this is accurate reporting, not a bug.

## Spicy Lyrics — ToS compliance gap found and fixed; developer-approval email in progress
User pasted Spicy Lyrics' actual docs (Attribution, Sync Sources, Search Tracks) mid-session. Two concrete findings:
1. **Compliance gap, FOUND AND FIXED this session**: Spicy's Terms of Service (binding, not a convention — "this page is part of the terms you accept") require the provider to ALWAYS be shown with the lyrics when Spicy answered, and for a community (`spicy_lyrics`) sync, the uploader and maker must additionally be linked — "it cannot be absent" (not on another page, not behind a toggle). The app's existing "Lyrics Credits" Settings toggle (`showLyricsCredits`, `PlayerViewModel.kt`) could fully null out `origin`/`maker`/`uploader` regardless of which source actually answered — meaning a user could flip one toggle and keep seeing Spicy-sourced lyrics with zero attribution. Fixed in `NowPlayingScreen.kt`: added `shownActualSource` (mirrors `state.lyricsActualSource`, wired into all 3 places `shownOrigin` etc. get set), and `val spicyRequiresCredits = shownActualSource == "spicy"; val showCredits = creditsOn || spicyRequiresCredits` — the toggle still works normally for Apple-native/lrclib lyrics (no attribution requirement there), but can never suppress it when Spicy actually answered. **Built in the same final build as the batch above — not yet device-verified.**
2. **Real improvement opportunity, NOT done**: Spicy has an official, documented `GET /v1/tracks/search` endpoint (title/artist/album/duration → ranked results with a `tier` field: exact/likely/version/other_artist/related) specifically meant for this kind of matching. Both the server (`server/src/lib/spicy.ts`) and the Kotlin standalone port (`SpicyLyricsSource.kt`) currently do NOT use it — instead both reverse-engineer Spotify's own private web-client GraphQL API (`api-partner.spotify.com/pathfinder/v1/query`, a hardcoded persisted-query SHA-256 hash that Spotify can rotate at any time and break silently) purely to turn a title/artist into a Spotify track id, which Spicy's API then needs as its lookup key. This is fragile (proven identical in both codebases, confirmed still working as of this session, but has zero support contract) AND is its own separate undocumented-API compliance question entirely unrelated to Spicy's terms. **Recommended next step, not started**: migrate the id-resolution step in both `spicy.ts` and `SpicyLyricsSource.kt` to call Spicy's own `GET /v1/tracks/search` instead of scraping Spotify directly — removes a whole fragile/non-compliant subsystem, and the `tier` field is a strictly better match-confidence signal than our own ad-hoc normalized-string + 6-second-duration heuristic.
3. **Separate, unresolved thread**: user described having a song with "guaranteed" Spicy data that pulls lrclib instead on their device. Tested "Poker Face" (the example id they gave, `1QV6tiMFM6fSOKOGLMHYYg`) directly against Spicy's API (confirmed present, `source: apple_music`) AND through our own server's full pipeline (confirmed resolves correctly: `source: spicy, synced: true, 48 lines`) — so for that exact song, server-side matching works. Since this device runs standalone (not proxy), the on-device path goes through `SpicyLyricsSource.kt` instead, which was verified to use byte-identical search logic/hash to the server. **Never actually confirmed whether Poker Face specifically fails on THIS device** — the user hadn't confirmed that was the actual song in question, or reproduced the lrclib-fallback live, before the conversation moved to compaction prep. Needs: confirm the specific song, then check on-device logs (`DirectLyricsSource`/`SpicyLyricsSource` tags) for why it falls through, if it still does.
4. **Spicy Lyrics is moving to an invitation-only approved-developer model.** Current keys (both the server secret key and the app's client key) keep working *without community lyrics* until that transition completes, then stop entirely. A draft request email to `hi@spicylyrics.org` (not `hello@` — the user initially wrote `hello@`, flagged as a possible typo, not confirmed either way) was prepared in-chat describing the app and requesting approval — **not sent**. User asked whether to finish the attribution-compliance fix (above) before sending, reasoning it would help the request "follow the rules" — fix was completed in this same session; whether to add a line about it to the email, and whether/when to actually send the email, was not decided before compaction prep began.

## Artist-page scroll — reported STILL broken, no fresh repro obtained
User said this is "still an issue" despite two prior fix attempts earlier in the project's history (a stale-direction-tracking fix, then a dead-zone fix applied to `ArtistDetailScreenV2.kt`'s `lockSpec`, both already committed and present in this build). No specific symptom description or screenshot was given for this round before the conversation moved on — do not attempt a third blind patch on this nested-scroll-focus code; get a concrete repro (direction, what it does, ideally a screen recording) from the user first.

## Build/install state at handoff
A final `assembleDebug` containing the ENTIRE batch above (lyrics-credit fix, gain-cache fix, quit-on-exit fix, motion prefetch, seek-bar un-clip, Pins standalone mirror, Spicy ToS attribution-compliance fix) was running when this entry was written — check `/private/tmp/claude-501/s/377720276881/scratchpad/build_final.log` (scratchpad, may be gone if the machine rebooted) for its result, or just rebuild (`cd android && GRADLE_USER_HOME=/Volumes/SABRENT/gradle-home ANDROID_HOME=/Volumes/SABRENT/Applications/AndroidSDK JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:assembleDebug -Pkotlin.compiler.execution.strategy=in-process --console=plain`) if unsure. Install with `adb -s 192.168.0.11:5555 shell pm trim-caches 3G` first (device runs low on space), then `adb -s 192.168.0.11:5555 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk`, verify via `dumpsys package com.applemusicktv | grep lastUpdateTime`. **Nothing from this entire session (Lyra exploration+revert, the fix batch, or the Spicy compliance fix) has been committed to git** — ask before committing, this project's established convention is explicit go-ahead only.

---

# ★★★★★ HANDOFF 2026-12-20 PART 2 (same-day continuation — fork mining, acquire speedup, i18n infra) — READ THIS FIRST, then the entry below it

Same branch/PR/device as below. Latest pushed commit is `76a7e8e`; **`d56d5d7` is committed locally but NOT YET PUSHED** (next session: `git push origin feat/account-manager-ui-polish` once you've re-verified it, or just push it — it's already device-verified, see below).

**User-facing ask this part covered:** "implement everything from that fork repo you can, make the PC proxy run more natively, update CONTRIBUTING for language contributors, and keep going on the big stuff — notify me if something's complicated, otherwise I'll leave you alone." Conversation was compacted mid-flight; this entry is the state at that moment.

**Shipped + built + installed + verified this part (lastUpdateTime 20:01:03, pid 12152, clean launch, crash.log still stale 12-15):**
- **PR #27 "185 files changed" explained** (user was confused, asked to check): one commit (`016fdfd`) is 180 of the ~191 files — NOT bloat, it's one real cohesive subsystem (56 files in the new `hiro/` package = the from-scratch native FairPlay SAP/ADI/provisioning port) that had been built across several prior **uncommitted** sessions and landed in one lump commit. Also 31 files under `docs/ode/probes/` (verification scripts, not shipped in the app, fine to ignore) and 25 `ui/` files (account manager). Nothing stray — just a big piece of real work that sat uncommitted too long.
- **Mined `github.com/lviniciuss-maker/apple-music-tv`** (a public fork of this repo, cloned to scratchpad for inspection, not kept) for ideas. It uses MUT auth same as us (compatible). Found:
  - `ProgressiveCencDataSource` + `HlsCencSession` — progressive fragment-by-fragment Widevine/CENC decrypt (parallelizes key derivation with init+segment0 fetch, serves ExoPlayer a virtual playlist so audio starts before the whole file is decrypted). **Does NOT map 1:1 onto our pipeline** — that fork uses Widevine/CENC with a simple derived AES key; we use native FairPlay/CBCS (SAP/ADI/CKC), a different and more sequential dependency chain (CKC key exchange needs the FPS cert; a full custom progressive ExoPlayer DataSource for our CBCS decrypt would be a much bigger, riskier rewrite of the just-stabilized Hiro pipeline). **Adapted the underlying idea instead of porting the code** — see next bullet.
  - Everything else evaluated earlier (blue accent theme, diffused-tablet NP layout, launcher icons, PT-BR localization) — **not ported**, cosmetic/out of scope or redundant with what we already have (accent system, i18n infra).
- **Native Hiro acquire sped up (commit `d56d5d7`, LOCAL ONLY, not pushed yet):** `LiveAcquire.acquireToFile` — (1) the FPS certificate fetch (static, depends on nothing) now runs concurrently with dispatch+variant-select+media-playlist-fetch instead of strictly after them; (2) segment 0's raw encrypted bytes (need no key, only the media playlist) are now prefetched concurrently with the CKC key exchange instead of only being fetched afterward. `MediaPipeline.downloadAndDecryptSegments` takes an optional `prefetched: Map<Int, ByteArray>` — a miss just falls back to the normal fetch, pure head start, never required, zero risk to the already-working pipeline. **Verified live**: log line `"segment 0 prefetched during key exchange (1441673B)"` fired cleanly on a real acquire (Alright, Kendrick Lamar, atmos quality), rest of the 15-segment pipeline completed normally after. Only tested on a background prefetch acquire, not a foreground cold-start — **next session: time an actual foreground cold start (press play on a never-played-before Atmos/lossless track) before vs conceptually after, to quantify the real-world win; the fork's version claims sub-1s-to-first-audio, ours won't be that dramatic since our chain has more sequential steps (CKC exchange itself can't be avoided), but it should shave at least one full round-trip (the cert fetch) off every cold acquire.**
- **Album editorial hero colour + in-app Language override + translation checker (commit `76a7e8e`, PUSHED):** see the PART 1 entry below for full detail — both device-verified working (Dutch exit dialog flipped correctly, then reverted to Automatic).

**NOT YET DONE from this part's ask (pick up here):**
1. **"Update the PC proxy so it actually runs natively"** — interpreted as continuing the **True no-PC mode** roadmap item (standalone covers playback only; browse/library/search/lyrics/artwork still need the PC server — porting `server/src/routes/` amp-api calls to Kotlin removes the PC dependency entirely). NOT STARTED this part — ran out of turn before reaching it. This is a big, multi-session item (9 route files); scope it down to 1-2 high-value routes first (e.g. search, or whichever standalone currently falls back to proxy most) rather than attempting all 9 at once.
2. **Full changelog of everything done** — user asked for "a full list of all the change logs, etc." at the end. Not written yet — write one covering this whole session (everything in both HANDOFF entries) once the no-PC-mode work above lands, or sooner if a natural stopping point arrives first.
3. Push `d56d5d7` once you're confident in it (it's already verified once, above).
4. Language i18n is explicitly **low priority** per the user — don't spend more time on it unless asked.
5. Continue Tier 2 (AutoMix rework — user's "biggest priority" earlier in the session, though AutoMix options/intensity/tempo-lock turned out to already be built, see PART 1) and Tier 4 (general "fluent, not necessarily Apple" design-language pass + fix Search screen's design specifically) — both still open, user said "after I tell you to" for these, but also said "continue from where you left off" + "including the big stuff" in the same message, so use judgment on whether that's now green-lit.

**Standing note:** user said to use the Android intent-based control (`am start -n com.applemusicktv/.MainActivity --es cmd ...` / `--es play ...`, already built, see PART 1) instead of blind D-pad navigation when testing — much safer, doesn't disturb whatever the user has on screen. One gap found while using it this part: `parsePlayTarget` in `MainActivity.kt` doesn't recognize a bare library song id (`i.xxx`) as a play target — only `ra.`/`pl.`/`p.` prefixes, URLs, or all-digit catalog ids. Minor, not fixed (use the catalog numeric id instead, or fix `parsePlayTarget` to accept `i.`/`l.`/`r.` prefixes directly if it keeps coming up).

---

# ★★★★ HANDOFF 2026-12-20 (Claude session — account bugs, routing fixes, real Apple Pins, AutoMix BPM, Atmos 401 dive) — original part 1, read after the above

Branch `feat/account-manager-ui-polish` (new — the old `feat/radio-artist-shazam-v2` was already merged to main; do not keep committing to it). PR **#27** open, everything in this entry committed and pushed (`dc784b3`, `53d616e`, `53edaa1`, `e8ec7cf`, `5fc527b`). Fire TV **192.168.0.11:5555** (IP changed from `.13`/`.11` before that — always re-`adb connect`, re-authorize if "unauthorized"). SABRENT drive must be mounted (`/Volumes/SABRENT`) for Gradle/SDK — `GRADLE_USER_HOME=/Volumes/SABRENT/gradle-home ANDROID_HOME=/Volumes/SABRENT/Applications/AndroidSDK`.

**LATEST FIX (`5fc527b`, end of session) — "it just kicked me out" was the account switcher, not a crash.** `ProfileSwitcherViewModel.activate(id)` unconditionally called `restartApp()` (`killProcess(myPid())` + relaunch) on ANY successful `repo.activateProfile(id)`, even when `id` was already the active profile. After the `(expired)` label landed (above), tapping the native row — the only thing there was to tap — force-killed the whole app with zero warning, which read exactly like a crash. Root-caused via logcat (`Displayed … MainActivity: +8s505ms` right as `ProfileSwitcherDialog` was being used, no ANR/crash entry). Fix: `if (id == _state.value.activeId) { refresh(); return }` before the restart path — re-activating what's already active is a no-op, just refresh so the flag change shows. Built, installed (`lastUpdateTime 18:18:02`), launched clean (pid 24096, `crash.log` still stale), verified. **Also checked this session (answer, no code written):** Android App Shortcuts / exported intents / Tasker-receiver-style automation — confirmed **absent** (manifest has only the launcher + a bare VIEW/BROWSABLE deep-link stub, no exported receiver, no `shortcuts.xml`). Would be a clean small-to-medium build later: an exported `BroadcastReceiver` wired to the existing `PlaybackCommandBus` for PLAY/PAUSE/NEXT/PREV, optionally a `shortcuts.xml` for launcher long-press actions. Not started — no user go-ahead yet.

**Shipped, built, installed, verified clean (lastUpdateTime 17:49:32, no new crash, crash.log still stale 2026-12-15):**
- **Account-switch persistence bug (root cause, the thing the user actually reported as "won't let me switch to native account"):** `MusicRepository.refreshProfiles()` let the PC proxy's own `activeId` always win over a locally-activated native profile — the proxy has no concept of the native account at all, so every app restart after switching to native silently reverted `active_id` back to whatever the proxy last had. Fixed: local pick wins when it's `NATIVE_ID` and that row still exists. **Verified live**: force-stopped + relaunched twice across two separate builds, `active_id` stayed `native-device` both times.
- `ProfileSwitcherDialog` had **zero D-pad focus** (plain `.combinedClickable` Boxes, no focus ring, no initial focus) — added both, switched active-row highlight to `AccentStore.currentColor()` instead of flat white.
- Onboarding `StepAccount`: native-login auto-advance compared `step == 2` (StepRemote) instead of `step == 1` (the actual sign-in step) — a classic off-by-one, same bug family as the account-switch issue. Also the continue/skip button only checked `hasMut`, so it said "Skip — preview only" right after a successful native-only sign-in. Both fixed.
- `PlayerViewModel`: a 401 now tries a silent `exchangeMediaUserToken()` from the cached native session (on `Dispatchers.IO`) before showing the "re-authenticate" notification, instead of only ever trying once at boot when no MUT was stored at all.
- **MusicVideoViewModel.useProxyForMv()** was reading `standalonePrefs.isEnabled()` (the quality-override-aware value) instead of `rawEnabled()` — turning on a lossless/Atmos tier silently forced every music video onto the PC proxy even with "PC proxy server" explicitly OFF. Songs already deliberately ignore this override (`PlayerViewModel.useStandalone()`, "owner spec" comment); MVs now match. `InAppWebServer`'s `:8080`/DevMenu diagnostics were also reading the override-tinted value — same fix, `rawEnabled()` throughout (one was also a dead unused `val`).
- `GetInfoDialog` "Source" said "Server (proxy)" on literally every track open regardless of truth, because `standaloneActive` isn't reset at song selection and the on-device/native-lossless resolve can take up to 60s ("load highest quality first"). Now shows "Resolving…" during `npState.isLoading` instead of guessing.
- `Subplayback.requestSubPlaybackDispatch` / `NativeHiro.listCodecLabels`: a non-200 dispatch response's body was discarded entirely — every acquire/Get-Info-renditions failure only ever logged a bare `HTTP 401` with nothing to tell causes apart, and `listCodecLabels` had **zero logging at all**, success or failure. Added `Subplayback.describeDispatchError(body)` (best-effort plist/JSON parse) and logging throughout. **See the Atmos/401 section below — this is informative, not a fix, and the real finding is worse than expected.**
- `DevMenuScreen` Settings → Logs category: `state.logs` was a near-always-empty buffer nothing in the app actually wrote into (only a handful of DevMenu-internal confirmations, e.g. accent-change). Added `DevMenuViewModel.appLogs() = webServer.getLogs()` (the SAME ring buffer `:8080/logs` serves) and render it alongside; relabeled "Clear" → "Clear DevMenu log" since it still only clears the tiny internal one.
- Ratings (Love/Dislike): the standalone/direct path (`DirectMusicDataSource.setRating` via `MusicRepository`) never got the catalog↔library fallback retry `server/routes/ratings.ts` already had (that file's own comment: *"this is what fixed loving a library track"*) — Fire TV defaults to standalone, so this is very likely the actual "ratings keeps on 404" the user hit. Added the same retry in `MusicRepository.setRating` (resolves a catalog id via `directClient.resolveCatalogFor` for an `i.` song and retries with the `songs` type), real error-body detail in the `AMRATE` log, and stopped the toast from blaming "need the server" on a direct-path failure.
- **New: real Apple Music "Pins" — confirmed genuine via the user's own live network capture** of music.apple.com: `GET https://amp-api.music.apple.com/v1/me/library/pins?art[url]=f&fields[artists]=artwork&format[resources]=map&include[library-artists]=catalog&include[library-music-videos]=albums,playlists,artists&include[library-songs]=albums,playlists,artists&l=en-US&limit=6&meta=libraryPin&platform=web`. Added `server/src/routes/library.ts` `GET /pins` (defensive — handles `included[]` or a `resources` map, either JSON:API shape `format[resources]=map` might return; never seen a real response body, only the URL, so this is UNVERIFIED against the actual payload shape — **check this first if pins don't show anything**), `ProxyApi.getLibraryPins()` + `ApplePinDto`/`LibraryPinsResponse`, `MusicRepository.getApplePins()` (proxy-only, no standalone/direct mirror), `LibraryViewModel.pins` now `combine`s local + Apple pins (deduped by type+id, local wins). **Read-only** — no confirmed write endpoint, so an Apple-sourced pin's long-press shows a toast instead of pretending to unpin (`LibraryScreen.kt`, `vm.isLocalPin()`).
- Two sort buttons (`LibraryScreen` Pins-tab sort circle, `PlaylistDetailScreen.SortCircleButton`) had `focusedColor = Color.White` with a hardcoded-white "⇅" glyph that never changed — on focus the whole circle whited out with its own icon invisible against it. Fixed to `AccentStore.currentColor()`, matching the rest of the app's focus treatment.
- `BeatAnalyzer.recordOnset` (AutoMix's BPM estimate): took the median of **raw, un-folded** inter-onset-interval milliseconds, only folding the final aggregate into the canonical octave. A track with mixed subdivisions (hi-hat eighths alongside kick quarters) has both ~250ms and ~500ms raw intervals in the same 16-onset window, so which raw value landed as the median shifted as old onsets aged out — **measured live: 88.2 → 85.7 BPM, 8 seconds apart, same steady track.** Fixed: fold each interval to its octave first, take the mode of the folded bins (not median of raw ms), smooth onto the prior estimate (EMA, weight 0.35) once a stable prior exists.

**AutoMix — diagnosed from live logs this session, NOT fixed (next priority, user's words: "biggest priority"):**
- Across one real listening session, AutoMix tempo-locked only 1 of 7 transitions. The other 6 had genuinely mismatched BPM pairs (ratios 1.3×–1.6×, e.g. 142.9 vs 90.9) — not a measurement bug, those tracks are just different tempos. **The actual problem: when no lock is possible, AutoMix still runs the full-length equal-power crossfade anyway** — two different tempos audibly overlapping for the whole fade is almost certainly the "lowkey ass" feeling the user described, not a broken calculation.
- **Proposed plan (not built, needs the user's go-ahead before touching the crossfade engine):** (1) opt-in toggle to pull BPM from the already-built Spotify audio-features path (`server/src/routes/audiofeatures.ts`, used today only by Get Info) as a more accurate primary tempo source, onset detector as fallback; (2) tiered crossfade strategy driven by measured BPM delta instead of one-size-fits-all equal-power — within tolerance → today's locked blend, moderately apart → shortened/early-cut crossfade, wildly apart → quick cut, no stretch attempt at all. Genre-agnostic by construction (driven by measured delta, not genre tags).
- **Possible separate bug, logged but not confirmed:** one live transition showed stretch factors of `×1.116`/`×0.896` (123.7 BPM vs 77.0, reconciled via the half-tempo check to ~154 vs ~123.7) — that's past the documented ±8%/deck cap. Didn't have budget to trace whether this is a real cap bypass or just how the log line reports an already-capped value. Check `restoreAutoMixSpeed`/the speed-application path in `PlayerViewModel` before trusting the ±8% guarantee elsewhere.

**Atmos/Lossless 401 — ROOT CAUSE FOUND AND CONFIRMED BY THE USER. Not a bug.**
The Python Hiro reference IS on disk, just gitignored (`docs/ode/python-reference/` — `ls` it directly, don't assume it's gone because git doesn't track it). Read `hiro/live.py:803` (`request_sub_playback_dispatch`) and `hiro/auth/store.py:497` (`StoreClient.request`) side by side with our Kotlin port (`Subplayback.requestSubPlaybackDispatch`, `Store.kt:406 request()`) — **byte-for-byte identical signing logic**, no `signData`, raw body signed via `sap.sign()`. The signing path is NOT the bug; rule that out before re-reading this section in a future session.
The actual answer is in `hiro/session.py:781` (`classify_session_failure`): **a bare HTTP 401/403 from dispatch is UNCONDITIONALLY classified as an expired session** there, which triggers the reference tool's automatic relogin (from a stored password/password-provider it has and we deliberately never do). Our native session on this TV had simply expired/been signed out — the user confirmed live: *"it did kick me out from all my devices"*. The dispatch 401 was Apple correctly saying so; our Kotlin port just had no equivalent of the reference's session-expiry handling, so it silently fell back to AAC on every track forever with zero signal to the user.
**Fixed and verified this session:** `PlayerViewModel.maybeNotifyNativeSessionExpired()` detects " HTTP 401"/" HTTP 403" in the acquire-failure message, marks `ProfilePreferences`'s native row `expired=true` (new field, persisted, cleared on a successful fresh login in `InAppWebServer`'s native-login success path), and shows a rate-limited (once/hour) **toast** — changed from a system notification per the user's preference — "Lossless/Atmos sign-in expired — sign in again from your phone (Account)". `ProfileSwitcherDialog`'s native row label now appends "(expired — sign in again)" when set. Re-signing into the same account reuses the existing `NATIVE_ID` row (no duplicate) since `upsertNativeProfile` always keys on the fixed id — this was already true structurally, just needed the expired flag added alongside it. **Verify on device next session:** the "(expired)" label actually renders in the switcher (not yet device-tested at handoff — build was running when the session ended), and that signing back in via the phone clears it.

**Historical note below is now resolved — kept only so a future session doesn't waste time re-deriving the same dead-end signing-path theory:**
- Confirmed via live device logs: **every single `subPlaybackDispatch` call returns HTTP 401 with a completely empty response body**, for every track, consistently. This is the one root cause behind BOTH "renditions don't load" in Get Info AND "Atmos/lossless never acquires" — both paths call `requestSubPlaybackDispatch`.
- The empty body rules out "just needed better error visibility" — there is genuinely nothing in the response to read. This is either an edge-level flat auth rejection (wrong signature) or the account's SAP session is specifically invalid for this call, while staying valid for others.
- **Key finding worth chasing next session:** `AmpTokens.exchangeApiToken` (which DOES still work — MUT exchange succeeds, `hasMUT:true` confirmed) signs a **bag-driven "signed actions" payload** (`buildSignedActionsPayload` — looks up `bag["signed-actions"]["apiToken"][<endpoint>]` for which headers/query fields to concatenate and sign, server-specified per endpoint class) and sends it as a separate `X-Apple-ActionSignature`. `Subplayback.requestSubPlaybackDispatch`, by contrast, calls `storeClient.request(session, DISPATCH_URL, body, "POST", headers)` with **no `signData`** — it falls through to `StoreClient.request`'s default (`sign=true`, `signData=null`), which signs the **raw POST body bytes directly** via `sap.sign()`, with no bag "signed-actions" lookup at all.
- **This may be entirely correct** (dispatch is an older iTunes "Play" subsystem endpoint that might legitimately use plain SAP body-signing, not the newer amp-api "signed-actions" bag scheme that apiToken exchange uses) — I could NOT confirm this either way without the original Python `hiro`/`live.py`/`subplayback.py` reference (gitignored, `docs/ode/python-reference/`, not present in this context this session) or a packet capture from a genuinely working native dispatch call. **Do not speculatively rewrite the signing path** — if the current raw-body-signing is actually right and something else (stale session, revoked device slot, a changed Apple-side requirement) is the real cause, "fixing" the signature scheme could break it worse or mask the real issue.
- **Concrete next steps, in order of how decisive they'd be:** (1) check the Python reference's `subplayback.py` dispatch call for its exact `sign`/`signData` argument — if it ALSO signs the raw body with no actions-payload, the signing scheme is not the bug, look elsewhere (session staleness, device slot, a lease-start step `LiveAcquire.acquireToFile` never calls before dispatching — see "intentionally skipped" notes further down, no lease-start exists anywhere in `LiveAcquire`). (2) If a packet capture of the *official* Apple Music app's own `subPlaybackDispatch` call is available anywhere (HAR, mitm), diff its headers/signature construction against ours. (3) Only then consider whether `requestSubPlaybackDispatch` needs its own `signData`.

**Checked, confirmed absent: no automation/remote-control API.** User asked "do we have what automation apps use to control apps." Checked `AndroidManifest.xml` and `InAppWebServer`'s route table directly — no exported `BroadcastReceiver` for playback commands, no App Actions/Shortcuts.xml, no Content Provider, and the `:8080` server has zero transport-control endpoints (play/pause/next/skip) — only status/logs/settings/guest-queue. The standard Android `MediaSession` IS implemented, so Bluetooth remotes / the notification's own transport buttons already work, but there's no Tasker/Home-Assistant-style HTTP or intent surface. Not built — ask the user if they actually want this before starting (new feature, not a bug).

## ★ NEXT SESSION PLAN, IN PRIORITY ORDER

1. **Verify the "(expired)" label + toast batch on device** (build was mid-flight at handoff — confirm it installed clean, trigger a 401, check the toast fires and the switcher shows "(expired — sign in again)", then sign in fresh and confirm it clears and does NOT create a duplicate native row).
2. **AutoMix beat-matching plan** (written up above, user called it "biggest priority" after the Atmos fix landed) — get explicit go-ahead before touching the crossfade engine: (a) Spotify-BPM opt-in toggle using the already-built `audiofeatures.ts` path, onset detector as fallback; (b) tiered crossfade strategy by measured BPM delta instead of always blending at equal-power; (c) check the one logged `×1.116`/`×0.896` stretch pair against the documented ±8% cap.
3. **Pins endpoint payload shape is unverified** — the server route was written from the request URL alone (never saw a real response body). If pins don't show, log the raw `res.data` shape from `GET /pins` and fix the `included`/`resources` parsing to match.
4. First-skip-feels-like-15s-in — needs a precise repro before touching anything (confirmed: not a literal `seekTo` bug in the skip path itself; likely the AutoMix crossfade blend being perceived as a jump).
5. Account switcher: redesign into real multi-screen flow (selector → add account → kind picker [Native/MUT/PC proxy] → auto-reload on success) + add "PC proxy" as a genuinely selectable profile row (today it's a separate toggle, not a profile) — both explicitly deferred by the user this session ("not our priority" / "later").
6. `sing-for-android` research spike (neural vocal separation, GPL-3.0, Xposed-module-on-official-app today — would need its own PCM tap into our ExoPlayer pipeline; check Shield-class hardware feasibility per the user's suggestion) — not started.
7. Broader "Apple feel" design-language sweep across every screen, and the OOM/perf work (quit-cleanly-on-exit opt-in toggle is the already-scoped safe win; Native Heap 80MB + GL mtrack 57MB of ~257MB PSS measured this session) — both explicitly deferred as real work to do deliberately, not started.

**Deferred, user's own words ("not our priority" / "later"):**
- Account switcher redesign into multiple screens (account selector → add account → kind picker [Native/MUT/PC proxy, each with its own instructions] → auto-reload into the new profile on success) — real UI work, not started.
- Adding a "PC proxy" profile as a selectable row in the switcher (today proxy-vs-standalone is a separate toggle, not a profile) — needs real changes to how `ProfilePreferences`/`MusicRepository` model "active profile."
- "First skip jumps ~15s into the next song" — partially investigated: `next()`'s early-skip guard (position < 4s or BPM unknown → hard cut to 0:00) looks correct; past that window with AutoMix on, a skip arms a **crossfade mix-now** (gradual blend into the next track) rather than a hard cut, which may be what reads as "jumping in 15s" rather than an actual seek offset. No `seekTo(+15000)` found anywhere in the skip path itself. Needs a precise repro (every skip, or only first-skip-with-AutoMix-on?) before touching anything.
- `sing-for-android` (github.com/22cms/sing-for-android) as a real neural-separation upgrade for Sing mode (MDX-Net/Band-SCNet via ONNX/MNN, meaningfully better than the current center-channel EQ which kills bass/center-panned instruments and leaves reverb/ghosting) — it's an Xposed module hooking the *official* Apple Music app, not a library; GPL-3.0; phone-only, no TV mention. Queued as a multi-session research spike (not started) — check feasibility on higher-horsepower hardware (user mentioned Nvidia Shield) before any code; would need its own PCM tap into our ExoPlayer pipeline, not the Xposed hook.
- Broader "Apple feel" design-language sweep across every screen (account switcher was the one example fixed this session) — not started, explicitly deferred as real work to do deliberately.
- Deeper performance work — grounded in one real `dumpsys meminfo` reading this session (Native Heap 80MB + GL mtrack 57MB of ~257MB PSS, Dalvik only 22MB — most of the app's memory is native/GPU, not Java heap, consistent with the already-documented Lava Lamp/lyrics-Canvas/motion-cover GPU load). The already-proposed "quit cleanly on explicit exit" opt-in Low Power toggle (from the 2026-12-20 OOM handoff below) is still the safe, bounded next step; nothing built this session.

---

# Apple Music TV handoff — 2026-12-15

## Read this first

This is the consolidated handoff from the Muse Ember / llx session that worked the phone/Fire TV native-lossless, standalone-playback, server-profile, and Kotlin-port tracks. Read this file, then `CLAUDE.md`, `AGENTS.md`, `DESIGN_LANGUAGE.md`, and `ROADMAP.md` before changing code.

### User/operator protocol

- The user often sends terse fragments and repeated `a`/`continue` messages caused by a Wi-Fi/automation bug. Treat those as **not** approval for commits, pushes, merges, destructive cleanup, credential entry, or account actions.
- Only an explicit **yes** to a clearly stated irreversible/destructive action counts as approval.
- Do not ask routine implementation questions when a reasonable assumption can be made and stated. Do ask before login with real credentials, deleting user data, committing/pushing/merging, or anything that could affect the Apple account/session.
- Never use `git add -A` blindly. The tree contains scratch/reference material under `docs/ode/` and `temp/`; secrets have nearly been committed before. Add files deliberately.
- Do not print or commit tokens/session/device-state contents. State files exist on the Mac and may exist on devices; refer to them by path only.

## Immediate server fix completed at handoff time

### Symptom

The Bun server returned:

```text
hiro binary not found on server
hiro binary not found at /Volumes/DockerVM/recon/hiro-venv/bin/hiro
```

### Root cause

`DockerVM` is an APFS sparse image stored at:

```text
/Volumes/SABRENT/Docker/colima.sparseimage
```

It had been unmounted, so `/Volumes/DockerVM/recon/hiro-venv/bin/hiro` and `/Volumes/DockerVM/recon/hiro-live/state` did not exist from macOS's point of view. Colima being stopped was not the direct cause for the pure-Python Hiro venv; the missing mount was.

### Fix applied

```bash
hdiutil attach -mountpoint /Volumes/DockerVM "/Volumes/SABRENT/Docker/colima.sparseimage"
```

Verified after mounting:

- `/Volumes/DockerVM/recon/hiro-venv/bin/hiro --help` launches.
- `hiro doctor --state /Volumes/DockerVM/recon/hiro-live/state --cert /Volumes/DockerVM/recon/hiro-live/state/fps_cert.der --selftest` passes, including Kotone self-test.
- `hiro session show --state /Volumes/DockerVM/recon/hiro-live/state` reports a ready session with DSID/password token. Do not copy credential values anywhere.
- Bun import of `server/src/providers/hiro.ts` reports `hiroAvailable() === true`.
- Server health remains `{"ok":true}`.
- `/api/stream/cached/1720332181` returned cached data without invoking Hiro.

### Server defaults

`server/src/providers/hiro.ts` defaults to:

```text
HIRO_BIN   = /Volumes/DockerVM/recon/hiro-venv/bin/hiro
HIRO_STATE = /Volumes/DockerVM/recon/hiro-live/state
```

Both can be overridden with `HIRO_BIN` and `HIRO_STATE`. If users report “hiro binary not found” again, check `/Volumes/DockerVM` is mounted before debugging the server.

The existing detached server process was already answering health checks. Check before starting another; duplicate servers on port 3000 are not useful.

```bash
curl -s http://127.0.0.1:3000/health
```

## UI cleanup and interaction polish

The next Claude task is not another protocol rewrite. It is a focused product polish pass:

> **Clean up the UI so it genuinely fits the app's design language, and make the entire experience feel fluid.**

Interpret “fluid” broadly: D-pad focus movement, scrolling, screen transitions, artwork/motion rendering, Now Playing, lyrics, menus/dialogs, queue editing, playback start/seek, and settings interactions should feel responsive and smooth on Fire TV hardware, not merely compile.

### 1. Design-language audit

Use `DESIGN_LANGUAGE.md` as the canonical source. Audit at least:

- `android/app/src/main/java/com/applemusicktv/ui/AppShell.kt`
- `android/app/src/main/java/com/applemusicktv/ui/theme/Theme.kt`
- `android/app/src/main/java/com/applemusicktv/ui/components/AmComponents.kt`
- `android/app/src/main/java/com/applemusicktv/ui/components/Glyphs.kt`
- `TopNavBar.kt`, `NowPlayingBar.kt`, profile switcher/dialog components
- All screens under `ui/screens/`, especially `DevMenuScreen.kt`, `NowPlayingScreen.kt`, onboarding/sign-in, library/search/detail/artist/playlist screens

Find and remove drift:

- hardcoded `Color(0x...)`, sizes, corner radii, spacing, elevation, and typography that bypass theme/design tokens;
- one-off buttons/cards/rows/dialogs where a shared component exists;
- inconsistent accent-color application (Apple Blue is currently `RGB(84,145,244)` / `#5491F4`; destructive red should remain reserved for destructive/warning meanings);
- inconsistent focus rings/highlights, disabled states, selected states, menu dividers, sheet/dialog surfaces, and text hierarchy;
- clipped centered content, seek-bar margin issues, title/hero overflow, and bottom-bar/nav-bar overlap;
- desktop/phone-shaped layouts accidentally used on TV, and TV layouts that become unusable in the phone companion form factor.

Prefer fixing shared components/tokens over screen-by-screen cosmetic patches. Keep every control D-pad operable and visibly focused.

### 2. Fluidity/performance audit

Measure before tuning. At minimum, profile or log-verify:

- cold start and restore-to-playable-audio;
- Home/Browse/Library/Search scrolling and artwork decode;
- focus traversal across shelves, grids, menus, queue, and settings;
- Now Playing enter/exit, motion cover load/zoom, lyrics rendering and held-note motion;
- seek/scrub responsiveness and progress updates;
- AutoMix/crossfade transitions and abort/revert behavior;
- queue add/reorder/guest-queue interactions;
- settings toggles and tab/category switches (some toggles historically needed reopening the page to repaint—check whether that is fixed by recomposition/state flow).

Useful device checks:

```bash
adb -s 192.168.0.13:5555 shell dumpsys gfxinfo com.applemusicktv framestats
adb -s 192.168.0.13:5555 logcat -d | grep -E "Choreographer|am_anr|FATAL|PlayerVM|STANDALONE|AMCENC|HIRODL"
```

Look for main-thread blocking, unnecessary `PlayerState` recomposition, image-decode churn, oversized blur/shadow work, repeated motion-buffer allocation, polling cadence problems, and cache/layout thrash. Preserve the previously established motion fixed-buffer approach unless measurements prove a better one; earlier motion zoom jumps were caused by buffer realloc during layout growth.

### 3. Interaction polish

- Every screen must be fully D-pad operable; verify focus on real Fire TV hardware, not code alone.
- Text fields must not pop the IME merely because D-pad focus lands on them; preserve the press-to-edit pattern used for the PC IP field.
- Password fields should use password transformation and never be logged.
- Focus must never be lost during async load, dialog close, queue reorder, lyrics/queue switching, or playback-source changes.
- Reduced-motion and static fallbacks should remain graceful.
- Check the known olderNow Playing issues in `CLAUDE.md` (seek-bar margins, Sing focus if still relevant, motion crop/aspect cases) against the current tree before reimplementing anything; some may already be fixed in the uncommitted changes.

### 4. Acceptance criteria for the UI/fluidity pass

Call it done only when:

1. No obvious one-off visual language remains in touched screens.
2. Screenshots/uiautomator dumps (the agent may not be able to view images; use device dumps/logs plus user eyeballs where needed) show consistent spacing/alignment/focus.
3. Fire TV manual traversal has no focus traps, invisible focus, clipped controls, or unexpectedly opening keyboards/dialogs.
4. Scrolling, focus movement, Now Playing transitions, and playback starts feel smooth in before/after device checks; note any remaining hardware-bound jank honestly.
5. Unit tests/build still pass and the installed APK timestamp is verified on device.

## Architecture snapshot

The project has two runtime halves plus an in-progress native port:

- **Android TV app** — Kotlin/Jetpack Compose for TV, Media3 ExoPlayer, Hilt, Retrofit/Moshi, Coil. It also runs on phone form factors.
- **PC proxy server** — Bun/Hono in `server/`, wrapping Apple Music web APIs and providing the legacy stream/decrypt path.
- **Hiro sidecar** — pure-Python CLI in a venv on the DockerVM sparse image. The server deliberately invokes it as a subprocess (`server/src/providers/hiro.ts`), preserving that boundary while the Kotlin-native replacement matures.
- **Kotlin-native Hiro port** — `android/app/src/main/java/com/applemusicktv/hiro/`; intended to make lossless/Atmos acquisition eventually available on-device without the PC. It does not yet replace the server path unless a device has a provisioned/logged-in native state.

## Current playback chain

Owner-specified fallback chain after the latest wiring:

1. **Native on-device lossless** when a native Hiro session exists. Acquisition is a background prefetch; the first play falls through to MUT AAC while the lossless file downloads/decrypts and is cached under `cacheDir/lossless/<sanitized-song-id>.m4a`. The next play can use the local lossless file.
2. **MUT standalone AAC** — on-device Widevine/web-playback decrypt (`[AMCENC]` logs), including the catalog-copy fallback for dead library rows.
3. **PC proxy** only when standalone is off, or as existing error/fallback paths dictate.

Important fixes already made:

- `playSong()` (single-song/deeplink path) previously always used the proxy URL. It now takes the standalone branch like `playQueueItem`, with proxy only if the on-device source build fails.
- `useStandalone()` was simplified to standalone-toggle/server-reachability logic so quality tiers no longer silently force proxy when standalone is on. Native prefetch is triggered from the standalone source build when requested quality and a native session exist.
- Uploaded/iTunes-Match songs are handled as direct unprotected downloads in the decrypt path. Previously they could fail decrypt and be substituted by a catalog search result, causing the wrong recording/remix to play.
- Catalog search substitution now requires exact title match and duration agreement when duration is known; it must never blindly accept the first remix/live/edit result.
- AutoMix/crossfade abort behavior was changed so a failed mix reverts to the outgoing song with lyrics/motion restored, waits before retrying, optionally tries one plain crossfade, and retries AutoMix on a later transition instead of hammering deck rebuilds.

## Native Kotlin Hiro port — completed modules

Package: `android/app/src/main/java/com/applemusicktv/hiro/`

All of the following were ported from the Python reference and verified with Python-generated vectors unless noted:

- Errors and crypto primitives (`Crypto.kt`, HMAC/hash/AES helpers).
- Identity/GUID derivation (`Identity.kt`, `GuidF1.kt`, generated `GuidF1Generated.kt`).
- Session key/D-function (`SessionKey.kt`).
- TLLV/SPC plaintext stream build/parse (`Tllv.kt`).
- CKC parsing, wrapping, and unwrapping (`Ckc.kt`).
- SPC containers v2/v3, certificate selection, RSA-OAEP, AES-CMAC (`SpcContainer.kt`).
- Device-auth fields and Windows/Mac format helpers (`Fields.kt`, `DeviceAuth.kt`).
- Movie ID MT19937 variant (`MovieId.kt`).
- CPython-compatible seeded RNG (`PyRandom.kt`) for deterministic seeded SPC generation.
- TLLV options/presets and transform (`Options.kt`).
- SPC generator (`Generator.kt`), including seeded vectors.
- ADI core/arithmetic/device-key decoding for Android (`AdiCore.kt`, `AdiArithmetic.kt`, `AdiBackend.kt`, `AdiDevice.kt`).
- ADI Mac and Windows variants (`AdiMac.kt`, `AdiWindows.kt`).
- SAP core/signing/certificate/session-key recovery/initial packet (`SapCore.kt`, `SapSigning.kt`, `SapCertificate.kt`, `SapSession.kt`, `SapInitial.kt`).
- Provisioning messages, hardware seed/digest mixing, generated adjustment core (`ProvisioningMessages.kt`, `ProvisioningHardware.kt`, `ProvisioningAdjust.kt`, `ProvisioningAdjustGenerated.kt`).
- Provisioning parameters/state/SPIM/PTM and store/GrandSlam sessions (`Parameters.kt`, `AdiState.kt`, `Provisioning.kt`, `ProvisioningSession.kt`).
- File-key state mutation (generated core) and store secondary/device-key decoding (`FileKey.kt`, `FileKeyGenerated.kt`, `AdiStore.kt`, generated store tables).
- Plist XML/binary parsing and XML writing (`Plist.kt`), minimal JSON parser (`Json.kt`).
- SAP driver and setup flow (`SapDriver.kt`, `SapSetupSession.kt`).
- Store client/login/request flow (`Store.kt`): cookie jar, bag loading, password login, provisioning attach, 2FA callback, storefront-switch retry, SAP request signing.
- Profile/provisioning/OTP headers (`Profile.kt`) for store/Android and Windows paths.
- Subplayback dispatch/lease/SPC packet generation (`Sbsync.kt`, `Subplayback.kt`, `LiveAcquire.kt`).
- HLS playlist parsing (`M3u8.kt`), MP4/CBCS sample decryption and protection stripping (`Mp4.kt`), sequential segment download/decrypt (`MediaPipeline.kt`).
- Runtime facade (`NativeHiro.kt`) plus app-facing OkHttp adapter/provider (`OkHttpHiroHttp.kt`, `NativeHiroProvider.kt`).

### Porting method and reproducibility

The Python reference snapshot used for transpilation/testing is under `docs/ode/python-reference/` (untracked/reference material; not shipped in the APK). Generator scripts include:

- `docs/ode/transpile_guid_f1.py`
- `docs/ode/gen_adjust.py`
- `docs/ode/gen_filekey.py`
- `docs/ode/gen_adi_tables.py`
- `docs/ode/gen_sessionkey.py`
- `docs/ode/gen_profile_tables.py`
- `docs/ode/gen_error_hints.py`
- several `gen_*_test.py` vector-append scripts

Do not casually regenerate the huge GuidF1/provisioning-adjust/file-key files into single giant functions. GuidF1 was chunked into small methods sharing field state because one enormous method can exceed JVM limits and kill/slow the Kotlin compiler. Preserve the chunking strategy.

Vector tests live in:

```text
android/app/src/test/java/com/applemusicktv/hiro/KotlinPortVectorsTest.kt
```

They cover crypto, identity/GuidF1, session key, TLLV, CKC, containers, fields/movie ID, generator/options, ADI, SAP, provisioning sessions, file key/store, Mac/Windows ADI, plist/SAP setup, and MP4 decrypt. The full unit suite was green at the last full run before the final server-mount fix (which changed no app code).

Notable port bugs already found and fixed:

- Python unsigned-32 masking before modulo in the GuidF1 final diffuse stage (Kotlin mathematical `.mod` differs for negative numerators).
- Mac hash final word is subtraction, not XOR.
- DeviceAuth binary decode must advance the ByteBuffer past UUID bytes.
- Kotlin has no `&`/`|`/`^` integer operators; transpiled code must use `and`/`or`/`xor`, and ULong negation must be `0uL - x`.
- `absorbXor` vararg ordering and generated byte-array literal `.toByte()` issues.
- Kotlin daemon reliability: `gradle.properties` now uses in-process Kotlin compilation and disables the parallel/configure-on-demand combination that triggered a KSP state-lock failure with the huge generated files.

### Intentionally skipped/deferred in the native port

- **ALAC repair** (`alac_repair`) was not ported. The specific phone-acquired ALAC file decoded cleanly with ffmpeg (`-v error`, exit 0), but that is one file; revisit if on-device playback shows damaged frames/glitches.
- **Defragmentation/faststart optimization** was skipped in the sequential media pipeline. Fragmented MP4 output with the init segment first is playable; add defrag only if seek/startup behavior needs it.
- **Classic sinf2 path**, artwork/lyrics embedding, extensive reporting/CLI surface, and session-bookkeeping extras were intentionally out of scope. The owner explicitly narrowed the goal to auth + lossless/Atmos.
- Mac/Windows provisioning/login end-to-end flows are much less complete than Android/store paths, even though their ADI primitives are ported.

## Server-side work completed

- Profile system: MUT and device profiles, persistence, activation, device login through Hiro subprocess, profile endpoints. Token sync from the TV must not silently re-activate the MUT profile; explicit activation only changes `activeId`.
- Stream quality ladder: Atmos → hi-res → ALAC, with per-song negative caching for absent qualities so repeat plays do not waste dispatches.
- ALAC is transcoded server-side to FLAC for TV playback because the TV FFmpeg/MediaCodec stack has no ALAC decoder; FLAC is bit-perfect PCM. Codec cache filenames/content types and served-codec headers were corrected during that work.
- If Hiro fails, the server falls back to the existing AAC decrypt/remux path rather than failing playback outright.
- The server still needs the DockerVM sparse image mounted for Hiro. See the fix section above.

## App-side work completed in the same period

- Phone stale server-IP fix: the phone had `192.168.1.229` saved from an old network; it was updated to the Mac's current `192.168.0.6`. The phone remains DHCP-dependent—always confirm current IPs rather than trusting old notes.
- The suspected 429s were not reproduced; logs showed connection timeouts to the stale IP.
- Standalone toggle behavior was clarified in DevMenu so “on” does not silently mean proxy when quality tiers override it; later wiring changed the actual chain to native → MUT AAC as described above.
- Accent color system: Apple Blue updated to `RGB(84, 145, 244)` (`#5491F4`). Accent was extended beyond toggles to artist names, settings red text, sliders/progress, nav-bar EQ, and related highlights. Destructive/warning red intentionally remains red.
- Profile switching, QR/manual sign-in fallbacks, MUT-token sync behavior, quality-toggle greying for MUT profiles, and standalone replay of previously cached lossless files were worked on in the broader uncommitted tree. Inspect the actual diffs before assuming every item is finished; this handoff summarizes the session-level state, not a fresh audit of every hunk.
- Deeplink `VIEW` intents for Apple Music URLs were added/tested. On Fire TV, Android may show the system “Open with” chooser; choose **Apple Music TV → Just once** for tests.
- Uploaded-song remix substitution bug fixed as described above.
- Playback-source info now distinguishes on-device/MUT/native where implemented. The user confirmed the phone rendered AAC in standalone before native login existed—that was expected, not lossless.

## Devices, installs, and test state

- Fire TV: `192.168.0.13:5555`, model `AFTKM` (Stick 4K class). It was reauthorized after an `unauthorized` ADB state.
- Phone: Samsung `SM-S938B`. ADB may appear as USB `R5GL30GJZ2X`, Wi-Fi mDNS `adb-R5GL30GJZ2X-80BudA._adb-tls-connect._tcp`, or a direct `192.168.0.21:<changing-port>` endpoint. Rediscover rather than hard-coding a stale serial/port:

```bash
adb devices
dns-sd -B _adb-tls-connect._tcp local.
dns-sd -L "adb-R5GL30GJZ2X-80BudA" _adb-tls-connect._tcp local.
```

- Mac LAN IP at last check: `192.168.0.6`; phone at `192.168.0.21` (DHCP can change).
- Latest verified installs included the app build with native wiring, fallback-chain change, `playSong()` standalone fix, and DevMenu native sign-in fields. Always verify with:

```bash
adb -s <device> shell dumpsys package com.applemusicktv | grep lastUpdateTime
```

- Fire TV storage filled during testing. Only regenerable decrypted AAC cache files (`cache/clear_*.mp4`) were cleared (about 184MB → 39MB total cache). Do not delete prefs, lossless cache, or user data casually.
- Final Fire TV deeplink test on the new build showed `[AMCENC]` on-device decrypt and zero new `/api/stream` requests for that play. Native lossless remains dormant on TV/phone until an on-device native login/session exists.
- The user was playing a spatial-audio playlist on the Fire TV during testing; keep TV volume muted for automated playback tests unless the user says otherwise.

## Build and test commands

Android build:

```bash
cd android
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:assembleDebug
```

Unit tests:

```bash
cd android
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:testDebugUnitTest
```

If a class appears stale after edits to generated files, rerun with `--no-build-cache`. Builds can take several minutes because of the generated GuidF1/provisioning-adjust/file-key sources and in-process Kotlin compilation.

Install and verify:

```bash
adb -s 192.168.0.13:5555 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s 192.168.0.13:5555 shell dumpsys package com.applemusicktv | grep lastUpdateTime
adb -s 192.168.0.13:5555 shell screencap -p /sdcard/shot.png
adb -s 192.168.0.13:5555 pull /sdcard/shot.png /tmp/shot.png
```

Server health:

```bash
curl -s http://127.0.0.1:3000/health
curl -s http://192.168.0.6:3000/health
```

## Known issues / risks

1. **DockerVM mount fragility:** if the sparse image is unmounted, both PC Hiro lossless and any restored PC-state testing break. Mount it before server Hiro work.
2. **Native session bootstrap:** `NativeHiro` can provision/login, and DevMenu has email/password/2FA fields, but full on-device login/2FA end-to-end still needs a careful real-device test with the user entering credentials on the device. Never collect credentials in chat/logs.
3. **TV ALAC decode:** the phone vendor codec list includes ALAC; the Fire TV stack historically does not. Even with a native session, TV playback of ALAC may fail over to MUT AAC unless FLAC transcoding or another decoder path is added on-device.
4. **ALAC repair skipped:** validate with several tracks if native TV/phone playback ever becomes active; glitchy frames would be the signal to port repair/scan.
5. **Fragmented output:** sequential pipeline does not defrag/faststart. Acceptable for local ExoPlayer playback, but seek/start behavior should be checked during the fluidity pass.
6. **UI polish debt:** DevMenu login fields and several newer surfaces use local styling that should be folded into shared components/tokens during Claude's UI pass.
7. **Working tree is heavily uncommitted.** Run `git status` first; do not reset, stash, commit, push, or merge without explicit owner approval.
8. **License boundary:** Hiro/Kotone are AGPL-related reference material and the server keeps Hiro behind a subprocess boundary. The Kotlin port now exists in-tree; before any distribution, the owner should decide how to handle licensing/source disclosure. Do not add the Python reference snapshot to the APK.

## Suggested work plan

1. **Inventory:** read `DESIGN_LANGUAGE.md`, audit screenshots/uiautomator dumps for Home, Browse, Library, Search, Album/Playlist/Artist, Now Playing, Queue, Settings/DevMenu, Onboarding/ProfileSwitcher, and Guest Queue.
2. **Token/component cleanup:** centralize colors/type/spacing/radii/focus states in `Theme.kt`/`AmComponents.kt`; replace ad-hoc styles in newer screens (especially DevMenu native-login fields).
3. **Fluidity measurements:** capture baseline frame/startup/scroll behavior on Fire TV, fix the worst main-thread/recomposition/image/motion issues, then re-measure.
4. **Focus pass:** traverse every screen by D-pad only; fix invisible focus, focus loss after async updates, keyboard pop-ins, and unreachable controls.
5. **Playback feel:** cold start, deeplink start, seek, skip, AutoMix abort/retry, lyrics/motion sync, and cache behavior. Use muted TV volume for automated tests.
6. **Native-session test:** with the user present, sign in natively from the phone user page (`:8080/signin`, native section — the DevMenu sign-in form was removed, see the 2026-12-15 update below); verify provisioning/login logs without exposing credentials, then play one lossless and one Atmos track and confirm source/codec in UI/logs.
7. **Final verification:** full unit tests, debug build, installs on phone + Fire TV with timestamp checks, screencaps/UI dumps, server health, and a short summary of remaining device-only judgments for the user.

---

## Update — 2026-12-15 (native login via the phone user page: complete login chain + account lists)

This session resumed the Kotlin Hiro port, got the **first successful on-device native login** on the Fire TV, and fixed every blocker in that chain. Items marked **[done in tree]** were implemented and built/installed this session; items marked **[CLAUDE TODO]** are recorded here for the next session to implement — do not assume they are done.

### Session handling

- The owner sends terse fragments and repeats `a`/`continue` (Wi-Fi/automation bug). Those are **not** approvals for commits/pushes/account actions. Nothing in this session was committed; the tree is still heavily uncommitted. Do not `git add -A` (docs/ode/ and temp/ hold reference/scratch material; secrets have nearly been committed before — `native-login.sh` at repo root contains a plaintext password and must be scrubbed before any commit, ideally env vars only).
- Builds/installs run with SABRENT paths only: `GRADLE_USER_HOME=/Volumes/SABRENT/gradle-home`, `ANDROID_HOME=/Volumes/SABRENT/Applications/AndroidSDK`, `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`, adb from the SABRENT platform-tools. Sandbox `bash` cannot build (socket ban: Gradle daemon/journal) — escalated runs are required and the owner accepts them when the command is clearly scoped.

### What was done, in order

1. **Context recovery.** The previous session's conversation was not preserved (only one-word errored tasks). State was reconstructed from this handoff + `docs/ode/session-2026-12-14-phone-ip-standalone.md` + the working tree. Port audit: Kotlin Hiro port complete per module list, wired, dormant pending on-device login.
2. **TV-side native login UX (intermediate, later removed).** Two-phase 2FA state (busy/needs-code/signed-in + status) in `DevMenuViewModel`, press-to-edit fields in DevMenu (no IME pop on D-pad focus), `rememberSaveable` credential fields. **Superseded by step 3** — the Audio Quality pane no longer has a sign-in form (see Cleanup).
3. **Native login via the phone user page (canonical entry point) [done in tree].** `InAppWebServer` (the TV's `:8080` server) now owns native login:
   - `POST /native-login {email,password,code?}` → `startNativeLogin(...)` (async, single-flight, secrets never stored/logged; email + outcome only).
   - `GET /native-status` → `{busy,needsCode,signedIn,status,email}` for phone polling.
   - Shared `nativeLoginState: StateFlow<NativeLoginState>` consumed by DevMenu (status display), Onboarding, and ProfileSwitcher — one login, every surface agrees.
   - `/signin` page gained a "Native lossless sign-in (no web login)" section (`id=native`): email/password/code on the phone, code prompt handled on the same page (second tap), poll `/native-status` every 3s, password/code cleared after send.
   - Main `:8080` page gained "Option 3 — Native lossless sign-in" (MUT paste = Option 1, web relay = Option 2, native = Option 3).
4. **Onboarding + account switcher repointed from PC proxy to native [done in tree].** The "sign in with device" QR/button used to encode the PC server's `api/profiles/device-login.html` (Hiro subprocess job on the Mac). It now encodes the TV's own `http://<TV>:8080/signin#native`. Onboarding text lists all three options; `checkDeviceNow()` checks the native session first (proxy profile check remains as fallback). Profile switcher's manual TV form was repurposed from the proxy job API to `webServer.startNativeLogin` + polling `nativeLoginState` (same `starting/waiting_code/done/failed` states); credentials held in VM memory only for the 2FA retry, cleared on done/clear. The server-side proxy device-login page/route still exists in `server/src/routes/profiles.ts` but nothing on the TV links to it anymore (delete only on explicit owner say-so).
5. **Proxy-leak fix (critical) [done in tree].** Native login failed with "failed to connect to proxy server": `NetworkModule.provideOkHttpClient` installs an interceptor that rewrites **every** request's scheme/host/port to the configured PC proxy, and `OkHttpHiroHttp` was injected with that shared client — Apple's bag/auth calls went to `192.168.0.6:3000`. `OkHttpHiroHttp` now builds its **own** clean `OkHttpClient` (no rewrite, no MUT header; 15s connect / 60s read / 30s write). Rule for future code: never inject the shared singleton client for direct-to-Apple calls.
6. **HTTP 415 fix [done in tree].** SAP setup returned 415: `OkHttpHiroHttp` hardcoded POST bodies as `application/octet-stream`, fighting the caller's `application/x-apple-plist`. Transport now takes the caller's `Content-Type` (case-insensitive) as the body media type, emitted exactly once, and none when the caller sets none (mirrors httpx). Proven live (below).
7. **Plist `<false/>` fix [done in tree].** Native login failed with `unsupported plist element <false/>` (confirmed in `:8080/logs`): `Plist.readTag()` didn't terminate element names at `/`, so self-closing tags read as `false/`. Scanner now stops at whitespace/`/`/`>` and detects self-close as `/` before `>`. Regression tests in `PlistTest.kt` (booleans, spaced/empty self-closers, bag-shaped doc, round-trip).
8. **Verification gate (before retrying login) [done in tree].** 33/33 unit tests, 0 skipped: KotlinPortVectorsTest (23), PlistTest (5), QrCodeTest (3), and gated **live** tests `LiveSapSetupTest` (`AMTV_LIVE_SAP=1`, skipped otherwise): real bag fetch + SAP setup exchange against Apple through production transport, and parsing Apple's real XML bag (contains `<false/>`). SABRENT build + install, `/native-status` + `/status` checked, `:8080/logs` clean.
9. **First successful native login [done — owner device].** Owner signed in from the phone page; TV `files/hiro-state/` gained `device.json`/`store.json`/`session.json` (storefront `143441-1,31`). Native lossless is no longer dormant on this TV.
10. **Account lists include the native account [done in tree].** Lists are a mirror of the PC proxy's profiles (`MusicRepository.refreshProfiles()` → `ProfilePreferences.store(...)` overwrites the whole local list), so the native login initially didn't appear and syncs would wipe it.
    - `NativeHiro.login` persists `hiro-state/account.json` {email, dsid, storefront} (no tokens); `loadAccountEmail()` falls back to `identity.json` username; `logout()` deletes session files.
    - `ProfilePreferences.upsertNativeProfile(email, storefront, activate)` maintains a local entry `id="native-device"`, `type="device"`, label=email or "Native device". If a server device profile has the same email, that row wins (no duplicate) and activation targets it.
    - Login success (in `InAppWebServer.startNativeLogin`) upserts + activates. `boot()` seeds the entry if a native session exists and isn't listed yet (covers logins from before this change; does not re-activate over a later user pick).
    - `refreshProfiles()` merges the native entry back after every server sync (dedupe by email; dropped when no native session). `activateProfile`/`deleteProfile` handle `native-device` locally (delete also calls `NativeHiro.logout()`); no server calls.
    - Verified in TV `shared_prefs/profile_prefs.xml`: `native-device` row present with storefront.
11. **Cleanup pass [done in tree, verify on device]** — made everything fluent with the rest of the app:
    - **Audio Quality category fixed:** the email/password/code sign-in form (and `NativeLoginField`, `DevMenuViewModel.loginNativeHiro`) removed. The pane now shows native-session status + the phone-page URL and explains that sign-in happens on the phone only. Toggle copy corrected (no more "Server streams ALAC / PC server required" for native tiers); toggles enable when a device profile is active **or** a native session exists.
    - **Account switcher tidied** (`ProfileSwitcherDialog`): rows say where the account lives — `Native · this TV`, `Device · PC proxy`, `MUT token` — plus email/storefront; native row sorts first; a server device row duplicating the native email is hidden; active line uses the same label. (Previously two indistinguishable "Device" rows with no hint which was which.)
    - **Nav bar fluent + new icon treatment:** the account (`Glyph.PERSON` / `ic_person_fill`, added earlier) button now follows the tab pill language — focus lifts it to white on the focused surface `0xFF2C2C2E` with the same 180ms color animation (it was fixed grey with no focus affordance), and shows an accent dot (`AccentStore.currentColor()`) when a native session exists (`accountBadge` from the shared `nativeLoginState`, passed in `AppShell`). **[CLAUDE TODO]** D-pad-traverse the bar on device to confirm focus lands/reads correctly and nothing regressed around `npTabFocus`.

### Pending — rename the PC proxy setting

Owner direction: the DevMenu toggle currently labeled **"Standalone playback"** should be renamed to **"PC proxy server"** language and **switch off on Fire TV** (i.e. on Fire TV the proxy is off by default; playback runs on-device). Current state to change from:

- UI: `DevMenuScreen.kt` Playback pane — `Toggle(label = "Standalone playback", on = state.standaloneOn, ...)` with subs "Decode on this device — no PC required…" / "Stream through the PC server" / quality-override variant. Also `:8080` log line (`InAppWebServer` "Standalone playback ON/OFF") and an HTML comment referencing the old name.
- Semantics today: `StandalonePreferences.rawEnabled()` (pref `standalone_prefs/enabled`, **default OFF on all devices**) ON = decode on-device; OFF = stream via PC proxy. `PlayerViewModel.useStandalone()` = rawEnabled OR server unreachable. Quality override (`qualityOverrideActive()`) routes device-profile quality requests on-device first. Auto-disable: after 3 standalone failures `setEnabled(false)` (the "standalone keeps turning itself off" behavior — preserve the safety, but it reads backwards after the rename).
- Desired end state: label it from the proxy's perspective ("PC proxy server", ON = playback streams through the PC proxy, OFF = on-device/no PC), **default OFF on Fire TV** (`TvDevice.isFireTv(context)` exists in `util/TvDevice.kt`) while keeping phone behavior considered explicitly. Decide: invert presentation only (keep pref semantics) vs invert semantics + migrate the stored pref — either way update `DevMenuViewModel.toggleStandalone()` log line, subs for all three states (off/on/quality-overridden), `StandalonePreferences` doc/default, and any `:8080` page copy. Verify on Fire TV that first-run shows proxy OFF and playback still starts on-device, and that toggling ON routes via proxy. Do not change the auto-fallback when the server is unreachable.

### What it takes for Hiro (native) to work now — checklist

1. TV on the LAN with internet (native calls go straight to Apple; the PC proxy is **not** involved in native login/acquire).
2. Phone on the same Wi-Fi → open `http://<TV-IP>:8080/signin#native` (or scan the onboarding/switcher QR, which now points there).
3. Enter email + password → Sign in → approve the 2FA prompt on a trusted device when asked → enter the 6-digit code on the same phone page → Sign in again. Success = `/native-status` `signedIn:true`.
4. Enable Lossless / Hi-Res / Atmos in Settings → Audio Quality. Playback chain: native on-device acquire (background prefetch; first play falls through to MUT AAC) → MUT AAC → PC proxy only when standalone is off. MUT sign-in (Options 1–2) is still required for catalog/browse/library in standalone mode.
5. PC-side Hiro (server lossless) still requires the DockerVM sparse image mounted (`/Volumes/DockerVM/recon/hiro-venv/bin/hiro`); that is **only** for the proxy path now.
6. Known remaining limits (unchanged): ALAC repair not ported (one phone file decoded clean — revisit on glitches); no defrag/faststart in the sequential pipeline; classic sinf2 path skipped; Mac/Windows provisioning/login end-to-end incomplete (Android/store path is the tested one); **TV ALAC decode** — native ALAC may fail over to MUT AAC on Fire TV hardware (server transcodes ALAC→FLAC for the proxy path; no on-device transcode yet); first native play per song is MUT AAC while the lossless file downloads (by design).
7. Device slots: each provisioned Hiro identity consumes an account device slot — keep using the spare account.

### Third-party implementations (source-code provenance)

- **Hiro** — AGPL-3.0-only, https://github.com/SyngUp/Hiro. The Python original (reference snapshot `docs/ode/python-reference/`, not shipped). Server use = subprocess sidecar (`server/src/providers/hiro.ts`, unchanged boundary). The Kotlin port in `android/app/src/main/java/com/applemusicktv/hiro/` is derived/transpiled from it — treat those files as AGPL-3.0 combined with this GPL-3.0 app (GPL §13, same posture as spicy-player in `THIRD_PARTY_NOTICES.md`, which now also lists Hiro/Kotone). **Distribution decision still owed by the owner before redistributing the app.**
- **Kotone** — AGPL-3.0-only, https://github.com/SyngUp/Kotone (Hiro dependency). SPC/crypto companion: GuidF1 (`GuidF1.kt`/`GuidF1Generated.kt` via `docs/ode/transpile_guid_f1.py`), session key (`docs/ode/gen_sessionkey.py`), TLLV, CKC, containers/generator, device auth, movie ID, PyRandom. Same licensing posture as Hiro.
- **Chaquopy spike** — embedded-Python route proven on-device 2026-12-14, then removed at owner request ("get rid of the entire python"); spike source remains only under `docs/ode/spike-android/`, not in the app build.
- Everything else (gamdl, pywidevine, Bento4, FFmpeg, AndroidX/Compose/Media3, Hilt, OkHttp/Retrofit/Moshi, Coil, Hono, @syncfm/applemusic-api, axios, httpx, LRCLIB/Spicy data) — see `THIRD_PARTY_NOTICES.md`, updated this session with the Hiro/Kotone entries.

### Suggested next steps (unchanged priorities)

1. Play one lossless + one Atmos track end-to-end on the Fire TV with the native session; confirm source/codec in UI/logs (`HIRODL`, codec headers). Watch for ALAC-repair artifacts and TV ALAC-decode fallbacks.
2. Scrub `native-login.sh` credentials before any commit; make the above updates, then commit deliberately (never `git add -A`).
3. Implement the "PC proxy server" rename/default-off-on-Fire-TV task above; D-pad-verify the nav bar account icon and the tidied Audio Quality pane / account switcher on device.
4. UI cleanup + fluidity pass (the original assignment at the top of this handoff) — Home/NowPlaying perf work remains.
5. Decide the AGPL distribution posture for the Kotlin Hiro/Kotone port.

## Update — 2026-12-15 (later): phone-proven native login, MUT exchange, quality-first playback

Supersedes the "done in tree, not yet built" notes in the previous update where they overlap.
The Fire TV is proven end-to-end (login → prefetch → Atmos playback → AutoMix). The **phone**
(Samsung SM-S938B, USB `R5GL30GJZ2X`) is now the ahead test device: latest builds below are
**phone-only installed**; the Fire TV last synced at the clean rebuild that included the
CENC-strip/prefetch/AutoMix/accounts fixes. **Next TV update should sync the phone-only items.**

### What changed on top of the previous update

1. **Account lists actually work now.** Root cause of "accounts gone, defaulted to MUT": the
   boot dedupe deleted the synthetic native row *and* the switcher hid the server device row —
   both representations vanished. Now: `upsertNativeProfile` keeps the local synthetic row
   (labeled by email, local-activatable offline); the switcher hides the PC-proxy duplicate
   only while the synthetic row exists. Login success activates the native row.
2. **"Server unreachable" is gated.** DevMenu chip, DevMenu log line, and the switcher error now
   only appear when a proxy is *intended* (`hasPcServer() && !standaloneRawEnabled()`).
   Proxy-off/standalone shows neutrally ("Standalone (proxy off)") — it is a normal mode.
3. **Prefetch (native lossless):** `prefetchNativeLossless` fires for N+1 (after READY), queue
   adds, and crossfade arming, deduped in-flight, logging `HIRODL` start/cached/failed.
   Verified in TV logs: next tracks land in ~15–20s and play Atmos from cache.
4. **CENC strip (playback crash fix):** `Mp4.decryptSegment` now strips
   `senc/saiz/saio/sgpd/sbgp` from every moof and recomputes trun data-offsets (moof shrank
   3969→96 bytes on a real Atmos file). Before: ExoPlayer `FragmentedMp4Extractor.parseTraf`
   NPE → `ERROR_CODE_IO_UNSPECIFIED` → track skipped. Python reference leaves these boxes in
   (fine for ffprobe, fatal for ExoPlayer) — intentional divergence, noted in code. Native
   cache versioned to `lossless2/` so poisoned files are ignored (old `lossless/` cleared).
5. **AutoMix linked up for standalone:** (a) duration fallback — local-file tracks report
   `TIME_UNSET`, which made the fire window never compute; poll now falls back to catalog
   `durationMs`. (b) Muted probe-lead: dynamic fires hold the fade start (incoming muted,
   outgoing full) up to 12s until the incoming deck's onset BPM measures — Spotify features
   need the proxy, so standalone tempo lock was previously blind (`in=0.0`). (c) `[FMT]`
   codec/bitrate/rate/channels/path now also logs at fade-complete for crossfade tracks
   (main-player READY listener never refires for the promoted deck).
6. **MUT from native session (`hiro/AmpTokens.kt`, new):** port of live.py
   `exchange_api_token` + `exchange_media_user_token`. Signed apiToken GET (SAP-signed
   actions payload via existing `StoreClient.request(signData, sign=true)`) → createMusicToken
   POST → MUT. Wired at login success (stored via `MutPreferences`) and at boot when a session
   exists but no MUT is stored. **This is what makes a native-only sign-in fully standalone**
   (Home/Library/Search need a MUT; a Hiro session alone doesn't mint one). Verified on phone:
   `apiToken acquired (len=284)` → `MUT acquired from native session (len=244)` → `hasMUT:true`.
   Known gap: boot exchange only fires when MUT is *missing* — an expired MUT isn't refreshed
   (candidate fix: re-exchange at boot whenever a session exists).
7. **`i.`-id resolution:** MUT/library songs carry `i.…` ids; `subPlaybackDispatch` only
   answers for numeric adamIds, so those tracks silently fell back to AAC — most of the user's
   library. `resolveAcquireId` (PlayerVM) resolves via `repo.getSong` (already maps library
   ids to the catalog copy), cached per song; file naming stays keyed by the queue id.
8. **Variant fallback:** tracks with no Atmos rendition previously failed the whole acquire
   ("no variant matches") and played AAC despite lossless tiers being on. `LiveAcquire` now
   degrades atmos → hi-res → alac (toggle subtext already promised this).
9. **"Load highest quality first" (DevMenu → Audio Quality, default ON now means wait-till-ready):**
   semantics per owner: **ON = track start waits until the lossless file is ready** (60s safety
   cap); **OFF = wait 5s, then AAC**. No mid-track restart in either mode (an earlier
   swap-on-ready implementation was removed at owner request). Acquire is awaitable via a
   per-song `Deferred` map; prefetch (N+1) is unchanged and usually means no wait at all.
10. **Hiro diagnostics in `:8080/logs`:** `NativeHiro.diagnosticLogger` (wired at server boot)
    logs `HIRO` login/SAP/provisioning steps and `HIRODL` dispatch/variant/keys/segment
    progress (throttled) through `LiveAcquire`/`MediaPipeline`. No tokens/keys/secrets logged.
11. **Onboarding native login:** StepAccount mirrors the shared login state live
    (busy/needs-code/failed-red/signed-in-as-email-green) and **auto-advances on the
    sign-in transition**; manual "I've signed in natively" remains as fallback.
12. **Phone (USB) is a first-class test target:** manifest already phone-friendly
    (leanback not required). Fresh-install there proved: login (no 2FA challenge needed that
    time) → MUT exchange → Home/Library/Search standalone → native Atmos playback.
    Phone user page is HTTPS with a SAN-less self-signed cert (browser warning; plain http to
    8080 fails empty — use https). Bearer scrape (music.apple.com JS) timed out once on the
    phone; it's in-memory per process and retries next launch.

### Legal / sharing status (corrected)

- `glomatico/gamdl`, `SyngUp/Hiro`, `SyngUp/Kotone`, `SyngUp/amcore-hiro-go`,
  `WorldObservationLog/AppleMusicDecrypt` are all live on GitHub (checked 2026-12-15).
  The `github/dmca` log (2023–2026 sampled) shows Apple notices target leaked proprietary
  source (iBoot, private repos) and mass `apps.apple.com` site-archive networks — **no
  documented §1201 wave against Apple Music downloaders**. Earlier claims here that gamdl
  was DMCA-killed were wrong.
- This repo bundles **no Widevine CDM material** (no `.wvd`/`device_private_key` anywhere);
  playback uses the device platform CDM (`FrameworkMediaDrm`). Google/ACE-style sweeps target
  leaked L3 blobs — none present.
- APK copied to `~/Downloads/AppleMusicTV-debug.apk` for the owner to share. Embedded
  non-secret items: default proxy IP from `local.properties`, Spicy client key, TLS keystore in
  assets (password in code — LAN impersonation caveat already documented in `InAppWebServer`).
  No user credentials/MUT/session material is in the APK.

### Open items

- Rename "Standalone playback" to "PC proxy server"; this was pending at the last update.
- Boot MUT re-exchange when a session exists (expiry), and persist the developer bearer with its `exp` instead of in-memory-only scrape.
- Sync the phone-only builds to the Fire TV and re-verify the full chain there (login already proven there; MUT exchange at boot + best-first wait are phone-proven only).
- TV ALAC decode caveat stands (Atmos/EC-3 proven on TV; ALAC file playback on Fire TV stack unverified — falls back to AAC if undecodable).
- ALAC repair + defrag/faststart remain skipped (see previous update).

### Icon hunt: official Apple Music APK badges (extracted + implemented)

- Source APK: `~/Downloads/com.apple.android.music_3.6.0-beta-1109_2arch_2dpi_…_apkmirror.com.apkm`
  (plus `~/Downloads/_amapk/base.apk` extracted). Full drawable inventory saved at
  `~/Downloads/apple-music-drawables.txt` (549 names) and raw dump `~/Downloads/_amapk/all-resources.txt`.
  Regenerate: `aapt dump resources base.apk` (aapt in SABRENT SDK build-tools).
- Key assets found (all vector XML): `ic_nowplaying_dolby_atmos` (83×15 wordmark),
  `ic_nowplaying_lossless` (14×9 swirl), `ic_product_header_{dolby_atmos,lossless,hires_lossless}`
  (43×20 / 64×20 / 63×20), `bg_lossless_audio_badge` + `lossless_badge_*` dimens,
  and the square onboarding/welcome marks `ic_welcome_{dolbyatmos,lossless,automaticcrossfade,enhancedsearch,privacy}` (50×50).
  Also available for later: `ic_nowplaying_{queue,queueon,more,lyrics,lyricson,shuffleon,repeatoneon}`,
  `ic_library_link_icon_*` (per-category), `metadatabadge_hd`, download/radio icon sets.
- Extraction: `temp/extract_badges.py` decodes `aapt dump xmltree` pathData/viewport/fillColor
  into `res/drawable/ic_badge_*.xml` (9 files: NP wordmarks, product headers, welcome marks).
  Owner picked the **welcome/onboarding logos** for the badge UI.
- Wiring: `Glyph` gained `DOLBY_ATMOS, LOSSLESS_LOGO, HIRES_BADGE, DOLBY_ATMOS_NP, LOSSLESS_NP,
  PRODUCT_LOSSLESS, PRODUCT_ATMOS, WELCOME_CROSSFADE, WELCOME_SEARCH`; `BadgeImage()` helper renders
  wide wordmarks at fixed height/intrinsic aspect. Now Playing shows the detected badge **centred
  below the seek bar timestamps**, auto-selected from `servedCodec` (Atmos/Dolby → welcome Dolby mark,
  Lossless → welcome swirl, Hi-Res → product hi-res wordmark). Existing text pill at the title stays.

### Update — 2026-12-15 (later still): cache cap enforced, ALAC gate, parallel pipeline, Atmos passthrough, badges

- **Media-cache setting actually enforced for lossless2 (the real cap, not hardcoded):** the
  pre-existing `CachePreferences` + `MediaCacheManager` cap (Dev → Storage, default 150 MB) only
  scanned top-level `cacheDir` files — `lossless2/` was invisible and grew to 223 MB on the
  4.9 GB Fire TV (installs started failing). `MediaCacheManager` now includes `lossless2/` + legacy
  `lossless/` in the same LRU pool (oldest first, newest file always kept); PlayerVM enforcement
  delegates to `trim(ctx, cachePrefs.getCap())` at boot/acquire/decrypt/cap-change (my temporary
  hardcoded 300 MB/12-file version removed). **Unlimited** option added to
  `CachePreferences.OPTIONS` (`Long.MAX_VALUE`, sentinel-aware `setCap`, DevMenu label "Unlimited").
  Verified on TV: `[CACHE] media cache enforced: cap=150MB now=75MB`. Manual space relief still
  needed before TV installs when free space < ~700 MB (installer headroom).
- **ALAC capability gate:** Fire TV (MTK) has no ALAC decoder — ALAC files ENDED instantly in
  ExoPlayer after an 11s best-first wait (logs 22:05). `alacSupported` probe (`MediaCodecList`);
  alac/hi-res requests skip acquire there, atmos→alac fallback disabled (`allowAlac` threaded
  NativeHiro→LiveAcquire), cached ALAC files skipped via `Mp4.sampleEntryType` peek in
  `localLosslessFile`. Atmos/EC-3 unaffected (proven playing, 6ch).
- **Parallel segment pipeline:** `MediaPipeline.downloadAndDecryptSegments` now downloads+decrypts
  in 4-way-concurrent windows of 8 (`runBlocking` + `Semaphore(4)`), order-preserving writes,
  bounded memory. Sequential took 20–60s on Fire TV; parallel lands in seconds (verify timing in
  HIRODL segment logs per device).
- **Best-first final semantics (owner-corrected):** toggle **OFF = wait 5s** at track start for the
  lossless file, else AAC; **ON = wait until ready** (60s safety cap). No mid-track restart in
  either mode (the earlier swap-on-ready experiment was removed at owner's instruction).
- **Atmos passthrough toggle (Dev → Audio Quality, default OFF):** builds song-player sinks with
  NO processor chain (`BeatAwareRenderersFactory.bypassProcessors`) so E-AC-3 JOC bitstreams to
  the AVR → true Atmos. Trade-off: beat/tempo/gain/vocal processing bypassed; applies at player
  build (app restart). Still also requires Fire TV Surround Sound = Best Available/Passthrough.
  (Context: the always-on chain made passthrough impossible → AVR saw 2ch PCM despite the player
  reporting 6ch eac3-joc.) NOT a substitute for the acquisition pipeline, which was already built
  and proven in this repo before the toggle existed.
- **MUT auto-fetch visibility:** login-time exchange failure is no longer silent — status appends
  "(MUT auto-fetch failed … retries at boot; or paste manually — onboarding option 1)" and a WARN
  log is emitted. Manual MUT paste already exists (onboarding StepAccount option 1 via phone page,
  `:8080` paste form); boot fill-in remains the backstop. Fresh-login auto-fetch itself was already
  implemented in `NativeHiro.login` → `AmpTokens` (see previous update).
- **Legal/sharing status (owner-corrected, verified against `github/dmca` 2023–2026 + live repos):**
  my earlier "gamdl was DMCA-wiped" claim was **wrong** — `glomatico/gamdl`, `SyngUp/Hiro`,
  `SyngUp/Kotone`, `SyngUp/amcore-hiro-go`, `WorldObservationLog/*` are all live. Apple's GitHub
  notices overwhelmingly target leaked internal source and apps.apple.com asset-scrape networks,
  not Music downloaders. This repo ships **no bundled CDM** (no `.wvd`/`device_private_key`; Widevine
  goes through the device `FrameworkMediaDrm`, keys from the user's own CDM session) → Google/ACE
  sweep exposure ~zero. Shareable APK at `~/Downloads/AppleMusicTV-debug.apk` (rebuilt per release);
  embedded items to know: default proxy IP from `local.properties`, publishable Spicy client key,
  shared TLS keystore. No user credentials/MUT/session inside.
- Install state at this update: Fire TV + phone both on the latest build (phone via WiFi-adb or USB
  when connected; phone app must be **open** for its `:8080` server/logs to answer).

## UI follow-up notes

- Check directional focus in the artist page's popular songs grid.
- Review Now Playing icon animation and show both text and the logo.
- Prefetch album and motion artwork with the song.
- Group AutoMix and crossfade settings together and provide an audio-quality setting.
- Verify the interaction between crossfade and AutoMix.
- Investigate lyrics scrubbing restarting playback.

## Lyrics attribution

For community-synced lyrics from Spicy Lyrics, display the provider and link the uploader and maker when their URLs are available in the response. The attribution requirement is described in Section 6 of the provider's terms.

## Visual reference

Stremio Android TV provides a reference for the requested liquid-glass styling.
https://github.com/stremio-origin/androidtv

## Account switcher revamp plan (not built yet — user spec, 2026-12-21)

Today's `ProfileSwitcherDialog.kt` is one dense scrolling dialog (profile list + inline
mode-switching add-account form all in one screen). User wants it split into real, separate
screens instead. Only a terminology/copy pass has landed so far (renamed "Apple ID device" →
"Native sign-in (recommended)", "MUT token" → "Paste a token", etc. — see CHANGELOG/commit
8439f23). The actual multi-screen restructuring below is still to do.

**Screens (user's own spec):**
1. **Account selector** — just the list of existing profiles (today's Row list, same
   long-press-to-delete, same `activate(id)` behavior — this already auto-restarts into the
   switched profile, that part is done). An "Add account" button at the bottom instead of the
   inline form.
2. **Add account → "which account?"** — a choice screen, one card per type: **Native** (short
   description — "signs in directly, no computer, unlocks Lossless/Hi-Res/Atmos"), **MUT token**
   ("paste one you already have, AAC only"), **PC proxy** ("point at your computer's server;
   accounts on it appear here automatically" — this one has no in-dialog sign-in action, since
   `ServerPreferences`'s IP field is a different settings screen, not a ProfileSwitcherViewModel
   action; this screen is just instructions + maybe a shortcut into Settings → System).
3. **Per-type instructions screen** — Native reuses today's `PhoneDeviceLoginInfo` (QR/URL) +
   `DeviceLoginForm` fallback; MUT reuses today's label+token paste form. Each screen needs its
   own Back action to the type-choice screen.
4. **Auto-switch on success** — the user's explicit spec: "when its successfully done itll reload
   automatically to that profile." `activate(id)` already does the restart-into-profile dance for
   an EXISTING profile tap, but `addMut()` and the native login flow currently just add/sign-in
   and `refresh()` — neither calls `activate()` on the newly-created profile afterward. Need to:
   - For MUT: capture the new profile's id after `addMut()` succeeds (diff `state.profiles`
     before/after, or have `addMut`/the repo return the new id directly — cleaner, touches
     `MusicRepository.addMutProfile`) and call `vm.activate(newId)`.
   - For Native: watch `loginState == "done"` (or `nativeSignedIn` flipping true) and call
     `vm.activate(ProfilePreferences.NATIVE_ID)` if that profile isn't already the active one.

**Implementation approach**: a local sealed/enum `step` state inside `ProfileSwitcherDialog`
(`Selector`, `ChooseType`, `NativeInstructions`, `MutInstructions`, `ProxyInstructions`), each its
own composable reusing the EXISTING sub-composables (`DialogButton`, `DialogTextField`,
`PhoneDeviceLoginInfo`, `DeviceLoginForm`, `UrlQrCode`, `pillBg`/`pillFg`, `kindLabel`) rather than
rewriting them — this is a navigation/composition restructuring, not new sign-in logic. Keep the
same `ProfileSwitcherViewModel` state/actions; only the auto-activate-on-success wiring above is
new. `BackHandler` per non-selector screen to go back a step instead of closing the dialog.

## Native FairPlay (Lyra approach) — see also the gitignored `LYRA_ATMOS_PLAN.md`

User's direction 2026-12-21: implement the Lyra-inspired direct-native-library FairPlay path as an
**additional switchable backend alongside Hiro, not a replacement** — a setting somewhere lets
Lyra's approach run instead of Hiro for native lossless/Atmos, Lyra becomes the DEFAULT for new
sign-ins, Hiro stays available/untouched as the existing path (also selectable). This is a single
Apple ID / single account either way — the backend choice is an implementation-detail toggle, NOT
a second "account" to sign into. (The alternative the user floated — treat Hiro and Lyra as two
separate account entries in the switcher — was explicitly weighed and is NOT the chosen direction:
it would mean provisioning two separate Apple device identities for the literally same person for
no real benefit, and confuses "which Apple ID" with "which code path decrypts it".) Full technical
plan, symbol tables, and the confirmed-correct-ABI library discovery are in `LYRA_ATMOS_PLAN.md`.

## ★ STATUS UPDATE 2026-12-21 (end of this session) — read this first if resuming

**Account switcher revamp — DONE, uncommitted.** `ProfileSwitcherDialog.kt` rewritten into the
multi-screen flow spec'd above (`SwitcherScreen` enum: Selector/ChooseType/NativeInstructions/
MutInstructions/ProxyInstructions), with the auto-activate-on-success wiring (two `LaunchedEffect`s
diffing `s.profiles`/watching `s.nativeSignedIn`) — built, not yet device-verified.

**Lyra native FairPlay — first slice built, uncommitted, NOT yet device-verified (build was still
running NDK download at session end):**
- **Library sourcing SOLVED.** This hardware is confirmed **armeabi-v7a only, no arm64 at all**
  (`getprop ro.product.cpu.abilist` on the real device) — Lyra's own pinned mirror
  (`WorldObservationLog/wrapper`, all 3 branches checked: main/lite/arm64) is `lib64` only, wrong
  ABI. The user forked it to **`iHeartWorldObservationlmao/wrapper`** (branch `lite`) and dragged
  in the armeabi-v7a `.so` files (extracted from `inspo : source codes/
  com.apple.android.music_5.2.1…/split_config.armeabi_v7a.apk`, legitimately downloaded from
  apkmirror.com) at `rootfs/system/lib/`. Pinned commit **`14d607cec0061574842346dd322e83be1b42c751`**
  — live-verified: `libstoreservicescore.so` fetched from that exact raw.githubusercontent URL
  hashes to `5ada0869…2fa44457`, matching what's baked into `LyraLibraryFetcher.FILES`. A matching
  folder was also left at `~/Downloads/fairplay-armeabi-v7a/` (README + all 17 files + hashes) in
  case the fork needs redoing.
- **NDK/CMake module added**: `android/app/src/main/cpp/` — `CMakeLists.txt`, `apple_abi.h`/`.cpp`
  (32-bit libc++ struct layouts for `SharedPtr`/`StdVector`/`StdString`, independently re-derived
  from Lyra's own 64-bit Rust ABI code at `crates/lyra-fairplay/src/android/abi.rs` — NOT a direct
  copy, the word size differs — plus a `selfTest()` round-trip check), `fairplay_bridge.cpp` (the
  JNI entry point: `android_update_LD_LIBRARY_PATH` to point the linker at the fetched libs'
  directory, then `dlopen`s the 3 "root" libraries Lyra's own loader comment names —
  `libstoreservicescore.so`/`libandroidappmusic.so`/`libCoreFP.so` — letting the dynamic linker
  auto-resolve their transitive DT_NEEDED deps from that same directory, then `dlsym`s 5 symbols
  from the real flow as a pure resolve-only probe, no calling yet). `app/build.gradle.kts` got
  `externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }`.
- **Kotlin side**: `data/AudioEngineBackend.kt` (HIRO/LYRA enum + prefs, default HIRO for existing
  installs, a `defaultToLyraForFreshSignIn()` helper not yet wired to any actual sign-in call
  site — TODO), `media/fairplay/LyraLibraryFetcher.kt` (lazy fetch + SHA-256 verify, only called
  when the user actually flips to Lyra — never at install time, never bundled, per the user's
  explicit DMCA-avoidance instruction), `media/fairplay/FairPlayBridge.kt` (Kotlin JNI wrapper,
  `probe(context)` → fetches if needed, calls into the native side, returns a human-readable
  summary string). Dev Menu (Settings → Quality, right after Loudness Cap) got a "Native engine:
  Lyra (experimental)" toggle + a "Test Lyra native libraries" button showing the probe result.
- **NOT done**: no real ABI-correct *calling* of any Apple function yet (only dlsym resolution) —
  that's the next real risk (device/request context → sign-in → lease/asset → decrypt, per the
  staged plan in `LYRA_ATMOS_PLAN.md`). `AudioEngineBackend` isn't actually wired into the
  playback pipeline yet (nothing branches on it besides the Dev Menu toggle itself) — `Hiro` still
  runs unconditionally regardless of the setting. The Settings sub/copy string for the toggle
  should get tightened once the probe result is known (right now it's generic "unproven" language).
- **Build status at session end**: `assembleDebug` running, had just triggered an NDK 27
  auto-install (no `ndkVersion` was pinned, AGP picked its own default) at
  `/Volumes/SABRENT/Applications/AndroidSDK/ndk/27.0.12077973` — unknown whether the native
  module actually compiles; this is genuinely unverified C++ (hand-derived ABI structs, raw
  dlopen/dlsym) that could fail to build, link, or crash on first real device run. **Do not
  assume any of the Lyra native code works until it's built + the probe button is pressed on a
  real device and its output read.**

**Nothing in this update has been git-committed yet** (account switcher + Lyra groundwork are
uncommitted in the working tree alongside whatever the build produces) — check `git status`
before assuming anything here is safely saved.

## ★★ STATUS UPDATE 2 (same session, after the first device test) — read this if resuming

**First device test of the Lyra probe FAILED, and the actual cause was found + fixed:**
`LyraLibraryFetcher.FILES`'s 17 hardcoded SHA-256 hashes were ALL missing their last hex
character (63 chars instead of 64) — a systematic transcription slip when the file was first
written, not corrupted downloads or a bad fork. Caught from the real error: `HASH MISMATCH for
libBlocksRuntime.so: expected …a76ec got …a76ecc` (note the "got" value — the real download —
is correct and one character LONGER). Recomputed all 17 from the local extracted files, verified
each is exactly 64 chars, and rewrote the list. **Not yet re-tested on device after this fix** —
next step when resuming is: rebuild, install, flip Lyra on again, press "Test Lyra native
libraries" again, read the NEW result (should get past the fetch step this time — then the real
test is whether `addLibraryDir`/the 3 `dlopen`s/the 5 `dlsym`s succeed, which is still completely
unknown).

**Also fixed this round** (both built into the SAME pending build, not yet installed as of this
status line):
- Account switcher's "Add account" screen wasn't grabbing focus on entry (Compose drops focus
  entirely when the previously-focused node leaves composition on a screen change) — added a
  `FocusRequester` + `LaunchedEffect` on the first `TypeCard`, same pattern `SelectorScreen`
  already used for its own first row.
- User asked to rename "Paste a token" back to **"MUT token"** (both the ChooseType card and the
  instructions-screen header) and add a QR code to that screen so a long MUT can be pasted from
  a phone instead of typed on the TV remote — **built as a genuinely new feature**, not a
  relabel: a new `GET`/`POST /add-mut` route in `InAppWebServer.kt` (`addMutHtml()`/
  `handleAddMut()`, calls `repo.addMutProfile(label, mut)` directly — distinct from the existing
  `/set-token`, which only overwrites the single global active token and does NOT create a named
  profile). `ProfileSwitcherState` got a new `mutAddUrl` field (mirrors `tvSigninUrl`'s pattern
  exactly, refreshed the same way in `refresh()`). The TV-side label/token fields were kept, per
  the user's explicit instruction — the QR is additive.
- One build-break caught and fixed along the way: `handleAddMut`'s `out` parameter was typed
  `java.io.OutputStream` instead of the `BufferedOutputStream` every sibling handler/`send()`
  actually uses — fixed by matching `handleNativeLogin`'s signature exactly.

**Build status at this status line**: a THIRD `assembleDebug` is running/just finished in the
background (first run failed on the OutputStream type mismatch above, now fixed) — check
`git status` / rebuild if resuming cold, do not assume the fix above is already installed on the
device. Context was asked to compact around here — if you're reading this after a compaction,
the actual next steps are, in order: (1) confirm this 3rd build succeeded, (2) install it
(`adb -s 192.168.0.11:5555 shell pm trim-caches 3G` first — the device runs low on space, that's
why installs fail with INSUFFICIENT_STORAGE otherwise), (3) ask the user to re-run the Lyra probe
and report the new result text, (4) nothing has been git-committed from this whole Lyra/account-
switcher round yet — ask before committing, this project's established pattern is explicit
go-ahead only.
