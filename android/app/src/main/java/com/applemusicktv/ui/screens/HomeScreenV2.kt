package com.applemusicktv.ui.screens

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.*
import com.applemusicktv.data.model.Album
import com.applemusicktv.ui.components.AmCard
import com.applemusicktv.ui.components.SectionHeader
import com.applemusicktv.ui.theme.AmTokens
import com.applemusicktv.ui.viewmodel.HomeSection
import com.applemusicktv.ui.viewmodel.HomeViewModel
import com.applemusicktv.ui.viewmodel.PlayerViewModel

/**
 * v2 UI-overhaul — Phase 2 flagship: Home rebuilt on [AmCard] / [SectionHeader] against [AmTokens],
 * to match Apple Music's own shelf grammar. **Selected only when the New-UI flag is on** (Dev →
 * Interface → New UI); flag off keeps [HomeScreen] untouched, so this is fully revertible.
 *
 * Same data, same [HomeViewModel], same click routing as [HomeScreen] — this only changes how it
 * looks. Ambient wash / parallax / shared-element motion are later phases; this is cards + shelves.
 */
@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun HomeScreenV2(
    playerVm: PlayerViewModel,
    onAlbumClick: (String) -> Unit = {},
    onPlaylistClick: (id: String, name: String, artworkUrl: String) -> Unit = { _, _, _ -> },
    onCategoryClick: (String) -> Unit = {},
    vm: HomeViewModel = hiltViewModel(),
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsState()

    if (state.isLoading && state.sections.isEmpty()) {
        Box(modifier.fillMaxSize()) { com.applemusicktv.ui.components.ShelfSkeleton() }
        return
    }
    if (state.error != null) {
        Box(modifier.fillMaxSize(), Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(com.applemusicktv.util.tr("Could not connect to server", "无法连接到服务器"), color = Color(0xFFFF453A), fontSize = 16.sp)
                Text(state.error ?: "", color = Color(0xFF555555), fontSize = 12.sp)
                Spacer(Modifier.height(16.dp))
                com.applemusicktv.ui.components.AmClickBox(onClick = vm::load, containerColor = AmTokens.Color.Accent, focusedColor = AmTokens.Color.Accent) {
                    Text(com.applemusicktv.util.tr("Retry", "重试"), color = Color.White, modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp))
                }
            }
        }
        return
    }
    if (state.sections.isEmpty()) {
        Box(modifier.fillMaxSize(), Alignment.Center) {
            Text(com.applemusicktv.util.tr("No content — set your Music User Token", "暂无内容 — 请先设置 Music User Token"), color = Color(0xFF555555), fontSize = 14.sp)
        }
        return
    }

    // Start every fresh load scrolled to the TOP. Without pinning it, focus/bringIntoView could
    // land on the last shelf ("find your mood") and the list opened scrolled to the bottom.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(state.sections.firstOrNull()?.title) {
        if (state.sections.isNotEmpty()) listState.scrollToItem(0)
    }
    // D-pad focus scroll: keep the focused shelf anchored ~32% down the viewport instead of Compose's
    // default (which shoves the focused row hard to the top/bottom edge and snaps — the "weird scroll").
    // A steady anchor makes vertical remote nav smooth and predictable, Apple-TV style. Scoped to this
    // LazyColumn; the horizontal card rows reset to the default spec (see ShelfV2) so they're unchanged.
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides CenteredBringIntoViewSpec,
    ) {
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize().background(AmTokens.Color.Background),
            contentPadding = PaddingValues(top = 28.dp, bottom = 102.dp),
            verticalArrangement = Arrangement.spacedBy(AmTokens.Space.shelfGap),
        ) {
            if (state.needsRefresh) {
                item(key = "home_refresh_banner") { HomeRefreshBanner(isLoading = state.isLoading, onRefresh = vm::load) }
            }
            items(state.sections, key = { it.title }) { section ->
                ShelfV2(section, playerVm, onAlbumClick, onPlaylistClick, onCategoryClick)
            }
        }
    }
}

/** Anchors the focused item ~32% down the viewport so vertical D-pad scrolling is smooth, not edge-snapped. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val CenteredBringIntoViewSpec = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val target = (containerSize - size) * 0.32f
        val d = offset - target
        // Deadzone: moving horizontally between cards re-fires bringIntoView every frame as the focused
        // card's 1.06 scale animates (its rect grows/shifts), and the column chased it — that was the
        // "parabola" wobble. Ignore small corrections (focus-scale jitter) so the column only moves for
        // real row-to-row navigation, not while a card is just scaling in place.
        return if (kotlin.math.abs(d) < containerSize * 0.12f) 0f else d
    }
}

/** Minimal edge-scroll (Compose's default behaviour) — reset inside the horizontal card rows so only the
 *  vertical column gets the centered anchor. The framework's DefaultBringIntoViewSpec is internal. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val MinimalBringIntoViewSpec = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        // Deterministic rest position: anchor the focused card's LEADING edge at a fixed inset
        // (~24dp at 1080p width, expressed as a fraction so no density plumbing is needed).
        // The old edge-only spec rest offset depended on scroll path/direction, so arrowing
        // right then back landed cards (incl. the first) at different x positions.
        val target = containerSize * 0.025f
        val d = offset - target
        // Asymmetric deadzone: never let a card rest LEFT of the inset (the "first card clipped after
        // arrowing right then back" bug — the symmetric deadzone tolerated a negative offset). Keep
        // the rightward slack so arrowing stays smooth.
        return when {
            d < -size * 0.12f -> d        // clipped well past the inset → snap back into view
            d < size * 0.30f -> 0f        // small drift either side → leave it (smooth arrowing, no eager re-scroll)
            else -> d                     // far right → scroll to inset
        }
    }
}

/**
 * Shown atop Home when recommendations failed to load and only the non-personalized fallback is
 * present (MUT set). Clicking it re-runs the Home load. Hidden when there's no MUT (charts-only Home
 * is expected, not an error).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HomeRefreshBanner(isLoading: Boolean, onRefresh: () -> Unit) {
    // Local "I just pressed refresh" flag: load() doesn't flip state.isLoading when a cached feed is
    // already showing, so track the press ourselves and show a spinner. Clears when the refresh
    // finishes (needsRefresh flips → banner leaves) or after a bounded timeout as a safety.
    var pressed by remember { mutableStateOf(false) }
    val spinning = pressed || isLoading
    LaunchedEffect(pressed) {
        if (pressed) { kotlinx.coroutines.delay(8000); pressed = false }
    }
    com.applemusicktv.ui.components.AmClickBox(
        onClick = { if (!spinning) { pressed = true; onRefresh() } },
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        containerColor = Color(0x1AFF453A),
        focusedColor = Color(0x33FF453A),
        modifier = Modifier.padding(horizontal = AmTokens.Space.lg, vertical = 2.dp).fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(com.applemusicktv.util.tr("Oops — there was an issue loading your music", "加载推荐内容时出现问题"), color = Color.White, fontSize = 15.sp)
                Text(if (spinning) com.applemusicktv.util.tr("Refreshing…", "正在刷新…") else com.applemusicktv.util.tr("Showing charts for now. Select to try again.", "当前暂以排行榜替代，点击重试。"),
                    color = Color(0xB3FFFFFF), fontSize = 12.sp)
            }
            if (spinning) RefreshSpinner(Modifier.padding(start = 16.dp).size(18.dp))
            else Text(com.applemusicktv.util.tr("↻  Refresh", "↻  刷新"), color = Color(0xFFFF453A), fontSize = 15.sp, modifier = Modifier.padding(start = 16.dp))
        }
    }
}

/** Small rotating arc used while Home is refreshing. */
@Composable
private fun RefreshSpinner(modifier: Modifier = Modifier) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "refreshSpin")
    val angle by t.animateFloat(
        0f, 360f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(800, easing = androidx.compose.animation.core.LinearEasing)),
        label = "angle",
    )
    androidx.compose.foundation.Canvas(modifier) {
        drawArc(
            color = Color(0xFFFF453A),
            startAngle = angle, sweepAngle = 270f, useCenter = false,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f * density, cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ShelfV2(
    section: HomeSection,
    playerVm: PlayerViewModel,
    onAlbumClick: (String) -> Unit,
    onPlaylistClick: (id: String, name: String, artworkUrl: String) -> Unit,
    onCategoryClick: (String) -> Unit,
) {
    val open: (Album) -> Unit = { album ->
        val isSong = album.type == "songs"
        val isPlaylist = album.id.startsWith("pl.") || album.id.startsWith("p.")
        val isStation = album.id.startsWith("ra.")
        val isCategory = album.id.startsWith("ac-") || album.id.startsWith("c-") || album.id.startsWith("mr-")
        when {
            isSong     -> playerVm.playSong(album)
            isCategory -> onCategoryClick(album.id)
            isStation  -> playerVm.playStation(album.id, album.artworkUrl(600))
            isPlaylist -> onPlaylistClick(album.id, album.title, album.artworkUrl(500) ?: "")
            else       -> onAlbumClick(album.id)
        }
    }
    // picks = big square lockups; gradient = wide cards; everything else = standard shelf.
    val width = when (section.style) { "picks" -> 200; "gradient" -> 250; else -> 156 }
    val aspect = if (section.style == "gradient") 1.6f else 1f

    Column(Modifier.fillMaxWidth()) {
        SectionHeader(section.title, modifier = Modifier.padding(start = 24.dp, end = 24.dp))
        // Snap each card to the start edge when flung by touch (no effect on D-pad focus scrolling).
        val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides MinimalBringIntoViewSpec,
        ) {
        LazyRow(
            state = rowState,
            flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(rowState),
            contentPadding = PaddingValues(start = 24.dp, top = 6.dp, end = 24.dp, bottom = 6.dp), // end matches start (user: right side same as left)
            horizontalArrangement = Arrangement.spacedBy(AmTokens.Space.md),
        ) {
            items(section.albums, key = { it.id }) { album ->
                AmCard(
                    title = album.title,
                    subtitle = album.artistName.ifBlank { null },
                    artworkUrl = album.artworkUrl(width * 2),
                    overlayTitle = album.id.startsWith("ac-") || album.id.startsWith("c-") || album.id.startsWith("mr-"),
                    width = width,
                    aspectRatio = aspect,
                    onClick = { open(album) },
                    onLongClick = {
                        if (album.id.startsWith("pl.") || album.id.startsWith("p.")) playerVm.shufflePlayPlaylist(album.id)
                    },
                )
            }
        }
        }
    }
}
