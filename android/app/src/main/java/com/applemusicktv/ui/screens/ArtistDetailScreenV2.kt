package com.applemusicktv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.*
import coil.compose.AsyncImage
import com.applemusicktv.data.model.Album
import com.applemusicktv.data.model.Song
import com.applemusicktv.ui.components.AmCard
import com.applemusicktv.ui.components.SectionHeader
import com.applemusicktv.ui.theme.AmTokens
import com.applemusicktv.ui.viewmodel.ArtistDetailViewModel
import com.applemusicktv.ui.viewmodel.PlayerViewModel

/**
 * v2 UI-overhaul — Artist page on the shared [AmCard]/[SectionHeader]/[AmTokens] kit so it matches
 * [HomeScreenV2] / [BrowseScreenV2]. **Selected only when the New-UI flag is on**; flag off keeps the
 * original [ArtistDetailScreen]. Same [ArtistDetailViewModel] and click routing — look only.
 *
 * Apple's artist layout: full-bleed hero with the name + Play/Shuffle overlaid, then shelves (top
 * songs grid, albums, featured, similar-artist circles) in the same grammar as every other page.
 */
@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ArtistDetailScreenV2(
    playerVm: PlayerViewModel,
    onAlbumClick: (String) -> Unit,
    onArtistClick: (String) -> Unit,
    onPlaylistClick: (id: String, name: String, artworkUrl: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier,
) {
    val vm: ArtistDetailViewModel = hiltViewModel()
    val state by vm.state.collectAsState()

    if (state.isLoading) {
        Box(modifier.fillMaxSize().background(AmTokens.Color.Background), Alignment.Center) {
            CircularProgressIndicator(color = AmTokens.Color.Accent)
        }
        return
    }
    if (state.error != null) {
        Box(modifier.fillMaxSize().background(AmTokens.Color.Background), Alignment.Center) {
            Text("Error: ${state.error}", color = Color(0xFFFF3B30), fontSize = 14.sp)
        }
        return
    }

    var showAbout by remember { mutableStateOf(false) }
    var menuSong by remember { mutableStateOf<Song?>(null) }
    var addToSong by remember { mutableStateOf<Song?>(null) }
    // Focus the hero Play button once songs arrive. When opened from a music video the artist page
    // loads behind the video and, with nothing focusable, D-pad focus escaped to the nav bar (looked
    // like "focuses on Home"). Grabbing the Play button keeps focus on this page.
    val heroPlayFocus = remember { FocusRequester() }
    // Pressing Down from the hero controls must land on the FIRST Top Song (top-left), not
    // whichever column happens to align with the Play button's x (that was landing on column 2).
    val topSongsFirstFocus = remember { FocusRequester() }
    // Scroll-then-focus for Down from the hero: a plain `focusProperties { down = X }` silently
    // did nothing ("stays on top") because X (the first Top Song) isn't composed yet — the hero
    // fills the WHOLE viewport, so the very next LazyColumn item sits entirely below the fold and
    // LazyColumn never composed it. Scrolling first forces it to compose; only then does
    // requestFocus() have a real node to find. (lazyScope below is set once the LazyColumn + its
    // CoroutineScope exist, a few lines down — the lambda just needs to be declared up here so
    // the hero Row, which renders before that point in the same composable, can reference it.)
    var jumpToTopSongs: () -> Unit by remember { mutableStateOf({}) }
    // Suppress bring-into-view for the hero subtree until the initial programmatic focus has
    // landed: requestFocus() on Play otherwise scrolls the LazyColumn on open (the page visibly
    // jumps/scrolls even though Play is already on screen at the hero's bottom).
    val defaultBringIntoView = LocalBringIntoViewSpec.current
    var heroFocusSettled by remember { mutableStateOf(false) }
    // Suppress bring-into-view until the user ACTUALLY presses a key, then behave normally. The flag is
    // read INSIDE calculateScrollDistance (below), NOT by swapping which spec is provided — so there is
    // no one-frame lag: the first D-pad press sets it in onPreviewKeyEvent and the scroll that same
    // press triggers already sees it true. (The provided-spec swap lagged a frame, so the first Down
    // moved the cursor but not the list — "had to press down twice".)
    var userInteracted by remember { mutableStateOf(false) }
    // Last D-pad vertical direction (+1 Down / -1 Up): gates the hero-exit snap so focus
    // leaving UP toward the nav bar doesn't yank the list down to the songs.
    var lastKeyDirection by remember { mutableIntStateOf(0) }
    val lockSpec = remember(defaultBringIntoView) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                if (!userInteracted) return 0f
                // REWRITE (was: pass the default spec's raw delta through a dead-zone — that delta
                // comes from nested-scrollable coordinate reporting, which a Left/Right move inside
                // Top Songs' LazyRow can hand this OUTER LazyColumn as stale/rounding noise even
                // though no vertical scroll is actually needed; two dead-zone widenings (0.06x, then
                // 0.22x) still wasn't reliable, because the dead-zone only ever decides whether to
                // trust that noisy number, it never fixes the number itself). Now deterministic
                // instead: anchor the focused item's own top edge at a fixed inset, the same
                // "pick a rest position and decide the distance TO it" approach AmMinimalBringIntoViewSpec
                // uses for horizontal rows (shared Home/Browse), so a horizontal-only move can report
                // whatever stray offset it wants — it still measures as "already at rest" because the
                // target is computed from where the item SHOULD sit, not from the handed-in delta.
                val target = containerSize * 0.08f
                val d = offset - target
                return when {
                    d < -size * 0.15f -> d   // focused item sits above its rest spot → correct up to it
                    d < size * 0.35f -> 0f   // near rest (includes the horizontal-move noise) → leave it
                    else -> d                // focused item is below its rest spot → scroll down to it
                }
            }
        }
    }
    // Only auto-grab Play on FIRST entry to this back-stack entry. On return from a child
    // artist page, re-grabbing Play yanked the cursor to the top even though the scroll
    // position restored — user wants the cursor back at their last spot. Saveable so the
    // flag survives navigation away/back (scroll state is already saveable via listState).
    var heroInitialFocusDone by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.topSongs.isNotEmpty()) {
        if (state.topSongs.isNotEmpty()) {
            if (!heroInitialFocusDone) {
                kotlinx.coroutines.delay(120); runCatching { heroPlayFocus.requestFocus() }
                heroInitialFocusDone = true
                // Frame-gated suppression (Gemini-suggested refinement): bring-into-view
                // dispatch lands within a frame or two of the focus request — flip right
                // after those frames instead of an arbitrary 900ms timer.
                withFrameNanos {}; withFrameNanos {}
            } else {
                withFrameNanos {}
            }
            heroFocusSettled = true
            // userInteracted used to flip only on the user's own first key press — which raced
            // the SAME-frame focus-search resolving the hero circles' explicit `down =
            // topSongsFirstFocus` target (setting it triggers a recompose of everything reading
            // it, including lockSpec, right as that first press's directional search runs).
            // Only ever hit on the very first press after opening the page — a straight Down
            // from Play did nothing, but any later input worked, since by then the flag was
            // already true and there was nothing left to race. The suppression window this flag
            // guards is already over here (the frame-gated wait above just finished), so flip it
            // now instead of waiting on input.
            userInteracted = true
        }
    }

    val scope = rememberCoroutineScope()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    jumpToTopSongs = {
        scope.launch {
            // Top Songs (item 1) sits entirely below the fold behind the full-viewport hero, so
            // this is its FIRST composition — many SongCell images composing+requesting all at
            // once. Animating this scroll meant that burst of composition work competed with the
            // scroll's own animation frames, which is what "chops heavily" (only going down, since
            // going back up the row is already composed — nothing left to compose). A plain
            // instant jump has no animation frames to drop in the first place.
            listState.scrollToItem(1, 0)
            withFrameNanos {}                      // let that layout pass land
            runCatching { topSongsFirstFocus.requestFocus() }
        }
    }
    // Bright at the top, darker the more you scroll down. Driven by the first item's scroll offset
    // (once past item 0 it's fully dark). 0 → no dim, 1 → full dim.
    val darkFrac by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 700f).coerceIn(0f, 1f)
        }
    }
    // Smooth the dim/zoom: a focus-driven jump can scroll the full-height hero off in one
    // frame, which would snap darkFrac 0 -> 1; animating it turns that into a readable fade.
    val darkAnim by animateFloatAsState(darkFrac, tween(600), label = "heroDim")
    BoxWithConstraints(modifier.fillMaxSize().background(AmTokens.Color.Background)) {
        // Hero sizes to the viewport instead of a fixed TV height, so on a phone (short/portrait) or a
        // wide-but-short window it doesn't swallow the whole screen before the shelves. Clamped so it
        // still reads as a full-bleed banner on a big TV.
        // Immersive Apple-TV hero: the photo + controls fill the WHOLE viewport, so opening the artist
        // (focus on the hero buttons) shows the full, bright image with NO songs in view. Pressing Down
        // scrolls Top Songs up into view and the scroll-driven dim takes over. Hero item = full height →
        // the shelves sit just below the fold.
        // FULL viewport height (was 0.88x, which left a background-coloured gap under the photo
        // and read as "not fully covering"). Crop + top alignment keeps the face/framing.
        val backdropH = maxHeight
        val overlayH = maxHeight
        val heroItemH = maxHeight
        // Artist photo as a FIXED backdrop behind the scroll — flush to the very top (no black border),
        // filling from y=0 so there is no gap. A base gradient fades it into the page; a scroll-driven
        // black overlay dims it as you move down.
        // Poster first (the video's own previewFrame when there is a hero video, else the
        // editorial hero) — Apple loads image-then-video; the MotionCover below fades in over it.
        // Old editorial banner FIRST (instant), then the hero video fades in over it when loaded
        // (user: "first show the artist background picture from before, then it FADES into the
        // video"). The previewFrame poster is only the fallback when there is no banner.
        val heroBackdrop = state.heroUrl ?: state.heroPosterUrl
            ?: state.artworkUrl?.replace("{w}", "1600")?.replace("{h}", "1600")?.replace("{f}", "jpg")
        var heroVideoReady by remember(state.name, state.heroVideoUrl) { mutableStateOf(false) }
        val posterAlpha by animateFloatAsState(if (heroVideoReady) 0f else 1f, tween(550), label = "heroPosterFade")
        if (heroBackdrop != null) {
            // Prefer Apple's editorial wide hero (editorialArtwork) when the artist has one; it's the
            // banner Apple uses on its own artist pages. Falls back to the square artist photo.
            AsyncImage(
                model = heroBackdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                // Subtle Ken-Burns zoom as you scroll into the songs — the hero feels alive, not static.
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(backdropH)
                    .graphicsLayer {
                        val s = 1f + 0.06f * darkAnim; scaleX = s; scaleY = s
                        alpha = posterAlpha   // synced crossfade: banner fades out over the same 550ms the video fades in
                        transformOrigin = TransformOrigin(0.5f, 0f)
                    },
            )
            // Hero motion video (editorialVideo.motionArtistFullscreen16x9): poster shows instantly,
            // the looping video fades in over it once its first frame lands (MotionCover readyFade) —
            // Apple's own image-first-then-video recipe. The Compose gradients below sit above the
            // media-overlay plane, so the scroll dim still applies over the video.
            state.heroVideoUrl?.let { videoUrl ->
                // Same Ken-Burns scale as the poster above — without it the poster zooms with
                // scroll while the video stays put ("one easing in, the other easing out").
                Box(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().height(backdropH)
                        .graphicsLayer {
                            val s = 1f + 0.06f * darkAnim; scaleX = s; scaleY = s
                            transformOrigin = TransformOrigin(0.5f, 0f)
                        },
                ) {
                    // The shared MotionCover's default cap (720x720, a SQUARE bound meant for the
                    // small Now Playing cover) rejects a 1280x720 16:9 rendition outright (width
                    // 1280 > 720), forcing a much smaller fallback variant on this full-bleed
                    // hero — "the artist hero video is low quality". Widen it for a landscape banner.
                    MotionCover(url = videoUrl, maxVideoWidth = 1280, maxVideoHeight = 720, maxVideoBitrate = 4_000_000, onReady = { heroVideoReady = true }, modifier = Modifier.fillMaxSize())
                }
            }
            // Keep the top/middle of the photo bright; only the bottom fades to the page so the name +
            // controls stay readable over it. (Full-viewport hero, so the ramp lives in the lower third.)
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(overlayH).background(
                Brush.verticalGradient(
                    0.0f to Color(0x00000000),
                    0.52f to Color(0x00000000),
                    0.74f to Color(0x55000000),
                    1.0f to AmTokens.Color.Background,
                ),
            ))
            // Extra dim that grows with scroll — bright at top, darker going down.
            // drawBehind defers the darkAnim read to the draw phase only — a plain .background()
            // with this alpha recomposed the whole Box every animation frame during scroll (perf).
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(overlayH)
                .drawBehind { drawRect(Color.Black, alpha = 0.7f * darkAnim) })
        }
    // BringIntoViewSpec is consumed at the LazyColumn's OWN call site (not inside items), so the
    // suppression must WRAP the LazyColumn — providing it inside the hero item did nothing, which is
    // why the name still jumped to the top (and why Back jolted the list). Returns 0 scroll distance
    // until the user actually presses a key, so neither the entry focus nor the late relayout
    // (backdrop + Top Songs loading) can auto-scroll the hero away.
    CompositionLocalProvider(
        LocalBringIntoViewSpec provides lockSpec,
    ) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize()
            .onPreviewKeyEvent { ev ->
                if (ev.type == androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                    userInteracted = true
                    // lastKeyDirection must reflect the LAST arrow pressed, not just the last
                    // vertical one — otherwise a stale Down/Up value lingers across Left/Right
                    // presses, and if the hero's onFocusChanged snap (below) fires from a
                    // horizontal focus-subtree crossing, it replays the old vertical snap
                    // (animateScrollToItem) even though the user only pressed Left/Right —
                    // the reported "left or right does the same jumping vertically".
                    when (ev.key) {
                        androidx.compose.ui.input.key.Key.DirectionDown -> lastKeyDirection = 1
                        androidx.compose.ui.input.key.Key.DirectionUp -> lastKeyDirection = -1
                        androidx.compose.ui.input.key.Key.DirectionLeft,
                        androidx.compose.ui.input.key.Key.DirectionRight -> lastKeyDirection = 0
                    }
                }
                false
            },
        contentPadding = PaddingValues(bottom = 80.dp),
    ) {
        // Hero item is now transparent — the backdrop above shows through it; this just holds the
        // name + genres + Play/Shuffle/Station controls at the bottom.
        item {
            CompositionLocalProvider(
                LocalBringIntoViewSpec provides lockSpec,
            ) {
            Box(Modifier.fillMaxWidth().height(heroItemH)
                // When focus comes back UP to the hero controls, snap the list fully to the top so the
                // whole hero is restored. Default bring-into-view only scrolls enough to reveal Play,
                // leaving the hero half-cut ("doesn't go back to how it was"). Only after first input,
                // so the entry focus (list already at 0) is a no-op.
                .onFocusChanged {
                    // Snap BOTH ways, DELAYED two frames (user: going back up, "it doesn't move the
                    // artist title all the way down to reveal the background"): focus back UP here
                    // -> full hero restored, title+controls back at the very bottom (item 0 at top);
                    // focus DOWN out of the hero (last key Down, so nav-ward exits don't count) ->
                    // list fully up, Top Songs at the very top (item 1 at top). The 2-frame delay
                    // matters: same-frame bring-into-view scrolls minimally to the newly focused
                    // element and CANCELS a same-frame animateScrollToItem, landing partway —
                    // letting it finish first, then animating to the snap target, always lands fully.
                    if (!userInteracted) return@onFocusChanged
                    if (it.hasFocus) scope.launch {
                        withFrameNanos {}; withFrameNanos {}
                        listState.animateScrollToItem(0)
                    } else if (lastKeyDirection > 0) scope.launch {
                        withFrameNanos {}; withFrameNanos {}
                        listState.animateScrollToItem(1, 0)
                    }
                }) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Custom artist wordmark (editorialArtwork.musicContentColorLogoTrimmed,
                    // transparent PNG forced proxy-side) replaces the plain name when the artist
                    // has one — Apple's own artist-page treatment. Text fallback otherwise.
                    if (state.logoUrl != null) {
                        // Web uses a fixed 3:1 BoundedBox (contain) — same here, so near-square
                        // logos (Olivia Rodrigo ~1:1) stay legible instead of shrinking to a stamp.
                        AsyncImage(
                            model = state.logoUrl,
                            contentDescription = state.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.padding(horizontal = 24.dp)
                                .widthIn(max = 380.dp)
                                .aspectRatio(3f),
                        )
                    } else {
                        Text(state.name, fontSize = 44.sp, fontWeight = FontWeight.Bold, color = Color.White,
                            maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp))
                    }
                    if (state.genres.isNotEmpty())
                        Text(state.genres.joinToString(" · "), fontSize = 12.sp, color = Color(0xFFCCCCCC),
                            modifier = Modifier.padding(top = 4.dp))
                    if (state.topSongs.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                            HeroCircle(com.applemusicktv.ui.components.Glyph.SHUFFLE, size = 52, bg = Color(0x33FFFFFF), onDown = jumpToTopSongs) { playerVm.playAlbum(state.topSongs.shuffled(), 0) }
                            HeroCircle(com.applemusicktv.ui.components.Glyph.PLAY, size = 72, bg = AmTokens.Color.Accent, iconSize = 26, focusRequester = heroPlayFocus, onDown = jumpToTopSongs) { playerVm.playAlbum(state.topSongs, 0) }
                            HeroCircle(com.applemusicktv.ui.components.Glyph.RADIO, size = 52, bg = Color(0x33FFFFFF), onDown = jumpToTopSongs) { vm.playStation { songs -> playerVm.playAlbum(songs, 0) } }
                        }
                    }
                }
            }
            }
        }

        if (state.topSongs.isNotEmpty()) {
            // Artist identity persists into the list (user: name "just disappears" when the hero
            // scrolls away). Big hero view unchanged — this is a section header above Top Songs.
            item {
                Text(state.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp))
            }
            item {
                com.applemusicktv.ui.components.SongGridRow(
                    title = "Top Songs",
                    items = state.topSongs,
                    title2 = { it.title },
                    subtitle = { it.artistName },
                    artUrl = { it.artworkUrl(96) },
                    onClick = { idx -> playerVm.playAlbum(state.topSongs, idx) },
                    onLongClick = { idx -> menuSong = state.topSongs.getOrNull(idx) },
                    firstItemFocus = topSongsFirstFocus,
                )
            }
        }

        if (state.musicVideos.isNotEmpty()) {
            item { HeaderV2("Music Videos") }
            item {
                LazyRow(contentPadding = PaddingValues(start = 24.dp, top = 10.dp, end = 24.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(state.musicVideos.size) { i ->
                        val v = state.musicVideos[i]
                        com.applemusicktv.ui.components.AmClickBox(
                            onClick = { playerVm.playAlbum(state.musicVideos, i) },
                            shape = RoundedCornerShape(10.dp),
                            containerColor = Color.Transparent, focusedColor = Color.Transparent,
                            focusedScale = 1.06f,
                        ) {
                            Column(Modifier.width(250.dp).padding(bottom = 8.dp)) {
                                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(AmTokens.Color.Surface)) {
                                    if (v.artworkUrl != null) AsyncImage(model = v.artworkUrl(600), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                }
                                // Safe margins: title was clipping on the last line. Allow 2 lines with
                                // ellipsis and give it horizontal + top breathing room inside the card.
                                Text(v.title, fontSize = AmTokens.Type.TitleSize, color = AmTokens.Color.TextPrimary,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp,
                                    modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 6.dp))
                            }
                        }
                    }
                }
            }
        }

        state.latestRelease?.let { latest ->
            item { HeaderV2("Latest Release") }
            item {
                Box(Modifier.padding(start = 24.dp, top = 2.dp)) {
                    AmCard(title = latest.title, subtitle = latest.artistName.ifBlank { null },
                        artworkUrl = latest.artworkUrl(360), width = 170, onClick = { onAlbumClick(latest.id) })
                }
            }
        }

        if (state.albums.isNotEmpty()) {
            item { HeaderV2("Albums") }
            item { AlbumRowV2(state.albums, onAlbumClick) }
        }
        if (state.featuredAlbums.isNotEmpty()) {
            item { HeaderV2("Featured") }
            item { AlbumRowV2(state.featuredAlbums, onAlbumClick) }
        }
        // Artist playlists (Essentials, Deep Cuts, etc.).
        if (state.playlists.isNotEmpty()) {
            item { HeaderV2("Playlists") }
            item {
                LazyRow(contentPadding = PaddingValues(start = 24.dp, top = 10.dp, end = 24.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(AmTokens.Space.md)) {
                    items(state.playlists, key = { it.id }) { pl ->
                        AmCard(title = pl.title, subtitle = pl.artistName.ifBlank { null },
                            artworkUrl = pl.artworkUrl(312), width = 156,
                            onClick = { onPlaylistClick(pl.id, pl.title, pl.artworkUrl(500) ?: "") })
                    }
                }
            }
        }

        // About sits at the bottom (Apple order), just above Similar Artists.
        val aboutBio = (state.fullBio ?: state.bio)?.let(::stripHtml)
        val hasFacts = state.origin != null || state.born != null || state.genres.isNotEmpty()
        if (aboutBio != null || hasFacts) {
            item { HeaderV2("About ${state.name}") }
            item {
                Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (aboutBio != null) {
                        // Tap to open the full bio in a scrollable overlay (it's truncated to 8 lines here).
                        com.applemusicktv.ui.components.AmClickBox(
                            onClick = { showAbout = true },
                            modifier = Modifier.weight(1f).heightIn(min = 130.dp),
                            shape = RoundedCornerShape(AmTokens.Radius.Card),
                            containerColor = AmTokens.Color.SurfaceGlass, focusedColor = AmTokens.Color.SurfaceGlassHi,
                            focusedScale = 1.01f,
                        ) {
                            Column(Modifier.padding(18.dp)) {
                                Text(aboutBio, fontSize = 13.sp, color = AmTokens.Color.TextSecondary, lineHeight = 20.sp, maxLines = 8,
                                    overflow = TextOverflow.Ellipsis)
                                Text("Read more", fontSize = 11.sp, color = AmTokens.Color.Accent,
                                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                    if (hasFacts) {
                        Column(Modifier.width(220.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            state.origin?.let { AboutFact("FROM", it) }
                            state.born?.let { AboutFact("BORN", it) }
                            if (state.genres.isNotEmpty()) AboutFact("GENRE", state.genres.joinToString(", "))
                        }
                    }
                }
            }
        }

        if (state.similarArtists.isNotEmpty()) {
            item { HeaderV2("Similar Artists") }
            item {
                LazyRow(contentPadding = PaddingValues(start = 24.dp, top = 6.dp, end = 24.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(state.similarArtists, key = { it.id }) { a ->
                        // Circle-only focus (scale the image + white ring, no boxy dark halo). Name sits
                        // below the circle in a wide column, 2 lines, centred — so it never clips mid-word.
                        Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            com.applemusicktv.ui.components.AmClickBox(
                                onClick = { onArtistClick(a.id) },
                                shape = CircleShape,
                                containerColor = Color.Transparent, focusedColor = Color.Transparent,
                                focusedScale = 1.08f,
                            ) {
                                Box(Modifier.size(100.dp).clip(CircleShape).background(AmTokens.Color.Surface)) {
                                    if (a.artworkUrl != null) AsyncImage(
                                        model = a.artworkUrl.replace("{w}", "220").replace("{h}", "220").replace("{f}", "jpg"),
                                        contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(a.name, fontSize = AmTokens.Type.SubtitleSize, color = AmTokens.Color.TextPrimary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 14.sp)
                        }
                    }
                }
            }
        }
    }
    }

        // Full-bio dialog. A real Dialog window traps D-pad focus (a same-tree Box overlay couldn't —
        // focus still reached the list behind it). Its focusable content consumes Up/Down to scroll.
        if (showAbout) {
            val fullBio = (state.fullBio ?: state.bio)?.let(::stripHtml) ?: ""
            val scroll = rememberScrollState()
            val overlayFocus = remember { FocusRequester() }
            val scope = rememberCoroutineScope()
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { showAbout = false },
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
            ) {
                LaunchedEffect(Unit) { runCatching { overlayFocus.requestFocus() } }
                Box(Modifier.fillMaxSize().background(Color(0xF2000000)), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.fillMaxWidth(0.72f).fillMaxHeight(0.82f)
                            .clip(RoundedCornerShape(20.dp)).background(AmTokens.Color.SurfaceGlassHi).padding(32.dp)
                            .focusRequester(overlayFocus)
                            .focusable()
                            .onPreviewKeyEvent { ev ->
                                if (ev.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (ev.key) {
                                    androidx.compose.ui.input.key.Key.DirectionDown -> { scope.launch { scroll.animateScrollBy(320f) }; true }
                                    androidx.compose.ui.input.key.Key.DirectionUp -> { scope.launch { scroll.animateScrollBy(-320f) }; true }
                                    androidx.compose.ui.input.key.Key.Back, androidx.compose.ui.input.key.Key.DirectionCenter,
                                    androidx.compose.ui.input.key.Key.Enter -> { showAbout = false; true }
                                    else -> true
                                }
                            },
                    ) {
                        Text("About ${state.name}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Spacer(Modifier.height(16.dp))
                        Text(fullBio, fontSize = 15.sp, color = AmTokens.Color.TextSecondary, lineHeight = 24.sp,
                            modifier = Modifier.weight(1f).verticalScroll(scroll))
                        Spacer(Modifier.height(14.dp))
                        Text("Press OK or Back to close  ·  Up/Down to scroll", fontSize = 11.sp, color = Color(0xFF8A8A8E))
                    }
                }
            }
        }

        // Long-press a Top Song → context menu (Play Next / Add to Queue / Add to… / Go to Album).
        // Real Dialog so D-pad focus is trapped, matching Library/Playlist menus.
        menuSong?.let { s ->
            val dismiss = { menuSong = null }
            com.applemusicktv.ui.components.AmContextMenu(
                title = s.title,
                subtitle = s.artistName,
                artworkUrl = s.artworkUrl,
                onDismiss = dismiss,
                actions = buildList {
                    add(com.applemusicktv.ui.components.AmMenuAction("Play Next", com.applemusicktv.ui.components.Glyph.PLAY_NEXT) { playerVm.playNext(s); dismiss() })
                    add(com.applemusicktv.ui.components.AmMenuAction("Add to Queue", com.applemusicktv.ui.components.Glyph.QUEUE_ADD) { playerVm.addToQueue(s); dismiss() })
                    add(com.applemusicktv.ui.components.AmMenuAction("Add to…", com.applemusicktv.ui.components.Glyph.ADD_TO) { addToSong = s; dismiss() })
                    add(com.applemusicktv.ui.components.AmMenuAction("Create Station", com.applemusicktv.ui.components.Glyph.RADIO) { playerVm.createSongStation(s); dismiss() })
                    add(com.applemusicktv.ui.components.AmMenuAction("Love", com.applemusicktv.ui.components.Glyph.STAR) { playerVm.rateSong(s, 1); dismiss() })
                    add(com.applemusicktv.ui.components.AmMenuAction("Dislike", com.applemusicktv.ui.components.Glyph.CLOSE) { playerVm.rateSong(s, -1); dismiss() })
                    s.albumId?.let { alid -> add(com.applemusicktv.ui.components.AmMenuAction("Go to Album", com.applemusicktv.ui.components.Glyph.ALBUM) { onAlbumClick(alid); dismiss() }) }
                },
            )
        }
        addToSong?.let { s ->
            com.applemusicktv.ui.components.AddToDialog(playerVm, s, onDismiss = { addToSong = null })
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ArtistMenuItem(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    com.applemusicktv.ui.components.AmClickBox(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        containerColor = Color.Transparent, focusedColor = Color(0xFF2C2C2E),
    ) {
        Text(label, fontSize = 14.sp, color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }
}

@Composable
private fun HeaderV2(title: String) {
    SectionHeader(title, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp))
}

/** Apple's artistBio ships with HTML (<i>, <b>, <br>, entities). Strip tags + decode common
 *  entities so the About card shows clean prose instead of a literal "<i>". */
private fun stripHtml(s: String): String =
    s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ")
        .trim()

/** One labelled fact in the artist About column (FROM / BORN / GENRE). */
@Composable
private fun AboutFact(label: String, value: String) {
    Column {
        Text(label, fontSize = 10.sp, color = AmTokens.Color.LabelUppercase, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
        Text(value, fontSize = 14.sp, color = AmTokens.Color.TextPrimary, modifier = Modifier.padding(top = 2.dp))
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
/** Darker shade of the user's chosen accent for a focused accent-coloured control — was a
 *  hardcoded red regardless of the Settings accent picker. */
private fun darkerAccent(): Color {
    val c = com.applemusicktv.data.AccentStore.currentColor()
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsv)
    hsv[2] *= 0.78f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

@Composable
private fun HeroPill(glyph: com.applemusicktv.ui.components.Glyph, label: String, bg: Color, onClick: () -> Unit) {
    com.applemusicktv.ui.components.AmClickBox(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        containerColor = bg, focusedColor = if (bg == AmTokens.Color.Accent) darkerAccent() else Color(0x55FFFFFF),
        focusedScale = 1.06f,
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            com.applemusicktv.ui.components.Icon(glyph, size = 14.dp, color = Color.White)
            Text(label, fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Circular hero transport button (Apple iPad artist layout: Shuffle · Play · Station). */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroCircle(glyph: com.applemusicktv.ui.components.Glyph, size: Int, bg: Color, iconSize: Int = 18, focusRequester: FocusRequester? = null, onDown: (() -> Unit)? = null, onClick: () -> Unit) {
    com.applemusicktv.ui.components.AmClickBox(
        onClick = onClick,
        shape = CircleShape,
        containerColor = bg,
        focusedColor = if (bg == AmTokens.Color.Accent) darkerAccent() else Color(0x66FFFFFF),
        focusedScale = 1.12f,
        modifier = (if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            // REWRITE: a plain `focusProperties { down = target }` silently does nothing when the
            // target isn't composed yet — and it never is here, because the hero fills the WHOLE
            // viewport, so Top Songs (the very next LazyColumn item) is entirely below the fold
            // and LazyColumn hasn't composed it. That's why Down from the hero did nothing at all
            // ("stays on top") — the jump target never existed for requestFocus() to find. Fix:
            // scroll FIRST (forces Top Songs to compose), THEN request focus on it next frame.
            .then(
                if (onDown != null) Modifier.onPreviewKeyEvent { ev ->
                    if (ev.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                        ev.key == androidx.compose.ui.input.key.Key.DirectionDown
                    ) { onDown(); true } else false
                } else Modifier,
            )
            .size(size.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            com.applemusicktv.ui.components.Icon(glyph, size = iconSize.dp, color = Color.White)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun AlbumRowV2(albums: List<Album>, onAlbumClick: (String) -> Unit, firstItemFocus: FocusRequester? = null) {
    // end=24 + roomier vertical padding so the focused card's scale + glow isn't hard-cut at the
    // screen edge (Featured/Albums rows). LazyRow clips to its bounds, so the padding IS the margin.
    LazyRow(contentPadding = PaddingValues(start = 24.dp, top = 10.dp, end = 24.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(AmTokens.Space.md)) {
        itemsIndexed(albums, key = { _, it -> it.id }) { i, album ->
            AmCard(title = album.title, subtitle = album.artistName.ifBlank { null },
                artworkUrl = album.artworkUrl(312), width = 156, onClick = { onAlbumClick(album.id) },
                modifier = if (i == 0 && firstItemFocus != null) Modifier.focusRequester(firstItemFocus) else Modifier)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SongRowV2(n: Int, song: Song, onPlay: () -> Unit, onQueue: () -> Unit) {
    com.applemusicktv.ui.components.AmClickBox(
        onClick = onPlay,
        onLongClick = onQueue,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 1.dp),
        shape = RoundedCornerShape(8.dp),
        containerColor = Color.Transparent, focusedColor = AmTokens.Color.Surface,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("$n", fontSize = 13.sp, color = AmTokens.Color.TextSecondary, modifier = Modifier.width(26.dp))
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(AmTokens.Color.Surface)) {
                if (song.artworkUrl != null) AsyncImage(model = song.artworkUrl(88), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f)) {
                Text(song.title, fontSize = 14.sp, color = AmTokens.Color.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(song.albumName, fontSize = 11.sp, color = AmTokens.Color.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(song.durationFormatted, fontSize = 11.sp, color = AmTokens.Color.TextSecondary)
        }
    }
}
