# Handoff 2026-12-13 — focus rest-position fix + nav-bar/color-bleed (PARTIALLY PARKED)

Branch `feat/radio-artist-shazam-v2`. Nothing committed this session (git clean HEAD = `e2bccbd`). Fire TV **192.168.0.13:5555**, Mac 192.168.0.6. Build fast path:
`cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:assembleDebug -Pkotlin.compiler.execution.strategy=in-process --console=plain`
Install: `adb -s 192.168.0.13:5555 shell pm trim-caches 3G && adb -s 192.168.0.13:5555 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk` then verify `dumpsys package com.applemusicktv | grep lastUpdateTime`.

## Device state
**Installed build = `lastUpdateTime 2026-12-13 12:06:08`.** It contains: the rest-position fix, parabola page-wraps, nav scrim (lighter), and the FIRST album bleed (bottom-ish glow + top-wash v1). It does **NOT** contain the top-anchored album-glow rewrite — that's on disk only (see Parked).

## DONE + KEEP (real bug fix — verify then it can commit)
**First-card-clipped / "parabola" rest-position bug.** Root cause: the shared `AmMinimalBringIntoViewSpec` (horizontal LazyRow edge-scroll spec) used a **symmetric** deadzone `abs(d) < 0.30*size`, which tolerated a card resting up to ~1/3-card LEFT of the inset → after arrowing right then back, the first card rested clipped off the left edge. On every shelf page.
- Fix = **asymmetric deadzone**: `d < 0 → d` (always snap a left-of-inset / clipped card back into view); `d < 0.30*size → 0` (keep rightward slack = smooth arrowing); `else → d`. Applied in TWO places:
  - `ui/components/AmComponents.kt` `AmMinimalBringIntoViewSpec` (shared, used by Category/Radio/Artist/Browse + the newly-wrapped pages).
  - `ui/screens/HomeScreenV2.kt` private `MinimalBringIntoViewSpec` (Home has its own copy — don't forget it).
- The vertical `AmCenteredBringIntoViewSpec` (32% anchor + 12% deadzone) is the anti-vertical-parabola piece and was already correct — untouched.
- **Parabola page-propagation**: pages that had NO bring-into-view wrap now get it (the shelf pages all funnel through the two shared specs):
  - `GenreScreen.kt` — outer LazyColumn wrapped in `AmCenteredBringIntoViewSpec`, both AlbumRow/VideoRow LazyRows wrapped in `AmMinimalBringIntoViewSpec`; also fixed `end = 0.dp → 24.dp` spacers (Home convention).
  - `AlbumDetailScreen.kt` — the bottom Music-Videos LazyRow wrapped in `AmMinimalBringIntoViewSpec` (vertical tracklist column left as-is).
  - `SearchScreen.kt` — both LazyColumns (results + default-browse) wrapped in `AmCenteredBringIntoViewSpec` (the Centered deadzone is the parabola killer; per-row Minimal not added to Search's 6 rows to limit brace risk — add later if horizontal rest still jitters there).
  - Each of the 3 got a file-level `@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)` (the spec API is experimental).
- Already have it (from earlier sessions): Home, Browse, Category, Radio, Artist.
- Grids (Library `LazyVerticalGrid`) and vertical-only lists (Playlist tracklist, MV queue, NowPlaying queue) don't parabola — skipped. Library deliberately untouched ("leave library").
- **VERIFY**: Home/New → focus a shelf, arrow right then back to card 0 → should sit flush at the 24dp inset, not clipped. Then commit if good.

**Nav bar** (`ui/components/TopNavBar.kt`): replaced the hard `.background(Color(0xFF0A0A0A))` strip with a top-weighted vertical gradient scrim (`0x99000000 → 0x2E000000 → Transparent`, padding top=10/bottom=24). No real blur available (RenderEffect blur is API 31+, no-op on this SDK-30 box) — the gradient carries it. Harmless, keep. On flat dark pages the bar still reads dark **because the page is dark up there** (no colour to show) — that's expected, not a bug.

## PARKED (taste work, on disk, uncommitted, NOT on device — resume fresh)
The "Apple-Music colour pop behind a translucent bar" redesign. User decided it's open-ended taste work not worth more blind screencap/install cycles right now.
- **AppShell.kt**: Album route now bleeds behind the bar — `.padding(top = if (isOnNowPlaying || currentRoute == Screen.AlbumDetail.route) 0.dp else navBarHeight)` (navBarHeight=64.dp, AppShell.kt:286). Only Album added; Now Playing already bled.
- **AlbumDetailScreen.kt**: (a) content Row re-inset `top = pad + 64.dp` so tracklist/artwork clear the pill while the glow reaches the top. (b) Glow REWRITTEN from the old bottom "projector" to **TOP-anchored** (`glowTint` value 0.34 brighter for pop + `deepTint` 0.16): strong top wash (0.62 height, 0.78→0.42→0 alpha) + a top-centred radial bloom over the artwork column + a faint bottom wash. **This rewrite is NOT built onto the device** (device still has the earlier bottom-ish glow). User's last feedback on the installed build: "colors still come from bottom" — which the top-anchored rewrite addresses, but it's unverified on device.
- **NOT done**: porting the same top-glow to **PlaylistDetailScreen** (user flagged "library playlist same issue" — it's the same artwork-left/tracklist-right layout at `PlaylistDetailScreen.kt:119`, opaque `0xFF0A0A0A` bg, no glow; would need the glow block + the AppShell bleed route + 64dp content inset, same recipe as Album). Also not done: Category/Artist hero bleed-up, and the bigger "give flat grid pages (Home/New/Radio/Search) a dynamic colour background so there's colour everywhere" idea.
- **Decision when resuming**: validate the top-anchored album glow on device FIRST (open an album, screencap), tune, THEN replicate the validated recipe to Playlist (+ Category/Artist if wanted). Don't duplicate blind.

## Notes
- App "keeps quitting" was investigated: **no FATAL exceptions**. The one ANR was `Input dispatching timed out … does not have a focused window` = the known install/relaunch race (CLAUDE.md flags it). Device is near-full RAM; heavy GC churn on Now Playing is the lmkd risk, not a code crash. Relaunch cleanly after an install (don't `monkey` input while the fresh window isn't ready).
- Untracked `android/.kotlin/` is build cache — do NOT commit. Untracked `docs/claude-prompt-*.md` / `docs/lossless-work-archive-*.md` are prior-session docs.
