# Session log — 2026-12-14: phone IP fix, 429 check, standalone playback fix

Everything done in this session, in order, with evidence. Companion doc:
`standalone-lossless-spike.md` (the Hiro-on-phone scoping from this session).

## TL;DR

1. **Phone sign-in IP fixed.** The app was pointing at the Mac's old
   address `192.168.1.229`. Now points at `192.168.0.6`. No port change
   (port stays 3000; the app hardcodes `http://<IP>:3000`).
2. **No 429 errors.** Zero occurrences in the server log; the failures
   seen were 10s TCP timeouts to the dead `192.168.1.x` address.
3. **Standalone playback was NOT actually rendering standalone** despite
   its toggle being ON (quality override, below). Now fixed on-device
   and in code; verified play shows `Source: On-device (direct)`, AAC.
4. **Lossless-on-phone (step 2) is scoped, not done.** See spike doc —
   ~31k lines of Python (Hiro + Kotone + ADI auth), AGPL-3.0 license
   decision needed before any of it moves into the app.

## 1. Finding the project / devices

- Project (workspace root is the home directory, project is nested):
  `/Users/jobersi10/Documents/Claude/Projects/Apple Music TV`
- Phone: Samsung SM-S938B (`pa3qxxx`), connected over Wi-Fi ADB
  (`adb-R5GL30GJZ2X-80BudA._adb-tls-connect._tcp`), app `com.applemusicktv`
  v2.0 already installed (built 19:44, updated 19:45 that day).
- Network at time of fix: Mac `192.168.0.6` (en0), phone `192.168.0.21`
  (wlan0), gateway `192.168.0.1`. Both on `192.168.0.0/24`.
- Server was stopped (per the earlier "stop server, install to phone"
  request, whose install had partially happened before erroring).

## 2. Wrong-IP sign-in — root cause and fix

Symptom (user): "on the login it asks for 192.168.1.229" while the phone
is on `192.168.0.x`.

Root cause: stale persisted preference, not a hardcoded value.
`ServerPreferences` (`data/ServerPreferences.kt`) stores the PC IP in
`shared_prefs/apple_music_tv.xml` under `pc_server_ip`. On the phone it
still contained `192.168.1.229` (last written 2026-12-09, i.e. from the
previous network). `OnboardingViewModel` prefills the login IP field
from it (`ipDraft = serverPrefs.getPcServerIp()`), and
`effectiveBaseUrl()` builds `http://<ip>:3000/` from it.

Evidence in phone logcat before the fix:

```
TpcMetricsLogger: connect: uid=10571 netId=122 dst=[192.168.1.229]:3000 latencyMs=10006 err=110
```

(10s connect, timeout.)

Fix applied on-device (no rebuild needed):

```bash
adb shell am force-stop com.applemusicktv
adb shell "run-as com.applemusicktv sh -c 'sed -i s/192.168.1.229/192.168.0.6/ /data/data/com.applemusicktv/shared_prefs/apple_music_tv.xml'"
```

- Note: user later typed the address in the UI as
  `http://192.168.0.6:3000/` — `effectiveBaseUrl()` accepts `http…`
  values verbatim, so that form also works. A bare `192.168.0.6:8999`
  would NOT: it would be wrapped into `http://192.168.0.6:8999:3000/`.
  Hence "just change the port" was the wrong fix.
- The MUT token in the same prefs file was not read out, printed, or
  changed at any point.

Server restarted so sign-in could complete (background job, log at
`/tmp/amtv-server.log` for that run):

```bash
cd server && bun run start:standalone   # LOSSLESS_PLAYBACK=1 bun run src/index.ts, port 3000
```

Verified after restart:

- `curl http://192.168.0.6:3000/health` → `{"ok":true}` (200)
- Server log shows the phone talking to it: `POST /auth/token 200`,
  repeated `GET /api/profiles 200`, `GET /auth/status 200`
- `/auth/status`: `hasMUT=true`, `hasBearer=true`, active profile =
  device `obersi@gmail.com` (`7fad374b-…51afd`, same id as on-phone)
- Latest debug APK (built 19:44, no source newer than it at that point)
  reinstalled to the phone with `adb install -r` — data/prefs preserved.

## 3. The 429 question

- `grep -c 429 /tmp/amtv-server.log` → **0**
- Phone logcat (3000 lines back): the only "429" hit was a timestamp
  coincidence (`.429` ms). No `429`, "too many requests", or rate-limit
  lines for the app. No 429 handling exists in app/server code
  (`grep 429` over `android/app/src` + `server/src` → nothing relevant).
- Conclusion given to user: not back. If it recurs it would be Apple
  rate-limiting request volume (e.g. artwork/catalog bursts); port/IP
  changes don't affect that.

## 4. "Standalone is on but it's using the PC server" — root cause

User was right; initial assumption (standalone just works when toggled)
was wrong. Phone prefs at the time:

| Pref file | Key | Value |
|---|---|---|
| `standalone_prefs.xml` | `enabled` | `true` |
| `audio_quality_prefs.xml` | `lossless`, `hires`, `atmos` | all `true` |
| `profile_prefs.xml` | `active_id` | device profile (`obersi@gmail.com`) |

Code path (`data/StandalonePreferences.kt:49-52`):

```kotlin
fun qualityOverrideActive() =
    qualityPrefs.requestedQuality() != null && profilePrefs.isDeviceActive()

fun isEnabled() = _enabled.value && !qualityOverrideActive()
```

With any quality tier ON + a device profile active,
`requestedQuality()` = `"atmos"` (precedence atmos > hi-res > alac),
so `isEnabled()` returns **false** regardless of the toggle, and
`PlayerViewModel.useStandalone()` (`isEnabled() || !serverReachable`)
returns false while the server is up. Every play took the proxy path.

Evidence in the server log from that period:

```
<-- GET /api/stream/1720332181?q=atmos&profile=7fad374b-…51afd
[hiro] acquire 1720332181 quality=alac (requested atmos)
[hiro] acquired 1720332181 via alac served=alac 25.1MB… / 36.1MB
[stream] hiro serve 1720332181 codec=alac profile=obersi@gmail.com
--> GET /api/stream/1720332181?q=atmos&profile=… 200 11s
[PRE] prefetch start … /api/stream/prefetch/1696606223?q=atmos&profile=…
```

Also useful: the Settings toggle lied. `DevMenuViewModel` exposed
`standaloneOn = standalonePrefs.rawEnabled()` and the screen subtext
was unconditionally *"Decode on this device — no PC required"* whenever
the raw toggle was ON — even when overridden. And
`PlayerViewModel.recheckServer()` logged *"Server reachable — proxy
mode"* unconditionally (that log line was left as-is; the UI fix below
is the user-facing truth).

## 5. Fix applied — make standalone actually render standalone

Goal as clarified by the user: step 1 (PC serves lossless) is done;
the intent for step 2 is on-device rendering with no PC. The immediate,
honest version of that (AAC today, lossless port scoped separately):

### On-device (phone prefs, reversible in Settings)

```bash
adb shell am force-stop com.applemusicktv
adb shell "run-as com.applemusicktv sh -c 'sed -i s/value=\"true\"/value=\"false\"/g shared_prefs/audio_quality_prefs.xml'"
```

Result: `lossless/hires/atmos = false`, `standalone enabled = true` →
`qualityOverrideActive()` false → `isEnabled()` true.

### Code (built + installed same session)

- `ui/viewmodel/DevMenuViewModel.kt`
  - New `DevMenuState.standaloneOverridden` field, initialised from
    `standalonePrefs.qualityOverrideActive()`.
  - Updated in `toggleStandalone()`, `toggleLossless()`,
    `toggleHiRes()`, `toggleAtmos()` so the UI stays truthful live.
- `ui/screens/DevMenuScreen.kt` (Standalone playback toggle subtext):
  - ON + overridden → *"ON but overridden — Lossless/Atmos tiers stream
    via the PC server. Turn the quality tiers off for on-device AAC"*
  - ON → *"Decode on this device — no PC required (AAC; lossless only
    from the on-device cache)"*
  - OFF → *"Stream through the PC server"* (unchanged)

The override behavior itself was **not** removed: with quality tiers ON
and a device profile, lossless-via-PC still (deliberately) wins. The
fix makes that visible instead of silent, and the phone is currently
set to the standalone side of the trade-off.

### Build + install

```bash
cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:assembleDebug   # BUILD SUCCESSFUL in 11s, 1 pre-existing Moshi/kapt warning
adb install -r android/app/build/outputs/apk/debug/app-debug.apk   # Success
```

App relaunched and running (pid 32306 at last check). Prefs survived
the reinstall (`-r` preserves data): standalone ON, quality tiers OFF,
server IP `http://192.168.0.6:3000/`.

### Verification (real play, after the prefs flip)

- Opened a song via deep link (`https://music.apple.com/us/song/1720332181`)
  — app was already on a Now Playing screen; the get-info sheet for the
  playing track (Bling-Bang-Bang-Born) read:
  - **Source: On-device (direct)**
  - **Codec: AAC, Bitrate: 275 kbps, Sample rate: 44100 Hz, Stereo**
- Server log for that play shows only app/canary calls around it
  (`/api/log` lines: `[EXO] state=READY … song=Bling-Bang-Bang-Born`,
  `[ACT] togglePlayPause…`, `[EXO] isPlaying=false pos=82412ms…`) —
  no `?q=atmos` / Hiro stream fetch for it.
- Caveats, honestly: (a) one later play in the log
  (`GET /api/stream/1720332181`, no quality param, AAC 277 kbps decrypt
  via the PC's `stream_decrypt.py`) shows the designed fallback —
  if the on-device source build fails (or a restore path picks proxy),
  the app falls back to the PC while it's reachable
  (`PlayerViewModel.kt` "standalone null, falling back to proxy").
  (b) Catalog/browse/library/ratings/profiles still go to the PC
  server even in standalone — that's by design ("server stays
  connected for browse/library/lyrics"); only the audio stream is
  on-device. Server must be up (or home/library served from cache)
  for browsing, but playback of a chosen track renders on-device.

## 6. Step 2 scoped: lossless without the PC (spike doc)

See `standalone-lossless-spike.md` for the full write-up. Summary:

- Already in the app (AAC half of the server port):
  `PlayerViewModel.decryptToFile()` — software Widevine CDM derives the
  content key on-device (`acquireWebPlaybackLicense`), `CencDecryptor`
  decrypts the whole fMP4 (`DECRYPT_IN_APP = true`). Plus cached-lossless
  replay: `buildStandaloneSource()` checks
  `cacheDir/lossless/<id>.flac|.m4a` first, so tracks fetched lossless
  via the PC once replay lossless with no PC.
- Missing (lossless half): Hiro's FairPlay ALAC/Atmos acquisition,
  invoked by the server as a subprocess
  (`server/src/providers/hiro.ts` → `hiro run <url> --quality atmos|hi-res|alac`).
  Measured footprint: `hiro` ~37k lines Python total (acquire core
  ~10.6k: `live`, `session`, `media_pipeline`, `classic`, `alac_repair`,
  `spc`, `subplayback`, `mux`, `mp4stream`, `ckc`, `crypto`) + `auth/`
  ADI/SAP provisioning ~7.4k + `kotone` dependency ~13k (MIT).
  Deps: `cryptography`, `httpx[http2]`, `loguru` — no compiled code in
  `hiro` itself, but `cryptography`/`cffi` are native.
- Blockers: (1) **Hiro is AGPL-3.0-only** — the subprocess boundary is
  deliberate; embedding/porting into a distributed APK is a license
  decision for the user. (2) ADI/device state on the PC
  (`/Volumes/DockerVM/recon/hiro-live/state`: `device.json`,
  `identity.json`, `store.json`, `session.json`, `fps_cert.der`) would
  need recreating/migrating on-phone; acceptance from a different
  device is untested. (3) ~31k lines to port to Kotlin, or embed
  CPython (Chaquopy) with Android wheels for `cryptography`.
- Recommended next step (pending user's license call): time-boxed
  spike — can `hiro run --quality alac` execute under embedded Python
  on Android at all (network + cryptography + httpx/http2 + state)?
  Only then scope a Kotlin port.

## 7. Current state snapshot (end of session)

| Thing | Value |
|---|---|
| Mac IP (en0) | `192.168.0.6` |
| Phone IP (wlan0) | `192.168.0.21` |
| App server IP (on phone) | `http://192.168.0.6:3000/` |
| Server | Running (`bun run start:standalone`, port 3000, `/health` → `{"ok":true}`; log captured at `/tmp/amtv-server.log` for that run — ephemeral) |
| App on phone | v2.0 debug, installed 20:01, includes the overridden-toggle fix |
| Standalone toggle | ON |
| Lossless / Hi-Res / Atmos | OFF (flipped this session; turn back on in Settings → PC lossless wins again, and the toggle will now say so) |
| Active profile | device `obersi@gmail.com` (`7fad374b-…51afd`) |
| 429s this session | 0 |
| `/api/stream` hits in captured server log | 14 total, all pre-fix quality/proxy plays except the one AAC fallback noted in §5 |

To stop the server again: kill the `start:standalone` bun process on
the Mac (it was started as a background job this session).
To restore PC-lossless behavior: Settings → turn Lossless (and/or
Hi-Res/Atmos) back ON; standalone toggle subtext will show the override.

## 8. Files changed this session

- Phone on-device prefs (via `adb`/`run-as`, no code): `pc_server_ip`
  → `192.168.0.6` form; `audio_quality_prefs.xml` all tiers → `false`.
- `android/app/src/main/java/com/applemusicktv/ui/viewmodel/DevMenuViewModel.kt`
  — `standaloneOverridden` state + updates in the four toggle handlers.
- `android/app/src/main/java/com/applemusicktv/ui/screens/DevMenuScreen.kt`
  — truthful Standalone subtext (3-way).
- `docs/ode/standalone-lossless-spike.md` — new: Hiro port scoping.
- `docs/ode/session-2026-12-14-phone-ip-standalone.md` — this file.
- Rebuilt `android/app/build/outputs/apk/debug/app-debug.apk` and
  installed to the phone (`adb install -r`, Success).

Nothing was committed. Working tree was already heavily modified
before this session (profile-switch/accent/lossless-cache work from
earlier sessions); this session's edits are only the files above.

## 9. Later same evening: Chaquopy/Hiro spike + mix-failure fallback

### 9a. Step-2 spike (can Hiro run on Android?) — PASSED, spike app removed
- Built a throwaway Chaquopy app (`docs/ode/spike-android/`, package
  `com.amtv.spike`, 21MB): Python 3.13.9 (Chaquopy 17.0.0, AGP 8.7.0,
  `arm64-v8a`), pip `cryptography`, `httpx[http2]`, `loguru`, plus the
  pure-Python `kotone` package copied in.
- On the phone (SM-S938B): AES-CBC roundtrip OK, httpx/h2/loguru/kotone
  imports OK. Then with the full `hiro` package copied in (2.7MB):
  `hiro.crypto`, `hiro.spc`, `hiro.ckc`, `hiro.live`,
  `hiro.subplayback`, `hiro.session`, `hiro.media_pipeline`,
  `hiro.alac_repair`, `hiro.cli` — **all import OK on-device**.
- Hiro acquire-path facts supporting the import path: current PC state
  is the `store`/Android profile (`Pixel 8`, `com.apple.android.music`),
  ADI android OTP (`auth/adi_core.generate_android_otp`) is pure
  protocol; Kotone is stdlib-only; muxer default `auto` = pure-Python
  first (ffmpeg only as fallback). `media_pipeline` uses `ctypes` only
  for `CDLL(None)` errno handling.
- The spike app was **uninstalled** from the phone at the user's
  request once proven (`adb uninstall com.amtv.spike` → Success).
  The spike project source remains in `docs/ode/spike-android/` for
  reuse when integrating Chaquopy into the main app.
- Still NOT done (next integration steps): Chaquopy in the main app
  build, on-device Hiro state (provision/login on phone, or test
  copying PC state), Kotlin↔Python bridge calling
  `Runtime.create(state).run(url, quality, out, embed_artwork=False, …)`,
  and an ALAC decode path on-device (server transcodes ALAC→FLAC with
  ffmpeg because TV/phone decoders lack ALAC; on-device equivalent is
  the next spike). AGPL-3.0 remains the distribution-time question.

### 9b. Mix-failure behavior (AutoMix keeps trying and failing)
- Problem (user report): a failing deck retries repeatedly; requested
  behavior: revert to the outgoing song with lyrics intact, retry later,
  or fall back to a plain crossfade.
- Found: abort pacing was only 1s between attempts, each attempt could
  burn a 15s pre-wait, cap was 2 attempts then hard cut; lyrics were
  only re-loaded when the display had flipped.
- Changed in `PlayerViewModel.kt` (+74/−12):
  - Retry pacing 1s → **8s** (`crossfadeLastAbortMs` gate).
  - At abort cap, instead of only marking skip: **one plain-crossfade
    fallback** is armed for the pair — proxy deck (`cfStandalone=false`),
    no tempo-lock/planner (`amOn=false`, `mixPlan` skipped, plain
    `crossfadeDurationMs` fade). If that also aborts, it disarms.
  - All three abort paths (cfExo error, pre-wait timeout, standalone
    source failsafe) now **re-assert outgoing lyrics/motion**
    (`loadLyrics`/`loadMotion` when flipped or lyrics empty) and clear
    `crossfadeActive`.
  - Fallback/abort state clears on any fresh selection
    (`playQueueItem`), so AutoMix retries cleanly next transition.
- Built (`assembleDebug` SUCCESS) and installed to **Fire TV**
  (`192.168.0.13:5555`, AFTKM/karat, app update 20:21, launches clean,
  pid 7007, no FATAL) and to the phone (update 20:22).

### 9c. Older-device viability of the Chaquopy/Hiro import path
- Hard floor: Chaquopy needs minSdk 21+ (app already 23); tested ABI is
  `arm64-v8a`. Older 32-bit sticks need `armeabi-v7a` wheels
  (Chaquopy/`cryptography` provide them, but each added ABI grows the
  APK; spike was 21MB for one ABI incl. cryptography+httpx+h2).
- Runtime cost: Python + cryptography working set is tens of MB of RAM;
  AES is native (fast), the slow pure-Python parts are muxing/ALAC
  repair — expect noticeably longer acquires on Stick Lite/older
  Fire TV hardware vs the 11s PC server, and thermal throttling on
  long background prefetch queues. Stick 4K-class (the TV here) and
  modern phones are fine.

## 10. Step-2 spike 3: real ALAC acquire on the phone — WORKED
- Extended spike to call `Runtime.create(state, store_state=state).run(url, "alac", out, store_state=state, embed_artwork=False, fetch_lyrics=False, save_sidecars=False, overwrite=True, muxer="none")` for track 1720332181, using the PC's Hiro state (device/identity/session/store/fps_cert) copied to the phone.
- Gotchas found/fixed along the way: Chaquopy spike needed the Kotlin plugin + JVM target 17; `run-as` cannot read `/sdcard` (scoped storage) nor redirect into app cache — state was bundled as spike-APK assets and copied in-app at startup (test build only), then deleted.
- Store-profile error resolved: the CLI defaults `store_state` to the same state dir; passing it explicitly (create + run) is sufficient — there is no separate native backend, `port` is the only backend and is pure Python.
- **Result:** on-device acquire completed (took >120s on the phone vs ~11s on the PC; most time is download + pure-Python mux/ALAC repair). Output `1-01 Bling-Bang-Bang-Born.m4a`, 38,122,102 bytes. Pulled and probed on the Mac: **codec=alac, sample_rate=48000, bits_per_raw_sample=24, bit_rate=1812619** — true lossless, acquired and decrypted entirely on-device. Summary reported `alac_repair` stats, `verification.ok`, variant `…_audio_en_gr2304_alac.m3u8`.
- Cleanup done: spike app uninstalled from the phone; bundled state assets deleted from the spike project; `/sdcard/hiro-spike-state` and `/tmp/hiro-spike-state` removed. Spike source (minus secrets) remains in `docs/ode/spike-android/`.
- Remaining to integrate into the main app: Chaquopy in the main build (plugin, python sources = hiro+kotone, pip cryptography/httpx/loguru), on-device state provisioning/login flow (no asset bundling), Kotlin bridge (background thread, progress/result callback into PlayerViewModel's standalone source builder), ALAC decode path for playback (ExoPlayer/MediaCodec/FFmpeg renderer support for ALAC on phone+TV — next spike, the server currently transcodes to FLAC for this reason), cache management for ~36MB/file lossless downloads, AGPL decision for distribution.
- Owner decision (2026-12-14): ship the embedded-Python (Chaquopy) integration first since it is proven end-to-end on-device; full Kotlin-native rewrite of the Hiro/Kotone acquire path is the follow-up phase after that ("full kotlin build").

## 11. Kotlin-native rewrite progress (same day, later)

Embedded Python (Chaquopy) removed from the app at owner's request
("get rid of the entire python"); Python sources kept only as porting
reference in docs/ode/python-reference/ (not shipped). APK back to 23MB.

Ported to Kotlin in android/app/src/main/java/com/applemusicktv/hiro/,
each verified byte-identical against Python-generated vectors
(KotlinPortVectorsTest, all green):
- Errors, Crypto (AES/SHA/HMAC), Identity + GuidF1 (8.9k-line AST
  transpilation of kotone/_guid_f1.py, chunked for JVM method limits;
  generator in docs/ode/transpile_guid_f1.py)
- SessionKey (D-function/S-box, generated by docs/ode/gen_sessionkey.py),
  Tllv (SPC stream builder/parser, 4528B vector hash-exact)
- Ckc (CKC parse/wrap/unwrap), SpcContainer (DER split, cert leaf,
  RSA-OAEP-SHA256, SPC v2 build/parse, SPC v3 + manual AES-CMAC)
- Fields (ExtDeviceAuth body), MovieId (KDGenMovieId MT variant)
- PyRandom (CPython MT19937 init_by_array/getrandbits), DeviceAuth
- Options (TLLV presets/transform), Generator (seeded SPC generation,
  windows v3 video alignment) — seeded vectors hash-exact

Also fixed in the app: uploaded/iTunes-Match songs no longer fall back
to catalog-copy search (which could substitute a remix); catalog
search now requires exact title + duration match.

Remaining for native lossless playback: ADI provisioning + store
login (auth/), HTTP session (session.py), subplayback acquire
(live.py), media pipeline (decrypt/ALAC repair/mux), playback wiring.

## 12. Native acquire wiring (2026-12-15)
- Ported: M3u8, Mp4 (CBCS decrypt/strip), MediaPipeline (sequential), LiveAcquire, JsonLite, SapDriver, Profile, Store, NativeHiro facade, OkHttpHiroHttp + NativeHiroProvider.
- PlayerViewModel: useStandalone() now also true when standalone raw ON + quality tiers ON + NativeHiro hasSessionCached(); buildStandaloneSource fires a NON-BLOCKING background native acquire (cacheDir/lossless/<id>.m4a) before the Widevine MUT path; failure logs HIRODL and falls back to MUT AAC. PC proxy path untouched when standalone toggle is off.
- Fallback chain per owner: native lossless -> MUT AAC. (PC /api/stream remains only for the existing non-standalone mode.)
- ALAC repair SKIPPED for now: phone-acquired ALAC file ffprobe-decodes clean (48k/24, exit 0). Revisit if playback artifacts appear.
- Defrag/faststart SKIPPED: output is fragmented MP4 (init stripped + decrypted segments), playable by ExoPlayer.
- Environment issues found: /Volumes/DockerVM (PC Hiro venv+state) unmounted mid-session; PC server detached process still answers /health but its hiro subprocess path is gone. Fire TV adb now 'unauthorized' (needs on-screen OK press).
- Installed on phone (2026-12-15 00:02, 24MB APK), launches clean; deeplink VIEW opens app, restored song paused at 32s with buffer, MUT path intact. Native acquire dormant until an on-device session exists (login UI not yet built; PC state copy test blocked by DockerVM).

## 13. Native acquire wiring + Fire TV test (2026-12-15 00:xx)
- Kotlin modules added: M3u8, Mp4 (CBCS decrypt/strip), MediaPipeline (sequential), LiveAcquire (dispatch/lease/SPC→CKC), NativeHiro facade.
- Full unit suite green.
- Fallback chain per owner spec: native -> MUT AAC; PC proxy only when standalone toggle OFF (useStandalone = rawEnabled || !serverReachable).
- playSong() deeplink path fixed to take standalone branch like playQueueItem (was always proxy).
- DevMenu Audio Quality: native sign-in fields (email/password/2FA) -> NativeHiro.login (provisions ADI on first login).
- Verified on Fire TV: deeplink play -> [AMCENC] on-device decrypt, ZERO new /api/stream hits. Native lossless dormant until on-device login (no hiro-state on TV; DockerVM volume hosting PC state is unmounted, server hiro subprocess currently broken - AAC ladder on server still works).
- TV storage was full; cleared regenerable clear_*.mp4 decrypt cache (184MB -> 39MB) to install.
