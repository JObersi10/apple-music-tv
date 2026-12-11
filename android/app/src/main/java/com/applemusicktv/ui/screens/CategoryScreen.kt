@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.applemusicktv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.material3.CircularProgressIndicator
import androidx.tv.material3.Text
import androidx.tv.material3.Surface
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.applemusicktv.data.model.Album
import com.applemusicktv.ui.components.AlbumCard
import com.applemusicktv.ui.viewmodel.CategoryViewModel

/** Editorial category page (Apple "multiroom") — a title, a blurb, and several playlist/album shelves. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun CategoryScreen(
    onAlbumClick: (String) -> Unit = {},
    onPlaylistClick: (id: String, name: String, artworkUrl: String) -> Unit = { _, _, _ -> },
    /** A nested curator/category tile (a genre/mood room lists apple-curators) opens another page. */
    onCuratorClick: (id: String) -> Unit = {},
    onArtistClick: (id: String) -> Unit = {},
    /** Present for grouping pages (Music Videos) so video shelves can play in the video player. */
    playerVm: com.applemusicktv.ui.viewmodel.PlayerViewModel? = null,
    modifier: Modifier = Modifier,
) {
    val vm: CategoryViewModel = hiltViewModel()
    val state by vm.state.collectAsState()
    var menuItem by remember { mutableStateOf<Album?>(null) }

    Box(modifier.fillMaxSize().background(Color(0xFF0A0A0A))) {
        when {
            state.isLoading -> com.applemusicktv.ui.components.ShelfSkeleton()
            state.error != null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text("Couldn't load this category.", color = Color(0xFF888888), fontSize = 15.sp)
            }
            // contentPadding (not Modifier.padding) so a focused card's scaled border and
            // glow can bleed into the margin instead of being clipped at the edges.
            // No horizontal contentPadding — each shelf handles start=24/end=0 itself so the first
            // card sits at the title margin and the row bleeds off the right edge (matches Home/New).
            // Centered column anchor + deadzone (same as Home) so horizontal card moves don't
            // wobble the column; shelves below reset to the minimal spec.
            else -> androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.applemusicktv.ui.components.AmCenteredBringIntoViewSpec,
            ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 40.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (!state.hideHeader) item {
                    Column(Modifier.padding(start = 32.dp, end = 24.dp)) {
                        // Editorial hero — a wide banner with a scrim, title overlaid bottom-left.
                        state.artworkUrl?.takeIf { it.isNotBlank() }?.let { art ->
                            Box(
                                Modifier.fillMaxWidth().height(220.dp)
                                    .clip(RoundedCornerShape(16.dp)),
                            ) {
                                AsyncImage(
                                    model = art, contentDescription = state.title,
                                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                                )
                                Box(
                                    Modifier.fillMaxSize().background(
                                        Brush.verticalGradient(
                                            0f to Color.Transparent, 0.55f to Color(0x66000000), 1f to Color(0xEE000000),
                                        ),
                                    ),
                                )
                                Text(
                                    state.title, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color.White,
                                    modifier = Modifier.align(Alignment.BottomStart).padding(24.dp),
                                )
                            }
                            state.description?.takeIf { it.isNotBlank() }?.let {
                                Spacer(Modifier.height(12.dp))
                                Text(it, fontSize = 13.sp, color = Color(0xFFAAAAAA), lineHeight = 19.sp,
                                    modifier = Modifier.fillMaxWidth(0.8f))
                            }
                        } ?: run {
                            // No hero image — plain title (e.g. multirooms have none server-side).
                            Text(state.title, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            state.description?.takeIf { it.isNotBlank() }?.let {
                                Spacer(Modifier.height(10.dp))
                                Text(it, fontSize = 13.sp, color = Color(0xFFAAAAAA), lineHeight = 19.sp,
                                    modifier = Modifier.fillMaxWidth(0.75f))
                            }
                        }
                    }
                }
                fun norm(s: String) = s.trim().removePrefix("Apple Music ").removePrefix("Apple ").trim().lowercase()
                val pageTitleNorm = norm(state.title)
                items(state.sections, key = { it.title }) { section ->
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.applemusicktv.ui.components.AmMinimalBringIntoViewSpec,
                    ) {
                    Column {
                        // A shelf named after the page itself (curator/room pages do this) would print
                        // the title twice — hide the shelf header when it matches the page title after
                        // normalising away the "Apple Music" prefix and case/whitespace.
                        if (norm(section.title) != pageTitleNorm) {
                            com.applemusicktv.ui.components.SectionHeader(section.title,
                                modifier = Modifier.padding(start = 24.dp, end = 24.dp))
                        }
                        if (section.videos.isNotEmpty() && playerVm != null) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(start = 24.dp, top = 6.dp, end = 0.dp, bottom = 6.dp),
                            ) {
                                items(section.videos.size) { idx ->
                                    val v = section.videos[idx]
                                    val art = (v.artworkUrl ?: "").replace("{w}", "480").replace("{h}", "270").replace("{f}", "jpg")
                                    com.applemusicktv.ui.components.AmClickBox(
                                        onClick = { playerVm.playVideos(section.videos, idx) },
                                        onLongClick = {
                                            menuItem = Album(id = v.id, title = v.title, artistName = v.artistName,
                                                artistId = v.artistId, artworkUrl = v.artworkUrl, type = "music-videos")
                                        },
                                        // RectangleShape so the surface never clips the title/artist
                                        // text below the thumbnail (a rounded surface rounded them off).
                                        shape = androidx.compose.ui.graphics.RectangleShape,
                                        focusedScale = 1.06f,
                                        containerColor = Color.Transparent, focusedColor = Color.Transparent,
                                    ) {
                                        Column(Modifier.width(230.dp).padding(bottom = 8.dp)) {
                                            Box(Modifier.width(230.dp).height(129.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1A1A1A))) {
                                                if (v.artworkUrl != null) AsyncImage(model = art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            Text(v.title, fontSize = 12.5.sp, color = Color(0xFFF2F2F5), maxLines = 1, fontWeight = FontWeight.SemiBold)
                                            Text(v.artistName, fontSize = 10.5.sp, color = Color(0xFF8A8A8E), maxLines = 1)
                                        }
                                    }
                                }
                            }
                            return@Column
                        }
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(com.applemusicktv.ui.theme.AmTokens.Space.md),
                            contentPadding = PaddingValues(start = 24.dp, top = 6.dp, end = 0.dp, bottom = 6.dp),
                        ) {
                            items(section.albums, key = { it.id }) { dto ->
                                val isPlaylist = dto.id.startsWith("pl.") || dto.id.startsWith("p.")
                                val isCurator = dto.id.startsWith("ac-") || dto.id.startsWith("c-") || dto.id.startsWith("mr-")
                                val isStation = dto.id.startsWith("ra.")
                                val isArtist = dto.type == "artists" || dto.id.startsWith("r.")
                                val isSong = dto.type == "songs"
                                com.applemusicktv.ui.components.AmCard(
                                    title = dto.title,
                                    subtitle = dto.artistName.ifBlank { null },
                                    artworkUrl = dto.artworkUrl?.let { (it).replace("{w}", "312").replace("{h}", "312").replace("{f}", "jpg") },
                                    width = 156,
                                    onLongClick = {
                                        menuItem = Album(id = dto.id, title = dto.title, artistName = dto.artistName,
                                            artworkUrl = dto.artworkUrl, artworkBgColor = dto.artworkBgColor, type = dto.type)
                                    },
                                    onClick = {
                                        when {
                                            isCurator  -> onCuratorClick(dto.id)
                                            isStation  -> playerVm?.playStation(dto.id, (dto.artworkUrl ?: "").replace("{w}", "600").replace("{h}", "600").replace("{f}", "jpg"))
                                            isArtist   -> onArtistClick(dto.id)
                                            isSong     -> playerVm?.playSong(Album(id = dto.id, title = dto.title, artistName = dto.artistName, artworkUrl = dto.artworkUrl, artworkBgColor = dto.artworkBgColor, type = "songs"))
                                            isPlaylist -> onPlaylistClick(dto.id, dto.title, (dto.artworkUrl ?: "").replace("{w}", "500").replace("{h}", "500").replace("{f}", "jpg"))
                                            else       -> onAlbumClick(dto.id)
                                        }
                                    },
                                )
                            }
                        }
                    }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
            }
        }
        menuItem?.let { mi ->
            if (playerVm != null) com.applemusicktv.ui.components.CardContextMenu(
                item = mi, playerVm = playerVm,
                onArtist = onArtistClick, onAlbum = onAlbumClick, onDismiss = { menuItem = null },
            )
        }
    }
}
