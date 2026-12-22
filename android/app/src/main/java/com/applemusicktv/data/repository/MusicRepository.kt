package com.applemusicktv.data.repository

import com.applemusicktv.data.model.Album
import com.applemusicktv.data.model.Artist
import com.applemusicktv.data.model.Song
import com.applemusicktv.data.model.SongInfo
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.ServerPreferences
import com.applemusicktv.data.datasource.DirectLyricsSource
import com.applemusicktv.data.datasource.DirectMusicDataSource
import com.applemusicktv.data.network.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/** An editorial curator (e.g. "Formula 1", "Tomorrowland") — opens a page of its playlists. */
data class Curator(
    val id:         String,
    val name:       String,
    val kind:       String,   // "multiroom" | "curator" | "apple-curator"
    val isApple:    Boolean,
    val artworkUrl: String?,
)

/** A titled row of category tiles (Genres, Moods & Activities, Decades). */
data class CategoryGroup(val title: String, val items: List<Curator>)

/** Animated-artwork URLs for a song: [square] (1:1, default) and [tall] (portrait, lock-screen). */
data class MotionUrls(val square: String?, val tall: String?)

data class SearchResults(
    val songs:     List<Song>    = emptyList(),
    val albums:    List<Album>   = emptyList(),
    val artists:   List<Artist>  = emptyList(),
    val playlists: List<Album>   = emptyList(),
    val curators:  List<Curator> = emptyList(),
)

@Singleton
class MusicRepository @Inject constructor(
    private val api: ProxyApi,
    private val mutPrefs: MutPreferences,
    private val serverPrefs: ServerPreferences,
    private val direct: DirectMusicDataSource,
    private val directLyrics: DirectLyricsSource,
    private val directBrowse: com.applemusicktv.data.datasource.DirectBrowseSource,
    private val standalonePrefs: com.applemusicktv.data.StandalonePreferences,
    private val directClient: com.applemusicktv.media.AppleDirectClient,
    private val qualityPrefs: com.applemusicktv.data.AudioQualityPreferences,
    private val profilePrefs: com.applemusicktv.data.ProfilePreferences,
    private val nativeHiroProvider: com.applemusicktv.data.NativeHiroProvider,
) {
    /**
     * Standalone means *everything* on device — browse, library, search, artwork and
     * lyrics all talk to Apple directly, not just playback. The proxy is used when it's
     * reachable and standalone is off; the server-down case falls through to the same
     * direct path, which is why it doubles as the offline fallback.
     */
    // Data routing follows the raw standalone toggle, not the quality override:
    // Lossless/Atmos/Hi-Res changes only the audio source (native Hiro -> MUT AAC),
    // never whether browse/library/search/lyrics talk directly to Apple via MUT.
    private val useProxy get() = serverPrefs.serverReachable && !standalonePrefs.rawEnabled()

    /** Love (1) / Dislike (-1) / clear (0) a song (or album/playlist). Returns false if neither
     *  the direct nor (on a 404/400) the catalog-copy retry worked. */
    suspend fun setRating(id: String, type: String, value: Int): Boolean {
        // Standalone / server-down → rate directly on amp-api so love/dislike still works.
        if (!useProxy) {
            if (direct.setRating(id, type, value)) return true
            // server/routes/ratings.ts has a catalog<->library fallback retry for exactly this
            // (its own comment: "this is what fixed loving a library track"), but the standalone
            // mirror never got it — a library row whose library-* rating Apple rejects (matched/
            // uploaded rows where only the catalog copy is a valid rating target) just failed
            // outright on-device, with no retry, which is very likely the actual "ratings keeps
            // on 404" case here (Fire TV defaults to standalone, so most ratings take this path).
            if (type.startsWith("library-")) {
                val mut = mutPrefs.getMUT()
                val catId = runCatching { directClient.resolveCatalogFor(id, mut) }.getOrNull()
                if (catId != null && catId != id) {
                    val catType = type.removePrefix("library-")
                    return direct.setRating(catId, catType, value)
                }
            }
            return false
        }
        return runCatching { api.setRating(type, id, com.applemusicktv.data.network.RatingBody(value)); true }
            .getOrDefault(false)
    }

    /** Current rating: 1 loved / -1 disliked / 0 none. Used for the ⋯ menu highlight. */
    suspend fun getRating(id: String, type: String): Int {
        if (!useProxy) return direct.getRating(id, type)
        return runCatching { api.getRating(type, id).value }.getOrDefault(0)
    }

    private val _authErrorFlow = MutableSharedFlow<Unit>(replay = 0, extraBufferCapacity = 1)
    val authErrorFlow: SharedFlow<Unit> = _authErrorFlow

    private suspend fun <T> apiCall(block: suspend () -> T): Result<T> =
        runCatching { block() }.onFailure { e ->
            if (e is HttpException && e.code() == 401) _authErrorFlow.tryEmit(Unit)
        }

    // ── Catalog ───────────────────────────────────────────────────────────
    suspend fun search(term: String, limit: Int = 20): Result<SearchResults> {
        if (!useProxy) {
            return direct.search(term, limit).map { r ->
                SearchResults(songs = r.songs.map(::songFromDto), albums = r.albums.map(::albumFromDto), artists = r.artists.map(::artistFromDto),
                    playlists = r.playlists.map(::playlistToAlbum).filter { it.id.startsWith("pl.") },
                    curators = r.curators.map { Curator(it.id, it.name, it.kind, it.isApple, it.artworkUrl) })
            }
        }
        return runCatching {
            val res = api.search(term, limit)
            // The proxy backend often doesn't surface catalog playlists — fall back to a
            // direct Apple catalog search for them so the Playlists row still populates.
            // Keep only Apple editorial/curated playlists (catalog id `pl.`); drop personal
            // user playlists (`p.`), which aren't what a catalog search is meant to show.
            val playlists = (res.playlists.map(::playlistToAlbum).ifEmpty {
                runCatching { direct.search(term, limit).getOrNull()?.playlists?.map(::playlistToAlbum) }
                    .getOrNull().orEmpty()
            }).filter { it.id.startsWith("pl.") }
            val curators = res.curators.map { Curator(it.id, it.name, it.kind, it.isApple, it.artworkUrl) }
            SearchResults(songs = res.songs.map(::songFromDto), albums = res.albums.map(::albumFromDto), artists = res.artists.map(::artistFromDto), playlists = playlists, curators = curators)
        }
    }

    suspend fun getStationTracks(id: String) =
        if (!useProxy) direct.stationTracks(id).map { it.map(::songFromDto) }
        else apiCall { api.getStationTracks(id).songs.map(::songFromDto) }
    suspend fun getStationStream(id: String) =
        if (!useProxy) direct.stationStream(id)
        else apiCall { api.getStationStream(id) }
    suspend fun getAlbum(id: String) =
        if (!useProxy) direct.album(id).map(::albumFromDto)
        else apiCall { albumFromDto(api.getAlbum(id)) }

    suspend fun getAlbumTracks(id: String) =
        if (!useProxy) direct.albumTracks(id).map { it.map(::songFromDto) }
        else apiCall { api.getAlbumTracks(id).tracks.map(::songFromDto) }

    // Apple has no "related albums" endpoint — the proxy derives the shelf from the
    // album's artist relationship, which AlbumDto doesn't carry. Standalone returns
    // nothing rather than guessing; the shelf just doesn't render.
    suspend fun getRelatedAlbums(id: String) =
        if (!useProxy) direct.relatedAlbums(id).map { it.map(::albumFromDto) }
        else apiCall { api.getRelatedAlbums(id).albums.map(::albumFromDto) }

    // Music videos for an album. Proxy has a first-class route; standalone derives them from
    // the album's artist feed (same shape) so the AlbumDetail shelf works on either path.
    suspend fun getAlbumMusicVideos(id: String): Result<List<Song>> =
        if (!useProxy) runCatching {
            // Direct AlbumDto has no artist id, so derive it from a track (they carry artistId).
            val tracks = direct.albumTracks(id).getOrNull()?.map(::songFromDto).orEmpty()
            val artistId = tracks.firstOrNull { !it.artistId.isNullOrBlank() }?.artistId
                ?: return@runCatching emptyList<Song>()
            val title = direct.album(id).getOrNull()?.title?.trim()?.lowercase().orEmpty()
            val trackTitles = tracks.map { it.title.trim().lowercase() }.toSet()
            val all = direct.artistFull(artistId).getOrNull()?.musicVideos?.map(::songFromDto).orEmpty()
            // ONLY MVs from THIS album — album-name match OR the MV is for a track on the album.
            // No "all the artist's MVs" fallback (that showed every video the artist ever made).
            all.filter {
                val vTitle = it.title.trim().lowercase()
                val bare = vTitle.replace(Regex("\\s*\\(.*?(video|music video).*?\\)\\s*$"), "").trim()
                (title.length > 2 && it.albumName.trim().lowercase() == title) ||
                    vTitle in trackTitles || bare in trackTitles
            }.take(12)
        }
        else apiCall { api.getAlbumMusicVideos(id).musicVideos.map(::songFromDto) }

    suspend fun getSong(id: String) =
        if (!useProxy) direct.song(id).map(::songFromDto)
        else apiCall { songFromDto(api.getSong(id)) }

    /** Extra track metadata for the "Get Info" dialog. Never throws and never returns
     *  null in practice — an all-null [SongInfo] on any failure (or standalone miss) so
     *  the dialog still renders its TRACK rows. */
    suspend fun getSongInfo(id: String): SongInfo? = runCatching {
        if (!useProxy) {
            direct.songInfo(id)
        } else {
            api.songInfo(id).let { dto ->
                SongInfo(
                    composer      = dto.composer,
                    copyright     = dto.copyright,
                    recordLabel   = dto.recordLabel,
                    releaseDate   = dto.releaseDate,
                    isrc          = dto.isrc,
                    contentRating = dto.contentRating,
                )
            }
        }
    }.getOrDefault(SongInfo(null, null, null, null, null, null))

    suspend fun getArtist(id: String) =
        if (!useProxy) direct.artist(id).map(::artistFromDto)
        else apiCall { artistFromDto(api.getArtist(id)) }

    suspend fun getArtistFull(id: String) =
        if (!useProxy) direct.artistFull(id)
        else apiCall { api.getArtistFull(id) }

    suspend fun getArtistAlbums(id: String) =
        if (!useProxy) direct.artistAlbums(id).map { it.map(::albumFromDto) }
        else apiCall { api.getArtistAlbums(id).albums.map(::albumFromDto) }

    // ── Home ─────────────────────────────────────────────────────────────
    /** Report a play START/STOP to Apple listening history via the proxy (which
     *  injects its bearer+MUT). Proxy-mode only; standalone is a silent no-op.
     *  Fire-and-forget — callers launch it and never await playback on it. */
    suspend fun reportPlay(
        songId: String, event: String, durationMs: Long, endPositionMs: Long? = null,
        containerGlobalId: String? = null, containerLibraryId: String? = null,
        containerType: Int? = null, featureName: String? = null, albumAdamId: String? = null,
    ) {
        // Standalone-primary devices have no PC proxy to route through, so reporting must POST
        // straight to Apple from here — the proxy path was the only one that ever existed,
        // which is why Recently Played stayed empty here even after it was un-gated from
        // useProxy (there was simply nothing on the other end of that call). Device already
        // holds bearer+MUT for DRM/webPlayback, so no proxy is needed for this either.
        val utcOffset = (java.util.TimeZone.getDefault().rawOffset / 1000).toInt()
        if (!useProxy) {
            runCatching {
                val bearer = directClient.getBearer()
                val mut = mutPrefs.getMUT()
                if (bearer.isEmpty() || mut.isEmpty()) return@runCatching
                directClient.reportPlay(
                    songId = songId, event = event, durationMs = durationMs, endPositionMs = endPositionMs,
                    bearer = bearer, mut = mut, storefront = direct.storefront,
                    containerGlobalId = containerGlobalId, containerLibraryId = containerLibraryId,
                    containerType = containerType, featureName = featureName, albumAdamId = albumAdamId,
                    utcOffsetSeconds = utcOffset,
                )
            }
            return
        }
        runCatching {
            api.reportPlay(
                com.applemusicktv.data.network.ReportPlayBody(
                    songId = songId, event = event, durationMs = durationMs,
                    endPositionMs = endPositionMs,
                    utcOffsetSeconds = utcOffset,
                    containerGlobalId = containerGlobalId,
                    containerLibraryId = containerLibraryId,
                    containerType = containerType,
                    featureName = featureName,
                    albumAdamId = albumAdamId,
                )
            )
        }
    }

    /** Spotify audio features (real analysed BPM) for AutoMix tempo-lock + Get Info.
     *  Metadata only (not the playback path), so it runs in standalone too — the onset
     *  BPM it replaces is blind for the first seconds of a track and often reads 0 on
     *  the incoming crossfade deck, which silently disabled tempo-lock. Null on any
     *  miss (no Spotify match, proxy unreachable). */
    suspend fun audioFeatures(songId: String): com.applemusicktv.data.network.AudioFeaturesDto? {
        val dto = runCatching { api.getAudioFeatures(songId) }.getOrNull() ?: return null
        return if ((dto.bpm ?: 0.0) > 0.0) dto else null
    }

    suspend fun getHome() =
        if (!useProxy) runCatching { sectionsOf(directBrowse.home(mutPrefs.hasMUT())) }
        else runCatching { api.getHome() }.recoverCatching {
            // Proxy was marked reachable but the call failed (server went down between the 30s health
            // pings). Don't strand the tab empty — flip to standalone and serve Home directly.
            serverPrefs.serverReachable = false
            sectionsOf(directBrowse.home(mutPrefs.hasMUT()))
        }

    private val gradientTitleRe = Regex("^Playlists Made for You", RegexOption.IGNORE_CASE)

    // Style by title so the direct path matches the proxy: "Top Picks for You" is the big-lockup
    // hero, "Playlists Made for You" is the gradient shelf.
    private fun sectionsOf(pairs: List<Pair<String, List<com.applemusicktv.data.network.AlbumDto>>>) =
        com.applemusicktv.data.network.HomeResponse(
            sections = pairs.map { (title, albums) ->
                val style = when {
                    title.equals("Top Picks for You", ignoreCase = true) -> "picks"
                    gradientTitleRe.containsMatchIn(title) -> "gradient"
                    else -> null
                }
                com.applemusicktv.data.network.HomeSection(title, albums, style = style)
            }
        )

    suspend fun getBrowse() =
        if (!useProxy) runCatching { com.applemusicktv.data.network.HomeResponse(directBrowse.browse()) }
        else runCatching { api.getBrowse() }.recoverCatching {
            serverPrefs.serverReachable = false
            com.applemusicktv.data.network.HomeResponse(directBrowse.browse())
        }
    /** Editorial "multiroom" category page (e.g. The Sounds of Formula 1). Proxy-only for now —
     *  standalone (direct) port is a follow-up. */
    // Curator page (playlists, or grouping tabs for rich apple-curators).
    suspend fun getCurator(id: String, isApple: Boolean) =
        if (!useProxy) runCatching { direct.getCurator(id, isApple) }
        else runCatching { api.getCurator(id, if (isApple) 1 else 0) }

    // Editorial multiroom page (hand-built shelves; hero blurb on proxy only).
    /** A plain editorial room — the "see all" page opened by a shelf's "More" card. */
    suspend fun getRoom(id: String) =
        if (!useProxy) runCatching { direct.getRoom(id) }
        else runCatching { api.getRoom(id) }

    suspend fun getMultiRoom(id: String) =
        if (!useProxy) runCatching { direct.getMultiRoom(id) }
        else runCatching { api.getMultiRoom(id) }

    /** A catalog grouping page (e.g. Music Videos = grouping 34). */
    suspend fun getGrouping(id: String) =
        if (!useProxy) runCatching { direct.getGrouping(id) }
        else runCatching { api.getGrouping(id) }

    /** Shazam song-ID for an internet-radio stream (proxy-only — needs the server + shazamio). */
    suspend fun identifyStream(url: String): com.applemusicktv.data.network.IdentifyDto? =
        runCatching { api.identifyStream(url) }.getOrNull()

    // Genre/mood/decade tile grid (each tile is a curator → category page).
    suspend fun getCategories(): Result<List<CategoryGroup>> =
        if (!useProxy) runCatching { direct.getCategories().map { it.toGroup() } }
        else runCatching {
            api.getCategories().sections.map { s ->
                CategoryGroup(s.title, s.items.map { Curator(it.id, it.name, it.kind, it.isApple, it.artworkUrl) })
            }
        }

    private fun CategorySectionDto.toGroup() =
        CategoryGroup(title, items.map { Curator(it.id, it.name, it.kind, it.isApple, it.artworkUrl) })

    /** Search screen's "Browse Categories" grid — a distinct hand-curated Apple feed
     *  (recommendations?name=search-landing), not the Genres/Moods/Decades rooms above. */
    suspend fun getSearchLandingCategories(): Result<List<CategoryGroup>> =
        if (!useProxy) runCatching { direct.getSearchLandingCategories().map { it.toGroup() } }
        else runCatching {
            api.getSearchLandingCategories().sections.map { s ->
                CategoryGroup(s.title, s.items.map { Curator(it.id, it.name, it.kind, it.isApple, it.artworkUrl) })
            }
        }

    suspend fun getGenres() =
        if (!useProxy) direct.genres().map { g -> g.filter { it.name.isNotEmpty() && it.id != "34" } }
        else runCatching { api.getGenres().genres }
    suspend fun getGenreContent(id: String) =
        if (!useProxy) runCatching { sectionsOf(directBrowse.genreContent(id)) }
        else runCatching { api.getGenreContent(id) }
    suspend fun getRelatedSongs(songId: String) =
        if (!useProxy) direct.relatedSongs(songId).map { it.map(::songFromDto) }
        else runCatching { api.getRelatedSongs(songId).songs.map(::songFromDto) }

    suspend fun getGenreStation(genreId: String) =
        if (!useProxy) direct.genreStationSongs(genreId).map { it.map(::songFromDto) }
        else runCatching { emptyList<Song>() }

    // ── Lyrics ────────────────────────────────────────────────────────────
    // `only` (spicy|apple|lrclib) forces a lyrics source (the #11 picker); null = Auto order. Honoured
    // on the proxy path; standalone keeps Auto (DirectLyricsSource has its own order).
    suspend fun getLyrics(songId: String, title: String = "", artist: String = "", durationSec: Long = 0, only: String? = null) =
        if (!useProxy) runCatching {
            val lines = directLyrics.getLyrics(songId, direct.storefront, title, artist, durationSec)
            val fx = directLyrics.footerFor(songId)
            // Standalone has no single "none" signal; treat a completed empty fetch as confirmed-none.
            com.applemusicktv.data.network.LyricsResult(lines, directLyrics.creditsFor(songId),
                fx?.origin, fx?.maker, fx?.uploader, source = if (lines.isEmpty()) "none" else directLyrics.sourceFor(songId))
        } else runCatching {
            val r = api.getLyrics(songId, only)
            com.applemusicktv.data.network.LyricsResult(r.lines, r.writtenBy, r.origin, r.maker, r.uploader, r.source)
        }

    /** Warm the lyrics cache for an upcoming song so it shows instantly on switch. */
    suspend fun prefetchLyrics(songId: String, title: String, artist: String, durationSec: Long) {
        if (useProxy) return
        runCatching { directLyrics.getLyrics(songId, direct.storefront, title, artist, durationSec) }
    }

    /** Both animated-artwork variants for a song: square (default) and tall (portrait/lock-screen). */
    suspend fun getMotion(songId: String): Result<MotionUrls> =
        if (!useProxy) direct.motion(songId)
        else runCatching { api.getMotion(songId).let { MotionUrls(it.video, it.videoTall) } }

    /** Probe a personalized ra.* station's raw payload (standalone only). */
    suspend fun probeStation(id: String): Result<String> =
        if (!useProxy) direct.probeStation(id) else Result.success("")

    /** Animated cover for an editorial playlist; null in proxy mode / user playlists. */
    suspend fun getPlaylistMotion(playlistId: String): Result<String?> =
        if (!useProxy) direct.playlistMotion(playlistId) else Result.success(null)

    /** Motion loop for any card (editorial playlist / album / song), or null. Used for
     *  focus-triggered animated artwork on every shelf. Proxy exposes only song→album motion. */
    suspend fun cardMotion(id: String, type: String): String? = runCatching {
        if (useProxy) return@runCatching runCatching { api.getCardMotion(type, id).video }.getOrNull()
        when {
            id.startsWith("pl.") || type == "playlists" -> getPlaylistMotion(id).getOrNull()
            type == "albums" || id.startsWith("l.")      -> direct.albumMotion(id).getOrNull()
            type == "songs"                              -> getMotion(id).getOrNull()?.square
            else -> null
        }
    }.getOrNull()

    /** Probe whether the configured proxy server is reachable. */
    suspend fun pingServer(): Boolean =
        runCatching { api.health(); true }.getOrDefault(false)

    suspend fun getAppleStatus() =
        if (!useProxy) direct.appleStatus() else runCatching { api.appleStatus() }

    /** Pre-warm bearer token + storefront for standalone mode. */
    suspend fun prepareStandalone() {
        direct.detectStorefront()
    }

    // ── Full song stream URL ───────────────────────────────────────────────
    /**
     * Quality suffix for proxy song streams: only sent when a
     * quality toggle is on AND the active profile is a device
     * profile. MUT profiles (and quality-off) keep the stock
     * URL, so the legacy AAC path is byte-identical.
     */
    private fun qualitySuffix(): String {
        val q = qualityPrefs.requestedQuality() ?: return ""
        if (!profilePrefs.isDeviceActive()) return ""
        val pid = profilePrefs.activeIdValue() ?: return ""
        return "?q=$q&profile=$pid"
    }

    fun streamUrl(songId: String): String =
        "${serverPrefs.effectiveBaseUrl()}api/stream/$songId${qualitySuffix()}"

    fun prefetchUrl(songId: String): String =
        "${serverPrefs.effectiveBaseUrl()}api/stream/prefetch/$songId${qualitySuffix()}"

    fun serverBaseUrl(): String = serverPrefs.effectiveBaseUrl().trimEnd('/')

    // ── Library ───────────────────────────────────────────────────────────
    suspend fun getLibrarySongs(limit: Int = 25, offset: Int = 0) =
        if (!useProxy) direct.librarySongs().map { it.songs.map(::songFromDto) }
        else apiCall { api.getLibrarySongs(limit, offset).songs.map(::songFromDto) }

    /** Music videos in the user's library. Proxy-only (not on the standalone direct path yet). */
    suspend fun getLibraryMusicVideos() =
        if (!useProxy) Result.success(emptyList<Song>())
        else apiCall { api.getLibraryMusicVideos().songs.map(::songFromDto) }

    suspend fun getLibraryAlbums(limit: Int = 25, offset: Int = 0) =
        if (!useProxy) direct.libraryAlbums().map { it.albums.map(::albumFromDto) }
        else apiCall { api.getLibraryAlbums(limit, offset).albums.map(::albumFromDto) }

    suspend fun getLibraryPlaylists(limit: Int = 25) =
        if (!useProxy) direct.libraryPlaylists().map { it.playlists }
        else apiCall { api.getLibraryPlaylists(limit).playlists }

    /** The user's real Apple Music "Pins" (the official app's own Library > Pins folder) — proxy
     *  only for now, same as music videos above; there's no standalone/direct mirror yet. Read-only:
     *  no confirmed write endpoint, so this app's own pin/unpin still goes through PinsPreferences. */
    suspend fun getApplePins(): Result<List<com.applemusicktv.data.PinItem>> =
        if (!useProxy) direct.libraryPins()
        else apiCall {
            api.getLibraryPins().pins.mapNotNull { p ->
                val title = when (p.kind) {
                    "artist" -> p.name
                    "playlist" -> p.title ?: p.name
                    else -> p.title ?: p.name
                } ?: return@mapNotNull null
                val subtitle = when (p.kind) {
                    "playlist" -> p.curatorName.orEmpty()
                    "artist" -> ""
                    else -> p.artistName.orEmpty()
                }
                com.applemusicktv.data.PinItem(
                    type = p.kind, id = p.id, title = title, subtitle = subtitle, artworkUrl = p.artworkUrl,
                )
            }
        }

    // ── Library writes ──────────────────────────────────────────────────
    /** Add a song (or album/video) to the user's library. A song's catalog id is what Apple wants;
     *  a library id (starts with "i.") is already in the library, so it's a no-op success. */
    suspend fun addToLibrary(song: Song): Result<Unit> {
        if (song.id.startsWith("i.")) return Result.success(Unit)   // already a library item
        val type = if (song.isMusicVideo) "music-videos" else "songs"
        return if (!useProxy) direct.addToLibrary(song.id, type)
        else runCatching { api.addToLibrary(mapOf("id" to song.id, "type" to type)); Unit }
    }

    /** Append a song to one of the user's editable library playlists. */
    suspend fun addToPlaylist(playlistId: String, song: Song): Result<Unit> {
        // LIVE radio: currentSong.id is the STATION id (`ra.…`), not the track — adding it 500s
        // ("Unable to update tracks"). Resolve the actual now-playing track to a catalog song id by
        // searching the catalog for its title + artist, then add THAT.
        var song = song
        if (song.id.startsWith("ra.")) {
            val catId = directClient.searchCatalogSongId(song.title, song.artistName, mutPrefs.getMUT(), song.durationMs)
                ?: return Result.failure(IllegalStateException("Couldn't find \"${song.title}\" in the catalog to add"))
            song = song.copy(id = catId)
        }
        // Apple's add-to-library-playlist body needs the RIGHT resource type for the id. A library id
        // (`i.`/`l.`) is a library-songs / library-music-videos row; a catalog (numeric) id is
        // songs / music-videos. Sending "songs" for an `i.` id 404s → "Couldn't add to playlist".
        val lib = song.id.startsWith("i.") || song.id.startsWith("l.")
        val type = when {
            song.isMusicVideo && lib -> "library-music-videos"
            song.isMusicVideo        -> "music-videos"
            lib                      -> "library-songs"
            else                     -> "songs"
        }
        return if (!useProxy) direct.addToPlaylist(playlistId, song.id, type)
        else runCatching { api.addTrackToPlaylist(playlistId, mapOf("id" to song.id, "type" to type)); Unit }
    }

    /** Translate lyric lines to [to] (ISO code). Proxy-only (uses the server's keyless translator);
     *  returns empty on failure so callers just show the originals. */
    /** Native-first: when the proxy is reachable, ask Apple for its OWN per-line translation (falls to
     *  server machine-translate if Apple has none). Only if the proxy is down do we use the on-device
     *  keyless translator. Apple's translations read better and match the app's timing exactly. */
    suspend fun translateLinesForSong(songId: String, lines: List<String>, to: String): List<String> {
        if (serverPrefs.serverReachable) {
            val native = runCatching {
                api.getLyricTranslation(songId, to).lines
            }.getOrDefault(emptyList())
            // Use Apple's native translation only if it's actually present AND actually translated —
            // Apple often returns the lines unchanged (no translation available for the pair), in which
            // case fall through to Google. "Translated" = enough lines differ from the originals.
            if (native.isNotEmpty() && isUsefulTranslation(native, lines)) return native
        }
        return translateLines(lines, to)
    }

    /** True when a translation looks real: a good share of non-blank lines differ from the source. */
    private fun isUsefulTranslation(translated: List<String>, original: List<String>): Boolean {
        if (translated.size != original.size) return translated.isNotEmpty()
        var comparable = 0
        var changed = 0
        for (i in original.indices) {
            val o = original[i].trim(); val t = translated.getOrNull(i)?.trim().orEmpty()
            if (o.isBlank() || t.isBlank()) continue
            comparable++
            if (!t.equals(o, ignoreCase = true)) changed++
        }
        return comparable == 0 || changed.toFloat() / comparable >= 0.4f
    }

    suspend fun translateLines(lines: List<String>, to: String): List<String> {
        // On-device FIRST: hit the keyless Google endpoint directly from the app so translation works
        // with no proxy dependency (the user wants it on-device). Fall back to the proxy route only if
        // the direct call comes back empty (e.g. the device can't reach Google but the proxy can).
        val direct = directLyrics.translate(lines, to)
        if (direct.isNotEmpty()) return direct
        return runCatching {
            api.translate(com.applemusicktv.data.network.TranslateRequest(lines, to)).lines
        }.getOrDefault(emptyList())
    }

    suspend fun getPlaylistTracks(id: String) =
        if (!useProxy) direct.playlistTracks(id).map { it.songs.map(::songFromDto) }
        else apiCall { api.getPlaylistTracks(id).songs.map(::songFromDto) }

    suspend fun getLibraryArtists(limit: Int = 25) =
        if (!useProxy) direct.libraryArtists().map { it.map(::artistFromDto) }
        else apiCall { api.getLibraryArtists(limit).artists.map(::artistFromDto) }

    // ── Auth ──────────────────────────────────────────────────────────────
    suspend fun getAuthStatus() = api.getAuthStatus()
    suspend fun setMUT(token: String) {
        mutPrefs.setMUT(token)
        api.setMUT(mapOf("mut" to token))
    }
    suspend fun syncMUTToServer(token: String) = api.setMUT(mapOf("mut" to token))
    /** Developer token for the on-TV MusicKit "Connect to Apple Music" sign-in. Tries the proxy first,
     *  then falls back to scraping the bearer on-device so sign-in works with no PC (standalone). */
    suspend fun getDeveloperToken(): String? {
        runCatching { api.getDeveloperToken()["token"] }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        return runCatching { directClient.getBearer() }.getOrNull()?.takeIf { it.isNotBlank() }
    }
    suspend fun clearMUT() {
        mutPrefs.setMUT("")
        api.clearMUT()
    }

    // ── Profiles (MUT fallback + device/Hiro playback) ───────
    suspend fun refreshProfiles(): ProfilesResponse {
        val r = api.getProfiles()
        val serverList = r.profiles.map {
            com.applemusicktv.data.ProfileMirror(
                id = it.id, label = it.label, type = it.type,
                email = it.email, storefront = it.storefront, hasMut = it.hasMut,
            )
        }
        // Merge the on-device native account back in: the proxy list knows nothing about
        // it, and store() would otherwise wipe it on every sync. A server device profile
        // for the same email wins (dedupe); no native session drops the synthetic entry.
        val hiro = nativeHiroProvider.hiro
        val nativeEmail = hiro.loadAccountEmail()
        val hasNative = hiro.hasSessionCached()
        val serverHasSameDevice = serverList.any {
            it.type == "device" && nativeEmail != null && it.email.equals(nativeEmail, ignoreCase = true)
        }
        val merged = when {
            hasNative && !serverHasSameDevice -> serverList.filter { it.id != com.applemusicktv.data.ProfilePreferences.NATIVE_ID } +
                com.applemusicktv.data.ProfileMirror(
                    id = com.applemusicktv.data.ProfilePreferences.NATIVE_ID,
                    label = nativeEmail ?: "Native device",
                    type = "device",
                    email = nativeEmail,
                    storefront = hiro.loadSession()?.storefront,
                    hasMut = false,
                )
            else -> serverList.filter { it.id != com.applemusicktv.data.ProfilePreferences.NATIVE_ID }
        }
        // The server has no concept of the native profile at all, so its own activeId can
        // never be NATIVE_ID — if the user just activated the native account locally
        // (ProfileSwitcherViewModel.activate -> repo.activateProfile sets it via
        // setActiveLocal, then restarts the app), a later refreshProfiles() on the very
        // next boot must not let the server's stale activeId silently clobber that choice
        // back to whatever was last active server-side. Trust the local pick only when it's
        // the native row and it still exists; otherwise the server stays authoritative.
        val localActive = profilePrefs.activeIdValue()
        val active = when {
            localActive == com.applemusicktv.data.ProfilePreferences.NATIVE_ID &&
                merged.any { it.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID } -> localActive
            r.activeId != null -> r.activeId
            else -> merged.firstOrNull { it.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID }?.id
                ?: localActive?.takeIf { id -> merged.any { it.id == id } }
        }
        profilePrefs.store(merged, active)
        return r
    }

    suspend fun addMutProfile(label: String, mut: String) {
        mutPrefs.setMUT(mut)
        api.addMutProfile(CreateMutProfileBody(label = label, mut = mut))
        refreshProfiles()
    }

    suspend fun activateProfile(id: String) {
        // Native profile is local-only — no server row to activate.
        if (id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID) {
            profilePrefs.setActiveLocal(id)
            return
        }
        val r = api.activateProfile(id)
        val mut = (r["mut"] as? String)?.takeIf { it.isNotBlank() }
        if (mut != null) mutPrefs.setMUT(mut)
        refreshProfiles()
    }

    suspend fun deleteProfile(id: String) {
        // Deleting the native profile drops the on-device session too, locally only.
        if (id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID) {
            nativeHiroProvider.hiro.logout()
            profilePrefs.removeNativeProfile()
            return
        }
        api.deleteProfile(id)
        refreshProfiles()
    }

    suspend fun startDeviceLogin(email: String, password: String, label: String = "") =
        api.startDeviceLogin(DeviceLoginStartBody(email = email, password = password, label = label))

    suspend fun deviceLoginStatus(jobId: String) = api.deviceLoginStatus(jobId)

    suspend fun submitDeviceLoginCode(jobId: String, code: String) =
        api.submitDeviceLoginCode(jobId, DeviceLoginCodeBody(code = code))

    // ── Mappers ───────────────────────────────────────────────────────────
    fun songFromDto(dto: SongDto) = Song(
        id             = dto.id,
        title          = dto.title,
        artistName     = dto.artistName,
        albumName      = dto.albumName,
        durationMs     = dto.durationMs,
        popularity     = dto.popularity,
        artworkUrl     = dto.artworkUrl,
        artworkBgColor = dto.artworkBgColor,
        previewUrl     = dto.previewHlsUrl ?: dto.previewUrl,
        hasLyrics      = dto.hasLyrics,
        trackNumber    = dto.trackNumber,
        genreNames     = dto.genreNames,
        artistId       = dto.artistId,
        albumId        = dto.albumId,
        type           = dto.type,
        isVocalAttenuationAllowed = dto.isVocalAttenuationAllowed,
    )

    fun albumFromDto(dto: AlbumDto) = Album(
        id             = dto.id,
        title          = dto.title,
        artistName     = dto.artistName,
        artworkUrl     = dto.artworkUrl,
        type           = dto.type,
        artworkBgColor = dto.artworkBgColor,
        releaseDate    = dto.releaseDate,
        trackCount     = dto.trackCount,
        genreNames     = dto.genreNames,
        recordLabel    = dto.recordLabel,
        copyright      = dto.copyright,
        editorialNotes = dto.editorialNotes,
        motionUrl      = dto.motionUrl,
        tagline        = dto.tagline,
        wideArtworkUrl = dto.wideArtworkUrl,
        heroUrl        = dto.heroUrl,
        heroBgColor    = dto.heroBgColor,
        heroTextColor  = dto.heroTextColor,
    )

    /** Search playlists render as album-style cards; the "pl.*" id routes to the playlist screen. */
    private fun playlistToAlbum(dto: PlaylistDto) = Album(
        id             = dto.id,
        title          = dto.name,
        artistName     = dto.curatorName,
        artworkUrl     = dto.artworkUrl,
        artworkBgColor = dto.artworkBgColor,
    )

    fun artistFromDto(dto: ArtistDto) = Artist(
        id             = dto.id,
        name           = dto.name,
        artworkUrl     = dto.artworkUrl,
        genreNames     = dto.genreNames,
        editorialNotes = dto.editorialNotes,
    )
}
