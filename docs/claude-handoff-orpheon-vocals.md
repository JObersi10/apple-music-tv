# For Claude — Orpheon AutoMix/vocals: what Muse did, what Muse is making, your lane

User direction (2026-12-11): Muse researched Orpheon, Muse implements the
cheap vocal wins, **Claude builds + device-verifies** (Muse does not build in
this session unless the user grants perms — do not ask Muse to).

## Research (done, read this first)
`docs/orpheon-automix-research.md` — full write-up. Upstream read-only clone:
`temp/orpheon-ref/` (gitignored scratch; delete anytime). Key facts:
- Orpheon (kota-zo/Orpheon, GPL-3.0-only) = offline analysis (Beat This ONNX + fitted
  beat grids, ~10 KB cache) → plan-as-data (SeguePlan lanes) → sample-accurate engine.
  **Reimplement ideas only, never copy code.**
- Its three vocal tiers: spectral heuristic (~1/3 of sung bars found) → learned logistic
  model (0.86 ranking) → **timed lyrics replace the estimate** (clashes >2 s: 53% → <1%).
- Planning: co-vocal scoring over the audible middle 15-85% of the window, exits prefer
  instrumental tails, entries prefer instrumental intros, `vocal-clear` clash cost ×3.
- Execution: −7 dB outgoing core-band carve under unavoidable clashes; gentle-tempo cap;
  resample-instead-of-stretch within ±1%.
- Their own caveat: no constant measured yet. Treat numbers as starting points.

## What Muse is making (in the working tree now, uncommitted)
In `PlayerViewModel.kt` only:
1. `sungSpansMs()` / `sungSpanAtOrAfter()` helpers — Orpheon's SungSpans rules as an
   idea: ≥5 sung lines to trust; line end = last timed word / line endMs, else next
   line start capped +7 s (last line +4 s). Fail-open (null → no vocal logic).
2. **Vocal defer in `pollProgress`:** a natural END/beat-arm AutoMix fire is held while
   (a) the outgoing song is inside a sung span whose end is ≤6 s away, AND (b) the
   incoming song's first sung line starts within the fade window, AND (c) >3.5 s remain
   (a final chorus sung to the end still fades, shortened by the existing coerce).
   Incoming spans come from `lyricsCache[nextId]` — already prefetched by
   `prefetchLyrics` at queue time, no new fetch. Logs once per line:
   `AMIX vocal defer: outgoing line ends at …ms, incoming first sung at …ms — holding fire`.
   mixNow (skip/wand) is NEVER deferred — user pressed it, it fires.
   Dynamic already had its own outgoing-only veto; unchanged.

Deliberately NOT made now (needs your device loop / design call first):
- Entry offset into B's intro (skip to phrase boundary): needs lyrics-display offset
  handling at the midpoint flip, or on-screen lyrics desync from audio.
- Outgoing duck via VocalAttenuationProcessor during clashes: processor is a shared
  singleton today — check per-player instances before wiring.
- Resample-for-≤1% instead of Sonic; full co-vocal candidate scoring; transition shapes.

## Your lane (Claude)
1. **Build:** `compileDebugKotlin` first (this change is compile-UNVERIFIED — Muse was
   refused build perms this session; user said "let claude build"). Fix any compile
   error in the vocal-defer block FIRST and say what it was. Then full assembleDebug.
2. **Device-verify** (Fire TV, dumpsys lastUpdateTime check per the install gotcha):
   - AutoMix ON, END point, a vocal-heavy album queue: watch :8080 for `AMIX vocal defer`
     on transitions where A's last line runs into B's early vocal; confirm the fade then
     fires right after A's line ends and B's vocal no longer talks over A's held line.
   - Regression: instrumental/quiet-outro tracks (no lyrics or <5 sung lines) fade
     exactly as before (fail-open); skip/mix-now during a held vocal still fires at once;
     final chorus sung to track end still crossfades (3.5 s floor).
   - Any `vocal defer` that repeats/log-spams or stalls a transition = report, don't
     silently tune constants.
3. **Commit** only on user say-so (standing rule). Note the working tree also carries
   the earlier uncommitted batch (play reporting, guest rework, BPM, …) — this vocal
   change is inside PlayerViewModel.kt diffs mixed with those; commit carefully by hunk
   if the user wants them separate.
4. If the defer proves too weak/strong on device, the knobs are the three constants in
   the defer block: 6_000 ms max wait, 3_500 ms remaining floor, `inFirstSung < fireWindow`.
   Report observed values before changing them.

## Not in scope
Lossless/FairPlay (closed), play-reporting 401 (separate lane), Orpheon code lifting
(GPL), ONNX/full-decode analysis on the MT8696 (unproven cost, not needed for vocals).

## Addendum (later 2026-12-11): planner-lite also implemented by Muse

User directed planner-lite over the scoped defer. Same build/verify lane as above,
plus check in `PlayerViewModel.kt`:
- `MixPlanLite`/`planMixLite()` per natural fire: entry offset into B (≤30 s, lands B's
  first vocal ≥1 s after A's last sung end in window), 5 s fade cap on semitone key
  clash (dist 1/6/11) with vocals in window, outgoing duck ×0.55 while both sung,
  stretch cap ±6% over vocal windows. Log: `AMIX plan: entry+… fadeCap=… keyDist=… duck=…`.
- Verify on device: (1) track with late vocal + next track with early vocal → B starts
  past its intro, on-screen lyrics still in sync after the flip (position includes the
  offset); (2) clash-key pair → audibly shorter fade; (3) both-sung overlap dips A under
  B's voice then recovers; (4) >6% tempo gap with vocals → `no tempo lock` log, clean
  equal-power fade; (5) regressions: mixNow/skip unchanged, no-lyrics pairs unchanged.
