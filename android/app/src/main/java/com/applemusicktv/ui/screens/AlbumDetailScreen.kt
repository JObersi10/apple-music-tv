@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.applemusicktv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.tv.material3.*
import coil.compose.AsyncImage
import com.applemusicktv.data.model.Song
import com.applemusicktv.ui.components.Glyph
import com.applemusicktv.ui.components.Icon
import com.applemusicktv.ui.components.AmClickBox
import com.applemusicktv.ui.viewmodel.AlbumDetailViewModel
import com.applemusicktv.ui.viewmodel.PlayerViewModel
import com.applemusicktv.data.AccentStore

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AlbumDetailScreen(
    playerVm: PlayerViewModel,
    onBack: () -> Unit = {},
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val vm: AlbumDetailViewModel = hiltViewModel()
    val state by vm.state.collectAsState()

    if (state.isLoading && state.tracks.isEmpty()) {
        Box(modifier.fillMaxSize(), Alignment.Center) {
            CircularProgressIndicator(color = AccentStore.currentColor())
        }
        return
    }

    val album = state.album ?: return
    var menuSong by remember { mutableStateOf<Song?>(null) }
    var addToSong by remember { mutableStateOf<Song?>(null) }
    var infoSong by remember { mutableStateOf<Song?>(null) }
    // Per-row focus requesters → closing the context menu returns focus to the long-pressed row.
    val rowFocus = remember { mutableMapOf<String, FocusRequester>() }
    // Down from the top nav bar / on entry lands on Play, not the artist-name link (which sits higher
    // in the left column and used to win the focus search).
    val playFocus = remember { FocusRequester() }
    var didFocusPlay by remember { mutableStateOf(false) }
    LaunchedEffect(state.tracks.isNotEmpty()) {
        if (state.tracks.isNotEmpty() && !didFocusPlay) {
            kotlinx.coroutines.delay(80)
            runCatching { playFocus.requestFocus() }
            didFocusPlay = true
        }
    }
    var refocusId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(refocusId) {
        val id = refocusId ?: return@LaunchedEffect
        kotlinx.coroutines.delay(60)
        runCatching { rowFocus[id]?.requestFocus() }
        refocusId = null
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    // Scale the fixed TV split down on a phone / narrow window so the tracklist isn't crushed off the
    // edge (260dp art + 2×48dp padding + 48dp gap = 404dp, more than a phone is wide). Side-by-side
    // is kept — just sized to fit — which reads fine down to ~360dp.
    val narrow = maxWidth < 560.dp
    val artW = if (narrow) 130.dp else 260.dp
    val pad = if (narrow) 20.dp else 48.dp
    val gap = if (narrow) 20.dp else 48.dp
    // Album-coloured backdrop, "projector in a black room" (user-spec'd revision): the old
    // top-anchored tint band put the strongest colour behind the title/track numbers and its
    // fade ended mid-screen. Now: a soft wash rising from the BOTTOM edge + an elliptical
    // light pool centred under the artwork (radial, centred at the bottom edge under the art),
    // every edge fading to fully transparent over black — no visible seam anywhere. Static
    // after a one-off 600ms fade-in when the palette resolves; nothing loops/animates, so
    // Reduce-Motion/Low-Power safe. Dark value keeps tracklist text contrast unaffected.
    // Album-coloured backdrop, now TOP-anchored: the colour is strongest at the very top (bleeding
    // up behind the translucent nav bar for the Apple-style "colour pop", no hard black strip) and
    // fades down to black before the tracklist so text contrast is untouched. `glowTint` is brighter
    // than the base so the colour actually reads; a faint bottom wash keeps the floor from a hard
    // seam. Static after a one-off 600ms fade-in (Reduce-Motion/Low-Power safe).
    val pal = rememberArtworkPalette(album.artworkUrl(256), seed = album.id).firstOrNull()
    // Apple's own editorial hero colour (editorialArtwork, same recipe as the artist page) is more
    // accurate than a palette guess off the artwork — prefer it when present, same fallback chain
    // and gradient shape otherwise (not every album has editorial art, same as artists).
    val heroColor = album.heroBgColor?.let { hex -> runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull() }
    fun tintAt(value: Float, satCap: Float = 0.62f, base: Color? = pal) = base?.let { c ->
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(
            android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsv)
        hsv[1] = hsv[1].coerceAtMost(satCap)
        hsv[2] = value
        Color(android.graphics.Color.HSVToColor(hsv))
    }
    val glowTintRaw = tintAt(0.34f, base = heroColor ?: pal)   // brighter — the colour that reads up top
    val deepTintRaw = tintAt(0.16f, base = heroColor ?: pal)   // dark base for the lower fade
    val tintFade by androidx.compose.animation.core.animateFloatAsState(
        if (glowTintRaw != null) 1f else 0f, androidx.compose.animation.core.tween(600), label = "albumTintFade")
    // heroColor comes from a SEPARATE, later editorialArtwork fetch than the palette — so the
    // backdrop often shows the palette guess first, then visibly SNAPS to Apple's hero colour
    // ~0.5s later once that call lands ("takes a second for the backdrop to switch after
    // opening another album"). Animate the colour itself so that correction crossfades instead
    // of popping; the appear/disappear fade above is unaffected.
    val glowTint by androidx.compose.animation.animateColorAsState(
        glowTintRaw ?: Color.Transparent, androidx.compose.animation.core.tween(450), label = "albumGlowColor")
    val deepTint by androidx.compose.animation.animateColorAsState(
        deepTintRaw ?: Color.Transparent, androidx.compose.animation.core.tween(450), label = "albumDeepColor")
    if (glowTintRaw != null && deepTintRaw != null) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val screenW = maxWidth; val screenH = maxHeight
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = tintFade }) {
            // Top wash: strongest colour at the very top (behind the bar), fading to black by ~55%
            // down, well above the tracklist.
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(0.62f).align(Alignment.TopStart)
                    .background(Brush.verticalGradient(
                        0.0f to glowTint.copy(alpha = 0.78f),
                        0.28f to glowTint.copy(alpha = 0.42f),
                        1.0f to Color.Transparent,
                    ))
            )
            // Top projector pool: a radial bloom centred near the top, over the artwork column, so the
            // colour feels cast from the art upward into the bar rather than a flat band.
            Box(
                Modifier.fillMaxSize()
                    .background(Brush.radialGradient(
                        colors = listOf(glowTint.copy(alpha = 0.55f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(
                            with(density) { (pad + artW / 2).toPx() }, with(density) { (screenH * 0.04f).toPx() }),
                        radius = with(density) { (screenW * 0.5f).toPx() },
                    ))
            )
            // Faint bottom wash so the floor isn't a hard seam (much subtler than the top).
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(0.32f).align(Alignment.BottomStart)
                    .background(Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        1.0f to deepTint.copy(alpha = 0.6f),
                    ))
            )
        }
    }
    // Content (artwork + tracklist) re-insets below the nav bar (the route now bleeds to the top so
    // only the colour glow reaches behind the bar); 64dp mirrors AppShell's navBarHeight.
    Row(modifier = Modifier.fillMaxSize().padding(start = pad, end = pad, bottom = pad, top = pad + 64.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
        // Left: artwork + info only
        Column(modifier = Modifier.width(artW), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(modifier = Modifier.size(artW).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1A1A2E))) {
                if (album.artworkUrl != null) {
                    AsyncImage(
                        model = album.artworkUrl(520),
                        contentDescription = album.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                state.motionUrl?.let {
                    val mq = com.applemusicktv.data.MotionQualityPreferences.pxFor(androidx.compose.ui.platform.LocalContext.current)
                    MotionCover(url = it, cornerRadius = 12.dp, maxVideoWidth = mq.width, maxVideoHeight = mq.height, maxVideoBitrate = mq.bitrate, modifier = Modifier.fillMaxSize())
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(album.title, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val albumArtistId = album.artistId ?: state.tracks.firstOrNull()?.artistId
            if (albumArtistId != null) {
                AmClickBox(
                    onClick = { onArtistClick(albumArtistId) },
                    shape = RoundedCornerShape(4.dp),
                    containerColor = Color.Transparent, focusedColor = AccentStore.currentColor().copy(alpha = 0x1A / 255f),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Text(album.artistName, fontSize = 15.sp, color = AccentStore.currentColor(),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            } else {
                Text(album.artistName, fontSize = 15.sp, color = AccentStore.currentColor(),
                    modifier = Modifier.padding(top = 4.dp))
            }
            album.releaseDate?.let {
                Text(it.take(4), fontSize = 12.sp, color = Color(0xFF555555), modifier = Modifier.padding(top = 4.dp))
            }
        }

        // Right: Play/Shuffle header + track list
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Play & Shuffle pinned above tracks
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PillButton(Glyph.PLAY, "Play", AccentStore.currentColor(), Color(0xFFFF3B54),
                        modifier = Modifier.focusRequester(playFocus)) {
                        playerVm.playAlbum(state.tracks)
                    }
                    PillButton(Glyph.SHUFFLE, "Shuffle", Color(0xFF2A2A2C), Color(0xFF3A3A3C)) {
                        playerVm.playAlbum(state.tracks.shuffled(), shuffle = true)
                    }
                }
            }

            itemsIndexed(state.tracks, key = { _, t -> t.id }) { index, track ->
                TrackRow(
                    track       = track,
                    index       = index + 1,
                    isPopular   = track.title.trim().lowercase() in state.popularTitles,
                    onClick     = { playerVm.playAlbum(state.tracks, index) },
                    onLongClick = { menuSong = track },
                    focusRequester = rowFocus.getOrPut(track.id) { FocusRequester() },
                )
            }
            // Music Videos shelf — the album's own MVs (or the artist's related ones), at the bottom.
            if (state.musicVideos.isNotEmpty()) {
                item {
                    Text("Music Videos", color = androidx.compose.ui.graphics.Color.White,
                        fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp))
                }
                item {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.applemusicktv.ui.components.AmMinimalBringIntoViewSpec,
                    ) {
                    androidx.compose.foundation.lazy.LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(start = 4.dp, end = 24.dp, top = 4.dp, bottom = 10.dp),
                    ) {
                        itemsIndexed(state.musicVideos) { i, v ->
                            AmClickBox(
                                onClick = { playerVm.playAlbum(state.musicVideos, i) },
                                shape = RoundedCornerShape(10.dp),
                                focusedScale = 1.06f,
                                containerColor = androidx.compose.ui.graphics.Color.Transparent, focusedColor = androidx.compose.ui.graphics.Color.Transparent,
                            ) {
                                Column(Modifier.width(220.dp).padding(bottom = 6.dp)) {
                                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(androidx.compose.ui.graphics.Color(0xFF1A1A1A))) {
                                        v.artworkUrl?.let {
                                            coil.compose.AsyncImage(model = v.artworkUrl(480), contentDescription = null,
                                                contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        }
                                    }
                                    Text(v.title, color = androidx.compose.ui.graphics.Color.White, fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold, maxLines = 2,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 6.dp, end = 4.dp))
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
    } // Row

    // Fullscreen context menu overlay
    menuSong?.let { s ->
        LaunchedEffect(s.id) {
            if (s.artistId == null || s.albumId == null) {
                val (aId, alId) = playerVm.lookupSongIds(s.id)
                if (aId != null || alId != null)
                    menuSong = s.copy(artistId = aId ?: s.artistId, albumId = alId ?: s.albumId)
            }
        }
        val dismissMenu = { refocusId = menuSong?.id; menuSong = null }
        val goArtist = s.artistId ?: album.artistId ?: state.tracks.firstOrNull()?.artistId
        val goAlbum  = s.albumId ?: album.id
        com.applemusicktv.ui.components.AmContextMenu(
            title = s.title,
            subtitle = s.artistName,
            artworkUrl = s.artworkUrl,
            onDismiss = dismissMenu,
            actions = buildList {
                add(com.applemusicktv.ui.components.AmMenuAction("Play Next", com.applemusicktv.ui.components.Glyph.PLAY_NEXT) { playerVm.playNext(s); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Add to Queue", com.applemusicktv.ui.components.Glyph.QUEUE_ADD) { playerVm.addToQueue(s); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Add to…", com.applemusicktv.ui.components.Glyph.ADD_TO) { addToSong = s; dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Create Station", com.applemusicktv.ui.components.Glyph.RADIO) { playerVm.createSongStation(s); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Love", com.applemusicktv.ui.components.Glyph.STAR) { playerVm.rateSong(s, 1); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Dislike", com.applemusicktv.ui.components.Glyph.CLOSE) { playerVm.rateSong(s, -1); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Get Info", com.applemusicktv.ui.components.Glyph.INFO) { infoSong = s; dismissMenu() })
                if (goArtist != null) add(com.applemusicktv.ui.components.AmMenuAction("Go to Artist", com.applemusicktv.ui.components.Glyph.ARTIST) { onArtistClick(goArtist); dismissMenu() })
                if (goAlbum  != null) add(com.applemusicktv.ui.components.AmMenuAction("Go to Album", com.applemusicktv.ui.components.Glyph.ALBUM) { onAlbumClick(goAlbum); dismissMenu() })
            },
        )
    }

    infoSong?.let { s ->
        com.applemusicktv.ui.screens.GetInfoDialog(s, playerVm) { infoSong = null }
    }
    addToSong?.let { s ->
        com.applemusicktv.ui.components.AddToDialog(playerVm, s, onDismiss = { addToSong = null })
    }

    } // outer Box
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AlbumContextItem(icon: Glyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AmClickBox(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        containerColor = Color.Transparent, focusedColor = Color(0xFF2E2E30),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
                Icon(icon, size = 17.dp, color = Color(0xFFB0B0B4))
            }
            Text(label, fontSize = 15.sp, color = Color.White)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun TrackRow(track: Song, index: Int, isPopular: Boolean = false, onClick: () -> Unit, onLongClick: () -> Unit = {}, focusRequester: FocusRequester? = null) {
    AmClickBox(
        onClick     = onClick,
        onLongClick = onLongClick,
        modifier = (if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier).fillMaxWidth(),
        shape    = RoundedCornerShape(6.dp),
        containerColor = Color.Transparent,
        focusedColor = Color(0xFF1C1C1E),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Apple's "popular" dot: a small grey filled circle to the LEFT of the track number
            // on the album's best songs. Fixed-width slot so numbers stay aligned whether or not
            // a dot is present.
            Box(Modifier.width(8.dp), contentAlignment = Alignment.Center) {
                if (isPopular) Box(Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF9A9A9A)))
            }
            Text("$index", fontSize = 13.sp, color = Color(0xFF555555), modifier = Modifier.width(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(track.title, fontSize = 14.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (track.artistName.isNotEmpty()) {
                    Text(track.artistName, fontSize = 11.sp, color = Color(0xFF666666), modifier = Modifier.padding(top = 2.dp))
                }
            }
            Text(track.durationFormatted, fontSize = 12.sp, color = Color(0xFF555555))
        }
    }
}
