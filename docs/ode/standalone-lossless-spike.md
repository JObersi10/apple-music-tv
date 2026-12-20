# Spike: lossless standalone on-device (bring Hiro into the app)

Date: 2026-12-14. Question: step 1 (PC server serves lossless via Hiro) is
done — can step 2 move that into the Android app so the PC is not needed?

## What exists today

| Path | Where decryption happens | Codec | PC needed? |
|---|---|---|---|
| Proxy lossless | PC: Hiro acquires + decrypts FairPlay ALAC/Atmos, ffmpeg ALAC->FLAC | FLAC/EAC3 | Yes |
| Proxy AAC | PC: `stream_decrypt.py` Widevine decrypt of web-playback HLS | AAC 277 kbps | Yes |
| Standalone (in-app) | Phone: `PlayerViewModel.decryptToFile` — software Widevine CDM (`media/widevine/`) derives the key via `acquireWebPlaybackLicense`, `CencDecryptor` decrypts the whole fMP4 on-device (`DECRYPT_IN_APP=true`) | AAC ~275 kbps | No (playback stream) |
| Standalone cached lossless | Phone: `buildStandaloneSource` first checks `cacheDir/lossless/<id>.flac|.m4a` (files fetched via proxy earlier) | FLAC/Atmos file | No, after first proxy play |

So the AAC half of "server stuff in the app" is already ported. The missing
half is Hiro's FairPlay ALAC/Atmos acquisition, which is a different system:
device identity + ADI provisioning, Android-native store login, FPS/SPC ->
CKC license exchange, FairPlay sample decryption, ALAC repair, MP4 mux.

## Hiro footprint (measured on this Mac, venv on DockerVM volume)

- `hiro` package: ~37k lines of Python total; the acquire path core is
  `live` 3005 + `session` 1477 + `media_pipeline` 1108 + `classic` 1555 +
  `alac_repair` 1408 + `spc` 529 + `subplayback` 413 + `mux` 315 +
  `mp4stream` 243 + `ckc` 156 + `crypto` 96 (~10.6k lines), plus `auth/`
  (ADI/SAP provisioning) ~7.4k lines.
- `kotone` (git dependency, MIT): ~13k lines; `spc`/`ckc` largely delegate to it.
- Runtime deps: `cryptography`, `httpx[http2]`, `loguru`, optional
  `pycryptodome`. No compiled extensions in `hiro` itself, but
  `cryptography`/`cffi` are native wheels.
- PC state that would have to be recreated or migrated on-phone:
  `device.json`, `identity.json`, ADI `store.json`, `session.json`,
  `fps_cert.der` (`/Volumes/DockerVM/recon/hiro-live/state`).

## Blockers / constraints

1. **License:** Hiro is `AGPL-3.0-only`. The server deliberately keeps it
   behind a subprocess boundary (`server/src/providers/hiro.ts` comment).
   Embedding or porting it into a distributed APK makes the app an
   AGPL derivative (source disclosure). Kotone is MIT. Needs a decision
   before any code moves.
2. **ADI provisioning** is device-stateful (provisioning tables/messages in
   `hiro/auth/`); copying the PC's state files to the phone may or may not
   be accepted by Apple's servers from a different device/IP — untested.
3. **Port size:** a Kotlin rewrite of the acquire path is roughly
   25-30k lines of Python-equivalent logic (Hiro core + Kotone + ADI).
   Embedding CPython (e.g. Chaquopy) avoids the rewrite but adds a large
   native runtime + `cryptography` Android wheels and the same AGPL issue.

## Recommended order

1. (Done interim) Make standalone AAC actually engage when its toggle is on:
   Settings now shows when the quality tiers override it; turning
   Lossless/Hi-Res/Atmos off renders on-device AAC with no PC stream
   (verified 2026-12-14: Now Playing info "Source: On-device (direct),
   AAC 275 kbps"; PC only sees catalog/profile/log calls).
2. Decide the AGPL question with the user before any Hiro code moves.
3. Spike (time-boxed): try copying Hiro state to a desktop-emulation or
   Chaquopy hello-world to learn whether `hiro run --quality alac` can
   execute on Android at all (network + cryptography + httpx/http2).
   Only if that passes is a Kotlin port worth scoping module by module.
4. Lossless-cache replay (already shipped) remains the practical
   PC-free lossless path for tracks played once via the proxy.
