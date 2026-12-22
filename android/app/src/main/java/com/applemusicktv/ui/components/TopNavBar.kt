package com.applemusicktv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import kotlin.math.pow
import com.applemusicktv.ui.navigation.TopNavTab
import com.applemusicktv.ui.components.Glyph
import com.applemusicktv.ui.components.Icon

/** Beat-reactive 3-bar equalizer beside the Now Playing tab. A gentle per-bar wobble keeps it alive
 *  between beats; the live [BeatAnalyzer] energy punches all three up on each beat (Apple-style). */
@Composable
private fun EqBars(beatAnalyzer: com.applemusicktv.media.BeatAnalyzer?) {
    val energy by (beatAnalyzer?.energy?.collectAsState() ?: remember { mutableStateOf(0f) })
    // Sensitivity: bass-onset energy peaks low, so lift small values (gamma < 1) and add gain
    // before clamping — a quiet beat should still visibly punch the bars.
    val sens = (energy.coerceIn(0f, 1f).pow(0.55f) * 1.6f).coerceIn(0f, 1f)
    // Snappy attack, graceful fall.
    val punch by animateFloatAsState(sens, tween(55, easing = LinearEasing), label = "eqPunch")
    val inf = rememberInfiniteTransition(label = "eq")
    val w1 by inf.animateFloat(0.30f, 0.70f, infiniteRepeatable(tween(430, easing = LinearEasing), RepeatMode.Reverse), label = "w1")
    val w2 by inf.animateFloat(0.65f, 0.28f, infiniteRepeatable(tween(310, easing = LinearEasing), RepeatMode.Reverse), label = "w2")
    val w3 by inf.animateFloat(0.38f, 0.72f, infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse), label = "w3")
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(12.dp)) {
        listOf(w1, w2, w3).forEach { wob ->
            val frac = (wob * 0.28f + punch * 0.9f).coerceIn(0.18f, 1f)
            Box(Modifier.width(2.dp).fillMaxHeight(frac).clip(RoundedCornerShape(1.dp)).background(com.applemusicktv.data.AccentStore.currentColor()))
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun TopNavBar(
    selected: TopNavTab,
    onSelect: (TopNavTab) -> Unit,
    isPlaying: Boolean = false,
    updateAvailable: Boolean = false,
    beatAnalyzer: com.applemusicktv.media.BeatAnalyzer? = null,
    /** Auto-hide the bar (fade to 0 until focused). True ONLY on the actual Now Playing route —
     *  which covers lyrics + fullscreen video too. Route-based, NOT selectedTab-based: detail
     *  routes (album/artist) don't update selectedTab, so keying off `selected==NowPlaying` used to
     *  keep the bar hidden on an album opened from Now Playing. */
    autoHide: Boolean = false,
    /** Touch reveal: a tap on the top strip of Now Playing sets this so the bar shows (and its tabs
     *  become tappable) even with no D-pad focus. Auto-clears on the caller's side. */
    forceVisible: Boolean = false,
    onAccountClick: (() -> Unit)? = null,
    /** Accent dot on the account icon — a native (on-device) session exists. */
    accountBadge: Boolean = false,
    modifier: Modifier = Modifier,
) {
    // Apple's tab set: Home / New / Videos / Radio / Library / Search / Now Playing / Dev.
    val tabs = listOf(TopNavTab.ListenNow, TopNavTab.Browse, TopNavTab.Videos, TopNavTab.Radio,
               TopNavTab.Library, TopNavTab.Search, TopNavTab.NowPlaying, TopNavTab.Dev)
    fun labelFor(tab: TopNavTab): String = when (tab) {
        TopNavTab.ListenNow -> "Home"
        TopNavTab.Browse    -> "New"
        else -> tab.label
    }
    var isFocused by remember { mutableStateOf(false) }
    // When the Now Playing screen is up, ANY upward entry into the nav bar (from the
    // ··· button, transport row, lyrics, etc.) must land on the Now Playing tab, not
    // whichever tab sits nearest the pressed control.
    val npTabFocus = remember { FocusRequester() }
    val alpha by animateFloatAsState(
        targetValue = if (autoHide && !isFocused && !forceVisible) 0f else 1f,
        animationSpec = tween(500),
        label = "navBarAlpha"
    )

    Box(
        modifier = modifier
            .onFocusChanged { isFocused = it.hasFocus }
            .focusProperties {
                enter = { if (selected == TopNavTab.NowPlaying) npTabFocus else FocusRequester.Default }
            }
            .graphicsLayer { this.alpha = alpha }
            .fillMaxWidth()
            // Apple-style: no hard black strip. A top-weighted scrim keeps the pill legible at the
            // very top, then fades to transparent so the page's artwork colour bleeds up behind and
            // below the floating pill (more colour pop, still dark). Real blur is unavailable here
            // (RenderEffect blur is API 31+, no-op on this SDK-30 box), so the gradient carries it.
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to Color(0x99000000),
                0.5f to Color(0x2E000000),
                1f to Color.Transparent))
            .padding(top = 10.dp, bottom = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape  = RoundedCornerShape(50),
            // Liquid-glass pill: translucent enough that the page's colour shows through (no real
            // blur on SDK-30, so the low opacity + the white top sheen below carry the glass look).
            colors = SurfaceDefaults.colors(containerColor = Color(0xA61C1C1E)),
        ) {
            // One floating pill that TRAVELS between tabs (measured position+width, animated with
            // an overshoot easing) instead of each tab crossfading its own background in place —
            // matches the reference motion model: the indicator slides and resizes to the newly
            // selected tab rather than each tab fading independently.
            val tabRects = remember { mutableStateMapOf<TopNavTab, androidx.compose.ui.geometry.Rect>() }
            val selectedRect = tabRects[selected]
            val pillX by animateFloatAsState(
                selectedRect?.left ?: 0f,
                animationSpec = tween(390, easing = CubicBezierEasing(0.22f, 1.18f, 0.36f, 1f)),
                label = "pillX",
            )
            val pillWidth by animateFloatAsState(
                selectedRect?.width ?: 0f,
                animationSpec = tween(390, easing = CubicBezierEasing(0.22f, 1.18f, 0.36f, 1f)),
                label = "pillWidth",
            )
            Box {
                if (selectedRect != null) {
                    Box(
                        Modifier
                            .offset { IntOffset(pillX.toInt(), 0) }
                            .width(with(LocalDensity.current) { pillWidth.toDp() })
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(50))
                            .background(Color.White),
                    )
                }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to Color(0x14FFFFFF), 0.5f to Color.Transparent))
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                tabs.forEach { tab ->
                    val isSelected = tab == selected
                    // The floating pill above now carries the white background — this tab's own
                    // background is only the focus-ring grey (when focused but not the pill target).
                    val textColor by animateColorAsState(
                        if (isSelected) Color.Black else Color(0xFF9A9A9A), tween(180))

                    // Foundation clickable (not a tv Surface) so a TOUCH TAP selects the tab as well
                    // as a D-pad press; it stays focusable, so remote nav + npTabFocus still work.
                    var tabFocused by remember { mutableStateOf(false) }
                    val tabBg = if (tabFocused && !isSelected) Color(0xFF2C2C2E) else Color.Transparent
                    Box(
                        modifier = (if (tab == TopNavTab.NowPlaying) Modifier.focusRequester(npTabFocus) else Modifier)
                            .onGloballyPositioned { coords ->
                                tabRects[tab] = coords.boundsInParent()
                            }
                            .onFocusChanged { tabFocused = it.isFocused }
                            .clip(RoundedCornerShape(50))
                            .background(tabBg)
                            .clickable { onSelect(tab) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (tab == TopNavTab.Dev) {
                                // Settings tab is a gear (with a badge when an update is available).
                                Icon(
                                    if (updateAvailable) Glyph.GEAR_BADGE else Glyph.GEAR,
                                    size = 18.dp, color = textColor,
                                )
                            } else {
                                Text(
                                    text       = labelFor(tab),
                                    fontSize   = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    letterSpacing = if (isSelected) (-0.1).sp else 0.sp,
                                    color      = textColor,
                                )
                            }
                            if (tab == TopNavTab.NowPlaying && isPlaying && !isSelected) {
                                EqBars(beatAnalyzer)
                            }
                        }
                    }
                }
                if (onAccountClick != null) {
                    // Same pill/focus language as the tabs: focus lifts the icon to white on the
                    // focused surface (was a fixed grey with no focus affordance at all).
                    var accountFocused by remember { mutableStateOf(false) }
                    val accountBg = if (accountFocused) Color(0xFF2C2C2E) else Color.Transparent
                    // Icon stays the same grey as the tab labels; only the surround pill highlights on focus.
                    val accountFg = Color(0xFF9A9A9A)
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(accountBg)
                            .onFocusChanged { accountFocused = it.isFocused }
                            .clickable { onAccountClick() }
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(Glyph.PERSON, size = 18.dp, color = accountFg)
                            if (accountBadge) {
                                Box(
                                    Modifier.offset(x = 3.dp, y = (-3).dp)
                                        .size(6.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(com.applemusicktv.data.AccentStore.currentColor()),
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }
}
