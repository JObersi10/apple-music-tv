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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.material3.CircularProgressIndicator
import androidx.tv.material3.Text
import androidx.tv.material3.Surface
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.applemusicktv.data.model.Album
import com.applemusicktv.ui.components.AlbumCard
import com.applemusicktv.ui.components.SpotlightHeroCard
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
            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
            val listState = rememberLazyListState()
            // Immersive hero (artist-page recipe): a fixed full-width backdrop filling the top of the
            // viewport; it dims + Ken-Burns zooms as the shelves scroll up over it. 0 -> bright, 1 -> dark.
            val darkFrac by remember {
                derivedStateOf {
                    if (listState.firstVisibleItemIndex > 0) 1f
                    else (listState.firstVisibleItemScrollOffset / 600f).coerceIn(0f, 1f)
                }
            }
            val darkAnim by animateFloatAsState(darkFrac, tween(500), label = "catHeroDim")
            // Keep the hero fully in view on entry: focus lands on the first card (no hero controls here),
            // and the default spec would scroll it up and dim the hero before the user moved. Return 0
            // scroll until the first key press, then delegate to the centered spec (same trick as artist).
            val baseSpec = com.applemusicktv.ui.components.AmCenteredBringIntoViewSpec
            var userInteracted by remember { mutableStateOf(false) }
            val lockSpec = remember(baseSpec) {
                object : BringIntoViewSpec {
                    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                        if (!userInteracted) 0f else baseSpec.calculateScrollDistance(offset, size, containerSize)
                }
            }
            val heroArt = state.artworkUrl?.takeIf { it.isNotBlank() }
            // ~56% of the viewport: immersive but leaves the first shelf peeking so it's reachable.
            val heroH = maxHeight * 0.56f
            // Accent-glow backdrop (album-page recipe), NOT the cropped photo: a fixed photo backdrop
            // looked broken once shelves scrolled over it (a bright band stuck mid-screen). A soft dark
            // glow from the art's accent colour reads right behind scrolling content, and fades out as
            // you scroll down. The crisp art is shown WHOLE on top (in the list item below).
            val tint = rememberArtworkPalette(heroArt, seed = state.title).firstOrNull()?.let { c ->
                val hsv = FloatArray(3)
                android.graphics.Color.colorToHSV(
                    android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsv)
                hsv[1] = hsv[1].coerceAtMost(0.6f); hsv[2] = 0.22f
                Color(android.graphics.Color.HSVToColor(hsv))
            }
            val tintFade by animateFloatAsState(if (tint != null) 1f else 0f, tween(600), label = "catTintFade")
            if (tint != null) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val screenW = maxWidth
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = tintFade * (1f - 0.55f * darkAnim) }) {
                    // Soft top wash so the top edge isn't a hard black.
                    Box(Modifier.fillMaxWidth().fillMaxHeight(0.5f).align(Alignment.TopStart)
                        .background(Brush.verticalGradient(
                            0.0f to tint.copy(alpha = 0.32f), 1.0f to Color.Transparent)))
                    // Radial pool centred behind the poster near the top, spilling out, fading to black.
                    Box(Modifier.fillMaxSize().background(Brush.radialGradient(
                        colors = listOf(tint.copy(alpha = 0.72f), tint.copy(alpha = 0.28f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(
                            with(density) { (screenW / 2).toPx() }, with(density) { (heroH * 0.42f).toPx() }),
                        radius = with(density) { (screenW * 0.5f).toPx() },
                    )))
                }
            }
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides lockSpec,
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
                    .onPreviewKeyEvent { ev -> if (ev.type == KeyEventType.KeyDown) userInteracted = true; false },
                contentPadding = PaddingValues(bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(com.applemusicktv.ui.theme.AmTokens.Space.shelfGap),
            ) {
                if (!state.hideHeader) item {
                    if (heroArt != null) {
                        // Crisp art shown WHOLE (contained, any aspect) over the ambient wash, with the
                        // title under it. Scrolls up with the list (Apple category-page treatment).
                        Box(Modifier.fillMaxWidth().height(heroH)) {
                            Column(
                                Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                AsyncImage(
                                    model = heroArt, contentDescription = state.title,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.heightIn(max = 190.dp).widthIn(max = 380.dp)
                                        .clip(RoundedCornerShape(14.dp)),
                                )
                                Spacer(Modifier.height(16.dp))
                                Text(state.title, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White,
                                    maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                state.description?.takeIf { it.isNotBlank() }?.let {
                                    Spacer(Modifier.height(8.dp))
                                    Text(it, fontSize = 13.sp, color = Color(0xFFCFCFCF), lineHeight = 19.sp,
                                        maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth(0.7f))
                                }
                            }
                        }
                    } else {
                        // No hero image — plain title (e.g. multirooms have none server-side).
                        Column(Modifier.padding(start = 32.dp, end = 24.dp, top = 24.dp)) {
                            Text(state.title, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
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
                        // Rich curator pages (e.g. Apple Music Classical) carry Apple's own big
                        // editorial spotlight cards — same style/data shape as the Browse "New"
                        // shelf, now also read from a curator's own grouping. Reuse SpotlightHeroCard
                        // instead of the plain small-tile row below.
                        if (section.style == "spotlight") {
                            androidx.compose.runtime.CompositionLocalProvider(
                                androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.applemusicktv.ui.components.AmMinimalBringIntoViewSpec,
                            ) {
                            LazyRow(
                                contentPadding = PaddingValues(start = 24.dp, top = 6.dp, end = 0.dp, bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(section.albums, key = { it.id }, contentType = { "spotlight" }) { dto ->
                                    val album = com.applemusicktv.data.model.Album(
                                        id = dto.id, title = dto.title, artistName = dto.artistName,
                                        artworkUrl = dto.artworkUrl, type = dto.type, artworkBgColor = dto.artworkBgColor,
                                        editorialNotes = dto.editorialNotes, tagline = dto.tagline, wideArtworkUrl = dto.wideArtworkUrl,
                                    )
                                    val isPlaylist = album.id.startsWith("pl.") || album.id.startsWith("p.")
                                    val isStation = album.id.startsWith("ra.")
                                    val isCurator = album.id.startsWith("ac-") || album.id.startsWith("c-") || album.id.startsWith("mr-")
                                    val isSong = album.type == "songs"
                                    SpotlightHeroCard(
                                        album = album, width = 360,
                                        onLongClick = { menuItem = Album(id = dto.id, title = dto.title, artistName = dto.artistName,
                                            artworkUrl = dto.artworkUrl, artworkBgColor = dto.artworkBgColor, type = dto.type) },
                                        onClick = {
                                            when {
                                                isCurator  -> onCuratorClick(album.id)
                                                isStation  -> playerVm?.playStation(album.id, album.artworkUrl(600) ?: "")
                                                isPlaylist -> onPlaylistClick(album.id, album.title, album.artworkUrl(500) ?: "")
                                                isSong     -> playerVm?.playSong(album)
                                                else       -> onAlbumClick(album.id)
                                            }
                                        },
                                    )
                                }
                            }
                            }
                            return@Column
                        }
                        if (section.videos.isNotEmpty() && playerVm != null) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(start = 24.dp, top = 6.dp, end = 24.dp, bottom = 6.dp),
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
                            contentPadding = PaddingValues(start = 24.dp, top = 6.dp, end = 24.dp, bottom = 6.dp),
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
        }
        menuItem?.let { mi ->
            if (playerVm != null) com.applemusicktv.ui.components.CardContextMenu(
                item = mi, playerVm = playerVm,
                onArtist = onArtistClick, onAlbum = onAlbumClick, onDismiss = { menuItem = null },
            )
        }
    }
}
