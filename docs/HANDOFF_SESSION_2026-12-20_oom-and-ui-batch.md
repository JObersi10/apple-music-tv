# Handoff — memory pressure and UI changes, 2026-12-20

Branch `feat/radio-artist-shazam-v2`. Fire TV `192.168.0.13:5555`. PR **#11 was merged** — if that branch is still checked out and was made only for #11, cut a new branch from the freshly-fetched base before any further commit/push (do NOT force-push).

---

## 1. Memory-pressure termination

User reported the app crashing "a few mins ago." Investigated live on device. Verdict: **the Fire TV kernel is OOM-killing the app.** It is NOT the current edits and NOT yesterday's bad install.

### Evidence (captured on device this session)
- **No Java crash.** The app's own crash handler file `files/crash.log` (via `run-as com.applemusicktv`) was still dated **2026-12-15 17:42:21** — unchanged across the "new" crash. A code exception would have rewritten it.
- **`logcat -b crash -d` empty** of anything newer than the 12-15 entry.
- **Memory is exhausted:**
  - `MemTotal: 1710032 kB` (~1.7 GB, as always on AFTKM)
  - `MemAvailable` seen falling **242888 → 154096 kB** over a couple of minutes
  - **`SwapFree: 4 kB`** — swap completely gone (started the session at ~21 MB free, hit 4 kB).
- **App flagged as prime kill target:** `/proc/<pid>/oom_score = 822`, `oom_score_adj = 200`. Under any RAM spike (motion-cover video decoder + lyrics Canvas + artwork bitmaps allocating together), LMK SIGKILLs it — silent, no stack, app "disappears."

This is exactly the CLAUDE.md note: *"App quit out of nowhere = lowmemorykiller."* Hardware ceiling on the ~1.7 GB box, near-full, swap drained.

### The 12-15 crash in `amtv-bugreport (1).txt` is a SEPARATE, stale issue
That report's "LAST CRASH" is `ClassNotFoundException: Didn't find class com.applemusicktv.MainActivity` loading from `base.apk` with native dirs `lib/arm` / `armeabi-v7a`. That is a **corrupt/partial install** (dex didn't fully land — the near-full-box + streamed-install drop, i.e. the `firetv-full-storage-install` gotcha), not a runtime bug. It was fixed by the reinstall at `lastUpdateTime 2026-12-15 23:38:27`. Ignore it for the OOM question.

### Device/adb caveats hit this session (for whoever picks this up)
- **Wi-Fi adb is flaky here.** `adb logcat` streaming died repeatedly (exit 255 / exit 0 after a few seconds). Don't rely on a long-lived background `logcat` stream. Instead, after a repro, pull the things that PERSIST: `run-as com.applemusicktv cat files/crash.log`, `logcat -b crash -d`, `/data/tombstones/`, `/data/system/dropbox/`.
- **`ps ETIME` is unreliable on this box** — the device clock has no NTP fix ("Missing NTP fix" spam) and the wall clock jumped days mid-session. Don't use process ETIME to reason about uptime/restarts here.
- `/data/tombstones/` and dropbox were **empty/inaccessible** over this adb — an LMK kill leaves no tombstone anyway (only an `am_proc_died` / `lowmemorykiller` line in the main buffer, which rotates out fast on a busy Fire OS log).

### Was it foreground or background? — UNANSWERED (the open question when the session ended)
I asked the user whether the app died **on-screen/in-use** vs **in the background** (music playing / screen off / switched away). They did not answer before retiring the session. This matters:
- **Background kill** → normal LMK. Fix = free memory on leave (see below).
- **Foreground kill while using it** → a specific view spiked RAM right then (prime suspects: the motion-cover HEVC decoder, or the Spicy lyrics Canvas renderer). That one is profileable/trimmable.

### Recommended fixes for the OOM (NONE built — next session's call)
1. **Quit-cleanly-on-exit as a Low Power toggle** (already a TODO in CLAUDE.md, from the AK9810 fork idea): on leaving the app, release the Widevine CDM, ExoPlayer decoders, and artwork/bitmap caches so a backgrounded instance isn't holding ~120 MB. Biggest, safest win on this box. Make it a toggle, not forced.
2. **Trim peak RAM on Now Playing** (the heaviest screen): motion-cover decoder resolution is already capped (384px/700kbps/30fps per notes) — verify it's actually applied; the lyrics Canvas + Lava Lamp + DynamicBackground together are the cost. Profile which layer allocates most before cutting.
3. **Standalone target buffer** is `setTargetBufferBytes(32MB)` — that's deliberately large to stop stutter, but it raises RSS. If foreground OOMs correlate with standalone playback, consider lowering it under Low Power.
4. Artwork Coil cache is bounded in `AppleMusicApp`; confirm the bound is small enough for this box.

**Do NOT** treat this as a crash to "fix in code" blindly — confirm foreground-vs-background first, then pick 1–3 above.

---

## 2. Unbuilt / unverified UI batch from the prior session (edit-only, NOT compiled)

All of the following were edited on disk earlier and were **never built, installed, or compile-verified**. A build + `--no-streaming` install + launch-verify is still owed. Files (all under `android/app/src/main/java/com/applemusicktv/`):

- **Accent sweep** — ~51 hardcoded `Color(0xFFFA233B)` → `AccentStore.currentColor()` across OnboardingScreen, LibraryScreen, RadioScreen, PlaylistDetailScreen, GuestQueueDialog, AlbumDetailScreen, SearchScreen, MusicVideoScreen, GenreScreen, BrowseScreenV2, components/AddToDialog. (This part WAS compile-verified green last session; the items below were not.) Left red on purpose: `AmTokens.Color.Accent`, `Theme.kt AppleRed`, AmComponents destructive menu rows, AppleSignInScreen web CSS.
- **Icons** — new `res/drawable/ic_person_crop_circle.xml` and `ic_key_icloud.xml` (SF Symbols, white fill for clean tint). `Glyphs.kt`: added `KEY_ICLOUD`, repointed `PERSON → ic_person_crop_circle`.
- **ProfileSwitcherDialog.kt** — per-account 32dp circle icon (KEY_ICLOUD for native/`type=="device"`, else PERSON), CHECK moved to trailing, divider before "Add account", KEY_ICLOUD header in `PhoneDeviceLoginInfo`.
- **TopNavBar.kt** — account icon no longer flashes white on focus: `accountFg = Color(0xFF9A9A9A)` constant (removed the `animateColorAsState` white-on-focus); pill highlight `accountBg` kept.
- **DevMenuScreen.kt** — "Standalone playback" toggle renamed to **"PC proxy server"** (`on = !state.standaloneOn`, flipped subs, `onToggle = vm.toggleStandalone()` unchanged). **Settings reorg**: categories now `Playback / Lyrics / Now Playing / Audio / System / Developer / Logs` (was 8; "Audio & Sync" + "Audio Quality" merged into one "Audio"). Playback restructured into Transitions (AutoMix + start point + Crossfade + advanced AutoMix knobs gated on `advanced && autoMixEnabled`), Startup (Prefetch + Report plays), Guest, Power. Sing + Volume leveling moved out of Playback into Audio. Verified last session: no duplicate decls, 2 `cat == "Audio"` blocks, 0 stale guards.
- **DevMenuViewModel.kt** — `toggleStandalone()` log line flipped; added IP-refresh ticker in `init` (polls `webServer.serverUrl()` every 3s → `_state.webServerUrl`).
- **OnboardingViewModel.kt** — IP-refresh ticker (every 3s → `phoneUrl`).
- **ProfileSwitcherViewModel.kt** — `refresh()` repolls `serverUrl()+"/signin#native"` → `tvSigninUrl`.
- **StandalonePreferences.kt** — default now Fire-TV-aware: `getBoolean("enabled", TvDevice.isFireTv(context))` (proxy OFF / standalone ON by default on Fire TV).
- **AmComponents.kt** — `SongGridRow` gained `firstItemFocus: FocusRequester? = null` (applied to cell `idx==0`); `SongCell` gained a `modifier` param.
- **ArtistDetailScreenV2.kt** — **Down-from-hero focus fix** (doc fix-list #1): `topSongsFirstFocus` FocusRequester wired through `HeroCircle(downFocus=...)` on all 3 hero buttons via `focusProperties { down = ... }`, and into `SongGridRow(firstItemFocus=...)` → first SongCell. Fixes Down landing on popular-songs column 2 instead of the first song.

### Build / install reminders for this box
- Build: `cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:assembleDebug -Pkotlin.compiler.execution.strategy=in-process --console=plain`
- Install (box is near-full — plain streamed install silently fails): `adb -s 192.168.0.13:5555 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk`
- **Always** confirm: `adb -s 192.168.0.13:5555 shell dumpsys package com.applemusicktv | grep lastUpdateTime` is fresh, then launch once before trusting it — a half-dropped dex gives the exact `ClassNotFoundException: MainActivity` from §1.

---

## 3. Remaining UI items

- #1 Artist Down-focus → **edited, not built** (see ArtistDetailScreenV2 above).
- #2 Now Playing badge — should show **text + logo** (currently logo only); icon animations buggy. NOT started. Needs device repro.
- #3 Album/motion cover **prefetch with the song**. NOT started.
- #4 Settings organization — **done** (the reorg above), not yet verified on device.
- #5 Crossfade + AutoMix "work nicely together" — grouped under Transitions; verify on device.
- #6 **Scrubbing in lyrics restarts the song.** NOT started — needs a device repro to find whether the lyrics-panel seek path differs from the normal `seekToMs`.

---

## 4. State of the tree / PR

- PR **#11 merged**. README changes from earlier (`3bb0302` unsafe-site QR note, etc.) are on the branch.
- `git status` had many `M` files (the batch in §2) uncommitted at session start — confirm what's committed vs working-tree before building, and branch off the fetched base if #11's branch is still checked out.
