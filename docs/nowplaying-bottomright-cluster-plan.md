# Now Playing — bottom-right button cluster: idea & plan

_Status 2026-12-10 night: **experiment built, installed, eyeballed, deferred.**
Code removed from working tree; TV build `22:21:48` still has it until next install.
This doc is the resurrection kit._

## The vision (user's sketch annotations on Apple's Sing promo frame)

Apple's Music Sing TV frame: cover left, big karaoke lyrics right, full-width seek
bar along the bottom, minimal chrome. User's marker outlined an **L** — an arm
along the bottom and an arm up the right edge — as where controls should live,
instead of growing the transport row / ⋯ menu.

Refinements arrived at across the conversation:

- **Keep the current screen.** No layout redesign — cover left, lyrics right,
  transport row and seek bar exactly as built. This is an _addition_, not a rebuild.
- **Keep the Sing slider pill** (shown while Sing is on). No −/+ buttons.
- **Keep Sing itself** (⋯ toggle + pill) untouched.
- **Big-screen lyrics** remain the centrepiece of the right half.
- Add **one-tap Add** and **Info** — currently buried in ⋯ (Add was a mystery
  `+` icon in the toggle strip; Info a text row).
- The `⋯` menu reorder (AutoMix into toggle strips, Add as labelled row,
  Queue Panel row, dividers) was planned alongside but is **separable** —
  see `docs/claude-handoff-2026-12-11-night.md` and the menu plan in chat history.

## What was actually built (the experiment)

In `ui/screens/NowPlayingScreen.kt`, all in one isolated, annotated block:

- **Cluster:** `NpToggleIcon` row at `Alignment.BottomEnd`
  (padding end 52dp, bottom 84dp — bottom offset clears the NextUpToast zone),
  three 44dp buttons: `Glyph.LYRICS` (only when lyrics non-empty → opens
  fullscreen lyrics), `Glyph.ADD_TO` (→ existing AddTo dialog), `Glyph.INFO`
  (→ existing GetInfo dialog). Same `logAction("CLUSTER …")` pattern as menu.
- **Visibility:** gated on `chromeAlpha > 0.02f` + `graphicsLayer alpha`, so it
  fades/collapses with chrome on idle exactly like the transport row.
- **Hamburger kept:** the Google-TV Panel transport button was _not_ removed in
  the experiment (split-the-experiment decision). The full vision replaces it
  with a "Queue Panel" row in ⋯ — not yet done.
- **State hoisting (kept after revert):** `showAddTo` / `showGetInfo` moved from
  inside the controls `Column` up next to `fullScreenLyrics`, because
  the cluster lives at root-Box scope. Harmless, arguably cleaner; keep.

## Navigation (the hard part — why explicit focus chains)

Problem: geometric D-pad search sends Right-from-Next straight into the big
lyrics panel (a focusable Canvas surface), eating focus. Fix used explicit
`focusProperties` + requesters:

| From | Right | Left |
|---|---|---|
| Next | cluster first (Lyrics if present, else Add) | ▶/⏸ |
| Lyrics btn | Add | Next |
| Add btn | Info | Lyrics btn / Next |
| Info btn | ⋯ (`moreFocus`) | Add |

- Requesters added at the `playFocus` declaration site: `moreFocus`,
  `nextBtnFocus`, `clusterLyricsFocus`, `clusterAddFocus`, `clusterInfoFocus`.
- `Next` got `.focusRequester(nextBtnFocus).focusProperties { right = … }`;
  the ⋯ button got `.focusRequester(moreFocus)`.
- Lyrics panel keeps its own escape hatch (Left → `playFocus`); deliberate
  entry from above still works, accidental entry from the bottom row doesn't.
- Idle park unchanged (focus rests on ▶/⏸; preview-key handler wakes chrome).

## Why deferred ("has potential, but leave it out for now" — user)

- Eyeballed on device: promising, not conclusive. User undecided on look.
- Open risks if revived as-is:
  - Focus chains vs conditional rows (lyrics absent mid-load, Sing pill
    appearing, Guest Queue row toggling) — needs a remote-in-hand pass.
  - Cluster vs NextUpToast proximity at bottom-right (mitigated by 84dp offset,
    unverified visually at track-end moment).
  - Up-direction from cluster still geometric → lands in lyrics by design;
    confirm that's wanted.

## Resurrection checklist

1. Re-add the cluster block (see git diff of the 22:21 build era / this doc's
   layout notes) + 5 requesters + Next/⋯ focus modifications. ~40 lines, one file.
2. Decide the hamburger question: keep Panel button, or swap it for a
   "Queue Panel" ⋯ row (Google TV must retain a path).
3. Nail navigation on device: Right-chain, silent-Sing case (cluster always
   visible with chrome — Add/Info don't depend on Sing), idle wake landing.
4. Decide Up-from-cluster behaviour explicitly (lyrics entry vs blocked).
5. Build, install `--no-streaming`, dumpsys-verify; watch :8081 `CLUSTER …` logs.

## Related motion fix (kept, separate)

`MotionCover` scale matched to the static cover's constant 1.02×
(`breatheScale = 1.02f` in `NowPlayingScreen.kt`): previously 1.0→1.01, so at
idle the static cover's corner point poked ~1.5dp past the motion plane's
rounded corner (visible at bottom-right). Independent of the cluster; do not
revert with it.
