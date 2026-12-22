@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.applemusicktv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import coil.compose.AsyncImage
import com.applemusicktv.ui.theme.AmTokens

/**
 * v2 UI-overhaul component kit — Phase 0. **Additive: no existing screen is wired to these yet**
 * (see ROADMAP.md → UI Overhaul). These encode Apple Music's shared grammar — one card system, the
 * shelf, the section header — off [AmTokens] so Phase 2 can repoint Home/Browse cheaply and
 * consistently. Deliberately model-agnostic (plain url/title/subtitle) so they don't couple to the
 * data layer, which stays untouched.
 */

/**
 * The one card used everywhere: an optional UPPERCASE micro-label ABOVE the art, the art at its OWN
 * aspect ratio (never letterboxed), then title + grey subtitle below. Focus = scale up + white title
 * + soft halo, exactly like the existing [AlbumCard] so old and new shelves match during transition.
 */
@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AmCard(
    title: String,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    label: String? = null,
    overlayTitle: Boolean = false,
    width: Int = 168,
    aspectRatio: Float = 1f,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
) {
    // Foundation combinedClickable (not a tv Card) so a TOUCH TAP / long-press works as well as a
    // D-pad press. Still focusable → remote nav + the focus scale/border are preserved.
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) AmTokens.Focus.Scale else 1f, label = "amCardScale")
    Column(modifier = modifier.width(width.dp)) {
        if (label != null) {
            Text(
                text = label.uppercase(),
                color = AmTokens.Color.LabelUppercase,
                fontSize = AmTokens.Type.LabelSize,
                fontWeight = AmTokens.Type.LabelWeight,
                letterSpacing = AmTokens.Type.LabelTracking,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = AmTokens.Space.xs, start = 2.dp),
            )
        }
        Box(
            modifier = Modifier
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .onFocusChanged { focused = it.isFocused }
                .fillMaxWidth().aspectRatio(aspectRatio)
                .clip(RoundedCornerShape(AmTokens.Radius.Card))
                .then(
                    if (focused) Modifier.border(
                        BorderStroke(2.dp, Color.White.copy(alpha = 0.55f)),
                        RoundedCornerShape(AmTokens.Radius.Card),
                    ) else Modifier,
                )
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
            contentAlignment = Alignment.Center,
        ) {
            if (artworkUrl != null) {
                AsyncImage(
                    model = artworkUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().background(AmTokens.Color.Surface))
            }
            if (overlayTitle) {
                // Modern category tile: title lives ON the artwork (Apple's current treatment),
                // over a bottom scrim so it stays legible on any tile colour.
                Box(
                    Modifier.fillMaxSize().background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0.45f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.62f),
                        ),
                    ),
                )
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (!overlayTitle) {
        Text(
            text = title,
            color = AmTokens.Color.TextPrimary,
            fontSize = AmTokens.Type.TitleSize,
            fontWeight = AmTokens.Type.TitleWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = AmTokens.Space.sm, start = 2.dp),
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = AmTokens.Color.TextSecondary,
                fontSize = AmTokens.Type.SubtitleSize,
                fontWeight = AmTokens.Type.SubtitleWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp, start = 2.dp),
            )
        }
        }
    }
}

/**
 * Drop-in replacement for a clickable tv-material `Surface` that ALSO responds to a touch tap /
 * long-press (tv-material 1.0.0 clickables are focus-only and ignore pointer taps). Stays focusable,
 * so D-pad nav + focusRequesters keep working; `focusedColor`/`focusedScale` reproduce the focus look.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AmClickBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(8.dp),
    containerColor: Color = Color.Transparent,
    focusedColor: Color = Color(0xFF2E2E30),
    focusedScale: Float = 1f,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused && focusedScale != 1f) focusedScale else 1f, label = "amClickScale")
    Box(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(if (focused) focusedColor else containerColor)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        content = content,
    )
}

/** A shelf header: bold title with an optional "See All". */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, onSeeAll: (() -> Unit)? = null) {
    Row(
        modifier = modifier.fillMaxWidth().padding(bottom = AmTokens.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = AmTokens.Color.TextPrimary,
            fontSize = AmTokens.Type.HeaderSize,
            fontWeight = AmTokens.Type.HeaderWeight,
            modifier = Modifier.weight(1f),
        )
        if (onSeeAll != null) {
            Text(
                text = "See All",
                color = AmTokens.Color.Accent,
                fontSize = AmTokens.Type.SubtitleSize,
                fontWeight = AmTokens.Type.TitleWeight,
            )
        }
    }
}

/**
 * A horizontal shelf: [SectionHeader] over a [LazyRow] of items. Generic over the item type so a
 * caller passes its own list and a card composable — keeps this decoupled from the data layer.
 */
@Composable
fun <T> Shelf(
    title: String,
    items: List<T>,
    modifier: Modifier = Modifier,
    onSeeAll: (() -> Unit)? = null,
    key: ((T) -> Any)? = null,
    card: @Composable (T) -> Unit,
) {
    Column(modifier = modifier.padding(bottom = AmTokens.Space.shelfGap)) {
        SectionHeader(title, onSeeAll = onSeeAll)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(AmTokens.Space.md)) {
            items(items = items, key = key) { item -> card(item) }
        }
    }
}

/**
 * Apple's song shelf: a horizontally-scrolling GRID of song rows, 3 rows per column (art + title +
 * subtitle). Generic so callers pass their own item type + accessors. Matches Apple Music's
 * "Best New Songs" / artist "Top Songs" layout.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun <T> SongGridRow(
    title: String,
    items: List<T>,
    title2: (T) -> String,
    subtitle: (T) -> String,
    artUrl: (T) -> String?,
    onClick: (Int) -> Unit,
    rows: Int = 3,
    columnWidth: Int = 360,
    onLongClick: (Int) -> Unit = {},
    firstItemFocus: androidx.compose.ui.focus.FocusRequester? = null,
    /** Explicit Down target for the BOTTOM row of each column — the previous reliance on default
     *  focus search + BringIntoViewSpec math to escape this nested LazyRow to whatever shelf
     *  follows proved unreliable (artist-page "can't scroll down"); this mirrors the same
     *  explicit-FocusRequester technique already proven for the hero → first-song jump above. */
    downFocus: androidx.compose.ui.focus.FocusRequester? = null,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Responsive column width: fit 3 columns to the ACTUAL measured width (not
        // LocalConfiguration.screenWidthDp, which can disagree with the real layout width on TV —
        // that mismatch under-sized columns here, leaving a sliver of a 4th column peeking off the
        // right edge). 24dp side padding + 2 gaps, capped at columnWidth for wide screens.
        val gap = AmTokens.Space.md
        val fitW = (maxWidth - 48.dp - gap * 2) / 3
        val colW = minOf(columnWidth.dp, fitW).coerceAtLeast(200.dp)
        Column(Modifier.fillMaxWidth()) {
        SectionHeader(title, modifier = Modifier.padding(start = 24.dp, end = 24.dp))
        val columns = items.chunked(rows)
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides AmMinimalBringIntoViewSpec,
        ) {
        LazyRow(
            contentPadding = PaddingValues(start = 24.dp, top = 4.dp, end = 24.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            items(items = columns) { col ->
                Column(Modifier.width(colW), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    col.forEachIndexed { rowInCol, item ->
                        val idx = items.indexOf(item)
                        val isBottomOfColumn = rowInCol == col.lastIndex
                        var m = Modifier as Modifier
                        if (idx == 0 && firstItemFocus != null) m = m.focusRequester(firstItemFocus)
                        if (isBottomOfColumn && downFocus != null) m = m.then(Modifier.focusProperties { down = downFocus })
                        SongCell(title2(item), subtitle(item), artUrl(item), onClick = { onClick(idx) }, onLongClick = { onLongClick(idx) }, modifier = m)
                    }
                }
            }
        }
        }
        }
    }
}

/**
 * Shared bring-into-view specs (mirrors HomeScreenV2's, kept in sync by hand):
 * [AmCenteredBringIntoViewSpec] anchors the focused shelf ~32% down the vertical column
 * with a 12% deadzone so focus-scale animation no longer chases the column (the
 * "parabola" wobble); [AmMinimalBringIntoViewSpec] resets horizontal rows to edge-only
 * scrolling. Provide Centered around a screen's LazyColumn and Minimal around each
 * horizontal LazyRow inside it.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
val AmCenteredBringIntoViewSpec = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val target = (containerSize - size) * 0.32f
        val d = offset - target
        return if (kotlin.math.abs(d) < containerSize * 0.12f) 0f else d
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
val AmMinimalBringIntoViewSpec = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        // Deterministic rest position (mirrors HomeScreenV2's MinimalBringIntoViewSpec):
        // leading edge anchored at a fixed inset (~24dp at 1080p) so focus rest x is
        // path-independent in both directions.
        val target = containerSize * 0.025f
        val d = offset - target
        // Asymmetric deadzone. The old symmetric `abs(d) < 0.30*size` tolerated the card drifting
        // up to ~1/3-card LEFT of the inset, so after arrowing right then back the first card rested
        // clipped off the leading edge. Now: never leave a card left of rest (d < 0 always corrects,
        // snapping it flush to the inset), but keep the rightward slack so arrowing stays smooth and
        // doesn't re-scroll on every focus step.
        return when {
            d < -size * 0.12f -> d        // clipped well past the inset → snap back into view
            d < size * 0.30f -> 0f        // small drift either side → leave it (smooth arrowing, no eager re-scroll)
            else -> d                     // far right → scroll to inset
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongCell(title: String, subtitle: String, artUrl: String?, onClick: () -> Unit, onLongClick: () -> Unit = {}, modifier: Modifier = Modifier) {
    // Foundation combinedClickable → tap + long-press work on touch, D-pad still works.
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(AmTokens.Radius.Tile))
            .background(if (focused) AmTokens.Color.SurfaceGlass else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(AmTokens.Color.Surface)) {
                if (artUrl != null) AsyncImage(model = artUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = AmTokens.Color.TextPrimary, fontSize = AmTokens.Type.TitleSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = AmTokens.Color.TextSecondary, fontSize = AmTokens.Type.SubtitleSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** One row in a card context menu. */
@Composable
fun AmMenuItem(label: String, modifier: Modifier = Modifier, destructive: Boolean = false, glyph: Glyph? = null, onClick: () -> Unit) {
    // Foundation clickable so the menu row responds to a touch tap (the hold-menu was unusable on a
    // phone otherwise); keeps `modifier` (carries the first-item focusRequester) + D-pad.
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(8.dp))
            .background(if (focused) Color(0xFF2C2C2E) else Color.Transparent)
            .clickable { onClick() },
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (glyph != null) Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
                Icon(glyph, size = 17.dp, color = if (destructive) Color(0xFFFA233B) else Color(0xFFB0B0B4))
            }
            Text(label, fontSize = 15.sp, color = if (destructive) Color(0xFFFA233B) else Color.White)
        }
    }
}

/** One menu row for [AmContextMenu]. `glyph` shows a leading icon; `destructive` tints it red. */
data class AmMenuAction(val label: String, val glyph: Glyph? = null, val destructive: Boolean = false, val onClick: () -> Unit)

/**
 * THE canonical long-press context menu — the ONE menu for the whole app. Artwork header + subtitle,
 * a hairline divider, then icon+label rows. Real Dialog so D-pad focus is trapped. The first row
 * focuses immediately (snappy — no visible delay); a brief `blocked` window only swallows the
 * OK key-up that opened the menu so it doesn't instantly fire row 1.
 * Every long-press menu (Library, Album, Playlist, Artist, Category, Browse, MV) routes through
 * this — do NOT hand-roll another menu Column. See DESIGN_LANGUAGE.md.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AmContextMenu(
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    actions: List<AmMenuAction>,
    onDismiss: () -> Unit,
    isVideoArt: Boolean = false,
) {
    val firstFocus = remember { FocusRequester() }
    // Long-press opens the menu while OK is still held. We must eat exactly that opening OK-release
    // no matter HOW LONG it's held (a timer can't — a slow release lands after the timer and fires
    // row 1). So: focus row 1 instantly, then gate on key events. `armed` stays false until we see the
    // opening OK key-UP (which has no matching key-DOWN inside this dialog, since the DOWN happened on
    // the card before the dialog existed) — we consume that UP. A deliberate later press has both a
    // DOWN and UP here, so it passes through. Any directional/Back press also arms (user has moved on).
    var armed by remember(title) { mutableStateOf(false) }
    LaunchedEffect(title) { runCatching { firstFocus.requestFocus() } }
    // Touch has no opening OK key-release to swallow (the menu opened on a pointer long-press), so the
    // key-up path below never arms it — a tap would silently do nothing. Arm after a short delay as a
    // fallback. CRITICAL: only on a TOUCH device. On a D-pad/remote the timer was arming the menu while
    // OK was STILL HELD down (a long-press held > 350 ms), so the eventual OK-release passed through and
    // auto-fired row 1 — "hold too long in Search → it picks the first option". The key-up guard below
    // eats the opening OK-release at ANY hold length, so D-pad needs no timer; gating it to touch keeps
    // taps working without re-introducing the auto-fire on remotes.
    val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
    LaunchedEffect(title) {
        if (inputMode.inputMode == androidx.compose.ui.input.InputMode.Touch) { kotlinx.coroutines.delay(350); armed = true }
    }
    fun isOk(k: Key) = k == Key.DirectionCenter || k == Key.Enter || k == Key.NumPadEnter
    // Resolve Apple's {w}x{h}bb.{f} template so the header art shows on every path (library rows
    // carry the raw template; catalog cards arrive pre-resolved — the replace is a no-op there).
    val art = artworkUrl?.replace("{w}", "200")?.replace("{h}", "200")?.replace("{f}", "jpg")
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(320.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1C1C1E)).padding(8.dp)
                .onPreviewKeyEvent { e ->
                    // A held OK auto-repeats KeyDowns into the dialog once it's focused, so we can't
                    // trust "first down". Instead: consume EVERYTHING until the OK is physically
                    // released once (first KeyUp) — that release is the long-press ending. Consume
                    // that UP too and arm. Nothing can fire row 1 before a real, fresh press.
                    when {
                        armed -> false
                        e.type == KeyEventType.KeyUp -> { armed = true; true }
                        else -> true   // swallow all downs/repeats while the opening OK is still held
                    }
                },
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val artSize = if (isVideoArt) DpSize(78.dp, 44.dp) else DpSize(44.dp, 44.dp)
                    Box(Modifier.size(artSize).clip(RoundedCornerShape(6.dp)).background(Color(0xFF2A2A2A))) {
                        if (art != null) AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                    Column {
                        Text(title, fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        if (!subtitle.isNullOrBlank()) Text(subtitle, fontSize = 11.sp, color = Color(0xFF888888), maxLines = 1)
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2A2A2A)))
                Spacer(Modifier.height(2.dp))
                actions.forEachIndexed { i, a ->
                    val m = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier
                    AmMenuItem(a.label, m, destructive = a.destructive, glyph = a.glyph) { if (armed) a.onClick() }
                }
            }
        }
    }
}

/**
 * Shared long-press context menu for any card (album / playlist / song / music-video / artist).
 * Options adapt to [item].type. Delegates to [AmContextMenu] so it matches every other menu.
 */
@Composable
fun CardContextMenu(
    item: com.applemusicktv.data.model.Album,
    playerVm: com.applemusicktv.ui.viewmodel.PlayerViewModel,
    onArtist: (String) -> Unit,
    onAlbum: (String) -> Unit,
    onDismiss: () -> Unit,
    showGoToArtist: Boolean = true,
) {
    val isSong = item.type == "songs"
    val isVideo = item.type.contains("music-video")
    val song = com.applemusicktv.data.model.Song(
        id = item.id, title = item.title, artistName = item.artistName, albumName = "",
        durationMs = 0, artworkUrl = item.artworkUrl, artworkBgColor = item.artworkBgColor,
        previewUrl = null, artistId = item.artistId, type = item.type,
    )
    var addTo by remember { mutableStateOf(false) }
    // New/Browse cards arrive without an artist (or album) id → resolve it so Go to Artist/Album show.
    var artistId by remember(item.id) { mutableStateOf(item.artistId) }
    var albumId by remember(item.id) { mutableStateOf<String?>(null) }
    if (isSong || isVideo) LaunchedEffect(item.id) {
        if (artistId.isNullOrBlank() || albumId.isNullOrBlank()) {
            val (aId, alId) = playerVm.lookupSongIds(item.id)
            if (!aId.isNullOrBlank())  artistId = aId
            if (!alId.isNullOrBlank()) albumId = alId
        }
    }
    // Pins (S5): generalised hold-to-pin — songs/albums/artists/playlists pin from this menu.
    // Playlists keep their dedicated hold-to-pin gesture in Library on top of this.
    // (Resolved before the addTo early-return so hook order stays stable.)
    val pinsVm: com.applemusicktv.ui.viewmodel.PinsViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val pinType = when {
        isSong || isVideo -> "song"
        item.type == "artists" -> "artist"
        item.id.startsWith("pl.") || item.id.startsWith("p.") || item.type.contains("playlist") -> "playlist"
        else -> "album"
    }
    val pinItem = com.applemusicktv.data.PinItem(
        type = pinType, id = item.id, title = item.title,
        subtitle = item.artistName, artworkUrl = item.artworkUrl,
    )
    val pinned = pinsVm.isPinned(pinType, item.id)
    if (addTo) { AddToDialog(playerVm, song, onDismiss = { addTo = false; onDismiss() }); return }
    val actions = buildList {
        add(AmMenuAction(if (pinned) "Unpin" else "Pin", Glyph.PIN) { pinsVm.togglePin(pinItem); onDismiss() })
        if (isSong || isVideo) {
            add(AmMenuAction("Play Next", Glyph.PLAY_NEXT) { playerVm.playNext(song); onDismiss() })
            add(AmMenuAction("Add to Queue", Glyph.QUEUE_ADD) { playerVm.addToQueue(song); onDismiss() })
            if (isSong) add(AmMenuAction("Add to…", Glyph.ADD_TO) { addTo = true })
            if (isSong) {
                add(AmMenuAction("Love", Glyph.STAR) { playerVm.rateSong(song, 1); onDismiss() })
                add(AmMenuAction("Dislike", Glyph.CLOSE) { playerVm.rateSong(song, -1); onDismiss() })
            }
        }
        if (showGoToArtist) artistId?.takeIf { it.isNotBlank() }?.let { aid ->
            add(AmMenuAction("Go to Artist", Glyph.ARTIST) { onArtist(aid); onDismiss() })
        }
        if (isSong) add(AmMenuAction("Go to Album", Glyph.ALBUM) { onAlbum(albumId ?: item.id); onDismiss() })
        if (!isSong && !isVideo) add(AmMenuAction("Open", Glyph.ALBUM) { onAlbum(item.id); onDismiss() })
    }
    AmContextMenu(
        title = item.title,
        subtitle = item.artistName.takeIf { it.isNotBlank() },
        artworkUrl = item.artworkUrl,
        actions = actions,
        onDismiss = onDismiss,
        isVideoArt = isVideo,
    )
}

/**
 * Settings-row trigger that opens [AmDropdownDialog] — same card look/sizing as a Settings Stepper
 * row, but for a closed set of named options (shows the current value + a ▾ affordance, opens a
 * focus-trapped picker list on click instead of inc/dec buttons). One native dropdown for the whole
 * app: language today, anything else with a fixed option list later (e.g. a future theme picker)
 * drops in here instead of a bespoke dialog per setting.
 */
@Composable
fun AmDropdownRow(label: String, value: String, sub: String, onClick: () -> Unit) {
    AmClickBox(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        containerColor = Color(0xFF161618),
        focusedColor = Color(0xFF232325),
        focusedScale = 1.02f,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
                Text(sub, fontSize = 10.sp, color = Color(0xFF777777), modifier = Modifier.padding(top = 2.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(value, fontSize = 15.sp, color = com.applemusicktv.data.AccentStore.currentColor(), fontWeight = FontWeight.SemiBold)
                Text("▾", fontSize = 13.sp, color = Color(0xFF777777))
            }
        }
    }
}

/**
 * The picker list [AmDropdownRow] opens: a focus-trapped Dialog, title + one row per option with a
 * checkmark on the current value. Mirrors [AmContextMenu]'s card styling so it reads as the same
 * design language, not a one-off. `options` is (value, display label); selecting one calls [onPick]
 * with the value and dismisses.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AmDropdownDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    LaunchedEffect(title) { runCatching { firstFocus.requestFocus() } }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(min = 260.dp, max = 400.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1C1C1E)).padding(vertical = 18.dp),
            ) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 10.dp))
                options.forEachIndexed { i, (value, display) ->
                    AmClickBox(
                        onClick = { onPick(value); onDismiss() },
                        shape = RoundedCornerShape(8.dp),
                        containerColor = Color.Transparent, focusedColor = Color(0xFF2C2C2E),
                        modifier = (if (i == selectedIdx) Modifier.focusRequester(firstFocus) else Modifier)
                            .fillMaxWidth().padding(horizontal = 12.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(display, fontSize = 14.sp, color = Color.White,
                                fontWeight = if (value == selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f))
                            if (value == selected) Text("✓", fontSize = 15.sp, color = com.applemusicktv.data.AccentStore.currentColor())
                        }
                    }
                }
            }
        }
    }
}

/**
 * Translucent glass surface — the material Apple layers over the ambient wash. Real blur is a no-op
 * below API 31 on Fire TV (a hard-won perf lesson), so this is a tinted scrim, not `Modifier.blur`.
 */
@Composable
fun GlassSurface(modifier: Modifier = Modifier, high: Boolean = false, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(AmTokens.Radius.Card))
            .background(if (high) AmTokens.Color.SurfaceGlassHi else AmTokens.Color.SurfaceGlass),
    ) { content() }
}
