package com.applemusicktv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.*
import coil.compose.AsyncImage
import com.applemusicktv.data.model.Song
import com.applemusicktv.ui.components.Glyph
import com.applemusicktv.ui.components.Icon
import com.applemusicktv.ui.components.AmClickBox
import com.applemusicktv.ui.viewmodel.PlaylistDetailViewModel
import com.applemusicktv.ui.viewmodel.PlayerViewModel
import com.applemusicktv.data.AccentStore

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    playlistId: String,
    playlistName: String,
    artworkUrl: String? = null,
    playerVm: PlayerViewModel,
    onBack: () -> Unit,
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
    onMusicVideoClick: (Song) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val vm: PlaylistDetailViewModel = hiltViewModel()
    val state by vm.state.collectAsState()

    LaunchedEffect(playlistId) { vm.load(playlistId, artworkUrl) }

    // Sort is remembered PER PLAYLIST (keyed by id) in SharedPreferences.
    val context = androidx.compose.ui.platform.LocalContext.current
    val sortPrefs = remember { context.getSharedPreferences("playlist_sort", android.content.Context.MODE_PRIVATE) }
    var sort by remember(playlistId) {
        mutableStateOf(
            sortPrefs.getString("f_$playlistId", null)
                ?.let { runCatching { PlaylistSort.valueOf(it) }.getOrNull() } ?: PlaylistSort.DEFAULT
        )
    }
    var descending by remember(playlistId) { mutableStateOf(sortPrefs.getBoolean("d_$playlistId", false)) }
    var showSortDialog by remember { mutableStateOf(false) }

    if (showSortDialog) {
        PlaylistSortDialog(
            current = sort, descending = descending,
            onPick = { f, desc ->
                sort = f; descending = desc
                sortPrefs.edit().putString("f_$playlistId", f.name).putBoolean("d_$playlistId", desc).apply()
            },
            onDismiss = { showSortDialog = false },
        )
    }
    val sortedTracks = remember(state.tracks, sort, descending) {
        val base = when (sort) {
            PlaylistSort.DEFAULT -> state.tracks
            PlaylistSort.TITLE   -> state.tracks.sortedBy { it.title.lowercase() }
            PlaylistSort.ARTIST  -> state.tracks.sortedBy { it.artistName.lowercase() }
            PlaylistSort.ALBUM   -> state.tracks.sortedBy { it.albumName.lowercase() }
        }
        // Direction applies to real sort fields; DEFAULT reversed = reverse order.
        if (descending) base.reversed() else base
    }

    var menuSongState by remember { mutableStateOf<Song?>(null) }
    var addToSong by remember { mutableStateOf<Song?>(null) }
    var infoSong by remember { mutableStateOf<Song?>(null) }
    var lastDismissMs by remember { mutableStateOf(0L) }
    // Per-row focus requesters so closing the context menu lands focus back on the song the
    // user long-pressed (not the top of the list). Keyed by song id, created lazily per row.
    val rowFocus = remember { mutableMapOf<String, FocusRequester>() }
    var refocusId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(refocusId) {
        val id = refocusId ?: return@LaunchedEffect
        // Wait a frame for the overlay to leave composition and the row to be focusable again.
        kotlinx.coroutines.delay(60)
        runCatching { rowFocus[id]?.requestFocus() }
        refocusId = null
    }
    val dismissMenu: () -> Unit = {
        lastDismissMs = System.currentTimeMillis()
        refocusId = menuSongState?.id
        menuSongState = null
    }
    menuSongState?.let { s ->
        LaunchedEffect(s.id) {
            if (s.artistId == null || s.albumId == null) {
                val (aId, alId) = playerVm.lookupSongIds(s.id)
                if (aId != null || alId != null)
                    menuSongState = s.copy(artistId = aId ?: s.artistId, albumId = alId ?: s.albumId)
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Color(0xFF0A0A0A))) {
    // Narrow the left panel on a phone / small window so the tracklist keeps room (300dp + 56dp
    // padding would leave almost nothing for the list on a phone).
    val narrow = maxWidth < 560.dp
    val leftW = if (narrow) 160.dp else 300.dp
    val leftHPad = if (narrow) 16.dp else 28.dp
    // Playlist-coloured backdrop — the album page has this (palette off the cover art, top-anchored
    // colour wash + projector pool), the playlist page never did ("playlists don't have backdrops").
    // Same recipe, palette-only (no editorial hero colour — Apple has no editorialArtwork for
    // playlists), keyed by playlist id so it re-extracts per playlist.
    val pal = rememberArtworkPalette(state.artworkUrl, seed = playlistId).firstOrNull()
    fun tintAt(value: Float, satCap: Float = 0.62f) = pal?.let { c ->
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(
            android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsv)
        hsv[1] = hsv[1].coerceAtMost(satCap)
        hsv[2] = value
        Color(android.graphics.Color.HSVToColor(hsv))
    }
    val glowTintRaw = tintAt(0.34f)
    val deepTintRaw = tintAt(0.16f)
    val tintFade by androidx.compose.animation.core.animateFloatAsState(
        if (glowTintRaw != null) 1f else 0f, androidx.compose.animation.core.tween(600), label = "playlistTintFade")
    val glowTint by androidx.compose.animation.animateColorAsState(
        glowTintRaw ?: Color.Transparent, androidx.compose.animation.core.tween(450), label = "playlistGlowColor")
    val deepTint by androidx.compose.animation.animateColorAsState(
        deepTintRaw ?: Color.Transparent, androidx.compose.animation.core.tween(450), label = "playlistDeepColor")
    if (glowTintRaw != null && deepTintRaw != null) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = tintFade }) {
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(0.62f).align(Alignment.TopStart)
                    .background(Brush.verticalGradient(
                        0.0f to glowTint.copy(alpha = 0.78f),
                        0.28f to glowTint.copy(alpha = 0.42f),
                        1.0f to Color.Transparent,
                    ))
            )
            Box(
                Modifier.fillMaxWidth().fillMaxHeight(0.32f).align(Alignment.BottomStart)
                    .background(Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        1.0f to deepTint.copy(alpha = 0.6f),
                    ))
            )
        }
    }
    Row(modifier = Modifier.fillMaxSize()) {
        // Left panel — artwork + info, same familiar layout as an album (album cover
        // is a touch bigger; here the "year" slot becomes the song count and the
        // artist line becomes the playlist maker).
        Column(
            modifier = Modifier.width(leftW).fillMaxHeight().padding(horizontal = leftHPad, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF2A1A3E)),
            ) {
                if (state.artworkUrl != null) {
                    AsyncImage(
                        model = state.artworkUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                state.motionUrl?.let {
                    val mq = com.applemusicktv.data.MotionQualityPreferences.pxFor(androidx.compose.ui.platform.LocalContext.current)
                    MotionCover(url = it, maxVideoWidth = mq.width, maxVideoHeight = mq.height, maxVideoBitrate = mq.bitrate, modifier = Modifier.fillMaxSize())
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(playlistName, fontSize = 20.sp, color = Color.White, fontWeight = FontWeight.Bold,
                lineHeight = 26.sp, maxLines = 2)
            if (state.curatorName.isNotEmpty())
                Text(state.curatorName, fontSize = 15.sp, color = AccentStore.currentColor(), modifier = Modifier.padding(top = 4.dp))
            if (state.tracks.isNotEmpty())
                Text("${state.tracks.size} songs", fontSize = 12.sp, color = Color(0xFF555555), modifier = Modifier.padding(top = 4.dp))
        }

        // Right panel — Play/Shuffle header + track list
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            when {
                state.loading && state.tracks.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = AccentStore.currentColor())
                }
                state.tracks.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("No tracks", color = Color(0xFF555555), fontSize = 14.sp)
                }
                else -> {
                    LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 48.dp),
                ) {
                    // Sticky Play/Shuffle header — sort is a round button pushed to the right.
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PillButton(Glyph.PLAY, "Play", AccentStore.currentColor(), Color(0xFFFF3B54)) {
                                playerVm.playAlbum(sortedTracks, 0,
                                    containerGlobalId = playlistId.takeIf { it.startsWith("pl.") },
                                    containerLibraryId = playlistId.takeIf { it.startsWith("p.") },
                                    featureName = "playlist_detail")   // mixed queue; videos route to the video player
                            }
                            PillButton(Glyph.SHUFFLE, "Shuffle", Color(0xFF2A2A2C), Color(0xFF3A3A3C)) {
                                playerVm.playAlbum(sortedTracks.shuffled(), 0, shuffle = true,
                                    containerGlobalId = playlistId.takeIf { it.startsWith("pl.") },
                                    containerLibraryId = playlistId.takeIf { it.startsWith("p.") },
                                    featureName = "playlist_detail")
                            }
                            Spacer(Modifier.weight(1f))
                            SortCircleButton(onClick = { showSortDialog = true })
                        }
                    }
                    trackItems(
                        sortedTracks, playerVm, playlistId = playlistId,
                        focusFor = { id -> rowFocus.getOrPut(id) { FocusRequester() } },
                        onLongPress = { song ->
                            val now = System.currentTimeMillis()
                            if (menuSongState == null && now - lastDismissMs > 600) menuSongState = song
                        },
                    )
                }
                }  // end else block
            }
        }
    } // Row

    // Fullscreen context menu overlay — no Dialog API, no focus/dismiss races
    menuSongState?.let { s ->
        com.applemusicktv.ui.components.AmContextMenu(
            title = s.title,
            subtitle = s.artistName,
            artworkUrl = s.artworkUrl,
            onDismiss = dismissMenu,
            actions = buildList {
                add(com.applemusicktv.ui.components.AmMenuAction("Play Next", com.applemusicktv.ui.components.Glyph.PLAY_NEXT) { playerVm.playNext(s); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Add to Queue", com.applemusicktv.ui.components.Glyph.QUEUE_ADD) { playerVm.addToQueue(s); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Create Station", com.applemusicktv.ui.components.Glyph.RADIO) { playerVm.createSongStation(s); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Add to…", com.applemusicktv.ui.components.Glyph.ADD_TO) { addToSong = s; dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Love", com.applemusicktv.ui.components.Glyph.STAR) { playerVm.rateSong(s, 1); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Dislike", com.applemusicktv.ui.components.Glyph.CLOSE) { playerVm.rateSong(s, -1); dismissMenu() })
                add(com.applemusicktv.ui.components.AmMenuAction("Get Info", com.applemusicktv.ui.components.Glyph.INFO) { infoSong = s; dismissMenu() })
                s.artistId?.let { aid -> add(com.applemusicktv.ui.components.AmMenuAction("Go to Artist", com.applemusicktv.ui.components.Glyph.ARTIST) { onArtistClick(aid); dismissMenu() }) }
                s.albumId?.let  { alid -> add(com.applemusicktv.ui.components.AmMenuAction("Go to Album", com.applemusicktv.ui.components.Glyph.ALBUM) { onAlbumClick(alid); dismissMenu() }) }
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

private enum class PlaylistSort(val label: String) {
    DEFAULT("Default"), TITLE("Title"), ARTIST("Artist"), ALBUM("Album")
}

/** Round sort button (right side of the header) — opens the sort popup. */
@OptIn(ExperimentalTvMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun SortCircleButton(onClick: () -> Unit) {
    AmClickBox(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        // focusedColor used to be flat white, which whited out the whole circle with the
        // white "⇅" glyph invisible against it on focus — the "entire button goes white"
        // look. Accent-tinted on focus like the rest of the app's focused controls instead.
        containerColor = Color(0xFF2A2A2C), focusedColor = com.applemusicktv.data.AccentStore.currentColor(),
        focusedScale = 1.08f,
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Text("⇅", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

/** Sort chooser popup for a playlist's track list. Real Dialog so D-pad focus stays in. */
@OptIn(ExperimentalTvMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun PlaylistSortDialog(
    current: PlaylistSort,
    descending: Boolean,
    onPick: (PlaylistSort, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val firstFocus = remember { FocusRequester() }
        Surface(
            shape = RoundedCornerShape(16.dp),
            colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = Color(0xFF1C1C1E)),
            modifier = Modifier.width(340.dp),
        ) {
            Column(Modifier.padding(vertical = 18.dp)) {
                Text("Sort By", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier.padding(start = 22.dp, bottom = 10.dp))
                PlaylistSort.entries.forEachIndexed { i, opt ->
                    PlaylistSortRow(opt.label, opt == current,
                        modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier) {
                        onPick(opt, descending)
                    }
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 22.dp)
                    .height(1.dp).background(Color(0xFF3A3A3C)))
                PlaylistSortRow("Ascending", !descending) { onPick(current, false) }
                PlaylistSortRow("Descending", descending) { onPick(current, true) }
            }
        }
        LaunchedEffect(Unit) { firstFocus.requestFocus() }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun PlaylistSortRow(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    AmClickBox(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        containerColor = Color.Transparent, focusedColor = Color(0xFF2C2C2E),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 14.sp, color = Color.White,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f))
            if (selected) Text("✓", fontSize = 15.sp, color = AccentStore.currentColor())
        }
    }
}

private fun LazyListScope.trackItems(tracks: List<Song>, playerVm: PlayerViewModel, playlistId: String = "", onMusicVideoClick: (Song) -> Unit = {}, focusFor: (String) -> FocusRequester? = { null }, onLongPress: (Song) -> Unit = {}) {
    items(tracks.size) { idx ->
        val song = tracks[idx]
        val fr = focusFor(song.id)
        AmClickBox(
            onClick     = {
                // Mixed queue: tap plays the whole list from here; playQueueItem routes each
                // item to the audio engine or the video player.
                playerVm.playAlbum(tracks, idx,
                    containerGlobalId = playlistId.takeIf { it.startsWith("pl.") },
                    containerLibraryId = playlistId.takeIf { it.startsWith("p.") },
                    featureName = "playlist_detail")
            },
            onLongClick = { onLongPress(song) },
            modifier = (if (fr != null) Modifier.focusRequester(fr) else Modifier)
                .fillMaxWidth().padding(horizontal = 16.dp, vertical = 1.dp),
            shape = RoundedCornerShape(8.dp),
            containerColor = Color.Transparent,
            focusedColor = Color(0xFF1C1C1E),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${idx + 1}", fontSize = 12.sp, color = Color(0xFF555555), modifier = Modifier.width(24.dp))
                // Music-video frames are 16:9 — show the whole frame in a wide thumbnail
                // instead of a square crop that lops off the sides. Songs stay square.
                val thumbMod = if (song.isMusicVideo) Modifier.height(40.dp).aspectRatio(16f / 9f)
                               else Modifier.size(40.dp)
                Box(thumbMod.clip(RoundedCornerShape(5.dp)).background(Color(0xFF2A2A2A))) {
                    if (song.artworkUrl != null)
                        AsyncImage(model = song.artworkUrl(120), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f)) {
                    Text(song.title, fontSize = 13.sp, color = Color.White, maxLines = 1, fontWeight = FontWeight.Medium)
                    Text(song.artistName, fontSize = 11.sp, color = Color(0xFF666666), maxLines = 1)
                }
                if (song.isMusicVideo) {
                    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(AccentStore.currentColor()).padding(horizontal = 6.dp, vertical = 2.dp)) {
                        Text("MV", fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text(song.durationFormatted, fontSize = 11.sp, color = Color(0xFF555555))
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PlaylistContextItem(icon: Glyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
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

/** Rounded Apple-style action pill with a drawn leading glyph. Grows + brightens on focus. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun PillButton(glyph: Glyph, label: String, base: Color, focusColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    AmClickBox(
        onClick = onClick,
        shape  = RoundedCornerShape(24.dp),
        containerColor = base, focusedColor = focusColor,
        focusedScale  = 1.05f,
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(horizontal = 26.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Icon(glyph, size = 15.dp, color = Color.White)
            Text(label, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}
