package com.applemusicktv.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.*
import coil.compose.AsyncImage
import com.applemusicktv.data.model.Album
import com.applemusicktv.data.model.Artist
import com.applemusicktv.data.model.Song
import com.applemusicktv.data.network.PlaylistDto
import com.applemusicktv.ui.components.AlbumCard
import com.applemusicktv.ui.components.AmClickBox
import androidx.compose.foundation.clickable
import com.applemusicktv.ui.viewmodel.LibraryViewModel
import com.applemusicktv.ui.viewmodel.PlayerViewModel
import com.applemusicktv.ui.viewmodel.SortField
import com.applemusicktv.data.AccentStore

private enum class LibrarySection(val label: String) {
    Pins("Pins"), Playlists("Playlists"), Albums("Albums"), Artists("Artists"), Songs("Songs"), Videos("Videos"),
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun LibraryScreen(
    vm: LibraryViewModel,
    playerVm: PlayerViewModel,
    onAlbumClick: (String) -> Unit = {},
    onPlaylistClick: (id: String, name: String, artworkUrl: String?) -> Unit = { _, _, _ -> },
    onArtistClick: (String) -> Unit = {},
    onMusicVideoClick: (Song) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // Survive navigation away/back (saved in the nav backstack), so returning to Library
    // lands on the same section instead of resetting to Playlists.
    var section by rememberSaveable { mutableStateOf(LibrarySection.Pins) }
    val state by vm.state.collectAsState()
    val pins by vm.pins.collectAsState()

    Row(modifier = modifier.fillMaxSize()) {
        // Modern left sidebar (Playlists / Albums / Artists / Songs).
        SectionSidebar(section) { section = it }

        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            val hasAnyData = state.playlists.isNotEmpty() || state.albums.isNotEmpty() ||
                state.artists.isNotEmpty() || state.songs.isNotEmpty()
            when {
                !state.hasMut -> NoMutPlaceholder()
                // Only show the full-screen spinner on a truly empty first load.
                // If cached/previous data exists, keep showing it while refreshing
                // so focus stays in the content and doesn't jump to the top bar.
                state.isLoading && !hasAnyData -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = AccentStore.currentColor())
                }
                state.error != null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text("Error: ${state.error}", color = Color(0xFFFF3B30), fontSize = 14.sp)
                }
                else -> Column(Modifier.fillMaxSize()) {
                    SortBar(section, state.sort.field, state.sort.dir) { f, d ->
                        if (section != LibrarySection.Pins) vm.setSort(f, d)
                    }
                    Box(Modifier.weight(1f)) {
                        when (section) {
                            LibrarySection.Pins -> PinsSection(
                                state = state, pins = pins, playerVm = playerVm,
                                onAlbumClick = onAlbumClick,
                                onPlaylistClick = onPlaylistClick,
                                onArtistClick = onArtistClick,
                                isLocalPin = { type, id -> vm.isLocalPin(type, id) },
                                onUnpin = { p ->
                                    // Apple-sourced pins (real account pins, no confirmed write
                                    // endpoint) aren't in the local store at all — toggling one
                                    // would silently ADD a local duplicate instead of visibly
                                    // removing anything, since it's deduped back out on display.
                                    // Only act on an actual local pin.
                                    if (vm.isLocalPin(p.type, p.id)) vm.togglePinItem(p)
                                    else playerVm.toast("That pin is from your Apple Music account — manage it there")
                                },
                            )
                            LibrarySection.Playlists -> {
                                val pinnedIds by vm.pinnedIds.collectAsState()
                                PlaylistGrid(
                                    playlists  = vm.sortedPlaylists(),
                                    pinnedIds  = pinnedIds,
                                    onOpen     = { onPlaylistClick(it.id, it.name, it.artworkUrl(500)) },
                                    onPlay     = { vm.playPlaylist(it.id, playerVm) },
                                    onTogglePin = { vm.togglePin(it) },
                                )
                            }
                            LibrarySection.Albums  -> AlbumGrid(vm.sortedAlbums(), onAlbumClick, playerVm, onArtistClick)
                            LibrarySection.Artists -> ArtistList(
                                vm.sortedArtists(), onArtistClick,
                                isPinned = { vm.isPinned("artist", it.id) },
                                onTogglePin = { a -> vm.togglePinItem(com.applemusicktv.data.PinItem("artist", a.id, a.name, a.genreNames.firstOrNull() ?: "", a.artworkUrl)) },
                            )
                            LibrarySection.Songs   -> SongList(
                                vm.sortedSongs(), playerVm, onArtistClick, onAlbumClick,
                                isPinned = { vm.isPinned("song", it) },
                                onTogglePin = { s -> vm.togglePinItem(com.applemusicktv.data.PinItem("song", s.id, s.title, s.artistName, s.artworkUrl)) },
                            )
                            LibrarySection.Videos  -> VideoGrid(state.videos, onMusicVideoClick)
                        }
                    }
                }
            }
        }
    }
}

/** Modern left sidebar — vertical section nav. Selected row = red-tinted pill with a
 *  bright accent bar; unselected are quiet. Bigger, cleaner than the old sidebar. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SectionSidebar(selected: LibrarySection, onSelect: (LibrarySection) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(224.dp)
            .background(Color(0xFF0A0A0A))
            .padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "Library",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.padding(start = 8.dp, bottom = 14.dp),
        )
        LibrarySection.entries.forEach { s ->
            val isSel = s == selected
            AmClickBox(
                onClick = { onSelect(s) },
                shape = RoundedCornerShape(12.dp),
                containerColor = if (isSel) AccentStore.currentColor().copy(alpha = 0x33 / 255f) else Color.Transparent,
                focusedColor = if (isSel) AccentStore.currentColor().copy(alpha = 0x4D / 255f) else Color(0xFF232325),
                focusedScale = 1.03f,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.width(3.dp).height(18.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (isSel) AccentStore.currentColor() else Color.Transparent)
                    )
                    Text(
                        text = s.label,
                        fontSize = 16.sp,
                        fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSel) Color.White else Color(0xFF9A9A9A),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SortBar(
    section: LibrarySection,
    currentField: SortField,
    currentDir: com.applemusicktv.ui.viewmodel.SortDir,
    onSort: (SortField, com.applemusicktv.ui.viewmodel.SortDir) -> Unit,
) {
    val fields = when (section) {
        LibrarySection.Pins -> listOf(SortField.DEFAULT to "Pin Order")
        LibrarySection.Playlists -> listOf(SortField.DEFAULT to "Playlist Order", SortField.NAME to "Name")
        LibrarySection.Albums    -> listOf(SortField.DEFAULT to "Date Added", SortField.NAME to "Name", SortField.ARTIST to "Artist")
        LibrarySection.Artists   -> listOf(SortField.DEFAULT to "Date Added", SortField.NAME to "Name")
        LibrarySection.Songs     -> listOf(SortField.DEFAULT to "Date Added", SortField.NAME to "Title", SortField.ARTIST to "Artist")
        LibrarySection.Videos    -> listOf(SortField.DEFAULT to "Date Added", SortField.NAME to "Title", SortField.ARTIST to "Artist")
    }
    val curLabel = fields.firstOrNull { it.first == currentField }?.second ?: "Sort"
    val dirArrow = if (currentDir == com.applemusicktv.ui.viewmodel.SortDir.ASC) "↑" else "↓"
    var showDialog by remember { mutableStateOf(false) }

    // Round ⇅ sort button, right-aligned — matches the playlist detail's sort control.
    Row(
        modifier = Modifier.fillMaxWidth().background(Color(0xFF0A0A0A)).padding(horizontal = 32.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AmClickBox(
            onClick = { showDialog = true },
            shape  = RoundedCornerShape(50),
            // Same fix as PlaylistDetailScreen's SortCircleButton: flat white focus made the
            // whole circle (and its white glyph) disappear into itself on focus.
            containerColor = Color(0xFF2A2A2C), focusedColor = com.applemusicktv.data.AccentStore.currentColor(),
            focusedScale = 1.08f,
        ) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                Text("⇅", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }

    if (showDialog) {
        SortDialog(
            fields = fields,
            currentField = currentField,
            currentDir = currentDir,
            onPick = { f, d -> onSort(f, d) },
            onDismiss = { showDialog = false },
        )
    }
}

/** Sort chooser popup: pick a field, then a direction. Real Dialog so D-pad focus
 *  stays inside it (a plain overlay Box lets focus walk out to the grid behind). */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SortDialog(
    fields: List<Pair<SortField, String>>,
    currentField: SortField,
    currentDir: com.applemusicktv.ui.viewmodel.SortDir,
    onPick: (SortField, com.applemusicktv.ui.viewmodel.SortDir) -> Unit,
    onDismiss: () -> Unit,
) {
    val Asc = com.applemusicktv.ui.viewmodel.SortDir.ASC
    val Desc = com.applemusicktv.ui.viewmodel.SortDir.DESC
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
                fields.forEachIndexed { i, (field, label) ->
                    SortRow(
                        label = label,
                        selected = field == currentField,
                        modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier,
                    ) { onPick(field, currentDir) }
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 22.dp)
                    .height(1.dp).background(Color(0xFF3A3A3C)))
                SortRow("Ascending", currentDir == Asc) { onPick(currentField, Asc) }
                SortRow("Descending", currentDir == Desc) { onPick(currentField, Desc) }
            }
        }
        LaunchedEffect(Unit) { firstFocus.requestFocus() }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SortRow(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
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

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PlaylistGrid(
    playlists: List<PlaylistDto>,
    pinnedIds: Set<String>,
    onOpen: (PlaylistDto) -> Unit,
    onPlay: (PlaylistDto) -> Unit,
    onTogglePin: (PlaylistDto) -> Unit,
) {
    if (playlists.isEmpty()) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No playlists", color = Color(0xFF555555)) }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        contentPadding = PaddingValues(start = 32.dp, end = 48.dp, top = 20.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(playlists, key = { it.id }) { playlist ->
            PlaylistCard(
                playlist    = playlist,
                pinned      = playlist.id in pinnedIds,
                onOpen      = { onOpen(playlist) },
                onPlay      = { onPlay(playlist) },
                onTogglePin = { onTogglePin(playlist) },
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PlaylistCard(
    playlist: PlaylistDto,
    pinned: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onTogglePin: () -> Unit,
) {
    AmClickBox(
        onClick      = onOpen,
        onLongClick  = onTogglePin,
        shape  = RoundedCornerShape(10.dp),
        containerColor = Color(0xFF1A1A1A), focusedColor = Color(0xFF252525),
        focusedScale  = 1.05f,
    ) {
        Column(modifier = Modifier.padding(bottom = 8.dp)) {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                    .background(Color(0xFF2A1A2E)),
            ) {
                if (playlist.artworkUrl != null) {
                    AsyncImage(
                        model = playlist.artworkUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(Modifier.fillMaxSize(), Alignment.Center) {
                        com.applemusicktv.ui.components.Icon(com.applemusicktv.ui.components.Glyph.MUSIC_NOTE, size = 32.dp, color = Color(0xFF444444))
                    }
                }
                if (pinned) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xCC000000))
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                    ) {
                        Text("📌", fontSize = 10.sp)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(playlist.name, fontSize = 12.sp, color = Color.White, maxLines = 1, fontWeight = FontWeight.Medium)
                    if (playlist.curatorName.isNotEmpty())
                        Text(playlist.curatorName, fontSize = 10.sp, color = Color(0xFF666666), maxLines = 1)
                }
                AmClickBox(
                    onClick = onPlay,
                    shape  = RoundedCornerShape(50),
                    containerColor = Color(0xFF2A2A2A),
                    focusedColor = AccentStore.currentColor(),
                    focusedScale = 1.1f,
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(Modifier.fillMaxSize(), Alignment.Center) {
                        com.applemusicktv.ui.components.Icon(com.applemusicktv.ui.components.Glyph.PLAY, size = 11.dp, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumGrid(
    albums: List<Album>,
    onAlbumClick: (String) -> Unit,
    playerVm: PlayerViewModel,
    onArtistClick: (String) -> Unit = {},
) {
    if (albums.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No albums", color = Color(0xFF555555)) }; return }
    var menuAlbum by remember { mutableStateOf<Album?>(null) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        contentPadding = PaddingValues(start = 32.dp, end = 48.dp, top = 20.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(albums, key = { it.id }) { album ->
            AlbumCard(album = album, size = 150, onClick = { onAlbumClick(album.id) }, onLongClick = { menuAlbum = album })
        }
    }
    menuAlbum?.let { a ->
        com.applemusicktv.ui.components.CardContextMenu(
            item = a, playerVm = playerVm, onArtist = onArtistClick, onAlbum = onAlbumClick,
            onDismiss = { menuAlbum = null },
        )
    }
}

/** Library music videos — 16:9 thumbnails; click plays the video on Now Playing. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun VideoGrid(videos: List<Song>, onClick: (Song) -> Unit) {
    if (videos.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No music videos", color = Color(0xFF555555)) }; return }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(start = 32.dp, end = 48.dp, top = 20.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(videos, key = { it.id }) { v ->
            AmClickBox(onClick = { onClick(v) }, shape = RoundedCornerShape(10.dp),
                containerColor = Color.Transparent, focusedColor = Color.Transparent,
                focusedScale = 1.04f) {
                Column {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A2A2A))) {
                        if (v.artworkUrl != null) AsyncImage(model = v.artworkUrl(600), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                    Text(v.title, fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
                    Text(v.artistName, fontSize = 11.sp, color = Color(0xFF888888), maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ArtistList(
    artists: List<Artist>,
    onArtistClick: (String) -> Unit,
    isPinned: (Artist) -> Boolean = { false },
    onTogglePin: (Artist) -> Unit = {},
) {
    if (artists.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No artists", color = Color(0xFF555555)) }; return }
    var menuArtist by remember { mutableStateOf<Artist?>(null) }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 32.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(artists, key = { it.id }) { artist ->
            AmClickBox(onClick = { onArtistClick(artist.id) }, onLongClick = { menuArtist = artist }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
                containerColor = Color.Transparent, focusedColor = Color(0xFF1C1C1E)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(50)).background(Color(0xFF2A2A2A))) {
                        if (artist.artworkUrl != null) AsyncImage(model = artist.artworkUrl(88), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                    Text(artist.name, fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
    menuArtist?.let { a ->
        com.applemusicktv.ui.components.AmContextMenu(
            title = a.name,
            subtitle = a.genreNames.firstOrNull(),
            artworkUrl = a.artworkUrl(200),
            onDismiss = { menuArtist = null },
            actions = listOf(
                com.applemusicktv.ui.components.AmMenuAction(
                    if (isPinned(a)) "Unpin" else "Pin", com.applemusicktv.ui.components.Glyph.PIN,
                ) { onTogglePin(a); menuArtist = null },
                com.applemusicktv.ui.components.AmMenuAction("Open", com.applemusicktv.ui.components.Glyph.ARTIST) {
                    menuArtist = null; onArtistClick(a.id)
                },
            ),
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SongList(
    songs: List<Song>,
    playerVm: PlayerViewModel,
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
    isPinned: (String) -> Boolean = { false },
    onTogglePin: (Song) -> Unit = {},
) {
    if (songs.isEmpty()) { Box(Modifier.fillMaxSize(), Alignment.Center) { Text("No songs", color = Color(0xFF555555)) }; return }
    var menuSong by remember { mutableStateOf<Song?>(null) }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 32.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(songs.size) { idx ->
            val song = songs[idx]
            AmClickBox(
                onClick = { playerVm.playAlbum(songs, idx) },
                onLongClick = { menuSong = song },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                containerColor = Color.Transparent, focusedColor = Color(0xFF1C1C1E)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF2A2A2A))) {
                        if (song.artworkUrl != null) AsyncImage(model = song.artworkUrl(80), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                    Column(Modifier.weight(1f)) {
                        Text(song.title, fontSize = 13.sp, color = Color.White, maxLines = 1, fontWeight = FontWeight.Medium)
                        Text(song.artistName, fontSize = 11.sp, color = Color(0xFF666666), maxLines = 1)
                    }
                    Text(song.durationFormatted, fontSize = 11.sp, color = Color(0xFF555555))
                }
            }
        }
    }
    var pickerSong by remember { mutableStateOf<Song?>(null) }
    menuSong?.let { s ->
        SongContextMenu(
            song = s,
            onDismiss = { menuSong = null },
            onPlayNext = { playerVm.playNext(s); menuSong = null },
            onAddToQueue = { playerVm.addToQueue(s); menuSong = null },
            onTogglePin = { onTogglePin(s); menuSong = null },
            pinned = isPinned(s.id),
            onAddToLibrary = { playerVm.addToLibrary(s); menuSong = null },
            onAddToPlaylist = { pickerSong = s; menuSong = null },
            onGoToArtist = s.artistId?.let { id -> { onArtistClick(id); menuSong = null } },
            onGoToAlbum  = s.albumId?.let  { id -> { onAlbumClick(id);  menuSong = null } },
            onLove    = { playerVm.rateSong(s, 1);  menuSong = null },
            onDislike = { playerVm.rateSong(s, -1); menuSong = null },
        )
    }
    pickerSong?.let { s ->
        PlaylistPickerDialog(playerVm = playerVm, song = s, onDismiss = { pickerSong = null })
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SongContextMenu(
    song: Song,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToLibrary: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onGoToArtist: (() -> Unit)? = null,
    onGoToAlbum:  (() -> Unit)? = null,
    onLove: (() -> Unit)? = null,
    onDislike: (() -> Unit)? = null,
    onTogglePin: (() -> Unit)? = null,
    pinned: Boolean = false,
) {
    val isVideo = song.type.contains("music-video")
    com.applemusicktv.ui.components.AmContextMenu(
        title = song.title,
        subtitle = song.artistName,
        artworkUrl = song.artworkUrl?.let { song.artworkUrl(if (isVideo) 156 else 88) },
        isVideoArt = isVideo,
        onDismiss = onDismiss,
        actions = buildList {
            add(com.applemusicktv.ui.components.AmMenuAction("Play Next", com.applemusicktv.ui.components.Glyph.PLAY_NEXT, onClick = onPlayNext))
            add(com.applemusicktv.ui.components.AmMenuAction("Add to Queue", com.applemusicktv.ui.components.Glyph.QUEUE_ADD, onClick = onAddToQueue))
            if (onAddToLibrary  != null) add(com.applemusicktv.ui.components.AmMenuAction("Add to Library",  com.applemusicktv.ui.components.Glyph.PLUS, onClick = onAddToLibrary))
            if (onAddToPlaylist != null) add(com.applemusicktv.ui.components.AmMenuAction("Add to Playlist", com.applemusicktv.ui.components.Glyph.ADD_TO, onClick = onAddToPlaylist))
            if (onTogglePin != null) add(com.applemusicktv.ui.components.AmMenuAction(if (pinned) "Unpin" else "Pin", com.applemusicktv.ui.components.Glyph.PIN, onClick = onTogglePin))
            if (!isVideo && onLove != null) add(com.applemusicktv.ui.components.AmMenuAction("Love", com.applemusicktv.ui.components.Glyph.STAR, onClick = onLove))
            if (!isVideo && onDislike != null) add(com.applemusicktv.ui.components.AmMenuAction("Dislike", com.applemusicktv.ui.components.Glyph.CLOSE, onClick = onDislike))
            if (onGoToArtist != null) add(com.applemusicktv.ui.components.AmMenuAction("Go to Artist", com.applemusicktv.ui.components.Glyph.ARTIST, onClick = onGoToArtist))
            if (onGoToAlbum  != null) add(com.applemusicktv.ui.components.AmMenuAction("Go to Album",  com.applemusicktv.ui.components.Glyph.ALBUM, onClick = onGoToAlbum))
        },
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ContextMenuItem(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AmClickBox(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        containerColor = Color.Transparent, focusedColor = Color(0xFF2E2E30),
    ) {
        Text(label, fontSize = 14.sp, color = Color.White, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp))
    }
}

/**
 * Pins shelf (S5) — every pinned playlist/album/artist/song in a compact grid, resolved against
 * the live library lists first (snapshot fallback for catalog pins). Long-press unpins.
 * Local only — no server sync (endpoint unverified).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PinsSection(
    state: com.applemusicktv.ui.viewmodel.LibraryState,
    pins: List<com.applemusicktv.data.PinItem>,
    playerVm: PlayerViewModel,
    onAlbumClick: (String) -> Unit,
    onPlaylistClick: (id: String, name: String, artworkUrl: String?) -> Unit,
    onArtistClick: (String) -> Unit,
    isLocalPin: (type: String, id: String) -> Boolean = { _, _ -> false },
    onUnpin: (com.applemusicktv.data.PinItem) -> Unit,
) {
    if (pins.isEmpty()) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text(
                "No pins yet — hold a playlist, or use Pin in any song/album/artist menu",
                color = Color(0xFF666666), fontSize = 14.sp,
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        contentPadding = PaddingValues(start = 32.dp, end = 48.dp, top = 20.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(pins, key = { it.type + ":" + it.id }) { pin ->
            // Resolve live first (fresh title/artwork), snapshot as fallback.
            val livePlaylist = if (pin.type == "playlist") state.playlists.firstOrNull { it.id == pin.id } else null
            val liveAlbum = if (pin.type == "album") state.albums.firstOrNull { it.id == pin.id } else null
            val liveArtist = if (pin.type == "artist") state.artists.firstOrNull { it.id == pin.id } else null
            val liveSong = if (pin.type == "song") state.songs.firstOrNull { it.id == pin.id } else null
            val title = livePlaylist?.name ?: liveAlbum?.title ?: liveArtist?.name ?: liveSong?.title
                ?: pin.title.ifBlank { pin.id }
            val subtitle = livePlaylist?.curatorName ?: liveAlbum?.artistName ?: liveSong?.artistName
                ?: pin.subtitle
            val art = livePlaylist?.artworkUrl(500) ?: liveAlbum?.artworkUrl(300)
                ?: liveArtist?.artworkUrl(200) ?: liveSong?.artworkUrl(300)
                ?: pin.artworkUrl?.replace("{w}", "300")?.replace("{h}", "300")?.replace("{f}", "jpg")
            val typeLabel = when (pin.type) {
                "playlist" -> "Playlist"; "album" -> "Album"; "artist" -> "Artist"; else -> "Song"
            }
            AmClickBox(
                onClick = {
                    when (pin.type) {
                        "playlist" -> onPlaylistClick(pin.id, title, livePlaylist?.artworkUrl(500) ?: art)
                        "album" -> onAlbumClick(pin.id)
                        "artist" -> onArtistClick(pin.id)
                        else -> playerVm.playAlbum(
                            listOf(liveSong ?: Song(
                                id = pin.id, title = title, artistName = subtitle, albumName = "",
                                durationMs = 0, artworkUrl = pin.artworkUrl, artworkBgColor = null,
                                previewUrl = null,
                            )), 0,
                        )
                    }
                },
                onLongClick = { onUnpin(pin) },
                shape = RoundedCornerShape(10.dp),
                containerColor = Color(0xFF1A1A1A), focusedColor = Color(0xFF252525),
                focusedScale = 1.05f,
            ) {
                Column(modifier = Modifier.padding(bottom = 8.dp)) {
                    Box(
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                            .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                            .background(Color(0xFF2A2A2A)),
                    ) {
                        if (art != null) {
                            AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Box(Modifier.fillMaxSize(), Alignment.Center) {
                                com.applemusicktv.ui.components.Icon(com.applemusicktv.ui.components.Glyph.MUSIC_NOTE, size = 32.dp, color = Color(0xFF444444))
                            }
                        }
                        // Marks items WE pinned here (PinsPreferences), as opposed to a real
                        // Apple Music account pin mirrored in read-only — same shelf, different
                        // origin, otherwise indistinguishable.
                        if (isLocalPin(pin.type, pin.id)) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(22.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(Color(0xCC000000)),
                                contentAlignment = Alignment.Center,
                            ) {
                                com.applemusicktv.ui.components.Icon(
                                    com.applemusicktv.ui.components.Glyph.PIN, size = 13.dp, color = Color.White,
                                )
                            }
                        }
                    }
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(title, fontSize = 12.sp, color = Color.White, maxLines = 1, fontWeight = FontWeight.Medium)
                        Text(
                            listOf(typeLabel, subtitle).filter { it.isNotBlank() }.joinToString(" · "),
                            fontSize = 10.sp, color = Color(0xFF666666), maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NoMutPlaceholder() {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("No Music User Token", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Open Dev tab → use web server on phone to add token", color = Color(0xFF666666), fontSize = 13.sp)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SidebarItem(label: String, isSelected: Boolean, onClick: () -> Unit) {
    val bg     by animateColorAsState(if (isSelected) Color(0xFF1A1A1A) else Color.Transparent, tween(150))
    val accent by animateColorAsState(if (isSelected) AccentStore.currentColor() else Color.Transparent, tween(150))
    val text   by animateColorAsState(if (isSelected) Color.White else Color(0xFF999999), tween(150))
    AmClickBox(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
        shape = RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp),
        containerColor = bg, focusedColor = Color(0xFF252525)) {
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.width(2.dp).height(20.dp).background(accent, RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp)))
            Text(label, fontSize = 13.sp, color = text, fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal, modifier = Modifier.padding(start = 14.dp))
        }
    }
}

/** "Add to Playlist" picker — lists the user's editable library playlists; tap one to append the song. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PlaylistPickerDialog(
    playerVm: com.applemusicktv.ui.viewmodel.PlayerViewModel,
    song: Song,
    onDismiss: () -> Unit,
) {
    var playlists by remember { mutableStateOf<List<com.applemusicktv.data.network.PlaylistDto>?>(null) }
    LaunchedEffect(Unit) { playlists = playerVm.editablePlaylists() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val firstFocus = remember { androidx.compose.ui.focus.FocusRequester() }
        Column(
            Modifier.width(360.dp).heightIn(max = 460.dp)
                .clip(RoundedCornerShape(16.dp)).background(Color(0xFF1C1C1E)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("Add to Playlist", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2A2A2A)))
            Spacer(Modifier.height(4.dp))
            val pls = playlists
            when {
                pls == null -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator(color = AccentStore.currentColor())
                }
                pls.isEmpty() -> Text("No editable playlists", color = Color(0xFF888888), fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp))
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(pls.size) { i ->
                        val pl = pls[i]
                        ContextMenuItem(pl.name,
                            { playerVm.addToPlaylist(pl.id, pl.name, song); onDismiss() },
                            if (i == 0) Modifier.focusRequester(firstFocus) else Modifier)
                    }
                }
            }
        }
        LaunchedEffect(playlists) { if (!playlists.isNullOrEmpty()) { kotlinx.coroutines.delay(200); runCatching { firstFocus.requestFocus() } } }
    }
}
