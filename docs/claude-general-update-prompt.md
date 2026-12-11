# Claude update — everything implemented since last handoff (2026-12-10 night)

User wants one consolidated update. Muse built/installed the items
below (assembleDebug-green, nothing committed — commit only on user say-so).
Separate prompts still apply: docs/claude-fix-prompt-2026-12-10.md
(guest redesign / focus / seek-bar) and
docs/claude-restore-skip-race-prompt.md (restore race).

## Installed builds today (Fire TV 192.168.1.246, dumpsys-verified)
+ 15:42 Prompt 1 BPM build
+ 15:55 MixingPill pulse fix
+ 15:56 Prompt 4 idle cover grow
+ 16:14 Prompt 4c (idle size-lerp + vertical Sing slider) + dynamic 75% gate
+ 16:25 idle cover trimmed 315dp to ~294dp
+ 16:27 Sing slider OK-exits-focus (explicit playFocus)
+ Later: guest-queue split in QueuePanel + TLS/AndroidKeyStore work
Root AppleMusicTV-debug.apk refreshed to latest install.

## Prompt 1 — External BPM (DONE by Muse)
Probe passed live (171.0 / 127.5 / 76.5 BPM, cache ~1ms).
Server: routes/audiofeatures.ts GET /api/audiofeatures/:songId —
Apple meta → resolveSpotifyIds (exported from lib/spicy.ts with
spotifyToken) → spclient audio-analysis, 401 refresh-once, 24h cache
(misses 1h), {} on miss, never throws. Mounted in index.ts.
Android: AudioFeaturesDto + ProxyApi.getAudioFeatures +
repo.audioFeatures() (proxy-only). VM: audioFeaturesCache,
prefetchAudioFeatures() from prefetchSong + playQueueItem; tempo-lock
prefers API BPM, falls back to BeatProcessor.bpm; log `bpm src=api/onset`.
Get Info shows "BPM · Key · Time sig".
NOTE: proxy-mode only. TV currently has standalone ON
(standalone_prefs enabled=true) — BPM features appear dead until
Standalone is turned off. Not a bug.

## MixingPill pulse (DONE)
Pulse started at 0 + FastOutSlowIn snap = one-frame font pop. Fix: start
at 0.5, LinearEasing, graphicsLayer outermost with clip=false.

## Prompt 4 + 4c — cover / Sing slider / motion lock (DONE)
Chrome-mode cover stays height-capped (~237dp) so scrubber fits.
Idle cover is a real size lerp capped → 0.85×column (~294dp @1080p,
trimmed from 315dp at user request), subtle 0.01f breathe on top.
MotionCover: fillMaxSize tracks the lerp; breathe mirrors updated to
0.01f at both sites. Vertical Sing slider (50×110dp pill right of cover,
mic top, red fill, white thumb, %) replaced the horizontal one; same
singMix state; shows when singEnabled && idle<0.5, fades with chrome.
D-pad: focus slider, Up/Down adjusts, OK locks in and exits focus to
play (explicit playFocus.requestFocus — plain clearFocus() trapped the
user because Compose auto-restored focus onto the slider). Back aliases OK.
Cover resize asymmetry fixed: new symmetric coverGrow float (800ms both
ways) drives cover size + breathe + MotionCover; chrome idle float keeps
its asymmetric 240ms/1600ms specs.

## AutoMix dynamic gate (DONE, user-directed)
Dynamic requires pos ≥ 75% (was 50%); END window fallback unchanged.
Skip-triggered mix-now stays immediate. Incoming always starts at 0 —
no positional skip into next song exists.

## Guest queue split (DONE, user-directed)
QueuePanel: regular queue directly under "Up Next" header; guest/user
queue is its own section BELOW it labelled "Queue" (red ◆ rows kept).
Play priority unchanged (userQueue still drains first) — display only.

## NEW — always-on guest QR (your lane)
When guest level != OFF (GuestQueuePreferences.level), show the guest QR
on the Now Playing screen at all times (top-left, your placement call),
not only in GuestQueueDialog. Reuse util.QrCode.encode + GuestQr drawing
(private in GuestQueueDialog.kt — extract/share). Token rotates on QR
display (rotateToken): for always-on, rotate on guest-enable/dialog-open
and re-render on level/token change. QR must encode guestServerUrl()
WITH token, using the scheme actually served (see TLS below). Hide in
screensaver/idle per chrome rules; keep scannable.

## TLS :8080 status (HANDED OFF to you — HTTP fallback live meanwhile)
WHAT'S BROKEN: the TV :8080 server (guest page + sign-in relay + MUT paste)
serves plain HTTP. serverUrl() is scheme-aware (tlsActive) so URLs are
correct, and everything works — but no TLS encryption on the LAN.
Root cause chain (all verified on-device, Fire TV MTK Android 11/API30):
1. PKCS12 file, every PBE variant (HmacSHA256 default, SHA512, MD5/DES):
   Conscrypt here has NO PBKDF2 SecretKeyFactory (OID 1.2.840.113549.1.5.12
   unavailable) / MD5-DES OID unrecognised → key unwrap throws → fallback.
2. Framework BouncyCastle x509: ClassNotFound (stripped on this ROM).
3. Bundled bcprov+bcpkix 1.78, AndroidKeyStore EC key + BC-minted cert:
   device HUNG on launch (twice, needed power cycle) — reverted, deps gone.
4. LAST ATTEMPT (Muse, reverted before compiling): dep-free TBS re-sign —
   AndroidKeyStore auto-cert's TBS bytes re-signed with the key via JCA
   Signature, DER reassembled, served via custom X509KeyManager, all under
   a 4s daemon-thread timebox. Blocked at COMPILE: X509KeyManager/
   X509ExtendedKeyManager override signatures don't match this android.jar
   stub ('chooseClientAlias overrides nothing' etc. — check exact API30
   signatures with javap against android.jar before rewriting). The TBS
   code itself was otherwise complete; that's your starting point if you
   want to finish it. Research summary (ChatGPT, in session): TBS re-sign
   is the right no-dep route (AndroidX Identity Credential Util precedent);
   IP SAN caveat — auto-cert has no SAN, browsers warn anyway (self-signed
   proceed path) so acceptable; keep the HTTP fallback + timebox intact.
assets/server.jks is currently the SHA512 regen (fails on-device, harmless).
Installed build right now = plain-HTTP fallback (works for guest/sign-in).

## Still open (your lane)
Guest redesign/live/stuck + always-on QR above; Get Info focus;
seek-bar + title clipping (title glyphs clipped at top in screenshots —
likely chrome-collapse .layout{} measuring title short mid-transition);
Prompt 2 screensaver first-transition interrupt (retest after coverGrow
decoupling); restore/skip race (separate prompt file, diagnosed, unfixed).

## Ops notes
Proxy dies hourly (tool-job timeout) — restart detached via nohup in your
llx terminal. TV override pc_server_ip=http://192.168.1.229:3000/ verified
from-device. Gradle home is SABRENT only (~/.gradle symlink) — user rule:
never substitute a local GRADLE_USER_HOME; if SABRENT unmounted, wait.
Lossless removed+archived (docs/lossless-work-archive-2026-12-10.md,
uncommitted — do not add; don't re-add). Levyra steal (honest output-rate
in Get Info) deferred until after visual test round.
Pending user eyeball: pill pulse, idle 294dp cover, vertical Sing
focus/OK-exit, motion lock during grow, dynamic ≥75% gate, guest Queue
section placement.

## Ask
Update CLAUDE.md newest-handoff + extras S1/S8/S9 to match (tight), then
confirm which open items you take first.
