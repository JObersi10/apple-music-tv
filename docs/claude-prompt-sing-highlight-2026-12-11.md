You are taking over two Sing (Apple Music Sing vocal attenuation) issues on the
Apple Music TV app (Android TV/Fire TV, branch feat/radio-artist-shazam-v2,
Fire TV 192.168.0.13:5555). Read docs/muse-handoff-2026-12-11.md first for full
session context. Build with:
  cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
    ./gradlew :app:assembleDebug -Pkotlin.compiler.execution.strategy=in-process --console=plain
Install: `adb -s 192.168.0.13:5555 install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk`
(force-stop the app first if you hit INSTALL_FAILED_INSUFFICIENT_STORAGE), then
ALWAYS verify `dumpsys package com.applemusicktv | grep lastUpdateTime` matches now.
Device log: curl -s http://192.168.0.13:8080/logs (filter SING). Do NOT `git add -A`.
Commit only when the user says so.

ISSUE 1 — Sing focus highlight doesn't lighten on hover (user's words: "when sing
is highlighted it wont lighten up... red pill only pops when I CLICK on it, I wanna
see the grey get lighter when I'm HOVERING").
Two Sing controls exist in NowPlayingScreen.kt:
(a) SingAmountSlider (vertical pill right of cover, ~line 1248): focusable, OK enters
    editing (red border/fill), Up/Down adjust while editing. Its focused background was
    0x59FFFFFF over an opaque red FILL child that covers up to 90% of the pill at high
    mix — the wash sits behind the fill, so hover was near-invisible. Screencap pixel
    analysis (21:43) confirmed the pill itself was present but unfocused-looking
    (outside-fill pixels = dark artwork, no white border, no scale) at the moment the
    user believed it highlighted — either focus hadn't landed on the pill or had moved.
(b) NpToggleIcon MIC_SING tile in the ⋯ menu second strip (~line 704): shared
    AmClickBox component (ui/components/AmComponents.kt:144), focusedColor switches
    background on focus for all tiles; user still reports Sing specifically doesn't
    lighten like the others.
Attempts already installed (build 21:45:39, dumpsys-verified): slider gets
animateFloatAsState scale 1.08 on focus, 3dp border when focused/editing, focused bg
0xCCFFFFFF (solid light grey, dark percent text), editing bg 0x66FA233B; menu tile
focused colors brightened (active 0xA8FA233B, inactive 0xFF5E5E6B).
YOUR JOB: reproduce WITH THE USER holding the remote (adb keyevents get dropped when
the TV window lacks focus — don't fight that). Verify focus actually LANDS on the
pill and on the menu tile (log `focused`/`isFocused` flips via a temporary Log.i if
needed, or screencap-diff). If focus lands but highlight still doesn't read, the
suspects are: (1) border drawn UNDER the fill child (border modifier vs child draw
order — may need an explicit overlay Box drawn last inside the pill), (2) translucent
wash over bright artwork (go fully opaque light grey for focused), (3) focus state
resetting on recomposition/Crossfade slot reuse in the slider. Fix so hover is
UNMISTAKABLE at any mix level (0% and 100%), editing still distinct (red), and the
⋯-menu tile matches its neighbours. Screenshot-verify with the user.

ISSUE 2 — Vocals sound separated: "left music, right vocals" (user's friend,
fresh report; user also previously called Sing "underwater").
Context: Sing = VocalAttenuationProcessor subtracting a phase-shifted biquad
bandpass of the mono MID from mid, sides untouched, plus an adaptive detector that
retunes the band from centre-vs-side sub-band energy (sung-span gated). User has
ruled: keep Sing's DSP as-is for now and label it Experimental (done in DevMenu) —
so diagnose first, do NOT redesign the algorithm without the user's on-device A/B.
Suspects, ranked:
(1) Inherent mid/side subtraction: removing centre vocal leaves side reverb/chorus
    intact → residual vocals image wide/detached while dry music stays put; the
    biquad band's group delay phase-shifts the subtraction, smearing the centre
    (the "underwater" hollowness). Detector widening to 100Hz-12000Hz was logged
    live on a flat-profile rock track (clamp retune to <=120Hz-9kHz is still TODO).
(2) Channel handling elsewhere in the chain: Vocal math itself is symmetric
    (outL=midOut+side, outR=midOut-side — verified); GapConcealProcessor is
    per-channel ring-based; BeatProcessor is pass-through. Re-verify no swap exists.
(3) AutoMix both-converge/crossfade summing two decks (perceived image weirdness
    during/after locked fades; headroom 0.85x was added for clipping — see handoff).
(4) Listening position/TV speakers (off-axis) — rule out by A/B from centre.
YOUR JOB: A/B with the user, same song, centre seat: Sing OFF vs ON at mix 0.3/0.7/1.0,
note detector range logs (`[SING] vocal range ~...`). If separation tracks Sing ON,
confirm suspect (1) with the user present, then propose the smallest DSP change
(e.g. also attenuate side band partially in the vocal band, or clamp the detector +
reduce voiceScale floor from 0.5) and get their sign-off before implementing.
Report findings in docs/muse-handoff-2026-12-11.md session log.
