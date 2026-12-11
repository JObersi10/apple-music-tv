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
