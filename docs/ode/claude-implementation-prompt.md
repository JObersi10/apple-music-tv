# Prompt for Claude: implement Hiro lossless/Atmos playback

Copy everything in the fenced block below into a fresh Claude
session working in this repo. It is self-contained: all state
it needs is on this machine and summarized inside the prompt.

```text
You are implementing lossless (ALAC) and Dolby Atmos playback
in the Apple Music TV project at
~/Documents/Claude/Projects/Apple Music TV (Bun server in
server/, Android Media3 app in android/, Fire TV target).
Default branch state is working today: AAC via ctrp Widevine
assets -> server decrypt -> MP4 cache -> Fire TV player.
Do not break that path. Lossless/Atmos is an opt-in layer
behind toggles with the current path as universal fallback.

READ FIRST, in order:
1. docs/ode/inspiration-and-implementation-guide.md
   (architecture, toggle design section 7, probe section 9)
2. docs/ode/dolby-atmos-implementation.md (client plan)
3. docs/ode/hiro-research.md (verified Hiro results, sect. 7)
4. docs/ode/fairplay-playback-deep-dive.md (why wrapper-v2
   arm64 playback is parked; do not retry it without being
   asked)
5. docs/ode/probes/RESULTS.md (rendition evidence tables)
6. server/src/routes/stream.ts (current playback/cache/
   fallback logic, getStreamParams, resolveMediaPlaylist)
7. server/src/auth.ts and server/stream_decrypt.py (existing
   auth + decrypt pipeline; reuse patterns, do not rewrite)
8. android PlayerViewModel.kt (player build, codec selector,
   processor chain, audio attributes)

VERIFIED STATE (2026-12-14, do not redo from scratch):
- AMP webPlayback only yields AAC. Enhanced-HLS via
  /v1/play/assets yields Atmos ec-3 but no ALAC.
- Hiro (pure Python, SyngUp/Hiro) subplayback lease DOES
  yield ALAC hi-res 192/24 (5439 kbps), ALAC 48/24,
  Atmos 2768 (771 kbps), Atmos 2448, verified live on
  Hotel California (adam 635770202). One Atmos track was
  acquired+decrypted+ffprobe-verified (eac3, 768k, 48k,
  5.1(side), 391.38s) into a SABRENT test folder.
- Hiro venv: /Volumes/DockerVM/recon/hiro-venv (40 MB).
  Hiro state (spare-account session, VALID):
  /Volumes/DockerVM/recon/hiro-live/state
  Binary: /Volumes/DockerVM/recon/hiro-venv/bin/hiro
  Verify yourself: hiro session check --state state
  (run from the hiro-live dir). Do NOT re-login unless
  the check says invalid; if invalid, stop and report.
- Spare account device slots: 9/10 used after freeing one
  generated slot. Do not unbind any slot without the user
  naming it. Never use the main account in Hiro/wrapper.
- SABRENT external volume /Volumes/DockerVM (APFS sparse
  image) holds the Colima VM (wrapper parked, container
  stopped) and all test artifacts. Internal disk has only
  ~5 GB free: install nothing GB-scale, ever. Hiro venv
  already exists; do not pip-install anything new into
  the repo or home dir.

HARD CONSTRAINTS:
- Never print, log, commit, or copy passwords, session
  files, tokens, signed URLs, CKC/context bytes, or the
  test media file into git. Check .gitignore covers
  state/session material before any commit.
- Server-side Hiro invocation is local loopback/subprocess
  only. The Hiro state dir stays on SABRENT, never in repo.
- One account-touching operation at a time. On first new
  error code from Apple, stop and report, do not retry-loop
  logins or leases (account lockout risk on the spare acct).
- Preserve current behavior byte-for-byte when toggles are
  off and when the master env switch is off.
- License note: Hiro is AGPL-3.0. Integrate by invoking it
  as a separate subprocess/sidecar configured by env vars
  (HIRO_BIN, HIRO_STATE); do not copy its source into this
  repo. Keep the integration boundary thin and documented.

IMPLEMENT, in this order:

Phase 1 - server provider seam (smallest useful diff):
- Add a playback provider selection in server/src/routes/
  stream.ts (new file server/src/providers/hiro.ts is fine):
  provider.hiroAcquire(adamId, quality) shells out to the
  Hiro binary with --state pointing at the SABRENT state,
  quality atmos|alac, output to a temp file in the existing
  cache dir; parse its JSON summary; return file path +
  servedCodec. Serialize Hiro calls with a simple mutex
  (session/lease is stateful); timeout 180 s; on ANY error
  return null so caller falls through to existing ctrp path.
- Cache keys become per-codec: existing <id>.mp4 for AAC,
  <id>.alac.m4a and <id>.atmos.m4a for new tiers. Never let
  a cached AAC file satisfy a lossless request or reverse.
- Capability negotiation: read X-AMTV-Quality header
  (atmos|alac|none) sent by the client only when its user
  toggles are on. Master kill switch env
  LOSSLESS_PLAYBACK (default off): when off, ignore the
  header entirely and behave exactly as today.
- Response metadata: include servedCodec (aac|alac|atmos)
  in the stream response/log line so the client badge is
  truthful. Reuse existing duration/codec validation ideas
  from stream_decrypt.py probes where practical.

Phase 2 - Android client:
- Settings UI: two toggles, Lossless (ALAC) and Dolby
  Atmos, both default off, stored in existing prefs.
  (Atmos toggle implies accepting EC-3 files; ALAC toggle
  implies alac/hi-res preference. Server decides actuals.)
- Stream URL/header: when toggles on, send
  X-AMTV-Quality accordingly (atmos takes precedence if
  both on); when off, send nothing (server untouched).
- Badge: show LOSSLESS/ATMOS only from servedCodec in the
  play response, never from toggle state.
- Audio chain: for atmos/alac-multichannel files, bypass
  or verify-passthrough the BeatProcessor/GapConceal PCM
  processors (they assume stereo today); log decoder name
  and output channel mask once per track via existing
  CODEC log channel. Capability-probe audio/eac3 decoder
  presence at startup and log it.
- No tunnel/passthrough in this phase (Phase B later,
  AVR-gated, separate setting default off).

Phase 3 - verification (report results, keep evidence in
docs/ode/, test media only on SABRENT):
- Server unit-style check: toggles off -> byte-identical
  behavior (cache hit on existing AAC file).
- Master switch on but Hiro binary path bogus -> AAC
  fallback, no 500s, error logged once (sanitized).
- Hotel California with Atmos on: servedCodec=atmos,
  ffprobe of cache file shows eac3 768k 48k 5.1, Fire TV
  logcat shows c2.dolby.eac3.decoder, badge visible.
- Time (1065973706, no Atmos master) with Atmos on:
  falls back to ALAC or AAC, badge honest, no failure.
- One hi-res ALAC track: cache file probes alac 192k/24,
  length/duration sane, plays via FFmpeg renderer path.

Update docs/ode/dolby-atmos-implementation.md and
docs/ode/hiro-research.md status sections as each phase
lands. Commit nothing with secrets/session/media. If any
step needs the account password, a 2FA code, a device-slot
decision, or an install over ~200 MB, STOP and ask the user
instead of improvising.
```
