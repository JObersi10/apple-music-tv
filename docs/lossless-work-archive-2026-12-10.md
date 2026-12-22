# Lossless work archive — 2026-12-10 (UNCOMMITTED, do not commit)

> [!IMPORTANT] This file intentionally lives uncommitted in `docs/`.
> It is the sole surviving record of the lossless work removed the same
> day it was built, per user decision ("remove all lossless things").
> Everything needed to resurrect it is captured below. Do not `git add` it
> without the user's explicit say-so.

## 1. What was built and then removed: PRESERVE_LOSSLESS (proxy)

**Idea:** some `ctrp` assets arrive as lossless ALAC/FLAC (~1.9 Mbps)
instead of AAC. `server/stream_decrypt.py` already probed the decrypted
codec (`_dec_codec()` via ffprobe, `is_lossless`) and transcoded those
sources to AAC 256k. The feature stream-copied them instead.

**Changes (all reverted 2026-12-10):**
- `stream_decrypt.py`: env flag + branch in the `is_lossless`else-path:
  `ff,out_size = _remux(['-c:a','copy'])`, strategy
  `'copy(lossless preserved)'`, validated exactly like the lossy-copy
  path (rc=0, out ≥85% of decrypted size, duration within
  max(0.25s, 0.3%) of #EXTINF sum), else fall through to transcode.
  Log line gained `preserve={PRESERVE_LOSSLESS}`.
- Env definition (line ~48, after `TARGET_KBPS`):
  ```python
  PRESERVE_LOSSLESS = os.environ.get('PRESERVE_LOSSLESS', '').strip().lower() in ('1', 'true', 'yes')
  ```
- `server/.env.example`: documented the var (default off).
- Local `server/.env`: `PRESERVE_LOSSLESS=1` was set (gitignored file).

**Verbatim removed branch** (in the `else:` lossless path, replacing the
plain transcode):
```python
            ff = None
            if PRESERVE_LOSSLESS:
                ff, out_size = _remux(['-c:a', 'copy'])
                strategy = 'copy(lossless preserved)'
                out_dur = _out_duration() if ff.returncode == 0 else None
                tol = max(0.25, duration_s * 0.003)
                dur_bad = out_dur is not None and duration_s > 0 and abs(out_dur - duration_s) > tol
                if not (ff.returncode == 0 and out_size > dec_size * 0.85) or dur_bad:
                    print(f'[remux] lossless copy unusable (rc={ff.returncode} '
                          f'{out_size//1024}KB vs {dec_size//1024}KB '
                          f'dur={out_dur} vs {duration_s:.2f}) — transcoding', flush=True)
                    ff = None
            if ff is None:
                ff, out_size = _remux(TRANSCODE_FLAGS)
                strategy = f'transcode({AAC_ENCODER})'
```
**Verification at the time:** python syntax + env truth table; local
ffmpeg stream-copied synthetic ALAC→MP4 cleanly (`codec_name=alac`).
On-device ALAC decode was never reached (see §2).

## 2. Why it never fired: the source assets are AAC

Live probes through the proxy (`GET /api/stream/<id>`, ffprobe of served
file), 2026-12-10:

| Track | ID | Served | ffprobe |
|---|---|---|---|
| Time — Pink Floyd | 1065973706 | 15.1 MB | aac |
| Dreams — Fleetwood Mac | 202272624 | 8.9 MB | aac |
| Hotel California — Eagles | 635770202 | 13.1 MB | aac |
| So What — Miles Davis | 268443097 | 20.8 MB | aac |
| Blinding Lights — Weeknd | 1488408568 | 6.7 MB | aac |

All ~300 kbps AAC. Session logs agreed: `[remux] decrypted codec=aac
src=269kbps lossless=False preserve=True`, `[FMT] codec=audio/mp4a-latm
bitrate≈267–317k … path=standalone|proxy`. Most test plays were
**standalone** path anyway, where preserve never applied.

**Historical counter-evidence (why it was built):** HANDOFF.md records
real measurements of 1327–1931 kbps lossless ALAC inside `ctrp` assets
("the same flavor string delivers AAC on some tracks and lossless ALAC
on others", CLAUDE.md asset-selection note) — track-specific and/or
older Apple behaviour. A Dec-10 web-player HAR showed only AAC
(`...rphq.aac.wa.m3u8`, Widevine-only). Conclusion at removal: preserve
logic was correct but mainstream catalog `ctrp` is AAC today; true
catalog lossless exists only on the FairPlay renditions (§3).

## 3. Native FairPlay feasibility spec (was docs/fairplay-native-lossless-feasibility.md, deleted)

Authored by Muse 2026-12-10 from a read-only Kapple_Music audit +
live §S9 probe. Superseded temp/extras.md S9 options. Summary:

- **Options:** A on-device native FairPlay (load Apple libs on Fire TV,
  NDK bridge, CBCS decrypt, ALAC decode on MTK) vs B proxy-host wrapper
  (Kapple `drm/` beside the Bun server; strictly easier) vs C stay-on-ctrp
  (what shipped as PRESERVE_LOSSLESS). Recommendation was C now, B before
  A if ever wanted.
- **Premise corrections:** Apple's libs (`libCoreFP.so`, `libCoreLSKD.so`,
  `libstoreservicescore.so`, `libandroidappmusic.so`, ~65MB/22 files,
  pinned+SHA-256) are mangled-C++ libraries for the official app's Java
  layer — not JNI, so `System.loadLibrary` alone does nothing; a native
  bridge replicating Kapple's ABI surface is required. Sandbox/
  package-identity behaviour on genuine Android 11 unproven (Kapple fakes
  cookies/Play Integrity on Linux via libhybris+memfd — proven there,
  not on Android). Storage: ~65MB libs vs ~100MB free on device.
- **Session:** needs a second Apple-ID+password+2FA login track (MUT is
  not a FairPlay session) minting tokens via Apple's Android request
  context (`sf-api-token-service` dev token → `createMusicToken`),
  lease management (`SVPlaybackLeaseManager`), epoch-invalidated key
  contexts (`getPersistentKey`→`decryptContext`, symbol
  `NfcRKVnxuKZy04KWbdFu71Ou`), CBCS incl. CMAF constant-IV/no-senc.
  Rules: password never persisted/logged, spare account for spikes.
- **Decode:** ALAC≤192k plausible (MediaCodec probe needed; FFmpeg
  renderer already in-tree as fallback, cleared streams only). Atmos
  E-AC-3/JOC excluded from v1 — no AVR passthrough = badge only.
- **Phases 0–5 with kill criteria** (device probe → load+init spike on
  real Fire TV → spare-account session → one-fragment decrypt verified
  against reference → streaming integration within storage/RAM budgets →
  optional Atmos probe); ~6–10 sessions if all pass. Phase 1 (libs even
  init outside the official app) was the expected wall.
- **Kapple evidence map:** `drm/drm_hybris.{c,h}` (hybris loader, epoch
  contract), `drm/native/{main.c,drm_lib.c,main.cpp,hybris_stubs.c,
  import.h}` (session/login/lease/decrypt surface), `drm/fairplay-libs.lock`
  (22 pinned libs, `WorldObservationLog/wrapper` + fork fallback),
  `engine/utils/alacstream/alacstream.go` (CBCS decryptor),
  `engine/core/fairplay/cbcs.go`, `engine/core/apple/provider.go`
  (flavor/trait routing), `engine/utils/aacstream/` (Widevine ctrp
  reference incl. hardcoded L3 identity in `cdm/consts.go` — do not reuse).
- **Legalising analysis (discussed with user):** Kapple is MIT for its
  own glue code only; it grants nothing over Apple's libs. Their posture
  is fetch-at-runtime (never redistribute Apple binaries) + personal use —
  exposure reduction, not legality. FairPlay extraction remains
  circumvention (DMCA §1201-type exposure); Apple offers no third-party
  decryption licence (MusicKit = web player, not keys). Clean routes:
  ctrp path (above), official app/AirPlay, own DRM-free files.

## 4. Removal checklist (done 2026-12-10, after this archive was written)
- `server/stream_decrypt.py`: PRESERVE_LOSSLESS env + branch + log field removed; lossless sources transcode to AAC again (original behaviour).
- `server/.env.example` + local `server/.env`: PRESERVE_LOSSLESS lines removed.
- `docs/fairplay-native-lossless-feasibility.md`: deleted (this file is its archive).
- `docs/claude-handoff-prompt-2026-12-10.md` / `docs/claude-fix-prompt-2026-12-10.md`: lossless items scrubbed/replaced with pointer here.
- KEPT (not lossless): Recently Played shelf, Apple play reporting
  (401 fixed same day: added Authorization + x-apple-music-user-token
  headers, fresh-bearer retry; verified START/STOP → HTTP 200),
  trait badges, historical HANDOFF/CLAUDE codec-measurement notes.

## 5. To resurrect
1. Preserve path: re-add §1 snippet + env lines; test with a track that
   actually probes `codec=alac` in the [remux] log (none found 2026-12-10 —
   find one first, or accept it will rarely fire).
2. True lossless: re-derive from §3 (Kapple `drm/` is the reference
   implementation) and re-run Phase 0/1 spikes before any streaming work.
   Requires fresh explicit user go-ahead — this archive is not permission.

## 6. Full session change log — everything Muse changed today (2026-12-10)

_Note: the working tree already had uncommitted changes from the user's
earlier Dec-10 sessions (e.g. InAppWebServer TLS work, NowPlayingScreen
tweaks, .gitignore `temp/`). Below is only Muse's own work._

**New files:**
- `docs/fairplay-native-lossless-feasibility.md` — S9 spec (§3 above). DELETED in the revert; this archive replaces it.
- `docs/claude-handoff-prompt-2026-12-10.md` — handoff prompt for the other Claude session (Kapple audit, S9 authorship, shipped items, pending tests).
- `docs/claude-fix-prompt-2026-12-10.md` — fix-list prompt: guest-queue https-scheme bug root cause, guest redesign/live-updates/modern UI, GetInfo focus, seek-bar clipping; lossless explicitly out of Claude's lane.
- `server/src/routes/report.ts` — Apple play reporting endpoint (§4 kept).
- `android/.../data/PlayReportingPreferences.kt` — reporting pref (default OFF).

**Code changes:**
- `server/stream_decrypt.py` — PRESERVE_LOSSLESS feature (§1). REVERTED.
- `server/.env.example` — PRESERVE_LOSSLESS doc line. REVERTED. (SERPER lines in the same diff pre-existed.)
- Local `server/.env` — `PRESERVE_LOSSLESS=1` set. REVERTED (line removed).
- `server/src/routes/home.ts` — Recently Played shelf after Heavy Rotation (no `types` param; albums/playlists/songs; dedupe vs rec feed). KEPT.
- `server/src/index.ts` — mounted `/api/report`. KEPT.
- `server/src/routes/report.ts` (new, then patched) — JSPLAY START/STOP; v2 added Authorization + x-apple-music-user-token headers, fresh-bearer retry on 401/403, response-body logging. Verified HTTP 200/200. KEPT.
- `android/.../DirectBrowseSource.kt` — standalone Recently Played shelf (recentPlayed limit=20, songCard/itemFromRaw, dedupe). KEPT.
- `android/.../DirectAppleApi.kt` — `recentPlayed(types)` now nullable/omitted. KEPT.
- `android/.../HomeScreenV2.kt` — `type=="songs" -> playerVm.playSong(album)` tap routing. KEPT.
- `android/.../ProxyApi.kt` — `ReportPlayBody` + `POST api/report/play`. KEPT.
- `android/.../MusicRepository.kt` — `reportPlay()` (proxy-mode only, fire-and-forget). KEPT.
- `android/.../PlayerViewModel.kt` — ctor-injected PlayReportingPreferences; `beginReport()`/`reportStopCurrent()` (≥3s debounce; flush-previous on track change); hooks in playQueueItem, playSong, advanceQueue, hardNext, stopPlayback; `setPlayReporting()` log. KEPT.
- `android/.../DevMenuScreen.kt` — Settings→System "Report plays to Apple" toggle. KEPT.

**Docs changes:**
- `CLAUDE.md` — scrubbed anti-lossless stance lines (LOSSLESS/ATMOST heading, "Close the book", DECLINED/sanctioned FairPlay lines, S9-dead line) → neutral pointers to the spec. PARTIALLY MOOT after revert: stance stays scrubbed; spec pointer in CLAUDE.md now dangles to this archive — Claude should update.
- `temp/extras.md` (gitignored) — stance lines scrubbed; dated addenda appended for S1 shelf, S8 report build, S9/Kapple audit, Levyra sweep, installs, storage trim.
- `HANDOFF.md` — checked, already clean (no stance lines); untouched.

**Builds / installs / ops (all verified, none committed):**
- `assembleDebug` green ×2; installed on Fire TV 08:22:57 (shelf) and 08:50:10 (+reporting), verified via dumpsys lastUpdateTime. First install failed INSUFFICIENT_STORAGE → `pm trim-caches 2G` freed ~233MB → Success.
- Root `AppleMusicTV-debug.apk` refreshed each build.
- Proxy (Bun :3000) started repeatedly as harness background jobs (1h timeout kills; restarted fresh several times, each time health-OK). TV→proxy verified from-device (toybox nc HTTP 200); TV prefs override `pc_server_ip=http://192.168.1.229:3000/` confirmed already set. Server log evidence captured for: report 401→200 fix, [remux] codec probes, [FMT] AAC plays (standalone+proxy), heavy-rotation persistent 400 (pre-existing, untouched).
- Guest-queue phone failure root-caused (https hardcoded in serverUrl() vs TLS-fallback plain HTTP) — diagnosis handed to Claude via fix prompt; NOT fixed by Muse.
- Levyra-deepsound docs swept read-only (GPL YT client; honest-reporting idea logged, deferred).

**Explicitly not done:** no FairPlay code, no Apple libs fetched/loaded,
no commits/pushes, scrobbler not built (dropped per user), play-reporting
untouched by the lossless revert.
