# Actually playing the FairPlay assets — deep dive

_2026-12-14, in `docs/ode/`. Builds on `inspiration-and-implementation-guide.md`
sections 4-7 and the probe data in `probes/` (`segment-results.json`,
`assets2-results.json`, `assets3-results.json`, `fairplay-results.json`)._
_This doc describes playback architecture and feasibility only. It does not
document key-extraction or sample-decryption internals._

## 1. What the FairPlay asset actually is (measured live)

From `probe_fairplay.py` against this account (Hotel California, `30:cbcp256`):

```
#EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://itunes.apple.com/afs_<adamId>_31_a_/v4/...",
KEYFORMAT="com.apple.streamingkeydelivery",KEYFORMATVERSIONS="1"
#EXT-X-MAP:URI="mzaf_A<adamId>.cmhq.aac.wa.mp4",BYTERANGE="974@0"
#EXT-X-TARGETDURATION:10   (40 segments)
```

- Same AAC encode as the Widevine `ctrp256` rendition (~267 kb/s LC AAC,
  44.1 kHz — ffprobe of the fetched MP4 objects, identical sizes for
  `cbcp`/`ibhp`). The flavor only changes the DRM packaging.
- `/v1/play/assets` also returns, per asset: `fairPlayKeyCertificateUrl`
  (`https://s.mzstatic.com/skdtool_2021_certbundle.bin`, public,
  2,598 bytes, HTTP 200), `keyServerUrl` and
  `widevineKeyCertificateUrl` (both host `play.itunes.apple.com`).
- The enhanced-HLS Atmos variants (`ec-3`, ~770/450 kbps) use the **same**
  FairPlay key format (`SAMPLE-AES` + `skd:`), just different content ids.
  So one FairPlay playback path covers AAC, Atmos, and (via wrapper) ALAC.

## 2. What "playing FairPlay" means mechanically

High level, the standard FPS (FairPlay Streaming) dance, which every real
player (Apple's apps, the official Android app's native libraries, and the
wrapper ecosystem below) performs in some form:

1. Player reads the `skd:` content id from the playlist key line.
2. Apple's FairPlay library, using the public cert bundle above, produces an
   **SPC** (Server Playback Context) bound to that content id and to the
   signed-in account/session.
3. SPC is POSTed to Apple's license server (`keyServerUrl` host); the reply
   (CKC) is handed back to the same library.
4. The library yields decryption capability for that content/session epoch;
   sample decryption happens inside that library (or a context it exports),
   never by exposing a reusable plaintext key to the app layer.

Consequences that shape the whole design:

- There is no "just hand ExoPlayer the `skd:` URL" option on Android:
  Media3 has no FairPlay DRM scheme. Fire TV can only play these assets if
  something else performs steps 2-4 and serves cleared media (proxy), or if
  Apple's own Android libraries run on-device (Option A below).
- A FairPlay session is **not** your catalog MUT. Every working
  implementation maintains a second, account-login-based session with its
  own device identity, lease/epoch lifecycle, and 2FA handling.
- The cert bundle being public (step 1 input) is the only public piece;
  SPC/CKC exchange requires the authenticated session from step 2.

## 3. The three real paths for Apple Music TV

### A. On-device native FairPlay (archive Option A) — hardest

Run Apple's Android `.so` libraries inside the Fire TV app. Already audited
in `docs/lossless-work-archive-2026-12-10.md` section 3 (Kapple_Music audit):
the libs are mangled C++ for the official app's Java layer (not JNI), need a
native bridge plus package-identity/sandbox behaviour that is unproven on
Android 11, and cost ~65 MB against ~100 MB free on-device (the Dec-10
install already needed `pm trim-caches`). Expected wall: Phase 1 (libs even
initialising outside the official app). Verdict unchanged: don't start here.

### B. Proxy-host FairPlay session (archive Option B) — the practical one

The Mac proxy performs the session; the Fire TV keeps playing plain MP4
exactly as today. Two current incarnations:

**B1. wrapper-v2 (glomatico/wrapper-v2, researched 2026-12-14).**
Self-hosted server (Rust supervisor + native C++ worker, Docker):

- It maintains the Apple session itself: login + 2FA challenge, cached
  session restore, persistent device identity (random 64-bit Android ID +
  native worker device hash, stored in its session volume), worker
  recycling/recovery. Endpoints include `GET /session`,
  `POST /session/login|challenge|restore`, `GET /session/credentials`,
  `GET /playback`, and `GET /context` (alias `GET /key?adamId&uri`).
- **It does not decrypt media.** Per its README: decryption is client-side.
  What it exports is a **Temari-compatible context** per media/key URI;
  the client (GAMDL's Rust `_ammuxer`, or in your architecture a successor
  to `stream_decrypt.py`) decrypts samples with that context. GAMDL's
  client validates: context supported, format `temari`, decryption mode
  `client_side`, architecture profiles `x86_64`/`arm64`.
- Playback/context requests are serialized through a single native worker
  (`503 worker_busy` under concurrency; eligible requests retried after
  planned worker recycling). For your proxy that means FairPlay fetches
  queue where Widevine fetches currently parallelise — the existing
  abort-background-jobs sweep needs a wrapper-aware variant.
- Verified upstream on **x86_64** (clean Docker install, login/2FA,
  playback, `/key` all exercised). **ARM64 profiles exist but are explicitly
  unvalidated** end-to-end upstream. Your Mac is Apple Silicon: expect to
  run the x86_64 image under emulation or find the ARM profile breaking —
  this is the first thing to spike.
- Security posture from its README: API has no auth/TLS and
  `/session/credentials` returns sensitive material — bind loopback only,
  treat the session volume like a credential store, don't publish the image
  (it embeds extracted Apple libraries).

**B2. Kapple_Music (audited Dec-10, archive section 3).** Linux x86_64
Electron+Go client that loads Apple's Android libraries in-process under
libhybris and decrypts CBCS in Go. Same session shape as B1, more code to
own, no play reporting. Wrapper-v2 supersedes it for proxy use.

### C. Stay on Widevine ctrp (today) — the fallback that must remain

`28:ctrp256` via your current pipeline. This is section 7's fallback rung
and the default with toggles off. FairPlay work must never regress it.

## 4. How B1 slots into your proxy (sketch, behind the section-7 toggle)

1. Server master switch + client toggles as already designed (guide section 7).
2. New provider rung between "requested rendition" and today's ctrp path:
   wrapper `/playback` for the ADAM id -> master playlist -> select variant
   by audio group (`audio-atmos-*` for Atmos; wrapper masters are GAMDL's
   source for ALAC groups) -> `GET /key?adamId&uri=<skd uri>` context ->
   decrypt-to-cache in the proxy -> serve cleared MP4 to ExoPlayer as today.
3. **Smoke-test order matters:** first FairPlay target should be `cbcp256`
   AAC (same encode you already serve via ctrp — success is verifiable
   against a known-good reference via your existing size/duration
   validation), then Atmos `ec-3`, then ALAC. Do not start with Atmos.
4. Cache cleared renditions per codec (already designed); never cache
   contexts or session material outside the wrapper's own volume.
5. Client decode unchanged for AAC/Atmos-cleared files (Media3 passthrough
   for EC-3 where the sink supports it); ALAC decode probe still owed
   (archive section 3, Phase 3 of the guide).

## 5. Phases / kill criteria for the FairPlay track

- **F0 (done):** surface mapping — `cbcp256` key format, cert bundle,
  enhanced-HLS Atmos variants, no ALAC in direct surfaces (probes in this folder).
- **F1:** wrapper-v2 runs on this Mac (x86_64-under-emulation or ARM profile):
  `/session` healthy after a **spare-account** login+2FA; persistent identity
  survives restart. Kill: native worker won't run on Apple Silicon at usable speed.
- **F2:** one FairPlay AAC track end-to-end behind the toggle: wrapper
  playback + context -> cleared MP4 that ffprobes as AAC LC with duration
  matching the ctrp reference. Kill: context/decrypt mismatch or worker
  serialization makes normal skip behaviour unusable.
- **F3:** Atmos `ec-3` variant through the same path; badge + passthrough
  only where the HDMI chain sinks it.
- **F4:** ALAC via wrapper master (audio groups `audio-alac-*`), gated on
  the on-device ALAC decode probe.
- **F5 (optional, likely never):** on-device Option A. Only if B1 dies and
  the appetite for a ~6-10 session native project still exists.

## 6. Risks specific to FairPlay playback

- **Account/session risk:** a second login track (password + 2FA) with
  lease/epoch churn; use a spare account, never persist/log the password
  (wrapper keeps it server-side; your proxy should only ever hold the
  wrapper's local credentials endpoint access, loopback-only).
- **Serialization:** single native worker + `503 worker_busy` vs your
  current parallel-prefetch model; design the queue before F2.
- **ARM64 Mac:** wrapper-v2's ARM64 profile is present but upstream-unvalidated;
  x86_64 emulation of a native FairPlay worker is the open question F1 answers.
- **Redistribution:** wrapper Docker images embed extracted Apple libraries;
  keep private, never commit session volumes, `.env`, or logs with session data.
- **Copyright/ToS:** personal-subscription playback in your own home only;
  cleared files are playback cache, not a library to share or keep beyond
  the existing cache policy.

Sources: `probes/fairplay-results.json`, `probes/assets2-results.json`,
`probes/assets3-results.json`; glomatico/wrapper-v2 README + `src` client
validation in gamdl `api/wrapper.py`; glomatico/gamdl `media/song/stream.py`
(origin order `WRAPPER_HLS` -> `ASSET_ENHANCED_HLS`, audio-group matching);
`docs/lossless-work-archive-2026-12-10.md` section 3; `temp/extras.md` S9.

## 7. Verified 2026-12-14 (hands-on, read-only)

Sure (measured, not assumed):

- `/v1/play/assets` enhancedHls with existing MUT+bearer returns Atmos
  variants (`ec-3` ~770k + ~450k, FairPlay `skd:`) for Atmos-trait
  tracks; no ALAC audio group in enhanced, standard (no-profile), or
  webPlayback surfaces. ALAC = wrapper path only.
- Fire TV (karat, Android 10) `dumpsys media.player`: **no ALAC MediaCodec
  registered at all**; `c2.dolby.eac3.decoder` present (hardware,
  vendor, max 8ch, 48 kHz), plus AC-3/AC-4 decoders, software FLAC.
- The app already bundles `media3-ffmpeg.jar` and references
  `FfmpegAudioRenderer` (`PlayerViewModel.kt`), i.e. an in-tree ALAC
  decode path exists — runtime `FfmpegLibrary.isAvailable()` still to
  confirm on-device during F2.

Blockers that need the user (cannot be probed without them):

- **Container runtime:** no Docker/Colima/Podman on this Mac today.
  wrapper-v2's `tools/build-docker.sh` takes host arch from `uname -m`
  (arm64 here -> `linux/arm64`) and requires a pinned Apple Music
  APK/APKM supplied privately as a BuildKit context. ARM64 profile is
  upstream-unverified end-to-end.
- **Spare Apple Account + 2FA** for the wrapper login/session (F1).
  Password must never touch this repo or logs; wrapper keeps it in its
  own session volume, loopback-only API.

Until those two are supplied, every other FairPlay question on the
critical path is answered: listing yes (assets endpoint), ALAC direct
no, client decode path yes-via-FFmpeg (ALAC) / hw E-AC3 (Atmos core),
session/context model documented above.

## 12. F2 smoke test result (2026-12-14): login yes, playback no (arm64)

Spare-account login succeeded (202 -> challenge -> authenticated,
storefront `143441-1,31`). `GET /session/credentials` exports
`dev_token` (JWT) + `music_user_token`; with those,
`GET amp-api.music.apple.com/v1/me/account?meta=subscription` returns
`active: True` — the account is subscribed, so subscription absence
is ruled out.

But `GET /playback?adam_id=` fails `502 playback_failed` in ~400 ms
for every track tried (Hotel California, Time), retryable, no worker
restart. `GET /key` for a `cbcp256` skd URI fails `502
internal_error` with `restart_required:true` — the worker stops and
restarts, then `session.recovered` (session itself survives).
Sanitized probe output: `probes/f2-results.json` (no URLs/contexts/tokens).

Reading: startup, login, 2FA dialog handling, session recovery, and
credential export all work on the arm64 profile. The playback/context
operations (the actual FairPlay session work) fail immediately and
universally — consistent with upstream's own warning that ARM64 live
authentication/playback/context is unverified, while x86_64 was
exercised end-to-end. Next options are (a) build+run the x86_64 image
under emulation in this VM (slow), or (b) run wrapper-v2 on a real
x86_64 Linux host (validated path). The QEMU user-mode port sketch
(section 10) executes the same arm64 worker binary, so it would
inherit this failure if the bug is in the arm64 worker/profile
rather than the namespace launcher.

## 11. F1 milestone reached (2026-12-14): wrapper runs on this Mac

Setup (all GB-scale state on SABRENT exFAT via an APFS sparse image):

- `/Volumes/SABRENT/Docker/colima.sparseimage` (40G virtual APFS,
  mounted `/Volumes/DockerVM`, 8.6G actual after build)
- Colima 0.10.3 (vz, aarch64, 4 CPU / 8 GB / 30 GB disk) with
  `COLIMA_HOME=/Volumes/DockerVM/.colima` (8.4G); brew CLIs internal
  are ~180 MB total. Internal free space unchanged (4.9 GiB).
- Wrapper cloned to `/Volumes/DockerVM/wrapper-v2`; build fix needed:
  remove the pinned `# syntax=` line (BuildKit auth fetch timed out;
  built-in frontend worked) and pre-pull `debian:13.2` both platforms.
- Build: `./tools/build-docker.sh <Apple Music 3.6.0-beta 1109 apkm>
  --arch arm64-v8a` succeeded (31m50s wall, mostly emulated amd64
  builder). Image `wrapper-v2:1.0.1-local-arm64` (513 MB), rootfs
  staged + ELF-verified arm64-v8a.
- `docker compose up -d`: `GET /health` ok v1.0.1;
  `GET /info` = profile `apple-music-1109-arm64-v8a`,
  `context_supported:true`, `decryption:client_side`;
  logs show `worker.started` (arm64 native worker spawned inside its
  namespace on Colima) and `GET /session` 200 in 821 ms ->
  `{"state":"logged_out","operations":0}`.

So the ARM64 question upstream left unverified is answered for
startup/session-shell: the worker launches and serves on Apple
Silicon under Colima. Remaining gate is exactly one user action:
spare-account login + 2FA against the local wrapper (loopback API),
then F2 (playback + `/key` context for a `cbcp256` smoke track).
Teardown later: `docker compose down`, `colima stop/delete`,
brew uninstall colima/lima/docker*, detach + delete the sparse image.

## 9. Inside the Docker build, and what this Mac already has

Inspected `Dockerfile` (wrapper-v2 1.0.1) + `tools/build-docker.sh`:

Builder (`debian:13.2`, always `--platform=linux/amd64`):

- apt: ca-certificates, curl, unzip, python3, cmake, ninja-build, git
- Android NDK r23b linux zip (SHA-1 pinned, ~GBs unpacked)
- rustup + targets aarch64/x86_64-unknown-linux-gnu
- `tools/prepare_rootfs.py --arch <abi> --apk <pinned Apple Music
  package> --extract-libraries ...` (validates manifest digest + lib
  SHA-256 hashes per profile, stages allowlisted libs only)
- CMake/Ninja builds: `apple-music-worker` (Android, NDK toolchain,
  `android-21`, `c++_shared` using Apple's own `libc++_shared.so`) and
  `worker-launch` (host Linux, aarch64-linux-gnu-g++ for arm64 builds)
- `cargo build --release --locked --target <linux target>` -> `wrapperd`
- Rootfs staging: vendored Android system files (repo) + extracted
  Apple libraries; `verify_artifacts.py` checks all three binaries
  plus `linker64`.

Runtime (`debian:13.2` slim): ca-certificates, libcap2-bin, curl;
`wrapperd`, `worker-launch` (setcap SYS_ADMIN+SYS_CHROOT), rootfs;
non-root user; entrypoint `wrapperd`.

Already on this Mac (Homebrew, nothing installed for this task):
cargo, rustc, cmake, ninja, clang, gcc, go, python3. Missing: Docker/
VM runtimes (none installed), rustup linux targets, Android NDK,
a pinned Apple Music build-1109 APK/APKM input.

Separately-installable verdict: the supervisor (`wrapperd`) is a
generic Rust HTTP server and could be built for macOS with what's
here; the worker-launch + Android worker cannot run on macOS at any
install size — they need Linux namespaces, procfs mounts, chroot into
the Android rootfs, and the Android linker. Docker is packaging for
(a) pinned cross-toolchains and (b) that Linux execution environment;
only (a) is replicable on the Mac, and its missing piece (NDK r23b,
several GB) is exactly the install class already ruled out.

## 10. Porting sketch: run the worker without Linux namespaces

Idea (user, 2026-12-14): reverse-engineer/port wrapper-v2 so it runs
anywhere, instead of needing Docker/Linux. Feasibility notes:

- `worker-launch` namespaces exist for two concrete reasons, both in
  `docs/worker-launch.md`: (1) mount+PID namespace + procfs + chroot
  into the Android rootfs, then exec the staged Android binary;
  (2) PID 1 semantics because the pinned Android linker encodes the
  owner TID in the upper 16 bits of a mutex word — host TIDs above
  65535 can deadlock it, hence a private PID namespace.
- The worker itself speaks a framed IPC protocol on stdin/stdout to
  the supervisor. That protocol is the real reverse-engineering
  surface: reimplementing the supervisor side (macOS-native `wrapperd`
  is just Rust/tokio HTTP) only helps if something can exec the worker.
- Exec-ing an Android aarch64 binary on macOS needs a Linux ABI
  translator: QEMU user-mode (`qemu-aarch64 -L <rootfs>`) is the
  candidate — small, no VM/kernel, runs the bionic-linked worker
  directly if its syscall/ioctl surface is narrow. Unknowns QEMU must
  survive: procfs expectations, bound device nodes, property/keyring
  syscalls, and whether the TID-encoded mutex behaves under QEMU's
  thread model (host TIDs are low for a fresh process, which may
  sidestep the namespace need entirely).
- Rootfs assembly is already portable: `prepare_rootfs.py` is Python
  and runs here; inputs needed are the pinned Apple Music package
  (build 1109, arm64-v8a) plus the vendored android-system files.
  Building the worker+launcher needs NDK r23b (GBs, ruled out for now);
  using upstream-built artifacts or a QEMU-run worker avoids building,
  but then the launcher replacement is the only new code.
- Hard limits: this is still a FairPlay session tool — porting it does
  not change the account/ToS exposure (section 6), and a port maintained
  against upstream's framed IPC + profiles is a continuing reverse-
  engineering chore, not a one-off build. Realistic scope: spike =
  `qemu-aarch64 -L rootfs apple-music-worker` staying alive past init
  on this Mac; kill criterion = worker calls a syscall/device QEMU
  user-mode cannot emulate.

## 8. Auth onboarding + runtime (no-Docker question, 2026-12-14)

Extra authentication: yes, but server-side only. The TV app's existing
MUT onboarding is unchanged. The wrapper holds a second session:
Apple Account login + 2FA challenge (`POST /session/login`,
`GET|POST /session/challenge`), cached-session restore, and a
persistent generated device identity in its own volume. The Bun proxy
optionally exports tokens via `GET /session/credentials` (loopback
only, no TLS/auth in the wrapper API). Use a spare account; expect
occasional re-challenge on session recycle/expiry. With the section 7
toggle off, no wrapper session is needed at all.

Runtime: Bun cannot host wrapper-v2. Its worker-launch creates Linux
mount+PID namespaces (`unshare(CLONE_NEWNS|CLONE_NEWPID)`,
CAP_SYS_ADMIN/CAP_SYS_CHROOT, procfs mount, chroot into an Android
rootfs) and execs pinned Android binaries under the Android linker.
Upstream host requirements are Linux x86_64/aarch64 + Docker Engine/
Compose/Buildx; toolchains (NDK r23b, Rust, CMake) live inside the
Docker builder. The Bun proxy's role is client only: `/playback` +
`/context` calls, then decrypt-to-cache and serve as today.

No-Docker-Desktop options, in order:

1. Colima or OrbStack on the Mac (Docker-compatible engine, no Docker
   Desktop GUI): build `linux/arm64` image, or `linux/amd64` under
   emulation for the validated profile. Still needs a pinned local
   Apple Music 3.6.0-beta (1109) APK/APKM for the target ABI as the
   private BuildKit input; wrong version fails manifest/hash checks.
2. A Lima/UTM/QEMU Linux VM on the Mac, building/running natively in
   the VM without a Docker daemon (manual equivalent of the Dockerfile
   stages: NDK + Rust + cross-compilers inside the VM).
3. A separate Linux host (Pi arm64 unverified, or any x86_64 box =
   validated path) reachable only over loopback/Tailscale/SSH tunnel,
   since the wrapper API is unauthenticated.

On macOS+Bun alone there is no path: no Linux namespaces, no Android
linker execution. That is an upstream architecture constraint, not a
packaging oversight.
