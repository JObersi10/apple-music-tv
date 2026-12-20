# Hiro research: pure-Python FairPlay playback stack

Date: 2026-12-14. Research only, in Docs. No Hiro login was
performed for this note; the spare account and the stopped
wrapper container were not touched. Test venv lives on SABRENT
at /Volumes/DockerVM/recon/hiro-venv (40 MB).

## What Hiro is

SyngUp/Hiro: pure-Python media key acquisition and sample
decryption toolkit for Apple Music (songs, albums, playlists,
music videos, radio), with selectable tiers: alac (default),
hi-res, atmos, ac3, aac, plus exact HLS GROUP-ID selection.
Verified locally: pip install into a fresh venv took ~15 s
(cryptography, httpx[http2], loguru, kotone from GitHub);
`hiro doctor` and `hiro doctor --selftest` pass on this Mac;
playback sources enhanced-hls and subplayback both report
available; FPS key source ready (kotone present, cert bundle
auto-fetch from the same skdtool_2021 URL probed earlier).

## Architecture (module map)

- `hiro/auth/` ADI + SAP reimplementation: adid device
  provisioning/arithmetic/MAC/state, SAP signing/session,
  store tables. Creates a persistent local device identity
  (state/) that registers as an Apple device for the account.
- `hiro/subplayback.py`: legacy iTunes-store subscription
  playback lease over HTTP. Builds signed sbsync packets
  (sync types for track dispatch and lease start/renew/stop),
  POSTs subPlaybackDispatch as plist via the store bag
  (init.itunes.apple.com/bag.xml), validates lease documents
  (duration, offline slot, key bag), extracts playlist URL
  and content key. This is the surface that yields ALAC:
  it is the old iTunes download/stream lease system, not
  the AMP webPlayback surface (AAC-only) and not wrapper
  PurchaseRequest (which fails on our arm64 native worker).
- `hiro/spc.py` + `ckc.py`: FairPlay SPC v3 construction
  (TLLV containers, CMAC key derivation via SyngUp/Kotone)
  and CKC parsing/unwrapping (slabs, extended keys).
- `hiro/crypto.py`: AES ECB/CBC primitives on cryptography.
- `hiro/media_pipeline.py`: HLS segment fetch, MP4 fragment
  parsing (tenc entries), per-sample decryption, defrag/
  faststart mux to playable M4A. Optional pycryptodome
  fast-aes extra; ALAC damaged-frame repair pass included.
- `hiro/classic.py`: separate Classic (iTunes file) key
  derivation/decryption path.
- `hiro/tokens.py`: developer-token scraping from
  music.apple.com JS, same trick as our server auth.ts.

## Why this matters for Apple Music TV

Wrapper-v2's failure was native: Linux namespaces, Android
rootfs, arch-specific capture layouts, opaque PurchaseRequest
errors. Hiro has none of that surface. It runs anywhere
Python >=3.10 runs (verified: this Mac, python 3.14 venv),
40 MB installed, no VM/kernel/native libs. If its
subplayback lease works against current Apple servers with
a subscribed account, the proxy design simplifies to:
Bun server (existing) calls a small Python sidecar (Hiro
library or CLI with reused session) for playback lease +
key acquisition + segment decryption, then serves cleared
MP4 to the Fire TV app exactly like today's ctrp pipeline.
The section-7 toggle/fallback design is unchanged: Hiro
provider first when toggle on, AAC ctrp always behind it.

## Costs and caveats

- License: AGPL-3.0-only (SyngUp/Kotone terms to check
  separately). Running Hiro as a separate sidecar process
  for personal use is the cleanest posture; copying its
  code into a distributed combined app would trigger
  copyleft. Keep it a subprocess boundary.
- Device slots: each Hiro device identity consumes one of
  the account's limited device slots (README documents
  slot listing/unbinding with cooldowns). Spare account
  only, and budget its slots like the wrapper session.
- Auth: store-password login flow, trusted-device 2FA,
  session persisted in state/session.json. Same spare
  account dance as wrapper, minus native dialog bugs.
- Brittleness: ADI/SAP/store tables are versioned against
  Apple's store protocol; server-side changes can break
  it independently of any local environment. Upstream
  test suite includes oracle/live auth tests, but only a
  logged-in run proves current server acceptance.
- This is a downloader-shaped tool (saves files). Using
  it inside a playback proxy is a personal-use gray area
  under Apple's terms; keep scope to the user's own
  subscription playback, no redistribution.

## Proposed next experiments (need user go-ahead)

1. `hiro device new` locally (no server contact), inspect
   generated identity files with `hiro device verify`.
2. Spare-account `hiro login` (user enters password/2FA
   locally; container-side equivalent of wrapper login).
3. `hiro run <Hotel California URL> --list-variants`:
   confirm alac/atmos GROUP-IDs actually offered to this
   account/storefront through subplayback/enhanced-hls.
4. One-track alac run into SABRENT test folder; compare
   ffprobe codec/rate/duration against the ctrp AAC
   reference from the existing proxy archive.
5. Only then: sidecar integration design in the main
   guide (provider seam, per-codec cache keys already
   specified there).

## 6. Experiments run 2026-12-14 (no account contact)

- Installed Hiro into /Volumes/DockerVM/recon/hiro-venv
  (40 MB on SABRENT). `hiro doctor` and `--selftest` pass.
- `hiro device new` with a placeholder username generated a
  local identity (8 KB state) AND completed anonymous
  machine provisioning live: GET init bag.xml 200, GSA
  lookup 200, POST MidService/startMachineProvisioning 200,
  POST auth otp/finish 200. No credentials were sent and
  no account device slot is consumed by this step alone;
  slot consumption happens at account login/binding.
  Identity files hold metadata only in device.json and
  identity.json (android_id, guid, device_id, storefront,
  local_user_hash, platform, user_agent, state).
- Synthetic EC-3 test (ffmpeg-generated 6 s 48 kHz stereo
  E-AC-3 MP4) pushed to the Fire TV and opened with the
  stock Videos player: inconclusive. The Amazon player
  loops video-codec queries on an audio-only file and
  never reaches audio decode logging. The real decode
  test must go through the Apple Music TV app player
  (Media3) or a standalone MediaCodec harness; the
  device-side decoder inventory (c2.dolby.eac3.decoder,
  hw, 8 ch, 48 kHz) remains the capability evidence.

## 7. Live test results (2026-12-14, spare account)

- `hiro device new` + `hiro login` (store-password, 2FA):
  session valid, storefront 143441-1,31.
- First lease dispatch rejected: failureType 3058 device
  limit (account at 10/10 slots). Freed one slot by
  unbinding slot 5 (samsungSMS911B-named generated
  identity, 2026-08-18, user-confirmed). Quest 3 slot and
  all real devices untouched. Slots back to 9.
- `--list-variants` Hotel California via subplayback:
  13 variants including hi-res ALAC 192/24 (5439 kbps),
  ALAC 48/24 (1798 kbps), Atmos 2768 (771 kbps) and
  Atmos 2448 (450 kbps). This surface offers ALAC
  directly, unlike every AMP surface probed before.
- One-track Atmos acquisition (--quality atmos): FPS
  certificate fetched, dispatch ok, selected atmos-2768,
  27 segments, 2 content keys acquired, cleared M4A
  written to SABRENT test folder (36.8 MiB).
  ffprobe: eac3 (ec-3), 768000 bps, 48000 Hz, 5.1(side),
  duration 391.38 s. Acquisition+decrypt verified.
- Client decode on Fire TV still untested (needs app
  integration or MediaCodec harness; stock Videos app
  inconclusive for audio-only files).

## 8. Implementation status (same day, later)

- Server: multi-profile store + Hiro provider + toggle/quality
  negotiation implemented and live-tested (Atmos serve 206 with
  `X-Served-Codec: atmos`, probe `eac3,48000,768000`; AAC fallback
  untouched). Device-login job API validated for error cases;
  its live 2FA path is NOT yet exercised against Apple.
- Android: Audio Quality settings category (separate Lossless /
  Hi-Res / Atmos toggles), account switcher dialog + top-bar
  account icon, onboarding device sign-in option, served-codec
  badge, standalone yields to quality proxy when a device
  profile is active. `:app:assembleDebug` BUILD SUCCESSFUL.
- NOT done: installing the APK on the Fire TV or any live
  end-to-end TV playback (needs user's install go-ahead);
  on-device native FairPlay remains impossible, so standalone
  lossless/Atmos still arrives as cleared files via the proxy.
