# Dolby Atmos implementation (via Hiro provider)

Date: 2026-12-14. Research/code plan in Docs only. No account
login, playback, or download was performed for this note.
The wrapper container remains stopped; the spare account is
frozen. Companion docs: inspiration-and-implementation-guide
(toggle design section 7), fairplay-playback-deep-dive,
hiro-research, probes/RESULTS (enhanced-HLS variant capture).

## 1. Renditions (measured, not assumed)

From /v1/play/assets enhancedHls with the subscribed account:
- Atmos tracks carry audio groups `audio-atmos-2768` and
  `audio-atmos-2448`: ec-3 codec, ~770 and ~450 kbps BANDWIDTH,
  48 kHz, FairPlay SAMPLE-AES (skd: key URI) like cbcp AAC.
- Non-Atmos tracks (Time) have no ec-3 variant at any profile.
- No-profile (standard) master drops Atmos entirely; enhanced
  HLS is required to even see these renditions.

## 2. Hiro acquisition path for Atmos

Verified from the installed package (SABRENT venv):
- Selection (`hiro/m3u8.py`): `is_atmos` = codecs contains ec-3
  or audio group contains atmos. `--quality atmos` picks the
  max-bandwidth Atmos variant. Exact GROUP-ID also accepted
  (e.g. audio-atmos-2768). Spatial downmix/binaural renders
  are detected and sorted last; standard groups preferred.
- Keys: same subplayback lease + content_key flow as ALAC,
  or FPS SPC/CKC flow for enhanced-HLS sources. Decryption
  (`hiro/media_pipeline.py` decrypt_segment) is codec-
  agnostic: it walks MP4 sample fragments and tenc entries
  and AES-CBC-decrypts samples in place.
- Mux: MP4 boxes (including the ec-3 sample entry and its
  decoder/spatial configuration) are preserved verbatim
  through defrag/faststart. No ec-3-specific parsing in
  mp4stream.py: Atmos survives because nothing rewrites it.
- Net: Atmos adds no new crypto or container work beyond
  ALAC. The only Atmos-specific logic is rendition choice.

## 3. Proxy integration (server side)

1. Provider seam from the main guide section 7: when the
   Atmos toggle is on, the Hiro sidecar acquires the
   2768-group decrypt for the track (lease -> playlist ->
   segments -> cleared MP4), exactly like the ALAC step.
2. Cache key includes codec (atmos-2768), never sharing the
   AAC cache entry. Sizes are small (~6 MB per track at
   768 kbps) compared with ALAC.
3. Validate before serving: ffprobe-equivalent probe of the
   cleared file (codec ec-3, 48 kHz, channel layout present,
   duration matches). On any failure, fall through to the
   existing AAC ctrp path (toggle semantics section 7).
4. Response metadata carries servedCodec=atmos-2768 so the
   client badge is truthful (section 7.4).

## 4. Fire TV client implementation

Current player (PlayerViewModel.kt): Media3 ExoPlayer with
AAC-preferring codec selector, BeatProcessor and
GapConcealProcessor in the audio sink chain, no tunneling,
no passthrough configuration. Device facts (karat probes):
c2.dolby.eac3.decoder (hardware, max 8 ch, 48 kHz) present;
no ALAC MediaCodec (FFmpeg extension covers ALAC).

Phase A (decoded Atmos, v1, no AVR needed):
- Serve cleared EC-3 MP4 as a normal single-track file.
  ExoPlayer selects audio/eac3 -> c2.dolby.eac3.decoder.
- Bypass/flatten PCM processors for multichannel input if
  they assume stereo (vocal attenuator, beat processor):
  gate them off when servedCodec is atmos/ec-3, or verify
  they pass 7.1 untouched. TV speakers then get a stereo
  downmix from the sink; an AVR gets 7.1 LPCM bed (objects
  rendered to bed channels by the decoder, not object
  passthrough). Badge shows Atmos only in this mode if
  the sink reports multichannel output (see below).
- Capability probe at startup: decoder presence for
  audio/eac3 (MediaCodecList), output channel mask via the
  existing AudioDeviceCallback, HDMI sink formats. Log the
  result alongside existing CODEC logs.

Phase B (true passthrough, optional, AVR/eARC required):
- Requires tunnelled playback and an Atmos-capable sink
  (AVR/soundbar reporting Dolby Atmos in its HDMI EDID).
- Media3 tunnel mode must be enabled deliberately and the
  PCM processor chain bypassed entirely (tunnelled audio
  does not pass through custom AudioProcessors).
- Gate behind a user setting, default off; verify with
  AVR display showing Dolby Atmos, not just no-error.
- On TV speakers or non-Atmos sinks, stay in Phase A.

## 5. Test plan (staged, account-safe)

1. Offline (no account): synthesize/verify an EC-3 MP4 in
   the cleared-cache format and confirm the Fire TV app
   plays it through buildExoPlayer today (decoder choice,
   channel mask in logcat, processor behavior on 7.1).
   A locally encoded E-AC-3 test file suffices; no Apple
   material involved.
2. Hiro list-variants for Hotel California after a future
   login go-ahead: confirm audio-atmos-2768 is offered to
   this account via subplayback/enhanced-hls.
3. One-track Atmos acquisition into SABRENT test folder;
   ffprobe verify (ec-3, 48 kHz, ~768 kbps, duration).
4. Proxy toggle on: serve it, check servedCodec badge,
   logcat codec = c2.dolby.eac3.decoder, sink channel mask.
5. Passthrough only if an Atmos sink is available to test
   against; otherwise Phase A is the shipped behavior and
   the badge must not claim AVR Atmos.

## 6. Failure modes and fallbacks

- No Atmos group for track: AAC fallback (most catalog).
- Decoder rejects JOC profile on this SoC: AAC fallback,
  log codec failure once per track (no retry loops).
- Processor chain alters multichannel: bypass for atmos;
  if bypass breaks beat/lyrics sync features, scope the
  bypass to the main player only, not crossfade preview.
- Passthrough negotiated but sink drops tunnel: fall back
  to Phase A decode automatically (capability probe, not
  error-driven retry storms against Apple or the device).
