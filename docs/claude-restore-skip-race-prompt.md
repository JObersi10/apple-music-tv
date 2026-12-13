# Paste into Claude's session — restore/skip race (old song plays after skip)

Bug (user-verified on Fire TV, 2026-12-10, build with play-reporting + BPM):
after a cold start with a deferred restore armed, the user presses Play
(restore starts loading), then immediately presses Next/skip. The skipped-to
song starts loading, BUT a few seconds later the RESTORED (old) song becomes
audible and plays for several seconds, then hard-switches to the new song.
The user hears the wrong track under the new track's title/artwork.

## Evidence (device log, abridged, times AST)
- 16:14:33 restoreState idx=308 posMs=26218 "I Love You So" — deferred (paused)
- 16:15:30 togglePlayPause restore=true  → startPendingRestore() begins async build
- 16:15:34 KEYCODE_MEDIA_FAST_FORWARD → "skip while paused → hard skip (no automix)"
  → next() → playQueueItem idx=309 "Messages from the Stars" [standalone]
  (clearMediaItems, standalone decrypt ~5s)
- 16:15:36.9 [AMCENC] fg decrypt finishes (the RESTORED song's source)
- 16:15:37.7 READY pos=26238 dur=160287 (restored song!) isPlaying=true
  → old song audible ~5s under the new song's UI
- 16:15:42.9 READY pos=0 dur=254127 → new song finally starts (hard switch)

## Root cause (PlayerViewModel.kt)
startPendingRestore() (~L1603) launches viewModelScope { build source;
setMediaSource/setMediaItem; prepare; play } with NO generation guard.
playQueueItem's standalone branch has the guard (`val myGen = ++playGen`
… `if (myGen != playGen) return@launch`), but the restore path doesn't
participate: playQueueItem increments playGen and sets pendingRestore=null
(~L1880, which only stops a not-yet-started restore), yet an already-running
restore build completes afterwards and unconditionally sets media + plays,
clobbering the skip's in-flight load. The skip's own completion then wins
last, producing the audible old→new hard switch.

## Fix
1. In startPendingRestore(), capture a generation before launching:
   `val restoreGen = ++playGen` (playGen already exists — reuse it).
2. After the async build (both standalone-src and proxy-uri branches),
   before any setMedia* call: `if (restoreGen != playGen) { log + return }`
   — log e.g. `PLR restore superseded (gen) — dropping stale load`.
3. Make sure the LIVE RADIO early branch (ra.*) is unaffected (it delegates
   to playLiveStation synchronously — leave as is).
4. Preserve existing behavior: resume position seek (posMs), prefetch of
   next song after a successful restore, standaloneActive state updates.
   Only the superseded completion must become a no-op.
5. While in there, sanity-check the symmetric hole: playSong(Song)'s async
   standalone completion — confirm it also gen-checks (playQueueItem does;
   verify playSong can't resurrect a superseded track the same way). Fix
   only if the same bug exists; don't refactor broadly.

## Verify on device
- Cold-start the app (restore armed, player_state from a previous session),
  press Play, then within ~1s press Next. Expected: restored song NEVER
  becomes audible; new song starts when its load finishes; log shows the
  "restore superseded" line and exactly one READY for the new song.
- Regression: plain restore resume (Play, wait) still loads at saved
  position and plays; normal skip during a standalone load still lands on
  the final tapped song (existing gen guard untouched).
- Build assembleDebug, install --no-streaming -r to 192.168.1.246,
  verify dumpsys lastUpdateTime is fresh (don't trust the push line alone).

Out of scope: TLS/:8080 scheme bug, guest queue, seek-bar/Get Info focus,
anything lossless/BPM/reporting. Those are handled elsewhere.
