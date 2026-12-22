package com.applemusicktv.ui.screens

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.palette.graphics.Palette
import androidx.tv.material3.*
import androidx.tv.material3.Border
import android.os.Build
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil.Coil
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.applemusicktv.data.network.LyricLine
import com.applemusicktv.data.network.LyricWord
import com.applemusicktv.ui.viewmodel.NavigationViewModel
import com.applemusicktv.ui.viewmodel.NowPlayingBackground
import com.applemusicktv.ui.viewmodel.PlayerViewModel
import com.applemusicktv.data.GuestLevel
import com.applemusicktv.ui.components.Glyph
import com.applemusicktv.ui.components.BadgeImage
import com.applemusicktv.util.QrCode
import com.applemusicktv.ui.components.AmClickBox
import androidx.compose.foundation.clickable
import com.applemusicktv.ui.viewmodel.RepeatMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** DIAGNOSTIC: off = don't spin up the motion-artwork video decoder (CPU test). */
private const val MOTION_ENABLED = true

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    playerVm: PlayerViewModel,
    navVm: NavigationViewModel,
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by playerVm.state.collectAsState()
    val song = state.currentSong

    val toggleCount by navVm.toggleQueue.collectAsState()
    val showQueue = toggleCount % 2 == 1

    // While a track is still being fetched/decrypted (isLoading), freeze the clock: the seek bar
    // and lyrics must not advance before there's actually audio. Resumes when playback really starts.
    val smoothProgress = rememberSmoothProgressMs(state.progressMs, state.isPlaying && !state.isLoading)

    DisposableEffect(Unit) {
        playerVm.nowPlayingVisible = true
        onDispose { playerVm.nowPlayingVisible = false }
    }

    val artistFocusHolder = remember { FocusRequester() }

        // Screensaver state is declared here (not lower down) so the backdrop can react to it: when
        // idle mode kicks in and the user hasn't opted to keep the beat, the backdrop drops to plain
        // black regardless of the chosen mode. (These are read inside the Box below via closure.)
    var screensaverOn by remember { mutableStateOf(false) }
    var lastInteractionMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Auto-hide chrome (clock, controls, queue) after a short idle so a steady state is just
    // artwork + orbs. Only D-pad NAVIGATION brings it back — the media transport keys deliberately
    // don't, so play/pause/skip from across the room leaves the clean view alone.
    var chromeVisible by remember { mutableStateOf(true) }
    var lastNavMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Programmatic focus parks (idle park below, per-song play focus) must not read as
    // "the user just arrived" via the root onFocusChanged wake — that wake used to fire
    // 1.7s into the idle settle, snap chromeVisible back to true, and abort the whole
    // idle transition (cursor visibly jumping to play/pause as controls popped back).
    // Suppress the wake briefly after a programmatic park; real nav keys still wake via
    // the onPreviewKeyEvent path, and touch via the touch-to-wake overlay.
    var parkSuppressWakeUntilMs by remember { mutableLongStateOf(0L) }
    Box(
        modifier = modifier.fillMaxSize()
            // Arriving into Now Playing from the top nav with the REMOTE (D-pad focus enters this
            // screen) wakes the chrome, same as a nav keypress — otherwise you'd land here with the
            // controls still hidden and have to press again. hasFocus flips false→true when focus
            // first enters any child; that's the "came in from the nav bar" moment.
            .onFocusChanged { if (it.hasFocus && System.currentTimeMillis() > parkSuppressWakeUntilMs) { val now = System.currentTimeMillis(); lastNavMs = now; chromeVisible = true } },
    ) {
        LaunchedEffect(chromeVisible, lastNavMs) {
            if (!chromeVisible) return@LaunchedEffect
            while (isActive) {
                kotlinx.coroutines.delay(500)
                if (System.currentTimeMillis() - lastNavMs > CHROME_HIDE_MS) { chromeVisible = false; break }
            }
        }
        // Asymmetric transition: dropping INTO idle is a slow ~1.6 s eased settle (chrome fades, art
        // eases into place) so it reads as one deliberate move; coming BACK was a ~240ms near-instant
        // punch intended to feel responsive, but that read as an abrupt snap rather than a fade-in —
        // user asked for a visible fade back from idle, so this is now long enough to actually see.
        val idle by animateFloatAsState(
            if (chromeVisible) 0f else 1f,
            animationSpec = if (chromeVisible)
                tween(380, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            else
                tween(1600, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            label = "idle",
        )
        // This screen's steady-state draw (lyrics Canvas renderer + Lava Lamp + DynamicBackground)
        // already measures ~15-20fps on this device (gfxinfo: 98.87% janky, many 150-1800ms
        // stalls) — fine when nothing else is moving, but during the idle<->active transition it
        // means the chrome/cover animation above only gets 2-3 real frames instead of ~20-90,
        // which LOOKS like a single jarring jump rather than a slide (confirmed via two
        // screenshots one frame apart showing a large single-step size change). Dropping the
        // lyrics renderer's richMotion (glow/blur) for just this transition window gives the
        // chrome animation a clean frame budget without touching the steady-state renderer at all.
        val isIdleTransitioning = idle > 0.001f && idle < 0.999f
        // Cover grow is DECOUPLED from idle: idle's asymmetric spec (240ms back-in vs 1600ms
        // into idle, tuned for the chrome snap) made the artwork shrink ~7x faster than it
        // grew. coverGrow eases symmetrically (800ms both ways); MotionCover receives this
        // same float so its breathe mirror stays pixel-locked through the resize.
        val coverGrow by animateFloatAsState(
            if (chromeVisible) 0f else 1f,
            // Longer + gentle ease both ways so the idle↔regular settle (cover size, the top-weight
            // raise, the breathe) reads as one smooth move instead of a quick reflow.
            // Symmetric ease-in-out (NOT FastOutSlowIn): FastOut's max-velocity-at-t0 made the
            // static cover jump ahead of the SurfaceFlinger plane in the first frames of the
            // wake shrink, so the motion overlay visibly lagged the zoom-out. A gentle start
            // keeps the two layers within a frame of each other throughout.
            animationSpec = tween(1000, easing = androidx.compose.animation.core.CubicBezierEasing(0.45f, 0f, 0.55f, 1f)),
            label = "coverGrow",
        )
        val chromeAlpha = 1f - idle
        // This USED to be its own animateFloatAsState ("topSpacerWeight"), hand-tuned to always
        // match idle's own spec exactly, because this spacer positions the SAME block idle's alpha
        // fades — two independent animations standing in for one value. Every time idle's spec was
        // retuned (e.g. lengthening its return-from-idle duration for a visible fade), this one had
        // to be remembered and retuned to match, and twice it wasn't, which is exactly what read as
        // "the controls and the layout clipping with each other" / "animations all over the place".
        // There is no good reason for these to ever differ — it's the SAME transition, so it is now
        // the SAME value. If the spacer's travel ever needs a different number from idle's alpha,
        // give `idle` an explicit two-value animation (Animatable<Offset> or similar) that drives
        // both outputs from one driver, not a second independent animateFloatAsState tuned by hand.
        val backgroundMode = if (screensaverOn && !state.screensaverKeepBackground)
            NowPlayingBackground.BLACK else state.nowPlayingBackground
        DynamicBackground(artworkUrlTemplate = song?.artworkUrl, songKey = song?.id ?: "", appleBgColor = song?.artworkBgColor, beatAnalyzer = playerVm.beatAnalyzer, beatMultiplier = state.beatIntensity, mode = backgroundMode, playing = state.isPlaying, orbSpeed = state.orbSpeed, reduceMotion = state.reduceMotion, lowPower = state.lowPowerMode)

        if (song == null) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("Nothing playing", color = Color(0xFF666666), fontSize = 18.sp)
            }
            return@Box
        }

        // System clock — top-left
        var clockText by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            val fmt = SimpleDateFormat("h:mm a", Locale.getDefault())
            while (isActive) {
                clockText = fmt.format(Date())
                kotlinx.coroutines.delay(1_000)
            }
        }
        val sleepLabel = when {
            state.sleepAfterSong -> "Sleep: end of song"
            state.sleepTimerEndsAt != null -> {
                val remaining = (state.sleepTimerEndsAt!! - System.currentTimeMillis()).coerceAtLeast(0)
                val mins = remaining / 60_000
                val secs = (remaining % 60_000) / 1_000
                "Sleep: ${mins}:${secs.toString().padStart(2, '0')}"
            }
            else -> null
        }
        if (state.showNowPlayingInfo) Row(
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 28.dp, top = 10.dp)
                .graphicsLayer { alpha = chromeAlpha },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sleepLabel != null) {
                Text(sleepLabel, style = TextStyle(fontSize = 15.sp, color = Color(0xCCFFFFFF), shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f)))
            }
            Text(clockText, style = TextStyle(fontSize = 15.sp, color = Color(0xCCFFFFFF), shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f)))
        }

        // Guest Queue (S6) — master switch + corner-QR visibility, both set in Settings.
        val guestEnabled by playerVm.guestQueuePrefs.enabled.collectAsState()
        val guestLevel by playerVm.guestQueuePrefs.level.collectAsState()
        val guestCornerQr by playerVm.guestQueuePrefs.cornerQr.collectAsState()
        // Always-on scan-to-join QR in the top-right corner: shown only when the feature is on, the
        // level isn't OFF, and the corner toggle is on. Album-tinted translucent card with a music
        // note in the centre; it holds a STABLE token (never rotates while displayed) so a mid-scan
        // phone isn't invalidated. Opening the ⋯ dialog rotates the token and this updates with it.
        val guestOn = guestEnabled && guestLevel != GuestLevel.OFF && guestCornerQr
        if (guestOn) {
            LaunchedEffect(Unit) { playerVm.guestQueuePrefs.ensureToken() }
        }
        val guestToken by playerVm.guestQueuePrefs.token.collectAsState()
        // Fade IN on enable, OUT on disable/screensaver (600ms). The alpha state lives OUTSIDE
        // the enabled gate: gating the whole block on guestOn removed the QR from composition
        // the instant Guest Queue turned off, so the exit tween never ran — it just vanished.
        // Stay composed while (guestOn || alpha > 0) and drop only once the fade completes.
        var qrShown by remember { mutableStateOf(false) }
        LaunchedEffect(guestOn) { if (guestOn) qrShown = true }
        val qrAlpha by animateFloatAsState(
            targetValue = if (!guestOn || screensaverOn || !qrShown) 0f else 1f,
            animationSpec = tween(600), label = "guestQrAlpha",
        )
        if ((guestOn || qrAlpha > 0.01f) && guestToken.isNotBlank()) {
            val accent = rememberArtworkPalette(song.artworkUrl(256), seed = song.id).firstOrNull() ?: com.applemusicktv.data.AccentStore.currentColor()
            GuestCornerQr(
                    url = "${playerVm.guestServerUrl()}/guest?t=$guestToken",
                    accent = accent,
                    // Top-LEFT corner, sized SHORT so the whole card sits ABOVE the cover's top edge
                    // (even in idle where the cover grows + rides highest) — clears the art with margin.
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 6.dp)
                        .graphicsLayer { alpha = qrAlpha },
                )
        }

        val playFocus = remember { FocusRequester() }
        // The lyrics panel (Canvas) is one focusable surface, not a focusable-per-line list — this
        // requester lets it receive D-pad focus so up/down can select a line and OK can seek.
        val lyricsFocus = remember { FocusRequester() }
        // Bottom-right Lyrics/Queue switcher focus chain (see the switcher block below): geometric
        // D-pad search would send Right-from-Next straight into the lyrics panel, so Next → switcher
        // are chained explicitly instead.
        val nextBtnFocus = remember { FocusRequester() }
        val moreFocus = remember { FocusRequester() }
        val switchLyricsFocus = remember { FocusRequester() }
        val singFocus = remember { FocusRequester() }
        val switchQueueFocus = remember { FocusRequester() }
        // When the chrome hides for idle, park focus back on the play/pause button (after the fade), so
        // the moment you wake it the centre control is the highlighted one — not wherever you'd left it.
        LaunchedEffect(chromeVisible) {
            if (!chromeVisible) {
                kotlinx.coroutines.delay(1700)
                if (!chromeVisible) {
                    parkSuppressWakeUntilMs = System.currentTimeMillis() + 1500
                    runCatching { playFocus.requestFocus() }
                }
            }
        }
        var fullScreenLyrics by remember { mutableStateOf(false) }
        var showAddTo by remember { mutableStateOf(false) }
        var showGetInfo by remember { mutableStateOf(false) }
        // System Back exits full-screen lyrics (the 3-dots menu isn't reachable there).
        androidx.activity.compose.BackHandler(enabled = fullScreenLyrics) { fullScreenLyrics = false }

        // Ambient screensaver: after 10 min of no input while playing, drop to just the
        // drifting background + a small now-playing chip. Any key wakes it.
        // Screensaver can start on a song whose motion URL never loaded (its per-song fetch gave up) —
        // re-trigger the fetch so motion art appears in the screensaver instead of staying static.
        LaunchedEffect(screensaverOn, state.currentSong?.id) {
            if (screensaverOn) playerVm.ensureMotionLoaded()
            // Safety net: a restored song can reach NP with motionUrl still null (restore-paused
            // viewing never hit a play path). This effect is keyed on song id → one attempt
            // per song, no loop.
            if (state.motionUrl == null && state.motionUrlTall == null) playerVm.ensureMotionLoaded()
        }
        // (screensaverOn / lastInteractionMs are declared above so the backdrop can read them.)
        LaunchedEffect(state.screensaverTimeoutMin, state.isPlaying) {
            if (state.screensaverTimeoutMin <= 0) { screensaverOn = false; return@LaunchedEffect }
            val thresholdMs = state.screensaverTimeoutMin * 60_000L
            while (isActive) {
                kotlinx.coroutines.delay(15_000)
                if (state.isPlaying && !screensaverOn &&
                    System.currentTimeMillis() - lastInteractionMs > thresholdMs) screensaverOn = true
            }
        }

        // Cross-dissolve between the player, full-screen lyrics and the screensaver so every
        // switch (and back) animates instead of hard-cutting.
        val npMode = when {
            screensaverOn -> 2
            fullScreenLyrics && state.lyrics.isNotEmpty() -> 1
            else -> 0
        }
        androidx.compose.animation.Crossfade(
            targetState = npMode,
            animationSpec = tween(450),
            modifier = Modifier.fillMaxSize(),
            label = "npMode",
        ) { mode -> when (mode) {
            2 -> AmbientScreensaver(
                song = song,
            ) { screensaverOn = false; lastInteractionMs = System.currentTimeMillis() }
            1 -> FullScreenLyrics(
                lyrics = state.lyrics,
                progressState = smoothProgress,
                offsetMs = state.avLyricsMs,
                song = song,
                isPlaying = state.isPlaying,
                onSeek = { ms -> playerVm.seekToMs(ms) },
                onPrev = playerVm::prev,
                onPlayPause = playerVm::togglePlayPause,
                onNext = playerVm::next,
                onBack = { fullScreenLyrics = false },
                translations = state.lyricsTranslation,
                translationsBg = state.lyricsTranslationBg,
                lyricsScale = state.lyricsScale,
                richMotion = !state.lowPowerMode && !state.reduceMotion,
                credits = state.lyricsCredits,   // always on — Spicy Lyrics requires attribution
                origin = state.lyricsOrigin,
                maker = state.lyricsMaker,
                uploader = state.lyricsUploader,
                romanize = state.lyricsRomanize,
                translateNonLatinOnly = state.translateNonLatinOnly,
            )
            else -> {
        // Responsive sizing: scale the outer padding, the left column and the cover off the actual
        // screen so the split layout holds up on smaller/larger panels (phones, tablets, 720p→4K TVs)
        // instead of the old hardcoded 72/340/256 that cramped narrow screens and under-filled wide ones.
        val npCfg = androidx.compose.ui.platform.LocalConfiguration.current
        val npHPad = (npCfg.screenWidthDp * 0.055f).dp.coerceIn(20.dp, 72.dp)
        val npVPad = (npCfg.screenHeightDp * 0.07f).dp.coerceIn(16.dp, 40.dp)
        val npColW = (npCfg.screenWidthDp * 0.36f).dp.coerceIn(280.dp, 440.dp)
        // Cap by height so the column (cover+title+chrome+progress) never exceeds the screen and
        // clip the scrubber off the bottom — 0.44·height keeps a big cover (~237dp at 1080p) but
        // guarantees the progress bar fits. In idle the chrome collapses, so there's extra room.
        val npCoverSz = minOf(npColW.value * 0.753f, npCfg.screenHeightDp * 0.44f).dp
        // Idle/screensaver cover target (~294dp at 1080p = 0.85 of the 345dp column;
        // trimmed from 0.91/315dp at user request — a little smaller);
        // the cover Box size lerps capped→idle with the idle float (real layout size, so
        // MotionCover fillMaxSize tracks it exactly). Normal mode stays capped (scrubber fits).
        val npCoverIdleSz = (npColW.value * 0.78f).dp
        val coverSz = androidx.compose.ui.unit.lerp(npCoverSz, npCoverIdleSz, coverGrow)
        val npGap = (npCfg.screenWidthDp * 0.045f).dp.coerceIn(28.dp, 56.dp)
        // Aspect-ratio fit: on ultrawide / non-16:9 panels the two-pane Row would otherwise stretch
        // edge-to-edge, leaving a huge empty gap to the right of the lyrics. Cap the content to a
        // ~16:9 width for the current height and CENTER it by padding the slack equally on both sides.
        // 0 on 16:9 and portrait, so those are unchanged; grows only as the screen gets wider than tall.
        val npAspectInset = ((npCfg.screenWidthDp - npCfg.screenHeightDp * 1.9f) / 2f)
            .coerceAtLeast(0f).dp
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = npHPad + npAspectInset, vertical = npVPad)
                .onPreviewKeyEvent { e ->
                    // Navigation only: media keys don't count as activity, so they neither wake the
                    // chrome nor postpone the screensaver.
                    if (e.type == KeyEventType.KeyDown && isNavKey(e.key)) {
                        val now = System.currentTimeMillis()
                        lastInteractionMs = now
                        lastNavMs = now
                        // First nav press just reveals the chrome — consume it so focus doesn't also
                        // jump while everything's still invisible.
                        if (!chromeVisible) { chromeVisible = true; return@onPreviewKeyEvent true }
                    }
                    false
                },
            horizontalArrangement = Arrangement.spacedBy(npGap),
        ) {
            // Left — artwork + info + controls, grouped and vertically centred so idle (controls
            // hidden) doesn't leave an awkward void. Eases up slightly as it settles into idle.
            // Idle breathe = GROW ONLY, no down-drift. A motion SurfaceView ignores a Compose
            // graphicsLayer on any ancestor, so the only transform it can match is a pure scale about
            // its own centre (which is the cover Box's centre). Translating anything made the video
            // drift off the static cover no matter how the math was arranged, so we drop the move
            // entirely: the cover Box scales about its centre, MotionCover scales the PlayerView by the
            // same factor about its centre — identical, zero drift.
            // Coordinated cover+title transition on song change: fade the old cover/title/artist OUT,
            // swap to the new song at the bottom, fade IN. Cleaner than a cross-dissolve of two covers.
            val npContentFade = remember { androidx.compose.animation.core.Animatable(1f) }
            var shownNpSong by remember { mutableStateOf(song) }
            // Key on title/artist too, not just id: live radio keeps ONE station/adam id while the
            // now-playing track (title/artist/art) changes every few minutes, so an id-only effect
            // never fired and the display only refreshed when you navigated away and back.
            LaunchedEffect(song.id, song.title, song.artistName) {
                if (shownNpSong.id == song.id && shownNpSong.title == song.title && shownNpSong.artistName == song.artistName) return@LaunchedEffect
                npContentFade.animateTo(0f, tween(220))
                shownNpSong = song
                npContentFade.animateTo(1f, tween(450))
            }
            Column(
                // Idle breathe = GROW ONLY, no translate. The GROW (scale) lives on the cover Box alone,
                // about the Box's OWN centre, and MotionCover replicates that exact scale about the
                // SurfaceView's own centre — same centre both sides = the video stays locked on the static
                // cover. A *translate* was tried and broke it: moving the whole group shifts the static
                // cover fine (the Box moves as one filled unit) but pushes the fixed video frame down past
                // its fill, exposing the black Box top (a black bar). So: no group translate at all — the
                // cover just grows in place; the controls fade (they don't need the cover to move).
                modifier = Modifier.width(npColW).fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The whole block (cover + title + artist + transport + progress) stays TOGETHER but sits
                // a bit below centre: a bigger top spacer than bottom biases it down, without pinning the
                // controls to the extreme bottom (that over-spread it). On idle the top weight eases down
                // (3.4→2.1) so the art+title ride a bit HIGHER in screensaver mode — a pure layout move
                // (no graphicsLayer translate), so the motion cover stays locked to the static cover.
                Spacer(Modifier.weight(androidx.compose.ui.util.lerp(4.1f, 1.8f, idle)))
                // Live radio: broadcast-style LIVE badge ABOVE the album art.
                if (state.isLiveRadio) {
                    Row(
                        modifier = Modifier.padding(bottom = 10.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(com.applemusicktv.data.AccentStore.currentColor())
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.White))
                        Text("LIVE", color = Color.White, fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    }
                        if (state.servedCodec.isNotEmpty()) {
                            Text(state.servedCodec.uppercase(), color = Color.White, fontSize = 11.sp,
                                fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp,
                                modifier = Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFF2C2C2E)).padding(horizontal = 9.dp, vertical = 3.dp))
                        }
                }
                Box {
                Box(
                    modifier = Modifier
                        .size(coverSz)
                        .clip(RoundedCornerShape(if (state.artworkRounded) 18.dp else 0.dp))
                        .background(Color(0xFF1A1A2E)),
                ) {
                    // Song-change cover transition is the coordinated fade-out/in below (npContentFade on
                    // shownNpSong), not an inline cross-dissolve — so the cover + title + artist move
                    // together. Live radio paused → show the station's own cover (no "current track").
                    // 1000px + ARGB_8888: the shared loader is RGB_565 which banded/softened this 256dp
                    // cover — the one surface stared at up close. Apple serves exact {w}x{h} so this is a
                    // crisp 1000x1000 source downscaled to the box; no source is smaller than this.
                    val coverUrl = if (state.isLiveRadio && !state.isPlaying && state.radioStationArt != null)
                        state.radioStationArt else shownNpSong.artworkUrl(1000)
                    // Fallback FIRST (drawn under the image): many internet-radio stations have no
                    // favicon in the directory, so guarantee something branded shows — the station's
                    // initial on a tinted tile. The real logo fades in on top when it exists.
                    if (state.isLiveRadio) {
                        val letter = (shownNpSong.albumName.ifBlank { shownNpSong.artistName }.ifBlank { shownNpSong.title })
                            .trim().firstOrNull()?.uppercaseChar()?.toString() ?: "♪"
                        Box(Modifier.fillMaxSize().background(
                            Brush.linearGradient(listOf(Color(0xFF2A2A3E), Color(0xFF14141F)))),
                            contentAlignment = Alignment.Center) {
                            Text(letter, fontSize = 96.sp, fontWeight = FontWeight.Bold, color = Color(0x55FFFFFF))
                        }
                    }
                    if (coverUrl != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(coverUrl).crossfade(300)
                                // Full-quality config just for this surface (loader default is RGB_565).
                                .bitmapConfig(Bitmap.Config.ARGB_8888)
                                .allowRgb565(false)
                                .build(),
                            contentDescription = shownNpSong.title,
                            contentScale = ContentScale.Crop,
                            // No overscan scale: match the album-detail framing (Crop at 1.0).
                            // The old 1.02 graphicsLayer made NP art visibly more zoomed-in
                            // than the same artwork on AlbumDetail (user-validated).
                            modifier = Modifier.fillMaxSize()
                                .graphicsLayer { alpha = npContentFade.value },
                        )
                    }
                    // DIAGNOSTIC: motion artwork spins up a SECOND ExoPlayer/video
                    // decoder. Gated off to test whether it starves the audio decoder
                    // (standalone frame-drop chop) on the weak Fire TV.
                    // In PiP, drop the motion decoder entirely: it's a whole second ExoPlayer/video
                    // decoder, and holding it alive through the PiP transition is a memory spike that
                    // the Fire TV's low-memory killer answers by killing us. onDispose releases it.
                    @Suppress("ConstantConditionIf")
                    if (MOTION_ENABLED && state.motionUrl != null && !state.isInPip && !state.lowPowerMode) {
                        // In portrait, prefer Apple's TALL animated variant (the lock-screen cover) when we
                        // have it — it's framed for a portrait stage. Landscape (TV) keeps the square loop.
                        val portrait = LocalConfiguration.current.orientation ==
                            android.content.res.Configuration.ORIENTATION_PORTRAIT
                        val motion = if (portrait) (state.motionUrlTall ?: state.motionUrl!!) else state.motionUrl!!
                        // FIXED layout size (= regular cover), centred in the animating cover Box;
                        // the idle grow is carried by view transform (zoom below), NOT by layout
                        // resize — a SurfaceView reallocating its buffer every frame of the grow
                        // is what made the transition resize in visible pops. Transform-only zoom
                        // is smooth and keeps the buffer (and holder size) constant.
                        // targetSizePx = the cover's CURRENT visual size in px. Measured on-device:
                        // the SurfaceView measures itself to the holder/video size (486px), NOT the
                        // layout size, so a fixed zoom ratio left a ~31px static frame around the
                        // video. MotionCover divides by its ACTUAL measured width instead.
                        // SIMPLER sizing (fixes cold-start bars + low-res): route through the robust
                        // screensaver path (targetSizePx = 0 → setSizeFromLayout + crop-fill + 1.0 base (album framing)
                        // overscan clipped to the box) and size the view to the GROWING cover (coverSz).
                        // Resizing then comes from normal layout — the SurfaceHolder follows the view and the
                        // renderer crop-fills — with NO measured-width division (that division was 0 on cold
                        // start → the video sat native-size top-left = right/bottom black bars + low-res).
                        // Layout size tracks the static cover (coverSz) so the plane is always locked
                        // exactly on it (perfect alignment, fills in both regular + idle). The buffer is
                        // pinned to a FIXED size (idle max) via setFixedSize, so it never reallocates
                        // during the grow — SurfaceFlinger just scales that one buffer to the view bounds
                        // (smooth, no jump, worst-case cold load included). No per-frame refit.
                        // The animated coverSz already drives the grow for both layers. Keep the
                        // SurfaceView and static artwork at identical layout bounds; a separate
                        // 1% view/graphics transform left thin black strips on the right and bottom
                        // on Fire TV even though both were nominally scaled by the same factor.
                        val mq = com.applemusicktv.data.MotionQualityPreferences.pxFor(LocalContext.current)
                        MotionCover(url = motion, idle = 0f, targetSizePx = 0f, fixedBufferDp = npCoverIdleSz, cornerRadius = if (state.artworkRounded) 18.dp else 0.dp, maxVideoWidth = mq.width, maxVideoHeight = mq.height, maxVideoBitrate = mq.bitrate, modifier = Modifier.align(Alignment.Center).size(coverSz))
                    }
                }
                // Apple Music Sing intensity: VERTICAL slider immediately right of the cover
                // (chrome mode only; fades with chrome, leaves composition near idle).
                // Keep the pill COMPOSED whenever Sing is on (not gated on idle) — a node that
                // blinks in/out with the chrome can never reliably receive D-pad focus. It just
                // fades via alpha; it's marked non-focusable while invisible (focusEligible).
                if (state.singEnabled) {
                    SingAmountSlider(
                        singMix = state.singMix,
                        onChange = { playerVm.setSingMix(it) },
                        exitFocus = playFocus,
                        focusRequester = singFocus,
                        downFocus = moreFocus,
                        focusEligible = chromeAlpha > 0.05f,
                        // Fade with the chrome AND with the song-change transition (npContentFade), so
                        // the pill fades out during a crossfade/AutoMix flip like the cover + title.
                        modifier = Modifier.align(Alignment.CenterEnd).offset(x = 48.dp)
                            .graphicsLayer { alpha = chromeAlpha * npContentFade.value },
                    )
                }
                }

                Spacer(Modifier.height(16.dp))

                var showOptionsMenu by remember { mutableStateOf(false) }
                // Loved / disliked state for the ⋯ heart toggles — fetched per song, updated
                // optimistically on tap. Re-tapping the active one clears the rating (value 0).
                var npRating by remember(song.id) { mutableStateOf(0) }
                LaunchedEffect(song.id) { npRating = runCatching { playerVm.getRating(song) }.getOrDefault(0) }
                var showSleepSubmenu by remember { mutableStateOf(false) }
                var showGuestQueue by remember { mutableStateOf(false) }
                if (showGetInfo) GetInfoDialog(song, playerVm) { showGetInfo = false }
                if (showGuestQueue) GuestQueueDialog(playerVm.guestQueuePrefs, playerVm.guestServerUrl()) { showGuestQueue = false }
                if (showAddTo) com.applemusicktv.ui.components.AddToDialog(playerVm, song, onDismiss = { showAddTo = false })

                // Min height = the ⋯ button's 32dp. The button leaves COMPOSITION on idle
                // (below), so without a floor the row shrinks to text height and the artist
                // line jumps up abruptly right as the chrome finishes fading. Pinning the
                // height keeps title→artist spacing constant through the transition.
                Box(Modifier.fillMaxWidth().heightIn(min = 32.dp), contentAlignment = Alignment.Center) {
                    MarqueeText(
                        shownNpSong.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White,
                        letterSpacing = (-0.5).sp,
                        scroll = true,  // long titles auto-scroll (ping-pong, edge-faded)
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 38.dp)
                            .graphicsLayer { alpha = npContentFade.value },
                    )
                    // The ⋯ options button is chrome: it fades out with the controls on idle so the
                    // steady-state view is just artwork + text.
                    if (chromeAlpha > 0.02f) AmClickBox(
                        onClick = { playerVm.logAction("MENU options open"); showOptionsMenu = true; showSleepSubmenu = false },
                        shape = RoundedCornerShape(50),
                        containerColor = Color(0x1AFFFFFF), focusedColor = Color(0x33FFFFFF),
                        modifier = Modifier.align(Alignment.CenterEnd).focusRequester(moreFocus).size(32.dp).graphicsLayer { alpha = chromeAlpha }
                            .focusProperties { if (state.singEnabled && idle < 0.5f) up = singFocus },
                    ) { Box(Modifier.fillMaxSize(), Alignment.Center) {
                        androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                            val r = size.minDimension * 0.07f
                            val cy = size.height / 2f
                            listOf(0.26f, 0.5f, 0.74f).forEach { fx ->
                                drawCircle(Color.White, radius = r, center = androidx.compose.ui.geometry.Offset(size.width * fx, cy))
                            }
                        }
                    } }
                }
                // No gap between title and artist — a fixed spacer here read as an abrupt
                // collapse against the idle chrome fade. Artist sits directly under the title.
                // Artist name is display-only (UNSELECTABLE) — no focus, no click. "Go to Artist"
                // lives in the ⋯ menu, so the name doesn't need to be a D-pad target.
                MarqueeText(shownNpSong.artistName, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = com.applemusicktv.data.AccentStore.currentColor(),
                    scroll = false,
                    modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = npContentFade.value })
                LaunchedEffect(song.id) {
                    // Same programmatic-park suppression: a song advancing while idle must
                    // not pop the chrome back just because focus re-parked on play.
                    // Do NOT steal focus for a USER-driven track change (skip / next / prev / mix-now)
                    // or a crossfade flip: the user is already interacting (on Next, the switcher, the
                    // Sing slider, the seek bar) and yanking focus to play interrupts them. Only a
                    // genuine natural auto-advance (no recent manual nav, no crossfade) re-parks.
                    if (!state.crossfadeActive && System.currentTimeMillis() - playerVm.lastManualNavMs > 2500) {
                        parkSuppressWakeUntilMs = System.currentTimeMillis() + 1500
                        try { playFocus.requestFocus() } catch (_: Exception) {}
                    }
                }
                // "Mixing" glow pill — only while an AutoMix transition runs. Fixed-height slot so
                // the block never jumps when it appears/disappears mid-transition.
                val mixingNow = state.crossfadeActive && state.autoMixEnabled
                val mixingFade by animateFloatAsState(
                    if (mixingNow) 1f else 0f,
                    tween(450, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                    label = "mixingFade",
                )
                // Slot is a FIXED height, always reserved — the pill only FADES in/out inside it, it
                // never resizes the slot. A growing slot shoved the controls + re-centred the whole
                // stack ("mixing pill pushes up everything"). Fixed = zero layout shift; cover and
                // controls stay put, the pill just appears in the gap already there.
                Box(
                    Modifier.fillMaxWidth().height(34.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (mixingFade > 0.01f) {
                        MixingPill(reduceMotion = state.reduceMotion, fade = mixingFade)
                    }
                }
                Row(
                    // The alpha graphicsLayer composites the row into an offscreen buffer sized to
                    // its bounds, which CLIPS the focused play/pause button's 10dp glow while chrome
                    // is mid-fade (alpha != 1). Padding placed AFTER the layer lives inside that
                    // buffer, giving the glow (+1.10x focus scale) room so it isn't cropped. This
                    // padding replaces the old fixed Spacers around the row — adding both pushed the
                    // progress bar off the bottom of the fixed-height column.
                    // Collapse height with chromeAlpha: when idle (chrome faded out) the transport
                    // stops reserving vertical space, so the cover+title drop down and centre instead
                    // of being pinned to the top by invisible controls. Chrome visible = full height.
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            val p = measurable.measure(constraints)
                            val h = (p.height * chromeAlpha).toInt().coerceAtLeast(0)
                            layout(p.width, h) { p.place(0, 0) }
                        }
                        .graphicsLayer { alpha = chromeAlpha }.padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(30.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TransportButton(TransportIcon.Prev, onClick = playerVm::prev)
                    TransportButton(
                        if (state.isPlaying) TransportIcon.Pause else TransportIcon.Play,
                        loading = state.isLoading,
                        onClick = playerVm::togglePlayPause,
                        large = true,
                        // Explicit route INTO the Sing slider (it's a tiny target beside the cover that
                        // spatial focus search never selects). Only when Sing is on + the slider is
                        // actually composed (chrome shown), else Up keeps its default behaviour.
                        // Focus chain to reach Sing: Play --Up--> ⋯ --Up--> Sing (user: Up from play
                        // must NOT jump straight to vocals). Only while Sing is on + chrome shown.
                        modifier = Modifier.focusRequester(playFocus)
                            .focusProperties { if (state.singEnabled && idle < 0.5f) up = moreFocus },
                    )
                    TransportButton(TransportIcon.Next, onClick = playerVm::next,
                        modifier = Modifier.focusRequester(nextBtnFocus)
                            .focusProperties { right = if (showQueue) switchQueueFocus else switchLyricsFocus })
                    // The queue/lyrics toggle now lives in the bottom-right switcher (below) on every
                    // device — it doubles as the Menu control for Google TV / non-Fire remotes that
                    // have no Menu key. No inline transport button needed.
                }

                // ⋯ options dialog
                if (showOptionsMenu) {
                    androidx.compose.ui.window.Dialog(onDismissRequest = { showOptionsMenu = false; showSleepSubmenu = false }) {
                        val menuFocus = remember { FocusRequester() }
                        LaunchedEffect(showSleepSubmenu) { kotlinx.coroutines.delay(100); runCatching { menuFocus.requestFocus() } }
                        Column(
                            Modifier.width(300.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1C1C1E)).padding(vertical = 8.dp, horizontal = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            if (showSleepSubmenu) {
                                NpMenuItem("Back", Modifier.focusRequester(menuFocus), icon = Glyph.BACK) { showSleepSubmenu = false }
                                if (state.sleepTimerEndsAt != null || state.sleepAfterSong)
                                    NpMenuItem("Cancel Timer") { playerVm.cancelSleepTimer(); showOptionsMenu = false }
                                NpMenuItem("End of Song", checked = state.sleepAfterSong) { playerVm.setSleepAfterSong(); showOptionsMenu = false }
                                listOf(15, 30, 45, 60).forEach { min ->
                                    NpMenuItem("$min minutes") { playerVm.setSleepTimer(min); showOptionsMenu = false }
                                }
                            } else {
                                // Quick-toggle strip (fixed 44dp squares): Shuffle · Repeat · Love · Dislike.
                                // Mode toggles (AutoMix / Autoplay / Sing / Sleep) moved into labelled list
                                // rows below so the menu reads as Apple-style grouped sections.
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    NpToggleIcon(Glyph.SHUFFLE, active = state.isShuffled, modifier = Modifier.weight(1f).focusRequester(menuFocus)) { playerVm.toggleShuffle() }
                                    NpToggleIcon(
                                        if (state.repeatMode == RepeatMode.One) Glyph.REPEAT_ONE else Glyph.REPEAT,
                                        active = state.repeatMode != RepeatMode.Off, modifier = Modifier.weight(1f),
                                    ) { playerVm.toggleRepeat() }
                                    NpToggleIcon(Glyph.HEART, active = npRating == 1, modifier = Modifier.weight(1f)) {
                                        val nv = if (npRating == 1) 0 else 1; npRating = nv; playerVm.rateSong(song, nv); showOptionsMenu = false
                                    }
                                    NpToggleIcon(Glyph.HEART_SLASH, active = npRating == -1, modifier = Modifier.weight(1f)) {
                                        val nv = if (npRating == -1) 0 else -1; npRating = nv; playerVm.rateSong(song, nv); showOptionsMenu = false
                                    }
                                }
                                val timerOn = state.sleepAfterSong || state.sleepTimerEndsAt != null
                                // Second icon strip — playback modes (AutoMix / Autoplay / Sing / Sleep):
                                // kept as compact toggle squares instead of four full-width rows so the
                                // whole menu stays short. Active state shows as the filled highlight.
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    NpToggleIcon(Glyph.WAND_RAYS, active = state.autoMixEnabled, modifier = Modifier.weight(1f)) { playerVm.toggleAutoMix() }
                                    NpToggleIcon(Glyph.INFINITY, active = state.autoplayEnabled, modifier = Modifier.weight(1f)) { playerVm.toggleAutoplay() }
                                    NpToggleIcon(Glyph.MIC_SING, active = state.singEnabled, modifier = Modifier.weight(1f)) { playerVm.toggleSing() }
                                    NpToggleIcon(Glyph.MOON, active = timerOn, modifier = Modifier.weight(1f)) { showSleepSubmenu = true }
                                }
                                // ── Lyrics ──
                                if (state.lyrics.isNotEmpty()) {
                                    NpMenuDivider()
                                    NpMenuItem("Full-Screen Lyrics", icon = Glyph.LYRICS) { fullScreenLyrics = true; showOptionsMenu = false }
                                    NpMenuItem("Translate Lyrics", icon = Glyph.TRANSLATE, checked = state.translateLyrics) { playerVm.toggleTranslateLyrics() }
                                }
                                // ── This song ──
                                NpMenuDivider()
                                NpMenuItem("Add to Playlist", icon = Glyph.ADD_TO) { showAddTo = true; showOptionsMenu = false }
                                NpMenuItem("Get Info", icon = Glyph.INFO) { playerVm.logAction("MENU get-info open"); showGetInfo = true; showOptionsMenu = false }
                                if (song.artistId != null) NpMenuItem("Go to Artist", icon = Glyph.ARTIST) { onArtistClick(song.artistId); showOptionsMenu = false }
                                if (song.albumId != null) NpMenuItem("Go to Album", icon = Glyph.ALBUM) { onAlbumClick(song.albumId); showOptionsMenu = false }
                                // ── More ──
                                NpMenuDivider()
                                if (guestEnabled) NpMenuItem("Guest Queue", icon = Glyph.QUEUE) { playerVm.logAction("MENU guest-queue open"); showGuestQueue = true; showOptionsMenu = false }
                                NpMenuItem("Start Screensaver", icon = Glyph.MUSIC_NOTE_TV) { lastInteractionMs = System.currentTimeMillis(); screensaverOn = true; showOptionsMenu = false }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))

                // Column, not Box: PlayerProgressBar emits the bar AND a time row, which a Box would
                // overlap (the elapsed/duration text clipped over the bar).
                // PREVIOUSLY also shrank this node's reported layout height toward 0 as chromeAlpha
                // dropped (biased pow(0.15) curve), on the assumption the shrink would only bite once
                // alpha was already near-zero and therefore invisible. Confirmed on-device (user
                // screenshot + repro) that this was wrong: the duration-row text clipped out well
                // before the bar's own opacity dropped noticeably, mid-fade, not just at the tail end.
                // Report the FULL height unconditionally now — alpha + translationY alone do the fade,
                // so nothing this node draws can ever be measured out of existence. Trade-off: the
                // "idle reclaims the bar's space, block re-centres lower" motion this shrink drove is
                // gone for this node specifically; a correctness bug (content vanishing) outranks that
                // cosmetic reclaim.
                Column(
                    Modifier
                        // Fade + slide DOWN as the chrome hides (was collapsing upward, which read as
                        // "fading up"). translationY is a draw transform so it won't clip at the edges.
                        .graphicsLayer { alpha = chromeAlpha; translationY = (1f - chromeAlpha) * 20.dp.toPx() },
                ) {
                    PlayerProgressBar(
                        progressState = smoothProgress,
                        song = song,
                        playFocus = playFocus,
                        player = playerVm.player,
                    )
                }
                // Detected-quality badge (Apple's own logos): sits further below the progress block,
                // above the nav bar, auto-selected from the playing format. Same fade+slide-down
                // treatment as the progress block above (own layer, not nested inside a size-shrinking
                // node) instead of the old scale-pop, so it animates in step with the rest of the chrome.
                val badgeGlyph = when (state.servedCodec) {
                    "Atmos", "Dolby" -> Glyph.DOLBY_ATMOS
                    "Lossless" -> Glyph.LOSSLESS_LOGO
                    "Hi-Res" -> Glyph.HIRES_BADGE
                    else -> null
                }
                if (badgeGlyph != null && chromeAlpha > 0.05f) {
                    Row(
                        Modifier.fillMaxWidth()
                            .graphicsLayer {
                                alpha = chromeAlpha
                                translationY = (1f - chromeAlpha) * 14.dp.toPx()
                            }
                            .padding(top = 10.dp),
                        Arrangement.Center,
                    ) {
                        BadgeImage(badgeGlyph, height = 15.dp, color = Color.White.copy(alpha = 0.92f))
                    }
                }
                // Smaller bottom spacer than the top one → the whole block sits just below centre.
                Spacer(Modifier.weight(1f))
            }

            // Right — lyrics or queue. Lyrics are content, not chrome, so they stay put on idle;
            // only the queue fades out with the rest of the controls.
            // The "Lyrics • Menu = Queue" hint is a teaching aid, not permanent chrome. Show it only
            // while you're actually working with the panel (it has focus) — and only if the Now Playing
            // info setting is on — then fade it away. It still reserves its row so nothing jumps.
            var rightFocused by remember { mutableStateOf(false) }
            val hintAlpha by animateFloatAsState(
                if (state.showNowPlayingInfo && rightFocused) 1f else 0f, tween(250), label = "panelHint")
            // Real lyrics are content — they stay put on idle. The queue and the "No Lyrics Found"
            // message are chrome, so they fade out with the rest on idle.
            val showingLyrics = !showQueue && state.lyrics.isNotEmpty()
            Column(modifier = Modifier.weight(1f).fillMaxHeight().graphicsLayer { alpha = if (showingLyrics) 1f else chromeAlpha }) {
                val label = when {
                    state.isLiveRadio -> ""       // live radio has no queue/lyrics panel
                    showQueue -> "Queue  •  Menu = Lyrics"
                    state.lyrics.isNotEmpty() -> "Lyrics  •  Menu = Queue"
                    else -> "Menu = Queue"
                }
                Text(
                    label,
                    fontSize = 10.sp,
                    color = Color(0x99FFFFFF),
                    modifier = Modifier.align(Alignment.End).padding(bottom = 6.dp).graphicsLayer { alpha = hintAlpha },
                )
                // Held lyrics snapshot: on skip the OLD lyrics fade OUT (shown from this snapshot), then
                // the snapshot swaps to the new song at alpha 0 and fades IN. Without holding, the panel
                // either vanished instantly (lyrics cleared to empty) or hard-swapped showing the new
                // lines at the PREVIOUS song's timestamp for a frame. Same-song late loads adopt silently.
                val lyricFade = remember { androidx.compose.animation.core.Animatable(1f) }
                var shownSongId by remember { mutableStateOf(state.currentSong?.id) }
                var shownLyr by remember { mutableStateOf(state.lyrics) }
                var shownCredits by remember { mutableStateOf(state.lyricsCredits) }
                var shownOrigin by remember { mutableStateOf(state.lyricsOrigin) }
                var shownMaker by remember { mutableStateOf(state.lyricsMaker) }
                var shownUploader by remember { mutableStateOf(state.lyricsUploader) }
                // Spicy Lyrics' Terms of Service (Attribution) make displaying the provider a
                // binding condition of using their API — "It cannot be absent" — and for a
                // community sync, the uploader/maker must additionally be linked. Track which
                // source actually answered so the credits-off toggle below can never suppress
                // THIS, even though it's free to hide it for sources that don't require it.
                var shownActualSource by remember { mutableStateOf(state.lyricsActualSource) }
                var shownTranslation by remember { mutableStateOf(state.lyricsTranslation) }
                var shownTranslationBg by remember { mutableStateOf(state.lyricsTranslationBg) }
                // Freeze the OLD lyrics' time while transitioning: once the song flips, progressMs resets
                // to 0, and feeding that to the still-shown old lyrics made them jump to line 1 for a
                // split second (the "prev lyrics bleed over the next track"). We sample the live time
                // ~2×/sec while in sync; when the song changes this sampler cancels, holding the last
                // value, so the old lyrics stay put as they fade out. New lyrics render live once adopted.
                var frozenLyricMs by remember { mutableLongStateOf(0L) }
                // After a skip the panel is held blank until this moment, so new lyrics never appear in
                // the first ~0.5s while the track is still settling (the "hang"). Both the prefetched
                // path and the cold adopt path wait for it.
                var lyricsBlankUntil by remember { mutableLongStateOf(0L) }
                // Stop sampling the moment a transition begins (song changed OR a crossfade started), so
                // the frozen value is the pre-transition position.
                val lyricsTransitioning = shownSongId != state.currentSong?.id || state.crossfadeActive
                LaunchedEffect(lyricsTransitioning) {
                    if (lyricsTransitioning) return@LaunchedEffect
                    while (true) { frozenLyricMs = smoothProgress.value; kotlinx.coroutines.delay(500) }
                }
                val lyricProgress = remember {
                    androidx.compose.runtime.derivedStateOf {
                        // Hold while the current song is still loading/decrypting: progressMs can read a
                        // transient non-zero before the track is actually READY, which made the new song's
                        // lyrics "pre-roll" (advance a few lines) and then snap back once it loaded. Only
                        // feed the live clock once it's playing for real.
                        if (shownSongId == state.currentSong?.id && !state.crossfadeActive && !state.isLoading)
                            smoothProgress.value else frozenLyricMs
                    }
                }
                // Fade-out is driven straight off the song id so it fires the instant you skip, before
                // the new song's lyrics have loaded. We DON'T swap the snapshot to the new lyrics here
                // (they're usually still empty at this point — swapping would blank the panel and there'd
                // be nothing left to fade). The old lines fade out holding their own text; the swap +
                // fade-in happen in the adopt effect once the new lyrics actually arrive.
                LaunchedEffect(state.currentSong?.id) {
                    if (shownSongId == state.currentSong?.id) return@LaunchedEffect
                    // Hide the PREVIOUS song's lyrics at once (snap to invisible + clear), so they never
                    // hang on screen while the new ones load. The panel stays blank until the new lyrics
                    // are in hand, then fades in — "invisible until loaded".
                    lyricFade.snapTo(0f)
                    shownSongId = state.currentSong?.id
                    shownLyr = emptyList(); shownTranslation = emptyList(); shownTranslationBg = emptyList()
                    shownCredits = emptyList(); shownOrigin = null; shownMaker = null; shownUploader = null; shownActualSource = ""
                    // Hold the panel BLANK for ~0.5s before bringing the new lyrics in. The new track is
                    // still settling (position snapping to 0, first lines not yet "active") right after a
                    // skip, so showing lyrics immediately looked like a hang. The deliberate blank beat
                    // covers it and the entrance reads clean. The adopt effect (cold fetch) waits for the
                    // same moment.
                    lyricsBlankUntil = android.os.SystemClock.uptimeMillis() + 500L
                    kotlinx.coroutines.delay(500)
                    if (state.currentSong?.id != shownSongId) return@LaunchedEffect  // skipped again
                    // If the next song's lyrics are already prefetched (loadLyrics repopulated state.lyrics),
                    // fade them in now; otherwise the adopt effect fades them in when the cold fetch lands.
                    if (state.lyrics.isNotEmpty() && state.lyricsLoaded) {
                        shownLyr = state.lyrics; shownCredits = state.lyricsCredits
                        shownOrigin = state.lyricsOrigin; shownMaker = state.lyricsMaker
                        shownUploader = state.lyricsUploader; shownTranslation = state.lyricsTranslation; shownTranslationBg = state.lyricsTranslationBg
                        shownActualSource = state.lyricsActualSource
                        lyricFade.animateTo(1f, tween(320))
                    }
                }
                LaunchedEffect(state.lyrics, state.lyricsLoaded) {
                    // Lyrics arrived (or changed) for the current song. Adopt the snapshot, then fade in
                    // if we were still faded out from the skip (the common case: new lyrics land after
                    // the fade-out finished).
                    if (state.currentSong?.id == shownSongId && state.lyrics.isNotEmpty()) {
                        // Honor the post-skip blank window so a fast cold fetch doesn't pop in early.
                        val wait = lyricsBlankUntil - android.os.SystemClock.uptimeMillis()
                        if (wait > 0) kotlinx.coroutines.delay(wait)
                        if (state.currentSong?.id != shownSongId) return@LaunchedEffect
                        shownLyr = state.lyrics; shownCredits = state.lyricsCredits
                        shownOrigin = state.lyricsOrigin; shownMaker = state.lyricsMaker
                        shownUploader = state.lyricsUploader; shownTranslation = state.lyricsTranslation; shownTranslationBg = state.lyricsTranslationBg
                        shownActualSource = state.lyricsActualSource
                        if (lyricFade.value < 1f) lyricFade.animateTo(1f, tween(450))
                    }
                }
                // Credits ("Written by", "Provided by", "Made/Uploaded by") can land AFTER the lyrics,
                // in their own update that doesn't change state.lyrics — so the adopt effect above never
                // re-fires for them. Track them on their own keys so the footer always fills in.
                LaunchedEffect(state.lyricsCredits, state.lyricsOrigin, state.lyricsMaker, state.lyricsUploader) {
                    if (state.currentSong?.id == shownSongId) {
                        shownCredits = state.lyricsCredits; shownOrigin = state.lyricsOrigin
                        shownMaker = state.lyricsMaker; shownUploader = state.lyricsUploader
                        shownActualSource = state.lyricsActualSource
                    }
                }
                // Translation lands ~1s AFTER the lyrics (its own async update that doesn't touch
                // state.lyrics), so the adopt effect never re-fires for it — shownTranslation stayed
                // empty and the gloss never appeared. Sync it on its own key.
                LaunchedEffect(state.lyricsTranslation) {
                    if (state.currentSong?.id == shownSongId) shownTranslation = state.lyricsTranslation; shownTranslationBg = state.lyricsTranslationBg
                }
                // Crossfade: fade the outgoing song's lyrics out the instant the fade starts, so they
                // don't keep scrolling through the first half before the midpoint display flip.
                LaunchedEffect(state.crossfadeActive) {
                    if (state.crossfadeActive) lyricFade.animateTo(0f, tween(400))
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth().fillMaxHeight().onFocusChanged { rightFocused = it.hasFocus }) {
                    if (state.isLiveRadio) {
                        // Live radio: no Up Next (single continuous stream) and no lyrics (can't sync
                        // per-track reliably) — the panel is intentionally empty.
                    } else if (showQueue) {
                        QueuePanel(
                            queue = state.queue,
                            currentIndex = state.queueIndex,
                            userQueue = state.userQueue,
                            onSelect = { idx -> playerVm.playFromQueue(idx) },
                            onSelectUserQueue = { idx -> playerVm.playFromUserQueue(idx) },
                            onMove = { from, to -> playerVm.moveQueueItem(from, to) },
                            leftFocus = playFocus,
                        )
                    } else if (shownLyr.isNotEmpty()) {
                        Box(Modifier.fillMaxSize().graphicsLayer { alpha = lyricFade.value }) {
            val creditsOn = state.showLyricsCredits
            // Spicy Lyrics' ToS make the provider line (and, for a community sync, the
            // uploader/maker links) a BINDING condition of using their API — "it cannot be
            // absent" — so the credits-off toggle must never suppress it when Spicy is who
            // actually answered for what's on screen right now, even though the toggle is free
            // to hide this for sources (Apple native, lrclib) that carry no such requirement.
            val spicyRequiresCredits = shownActualSource == "spicy"
            val showCredits = creditsOn || spicyRequiresCredits
                            SpicyLyricsPanel(
                                lyrics = shownLyr,
                                credits = if (showCredits) shownCredits else emptyList(),
                                progressState = lyricProgress,
                                offsetMs = state.avLyricsMs,
                                onSeek = { ms -> playerVm.seekToMs(ms) },
                                fontScale = state.lyricsScale,
                                isPlaying = state.isPlaying,
                                richMotion = !state.lowPowerMode && !state.reduceMotion && !isIdleTransitioning,
                                origin = if (showCredits) shownOrigin else null,
                                maker = if (showCredits) shownMaker else null,
                                uploader = if (showCredits) shownUploader else null,
                                dpadFocus = lyricsFocus,
                                escapeFocus = playFocus,
                                romanize = state.lyricsRomanize,
                                translations = shownTranslation,
                                translationsBg = shownTranslationBg,
                                translateNonLatinOnly = state.translateNonLatinOnly,
                                romanizeReloadKey = state.jaPackDownloading,
                                durationMs = state.currentSong?.durationMs ?: 0L,
                                autoScrollUnsynced = state.autoScrollUnsynced,
                                smoothScroll = state.smoothLyricScroll,
                                earlyScrollMs = state.earlyScrollMs,
                                seekFadeComp = state.seekFadeComp,
                            )
                        }
                    } else if (state.lyricsLoaded) {
                        // Lyrics view, fetch finished, and this song genuinely has none — say so in the
                        // middle (queue is one Menu press away). Only after loading, never while fetching.
                        // Hold it back ~1.2s first: lyricsLoaded can flip true-but-empty for a frame on a
                        // song change before the real lines land, which flashed "No Lyrics Found"; the
                        // delay lets arriving lyrics (which switch to the panel branch) pre-empt it.
                        // Then fades after 10 s so it doesn't sit forever; resets per track.
                        var showNoLyrics by remember(shownSongId) { mutableStateOf(false) }
                        val noLyrAlpha = remember(shownSongId) { androidx.compose.animation.core.Animatable(1f) }
                        LaunchedEffect(shownSongId) {
                            kotlinx.coroutines.delay(1_200)
                            showNoLyrics = true
                            kotlinx.coroutines.delay(10_000)
                            noLyrAlpha.animateTo(0f, tween(700))
                        }
                        if (showNoLyrics) Text(
                            "No Lyrics Found",
                            fontSize = 16.sp,
                            color = Color(0xFF8E8E93),
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.align(Alignment.Center).graphicsLayer { alpha = noLyrAlpha.value },
                        )
                    }
                    // else: still fetching lyrics — show nothing (no premature "No Lyrics Found").
                }
            }
        }
            }
        } }
        // Bottom-right Lyrics / Queue switcher (Apple-style): two small, borderless, low-opacity icon
        // buttons — quote-bubble = Lyrics, list = Queue. The active view's button is a filled light
        // tile with a dark icon; the other is a dim ghost glyph. This is also the Menu control for
        // Google TV / non-Fire remotes with no Menu key, and shows on Fire TV too. Fades with chrome.
        if (npMode == 0 && chromeAlpha > 0.02f) {
            val hasLyrics = state.lyrics.isNotEmpty()
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 18.dp)
                    .graphicsLayer { alpha = chromeAlpha },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (hasLyrics) NpSwitchButton(
                        Glyph.LYRICS, active = !showQueue, focus = switchLyricsFocus,
                        leftFocus = nextBtnFocus, rightFocus = switchQueueFocus,
                    ) { playerVm.logAction("SWITCH lyrics"); if (showQueue) navVm.toggleQueuePanel() }
                    NpSwitchButton(
                        Glyph.QUEUE, active = showQueue, focus = switchQueueFocus,
                        leftFocus = if (hasLyrics) switchLyricsFocus else nextBtnFocus, rightFocus = moreFocus,
                    ) { playerVm.logAction("SWITCH queue"); if (!showQueue) navVm.toggleQueuePanel() }
                }
            }
        }
        // Touch-to-wake: while the chrome is auto-hidden, the transport buttons are invisible but a tap
        // still "ghost-hit" them. This overlay sits on top only while hidden and the first tap just
        // reveals the controls (like a D-pad nav press does); once visible it's gone so taps reach the
        // real play/pause/skip buttons. D-pad path is untouched.
        if (!screensaverOn && !chromeVisible) {
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) {
                    val now = System.currentTimeMillis()
                    lastInteractionMs = now; lastNavMs = now; chromeVisible = true
                },
            )
        }
        if (!screensaverOn) NextUpToast(
            progressState = smoothProgress,
            durationMs = song.durationMs,
            nextTitle = (state.userQueue.firstOrNull() ?: state.queue.getOrNull(state.queueIndex + 1))?.title,
            songKey = song.id,
        )
    }
}

/**
 * Small "Next: …" toast, bottom-right, that fades in ~15s before the track switches.
 * Reads the per-frame clock via derivedStateOf so only the boolean flip recomposes it.
 */
@Composable
private fun BoxScope.NextUpToast(progressState: androidx.compose.runtime.State<Long>, durationMs: Long, nextTitle: String?, songKey: String) {
    val rawShow by remember(durationMs, nextTitle) {
        androidx.compose.runtime.derivedStateOf {
            nextTitle != null && durationMs > 0L && (durationMs - progressState.value) in 1_000L..15_000L
        }
    }
    // Capture the "next" title ONCE, when the toast arms, and keep showing that. At a track boundary
    // the queue advances a few frames before the current song does, so the live next-title briefly
    // points one song too far ahead (the "next next"). Freezing the captured title ignores that
    // transient; a real track change flips songKey and resets us.
    var shownTitle by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(songKey) { shownTitle = null }
    LaunchedEffect(rawShow, songKey) {
        if (!rawShow) { shownTitle = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(400)
        if (rawShow) shownTitle = nextTitle
    }
    val alpha by animateFloatAsState(if (shownTitle != null) 1f else 0f, tween(300), label = "nextToast")
    val title = shownTitle
    if (alpha <= 0.01f || title == null) return
    Column(
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 30.dp, bottom = 52.dp)
            .graphicsLayer { this.alpha = alpha }
            .background(Color(0xE6161616), RoundedCornerShape(10.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text("NEXT", style = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = com.applemusicktv.data.AccentStore.currentColor(), letterSpacing = 1.5.sp))
        Text(title, maxLines = 1, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White))
    }
}

/**
 * Ambient screensaver — the drifting background (rendered behind) plus a now-playing chip
 * bottom-left with the STATIC cover. No motion artwork here (user call): it also removes the
 * second video decoder competing with the player's during the cross-dissolve, and the
 * unrounded-corner flash the overlay plane showed on first load. Grabs focus so any key
 * wakes it back to the player.
 */
@Composable
private fun AmbientScreensaver(
    song: com.applemusicktv.data.model.Song,
    onWake: () -> Unit,
) {
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    Box(
        Modifier.fillMaxSize()
            .focusRequester(fr)
            .focusable()
            .onKeyEvent { onWake(); true }
            // A single touch tap also wakes it back to the player.
            .clickable { onWake() },
    ) {
        // Heavy dim over the drifting background — colours + motion still faintly show.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.68f)))
        Row(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 64.dp, bottom = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val coverSize = 96.dp
            Box(Modifier.size(coverSize).clip(RoundedCornerShape(12.dp))) {
                if (song.artworkUrl != null) {
                    AsyncImage(
                        model = song.artworkUrl(240),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column {
                Text(song.title, maxLines = 1, style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White, shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 10f)))
                Text(song.artistName, maxLines = 1, style = TextStyle(fontSize = 14.sp, color = Color(0xCCFFFFFF), shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 10f)))
            }
        }
    }
}

/**
 * Full-screen lyrics view — hides the split layout, shows only the karaoke lyrics with a
 * small now-playing chip bottom-left. Reached from the 3-dots menu; Back exits.
 */
@Composable
private fun FullScreenLyrics(
    lyrics: List<LyricLine>,
    progressState: androidx.compose.runtime.State<Long>,
    offsetMs: Long,
    song: com.applemusicktv.data.model.Song,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    translations: List<String> = emptyList(),
    translationsBg: List<String> = emptyList(),
    lyricsScale: Float = 1f,
    richMotion: Boolean = true,
    credits: List<String> = emptyList(),
    origin: String? = null,
    maker: com.applemusicktv.data.network.LyricsCreditDto? = null,
    uploader: com.applemusicktv.data.network.LyricsCreditDto? = null,
    romanize: Boolean = false,
    translateNonLatinOnly: Boolean = false,
) {
    // Focus lands on the play button (not the top lyric line). Passing it to LyricsPanel
    // as playFocus also makes RIGHT jump here and the 7s idle auto-return work, so the
    // lyrics don't get stranded scrolled-away after you fiddle with the D-pad.
    val playFocus = remember { FocusRequester() }
    val lyricsFocus = remember { FocusRequester() }
    // Retry a few frames: a single requestFocus() on first composition fires before the play button
    // is attached, so it silently failed and focus fell through to the nav bar.
    LaunchedEffect(Unit) {
        repeat(8) {
            if (runCatching { playFocus.requestFocus() }.isSuccess) return@LaunchedEffect
            kotlinx.coroutines.delay(50)
        }
    }

    // Transport controls fade out after 5s of no input; any key brings them back.
    var lastInputMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var controlsVisible by remember { mutableStateOf(true) }
    LaunchedEffect(lastInputMs) { kotlinx.coroutines.delay(5000); controlsVisible = false }
    val ctlAlpha by animateFloatAsState(if (controlsVisible) 1f else 0f, tween(400), label = "fsControls")

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent {
            lastInputMs = System.currentTimeMillis(); controlsVisible = true; false
        },
    ) {
        Column(Modifier.fillMaxSize().padding(start = 72.dp, end = 128.dp, top = 36.dp, bottom = 120.dp)) {
            SpicyLyricsPanel(
                lyrics = lyrics,
                credits = credits,
                progressState = progressState,
                offsetMs = offsetMs,
                onSeek = onSeek,
                fontScale = 0.85f * lyricsScale,
                isPlaying = isPlaying,
                richMotion = richMotion,
                origin = origin,
                maker = maker,
                uploader = uploader,
                dpadFocus = lyricsFocus,
                escapeFocus = playFocus,
                romanize = romanize,
                translations = translations,
                translationsBg = translationsBg,
                translateNonLatinOnly = translateNonLatinOnly,
                durationMs = song?.durationMs ?: 0L,
            )
        }
        // Now-playing chip, bottom-left — same placement as the screensaver.
        Row(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 64.dp, bottom = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (song.artworkUrl != null) {
                AsyncImage(
                    model = song.artworkUrl(160),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)),
                )
            }
            Column {
                Text(song.title, maxLines = 1, style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White, shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 10f)))
                Text(song.artistName, maxLines = 1, style = TextStyle(fontSize = 14.sp, color = Color(0xCCFFFFFF), shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 10f)))
            }
        }
        // Transport controls, bottom-right (where "Back to exit" used to be). Fades on idle.
        Row(
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 56.dp, bottom = 40.dp)
                .graphicsLayer { alpha = ctlAlpha },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Smaller Back button, left of Prev — exits full-screen lyrics (same as the Back key).
            com.applemusicktv.ui.components.AmClickBox(
                onClick = onBack,
                shape = RoundedCornerShape(10.dp),
                containerColor = Color.Transparent,
                focusedColor = Color(0x22FFFFFF),
                focusedScale = 1.10f,
                modifier = Modifier.size(40.dp),
            ) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    com.applemusicktv.ui.components.Icon(com.applemusicktv.ui.components.Glyph.BACK, size = 20.dp, color = Color.White)
                }
            }
            TransportButton(TransportIcon.Prev, onClick = onPrev)
            TransportButton(if (isPlaying) TransportIcon.Pause else TransportIcon.Play, onClick = onPlayPause, modifier = Modifier.focusRequester(playFocus))
            TransportButton(TransportIcon.Next, onClick = onNext)
        }
    }
}

/**
 * Interpolates smooth 60fps playback position between the ~200ms server
 * polling ticks, so word-by-word lyric animation doesn't stutter.
 */
@Composable
private fun rememberSmoothProgressMs(reportedMs: Long, isPlaying: Boolean): androidx.compose.runtime.State<Long> {
    val anchorRealMs = remember { mutableLongStateOf(System.currentTimeMillis()) }
    val anchorPosMs  = remember { mutableLongStateOf(reportedMs) }
    // Returned as State so callers can defer the read to leaf composables — only the
    // one thing that reads .value (the seek bar, the active word wipe) recomposes per
    // frame, instead of the whole Now Playing tree.
    val smoothMs = remember { mutableLongStateOf(reportedMs) }

    LaunchedEffect(reportedMs) {
        anchorPosMs.longValue  = reportedMs
        anchorRealMs.longValue = System.currentTimeMillis()
        // Only hard-snap smoothMs here while PAUSED (the continuous per-frame loop below
        // isn't running then, so this is the only thing that moves the clock). While
        // PLAYING, just move the anchor and let that loop's next frame compute the value —
        // snapping here too raced it by a frame, landing a tiny step-correction once a
        // second. Fast lyric passages masked it; the 3-dot interlude wait and long held
        // words (nothing else moving) showed it plainly as "it moves a lil bit".
        if (!isPlaying) smoothMs.longValue = reportedMs
    }

    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        // Re-anchor on resume. While paused, reportedMs was constant, so anchorRealMs is stale by the
        // entire paused duration — without this the first playing frame computes
        // anchorPos + (now - staleReal) and the clock LEAPS FORWARD by however long we sat paused
        // (lyrics scroll + seek bar jump ahead for ~1s until the next reportedMs tick re-anchors).
        anchorPosMs.longValue  = reportedMs
        anchorRealMs.longValue = System.currentTimeMillis()
        smoothMs.longValue     = reportedMs
        while (isActive) {
            withFrameMillis {
                smoothMs.longValue = anchorPosMs.longValue + (System.currentTimeMillis() - anchorRealMs.longValue)
            }
        }
    }

    return smoothMs
}

/**
 * Sing amount slider — shown on Now Playing only while Sing is on. Focusable Surface like
 * [PlayerProgressBar] (border suppressed, no focus scale): D-pad Left/Right steps the amount
 * 0.1 at a time; OK (click) does nothing destructive.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SingAmountSlider(
    singMix: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    exitFocus: FocusRequester? = null,
    focusRequester: FocusRequester? = null,
    downFocus: FocusRequester? = null,
    focusEligible: Boolean = true,
) {
    // Vertical pill (36x110dp) sitting right of the cover: red fill from the bottom,
    // white thumb at the current value, mic glyph on top, percent at the bottom.
    // D-pad Up/Down steps the amount while focused (same 0.1 step as the old horizontal one).
    var focused by remember { mutableStateOf(false) }
    // Two-stage like a tvOS slider: OK ENTERS scroll mode (editing), Up/Down adjust, OK again CONFIRMS
    // and hands focus back to play/pause. Before entering, Up/Down just move focus normally so the
    // slider never traps you. Border: white = focused, red = actively editing.
    var editing by remember { mutableStateOf(false) }
    val value = singMix.coerceIn(0f, 1f)
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var boxH by remember { mutableStateOf(1) }
    fun confirm() {
        editing = false
        if (exitFocus != null) runCatching { exitFocus.requestFocus() } else focusManager.clearFocus()
    }
    // Keep the selected state readable without washing out the color, like the seek bar's
    // restrained white overlay. Do not scale the whole pill while it sits beside the cover.
    val highlighted = focused
    Surface(
        onClick = { if (editing) confirm() else editing = true },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(0.dp, Color.Transparent)),
            focusedBorder = Border(BorderStroke(0.dp, Color.Transparent)),
        ),
        modifier = modifier.size(36.dp, 110.dp)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .focusProperties { canFocus = focusEligible; if (downFocus != null) down = downFocus }
            // Key handling belongs on the Surface focus target. A handler on the visual child
            // does not receive keys when TV Surface owns focus.
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    // Center/Enter is handled by Surface.onClick exactly once.
                    Key.DirectionUp -> if (editing) { onChange((value + 0.1f).coerceIn(0f, 1f)); true } else false
                    Key.DirectionDown -> if (editing) { onChange((value - 0.1f).coerceIn(0f, 1f)); true } else false
                    Key.Back -> if (editing) { editing = false; true } else { confirm(); true }
                    else -> false
                }
            }
            // Same TV Surface focus target and observer pattern as PlayerProgressBar.
            .onFocusChanged {
                android.util.Log.d("NowPlayingFocus", "SING focused=${it.isFocused} hasFocus=${it.hasFocus}")
                focused = it.isFocused; if (!it.isFocused) editing = false
            },
    ) {
    Box(
        modifier = Modifier.fillMaxSize()
            .clip(RoundedCornerShape(18.dp))
            // Resting base is DARK (like the other transport controls); the focus highlight is an
            // OVERLAY drawn LAST so it reads over the fill at any level.
            .background(if (editing) com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.40f) else Color(0x40000000))
            .onSizeChanged { boxH = it.height.coerceAtLeast(1) }
            // Touch: tap or drag anywhere on the pill sets the amount by vertical position
            // (top = 100%, bottom = 0%). Lets phones/touch devices use it at all.
            .pointerInput(Unit) {
                detectTapGestures { pos -> onChange((1f - pos.y / boxH).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    onChange((1f - change.position.y / boxH).coerceIn(0f, 1f)); change.consume()
                }
            },
    ) {
        // Level fill spans the WHOLE pill (Apple-style) — bottom-anchored, full width, height = value,
        // with a rounded top so it reads as a soft fill (no hard flat line). No thumb.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .fillMaxHeight((value * 100).toInt().coerceIn(0, 100) / 100f)
                .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 18.dp, bottomEnd = 18.dp))
                .background(if (editing) Color(0xFFFF5C6E) else if (highlighted) Color(0xFFFF5269) else com.applemusicktv.data.AccentStore.currentColor()),
        )
        // Mic glyph (top) + percent (bottom) drawn ON TOP of the fill.
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            com.applemusicktv.ui.components.Icon(Glyph.MIC_SING, size = 14.dp, color = Color.White,
                modifier = Modifier.padding(top = 9.dp))
            Spacer(Modifier.weight(1f))
            Text("${(value * 100).toInt()}%", fontSize = 10.sp,
                color = Color.White, modifier = Modifier.padding(bottom = 7.dp))
        }
    }
        // Focus / editing highlight sits over the fill so selection remains visible at every mix
        // level without overpowering the pill color.
        if (highlighted || editing) {
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(18.dp))
                // Match the seek bar's gentle white wash so focus is visible without bleaching the pill.
                .background(if (editing) com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.25f) else Color.White.copy(alpha = 0.22f))
                .border(1.dp, if (editing) com.applemusicktv.data.AccentStore.currentColor() else Color.White.copy(alpha = 0.72f), RoundedCornerShape(18.dp)))
        }
    }
}

/**
 * Seek bar + time labels. Reads the per-frame progress State in its own scope so the
 * smooth clock recomposes only this small composable, not the whole Now Playing screen.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PlayerProgressBar(
    progressState: androidx.compose.runtime.State<Long>,
    song: com.applemusicktv.data.model.Song,
    playFocus: FocusRequester,
    player: androidx.media3.common.Player,
) {
    val smoothProgressMs = progressState.value
    val duration = song.durationMs.takeIf { it > 0 } ?: 1L
    val progress = (smoothProgressMs.toFloat() / duration).coerceIn(0f, 1f)
    var seekBarFocused by remember { mutableStateOf(false) }
    var scrubMs by remember(song.id) { mutableLongStateOf(smoothProgressMs) }
    // Keep scrub cursor in sync with playback when not focused
    LaunchedEffect(smoothProgressMs, seekBarFocused) {
        if (!seekBarFocused) scrubMs = smoothProgressMs
    }
    val scrubProgress = (scrubMs.toFloat() / duration).coerceIn(0f, 1f)
    val noBorder = Border(BorderStroke(0.dp, Color.Transparent))
    // Touch: tap anywhere on the bar to seek to that fraction of the track (D-pad scrub below is
    // untouched). Captured width maps the tap x → position.
    var barWidthPx by remember { mutableIntStateOf(0) }
    // Pop the bar on focus like the transport buttons: a springy height overshoot (not an instant
    // 4->6dp jump) gives the same tactile "lift" the play button has.
    val barHeight by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (seekBarFocused) 7.dp else 4.dp,
        // dampingRatio 0.5 (underdamped) overshot past 7dp every focus, then settled back — the
        // "bounce" complaint, which at the rounded-corner clip read as a jarring glitch rather than
        // a lift. Critically damped (1f): same spring feel, no overshoot past the target height.
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = 1f,
            stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow,
        ),
        label = "seekBarPop",
    )
    Surface(
        onClick = { if (seekBarFocused) { player.seekTo(scrubMs); runCatching { playFocus.requestFocus() } } },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(4.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
        border = ClickableSurfaceDefaults.border(border = noBorder, focusedBorder = noBorder),
        modifier = Modifier.fillMaxWidth()
            .onSizeChanged { barWidthPx = it.width }
            .pointerInput(duration, barWidthPx) {
                detectTapGestures { pos ->
                    if (barWidthPx > 0) {
                        val frac = (pos.x / barWidthPx).coerceIn(0f, 1f)
                        val target = (frac * duration).toLong()
                        scrubMs = target
                        player.seekTo(target)
                    }
                }
            }
            .onFocusChanged { seekBarFocused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionLeft  -> { scrubMs = (scrubMs - 10_000).coerceAtLeast(0); true }
                        Key.DirectionRight -> { scrubMs = (scrubMs + 10_000).coerceAtMost(duration); true }
                        else -> false
                    }
                } else false
            },
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Box(modifier = Modifier.fillMaxWidth().height(barHeight).clip(RoundedCornerShape(3.dp)).background(Color(0x44FFFFFF))) {
                Box(modifier = Modifier.fillMaxWidth(progress).fillMaxHeight().background(com.applemusicktv.data.AccentStore.currentColor()))
                if (seekBarFocused) {
                    Box(modifier = Modifier.fillMaxWidth(scrubProgress).fillMaxHeight().background(Color.White.copy(alpha = 0.35f)))
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(
            if (seekBarFocused) formatMs(scrubMs) else formatMs(smoothProgressMs),
            style = TextStyle(fontSize = 11.sp, color = if (seekBarFocused) Color.White else Color(0xFFAAAAAA), shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f))
        )
        Text(song.durationFormatted, style = TextStyle(fontSize = 11.sp, color = Color(0xFFAAAAAA), shadow = Shadow(Color.Black.copy(alpha = 0.8f), blurRadius = 8f)))
    }
}

/** Looping, muted motion album-art video layered over the static cover. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun MotionCover(url: String, idle: Float = 0f, targetSizePx: Float = 0f, fixedBufferDp: Dp = 0.dp, onTop: Boolean = false, cornerRadius: Dp = 0.dp, maxVideoWidth: Int = 720, maxVideoHeight: Int = 720, maxVideoBitrate: Int = 2_500_000, onReady: () -> Unit = {}, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val radiusPx = with(density) { cornerRadius.toPx() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var ready by remember(url) { mutableStateOf(false) }
    // Measured bounds of the cover Box. The SurfaceView is created (factory) possibly BEFORE
    // the parent's final size is known, so its first layout used stale/zero bounds — it only
    // snapped right when the screensaver teardown forced a relayout. Track the real size and
    // re-apply pivot/scale/outline/surface-binding once it settles (and on first frame).
    var measuredSize by remember(url) { mutableStateOf(IntSize.Zero) }
    var surfaceView by remember(url) { mutableStateOf<android.view.SurfaceView?>(null) }
    // Video aspect (w/h incl. pixel ratio) once known — tall-only motion variants (3:4) must
    // FIT inside the square cover (static art shows at the sides) instead of center-cropping
    // their top/bottom off ("cut off on some, fine on others" — square variants unaffected).
    var videoAspect by remember(url) { mutableStateOf(1f) }

    val exo = remember(url) {
        // Now rendered to a SurfaceView (hardware overlay plane — nearly free on the GPU), so we can
        // afford a proper rung again. TextureView had to GPU-composite every frame and ran ~7fps here,
        // and the 384p cap that tried to rescue it looked bad. 720p/≤2.5Mbps on a SurfaceView decodes
        // and composites smoothly. (The trade-off — the video no longer follows the idle "breathe" — is
        // handled by fading it out as idle rises; the static cover does the breathing. Proven path.)
        val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setMaxVideoSize(maxVideoWidth, maxVideoHeight)
                .setMaxVideoBitrate(maxVideoBitrate)
                .setMaxVideoFrameRate(30)
                // These loops are already muted (volume=0f below) — skip decoding the audio
                // track entirely rather than just silencing it, one less renderer running.
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, true)
                .build()
        }
        androidx.media3.exoplayer.ExoPlayer.Builder(context).setTrackSelector(selector)
            // Small buffer: buffering != decode speed; a looping 720p clip needs ~1s to start,
            // not the video-oriented 50s default hogging RAM (motion-surfacecontrol plan).
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(1_500, 6_000, 500, 1_000).build())
            .build().apply {
            setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
            repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
            // NOTE: no shutter-color call — Media3 1.8 has no setShutterBackgroundColor on
            // ExoPlayer (unresolved). The green-frame guard is structural instead: effAlpha
            // stays 0 until onRenderedFirstFrame, so a warm-up/YUV surface is never revealed.
            // Center-CROP the video to fill the surface instead of the default letterbox-FIT. A bare
            // SurfaceView fits-with-bars, so any aspect mismatch (the motion loop is rarely perfectly
            // square) left a thin black edge around the cover once the video loaded. Crop fills the box
            // edge-to-edge — no overscan on the view (which would poke past the overlay plane), the
            // decoder just paints past the surface bounds and the surface clips it.
            videoScalingMode = androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            volume = 0f
            playWhenReady = true
            addListener(object : androidx.media3.common.Player.Listener {
                // ready tracks an ACTUAL rendered frame, not buffer state. A buffered-but-not-yet-
                // drawn surface is exactly when the green YUV frame shows, so gating the fade on
                // onRenderedFirstFrame (not STATE_READY) means alpha never reveals a green surface.
                override fun onRenderedFirstFrame() {
                    android.util.Log.i("MOTION", "firstFrame url=${url.takeLast(24)}")
                    ready = true
                }
                override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                    android.util.Log.i("MOTION", "videoSize=${videoSize.width}x${videoSize.height} prh=${videoSize.pixelWidthHeightRatio}")
                    if (videoSize.height > 0) videoAspect = (videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height).coerceIn(0.3f, 3f)
                }
            })
            prepare()
        }
    }

    // On resume from background the surface reattaches and briefly shows a green
    // YUV frame. Reset ready=false on pause so the shutter hides it until the
    // first decoded frame arrives.
    DisposableEffect(lifecycleOwner, exo) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> { ready = false; exo.pause() }
                Lifecycle.Event.ON_RESUME -> {
                    // Keep the shutter up (ready=false) until the decoder redraws a real frame —
                    // onRenderedFirstFrame flips it. Never optimistically reveal the surface.
                    ready = false
                    exo.play()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exo.release()
        }
    }

    // Ready-fade (first-frame reveal) × (1 - idle): the video fades OUT as the cover breathes into idle,
    // leaving the static cover (which breathes with the Column) on screen. This decouples the video from
    // the breathe transform — a SurfaceView can't follow a Compose graphicsLayer, but it doesn't need to,
    // because it's hidden exactly while the breathe is happening. Production-proven on weak hardware.
    // Decoder-contention watchdog. This MTK box has very few concurrent video-decoder instances; when
    // a second MotionCover spins up while another is still alive (the 450ms screensaver cross-dissolve
    // overlaps the player's cover with the screensaver's), the new ExoPlayer can lose the decoder, error,
    // and then sit dead — no frame ever renders, so the screensaver motion art "doesn't play". Re-prepare
    // a few times until a real frame lands; by the second try the outgoing cover has been disposed and
    // freed its decoder. Stops as soon as ready flips true. ONLY re-prepares a genuinely dead player
    // (error / back to IDLE): the old version tore down the in-flight prepare every 900ms, and a cold
    // HLS first frame routinely takes longer than that — so first load visibly restarted several
    // times before the fade-in. Buffering is progress, leave it alone.
    LaunchedEffect(url) {
        var tries = 0
        while (!ready && tries < 3) {
            kotlinx.coroutines.delay(2500)
            if (!ready && exo.playbackState == androidx.media3.common.Player.STATE_IDLE) {
                tries++
                runCatching {
                    exo.setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
                    exo.prepare()
                    exo.playWhenReady = true
                }
            }
        }
    }

    val readyFade by animateFloatAsState(
        if (ready) 1f else 0f,
        tween(550, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "motionFade",
    )
    // Optional hook so callers can sync a poster crossfade to this same 550ms fade-in.
    LaunchedEffect(ready) { if (ready) onReady() }
    // Re-apply sizing when the measured bounds settle (and when the first frame lands, which
    // is when the surface actually gets its real size): centre pivot, breathe scale, outline
    // invalidation (rounded corners are computed from v.width/v.height), layout + rebind.
    val breatheScale = (1f + 0.01f * idle)   // base 1.0 = album framing; idle factor mirrors the cover Box layer
    val bufPx = with(androidx.compose.ui.platform.LocalDensity.current) { fixedBufferDp.roundToPx() }  // fixed surface buffer size (px); 0 = track layout
    // Previous idle value/timestamp for the velocity-lead compensation in update{} below.
    // Plain fields (not snapshot state): written every frame from a non-composition lambda.
    // curScale feeds the outline provider so the VISIBLE (scaled) rect lands exactly on the
    // cover Box bounds — without the inset, a >1 plane's corners poke past the rounded clip.
    val lagState = remember(url) { object {
        var prev = -1f; var tMs = 0L; var curScale = 1f; var logCount = 0
    } }
    // Plain SurfaceView only: the Tier-A SurfaceControl child-layer path was removed
    // 2026-12-13 (user call after on-device A/B: Tier A composited opaque black on cold
    // NP entry — frames decoded, child layer never queued a buffer; Tier B never did that).
    // Re-fit when the measured bounds settle, when the first frame lands (`ready` in the keys —
    // that single re-run is the cold-start self-correct), and on target changes during the grow.
    // The old +300ms/+700ms delayed refit ticks also forced scale changes mid-fade-in (visible
    // pops); they are gone — this effect alone lands the correction before the reveal completes.
    // surfaceView IN THE KEYS: if the SV arrives after the first effect run, the old keys
    // never re-fired it and the plane stayed stuck inset until some interaction recomposed
    // ("fixed by moving it" — MONACO repro). Pivot from the VIEW's own dims: for tall-aspect
    // fit (narrower plane) the outer measuredSize centre is NOT the plane centre.
    LaunchedEffect(measuredSize, surfaceView, ready, targetSizePx) {
        val v = surfaceView ?: return@LaunchedEffect
        if (measuredSize.width <= 0 || measuredSize.height <= 0) return@LaunchedEffect
        v.pivotX = (if (v.width > 0) v.width else measuredSize.width) / 2f
        v.pivotY = (if (v.height > 0) v.height else measuredSize.height) / 2f
        // Fit-scale here too (same formula as update{} — identical values, no fight): update{}
        // can run ONCE pre-layout (view.width == 0 → falls back to 1.02) and never again at
        // rest, leaving the plane stuck ~31px inset inside the cover (screencap-diff proven
        // 2026-12-11: motion 481px vs cover 545px). This effect fires after layout settles
        // (and on every targetSizePx change during the idle grow), so the correction lands.
        val vw = if (v.width > 0) v.width else measuredSize.width
        if (vw > 0) {
            val fit = if (targetSizePx > 0f) (targetSizePx / vw) * breatheScale else breatheScale
            v.scaleX = fit; v.scaleY = fit
            lagState.curScale = fit
            if (lagState.logCount < 6) { lagState.logCount++; android.util.Log.i("MOTIONFIT", "vw=$vw meas=${measuredSize.width} target=$targetSizePx fit=$fit idle=$idle") }
        }
        v.translationX = 0f; v.translationY = 0f
        v.invalidateOutline()
        // No rebind/requestLayout here: during the regular->idle grow the measured size
        // changes EVERY frame, and rebinding each frame forced the decoder surface to
        // resize/re-render continuously, so the overlay plane visibly lagged behind the
        // Compose-drawn static cover ("motion not keeping up with the zoom"). The view's
        // layout bounds already track the growing Box (fillMaxSize); SurfaceHolder resize
        // callbacks handle buffer resizes on their own. Bind once when the first frame lands.
    }
    // The video now FOLLOWS the breathe (scale+translate applied to the SurfaceView's own view below),
    // so it no longer needs to fade out on idle — it stays fully visible and moves with the cover.
    val effAlpha = readyFade.coerceIn(0f, 1f)
    // Rest scale mirrors the STATIC cover's total VISUAL scale at every idle value.
    // The SurfaceView measures itself to its holder frame (video size, e.g. 486px), not the
    // layout size we'd like (543px cover) — on-device screencap diff proved the video sits
    // ~31px inset on all sides inside the static cover at scale 1.02. So when the caller
    // gives a targetSizePx (cover's current visual px), the update block divides by the
    // view's ACTUAL measured width. 0 = legacy fixed 1.02 overscan (screensaver).

    // SurfaceView renders on its own hardware overlay plane — nearly free on the GPU (TextureView had to
    // composite every frame → ~7fps here). setZOrderMediaOverlay keeps it above the window background but
    // below other views, and setAlpha fades the plane itself. The static cover Image sits UNDER it and
    // breathes; as effAlpha → 0 on idle the video reveals that breathing cover.
    // Tall videos (aspect<1, e.g. Enough's 3:4-only album) fit INSIDE the cover box centered —
    // the plane narrows to the video aspect and the static art shows at the sides — instead of
    // the crop-fill scaling mode slicing their top/bottom off. Square/wide keep fillMaxSize.
    Box(
        modifier = modifier.onSizeChanged { if (it != measuredSize) measuredSize = it },
        contentAlignment = Alignment.Center,
    ) {
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.view.SurfaceView(ctx).apply {
                surfaceView = this
                // onTop (screensaver): draw ABOVE window content. The screensaver paints a full-screen
                // dim + an opaque static cover, both of which sit over the media-overlay plane and hid
                // the motion → it looked like it fell back to static. On-top keeps the motion visible.
                if (onTop) setZOrderOnTop(true) else setZOrderMediaOverlay(true)
                // The overlay plane is NOT clipped by the Compose cover Box (it's a separate SurfaceFlinger
                // layer), so any scale past 1.0 pokes past the box — that was the old 1.04 "overscan"
                // making the video 4% bigger than the static cover at rest. Fix: NO overscan — the plane
                // sits exactly on the cover (scaleX/Y = breatheScale, 1.0 at idle). The decoder's green
                // bottom chroma row is cropped by INSETTING the clip outline a couple px instead, and the
                // same outline rounds the corners to match the cover (album 12dp / Now Playing 18dp).
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: android.view.View, o: android.graphics.Outline) {
                        // Inset by the scale compensation: the outline is in LOCAL coords and scales
                        // with the view, so inset = dim*(s-1)/(2s) makes the scaled visible rect land
                        // exactly on the Box bounds (no corner poke, no rim). Radius likewise /s.
                        // The extra 1px bottom inset crops the decoder's green chroma row.
                        // Clip the SCALED plane to the target cover rect (NP path): local inset =
                        // halfDim - (targetPx/2)/s lands the visible rect exactly on the cover
                        // bounds after scaling about the centre. Legacy (target 0): old inset.
                        val s = lagState.curScale.coerceAtLeast(0.5f)
                        val ix = if (targetSizePx > 0f)
                            (v.width / 2f - (targetSizePx / 2f) / s).toInt().coerceIn(0, v.width / 2)
                        else (v.width * (s - 1f).coerceAtLeast(0f) / (2f * s)).toInt()
                        val iy = if (targetSizePx > 0f)
                            (v.height / 2f - (targetSizePx / 2f) / s).toInt().coerceIn(0, v.height / 2)
                        else (v.height * (s - 1f).coerceAtLeast(0f) / (2f * s)).toInt()
                        o.setRoundRect(ix, iy, v.width - ix, v.height - 1 - iy, radiusPx / s)
                    }
                }
                clipToOutline = true
                scaleX = 1f; scaleY = 1f
                // KEY FIX for the right/bottom black border: by default ExoPlayer's renderer
                // fixes the holder to the VIDEO size (486x486) while the view is 475x475, so
                // the buffer sits top-left-anchored in the view, ~11px short on right/bottom.
                // setSizeFromLayout(true) makes the holder frame follow the VIEW layout size;
                // the renderer then scales/crops (SCALE_TO_FIT_WITH_CROPPING) into that frame.
                // NP path (targetSizePx>0): do NOT call it — buffer stays at native video size
                // (no renderer crop into the smaller view frame, the "cut off a bit" edges);
                // update{} scales by targetPx/measuredPx instead. Screensaver keeps legacy.
                // Pin the buffer to a FIXED size (idle max) so it never reallocates during the
                // regular->idle grow — SurfaceFlinger scales this one buffer to the view bounds
                // (smooth, no jump). Falls back to layout-tracking when no fixed size is given.
                if (bufPx > 0) runCatching { holder.setFixedSize(bufPx, bufPx) }
                else if (targetSizePx == 0f) runCatching { holder.setSizeFromLayout() }
                exo.setVideoSurfaceView(this)
                alpha = effAlpha
                // DIAGNOSTIC: surfaceChanged tells us the real buffer (holder frame) size vs
                // the view size — mismatch here is the top-left-anchored border suspect.
                holder.addCallback(object : android.view.SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: android.view.SurfaceHolder) {}
                    override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {
                        if (lagState.logCount < 4) {
                            lagState.logCount++
                            android.util.Log.i("MOTION", "surfaceChanged frame=${width}x${height} view=${this@apply.width}x${this@apply.height}")
                        }
                    }
                    override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {}
                })
            }
        },
        update = { view ->
            if (onTop) view.setZOrderOnTop(true) else view.setZOrderMediaOverlay(true)
            // Match the cover's GROW: scale about the view's OWN centre (same centre as the Box's scale),
            // so the video stays locked on the static cover. Pivot must be the centre or the scale would
            // splay from the top-left and drift off. NO translate — a group translate exposed the black
            // Box top under the video (see the Column comment); the cover only grows in place.
            if (view.width > 0 && view.height > 0) { view.pivotX = view.width / 2f; view.pivotY = view.height / 2f }
            // NO velocity lead (user-validated 2026-12-11): the old vel×50ms lead (±4%) made
            // the plane zoom AHEAD of the static cover mid-transition — the static rim showed
            // behind it and it read as offset. The plane now mirrors the static scale exactly;
            // the zoom itself is carried by real layout size (fillMaxSize tracks coverSz),
            // identically for both layers, so nothing can drift or race.
            // Cover-fit compensation: scale so the plane's VISUAL width equals the target cover
            // width (times the 1.02 overscan the static image uses, clipped by our outline).
            val fitScale = if (targetSizePx > 0f && view.width > 16)
                (targetSizePx / view.width.toFloat()) * breatheScale else breatheScale
            val newScale = fitScale
            view.scaleX = newScale; view.scaleY = newScale
            // Track for the outline provider only — NO invalidateOutline here: invalidating
            // per-frame during the transition churned SurfaceFlinger relayout (visible pops).
            // The outline recomputes on the next natural layout pass (size is changing anyway).
            lagState.curScale = newScale
            view.translationY = 0f
            // No setVideoSurfaceView here: update runs every frame of the grow animation,
            // and rebinding there was the motion-lag churn (see LaunchedEffect note above).
            view.alpha = effAlpha
        },
        modifier = if (videoAspect < 0.98f) Modifier.fillMaxHeight().aspectRatio(videoAspect) else Modifier.fillMaxSize(),
    )
    }
}

/** Loads the album cover as a software Bitmap (Coil, no hardware bitmap) for the Lava Lamp backgrounds. */
@Composable
private fun rememberCoverBitmap(url: String?, size: Int = 512): Bitmap? {
    val ctx = LocalContext.current
    // NOT keyed by url: on a song change the previous cover stays up while the new one loads
    // (both lava paths crossfade from it — Kawarp internally, Cheap layer-by-layer below).
    // Keying by url reset to null here, which flashed the backdrop to black on every skip
    // until the decode landed, then popped the new cover in at full opacity.
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url, size) {
        if (url == null) { bmp = null; return@LaunchedEffect }
        val req = ImageRequest.Builder(ctx).data(url).allowHardware(false).size(size).build()
        (Coil.imageLoader(ctx).execute(req) as? SuccessResult)?.drawable?.toBitmap()?.let { bmp = it }
    }
    return bmp
}

/**
 * A genuinely blurred cover for the shader-free Lava Lamp: the ported Kawase blur (KawarpBlurCore, the
 * same CPU pre-pass the AGSL path uses) smooths it to a soft 128px field — far better than a raw low-res
 * upscale, which just looked like a pixelated thumbnail. Blurred once per cover (off the draw path).
 */
@Composable
private fun rememberBlurredCover(url: String?): androidx.compose.ui.graphics.ImageBitmap? {
    val base = rememberCoverBitmap(url, size = 128)
    return remember(base) {
        base?.let { src ->
            runCatching {
                val w = src.width; val h = src.height
                val ints = IntArray(w * h); src.getPixels(ints, 0, w, 0, 0, w, h)
                val floats = FloatArray(w * h * 4)
                for (i in ints.indices) {
                    val p = ints[i]
                    floats[i * 4] = ((p shr 16) and 0xFF) / 255f
                    floats[i * 4 + 1] = ((p shr 8) and 0xFF) / 255f
                    floats[i * 4 + 2] = (p and 0xFF) / 255f
                    floats[i * 4 + 3] = ((p ushr 24) and 0xFF) / 255f
                }
                val n = com.applemusicktv.lyrics.spicy.canvas.kawarp.KawarpBlurCore.BLUR_SIZE
                val out = com.applemusicktv.lyrics.spicy.canvas.kawarp.KawarpBlurCore.process(
                    floats, w, h, blurPasses = 8, tintColor = floatArrayOf(0f, 0f, 0f), tintIntensity = 0f)
                val outInts = IntArray(n * n)
                for (i in 0 until n * n) {
                    val r = (out[i * 4].coerceIn(0f, 1f) * 255f).toInt()
                    val g = (out[i * 4 + 1].coerceIn(0f, 1f) * 255f).toInt()
                    val b = (out[i * 4 + 2].coerceIn(0f, 1f) * 255f).toInt()
                    outInts[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
                    .apply { setPixels(outInts, 0, n, 0, 0, n, n) }.asImageBitmap()
            }.getOrNull() ?: src.asImageBitmap()  // blur failed → still show (and move) the cover
        }
    }
}

/**
 * Lava Lamp for devices WITHOUT AGSL (API < 33, this Fire TV) or Low Power: a shader-free fake. The
 * Kawase-blurred cover (rememberBlurredCover) slowly drifts + zooms via a graphicsLayer (GPU transform
 * of one image — cheap, no per-frame CPU, no Screen-blend passes that stuttered the old Ambient mode),
 * saturation-boosted and dimmed under a dark vignette for lyric readability.
 */
@Composable
private fun CheapLavaLampBackground(coverUrl: String?, playing: Boolean, reduceMotion: Boolean) {
    val img = rememberBlurredCover(coverUrl)
    // Debounce `playing` like the orbs: a skip/buffer gap drops isPlaying for a fraction of a
    // second, which used to snap the drift to the static pose and then jump back to the live
    // phase on every song change. Only a sustained pause (>1.5s) actually freezes it.
    var stablePlaying by remember { mutableStateOf(playing) }
    LaunchedEffect(playing) {
        if (playing) stablePlaying = true
        else { kotlinx.coroutines.delay(1500); if (!playing) stablePlaying = false }
    }
    val move = stablePlaying && !reduceMotion
    // The InfiniteTransition is created UNCONDITIONALLY (outside any null/pause branch) so its
    // phase never restarts: previously it lived inside `if (img != null)` and the values were
    // only animated while `move`, so every cover load and pause/resume snapped zoom/drift.
    // When frozen we read a snapshot taken at freeze time instead of the live phase.
    val infinite = rememberInfiniteTransition(label = "lava")
    val zoomT = infinite.animateFloat(1.18f, 1.42f,
        infiniteRepeatable(tween(19_000, easing = LinearEasing), AnimRepeatMode.Reverse), label = "z")
    val dxT = infinite.animateFloat(-0.06f, 0.06f,
        infiniteRepeatable(tween(23_000, easing = LinearEasing), AnimRepeatMode.Reverse), label = "lx")
    val dyT = infinite.animateFloat(0.06f, -0.06f,
        infiniteRepeatable(tween(31_000, easing = LinearEasing), AnimRepeatMode.Reverse), label = "ly")
    var frozen by remember { mutableStateOf(Triple(1.3f, 0f, 0f)) }
    LaunchedEffect(move) {
        if (!move) frozen = Triple(zoomT.value, dxT.value, dyT.value)
    }
    val zoom = if (move) zoomT.value else frozen.first
    val dx = if (move) dxT.value else frozen.second
    val dy = if (move) dyT.value else frozen.third
    // Cover crossfade: keep the outgoing blurred cover drawn underneath while the incoming one
    // fades in over ~600ms, instead of swapping at full opacity the frame the decode lands.
    var shown by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var prev by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    val coverFade = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(img) {
        if (img != null && img !== shown) {
            if (shown != null) {
                prev = shown
                coverFade.snapTo(0f)
                shown = img
                coverFade.animateTo(1f, tween(600))
                prev = null
            } else shown = img
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Both layers share the same drift transform, so the crossfade is a pure colour melt —
        // the lava doesn't jump position when the cover changes under it.
        fun Modifier.lavaLayer(alpha: Float) = this.graphicsLayer {
            scaleX = zoom; scaleY = zoom
            translationX = size.width * dx; translationY = size.height * dy
            this.alpha = alpha
        }
        prev?.let { old ->
            androidx.compose.foundation.Image(
                bitmap = old,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                    androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1.45f) }),
                modifier = Modifier.fillMaxSize().lavaLayer(1f),
            )
        }
        shown?.let { cur ->
            androidx.compose.foundation.Image(
                bitmap = cur,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                    androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1.45f) }),
                modifier = Modifier.fillMaxSize().lavaLayer(coverFade.value),
            )
        }
        // Darken a little for lyric readability — light enough that the drifting blurred cover is
        // clearly visible and moving (heavier overlays crushed it to near-black and looked static).
        Box(Modifier.fillMaxSize().background(
            Brush.radialGradient(listOf(Color(0x1A000000), Color(0x80000000)))))
        Box(Modifier.fillMaxSize().background(Color(0x38000000)))   // flat darken (was 0x22)
    }
}

private fun Color.hsvHue(): Float {
    val r = red; val g = green; val b = blue
    val max = maxOf(r, g, b); val min = minOf(r, g, b)
    val delta = max - min
    if (delta < 0.001f) return 0f
    val h = when (max) {
        r -> 60f * (((g - b) / delta).mod(6f))
        g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    return if (h < 0f) h + 360f else h
}

private fun hueDist(a: Float, b: Float): Float {
    val d = kotlin.math.abs(a - b); return minOf(d, 360f - d)
}

/** Make a lighter/darker (and slightly de/re-saturated) shade of [c] — SAME hue. Used to fill orb
 *  slots from an album that only has one colour family, so we never invent a hue (blue/green) the
 *  artwork doesn't contain. step 0 = lighter, 1 = darker, 2 = lighter+, … */
private fun varyShade(c: Color, step: Int): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsv)
    val dir = if (step % 2 == 0) 1f else -1f
    val mag = 0.18f + 0.12f * (step / 2)
    hsv[2] = (hsv[2] + dir * mag).coerceIn(0.30f, 0.98f)
    hsv[1] = (hsv[1] * (1f - dir * 0.12f)).coerceIn(0.35f, 1f)   // lighter reads a touch less saturated
    return Color(android.graphics.Color.HSVToColor(hsv))
}

// Pick up to n colors distinct in hue (>= minAngle apart). If the album doesn't HAVE that many
// separated accents, fill the rest with lighter/darker SHADES of the accents we found — so every orb
// colour still comes from the artwork (an orange cover gives orange shades, never a fake blue/green).
private fun spreadByHue(colors: List<Color>, n: Int, minAngle: Float = 20f): List<Color> {
    val result = mutableListOf<Color>()
    val chosen = mutableListOf<Pair<Float, Float>>()   // (hue, value)
    // Keep a swatch if it adds EITHER hue variety OR tonal variety. An album that is one
    // colour family (most are) still yields several real orbs — vibrant / muted / dark /
    // light variants of that family — instead of collapsing to one hue and then padding
    // with computed shades. This is what gives the Apple "oil painting" spread. We only
    // drop a swatch that is near-identical in BOTH hue and brightness to one already kept.
    for (c in colors) {
        val h = c.hsvHue()
        val v = maxOf(c.red, c.green, c.blue)
        if (chosen.all { (ch, cv) -> hueDist(h, ch) >= minAngle || kotlin.math.abs(v - cv) >= 0.16f }) {
            result.add(c); chosen.add(h to v)
            if (result.size == n) break
        }
    }
    if (result.size < n) {
        val src = result.toList().ifEmpty { colors.take(1) }.ifEmpty { listOf(Color(0xFF888888)) }
        var k = 0
        while (result.size < n) {
            result.add(varyShade(src[k % src.size], k / src.size)); k++
        }
    }
    return result
}

// Monochrome equivalent of spreadByHue: separate greys by BRIGHTNESS (hue is meaningless when
// every swatch is grey, so spreadByHue would collapse them all onto the first one).
private fun spreadByValue(colors: List<Color>, n: Int, minGap: Float = 0.13f): List<Color> {
    val result = mutableListOf<Color>()
    val chosen = mutableListOf<Float>()
    for (c in colors) {
        val v = maxOf(c.red, c.green, c.blue)
        if (chosen.all { kotlin.math.abs(v - it) >= minGap }) {
            result.add(c); chosen.add(v)
            if (result.size == n) break
        }
    }
    if (result.size < n) {
        for (c in colors) {
            if (c !in result) { result.add(c); if (result.size == n) break }
        }
    }
    return result
}

/**
 * Always-on "scan to join" QR for the Now Playing corner. Built to feel like part of the artwork,
 * not a pasted white square: a dark album-tinted frosted panel (big radius, hairline accent border),
 * round-dot modules + rounded finder "eyes" in a LIGHT version of the album accent, a small note
 * emblem in the centre well, and a faint caption. Light dots on the dark local panel stay scannable
 * on any cover. [accent] is the album's dominant colour; [url] carries the rotating guest token.
 */
@Composable
private fun GuestCornerQr(url: String, accent: Color, modifier: Modifier = Modifier) {
    val matrix = remember(url) { runCatching { QrCode.encode(url) }.getOrNull() } ?: return
    // SCANNABILITY FIRST: standard dark-on-light QR (a phone camera expects dark modules on a light
    // field — the earlier light-on-dark round-dot version didn't scan on Samsung). The "integrated"
    // look comes from the wrapper, not from recolouring the code: a dark album-tinted frosted panel
    // with an accent hairline + note emblem + caption, holding a crisp QR on a faintly-tinted light
    // tile with a proper quiet zone. module = near-black (faint album tint); tile = near-white.
    // Album colourway, but kept dark-on-light so it still scans: modules are a DARK album tint,
    // the tile a visibly-tinted LIGHT album shade — same hue, high luminance contrast between them.
    // The panel frame carries the richest colour so the whole chip reads as the album.
    val module = lerp(accent, Color.Black, 0.80f)
    val tile = lerp(accent, Color.White, 0.66f)
    val panel = lerp(accent, Color.Black, 0.58f).copy(alpha = 0.92f)
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(420)) }
    Box(
        modifier
            .graphicsLayer { alpha = appear.value; val s = 0.92f + 0.08f * appear.value; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(18.dp))
            .background(panel)
            .border(1.dp, accent.copy(alpha = 0.40f), RoundedCornerShape(18.dp))
            .padding(8.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Light tile = the QR's quiet zone + high-contrast field. 10dp padding ≈ 4+ modules of
            // margin. NO centre emblem — a logo in the middle occluded enough modules to break the
            // scan on some phones (that was the real "unreadable" cause, not contrast).
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(tile).padding(7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val n = matrix.size
                    val cell = size.minDimension / n
                    fun inFinder(r: Int, c: Int): Boolean =
                        (r < 7 && c < 7) || (r < 7 && c >= n - 7) || (r >= n - 7 && c < 7)
                    // Solid square modules (crisp, maximally scannable). Finder patterns drawn as
                    // slightly-rounded eyes for polish — still square-ish so detection isn't hurt.
                    for (r in 0 until n) for (c in 0 until n) {
                        if (!matrix[r][c] || inFinder(r, c)) continue
                        drawRect(
                            color = module,
                            topLeft = Offset(c * cell, r * cell),
                            size = Size(cell + 0.6f, cell + 0.6f),
                        )
                    }
                    val eyes = listOf(0 to 0, 0 to (n - 7), (n - 7) to 0)
                    for ((er, ec) in eyes) {
                        val o = Offset(ec * cell, er * cell)
                        drawRoundRect(
                            color = module, topLeft = o, size = Size(7 * cell, 7 * cell),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(cell * 1.6f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = cell),
                        )
                        drawRoundRect(
                            color = module, topLeft = Offset(o.x + 2 * cell, o.y + 2 * cell),
                            size = Size(3 * cell, 3 * cell),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(cell * 0.8f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                "Scan to add",
                fontSize = 8.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp,
                color = lerp(accent, Color.White, 0.75f),
            )
        }
    }
}

// Backdrop vibrancy. Raising SAT_* makes colors read as colors rather than tints;
// VALUE_CEILING is the safety rail that keeps them from turning pale and competing
// with the white lyrics on the right half of the screen. Don't push it past ~0.85.
// Extracted artwork palettes keyed by artwork URL — survives Now Playing remounts so re-entering the
// screen shows the song's real colours instantly instead of flashing the seeded (greenish) palette.
private val paletteCache = java.util.concurrent.ConcurrentHashMap<String, List<Color>>()

/** Apple's artwork bgColor is a 6-hex string (no '#'). Parse to HSV; null if blank/invalid. */
private fun parseHexToHsv(hex: String?): FloatArray? {
    val h = hex?.trim()?.removePrefix("#")?.takeIf { it.length == 6 } ?: return null
    return runCatching {
        val rgb = android.graphics.Color.parseColor("#$h")
        FloatArray(3).also { android.graphics.Color.colorToHSV(rgb, it) }
    }.getOrNull()
}
private const val SAT_BOOST = 1.55f
private const val SAT_FLOOR = 0.55f
private const val VALUE_CEILING = 0.84f

/** Extracts a dark base color + a vibrant accent color from the artwork. */
@Composable
internal fun rememberArtworkPalette(artworkUrl: String?, seed: String = "", appleBgColor: String? = null): List<Color> {
    val context = LocalContext.current
    val fallback = listOf(Color(0xFF0A0A0A), Color(0xFF0D0D0D), Color(0xFF0A0A0A), Color(0xFF111111), Color(0xFF080808), Color(0xFF0D0D0D))
    // A song with NO usable artwork (obscure "internet" library tracks) shouldn't sit on a
    // flat grey backdrop. Derive a stable, muted 6-colour set from a hash of the song id so
    // each one gets its own quiet colour instead — real B&W covers still go grey via the
    // monochrome branch below (they DO produce a bitmap).
    // Apple ships a `bgColor` with most artwork — when we have it, seed from THAT hue instead of a
    // random hash, so the backdrop starts on the song's real colour instantly (no green-flash, and it
    // works for tall/editorial covers where a bitmap decode may lag or differ). Extraction still refines.
    val seeded = remember(seed, appleBgColor) {
        val appleHsv = parseHexToHsv(appleBgColor)
        if (appleHsv != null) {
            val baseHue = appleHsv[0]
            val hsv = FloatArray(3)
            List(6) { i ->
                hsv[0] = (baseHue + (i - 2) * 14f + 360f) % 360f           // tight spread around Apple's hue
                hsv[1] = (appleHsv[1] * SAT_BOOST).coerceIn(SAT_FLOOR, 1f)
                hsv[2] = (appleHsv[2].coerceAtMost(VALUE_CEILING) - 0.04f + (i % 3) * 0.05f).coerceIn(0.18f, VALUE_CEILING)
                Color(android.graphics.Color.HSVToColor(hsv))
            }
        } else if (seed.isEmpty()) fallback else {
            val h = (seed.hashCode() and 0x7FFFFFFF)
            val baseHue = (h % 360).toFloat()
            val hsv = FloatArray(3)
            List(6) { i ->
                hsv[0] = (baseHue + i * 47f) % 360f
                hsv[1] = 0.55f
                hsv[2] = 0.34f + (i % 3) * 0.06f   // deep, below the white-lyric competition line
                Color(android.graphics.Color.HSVToColor(hsv))
            }
        }
    }
    // Cache the EXTRACTED palette per artwork URL. Without this, every time you navigate INTO Now
    // Playing the composable remounts, `colors` starts at the seeded hash palette (often greenish),
    // and animateColorAsState visibly crossfades from that to the real colours — the "green flash".
    // Seeding from the cache means re-entry starts on the real colours with no flash.
    var colors by remember(artworkUrl) { mutableStateOf(artworkUrl?.let { paletteCache[it] } ?: seeded) }
    LaunchedEffect(artworkUrl) {
        if (artworkUrl == null) { colors = seeded; return@LaunchedEffect }
        paletteCache[artworkUrl]?.let { colors = it; return@LaunchedEffect }  // already extracted → no re-decode, no flash
        try {
            // Decode a SMALL bitmap for the palette — Palette downsamples internally anyway, so a
            // 1200² ARGB bitmap (~5.7 MB, kept in RAM with allowHardware off) was pure waste on a
            // memory-starved Fire TV. 256² is ~256 KB and gives an identical palette. Reuse Coil's
            // shared loader instead of spinning up a new ImageLoader per song.
            val loader = context.applicationContext.let { coil.Coil.imageLoader(it) }
            // Software (RGB_565) bitmap so Palette can always read the pixels — a hardware bitmap
            // (or a null drawable from the previously-disabled cache path) made execute() return
            // nothing for some covers (DIGIDI DIGIDI: real blue/purple art, grey backdrop). Let it
            // reuse Coil's cache too, and retry once, so a single transient miss doesn't fall to grey.
            fun paletteRequest() = ImageRequest.Builder(context).data(artworkUrl).size(256)
                .allowHardware(false).bitmapConfig(android.graphics.Bitmap.Config.RGB_565).build()
            var bitmap = (loader.execute(paletteRequest()).drawable as? BitmapDrawable)?.bitmap
            if (bitmap == null) {
                kotlinx.coroutines.delay(250)
                bitmap = (loader.execute(paletteRequest()).drawable as? BitmapDrawable)?.bitmap
            }
            if (bitmap == null) { colors = seeded; return@LaunchedEffect }   // still nothing → seeded, not grey
            // Finer quantization (32 vs 16) surfaces smaller accent regions — a teal logo, a red
            // jacket — that the 6 named roles miss entirely.
            val p = Palette.from(bitmap).maximumColorCount(32).generate()
            val hsvTmp = FloatArray(3)
            // Use EVERY quantized swatch, not just the 6 named roles, so real accent colours are on
            // the table. Rank by a blend of saturation and prominence so a vivid accent outranks a
            // large dull background — that's what "grab more accent colours" needs.
            val named = listOfNotNull(
                p.vibrantSwatch, p.lightVibrantSwatch, p.darkVibrantSwatch,
                p.mutedSwatch, p.lightMutedSwatch, p.darkMutedSwatch, p.dominantSwatch,
            )
            val maxPop = (p.swatches.maxOfOrNull { it.population } ?: 1).coerceAtLeast(1)
            val swatches = (named + p.swatches).distinctBy { it.rgb }
                .sortedByDescending { sw ->
                    android.graphics.Color.colorToHSV(sw.rgb, hsvTmp)
                    hsvTmp[1] * 0.62f + (sw.population.toFloat() / maxPop) * 0.38f
                }
            // Detect a grey / black-and-white cover from the ORIGINAL saturations, BEFORE the boost:
            // once every swatch is floored to SAT_FLOOR they all look colourful and the test can't
            // tell. A monochrome sleeve keeps its greys (and can go near-white), separated by
            // brightness instead of hue, so the orbs read as three shades of grey — not invented colour.
            val hsv = FloatArray(3)
            val maxSat = swatches.maxOfOrNull { android.graphics.Color.colorToHSV(it.rgb, hsv); hsv[1] } ?: 0f
            val monochrome = maxSat < 0.18f
            val picked = swatches.map { swatch ->
                android.graphics.Color.colorToHSV(swatch.rgb, hsv)
                if (monochrome) {
                    hsv[1] = 0f                                              // true grey, no invented hue
                    // Keep greys GREY — a near-white orb competes with the white lyrics. Cap well below
                    // white so monochrome art reads as smoky grey pools, not glowing white blobs.
                    hsv[2] = (0.30f + hsv[2] * 0.42f).coerceIn(0.30f, 0.68f)
                } else {
                    // Deep saturated colours read as colour; pastels read as light grey. Floor the
                    // saturation and cap the value so a pale swatch doesn't wash out the lyrics.
                    hsv[1] = (hsv[1] * SAT_BOOST).coerceIn(SAT_FLOOR, 1f)
                    hsv[2] = hsv[2].coerceAtMost(VALUE_CEILING)
                }
                Color(android.graphics.Color.HSVToColor(hsv))
            }.distinct()
            val dom = Color(p.getDominantColor(0xFF050505.toInt()))
            val domLum = 0.2126f * dom.red + 0.7152f * dom.green + 0.0722f * dom.blue

            colors = when {
                domLum < 0.06f && !monochrome -> fallback   // truly black colour art — nothing to extract
                picked.size >= 2 -> if (monochrome) spreadByValue(picked, 6) else spreadByHue(picked, 6)
                else -> {
                    val dark  = Color(dom.red * 0.4f, dom.green * 0.4f, dom.blue * 0.4f)
                    val light = Color((dom.red + 0.3f).coerceAtMost(1f), (dom.green + 0.3f).coerceAtMost(1f), (dom.blue + 0.3f).coerceAtMost(1f))
                    listOf(dom, light, dark, dom, light, dark)
                }
            }
            paletteCache[artworkUrl] = colors   // remember for instant, flash-free re-entry
        } catch (_: Exception) {}
    }
    return colors
}

/**
 * Full-screen backdrop: blurred album artwork (loaded tiny → upscaled) with
 * 4 radial color blobs drifting in quadrants, Screen-blended on top.
 * Beat energy pulses blob radius and alpha.
 */
@Composable
private fun DynamicBackground(artworkUrlTemplate: String?, songKey: String, appleBgColor: String? = null, beatAnalyzer: com.applemusicktv.media.BeatAnalyzer, beatMultiplier: Float = 1f, mode: NowPlayingBackground = NowPlayingBackground.DYNAMIC, playing: Boolean = true, orbSpeed: Float = 1f, reduceMotion: Boolean = false, lowPower: Boolean = false) {
    // BLACK: plain black, no blobs, no beat. Nothing else to compute.
    if (mode == NowPlayingBackground.BLACK) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    // LAVALAMP: the ported @kawarp fused AGSL warp of the blurred cover on API 33+, else a shader-free
    // fake (drifting upscaled cover) so it still looks different from Dynamic on older devices / Low Power.
    if (mode == NowPlayingBackground.LAVALAMP) {
        val coverUrl = artworkUrlTemplate?.replace("{w}", "512")?.replace("{h}", "512")?.replace("{f}", "jpg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !lowPower) {
            val cover = rememberCoverBitmap(coverUrl)
            val energyState = beatAnalyzer.energy.collectAsState()
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                com.applemusicktv.lyrics.spicy.canvas.kawarp.KawarpBackground(
                    coverArtBitmap = cover,
                    isPlaying = playing,
                    animate = playing && !reduceMotion,
                    // Beat nudges the warp speed; beatMultiplier (Beat Pulse) sets how much.
                    speed = { 1f + energyState.value.coerceIn(0f, 1f) * (beatMultiplier - 1f).coerceAtLeast(0f) },
                )
            }
        } else {
            CheapLavaLampBackground(coverUrl, playing = playing, reduceMotion = reduceMotion || lowPower)
        }
        return
    }
    val projector = mode == NowPlayingBackground.PROJECTOR

    // Intensity (Calm 0.55 … Crazy 3.5) is applied as a render AMPLITUDE below, NOT by multiplying the
    // level and clipping to 1 — that just pinned everything at max, so Strong and Crazy looked the same
    // and the vocal orb sat maxed. Levels stay 0..1; the multiplier drives how big/bright they swell.
    val amp = beatMultiplier
    // PERF: everything animated below is kept as State and read INSIDE drawBehind, never with `by` at
    // composable scope. Reading them here made DynamicBackground recompose ~60×/sec — rebuilding colour
    // lists and brushes every frame, which was the app's main GC-churn source. Read in the draw lambda,
    // only the draw phase re-runs each frame; the composable recomposes only on song/palette change.
    val rawEnergy by beatAnalyzer.energy.collectAsState()
    // Critically damped (dampingRatio 1.0), not the old 0.5: an underdamped spring overshoots and
    // rings after every hit, which read as the punch "bouncing all over the place". 1.0 gives a snappy
    // attack that settles cleanly with no wobble, so each beat lands once and decays.
    val energyState = animateFloatAsState(rawEnergy.coerceIn(0f, 1f), androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow), label = "beat")

    val rawBands by beatAnalyzer.bands.collectAsState()
    val bandSpring = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.6f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
    val band0State = animateFloatAsState(rawBands.getOrElse(0) { 0f }.coerceIn(0f, 1f), bandSpring, label = "bass")
    val band1State = animateFloatAsState(rawBands.getOrElse(1) { 0f }.coerceIn(0f, 1f), bandSpring, label = "vocal")
    val band2State = animateFloatAsState(rawBands.getOrElse(2) { 0f }.coerceIn(0f, 1f), bandSpring, label = "treble")

    val paletteUrl = artworkUrlTemplate?.replace("{w}", "300")?.replace("{h}", "300")?.replace("{f}", "jpg")
    val palette = rememberArtworkPalette(paletteUrl, seed = songKey, appleBgColor = appleBgColor)
    val animatedStates = palette.mapIndexed { i, c ->
        animateColorAsState(c, tween(1500), label = "blob$i")
    }

    // Orb speed scales the drift periods (faster speed → shorter tween).
    val sp = orbSpeed.coerceIn(0.4f, 2.0f)
    val infinite = rememberInfiniteTransition(label = "pool")
    val t1s = infinite.animateFloat(0f, 1f, infiniteRepeatable(tween((20_000 / sp).toInt(), easing = LinearEasing), AnimRepeatMode.Reverse), label = "t1")
    val t2s = infinite.animateFloat(0f, 1f, infiniteRepeatable(tween((27_000 / sp).toInt(), easing = LinearEasing), AnimRepeatMode.Reverse), label = "t2")
    val t3s = infinite.animateFloat(0f, 1f, infiniteRepeatable(tween((34_000 / sp).toInt(), easing = LinearEasing), AnimRepeatMode.Reverse), label = "t3")
    val t4s = infinite.animateFloat(0f, 1f, infiniteRepeatable(tween((15_000 / sp).toInt(), easing = LinearEasing), AnimRepeatMode.Reverse), label = "t4")

    // PERF + accessibility: freeze the perpetual drift while paused OR when Reduce Motion is on. We
    // snapshot the drift phase and read that in the draw instead of the live State, so the draw phase
    // isn't invalidated 60×/sec. Beat energy/bands settle to 0 on their own (and Reduce Motion zeroes
    // them below, so the orbs hold completely still).
    // Debounce `playing`: a skip/buffer gap drops isPlaying for a fraction of a second, which used to
    // freeze the drift to a snapshot — but the InfiniteTransition keeps advancing underneath, so
    // unfreezing SNAPPED the orbs to the live phase (read as the orbs "resetting" on every skip). Only
    // a sustained pause (>1.5s) actually freezes them now, so skips stay perfectly continuous.
    var stablePlaying by remember { mutableStateOf(playing) }
    LaunchedEffect(playing) {
        if (playing) stablePlaying = true
        else { kotlinx.coroutines.delay(1500); if (!playing) stablePlaying = false }
    }
    val moving = stablePlaying && !reduceMotion
    val frozen = remember { floatArrayOf(0f, 0f, 0f, 0f) }
    LaunchedEffect(moving) {
        if (!moving) { frozen[0] = t1s.value; frozen[1] = t2s.value; frozen[2] = t3s.value; frozen[3] = t4s.value }
    }

    // PROJECTOR uses TRUE black; a projector throws light on a wall, so the near-black #050505 lift
    // that stops a panel crushing shadows becomes a visible grey rectangle instead.
    Box(Modifier.fillMaxSize().background(if (projector) Color.Black else Color(0xFF050505))) {
        Box(Modifier.fillMaxSize().drawBehind {
            val w = size.width; val h = size.height
            // Deferred reads — this is the draw phase, so these re-run per frame without recomposing.
            // While paused we read the frozen snapshot (not the live State) so the draw stops updating.
            val t1 = if (moving) t1s.value else frozen[0]
            val t2 = if (moving) t2s.value else frozen[1]
            val t3 = if (moving) t3s.value else frozen[2]
            val t4 = if (moving) t4s.value else frozen[3]
            val n = animatedStates.size
            val motionAmp = if (reduceMotion) 0f else 1f   // Reduce Motion → orbs hold at base, no pulse

            if (projector) {
                // THREE ORBS, ONE PER BAND — bass (slow, low), vocal (centre-panned, mid), treble
                // (fast, high). Each rides an ellipse on its own animator+phase so the composition
                // never repeats, swells on its band, and glows from a palette colour.
                // Small drift toward the next accent so colour evolves but each orb keeps its identity.
                val orbColors = List(3) { i -> lerp(animatedStates[i % n].value, animatedStates[(i + 1) % n].value, 0.05f + 0.10f * floatArrayOf(t1, t2, t3)[i]) }
                val orbLevels = floatArrayOf(band0State.value * motionAmp, band1State.value * motionAmp, band2State.value * motionAmp)
                // Pushed right of the album art (which sits in the left column) so no orb hides behind it.
                val anchorX = floatArrayOf(0.52f, 0.62f, 0.72f)
                val anchorY = floatArrayOf(0.44f, 0.56f, 0.46f)
                val phase   = floatArrayOf(0f, 2.1f, 4.2f)
                val drift   = floatArrayOf(t1, t2, t3)
                val twoPi = (2.0 * Math.PI).toFloat()
                // Smaller orbs than the full-screen blobs — a projector glow is a light source, not a
                // wash. Wider drift so they still roam the frame at the smaller size.
                // Per-band character so the three read as three: bass is the big slow one, treble the
                // small snappy one, vocal in between. Each is DIM at rest and swells hard on its band,
                // so the beat is the difference you see — not a constant wash.
                val bandBaseR = floatArrayOf(minOf(w, h) * 0.26f, minOf(w, h) * 0.21f, minOf(w, h) * 0.16f)
                val sizeRide  = floatArrayOf(0.75f, 0.85f, 1.05f)   // treble punches biggest relative to size
                for (i in 0 until 3) {
                    val lvl = orbLevels[i]
                    // Gentler drift so the orbs roam slowly instead of swimming around the frame.
                    val cx = anchorX[i] * w + cos(drift[i] * twoPi + phase[i]) * 0.08f * w
                    val cy = anchorY[i] * h + sin(drift[i] * twoPi + phase[i]) * 0.045f * h
                    val c = Offset(cx, cy)
                    val col = orbColors[i]
                    // Halo alpha now RIDES the beat: dim at rest (won't wash the lyrics), bright on the
                    // hit. On true black under Screen blend that's exactly the expressive pulse we want.
                    // Intensity (amp) scales the SWELL, not the base: Calm barely moves, Crazy swings big
                    // and bright. Generous caps so higher tiers stay visibly punchier instead of clipping.
                    val r = bandBaseR[i] * (1f + (lvl * sizeRide[i] * amp).coerceAtMost(2.2f))
                    val haloA = (0.24f + lvl * 0.42f * amp).coerceAtMost(0.9f)
                    drawCircle(
                        brush = Brush.radialGradient(listOf(col.copy(alpha = haloA), col.copy(alpha = 0f)), center = c, radius = r),
                        radius = r, center = c, blendMode = BlendMode.Screen,
                    )
                    // Core: small, whitened (a real glow's hottest point desaturates), punches hard on
                    // the band — a tiny fraction of the area, so it can flare without lifting the black.
                    // Low Power skips the core (a second gradient per orb per frame) — the halo carries it.
                    if (!lowPower) {
                        val cr = r * 0.34f
                        val core = lerp(col, Color.White, 0.6f)
                        drawCircle(
                            brush = Brush.radialGradient(listOf(core.copy(alpha = (0.12f + lvl * 0.62f * amp).coerceAtMost(0.92f)), core.copy(alpha = 0f)), center = c, radius = cr),
                            radius = cr, center = c, blendMode = BlendMode.Screen,
                        )
                    }
                }
                // A LIGHT edge fade only — just enough to guarantee no lit rectangle at the frame edge.
                // The orbs are small and pulled inward, so they never reach the edge anyway; a heavy
                // vignette here was painting black back over the glow and killing it.
                val ev = h * 0.10f; val eh = w * 0.10f
                drawRect(Brush.verticalGradient(listOf(Color.Black, Color(0x00000000)), startY = 0f, endY = ev))
                drawRect(Brush.verticalGradient(listOf(Color(0x00000000), Color.Black), startY = h - ev, endY = h))
                drawRect(Brush.horizontalGradient(listOf(Color.Black, Color(0x00000000)), startX = 0f, endX = eh))
                drawRect(Brush.horizontalGradient(listOf(Color(0x00000000), Color.Black), startX = w - eh, endX = w))
                // Right-side darkening for lyrics readability (a gradient, not an edge). Stronger now —
                // a bright orb drifting under the lyric column was washing out the dim inactive lines.
                drawRect(Brush.horizontalGradient(listOf(Color(0x00000000), Color(0x9E000000)), startX = w * 0.30f, endX = w))
                return@drawBehind
            }

            // DYNAMIC — four drifting album-colour blobs. Intensity (amp) scales the beat swing;
            // Reduce Motion (motionAmp=0) holds them still.
            val energy = energyState.value * motionAmp
            // 3 blobs, not 4: each BlendMode.Screen blob forces a full-screen offscreen compositing
            // pass recorded every frame, and on Fire TV that draw-command recording (behind the
            // per-word lyric text) was the measured jank on this screen. 3 colour pools still read as
            // Apple's oil-painting spread; the 4th blob was mostly overlap.
            val blobCount = if (lowPower) 2 else 3
            // Each blob is PINNED to its own distinct palette colour — no pair-crossfade. The old
            // lerp blended two colours per blob and, with big overlapping blobs under Screen, merged
            // the whole thing into one moving gradient wash. One colour per blob + smaller radius
            // (below) lets the separate colours read as distinct pools, like Apple's oil-painting
            // patches, instead of averaging into a single tint.
            val colors4 = List(4) { i -> animatedStates[i % n].value }
            val eAmp = (energy * amp).coerceIn(0f, 2.2f)
            // Per-corner band ride (projector-mode flavour): each corner breathes on its own
            // frequency band on top of the shared beat, so bass thumps two corners and treble
            // shimmers the other two — the palette pools now read the spectrum, not one pulse.
            val bandRide = floatArrayOf(
                band0State.value,   // top-left  → bass
                band2State.value,   // top-right → treble
                band1State.value,   // bot-left  → vocal/mid
                band0State.value,   // bot-right → bass
            )
            val beatScale = 1f + eAmp * 0.25f
            // A touch more colour presence at rest (user liked the more-colourful ambient experiment) —
            // base alpha up from 0.60; still Screen-blended over near-black so it stays readable.
            val beatAlpha = (0.70f + eAmp * 0.20f).coerceAtMost(0.97f)
            // Smaller than the old 0.62 so blobs overlap less and stay recognisably separate colours.
            val r = maxOf(w, h) * 0.42f * beatScale
            val nudge = eAmp * maxOf(w, h) * 0.02f
            val nudgeOffsets = listOf(
                Offset( nudge,  nudge * 0.5f),
                Offset(-nudge, -nudge * 0.7f),
                Offset( nudge * 0.6f, -nudge),
                Offset(-nudge * 0.4f,  nudge * 0.8f),
            )
            val centers = listOf(
                Offset(lerp(0.02f, 0.28f, t1) * w, lerp(0.05f, 0.32f, t2) * h),
                Offset(lerp(0.72f, 0.98f, t2) * w, lerp(0.05f, 0.35f, t3) * h),
                Offset(lerp(0.05f, 0.30f, t3) * w, lerp(0.68f, 0.95f, t1) * h),
                Offset(lerp(0.70f, 0.98f, t1) * w, lerp(0.65f, 0.95f, t3) * h),
            ).mapIndexed { i, c -> c + nudgeOffsets[i] }
            colors4.take(blobCount).forEachIndexed { i, color ->
                val ride = (bandRide[i] * amp).coerceIn(0f, 1.6f)
                val rr = r * (1f + ride * 0.30f)
                val aa = (beatAlpha + ride * 0.18f).coerceAtMost(0.98f)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(color.copy(alpha = aa), color.copy(alpha = 0f)),
                        center = centers[i], radius = rr,
                    ),
                    radius = rr, center = centers[i],
                    blendMode = BlendMode.Screen,
                )
            }
            // Center darkening
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0x77000000), Color(0x00000000)),
                    center = Offset(w * 0.5f, h * 0.5f), radius = maxOf(w, h) * 0.55f,
                ),
                radius = maxOf(w, h) * 0.55f, center = Offset(w * 0.5f, h * 0.5f),
            )
            // Right-side darkening for lyrics readability
            drawRect(
                brush = Brush.horizontalGradient(
                    listOf(Color(0x00000000), Color(0x7A000000)),
                    startX = w * 0.35f, endX = w,
                ),
            )
            // Kept low: the flat veil mutes every hue equally, so readability comes
            // from the right-side gradient above instead.
            drawRect(Color(0x3A000000))   // flat darken (was 0x22) — lifts lyric/queue contrast on bright covers
        })
    }
}

/** Idle time (no D-pad navigation) before the Now Playing chrome auto-hides (then a 2 s settle). */
private const val CHROME_HIDE_MS = 7000L

/** D-pad navigation / select keys — the ones allowed to wake the auto-hidden chrome. Media transport
 *  keys are deliberately excluded so play/pause/skip don't bring the controls back. */
private fun isNavKey(key: Key): Boolean =
    key == Key.DirectionUp || key == Key.DirectionDown ||
        key == Key.DirectionLeft || key == Key.DirectionRight ||
        key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

/** How many lines of already-sung context stay above the active line after a scroll. */
private const val LYRIC_LEAD_LINES = 2
/** Scroll once the active line gets this close to the bottom of the viewport. */
private const val LYRIC_BOTTOM_MARGIN_PX = 40

private const val GAP_THRESHOLD_MS = 4000L
private const val LINE_END_GRACE_MS = 250L
private const val GAP_FADEOUT_MS    = 500L


@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun LyricsPanel(
    lyrics: List<LyricLine>,
    progressState: androidx.compose.runtime.State<Long>,
    offsetMs: Long,
    onSeek: (Long) -> Unit,
    playFocus: FocusRequester? = null,
    fontScale: Float = 1f,
    autoReturnMs: Long = 7000L,
    translations: List<String> = emptyList(),
    richMotion: Boolean = true,
    credits: List<String> = emptyList(),
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activeLineFocus = remember { FocusRequester() }

    // Structure (which line is active, gaps, auto-scroll) only needs coarse progress —
    // derivedStateOf quantises to 200ms so the list body recomposes ~5x/s, not 60x/s.
    // The active word wipe reads the raw per-frame State itself, staying smooth.
    val progressMs by remember(offsetMs) {
        androidx.compose.runtime.derivedStateOf { ((progressState.value + offsetMs) / 200L) * 200L }
    }
    val liveProgress = { progressState.value + offsetMs }

    val passedIndex = lyrics.indexOfLast { it.startMs <= progressMs }
    // Keep a line lit until its background vocals finish too — the lead line shouldn't
    // dim out while its (call-and-response) background part is still being sung.
    val activeIndex = if (passedIndex >= 0) {
        val ln = lyrics[passedIndex]
        val activeUntil = maxOf(ln.endMs, ln.background?.endMs ?: Long.MIN_VALUE) + LINE_END_GRACE_MS
        if (progressMs <= activeUntil) passedIndex else -1
    } else -1

    val scrollAnchor = passedIndex.coerceAtLeast(0)
    val firstLoad = remember { mutableStateOf(true) }

    // Track user-initiated scrolls so auto-scroll doesn't fight them. Auto-scroll
    // resumes the way Apple Music does: not on a timer, but when you bring the
    // current line back on screen — and then only at the next line change, so it
    // rejoins the flow instead of yanking mid-line.
    var userScrolled by remember { mutableStateOf(false) }
    // Also arm the auto-return when the lyric list simply HAS focus (you D-padded LEFT
    // into it) — not only after a scroll. Focus-in alone used to leave the timer disarmed,
    // so it never handed focus back to the play button.
    var listFocused by remember { mutableStateOf(false) }
    // Which lyric line currently holds D-pad focus (-1 = none). Used so the up-escape guard
    // only blocks leaving the list from the FIRST line — not moving up INTO the first line.
    var focusedLineIndex by remember { mutableStateOf(-1) }
    // After the lyrics have been focused/centred for a bit, hand focus back to the
    // play button so the D-pad isn't stranded in the lyric list.
    LaunchedEffect(userScrolled, listFocused) {
        if (playFocus == null || (!userScrolled && !listFocused)) return@LaunchedEffect
        kotlinx.coroutines.delay(autoReturnMs)
        if (!listState.isScrollInProgress) { runCatching { playFocus.requestFocus() }; userScrolled = false }
    }
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) userScrolled = true
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(scrollAnchor, lyrics.size) {
        if (lyrics.isEmpty()) return@LaunchedEffect
        val target = (scrollAnchor - LYRIC_LEAD_LINES).coerceAtLeast(0)
        if (firstLoad.value) {
            // Land the active line on its steady-state resting spot (~30% down) right away,
            // not just top-aligned — otherwise entering Now Playing shows the line sitting
            // low, then it snaps up on the next line change. Scroll to bring it on screen,
            // then nudge (instantly) by the same delta the line-change path animates.
            listState.scrollToItem(target)
            // Let the layout pass run before reading item offsets — reading immediately after
            // scrollToItem returns stale/empty visibleItemsInfo, so the nudge was skipped and the
            // line stayed top-aligned (low) until the next line change snapped it to 30%.
            withFrameNanos { }
            val info = listState.layoutInfo
            val activeItem = info.visibleItemsInfo.firstOrNull { it.index == scrollAnchor }
            if (activeItem != null) {
                val viewportH = info.viewportEndOffset - info.viewportStartOffset
                val delta = (activeItem.offset + activeItem.size / 2) - viewportH * 0.30f
                if (kotlin.math.abs(delta) > 8f) listState.scrollBy(delta)
            }
            firstLoad.value = false
            return@LaunchedEffect
        }
        if (userScrolled) {
            // Still browsing elsewhere — leave the list alone. Once the active line is
            // visible again this same effect fires on the next line change and takes over.
            val backInView = listState.layoutInfo.visibleItemsInfo.any { it.index == scrollAnchor }
            if (!backInView || listState.isScrollInProgress) return@LaunchedEffect
            userScrolled = false
            listState.animateScrollToItem(target)
            return@LaunchedEffect
        }

        // Centre the active line on every line change (Apple Music behaviour) — the
        // old "only scroll near the bottom" logic is what made it jump every few lines.
        val info = listState.layoutInfo
        val activeItem = info.visibleItemsInfo.firstOrNull { it.index == scrollAnchor }
        if (activeItem == null) {
            listState.animateScrollToItem(target)
        } else {
            val viewportH = info.viewportEndOffset - info.viewportStartOffset
            val itemCentre = activeItem.offset + activeItem.size / 2
            // Sit the active line high — around the album-art midline (~30% down), not centre.
            val delta = (itemCentre - viewportH * 0.30f)
            if (kotlin.math.abs(delta) > 8f) listState.animateScrollBy(delta)
        }
    }

    // When navigating back to this screen, scroll to the active line.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!firstLoad.value && lyrics.isNotEmpty()) {
                val target = (passedIndex - 3).coerceAtLeast(0)
                userScrolled = false
                listState.scrollToItem(target)
            }
        }
    }

    // No pinned/sticky line. It was tried for Get Lucky's held phrase, but
    // line-synced sources set endMs to the next line's startMs, so nearly every line
    // matched and one was permanently stuck at the top, fading in and out.
    Column(Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.weight(1f).padding(end = 16.dp).nestedScroll(nestedScrollConnection)
            .onFocusChanged { listFocused = it.hasFocus }
            // Soft fade the top + bottom edges so lines dissolve in/out instead of popping.
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val h = size.height
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        (48f / h) to Color.Black,
                        ((h - 150f) / h).coerceIn(0f, 1f) to Color.Black,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }
            .then(if (playFocus != null) Modifier.focusProperties {
                right = playFocus
                // LEFT from a lyric line always lands on play/pause too — user wants
                // either horizontal press out of the lyrics to go straight to transport.
                left = playFocus
                // Entering the list (e.g. LEFT from the play button) lands on the current
                // line, not whichever line happens to sit nearest the button.
                // Only steer focus to the active line if it is actually laid out right now.
                // Requesting focus on a detached FocusRequester leaves the window with no
                // focused view → input dispatch times out → ANR. Fall back to Default.
                enter = {
                    val activeVisible = activeIndex >= 0 &&
                        listState.layoutInfo.visibleItemsInfo.any { it.index == activeIndex }
                    if (activeVisible) activeLineFocus else androidx.compose.ui.focus.FocusRequester.Default
                }
            } else Modifier)
            .onPreviewKeyEvent { ev: androidx.compose.ui.input.key.KeyEvent ->
                // Block upward D-pad escape to the top nav bar only when the FIRST line is
                // focused. Otherwise let Up through so focus can move UP INTO the first line
                // (the old scroll-position guard consumed every Up at the top → first line
                // was unreachable).
                ev.key == Key.DirectionUp && ev.type == KeyEventType.KeyDown &&
                    focusedLineIndex <= 0 &&
                    listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
            },
        contentPadding = PaddingValues(top = 32.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Key MUST be unique: two synced lines can share a startMs (a blank + first line both at 0ms
        // is common), and duplicate keys crash LazyColumn on the scroll-to-active remeasure. Fold in
        // the index — the list never reorders within a song, so index keeps keys stable and unique.
        items(lyrics.size, key = { "$it:${lyrics[it].startMs}" }) { idx ->
            val line = lyrics[idx]
            // One line lit at a time. Holding sustained lines lit was tried and removed:
            // line-synced sources set endMs to the next line's startMs, so "still within
            // its window" matched almost everything and the list scrolled and faded
            // wrongly on ordinary songs.
            // Unsynced (plain-text) lyrics come back with startMs = -1. Show them so
            // the panel isn't empty, but never highlighted and never seekable.
            val unsynced = line.startMs < 0
            // Sustained/held line stays lit in-flow while its own window still covers now (Get Lucky).
            val overlapActive = !unsynced && line.words.isNotEmpty() &&
                progressMs >= line.startMs && progressMs <= line.endMs &&
                (idx + 1 >= lyrics.size || line.endMs > lyrics[idx + 1].startMs)
            val isActive = (!unsynced && idx == activeIndex) || overlapActive
            val isPast = !unsynced && (idx < passedIndex || (idx == passedIndex && activeIndex == -1))
            // Only the active line reads the live per-frame clock (so only it recomposes
            // at 60fps). Inactive lines get a fixed value and never re-run on tick.
            val staticLineProgress = if (isPast) line.endMs else line.startMs - 1L
            val progressProvider: () -> Long = if (isActive) liveProgress else ({ staticLineProgress })

            val prevEnd = if (idx > 0) lyrics[idx - 1].endMs else 0L
            val gapMs = line.startMs - prevEnd
            val inGap = progressMs in prevEnd until line.startMs

            if (gapMs >= GAP_THRESHOLD_MS && inGap && idx == passedIndex + 1) {
                val dotsAlpha = if (line.startMs - progressMs < GAP_FADEOUT_MS)
                    ((line.startMs - progressMs).toFloat() / GAP_FADEOUT_MS).coerceIn(0f, 1f)
                else 1f
                MusicalDots(
                    fraction = ((progressMs - prevEnd).toFloat() / gapMs).coerceIn(0f, 1f),
                    outerAlpha = dotsAlpha,
                    // Inset to align with the lyric text (and clear the left edge so the
                    // first dot isn't clipped).
                    modifier = Modifier.padding(start = 12.dp, bottom = 10.dp),
                )
            }

            if (unsynced) {
                Text(
                    line.text,
                    style = TextStyle(fontSize = (22f * fontScale).sp, lineHeight = (28f * fontScale).sp, fontWeight = FontWeight.Medium, color = Color(0x66FFFFFF)),
                    modifier = Modifier.fillMaxWidth().padding(end = 16.dp),
                )
            } else {
                LyricLineRow(
                    line = line,
                    isActive = isActive,
                    isPast = isPast,
                    progress = progressProvider,
                    fontScale = fontScale,
                    richMotion = richMotion,
                    focusRequester = if (isActive) activeLineFocus else null,
                    onSeek = { onSeek(line.startMs) },
                    onFocused = { focusedLineIndex = idx },
                )
            }
            // Translated text under the line (only when it differs from the original — skip
            // instrumentals / untranslatable lines). Dimmer + italic so it reads as a gloss.
            translations.getOrNull(idx)?.takeIf { it.isNotBlank() && !it.equals(line.text, ignoreCase = true) }?.let { tr ->
                // Grows + brightens with the active line (mirrors the main lyric), fades back when past.
                // Indented + noticeably dimmer than the main lyric when inactive, so the gloss reads as
                // secondary and doesn't sit uniform with the top text.
                // Size is carried by fontSize (not a graphicsLayer scale). An earlier scale animation
                // used transformOrigin top-left, which made the line visibly grow toward the
                // bottom-right — the "lyrics warping diagonally" glitch. Font-size + alpha only now.
                val trAlpha by animateFloatAsState(if (isActive) 0.82f else if (isPast) 0.16f else 0.24f, label = "trA")
                Text(
                    tr,
                    style = TextStyle(fontSize = ((if (isActive) 16.5f else 14f) * fontScale).sp,
                        lineHeight = ((if (isActive) 21f else 18f) * fontScale).sp,
                        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                        color = Color.White.copy(alpha = trAlpha)),
                    modifier = Modifier.fillMaxWidth()
                        .padding(start = 6.dp, end = 16.dp, top = 5.dp, bottom = 6.dp),
                )
            }
        }
        // Songwriter credits — plain trailing text that follows the lyrics (not focusable, not seekable).
        if (credits.isNotEmpty()) {
            item(key = "lyrics_credits") {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 28.dp, end = 16.dp)) {
                    Text(
                        "Written by",
                        style = TextStyle(fontSize = (13f * fontScale).sp, fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.5.sp, color = Color(0x66FFFFFF)),
                    )
                    Text(
                        credits.joinToString(", "),
                        style = TextStyle(fontSize = (15f * fontScale).sp, lineHeight = (21f * fontScale).sp,
                            fontWeight = FontWeight.Medium, color = Color(0x99FFFFFF)),
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun MusicalDots(fraction: Float, outerAlpha: Float = 1f, modifier: Modifier = Modifier) {
    // Each dot grows sequentially, then all shrink together.
    val dotStarts = floatArrayOf(0f, 0.24f, 0.48f)
    val dotDur    = 0.28f
    val shrinkStart = 0.82f

    Row(
        modifier = modifier.graphicsLayer { alpha = outerAlpha },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until 3) {
            val growFrac   = ((fraction - dotStarts[i]) / dotDur).coerceIn(0f, 1f)
            val shrinkFrac = if (fraction >= shrinkStart)
                ((fraction - shrinkStart) / (1f - shrinkStart)).coerceIn(0f, 1f) else 0f
            val lit = if (fraction >= shrinkStart) 1f - shrinkFrac else growFrac
            val dotColor = lerp(Color(0xFF444444), Color.White, lit)
            Box(
                Modifier
                    .size(10.dp)
                    .graphicsLayer { val s = 0.55f + 0.65f * lit; scaleX = s; scaleY = s }
                    .clip(RoundedCornerShape(50))
                    .background(dotColor),
            )
        }
    }
}

/** A word must be held at least this long to earn the per-letter grow/glow. Set from the measured
 *  held words in "Don't Stop Me Now" — myself 1808ms, inside 1216ms, out 1167ms — just under the
 *  shortest of them so all the held words qualify while ordinary quick words (e.g. "good" ~620ms) stay
 *  flat. */
private const val SLOW_WORD_MS = 1000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordWipeLine(
    words: List<LyricWord>,
    activeIdx: Int,
    progressMs: Long,
    live: Boolean = true,
    rich: Boolean = true,
    fontSize: androidx.compose.ui.unit.TextUnit = 26.sp,
    lineHeight: androidx.compose.ui.unit.TextUnit = 32.sp,
    weight: FontWeight = FontWeight.Bold,
    sungColor: Color = Color.White,
    unsungColor: Color = Color(0xFF76767C),
) {
    FlowRow(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        words.forEachIndexed { i, word ->
            val dur = (word.endMs - word.startMs).coerceAtLeast(1L)
            val sung = i < activeIdx
            val isCurrent = i == activeIdx && live
            val frac = when {
                sung      -> 1f
                isCurrent -> ((progressMs - word.startMs).toFloat() / dur).coerceIn(0f, 1f)
                else      -> 0f
            }
            // EVERY word rises the SAME uniform amount (Apple's constant translateY) — the amount does
            // NOT vary by word. A word only gets the extra per-letter grow/glow when it's held at least
            // SLOW_WORD_MS — tuned to the average duration of the held words in "Don't Stop Me Now"
            // (myself / alive / inside out), so short words never trigger it.
            val slow = dur >= SLOW_WORD_MS
            WordWipe(
                text  = word.text + if (i < words.lastIndex) " " else "",
                frac  = frac, sung = sung, isCurrent = isCurrent, slow = slow, rich = rich,
                fontSize = fontSize, lineHeight = lineHeight, weight = weight,
                sungColor = sungColor, unsungColor = unsungColor,
            )
        }
    }
}

@Composable
private fun WordWipe(
    text: String,
    frac: Float,
    sung: Boolean,
    isCurrent: Boolean,
    slow: Boolean,
    rich: Boolean = true,
    fontSize: androidx.compose.ui.unit.TextUnit = 26.sp,
    lineHeight: androidx.compose.ui.unit.TextUnit = 32.sp,
    weight: FontWeight = FontWeight.Bold,
    sungColor: Color = Color.White,
    unsungColor: Color = Color(0xFF76767C),
) {
    val f = frac.coerceIn(0f, 1f)
    val liftPx = with(androidx.compose.ui.platform.LocalDensity.current) { 4.dp.toPx() }  // uniform lift for all

    // Slow/held words (skipped in low-power / reduce-motion via `rich`): each letter rises + glows as
    // the fill passes it and holds up, and the whole word swells a little — then settles. Crucially the
    // grow is a draw-only graphicsLayer SCALE and the rise is baselineShift, so NEITHER changes layout:
    // the lines below stay put (a per-letter fontSize grow was reflowing them up/down).
    // Rendered for the current word AND once it's sung, so it never switches to the plain path (which
    // lifts a different way) — that path swap made the word jump to a new height when it finished.
    if (rich && slow && (isCurrent || sung) && text.trim().length > 3) {
        val n = text.length.coerceAtLeast(1)
        val head = if (sung) n.toFloat() else f * n        // fill position, in letters (sung = all done)
        // The whole word rises with the SAME uniform translateY lift as every other word (so it sits at
        // the exact same level as the rest — a per-letter baselineShift lift made it land lower/uneven).
        // On top of that it swells (draw-only scale) and each letter glows as the fill passes it.
        val rise  = (f / 0.35f).coerceIn(0f, 1f)
        val amt   = if (sung) 1f else rise * rise * (3f - 2f * rise)   // rise fast, hold — matches normal
        val fs = f * f * (3f - 2f * f)                     // smoothstep on the word fill
        val wordGrow = 1f + 0.20f * kotlin.math.sin(fs * Math.PI.toFloat()).coerceIn(0f, 1f)
        val ann = buildAnnotatedString {
            text.forEachIndexed { idx, ch ->
                val local = (head - idx).coerceIn(0f, 1f)
                val bump  = kotlin.math.sin(local * Math.PI.toFloat()).coerceIn(0f, 1f)  // glow bloom per letter
                val sungHere = idx < head
                val sh = if (bump > 0.05f) Shadow(Color.White.copy(alpha = 0.9f * bump), blurRadius = 20f) else null
                pushStyle(SpanStyle(color = if (sungHere) sungColor else unsungColor, shadow = sh))
                append(ch.toString())
                pop()
            }
        }
        Text(
            ann,
            // Uniform lift (same as normal words) + swell from the bottom. Both draw-only → no reflow,
            // and the lift height is identical to the rest of the line.
            modifier = Modifier.graphicsLayer {
                translationY = -liftPx * amt
                scaleX = wordGrow; scaleY = wordGrow
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
            },
            style = TextStyle(fontSize = fontSize, fontWeight = weight, lineHeight = lineHeight, letterSpacing = (-0.4).sp),
        )
        return
    }

    // Normal word: feathered left→right gradient wipe + the same uniform rise-and-hold lift. The lift
    // rises QUICKLY (reaches full by ~1/3 through the word) then holds, so the word is already at its
    // risen spot while it's being sung — not still creeping up as the next word starts.
    val rise = (f / 0.35f).coerceIn(0f, 1f)
    val eased = rise * rise * (3f - 2f * rise)
    val amt = when { sung -> 1f; isCurrent -> eased; else -> 0f }
    val feather = 0.22f
    val lo = (f - feather).coerceIn(0f, 1f)
    val hi = (f + feather).coerceIn(0f, 1f)
    val brush: Brush = when {
        f <= 0f -> SolidColor(unsungColor)
        f >= 1f -> SolidColor(sungColor)
        else -> Brush.horizontalGradient(0f to sungColor, lo to sungColor, hi to unsungColor, 1f to unsungColor)
    }
    Text(
        text,
        modifier = if (amt > 0f) Modifier.graphicsLayer { translationY = -liftPx * amt } else Modifier,
        style = TextStyle(fontSize = fontSize, fontWeight = weight, lineHeight = lineHeight, letterSpacing = (-0.4).sp, brush = brush),
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LyricLineRow(
    line: LyricLine,
    isActive: Boolean,
    isPast: Boolean,
    progress: () -> Long,
    onSeek: () -> Unit,
    fontScale: Float = 1f,
    richMotion: Boolean = true,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
) {
    // Reading the provider here subscribes only this row: the active row (live clock)
    // recomposes per frame; inactive rows read a constant and never re-run on tick.
    val progressMs = progress()
    val targetOpacity = when {
        isActive -> 1f
        isPast   -> 0.18f
        else     -> 0.25f
    }
    // Active line grows via font size (20→26sp) only. The old 0.93→1.0 graphicsLayer scale tween made
    // rows visibly stretch/"melt" for a frame as the active line changed during a scroll — dropped it;
    // opacity alone carries the transition.
    val opacity by animateFloatAsState(targetOpacity, tween(200), label = "lineOpacity")

    Box(
        Modifier.fillMaxWidth().graphicsLayer {
            alpha = opacity
            clip = false
        }
    ) {
        com.applemusicktv.ui.components.AmClickBox(
            onClick = onSeek,
            modifier = Modifier.fillMaxWidth()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .then(if (onFocused != null) Modifier.onFocusChanged { if (it.isFocused) onFocused() } else Modifier),
            shape = RoundedCornerShape(8.dp),
            containerColor = Color.Transparent,
            focusedColor = Color(0x1AFFFFFF),
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                if (isActive && line.words.isNotEmpty()) {
                    // Karaoke wipe: each word fills left→right as it's sung, current word
                    // grows + glows on slow/held words. Apple Music style.
                    val activeIdx = line.words.indexOfLast { it.startMs <= progressMs }
                    WordWipeLine(words = line.words, activeIdx = activeIdx, progressMs = progressMs, rich = richMotion, fontSize = (24f * fontScale).sp, lineHeight = (30f * fontScale).sp)
                } else {
                    // Apple Music look: the active line is large + white; every other line is smaller
                    // and dim, so the sung line clearly stands out. (Inactive lines share one smaller
                    // size, so as the active line moves only two lines resize — the old active shrinks,
                    // the new one grows — which the scroll animation carries smoothly.)
                    val style = when {
                        isActive -> TextStyle(fontSize = (24f * fontScale).sp, fontWeight = FontWeight.Bold, lineHeight = (30f * fontScale).sp, letterSpacing = (-0.4).sp, color = Color.White)
                        isPast   -> TextStyle(color = Color(0xFFCCCCCC), fontSize = (18.5f * fontScale).sp, fontWeight = FontWeight.SemiBold, lineHeight = (24f * fontScale).sp, letterSpacing = (-0.2).sp)
                        else     -> TextStyle(color = Color(0xFF8E8E93), fontSize = (18.5f * fontScale).sp, fontWeight = FontWeight.SemiBold, lineHeight = (24f * fontScale).sp, letterSpacing = (-0.2).sp)
                    }
                    Text(text = AnnotatedString(line.text), style = style)
                }

                val bg = line.background
                if (bg != null && bg.text.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))   // more gap so a lifted bg line doesn't crowd the lead
                    val bgProgress = progressMs + 300L  // -300ms early start
                    // Only ever live on the ACTIVE line. A PAST line's static progress is its endMs,
                    // which still falls inside the bg window — that left every already-sung line's
                    // background vocals frozen lifted/lit ("already risen up, not its turn").
                    val bgLive = isActive && bgProgress in bg.startMs..(bg.endMs + 600L)
                    val bgTargetScale = if (bgLive) 1.08f else 0.93f
                    val bgScale by animateFloatAsState(bgTargetScale, tween(250), label = "bgScale")

                    Box(
                        Modifier.graphicsLayer {
                            scaleX = bgScale; scaleY = bgScale
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                        }
                    ) {
                        if (bg.words.isNotEmpty()) {
                            // Same soft left→right wipe as the lead line, just smaller/dimmer. Only mark
                            // words sung/active while the bg is actually LIVE — otherwise the line showed
                            // up pre-lifted with words already highlighted before its turn, and after it
                            // finished it stayed lit instead of reverting. -1 = nothing sung (flat/dim).
                            val bgActiveIdx = if (bgLive) bg.words.indexOfLast { it.startMs <= bgProgress } else -1
                            WordWipeLine(
                                words = bg.words, activeIdx = bgActiveIdx, progressMs = bgProgress,
                                live = bgLive, rich = richMotion,
                                fontSize = 19.sp, lineHeight = 24.sp, weight = FontWeight.SemiBold,
                                sungColor = Color(0xFFE0E0E0), unsungColor = Color(0xFF6E6E73),
                            )
                        } else {
                            Text(
                                text = AnnotatedString(bg.text),
                                style = TextStyle(
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (bgLive) Color(0xFFE0E0E0) else Color(0xFF6E6E73),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Soft dark drop-shadow so Up-Next text reads on a bright DynamicBackground instead of fading into it. */
private val QueueTextShadow = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 8f)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun QueuePanel(
    queue: List<com.applemusicktv.data.model.Song>,
    currentIndex: Int,
    userQueue: List<com.applemusicktv.data.model.Song> = emptyList(),
    onSelect: (Int) -> Unit,
    onSelectUserQueue: (Int) -> Unit = {},
    onMove: (from: Int, to: Int) -> Unit = { _, _ -> },
    leftFocus: androidx.compose.ui.focus.FocusRequester? = null,
) {
    val listState = rememberLazyListState()
    var movingIndex by remember { mutableStateOf<Int?>(null) }
    // True between a long-press pickup and the release of that same hold: the pickup's own
    // KeyUp must be swallowed (not drop, not click-toggle-off) — see the row key handling.
    var pickupHeld by remember { mutableStateOf(false) }
    val queueScope = rememberCoroutineScope()
    // Keep focus on the row being moved: it re-keys (its index changes) on every reorder, which would
    // otherwise drop focus to the nav bar. Re-request focus whenever the moving index changes.
    val moveFocus = remember { FocusRequester() }
    LaunchedEffect(movingIndex) { if (movingIndex != null) runCatching { moveFocus.requestFocus() } }

    // Always scroll to top (current song) when index changes or userQueue gains items
    LaunchedEffect(currentIndex, userQueue.size) {
        listState.animateScrollToItem(0)
    }
    // Shifted up a touch per user ("move up next a little up").
    Column(modifier = Modifier.fillMaxSize().offset(y = (-14).dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Up Next", style = TextStyle(fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.Medium, shadow = QueueTextShadow))
            if (movingIndex != null) Text("Hold OK to drop", fontSize = 10.sp, color = Color(0xFF888888))
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Guest queue FIRST (user bug 2026-12-11: "showing another song in up next" —
            // guest/userQueue songs play BEFORE the main-queue next song (advanceQueue takes
            // userQueue first), so the panel's first row must be the guest song, not buried
            // below the whole main queue. Main-queue rows follow below.
            if (userQueue.isNotEmpty()) {
                item {
                    Text("Guest Queue", fontSize = 10.sp, color = com.applemusicktv.data.AccentStore.currentColor(), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                }
                items(userQueue.size, key = { "uq_${userQueue[it].id}_$it" }) { idx ->
                    val song = userQueue[idx]
                    com.applemusicktv.ui.components.AmClickBox(
                        onClick = { onSelectUserQueue(idx) },
                        shape = RoundedCornerShape(6.dp),
                        containerColor = com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.08f), focusedColor = com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.15f),
                        focusedScale = 1.02f,
                        modifier = Modifier.fillMaxWidth().let { m ->
                            if (leftFocus != null) m.focusProperties { left = leftFocus } else m
                        },
                    ) {
                        QueueRow(song = song, trailing = song.durationFormatted, moving = false, guest = true)
                    }
                }
            }
            val visibleQueue = queue.drop(currentIndex + 1)
            items(visibleQueue.size, key = { rel -> "${queue.getOrNull(currentIndex + 1 + rel)?.id}_${currentIndex + 1 + rel}" }) { rel ->
                // visibleQueue[rel] == queue[currentIndex + 1 + rel]. The +1 was missing,
                // so tapping a row played the track before it.
                val idx = currentIndex + 1 + rel
                val song = visibleQueue[rel]
                val isCurrent = false
                val isMoving = idx == movingIndex
                // onPreviewKeyEvent intercepts D-pad BEFORE Compose's focus search — otherwise Up at
                // the top row escapes to the nav bar instead of moving the song. focusRequester keeps
                // the handler on the row as it re-keys on each reorder.
                // Pickup/drop state machine (user bug 2026-12-11: "hold OK to drop doesn't work,
                // holding down in queue doesn't work"). Root causes in the old handler: (1) the
                // pickup hold's own KeyUp reached AmClickBox.onClick, whose toggle-off cancelled
                // the move instantly; (2) key-repeat KeyDowns from holding OK hit the drop branch
                // immediately. Now: long-press (450ms) picks up; that hold's repeats/KeyUp are
                // swallowed while pickupHeld; a FRESH press drops on its KeyUp (consumed, so no
                // click-through select). Touch path mirrors it via onLongClick/onClick + pickupHeld.
                var pressJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                var longFired by remember { mutableStateOf(false) }
                var dropArmed by remember { mutableStateOf(false) }
                fun centerKey(k: Key) = k == Key.Enter || k == Key.DirectionCenter
                val movingMod = if (isMoving) Modifier.focusRequester(moveFocus).onPreviewKeyEvent { event ->
                    val k = event.key
                    when {
                        k == Key.DirectionUp || k == Key.DirectionDown -> {
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            if (k == Key.DirectionUp) {
                                val target = (movingIndex!! - 1).coerceAtLeast(currentIndex + 1)
                                if (target != movingIndex) { onMove(movingIndex!!, target); movingIndex = target }
                            } else {
                                val target = (movingIndex!! + 1).coerceAtMost(queue.lastIndex)
                                if (target != movingIndex) { onMove(movingIndex!!, target); movingIndex = target }
                            }
                            true
                        }
                        centerKey(k) -> when (event.type) {
                            KeyEventType.KeyDown -> { if (!pickupHeld) dropArmed = true; true }
                            else -> when {
                                dropArmed -> { dropArmed = false; movingIndex = null; true }
                                pickupHeld -> { pickupHeld = false; longFired = false; true }
                                else -> false
                            }
                        }
                        k == Key.Back && event.type == KeyEventType.KeyDown -> { movingIndex = null; true }
                        else -> false
                    }
                } else Modifier.onPreviewKeyEvent { event ->
                    if (!centerKey(event.key)) return@onPreviewKeyEvent false
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            if (pressJob == null) {
                                pressJob = queueScope.launch {
                                    kotlinx.coroutines.delay(450)
                                    pickupHeld = true; longFired = true; movingIndex = idx
                                }
                            }
                            false
                        }
                        else -> {
                            pressJob?.cancel(); pressJob = null
                            if (longFired) { longFired = false; true } else false
                        }
                    }
                }
                com.applemusicktv.ui.components.AmClickBox(
                    onClick = {
                        when {
                            movingIndex == idx && pickupHeld -> pickupHeld = false // touch pickup release: stay picked up
                            movingIndex == idx -> movingIndex = null                // touch tap on moving row: drop
                            else -> onSelect(idx)
                        }
                    },
                    onLongClick = { pickupHeld = true; movingIndex = idx },
                    shape = RoundedCornerShape(6.dp),
                    containerColor = when { isMoving -> com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.27f); isCurrent -> Color(0x26FFFFFF); else -> Color.Transparent },
                    focusedColor = if (isMoving) com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.33f) else Color(0x33FFFFFF),
                    focusedScale = 1.02f,
                    modifier = Modifier.fillMaxWidth().then(movingMod).let { m ->
                        if (leftFocus != null) m.focusProperties { left = leftFocus } else m
                    },
                ) {
                    QueueRow(song = song, trailing = song.durationFormatted, moving = isMoving)
                }
            }
        }
    }
}

/**
 * One queue row (Apple-style): album thumbnail · title + artist · trailing (duration). No index
 * number — the thumbnail carries identity. While [moving], the thumbnail is replaced by a red drag
 * handle (⠿) so you see which song you're repositioning. [guest] tints the handle/accent red.
 */
@Composable
private fun QueueRow(song: com.applemusicktv.data.model.Song, trailing: String, moving: Boolean, guest: Boolean = false) {
    Row(
        Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(8.dp))
                .background(if (moving) com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.20f) else Color(0x1AFFFFFF)),
            contentAlignment = Alignment.Center,
        ) {
            if (moving) {
                Text("⠿", fontSize = 18.sp, color = com.applemusicktv.data.AccentStore.currentColor())
            } else {
                AsyncImage(
                    model = song.artworkUrl(96),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (guest) Box(
                    Modifier.align(Alignment.TopStart).padding(3.dp).size(7.dp)
                        .clip(RoundedCornerShape(4.dp)).background(com.applemusicktv.data.AccentStore.currentColor()),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                song.title + if (song.isMusicVideo) " (MV)" else "",
                style = TextStyle(fontSize = 14.sp, color = Color.White, shadow = QueueTextShadow, fontWeight = FontWeight.Medium),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                song.artistName,
                style = TextStyle(fontSize = 12.sp, color = Color(0xFFB8B8B8), shadow = QueueTextShadow),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(trailing, style = TextStyle(fontSize = 12.sp, color = Color(0xFF9A9A9A), shadow = QueueTextShadow))
    }
}

/** "Off" / "5 min" / "1 h" / "2 h" for a screensaver timeout in minutes. */
internal fun screensaverLabel(min: Int): String = when {
    min <= 0    -> "Off"
    min % 60 == 0 -> "${min / 60} h"
    else        -> "$min min"
}

private enum class TransportIcon { Play, Pause, Prev, Next, Panel }

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun TransportButton(
    icon: TransportIcon,
    onClick: () -> Unit,
    large: Boolean = false,
    loading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val btnSize = if (large) 64.dp else 54.dp
    // SF Symbols sit inside an optical bounding box (~30% padding), so they render smaller than the
    // old edge-to-edge Canvas glyphs at the same size — bump to compensate and read as Apple-sized.
    // forward.fill/backward.fill pad even more than play.fill, so the non-large size is generous.
    val canvasSize = if (large) 34.dp else 31.dp
    AmClickBox(
        onClick = onClick,
        shape  = RoundedCornerShape(12.dp),
        containerColor = Color.Transparent,
        focusedColor = Color(0x22FFFFFF),
        focusedScale = 1.10f,
        modifier = modifier.size(btnSize),
    ) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            // Spinning ring while the track decrypts. Only composed when loading, so it
            // costs nothing during normal playback.
            if (loading) {
                val spin = rememberInfiniteTransition(label = "spin")
                val angle by spin.animateFloat(
                    0f, 360f,
                    infiniteRepeatable(tween(900, easing = LinearEasing), AnimRepeatMode.Restart),
                    label = "spinAngle",
                )
                // Rotate a layer rather than re-issuing drawArc with a new startAngle
                // each frame: the arc geometry is then rasterised once and the spin is
                // a matrix transform, which the Fire TV GPU does for free.
                Canvas(
                    Modifier.size(btnSize * 0.82f).graphicsLayer { rotationZ = angle },
                ) {
                    val sw = if (large) 3f.dp.toPx() else 2.2f.dp.toPx()
                    val inset = sw / 2f
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw)
                    val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                    drawArc(
                        color = Color.White.copy(alpha = 0.22f),
                        startAngle = 0f, sweepAngle = 360f, useCenter = false,
                        topLeft = topLeft, size = arcSize,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = Color.White,
                        startAngle = 0f, sweepAngle = 90f, useCenter = false,
                        topLeft = topLeft, size = arcSize,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = StrokeCap.Round),
                    )
                }
            }
            val color = if (loading) Color.White.copy(alpha = 0.45f) else Color.White
            // SF Symbol transport glyphs (same set as the rest of the app).
            val glyph = when (icon) {
                TransportIcon.Play  -> com.applemusicktv.ui.components.Glyph.PLAY
                TransportIcon.Pause -> com.applemusicktv.ui.components.Glyph.PAUSE
                TransportIcon.Prev  -> com.applemusicktv.ui.components.Glyph.PREV
                TransportIcon.Next  -> com.applemusicktv.ui.components.Glyph.NEXT
                TransportIcon.Panel -> com.applemusicktv.ui.components.Glyph.QUEUE
            }
            com.applemusicktv.ui.components.Icon(glyph, size = canvasSize, color = color)
        }
    }
}


@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NpMenuItem(
    label: String,
    modifier: Modifier = Modifier,
    icon: com.applemusicktv.ui.components.Glyph? = null,
    checked: Boolean = false,
    onClick: () -> Unit,
) {
    AmClickBox(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        containerColor = Color.Transparent, focusedColor = Color(0xFF2E2E30),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(Modifier.width(24.dp), contentAlignment = Alignment.CenterStart) {
                    com.applemusicktv.ui.components.Icon(icon, size = 16.dp, color = Color(0xFFC0C0C4))
                }
            }
            Text(label, fontSize = 13.5.sp, color = Color.White, modifier = Modifier.weight(1f))
            if (checked) com.applemusicktv.ui.components.Icon(
                com.applemusicktv.ui.components.Glyph.CHECK, size = 14.dp, color = com.applemusicktv.data.AccentStore.currentColor())
        }
    }
}

/** Hairline section divider for the ⋯ menu — inset from the edges, Apple-style. */
@Composable
private fun NpMenuDivider() {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp)
            .height(1.dp).background(Color(0x14FFFFFF)),
    )
}

/**
 * Get Info — Apple-Music-style track detail sheet. Shows a live "Now Playing" badge (actual decoded
 * codec/bitrate/sample-rate/path from the player), then the song's metadata. Focus-trapped Dialog,
 * scrollable, D-pad dismiss on Back/OK.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun GetInfoDialog(
    song: com.applemusicktv.data.model.Song,
    playerVm: com.applemusicktv.ui.viewmodel.PlayerViewModel,
    onDismiss: () -> Unit,
) {
    val npState = playerVm.state.collectAsState().value
    val isActiveSong = npState.currentSong?.id == song.id
    val fmt = if (isActiveSong) runCatching { playerVm.player.audioFormat }.getOrNull() else null
    val standalone = npState.standaloneActive
    // Extra metadata (copyright / songwriters / label / release / ISRC) — fetched on open.
    val info = produceState<com.applemusicktv.data.model.SongInfo?>(initialValue = null, song.id) {
        value = runCatching { playerVm.songInfo(song.id) }.getOrNull()
    }.value
    // Spotify audio features (real analysed BPM/key/time signature) — proxy-mode only.
    val audioFeats = produceState<com.applemusicktv.data.network.AudioFeaturesDto?>(initialValue = null, song.id) {
        value = runCatching { playerVm.audioFeatures(song.id) }.getOrNull()
    }.value
    // Every rendition Apple offers for this track (native dispatch) — Atmos/Hi-Res/ALAC/AAC.
    val codecLabels = produceState(emptyList<String>(), song.id) {
        value = runCatching { playerVm.availableCodecLabels(song) }.getOrDefault(emptyList())
    }.value
    // Songwriters come free from the lyrics credits when THIS is the playing song.
    val writtenBy = if (isActiveSong) npState.lyricsCredits.filter { it.isNotBlank() } else emptyList()
    androidx.activity.compose.BackHandler(enabled = true) { onDismiss() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        // D-pad scroll: focus STARTS on the scroll container itself (not Done), and its
        // onKeyEvent scrolls the ScrollState on Up/Down — plain .focusable()+verticalScroll
        // never scrolled on the remote (no focus movement inside to drive it). At the bottom,
        // one more Down hands focus to Done so it stays reachable on a 1080p screen.
        val scrollState = rememberScrollState()
        val scrollScope = rememberCoroutineScope()
        val scrollFocus = remember { FocusRequester() }
        val doneFocus = remember { FocusRequester() }
        // requestFocus() throws (and runCatching swallows it) if it runs before the focusable is
        // attached — which is exactly what happened: focus stayed on Now Playing behind the dialog
        // and the remote looked dead. Retry across a few frames until it actually lands.
        LaunchedEffect(Unit) {
            repeat(20) {
                if (runCatching { scrollFocus.requestFocus() }.isSuccess) return@LaunchedEffect
                kotlinx.coroutines.delay(16)
            }
        }
        Column(
            Modifier.width(360.dp).heightIn(max = 520.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1C1E))
                .focusRequester(scrollFocus).focusable()
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false
                    else when (event.key) {
                        Key.DirectionDown -> {
                            if (scrollState.canScrollForward) {
                                scrollScope.launch { scrollState.animateScrollBy(260f) }; true
                            } else { runCatching { doneFocus.requestFocus() }; true }
                        }
                        Key.DirectionUp -> {
                            if (scrollState.canScrollBackward) {
                                scrollScope.launch { scrollState.animateScrollBy(-260f) }; true
                            } else false
                        }
                        else -> false
                    }
                }
                .padding(16.dp).verticalScroll(scrollState),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (song.artworkUrl != null) AsyncImage(
                    model = song.artworkUrl(128), contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)),
                )
                Column(Modifier.weight(1f)) {
                    Text(song.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(song.artistName, fontSize = 12.sp, color = com.applemusicktv.data.AccentStore.currentColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (song.albumName.isNotBlank()) Text(song.albumName, fontSize = 11.sp, color = Color(0xFF9A9A9E), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(12.dp))
            // Live playback badge — the honest decoded stream (AAC via ctrp is the ceiling on this app).
            // Only shown for the track that is actually playing; a list item has no live format to report.
            if (isActiveSong) {
                GetInfoSection("NOW PLAYING")
                val codec = when {
                    fmt?.sampleMimeType?.contains("mp4a") == true || fmt?.sampleMimeType?.contains("aac") == true -> "AAC"
                    fmt?.sampleMimeType != null -> fmt.sampleMimeType!!.substringAfter('/').uppercase()
                    else -> "—"
                }
                // playQueueItem doesn't reset standaloneActive at selection time — it's only
                // flipped once buildStandaloneSource() resolves, which for a cold on-device/
                // native-lossless decrypt can take several seconds (up to 60s with "load
                // highest quality first" on). Until then this still held whatever the PREVIOUS
                // track's source was, which for most people defaults false → "Server (proxy)"
                // shown on every track open, even ones that end up playing on-device. Show an
                // honest "Resolving…" during that window instead of guessing.
                GetInfoRow("Source", when {
                    npState.isLoading -> "Resolving…"
                    // standaloneActive alone doesn't mean native lossless/Atmos — a failed
                    // native acquire falls back to on-device Widevine/MUT AAC decrypt, which
                    // is ALSO "standalone". servedCodec is only ever non-empty for a real
                    // lossless/Atmos audio track (set from the same eac3/eac3-joc/flac/alac
                    // format check that drives the quality badge), so it's the actual signal
                    // for which of the two this track landed on.
                    standalone && npState.servedCodec.isNotEmpty() -> "On-device (Lossless/Atmos)"
                    standalone -> "On-device (MUT Fallback)"
                    else -> "Server (proxy)"
                })
                GetInfoRow("Codec", codec)
                if ((fmt?.bitrate ?: -1) > 0) GetInfoRow("Bitrate", "${fmt!!.bitrate / 1000} kbps")
                if ((fmt?.sampleRate ?: -1) > 0) GetInfoRow("Sample rate", "${fmt!!.sampleRate} Hz")
                if ((fmt?.channelCount ?: -1) > 0) GetInfoRow("Channels", if (fmt!!.channelCount == 2) "Stereo" else "${fmt.channelCount}")
                Spacer(Modifier.height(14.dp))
            }
            GetInfoSection("AVAILABLE QUALITIES")
            if (codecLabels.isEmpty()) {
                GetInfoRow("Renditions", "—")
            } else {
                codecLabels.forEach { GetInfoRow("•", it) }
            }
            Spacer(Modifier.height(14.dp))
            GetInfoSection("TRACK")
            GetInfoRow("Duration", song.durationFormatted)
            audioFeats?.let { f ->
                val parts = listOfNotNull(
                    f.bpm?.let { "${it.toInt()} BPM" },
                    f.key?.let { "key $it" },
                    f.timeSignature?.let { "$it/4" },
                )
                if (parts.isNotEmpty()) GetInfoRow("BPM · Key · Time sig", parts.joinToString(" · "))
            }
            if (song.genreNames.isNotEmpty()) GetInfoRow("Genre", song.genreNames.joinToString(", "))
            song.trackNumber?.let { GetInfoRow("Track", "$it") }
            info?.releaseDate?.takeIf { it.isNotBlank() }?.let { GetInfoRow("Released", it) }
            info?.contentRating?.takeIf { it == "explicit" }?.let { GetInfoRow("Rating", "Explicit") }
            // Lyrics provenance: which source actually produced the loaded lines, plus the
            // Spicy footer properties (origin/maker/uploader) when present.
            val lyricsLabel = when (npState.lyricsActualSource) {
                "spicy" -> "Spicy Lyrics"
                "apple" -> "Apple Music"
                "lrclib" -> "lrclib"
                "lrclib-plain" -> "lrclib (plain)"
                "machine" -> "Machine translation"
                else -> if (song.hasLyrics) "Available" else "—"
            }
            GetInfoRow("Lyrics", if (song.hasLyrics || npState.lyrics.isNotEmpty()) lyricsLabel else "—")
            npState.lyricsOrigin?.takeIf { it.isNotBlank() }?.let { GetInfoRow("Lyrics origin", it) }
            npState.lyricsMaker?.name?.takeIf { it.isNotBlank() }?.let { GetInfoRow("Lyrics maker", it) }
            npState.lyricsUploader?.name?.takeIf { it.isNotBlank() }?.let { GetInfoRow("Lyrics uploader", it) }
            Spacer(Modifier.height(14.dp))
            // Songwriters / composer / label / copyright — the credits the user asked for.
            val composer = info?.composer?.takeIf { it.isNotBlank() }
            if (writtenBy.isNotEmpty() || composer != null || info?.recordLabel != null || info?.copyright != null || info?.isrc != null) {
                GetInfoSection("CREDITS")
                writtenBy.forEach { GetInfoRow("Written by", it) }
                if (composer != null && writtenBy.isEmpty()) GetInfoRow("Composer", composer)
                info?.recordLabel?.takeIf { it.isNotBlank() }?.let { GetInfoRow("Label", it) }
                info?.isrc?.takeIf { it.isNotBlank() }?.let { GetInfoRow("ISRC", it) }
                info?.copyright?.takeIf { it.isNotBlank() }?.let {
                    // Copyright can be long — give it its own full-width line rather than a cramped row.
                    Spacer(Modifier.height(4.dp))
                    Text(it, fontSize = 11.sp, color = Color(0xFF7A7A7E), lineHeight = 15.sp)
                }
                Spacer(Modifier.height(14.dp))
            }
            GetInfoSection("TECHNICAL")
            GetInfoRow("ID", song.id)
            Spacer(Modifier.height(18.dp))
            AmClickBox(
                onClick = onDismiss, shape = RoundedCornerShape(10.dp),
                containerColor = Color(0xFF2A2A2C), focusedColor = Color(0xFF3A3A3C),
                modifier = Modifier.fillMaxWidth().focusRequester(doneFocus),
            ) { Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), Alignment.Center) {
                Text("Done", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
            } }
        }
    }
}

@Composable
private fun GetInfoSection(title: String) {
    Text(title, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF7A7A7E),
        letterSpacing = 1.2.sp, modifier = Modifier.padding(bottom = 5.dp))
}

@Composable
private fun GetInfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 12.sp, color = Color(0xFF9A9A9E))
        Text(value, fontSize = 12.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 16.dp))
    }
}

/** Compact icon-only toggle for the ⋯ menu's top strip. Filled red when [active], else neutral. */
/**
 * "Mixing" indicator shown while an AutoMix beat-matched transition runs: a small pill under the
 * artist line whose wand glyph + label glow-pulse (alpha ~0.55↔1, scale ~1↔1.06, 900ms loop).
 * Deliberately cheap — one graphicsLayer, no progress ring, no percentage. Static when the user
 * has Reduce Motion on.
 */
@Composable
private fun MixingPill(reduceMotion: Boolean, fade: Float = 1f) {
    val transition = rememberInfiniteTransition(label = "mixingPill")
    // Start mid-pulse (0.5) not at 0: mounting at pulse=0 made the first frames jump
    // (scale 1.00→ growing + alpha fade-in together read as a font-size/spacing pop).
    // LinearEasing: FastOutSlowIn's velocity snap at each reverse point also showed
    // as a one-frame size jump.
    val pulse by transition.animateFloat(
        initialValue = if (reduceMotion) 1f else 0.5f,
        targetValue = if (reduceMotion) 1f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = androidx.compose.animation.core.LinearEasing),
            repeatMode = AnimRepeatMode.Reverse,
        ),
        label = "mixingPulse",
    )
    val alpha = fade * (if (reduceMotion) 0.9f else 0.55f + 0.45f * pulse)
    // Entrance scale rides the fade (0.90 -> 1.00) so the pill grows in smoothly instead of
    // popping at full size; the pulse multiplies on top of it.
    val entranceScale = if (reduceMotion) 1f else 0.9f + 0.1f * fade
    val scale = (if (reduceMotion) 1f else 1f + 0.06f * pulse) * entranceScale
    // graphicsLayer OUTERMOST with clip=false: the pulse is pure draw-time scaling of the
    // whole pill (bg + icon + text) — layout size never changes, so no re-measure and the
    // 1.06x overflow draws into the wrapper's headroom instead of clipping/reflowing text.
    Row(
        modifier = Modifier
            .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale; clip = false }
            .clip(RoundedCornerShape(50))
            .background(Color(0x26FFFFFF))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        com.applemusicktv.ui.components.Icon(Glyph.WAND_RAYS, size = 14.dp, color = Color.White)
        // Descender headroom (user, live): the 26dp slot was EXACTLY the pill height
        // (16sp line + 5dp×2 padding), so the "g" clipped at the slot/pill edge despite
        // font padding. Slot is now 34dp with 6dp padding and an 18sp line — the pill
        // (~30dp) floats with spare room on every side, still zero layout shift.
        Text(
            "Mixing", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
            lineHeight = 18.sp,
            style = androidx.compose.ui.text.TextStyle(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = true)),
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
/**
 * One button of the bottom-right Lyrics/Queue switcher: small, borderless. The active view's button
 * is a filled light tile with a dark glyph; the inactive one is a dim ghost glyph on nothing. Focus
 * neighbours are explicit (see the switcher block) so the D-pad chain is Next → switcher → ⋯ and
 * never falls into the lyrics panel.
 */
@Composable
private fun NpSwitchButton(
    glyph: Glyph,
    active: Boolean,
    focus: FocusRequester,
    leftFocus: FocusRequester? = null,
    rightFocus: FocusRequester? = null,
    onClick: () -> Unit,
) {
    AmClickBox(
        onClick = onClick,
        modifier = Modifier.size(36.dp).focusRequester(focus)
            .focusProperties {
                if (leftFocus != null) left = leftFocus
                if (rightFocus != null) right = rightFocus
            },
        shape = RoundedCornerShape(12.dp),
        // Active = filled light tile (selected, like Apple's); inactive = nothing (just the dim glyph).
        containerColor = if (active) Color(0x4DFFFFFF) else Color.Transparent,
        focusedColor = if (active) Color(0x66FFFFFF) else Color(0x29FFFFFF),
        focusedScale = 1.08f,
    ) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            com.applemusicktv.ui.components.Icon(
                glyph, size = 17.dp,
                // Dark glyph on the light active tile; dim white ghost when inactive.
                color = if (active) Color(0xFF17171A) else Color(0x8CFFFFFF),
            )
        }
    }
}

@Composable
private fun NpToggleIcon(
    glyph: com.applemusicktv.ui.components.Glyph,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    AmClickBox(
        onClick = onClick,
        // Height fixed; width comes from the caller's weight(1f) so the 4 icons fill the menu
        // row evenly (wider tiles) instead of sitting as small squares with dead space.
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(10.dp),
        containerColor = if (active) com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.20f) else Color(0xFF2A2A2C),
        // Highlight must READ when focused (user: the Sing toggle looked unchanged when
        // highlighted vs the other buttons) — brighter step up from containerColor both states.
        focusedColor = if (active) com.applemusicktv.data.AccentStore.currentColor().copy(alpha=0.66f) else Color(0xFF5E5E6B),
        focusedScale = 1.06f,
    ) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            com.applemusicktv.ui.components.Icon(
                glyph, size = 18.dp,
                color = if (active) com.applemusicktv.data.AccentStore.currentColor() else Color.White,
            )
        }
    }
}

@Composable
private fun MarqueeText(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 16.sp,
    fontWeight: FontWeight = FontWeight.Normal,
    color: Color = Color.White,
    /** Tracking is size-specific: large text reads too loose at 0, so tighten it. */
    letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    /** When false the text never ping-pong scrolls; a long string ellipsizes instead. */
    scroll: Boolean = true,
) {
    val scrollState = rememberScrollState()
    var overflows by remember(text) { mutableStateOf(false) }
    var measured  by remember(text) { mutableStateOf(false) }
    // Ping-pong: glide left→right to reveal the tail, pause, then glide back right→left — smooth
    // both ways, no fade-and-jump. Ease-in-out easing softens each turnaround.
    LaunchedEffect(text, overflows) {
        if (!overflows || !scroll) return@LaunchedEffect
        val ease = androidx.compose.animation.core.CubicBezierEasing(0.4f, 0f, 0.6f, 1f)
        scrollState.scrollTo(0)
        while (true) {
            kotlinx.coroutines.delay(1400)
            scrollState.animateScrollTo(scrollState.maxValue, androidx.compose.animation.core.tween(6000, easing = ease))
            kotlinx.coroutines.delay(1400)
            scrollState.animateScrollTo(0, androidx.compose.animation.core.tween(6000, easing = ease))
        }
    }
    Box(
        modifier = modifier.clipToBounds().then(
            // When the text is scrolling, dissolve it at BOTH edges instead of hard-cutting.
            if (overflows) Modifier
                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val w = size.width
                    val edge = 22f
                    // Only fade the LEFT edge once the text has actually scrolled off it —
                    // at rest (start of the title) the first letters must be fully solid.
                    val leftFade = if (scrollState.value > 2) Color.Transparent else Color.Black
                    val rightFade = if (scrollState.value < scrollState.maxValue - 2) Color.Transparent else Color.Black
                    drawRect(
                        Brush.horizontalGradient(
                            0f to leftFade,
                            (edge / w).coerceIn(0f, 0.5f) to Color.Black,
                            (1f - edge / w).coerceIn(0.5f, 1f) to Color.Black,
                            1f to rightFade,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(fontSize = fontSize, fontWeight = fontWeight, color = color,
                letterSpacing = letterSpacing,
                // Softer drop shadow: a hard dark offset read jagged on this panel. Lower alpha, no
                // y-offset, wider blur → a smooth halo for legibility instead of a crisp edge.
                shadow = Shadow(color = Color.Black.copy(alpha = 0.55f), offset = androidx.compose.ui.geometry.Offset(0f, 0f), blurRadius = 20f)),
            maxLines = 1, softWrap = false,
            textAlign = if (overflows) androidx.compose.ui.text.style.TextAlign.Start else androidx.compose.ui.text.style.TextAlign.Center,
            overflow = if (overflows) androidx.compose.ui.text.style.TextOverflow.Visible else androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = if (overflows)
                Modifier.horizontalScroll(scrollState, enabled = false)
            else
                Modifier.fillMaxWidth(),
            onTextLayout = { result ->
                if (!measured) { measured = true; overflows = scroll && result.didOverflowWidth }
            },
        )
    }
}

private fun formatMs(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
