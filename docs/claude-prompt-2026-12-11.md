# Prompt for Claude — paste this whole thing

```text
You are taking over the Apple Music TV project (Android TV/Fire TV app, workspace:
"Apple Music TV" repo, branch feat/radio-artist-shazam-v2). The user and a previous
agent just finished a long diagnostic + implementation session. BEFORE writing any
code, read the handoff: docs/handoff-2026-12-11-claude-final.md — it is the source
of truth for state, decisions, device IPs, commands, and the must-test checklist.
Also run `git status` / `git diff --stat` and skim the diffs so you know what is
already done in the tree. Do NOT redo completed work.

WHAT THE PREVIOUS AGENT ALREADY DID (details in the handoff §2 — trust but verify):
1. Diagnosed the Fire TV logs: app is healthy (no crashes), device is stressed
   (load ~12, swap nearly full). TV is at 192.168.0.13:5555 (old 192.168.1.246 is dead);
   this Mac is 192.168.0.6; the proxy server is NOT running and the app's build-time
   proxy URL still points at the old subnet (handoff §3D).
2. Verified vocal/Sing wiring and AutoMix: Dynamic start point works; tempo-lock is
   wired but starved (proxy Spotify BPM unreachable + user's ±4% setting). Evidence
   table + logs are in handoff §2.2–2.4. Do not re-diagnose from scratch.
3. Fixed the slow-word lyrics "PowerPoint" animation (continuous letter position in
   LyricsAnimator.animateLetters) — BUILT, INSTALLED, dumpsys-verified 2026-12-11
   15:46:06. The user still has to eyeball it on a held word.
4. Implemented (in tree, NOT built yet): (a) Sing vocal-range detector in
   VocalAttenuationProcessor — learns the singing range from centre-vs-side sub-band
   energy gated by a new sung-span hint (sungNow, wired in PlayerViewModel.pollProgress)
   and retunes the Sing HP/LP corners to cover just that range, logging
   "[SING] vocal range ~..."; (b) bottom-right cluster buttons re-added cleanly in
   NowPlayingScreen (frosted 70%-black scrim pill, Lyrics/Add/Info, explicit D-pad
   focus chain Next -> cluster -> ⋯); (c) Sing slider narrowed 50dp -> 36dp.
   The detector+cluster code is UNCOMPILED — your first build is a real test.
5. Volume scare closed: not Sing — volume leveling is off and the track master was
   simply quiet (system BT volume was maxed). Noted for later: first-listen leveling
   via RMS measured during prefetch decode (handoff §2.7). Do not chase this now.

YOUR JOBS, IN ORDER:

JOB 1 (most urgent, user quote: "the animation is still a bit finicky, out of place,
it's really bad"): Fix the Now Playing idle <-> regular transition.
Read handoff §3C first — it has the analysis: two clocks fight (idle: chromeAlpha,
240ms wake / 1600ms settle, drives chrome alpha AND transport/progress height-collapse;
coverGrow: 1000ms symmetric, drives cover size + spacer weights + cover scale), so the
screen moves in two overlapping pieces and jumps. Reproduce on the device (screen-record
idle->wake and wake->idle), then unify to ONE master transition clock driving cover size,
spacers, chrome alpha/height together (retune durations/easing as one feel). Keep
MotionCover's velocity-lead compensation working under the new clock, keep focus parking
on play/pause on wake working, and keep the static cover and motion plane registered
frame-by-frame throughout. Success = one coherent move both directions, no title-block
jump, no motion/static misalignment at rest or mid-flight. Show the user a recording
or walk it with them on the TV before calling it done.

JOB 2: Fix motion artwork not filling the cover (handoff §3B — read the screenshot
evidence there: black frame inset on all sides when motion loads, plus the plane's
corner poking outside the cover's rounded corner). Prime suspects: ExoPlayer fixed-size
SurfaceHolder overriding fillMaxSize and never resizing after first frame; SCALE_TO_FIT_
WITH_CROPPING ineffective under that holder; constant 1.02x plane scale vs static cover's
effective ~1.03x at idle. Fix so motion fills edge-to-edge inside the rounded corners in
regular, idle, portrait-variant and screensaver modes. Screenshot-verify each.

JOB 3: Get the current tree building and installed: assembleDebug, fix any compile
errors in the detector/cluster code, install to 192.168.0.13:5555 with
`adb install -r` and ALWAYS verify with dumpsys lastUpdateTime (installs have silently
failed before). Then resurrect the proxy (handoff §3D: start server on this Mac,
set TV PC-server IP to 192.168.0.6 in DevMenu, update android/local.properties
proxyBaseUrl) so Spotify BPM flows, and re-check tempo-lock (expect "[AMIX] tempo
lock ... src=api").

JOB 4: Build the Apple-Music-style Lyrics/Queue switcher (handoff §3A): two buttons
below the right panel (quote-bubble = Lyrics, list = Queue, active one filled grey tile
with dark icon like Apple's promo frame), same frosted-scrim treatment as the cluster,
toggling the existing showQueue state, with an explicit focus chain that doesn't strand
focus. Decide final placement/focus neighbours ON THE DEVICE with the user.

JOB 5 (Orpheon steal-list + Sing underwater): Read the "Addendum 2026-12-11 (deep
re-read)" in docs/orpheon-automix-research.md — ranked, architecture-fit ideas
(bass handover, AudioTrack-params lock, level-matched arrival, echo tail, wait-for-beat
mix-now, album continuity, lock gating, Camelot). Implement in that priority order,
each behind its existing AutoMix toggles where sensible, user-testing each on the TV;
do NOT attempt the explicit NOT list (ONNX/offline analysis, GPL code). Separately,
diagnose the user's "Sing sounds underwater" report using the evidence in that doc's
Sing section (detector widened to 100Hz-12000Hz on a flat-profile rock track; likely
base-algorithm phase hollowness + voiceScale floor): clamp detector retune to never
exceed the 120Hz-9kHz default, rename the log line, and A/B mix levels on-device with
the user before any deeper DSP change.

Before calling anything done, run the MUST-TEST checklist in handoff §6 WITH the user
on the TV (remote in hand): slow-word glide, Sing detector narrowing logs + no
clicks/pumping, 36dp slider, cluster look + full focus-chain pass, motion fill, idle
animation (Job 1), switcher, tempo lock with proxy up. Commit in small pieces
(slow-word fix / detector / cluster+slider / idle+motion fixes are separable) and
NEVER `git add -A` (temp/ is git-ignored scratch — see CLAUDE.md). Key paths and
commands are in handoff §1. The in-app log is at http://192.168.0.13:8080/logs
(plain HTTP; logcat is useless here). Start by telling the user your plan for Job 1
and reading the handoff back to them in 5 bullets to prove you absorbed it.
```
