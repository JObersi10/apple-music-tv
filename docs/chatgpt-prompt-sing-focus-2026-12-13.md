# ChatGPT prompt — Sing slider never receives D-pad focus (Android TV / Compose)

Copy everything below into ChatGPT.

---

I'm building an Android TV / Fire TV app in Jetpack Compose (androidx.tv.material3, D-pad navigation, SDK 30). I have a vocal-attenuation ("Sing") amount control that is a **vertical pill slider** on the Now Playing screen, and **D-pad focus never lands on it** — so its focus highlight never shows and the user can't adjust it with the remote.

## Layout
The Now Playing screen is a full-screen `Box`. On the LEFT is the album cover (a non-focusable `Box` with the artwork) and below it the transport controls (prev / play-pause / next, each a focusable button). On the RIGHT half is a large **lyrics panel** full of focusable lines. The Sing slider sits **immediately to the right of the cover**, placed with:

```kotlin
SingAmountSlider(
    singMix = state.singMix,
    onChange = { playerVm.setSingMix(it) },
    exitFocus = playFocus,                 // OK on the slider returns focus to play/pause
    modifier = Modifier.align(Alignment.CenterEnd).offset(x = 48.dp)
        .graphicsLayer { alpha = chromeAlpha },
)
```

## The slider composable (abridged)
```kotlin
Box(modifier.size(36.dp, 110.dp).graphicsLayer { scale... }) {
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp))
            .background(if (editing) ... else if (focused) ... else darkBase)
            .focusable()
            .onFocusChanged { focused = it.isFocused; if (!it.isFocused) editing = false }
            .onKeyEvent { /* OK enters edit mode; Up/Down adjust only while editing, else return false */ }
    ) {
        // level fill + thumb + mic glyph + percent
    }
    if (focused || editing) {
        // white scrim + 4dp white border overlay — drawn on top, UNMISTAKABLE when focused
    }
}
```

## What I've verified
- The highlight overlay is correct and bold (55% white scrim + 4dp white border on top of the fill). A screenshot taken while the user believed they were "hovering" the slider shows **no border, no scrim, default fill** → `focused` is never becoming `true`.
- So this is NOT a styling problem. **Focus simply never arrives on the slider's `.focusable()` node.**
- The slider is a small (36×110dp) target wedged between the non-focusable cover (left) and the large lyrics panel (right/below). My hypothesis: Compose's 2D focus search, when the user presses D-pad Right/Up from the transport controls, prefers the big lyrics panel (or the controls keep focus) and never selects the small pill. The slider has `.focusable()` but **nothing explicitly routes INTO it** (no `focusProperties` on a neighbor points to it, and it has no `focusRequester`).

## What I need
1. In Compose for TV, what's the most reliable way to make this small off-to-the-side `.focusable()` pill **reachable by D-pad** from the transport controls, **without** breaking the existing nav (prev/play/next, the lyrics/queue switcher that `next` routes right into, the top nav bar above, and the "⋯" menu)? Show the `focusRequester` + `focusProperties` wiring on both the slider and the neighbor(s).
2. How should I decide the entry direction (Up from play-pause? Right from the cover/controls?) given the geometry, and how do I keep an explicit exit back to play-pause (I already call `exitFocus.requestFocus()` on OK)?
3. A concrete way to **prove which element currently steals the focus** — e.g., a minimal `onFocusChanged` logcat tag on each candidate — so I can confirm the fix on-device.
4. Gotchas: does `Modifier.offset(x = 48.dp)` (vs `absoluteOffset`/padding) change the node's bounds for focus search? Does `graphicsLayer { alpha = chromeAlpha }` (which can be 0 while chrome is fading) make the node unfocusable or unreachable while alpha≈0? Should the slider be inside the same `focusGroup()` as the transport row?

Give me the smallest, lowest-risk change, and explain the focus-search reasoning so I understand why it wasn't landing.
