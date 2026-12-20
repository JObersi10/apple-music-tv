# Third-Party Notices

Apple Music TV is licensed under **GPL-3.0** (see [LICENSE](LICENSE)). It uses the
third-party projects listed below. Each retains its own license; those licenses
apply to those components, not to the rest of this project.

## Adapted code

- **Hiro** — AGPL-3.0-only — https://github.com/SyngUp/Hiro
  Apple Music store (FairPlay) authentication and lossless/Atmos acquisition
  (ADI provisioning, SAP signing, store login, subplayback lease, CBCS decrypt).
  Two uses in this repo: (1) `server/` runs it as a separate Python subprocess
  sidecar (`server/src/providers/hiro.ts`) — that process boundary is unchanged;
  (2) the on-device Kotlin port (`android/app/src/main/java/com/applemusicktv/hiro/`,
  plus `NativeHiro`/`OkHttpHiroHttp`) is a port/transpilation of the Python
  reference (snapshot kept in `docs/ode/python-reference/`, **not** shipped in the
  APK). Because (2) is derived code combined into this GPL-3.0 app, treat the
  ported files as AGPL-3.0 (GPL §13 combining, as with spicy-player below) and
  make a distribution/source-disclosure decision before redistributing — see
  `HANDOFF_CLAUDE.md` ("Third-party implementations").
- **Kotone** — AGPL-3.0-only — https://github.com/SyngUp/Kotone
  Hiro's SPC/crypto companion library: GuidF1 identity derivation, SPC session
  key / D-function, TLLV stream build, CKC wrap/unwrap, device-auth fields.
  Ported to Kotlin in the same `hiro/` package (`GuidF1*`, `SessionKey`,
  `Tllv`, `Ckc`, `SpcContainer`, `Generator`, `DeviceAuth`, `Fields`,
  `MovieId`, `PyRandom`). Same licensing posture as Hiro above.
- **gamdl** — MIT — https://github.com/glomatico/gamdl
  The server-side Apple Music CENC decryption workflow (Widevine license
  acquisition via Apple's `acquireWebPlaybackLicense` endpoint, PSSH
  reconstruction, and `mp4decrypt` handoff) was adapted from gamdl. See
  `server/get_key.py`, `server/stream_decrypt.py`, and `server/ref_key.py`;
  those scripts also import gamdl's `WVD` device at runtime. The on-device Kotlin
  port (`AppleMusicDrmCallback`, `AppleDirectClient`) follows the same license
  approach using Android's native MediaDrm.

## Runtime dependencies

- **pywidevine** — GPL-3.0 — https://github.com/devine-dl/pywidevine
  Widevine CDM used by the Python decryption scripts to obtain content keys. Its
  copyleft license is the reason this project is distributed under GPL-3.0.
- **Bento4 / mp4decrypt** — GPL-2.0 or commercial — https://github.com/axiomatic-systems/Bento4
  External binary invoked to remove CENC encryption from decrypted audio.
- **FFmpeg** — LGPL-2.1+/GPL — https://ffmpeg.org
  External binary used to remux/transcode audio on the server, and via the Media3
  FFmpeg decoder extension on-device.
- **AndroidX, Jetpack Compose, Media3 (ExoPlayer)** — Apache-2.0 — https://developer.android.com/jetpack
  UI toolkit (Compose for TV) and media playback stack for the Android/Fire TV app.
- **Hilt / Dagger** — Apache-2.0 — https://dagger.dev/hilt
  Dependency injection for the Android app.
- **OkHttp, Retrofit, Moshi** — Apache-2.0 — https://square.github.io/okhttp
  HTTP client, REST layer, and JSON parsing for the Android app.
- **Coil** — Apache-2.0 — https://coil-kt.github.io/coil
  Image loading for artwork on the Android app.
- **Hono** — MIT — https://hono.dev
  Web framework for the optional PC proxy server.
- **@syncfm/applemusic-api** — MIT — https://github.com/syncfm/applemusic-api
  Apple Music web-API client used by the proxy server for search and catalog calls.
- **axios** — MIT — https://github.com/axios/axios
  HTTP client used by the proxy server.
- **httpx** — BSD-3-Clause — https://www.python-httpx.org
  HTTP client used by the Python decryption scripts.

## Data sources

- **Apple Music** — https://music.apple.com
  Provides all catalog content, artwork, editorial data, and primary lyrics. This
  project is not affiliated with or endorsed by Apple. You must bring your own
  Apple Music subscription; streams are decrypted locally for personal playback only.
- **LRCLIB** — https://lrclib.net
  Community lyrics database used as the line-synced lyrics fallback when Apple has
  no timed lyrics for a track.
- **Spicy Lyrics** — https://spicylyrics.org (API) / https://github.com/Spikerko/spicy-lyrics
  Primary lyrics source (word-synced, aggregates Apple Music + community uploads).
  Requires a free key from https://developers.spicylyrics.org .
- **spicy-player** — https://github.com/TheX24/spicy-player — **AGPL-3.0**
  The anonymous Spotify-search → Spicy lyrics lookup and the "Lyrics Renderer v2"
  Canvas renderer (spring physics, gradient wipe, romanization) and the "lavalamp"
  dynamic background are ported/adapted from this project. Ported files
  (android/app/src/main/java/com/applemusicktv/lyrics/spicy/**) remain under the
  GNU AGPL-3.0; GPL-3.0 §13 permits combining AGPL-3.0 and GPL-3.0 works.
