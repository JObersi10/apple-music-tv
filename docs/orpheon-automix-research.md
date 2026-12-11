# Orpheon AutoMix — how it works, with vocals (research notes, 2026-12-11)

Source: `github.com/kota-zo/Orpheon` (read-only clone in `temp/orpheon-ref/`, GPL-3.0-only —
**reimplement ideas, never copy code**; standing policy in CLAUDE.md). Read:
`docs/automix/README.md`, `docs/automix/segue-design.md`, `base/automix/.../MixPlanner.kt`,
`VocalRisk.kt`, `SungSpans.kt`, `segue/{SegueCompact,OrpheonPolicy,OrpheonStyles,SongMap}.kt`.
Companion: `docs/claude-handoff-orpheon-vocals.md` (what Muse is implementing from this).

## Pipeline: analysis → plan → execute

1. **Analyse once, cache ~10 KB/song.** Decode to mid/side @22.05 kHz; spectral-flux onsets
   (40 log bands + sub-150 Hz) + Beat This! small0 int8 ONNX (metre + downbeats). Fit a
   constant beat grid: whole song, else head/tail grids (60-90 s → 45 s → 25 s edges; a mix
   only needs the edges). Per-bar level/bass/high/voice-centre/novelty, sections, Camelot
   key, content start/end. On their flagship S24: 5-11 s/song — unproven on our MT8696.
2. **Plan = data.** A policy (Compact default; OrpheonPolicy in their lab) writes a
   `SeguePlan` (µs times, dB/Hz lanes); a validator refuses stale grid/audio keys; the
   engine (`SegueDeck` in an AudioProcessor keyed to presentation time) executes blindly.
   Windows are 2/4/8/16 bars, scored on: B's strong beat landing as A leaves, A's loud
   bars left out, aligned vocal activity, key distance, tempo gap, phase error.
3. **Playback:** two decks, songs never handed between players. B prepared 15 s early at
   entry −2.5 s run-up, speed via AudioTrack playback params (no Sonic drain), muted start,
   PLL nudges speed every 20 ms (≤8% muted, ≤2% audible), bass swap + top cuts via per-deck
   3-band EQ. Styles: BLEND (bass handed over at a shared downbeat 25-75% through, −80 dB
   4th-order isolator), CUT (tempos far apart), FADE (no grid, 6 s equal-power). Segue
   shapes THIN/DARK/OVERLAP/HANDOVER/PLAIN are just lane drawings picked by hash of the
   pair. Skip (Next) mixes too; same-album gapless tracks don't. Their own caveat: **no
   constant is measured yet** — all `[I]` proposals pending their bench.

## Vocals: three layers

### 1. Detection — three tiers, best available wins
- **Spectral heuristic** (`VocalRisk.estimate`, per ~2 s bar): voice-band centre (mid/side)
  absolute + excess-over-median, × mid prominence × activity. Mono gets an honest shrug.
  Bench verdict: finds only ~1/3 of sung bars at policy threshold.
- **Learned model** (`VocalRisk.learned`, no lyrics): logistic regression on per-bar features
  vs song medians, fitted on lyric-labelled bars. Ranking 0.86 vs 0.71 raw. Locked mixes
  with >2 s of two-voices-at-once fall **53% → 17%** when judged against timed lyrics.
- **Timed lyrics** (`SungSpans`/`withSung`): where timed lyrics exist on-device they
  **replace** the estimate outright (≥5 sung lines; end = last word end else next line
  capped 7 s). Clashes >2 s fall **53% → <1%**; windows shorten themselves; locked share
  25% → 19% (the unmixable pairs). Confidence is carried (known 0.9 vs guessed 0.5) and
  weights every vocal cost.

### 2. Planning avoidance
- `coVocal`: only the audible middle **15-85%** of the window counts; both bars > risk 0.6;
  returns longest clash run + total. Soft version `vocalOverlap` = risk product weighted by
  4x(1−x) audibility.
- Placement costs: exits prefer **instrumental endings**, entries prefer **instrumental
  intros/phrase starts**, sung material after A's window costs, preferred-length blends
  must pass vocal checks or shorten.
- `vocal-clear` idea: B's lead vocal starting over A's costs **×3** in candidate scoring.

### 3. Execution mitigation
- **Vocal carve:** unavoidable clash → outgoing song's core band **−7 dB** from just before
  B's vocal onset (0.4 s ramp). Duck, don't double.
- **Gentle-tempo:** pitch-stretch artefacts are most audible on voices — cap the stretch,
  don't lock far-apart pairs (off by default in their lab; trades locked share for quality).
- **Resample trick:** within ±1%, resample instead of time-stretch (pitch drift <17 cents,
  no Sonic artefacts), restore after. We currently always Sonic.
- No vocal separation anywhere. Unavoidable = shorter window, cut, or carve.

## Us vs Orpheon today

| | Orpheon | Apple Music TV |
|---|---|---|
| Analysis | Offline decode + Beat This + fitted grids, cached | Live BeatProcessor BPM + Spotify API BPM; no grids/downbeats/phase |
| Exit | Chosen bars, prefers instrumental tail | Fixed last ~10 s (END) / ≥75% energy-decay (Dynamic) |
| Entry | Chosen phrase/instrumental start in B | B always from 0:00 |
| Vocals | Per-bar risk, 3 tiers incl. lyrics; co-vocal scoring; carve | Outgoing only, Dynamic only (`!overSungLine` veto). END/mix-now ignore vocals; incoming unchecked |
| Tempo lock | Measured stretch ratio, PLL, AudioTrack params, gentle restore | BPM ratio (½/1/2, ≤±8%), Sonic, 4 s glide-back |
| Mix sound | Per-deck EQ lanes (bass isolator, sweeps, carves) | Volume-only equal-power fade |

## Cheap wins for us (no ONNX, no full decode) — we already own their best signal: timed lyrics

1. Sung spans from already-fetched/preloaded lyrics for **both** songs (next song's lyrics
   are prefetched into `lyricsCache` at queue time — `prefetchLyrics`).
2. Co-vocal deferral for natural fires (END window): if A is mid-line and B's first sung
   line starts inside the fade window, wait for A's line to end (bounded) instead of
   fading voice-over-voice. **← being implemented now, see handoff doc.**
3. Entry offset into B's intro — deferred: needs lyrics-display offset handling at the flip.
4. Outgoing duck via Sing processor during unavoidable clash — deferred: processor is a
   shared singleton today, needs per-player check first.
5. Stretch guard on sustained vocals — deferred with #4.

Not worth it here: lifting GPL code; full-song decode + ONNX on MT8696; the 5 shapes /
bass-isolator engine (needs per-deck AudioProcessor lanes we don't have on cfExo).

## Addendum 2026-12-11 (later same day): planner-lite implemented

At user direction ("do what you think is best, I just want AutoMix to sound the best"),
Muse implemented the cheap-wins slice in `PlayerViewModel.kt` (uncommitted, Claude builds):

- `MixPlanLite` + `planMixLite()` scored per natural fire from sung spans (both songs,
  incoming from `lyricsCache`) + Spotify pitch-class key: **entry offset** (start B up to
  30 s in so its first vocal lands ≥1 s after A's last sung end in the window; never into
  the vocal itself), **fade cap 5 s** on harsh key relations (semitone dist 1/6/11) while
  vocals are in the window, **vocal duck** (outgoing deck ×0.55 smoothed while both decks
  are inside sung spans, in the fade loop), **stretch cap ±6%** over vocal windows
  (gentle-tempo). One `AMIX plan: …` log line per affected fire.
- Still NOT built: offline/ONNX analysis, beat grids/phase lock, per-deck EQ lanes
  (bass isolator, filter-sweep shapes), echo sends, Sing-processor duck, resample path.
  Those need a device-cost probe and/or per-player processor work — see handoff doc.

## Addendum 2026-12-11 (deep re-read): more to steal, ranked for Claude

Deep-read `docs/automix/README.md` + `segue-design.md` end-to-end (the first pass skimmed).
Ours today = planner-lite (above) + live onset/API BPM + volume-only equal-power fades on
two ExoPlayers. Ranked additions that fit THIS architecture (no ONNX, no offline decode,
no GPL code — ideas only):

| # | Idea (Orpheon source) | Cheap version here | Effort / risk |
|---|---|---|---|
| 1 | **Bass handover** (`bass-handover` idea; BLEND isolator swap at 25–75%, −80 dB band kill) | New always-in-chain `BassIsolationProcessor` per player (pass-through at 0 dB): out = in − band + band·gain, band = 2× one-pole LP @150 Hz. Fade loop drives gains: incoming bass killed until swap (~50–60% of window, or beat-aligned when locked), swap over ~1 beat, outgoing bass out at swap. Needs processor-instance refs for main/cf decks (factory currently anonymous — store them). Biggest audible upgrade for locked blends; also helps plain fades. | Medium / CPU on always-on path — probe first |
| 2 | **AudioTrack playback-params lock** (README: Sonic drains processors on speed change = hard switch; `setEnableAudioTrackPlaybackParams(true)` applies at once) | Enable on cfExo only; our lock+glide-back then avoids Sonic drain/rebuild mid-fade. Within ±1% this resamples (pitch <17 cents, no stretch artefacts — their "small speed changes" note). A/B on device vs current Sonic path; revert if ugly. | Low / A-B test |
| 3 | **Level-matched arrival** (BLEND: "B louder than A brought to A's level, then back over 8 s"; summed gains bounded) | Scale cf start volume so incoming loudness ≈ outgoing (use GainProcessor's remembered integrated figure when known), ramp to 1.0 over ~4–8 beats after flip. Also softens the user's first-listen volume jumps generally. | Low–Med |
| 4 | **Echo tail** (`echo-tail` idea; delay-out style: outgoing leaves as ¾-beat echo) | Feedback delay line in a per-deck processor, wet ramped only in the fade's last ~20% (or on mix-now cuts). Hides dry cuts — ideal for skip-mixes. 1 s ring buffer, mono tap. | Medium |
| 5 | **Wait-for-beat mix-now** (Next mixes from A's next downbeat; 2nd Next instant) | Mix-now arm waits ≤~1.2 s for BeatProcessor phase ≈ 0 before firing the fade; second Next during the wait fires immediately. No downbeat grid needed (phase fraction suffices). | Low |
| 6 | **Shapes: THIN_SWAP / DARK_SWAP** (segue-design shapes table) | When locked + no vocal clash, pick by pair-hash: outgoing LP sweep down (8 k→800 Hz) + incoming HP opening up, or mirror. Needs a sweepable one-pole LP/HP pair per deck (share #1's processor class). Volume-only OVERLAP/HANDOVER already approximates the level shapes. | Medium (with #1) |
| 7 | **Album continuity = no mix** (`ALBUM_CONTINUITY`; same-album sequential tracks run gapless) | If next queue song is same album + consecutive track number, skip AutoMix firing (plain gapless advance). Check queue metadata carries album/trackNo; if not, needs a DTO field — scope it first. Caution: standalone vs proxy advance paths. | Low–Med |
| 8 | **Lock gating by energy/danceability** (OrpheonPolicy danceability/family rules; gentle-tempo) | When Spotify features exist for both: don't tempo-lock if |energyΔ| > ~0.3 or either is a ballad-class (low danceability+energy); plain fade instead. Prevents weird locks. | Low (proxy must be up) |
| 9 | **Camelot key scoring** (key distance ×2 in blend score; relative major/minor = same wheel position) | Extend planner-lite harsh-semitone check to prefer same/relative/neighbour Camelot positions when choosing fade length/entry offset. AudioFeatures.key is pitch class; Spotify `mode` needed for Camelot — check cache, add field if absent. | Low |
| 10 | **Fade centred on content end** (`fadeEndDb` −20 dB, `fadeEndOffsetUs`) | If outgoing energy has decayed to ~silence well before file end (live tracks, long tails), centre/advance the fade there instead of at file-end−window. Dynamic already uses energy decay; generalize it. | Medium |

Explicitly NOT recommended here: offline decode + Beat This!/ONNX grids (5–11 s/song on a
flagship phone — unproven-too-slow on MT8696); loop-out gesture (needs in-processor slice
looping + seek-proofing); learned vocal-risk model (timed lyrics already cover most of the
catalogue; revisit only for no-lyrics tracks); copying any GPL code (license).

## Sing "underwater" — evidence + suspects (2026-12-11, for Claude)

User report: Sing sounds more underwater. Live log evidence (build 15:46+detector tree):
detector logged `[SING] vocal range ~100Hz-12000Hz — Sing band narrowed` 2 s after Sing ON
(mix=0.10 at that moment, rock track) — i.e. it WIDENED past the 120 Hz–9 kHz default
(clamps allow 100/12000) because centre-energy was flat across bands. So in that sample the
narrowing did NOT cause the hollowness; suspects, in order:

1. **Base algorithm:** subtracting the phase-shifted 2×HP+2×LP bandPass(mid) from mid comb-
   filters the centre — freq-dependent group delay means partial cancellation + resonant
   hollow, worse at higher mix and in the transition bands. Intrinsic "underwater".
2. **Detector widening:** retune clamps (HP≥80, LP≤14000) let the band grow beyond default;
   wider band = more centre subtracted (incl. 80–120 Hz body). Fix: clamp retune to
   HP∈[120,800], LP∈[2400,9000], never wider than default; log line should say "retuned",
   not "narrowed", when it widens.
3. **voiceScale floor 0.5:** even when no voice is detected, half the mix amount is subtracted
   from the centre whenever Sing is on — constant hollowness on instrumental sections.
   Consider lowering floor (0.5→~0.25) and A/B on device.

Ask Claude to A/B on-device (bypass vs mix 0.5/0.7/1.0 on a vocal track), try the clamp fix,
and only then consider group-delay compensation (delay mid by a few samples pre-subtraction —
partial, freq-dependent, last resort) or a one-pole-difference band (smoother phase, gentler
edges). Do not retune blind.
