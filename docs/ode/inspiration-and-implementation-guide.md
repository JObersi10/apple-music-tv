# GAMDL inspiration: lossless + Dolby Atmos for Apple Music TV

_Researched 2026-12-14 from https://github.com/glomatico/gamdl (README, current main) and from this repo's own server code. Companion: docs/lossless-work-archive-2026-12-10.md._

> Scope note: this guide is about playback of your own subscription's renditions through your existing LAN proxy, using documented public interfaces (GAMDL's README, wrapper-v2's documented services, Apple's web/catalog surfaces). It deliberately does not document DRM key extraction or decryption internals — where a rendition is only available behind a licensed playback session, the guide routes through that session (wrapper / FairPlay track) instead of around it.

## 1. What GAMDL actually does (auth, from the README)

The `#authentication` anchor no longer exists as its own section; auth is documented under **Prerequisites** + **Optional Dependencies -> Wrapper**:

### Path A — browser cookies (default)

- Export Netscape-format cookies while logged in at https://music.apple.com (Firefox: "Export Cookies" add-on; Chromium: "Get cookies.txt LOCALLY").
- GAMDL takes `cookies.txt` (`--cookies-path`, default `./cookies.txt`), derives the media-user-token + storefront from it, and verifies `active_subscription` before any playback request (`AppleMusicApi.create_from_netscape_cookies`).
- Needs: Python 3.10+, an active Apple Music subscription, the cookies file.

### Path B — wrapper-v2 server (recommended for ALAC)

- Run glomatico's wrapper-v2 server (https://github.com/glomatico/wrapper-v2) and pass `--use-wrapper` / `use_wrapper = true`.
- Account + playback go over HTTP JSON to `--wrapper-url` (default `http://127.0.0.1`); decrypt is a batch TCP service (`--wrapper-decrypt-host/port`, default `127.0.0.1:10020`, "WV2D").
- GAMDL itself is now Python orchestration around a built-in Rust extension (`gamdl._ammuxer`) that does the native media work (wrapper TCP reassembly, MP4/M4A mux).
- **README's key sentence:** "The wrapper is recommended when using the `alac` song codec. ALAC can be attempted without wrapper, but it probably won't work due to API limitations… Song codecs other than `alac` do not require the wrapper. Cookies can be skipped when using the wrapper."
- With the wrapper you log in with credentials on the wrapper side; compatible FairPlay streams decrypt through it, others fall back to the `--drm-backend` (`widevine` using a built-in `.wvd`, or `playready` with your own `.prd`).

### Codec menu (GAMDL `--song-codec-priority`, default `aac-web`)

| Codec | What it is |
| --- | --- |
| `aac-web` | AAC 256 kbps, 44.1 kHz (the web-player rendition) |
| `aac-he-web` | AAC-HE 64 kbps |
| `aac`, `aac-he` | up to 48 kHz non-web variants |
| `aac-binaural`, `aac-he-binaural`, `aac-downmix` | spatial-rendered variants |
| **`atmos`** | **Dolby Atmos 768 kbps** |
| `ac3` | AC-3 640 kbps |
| **`alac`** | **ALAC up to 24-bit / 192 kHz** |
| `ask` | interactive selection |

Inspiration takeaway: GAMDL treats codec as a **playback-request parameter with a fallback priority list**, not as a post-hoc transcode decision. That is exactly the seam your proxy is missing (see section 3).

## 2. How your server works today (the relevant seams)

From `server/src/index.ts`, `server/src/auth.ts`, `server/src/routes/stream.ts`:

- **Auth already exists and is close to GAMDL Path A.** `auth.ts` persists a MUT (media-user-token) + storefront in `server/auth-state.json`, and scrapes the web bearer JWT from the `music.apple.com` JS bundle (refreshed every 12 h or on 401 via `invalidateBearer()`). Catalog/UI traffic uses MUT + bearer — same token family GAMDL derives from cookies.
- **Playback is web-surface only.** `getStreamParams()` POSTs to `play.itunes.apple.com/.../webPlayback` (`salableAdamId` / `universalLibraryId`), then picks an asset by flavor: `28:ctrp256` -> `32:ctrp64` -> any `ctrp` -> any URL. That surface returns AAC renditions; it is not the surface that hands out ALAC/Atmos.
- **The variant picker actively avoids lossless.** `resolveMediaPlaylist()` (master playlist) picks the best variant **under 500 kbps** — comment in code: "avoids ALAC/lossless". Even if a master playlist offered a >500 kbps variant, your code discards it before the decrypt script ever sees it.
- **Decrypt/remux stage is codec-aware.** `server/stream_decrypt.py` probes the decrypted codec (`_dec_codec()`, `is_lossless`) and currently *transcodes* lossless sources down to AAC (`TARGET_KBPS`, default 256k). Per `docs/lossless-work-archive-2026-12-10.md`, a `PRESERVE_LOSSLESS` stream-copy branch was built, verified locally, then removed 2026-12-10 because live `ctrp` assets probed as ~300 kbps AAC (five tracks measured) — i.e. the preserve logic was fine, the web-surface source simply wasn't lossless.
- **Cache key is codec-blind.** `cachePath(songId)` -> `<songId>.mp4` in `$TMPDIR/am_stream_cache`, 500 MB LRU cap ("a lossless fallback can be 350 MB" is already anticipated in a comment). Serving an AAC cache entry for a track later requested as ALAC/Atmos would silently play the wrong rendition.

## 3. The gap, in one paragraph

Your proxy can already *handle* a lossless source if one arrives (probe + transcode today; stream-copy is a small, previously-verified change). What it cannot do is *obtain* one: the web playback surface + the <500 kbps variant cap guarantee AAC. GAMDL's lesson is that ALAC/Atmos come from **asking a different playback surface with an explicit codec preference** (non-web flavors, or a wrapper-backed playback session), with AAC as fallback — not from transcoding harder downstream.

## 4. Implementation guide (proxy-first, in phases)

### Phase 0 — entitlement probe before building anything (kill criteria live here)

1. Pick 3 known test items: one 24-bit/192 kHz ALAC album track, one Atmos track, one AAC-only track.
2. For each, enumerate **every** asset flavor and **every** master-playlist variant (log `CODECS=` + `BANDWIDTH=` per `#EXT-X-STREAM-INF`) your current stack receives. Relax the 500 kbps cap behind a debug env flag just for this probe.
3. In parallel, request the same items through a GAMDL-style codec-preferring playback request (see Phase 2 provider abstraction) and record which renditions actually come back for *this* account/storefront.
4. **Kill criteria:** if neither surface ever returns ALAC/Atmos for the test items, stop — lossless is gated behind a FairPlay-session track (archive section 3, option B), which is a multi-session project, not a proxy tweak.

### Phase 1 — codec negotiation in your existing proxy (small, safe)

1. **Client capability header.** Android client sends e.g. `X-AMTV-Codecs: atmos,alac,aac` + `X-AMTV-Audio-Out: avr|tv` on stream requests (derived client-side from audio capabilities — see Phase 3).
2. **Provider interface.** Introduce a `PlaybackProvider` seam next to `getStreamParams()`: `web` (today's ctrp path) and `wrapper` (wrapper-v2 HTTP playback, Phase 2). Provider returns `{ streamUrl, adamId, keyUri, codec }`. Selection order = client preference list, falling back to today's `28:ctrp256`.
3. **Variant selection by codec, not bitrate cap.** In `resolveMediaPlaylist()`, prefer variants whose `CODECS` attribute matches the negotiated codec (`alac` / `ec-3` for Atmos JOC / `mp4a` for AAC); keep bandwidth only as tiebreak.
4. **Cache-key fix (required):** `cachePath(songId, codec)` -> `<songId>.<codec>.mp4`, and key `inFlight` jobs by the same pair. Bump the LRU budget discussion: ALAC tracks run ~30-150 MB, Atmos EC-3 ~40-80 MB; 500 MB holds only a handful — consider streaming ALAC without full-file cache (Range-serve from the remux temp file) or a 2-5 GB cap on the Mac.
5. **Remux policy instead of transcode-to-AAC:**
   - negotiated `alac` -> stream-copy into MP4 (resurrect the archive's `PRESERVE_LOSSLESS` branch, but gate it on the negotiated codec, not a global env; keep its validation: rc=0, size >=85% of decrypted, duration within tolerance, else fall back to transcode and log).
   - negotiated `atmos` -> stream-copy the EC-3/JOC audio into MP4 untouched. **Never** let the AAC transcode path touch it (it would destroy the objects).
   - negotiated `aac` -> exactly today's behaviour.

### Phase 2 — wrapper provider (the part that unlocks non-web renditions)

1. Run wrapper-v2 locally on the Mac (it is a server: HTTP account/playback + WV2D batch decrypt on TCP 10020 — see its README for setup; login happens wrapper-side, so your proxy never sees the Apple ID password, only its own wrapper token).
2. Wire it behind the Phase-1 provider seam: for `alac`/`atmos` requests, ask the wrapper for playback of the ADAM id with codec preference (GAMDL's `--song-codec-priority` is the reference semantics); serve the resulting rendition through the same cache/remux pipeline.
3. Keep the web/ctrp provider as automatic fallback on any wrapper error (offline, no such rendition, expired session) — playback must never hard-fail because a lossless master doesn't exist for that track. Most of the catalog is AAC-only.
4. Treat wrapper as a **separate session** from your MUT/bearer catalog auth (the FairPlay archive section 3 makes the same point: MUT is not a playback session for these renditions). Use a spare Apple ID for spike work, per that archive's advice.

### Phase 3 — Android client (Fire TV app)

1. Probe capabilities once at startup (`MediaCodecList` for an ALAC decoder, audio/display capability flags for Dolby Atmos passthrough) and send them as the Phase-1 headers. Cache the probe; don't re-probe per track.
2. ExoPlayer/Media3: prefer the negotiated track; surface a "Lossless" / "Atmos" badge from the stream response metadata, not from the audio track alone.
3. **Atmos honesty check:** Atmos only reaches ears if the chain is Fire TV -> AVR/soundbar (eARC passthrough) -> Atmos-capable sink. On TV speakers it's badge-only (core-channel decode). The archive's verdict stands: Atmos v1 = badge + passthrough where the sink supports it; don't promise object audio from built-in speakers.
4. ALAC decode on MTK Fire TV hardware is **unproven** (archive section 3) — probe first; if no ALAC MediaCodec, fall back to the FFmpeg renderer already in-tree for the app, and only for cleared (your-proxy-served) streams.

## 5. Auth comparison for your setup

| | GAMDL cookies path | wrapper-v2 path | Apple Music TV today |
| --- | --- | --- | --- |
| Credential | Netscape `cookies.txt` from logged-in browser | Apple ID login on the wrapper server | MUT in `auth-state.json` + scraped bearer JWT |
| Playback surface | amp-api with codec/flavor preference | wrapper HTTP playback + WV2D decrypt | `webPlayback` (AAC only) |
| ALAC | "probably won't work" | **recommended** | never requested |
| Atmos | codec `atmos` in priority list | via wrapper playback | never requested |
| Token lifetime | cookie/session expiry, re-export manually | wrapper-managed session | MUT persisted; bearer re-scraped up to 12 h |

Practical recommendation: keep today's MUT+bearer for catalog/library (it works, it's already persisted/refreshed), and add wrapper as a *separate playback provider* rather than replacing auth. Don't copy GAMDL's cookies-file flow into the server — you already have the harder half (MUT acquisition/persistence) solved.

## 6. Risks / unknowns to verify early

- **Rendition availability per account/storefront** — Phase 0 exists because the Dec-10 archive measured only AAC from `ctrp`; expect most tracks to fall back.
- **Variant `CODECS` signalling** in Apple's master playlists (does the ALAC variant advertise `alac`, and Atmos `ec-3` with JOC profiles?) — Phase 0 probe answers this.
- **Wrapper-v2 availability/maintenance** — GAMDL lists it as optional; pin a version, don't float `main`.
- **Cache/bandwidth:** your existing abort-background-jobs logic matters more at lossless sizes; a 150 MB ALAC prefetch competing with foreground playback will hurt.
- **Secrets hygiene:** `auth-state.json`, cookies, wrapper credentials stay in `server/.env` / gitignored state (already the repo's convention) and the proxy's LAN bind (`0.0.0.0:3000`) means anyone on the LAN can use your MUT through it — acceptable on a trusted home LAN, worth an allowlist if that changes.

## 7. Toggle & fallback semantics (required design)

Lossless/Atmos must be an **opt-in toggle layered over today's pipeline**,
never a replacement for it. The existing web/ctrp AAC path stays the
permanent fallback and the default behaviour.

### The toggles (three independent gates, all must pass)

1. **Server master switch (operator):** `LOSSLESS_PLAYBACK=0` by default in
   `server/.env`. Off = proxy behaves byte-for-byte as today; codec
   preferences from clients are ignored. This is also the kill switch if a
   provider misbehaves.
2. **Client user setting (end user):** Fire TV app Settings > Audio >
   "Lossless (ALAC)" toggle and, separately, "Dolby Atmos" toggle. Both
   default **off**. Off = client sends no codec preference header at all,
   so the server takes today's exact code path.
3. **Per-track availability:** the provider actually returns that rendition
   for that ADAM id on this account/storefront (Phase 0 probe territory).

### Fallback chain (never hard-fail on the toggle)

For every stream request, resolve in this order and stop at the first hit:

1. Requested rendition via wrapper provider (only if gates 1+2 pass and the
   client asked for `atmos`/`alac`).
2. Existing path, unchanged: `28:ctrp256` -> `32:ctrp64` -> any `ctrp` ->
   flavorless direct upload (`is-itunes-stream` handling included).

Any wrapper error — offline, no lossless/Atmos master for that track,
expired session, provider timeout — falls through to step 2 silently
(log it, count it, never surface an error to playback). Most of the
catalog is expected to land on step 2 even for toggle-on users; that is
success, not failure.

### Honesty rules for the UI

- Show the "Lossless"/"Atmos" badge only when the stream response says
  that rendition was actually served (`servedCodec` in the stream
  metadata). Never badge from the toggle state alone.
- Toggling off must not purge the lossless cache; it only changes future
  requests. Toggling back on reuses cached renditions (cache keys are
  per-codec per Phase 1).
- Prefetch follows the toggle: with lossless off, prefetch stays AAC-sized
  as today; with it on, prefetch uses the negotiated codec and remains
  subordinate to foreground playback via the existing abort sweep.
- Roll out in order: toggle plumbing + fallback first (default off, zero
  behaviour change), provider second. If Phase 0 kills the provider idea,
  the toggle simply never gets enabled server-side and nothing shipped
  can regress.

## 8. TL;DR

Lossless via your proxy is **plausible but gated**: the plumbing (probe, remux, cache) mostly exists — the missing piece is a playback surface that will actually hand you an ALAC/Atmos rendition, which today means the wrapper path (GAMDL's own recommendation for ALAC) behind a codec-negotiating provider seam, with the <500 kbps variant cap and codec-blind cache key fixed first. Do Phase 0 before believing any of it.

## 9. Phase 0 probe results (2026-12-14, in `docs/ode/probes/`)

`probe_phase0.py` ran the server's own auth + `webPlayback` flow for the
five archive tracks. Full data: `probes/results.json`, summary:
`probes/RESULTS.md`. Headline: catalog `audioTraits` include
`hi-res-lossless`/`atmos` for these tracks, yet `webPlayback` returned
only AAC flavors (cbcp/ctrp/ibhp, 256/64 tiers, 44.1 kHz) and a
single-variant media playlist for every one — there is no discarded
>500 kbps master variant for songs. The gate is the playback surface,
not your variant picker, which is why section 7 keeps the current AAC
path as fallback and puts ALAC/Atmos behind the wrapper provider.

Hands-dirty follow-up (same day, scripts in `probes/`): per-flavor
fetches show `28:ctrp256` = CENC/Widevine (`data:` PSSH),
`30:cbcp256` = FairPlay `SAMPLE-AES`/`skd:`, `37:ibhp256` =
`SAMPLE-AES`/`https:` — all the same AAC encode. GAMDL's non-web
surface is `GET /v1/play/assets` on `amp-api.music.apple.com`
(`hlsEncryption=CBC&hlsProfile=enhancedHls`): live-tested with this
account's MUT+bearer, its enhanced master **does** carry Atmos
(`audio-atmos-2768/2448`, `ec-3` ~770/450 kbps, FairPlay `skd:`) for
Atmos-trait tracks, but **no ALAC audio group** (`audio-alac-*`) in
any direct surface (enhanced, standard, or webPlayback). So: Atmos
rendition listing needs no wrapper (the FairPlay playback session
behind the `skd:` samples still does), while ALAC remains
wrapper-first in GAMDL's own source order (`WRAPPER_HLS` before
`ASSET_ENHANCED_HLS`). Details: `probes/RESULTS.md`.

Sources: https://github.com/glomatico/gamdl README (Prerequisites, Wrapper, Song Codecs, Embedding), `server/src/routes/stream.ts`, `server/src/auth.ts`, `server/stream_decrypt.py`, `docs/lossless-work-archive-2026-12-10.md`, `docs/ode/probes/RESULTS.md`.
