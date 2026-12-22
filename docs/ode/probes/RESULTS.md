# Phase 0 probe results — 2026-12-14

Script: `probe_phase0.py` (this folder). Raw output: `results.json`.
Method: existing server auth (MUT from `server/auth-state.json` +
fresh-scraped web bearer, tokens never printed), then the same
`webPlayback` POST `server/src/routes/stream.ts:getStreamParams` uses,
for the five tracks measured in the Dec-10 lossless archive.
No main-repo files were modified by this probe.

## Findings

Catalog `audioTraits` prove the masters exist upstream, e.g.
Hotel California / So What: `atmos, hi-res-lossless, lossless,
spatial`; Time: `hi-res-lossless, lossless` (no atmos).

But `webPlayback` returned only AAC assets for every track:

| Track | Traits (catalog) | Assets returned | Master variants |
| --- | --- | --- | --- |
| Time (1065973706) | hi-res-lossless, lossless | cbcp256/64, ctrp256/64, ibhp256/64 — all 44.1 kHz AAC metadata | none (single media playlist) |
| Dreams (202272624) | atmos, lossless, spatial | same six AAC flavors | none |
| Hotel California (635770202) | atmos, hi-res-lossless, lossless, spatial | same six AAC flavors | none |
| So What (268443097) | atmos, hi-res-lossless, lossless, spatial | same six AAC flavors (320 kbps tier) | none |
| Blinding Lights (1488408568) | atmos, lossless, spatial | same six AAC flavors | none |

## Conclusion

- The <500 kbps variant cap in `resolveMediaPlaylist()` is **not** what
  blocks lossless for songs: these assets arrive as single-variant media
  playlists, so there is no higher variant being discarded.
- The gate is the **surface**: `webPlayback` + MUT never returns an
  ALAC or Atmos rendition, even for tracks whose catalog traits say
  those masters exist. (Flavors present: FairPlay `cbcp`, Widevine
  `ctrp`, and `ibhp` pairs — all AAC 256/64 tiers.)
- Therefore lossless/Atmos requires a **non-web playback provider**
  (wrapper-v2 style, per GAMDL's README recommendation for `alac`),
  with the current ctrp AAC path retained as the universal fallback —
  exactly the toggle/fallback design in the guide section 7.

## Hands-dirty follow-up (same session): flavors + enhanced assets

Scripts: `probe_segments.py` → `segment-results.json`,
`probe_assets2.py` → `assets2-results.json`,
`probe_assets3.py` → `assets3-results.json`. All read-only fetches with
the server's own auth; no main-repo files touched; no license URLs or
tokens stored (schemes/hosts only); fetched media objects were deleted
after ffprobe container inspection.

### Per-flavor key schemes (Hotel California + Time, identical pattern)

| Flavor | EXT-X-KEY METHOD | Key URI scheme | ffprobe of fetched MP4 object |
| --- | --- | --- | --- |
| `28:ctrp256` | `ISO-23001-7` (CENC) | `data:` (embedded PSSH) | AAC LC, 44.1 kHz, ~267 kb/s |
| `30:cbcp256` | `SAMPLE-AES` | `skd:` (FairPlay) | AAC LC, 44.1 kHz, ~267 kb/s |
| `37:ibhp256` | `SAMPLE-AES` | `https:` | AAC LC, 44.1 kHz, ~267 kb/s |

Same AAC encode in all three; flavors differ only in DRM packaging.
The `cbcp`/`ibhp` objects were byte-size identical to each other.

### GAMDL source (branch `4.0`, fetched from GitHub)

- Non-web playback = `GET amp-api.music.apple.com/v1/play/assets`
  (`id`, `kind=song`, `includeLicenseUrls`, `hlsEncryption=CBC`,
  `hlsProfile=enhancedHls`) — `PlaybackEndpoints.get_assets`.
- ALAC is identified by audio **group name**
  (`audio-alac-<rate>-<depth>`), Atmos by group `audio-atmos-*`
  (`media/song/stream.py`, `match_hls_codec`).
- Source order in GAMDL: `WRAPPER_HLS` (wrapper-v2 `GET /playback`)
  first when a wrapper is configured, then `ASSET_ENHANCED_HLS`.
  Wrapper client endpoints: `GET /info`, `GET /session`,
  `POST /session/login|challenge|restore`, `GET /playback`,
  `GET /session/credentials`, `POST /key`.

### Live test of `/v1/play/assets` with this account's MUT + bearer

- `enhancedHls`: master playlist with real Atmos variants where the
  trait exists — Hotel California / Blinding Lights:
  `audio-atmos-2768` (`ec-3`, ~770 kbps) and `audio-atmos-2448`
  (`ec-3`, ~450 kbps), all `SAMPLE-AES` + `skd:` (FairPlay).
  Time (no atmos trait): AAC groups only.
- **No ALAC audio group in any direct surface tested** (enhancedHls,
  no-profile standard master, webPlayback flavors). Consistent with
  GAMDL's README: ALAC effectively requires the wrapper path.
- Omitting `hlsProfile` downgrades to a 3-variant AAC master;
  omitting `hlsEncryption` returned no variant codecs at all.

### Revised conclusion

- **Atmos (ec-3/JOC): obtainable directly** via `/v1/play/assets`
  enhancedHls with existing MUT+bearer auth — no wrapper needed for
  the rendition *listing*. What remains gated is a licensed FairPlay
  playback session for the `skd:` samples (proxy-host wrapper track,
  archive section 3 option B), plus AVR passthrough on the client.
- **ALAC lossless: wrapper-required** on current evidence. GAMDL's
  own source tries the wrapper master first for exactly this reason.
- Toggle/fallback design (guide section 7) is unchanged: AAC ctrp
  remains the universal fallback under both.
