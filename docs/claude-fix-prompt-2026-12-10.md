# Paste into Claude's session — fix list from today's device test (2026-12-10)

Context: user tested the new build (Recently Played shelf, play reporting,
see docs/claude-handoff-prompt-2026-12-10.md). Four issues from the TV/phone
test round are YOUR lane. **Lossless is closed**: the user had it removed
same-day and archived (docs/lossless-work-archive-2026-12-10.md, uncommitted) —
don't re-add PRESERVE_LOSSLESS, flavor changes, or anything FairPlay.
Just fix these:

## 1. Guest queue phone page: "site can't be reached" / invalid response
Root cause already found: `InAppWebServer.createListenerSocket()` TLS init
fails on this Fire TV (`NoSuchAlgorithmException: 1.2.840.113549.1.5.12
SecretKeyFactory not available` — PKCS12 key unwrap) and falls back to
plain HTTP, but `serverUrl()` hardcodes `https://` always. The guest
QR/link therefore points an https:// URL at a plain-HTTP socket.
Fix: track whether TLS actually succeeded (e.g. a `tlsActive` flag set in
createListenerSocket) and make `serverUrl()` return the real scheme.
Every consumer (guest QR/URL, sign-in relay banner, :8080 status url)
must agree with the actual listener. Verify on-device: phone opens the
guest page with zero cert errors in fallback mode.

## 2. Guest queue redesign + live updates + modern web UI
- The phone guest page (`guestHtml` in InAppWebServer.kt) is dated and
  static-feeling: give it a modern web UI (current design language,
  dark TV-app look, big touch targets, artwork thumbnails).
- **Live updates**: queue changes made on the TV (add/remove/reorder,
  now-playing changes) must reflect on the phone page without manual
  refresh — poll an existing/plausible endpoint or SSE; keep it cheap
  (the TV already has :8081 event stream + /api/log plumbing patterns).
- **The queue gets stuck**: reproduce — guests report edits sometimes
  not applying / page freezing. Likely suspects: auth token expiry
  mid-session (guestAuthorized/query token), stale state after TV-side
  reorder, or handlers blocking. Diagnose from logs, fix root cause,
  and make failure states visible on the phone page instead of hanging.
- **QR placement**: once the Now Playing artwork layout is fixed (item 4),
  put the guest-queue QR in the top-left corner of the NP screen.
  Until then don't move it.
- Keep the security invariants: permission levels per guest, token-gated
  links, no credentials/secrets in URLs or logs.

## 3. Get Info dialog steals no focus
Opening Get Info (⋯ menu) leaves D-pad focus on Now Playing behind the
dialog; the remote appears dead inside it. `GetInfoDialog`
(NowPlayingScreen.kt:2727) already calls `scrollFocus.requestFocus()` in
a `LaunchedEffect(Unit)` — it plainly doesn't stick (likely fires before
attach). Make focus land in the dialog reliably (retry until attached /
request after global layout / initial focus on the Done button is also
acceptable if scroll-on-Down still works). Verify: open Get Info with the
remote, Down scrolls the sheet, Back/Done dismisses, focus returns to NP.

## 4. Now Playing artwork + seek bar clipping
The seek/progress bar clips away at the bottom. The left column
(NowPlayingScreen.kt ~L350–627) is fixed-height with weight spacers:
cover is width-derived only (`npCoverSz = npColW*0.753`, ~260dp at
1080p), and with title/artist/mixing-pill/transport row (+ Sing slider
when on) the column overflows 540dp-tall screens — spacers collapse to
0 and the progress bar is what gets cut. Fix properly: cap cover size by
available height too (e.g. min(width-derived, ~42% of screen height)),
and re-check the biased-down centering (2.4:1 spacers) still reads well.
Constraints: keep the cover+title+artist+controls block together, the
idle-breathe scale on the cover only (no group translate — see the
comment at L352, it breaks MotionCover lock), and arrow-key focus order
(play → seek bar) intact. Screenshot-verify at 1080p with Sing ON (worst case).

## Out of scope for this list
- Lossless anything (removed/archived at user direction — see top).
- Apple play reporting 401s: hooks fire correctly ([RPT] logs confirm),
  Apple's activity endpoint returns 401 to our payload — Muse is
  handling the server-side retry/diagnosis. Don't remove the toggle/hooks.
- Heavy Rotation shelf 400s in the server log (/v1/me/history/heavy-rotation)
  — pre-existing Apple-side rejection, cosmetic; fix only if trivial.

Report back per item: root cause, change, and the on-device/phone check
you ran. User will retest on the TV + phone.
