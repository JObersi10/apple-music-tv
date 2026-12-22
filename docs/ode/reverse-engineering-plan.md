# Reverse-engineering plan: wrapper-v2 arm64 playback failure

Date: 2026-12-14. Research only, in Docs. Nothing here stores
credentials, contexts, tokens, or decrypted media. Test artifacts
live on SABRENT under /Volumes/DockerVM/recon/.

## 1. Architecture map (from the local clone)

Source: /Volumes/DockerVM/wrapper-v2 (clone on SABRENT).

- `src/` Rust supervisor `wrapperd`: HTTP API, one serialized native
  worker, session state machine, restart/recovery logic.
- `native/launcher.cpp` `worker-launch`: Linux namespaces
  (CLONE_NEWNS|CLONE_NEWPID), procfs mount, chroot into the Android
  rootfs, exec the worker. Exists partly so the Android TOT mutex
  TID bug cannot deadlock (TIDs stay low in a PID namespace).
- `native/` worker: C++ program dlopen-ing Apple's Android libs
  (libstoreservicescore, libCoreFP, libCoreLSKD, libCoreADI,
  libmediaplatform, libdaapkit, libmedialibrarycore) and calling
  their mangled C++ symbols, resolved in `native/symbols.hpp`.
- IPC: 4-byte big-endian length + JSON (v1). Ops: initialize,
  session.status/credentials/restore/login, playback.get,
  context.get, session.close, auth.respond (challenge continuation).
- `tools/prepare_rootfs.py`: verifies pinned Apple libs by SHA-256
  from the supplied APK/APKM and stages the rootfs. Verified running
  on macOS host Python 3: produced the 177 MB rootfs-test on
  SABRENT with zero installs.

## 2. Why arm64 playback dies (source-level hypotheses)

`native/playback.cpp` `Runtime::playback()` builds a native
PurchaseRequest (URL bag `subDownload`, buy params
`salableAdamId=<id>&price=0&pricingParameters=SUBS&productType=S`),
runs it, and throws `playback_failed` (retryable) if the response
object is null or carries any error object. It never extracts the
underlying StoreErrorCondition code/message, so the supervisor log
shows only the generic failure. Live result on arm64: 502 in
~400 ms for every track, subscription verified active.

H1 (most likely): PurchaseRequest_run surfaces an unhandled
ProtocolDialog or an error response specific to this session/device
identity. Login dialogs are handled (2FA worked); purchase dialogs
may differ. RE step: fork the worker, log SEC_errorCode/what.

H2: Capture layout wrong on arm64. `native/context.cpp` gets a
persistent key via SVFootHillSessionCtrl, then decryptContext, then
captures engine memory via a Dobby inline hook in
`capture_arm64.cpp` at fixed libCoreLSKD offset 0x105928, gated on
exact register/stack magic (x21, index 8360, length 16, 1128 live
offsets). Any mismatch fails or crashes; live /key crashed the
worker (internal_error, restart_required) instead of returning
context_acquisition_failed.

H3: ABI size guesses. NativeObject allocations use fixed byte
sizes (e.g. PurchaseRequest 8192). If the arm64 class footprint
differs, heap corruption presents as a fast generic failure.

Instrumentation plan (in the SABRENT clone, incremental rebuild
reuses the 5 GB builder cache): surface PurchaseResponse error
code/message and item count in worker logs; add capture-hook
validation outcome logging. That converts playback_failed from
opaque to diagnosable in one rebuild.

Dialog-handler evidence (session.cpp dialog_impl): dialogs are
only auto-selected during login (`login_active_`), only when the
title is exactly "Sign In", and then only the button labeled
"Use Existing Apple ID". Every other dialog, including any dialog
raised by PurchaseRequest_run during playback.get, gets an empty
ProtocolDialogResponse and sets callback_failed/unhandled_dialog.
If arm64 purchase flow surfaces any dialog (sign-in-for-purchase,
device trust, confirmation), this alone explains an immediate
generic playback_failed. Instrumentation step 1 above should log
dialog title/message/button labels for playback-phase dialogs
before choosing any response policy.

## 3. QEMU user-mode catch (capture vs /proc/self/mem)

Extracted binaries (in /Volumes/DockerVM/recon/): worker is a
383 KB aarch64 PIE, interpreter /system/bin/linker64, NEEDED only
libdl/liblog/libc++_shared/libm/libc. Supervisor and launcher are
aarch64 glibc ELFs. Rootfs assembly on macOS verified (177 MB).

Blocker: arm64 capture reads the worker's own stack/tables via
pread on /proc/self/mem at guest virtual addresses. Under QEMU
user-mode, guest VAs differ from host VAs and /proc/self/mem is
QEMU's host memory, so capture as written cannot work there.
Porting requires rewriting capture to copy from the guest stack
pointer supplied in the hook RegisterContext (no /proc/self/mem),
and surviving Dobby inline hooks under QEMU translation. Playback
itself (PurchaseRequest path) has no such dependency, so a QEMU
spike can still prove login/playback before capture is ported.

## 4. Dolby Atmos via the pinned APK (analysis)

Bundle contents: base.apk (15.7 MB, classes.dex+classes2.dex,
assets/Certificates.pem 261 KB) + split_config.arm64_v8a.apk
(47 MB, 18 .so = the rootfs Apple libs) + x86_64/density splits.

- Manifest declares `DolbyAtmosSettingsActivity`: Atmos is a
  first-class in-app setting on Android, gated by device support.
- `libandroidappmusic.so` contains MP4SpatialAudioSpecificConfig
  (Deserialize/IsValid/GetSampleRate/GetChannelLayoutTag/OTT/TT
  boxes): Apple's spatial-audio MP4 parser for the Atmos JOC
  configuration carried in the MP4 sample description.
- No Dolby decoder .so ships in the APK; decode is delegated to
  the device (Android MediaCodec E-AC-3 / platform Dolby stack),
  matching the Fire TV c2.dolby.eac3.decoder found earlier.
- Assets include Certificates.pem (261,889 bytes): the app's
  bundled CA/cert material for its own TLS, separate from the
  skdtool FairPlay bundle fetched live (2,598 bytes).

Atmos acquisition path for this project therefore stays:
play/assets enhancedHls manifest (ec-3 variants, FairPlay skd:)
-> licensed FairPlay session/context -> cleared EC-3 MP4 served
to the Fire TV app -> Media3 E-AC3 decode or HDMI passthrough.
The APK adds no shortcut: its Atmos support is playback-side
(settings + MP4 spatial parsing + device decode).
