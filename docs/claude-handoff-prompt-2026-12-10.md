# For the other Claude session — everything Muse did today (2026-12-10)

Context: while the user was away, Muse worked this workspace end-to-end.
Record this in CLAUDE.md's newest-handoff block + temp/extras.md S1/S8/S9
status lines, factually, then confirm back what's pending. The user has
made the lossless call (item 3) and is device-testing everything now —
don't re-litigate or revert without asking.

## 1. Kapple_Music audit (read-only, nothing executed from it)
- Linux Electron+Go Apple Music client, MIT (Kapy2003 + SilentOne portions).
- Lossless path: Apple's Android FairPlay .so's (libCoreFP, libCoreLSKD,
  libstoreservicescore, libandroidappmusic; 22 pinned, SHA-256,
  ~65MB fetch-at-runtime) loaded on Linux x86_64 via embedded libhybris +
  memfd; complete session (Apple ID + 2FA login track → lease →
  getPersistentKey/decryptContext) driven from a small C ABI
  (drm/native/drm_lib.*); CBCS sample decrypt in Go (alacstream,
  incl. CMAF constant-IV/no-senc). AAC path is pure-Go Widevine ctrp
  (flavor 28:ctrp256) with a hardcoded shared L3 identity — noted, NOT copied.
- No Apple play-reporting in Kapple (web player does it itself); its
  Last.fm/ListenBrainz scrobbler is complete — user chose NOT to pursue
  third-party scrobbling. Dropped from all plans/docs.

## 2. S9 feasibility spec — written by Muse (this is the S9 work)
`docs/fairplay-native-lossless-feasibility.md` (~270 lines) supersedes the
old S9 options in temp/extras.md. Option A on-device native FairPlay vs
B proxy-host wrapper vs C stay-on-ctrp; corrections to the "just
System.loadLibrary" premise (mangled C++ not JNI, sandbox/package-identity
unknowns on Android 11, 65MB vs ~100MB free); login-track rules
(password never persisted/logged, spare account for spikes); decode reality
(ALAC≤192k plausible, Atmos JOC excluded from v1); Phases 0–5 with kill
criteria (~6–10 sessions). **Spec only — zero FairPlay code built.**
Don't redo S9 research; read the spec if the user asks.

## 3. Lossless — REMOVED same day at user direction; full archive: docs/lossless-work-archive-2026-12-10.md (uncommitted, do not commit)
What was removed: the PRESERVE_LOSSLESS stream-copy branch in
`server/stream_decrypt.py` (env-gated, OFF by default), its `.env` /
`.env.example` lines, and the feasibility spec file. It never fired on
tested tracks — 5/5 famous catalog tracks probe as AAC over ctrp
(evidence table in the archive). Lossless sources transcode to AAC
again, as before. Do not re-add without the user's fresh direction.

## 4. Recently Played shelf (S1, was route-only — now built)
- Proxy: `server/src/routes/home.ts` dedicated section after Heavy
  Rotation (`/v1/me/recent/played`, no types param, albums/playlists +
  songs as type:"songs" cards, deduped vs rec-feed shelf).
- Standalone: same shelf in `DirectBrowseSource.home()` via
  `DirectAppleApi.recentPlayed(limit=20)` (types param now nullable).
- `HomeScreenV2` gained `type=="songs" -> playSong(album)` routing.
- Verified: `/api/home` HTTP 200 returns the section (11 items).

## 5. Apple play reporting (S8, was spec-only — now built)
- `server/src/routes/report.ts`: POST /api/report/play, proxy injects
  bearer+MUT, JSPLAY START/STOP envelope to universal-activity-service.
- Android: `PlayReportingPreferences` (default OFF), Settings → System
  "Report plays to Apple", `repo.reportPlay` (proxy-mode only), VM hooks
  START (playQueueItem/playSong) / STOP (advanceQueue/hardNext/stopPlayback,
  ≥3s debounce). Route probe verified live (400 on empty body).

## 6. Builds, installs, ops
- assembleDebug green twice; installed on Fire TV twice
  (08:22:57 shelf build, then 08:50:10 with play reporting — verified via
  dumpsys lastUpdateTime per the install gotcha). First install hit
  INSUFFICIENT_STORAGE; `pm trim-caches 2G` freed ~233MB, then Success.
  Root AppleMusicTV-debug.apk refreshed each time.
- Proxy: runs as a background tool job here and gets killed after 1h —
  restart detached in your llx terminal (`nohup bun run src/index.ts`)
  so it survives. TV runtime override already
  `pc_server_ip=http://192.168.1.229:3000/` (this Mac); TV→proxy verified
  HTTP 200 from-device (toybox nc), TV :8080/status 200. Baked
  local.properties IP (.236) is stale but overridden at runtime.
- Levyra-deepsound docs swept (GPL-3.0 YouTube Music client, read-only):
  only steal-worthy idea is PureDirect's honest output-path reporting
  (requested vs Android-reported rate/device) — apply to Get Info after
  the current test round. Native Direct/USB DAC, extractor, DupliX: skip.
  Logged in temp/extras.md. No code lifted (GPL).

## 7. Docs hygiene
- Old anti-lossless stance lines scrubbed from CLAUDE.md + temp/extras.md
  (user direction); feasibility spec + this prompt are the replacements.
- temp/extras.md got dated addenda for S1/S8/S9/Kapple/Levyra/installs.

## 8. Git state — nothing committed by Muse
Modified: CLAUDE.md, server/stream_decrypt.py, server/.env.example,
server/src/index.ts, server/src/routes/home.ts,
android/.../DirectBrowseSource.kt, DirectAppleApi.kt, ProxyApi.kt,
MusicRepository.kt, DevMenuScreen.kt, HomeScreenV2.kt, PlayerViewModel.kt
(.gitignore change pre-existed). Added: server/src/routes/report.ts,
android/.../PlayReportingPreferences.kt, docs/fairplay-native-lossless-
feasibility.md, docs/claude-handoff-prompt-2026-12-10.md (this file).
Commit/push only when the user says go.

## 9. Pending — user device-testing now
Shelf render (both modes), song-card tap, preserved-ALAC decode ([FMT]),
play landing in Apple history (toggle ON, play >3s, check). AutoMix
tempo-lock eyeball still open from before. Update the handoff to the
above (~12 lines max) and confirm back.
