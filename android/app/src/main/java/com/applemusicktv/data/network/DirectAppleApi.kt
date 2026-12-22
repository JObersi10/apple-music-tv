package com.applemusicktv.data.network

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.*

// ── Raw Apple Music API DTOs ──────────────────────────────────────────────

@JsonClass(generateAdapter = true)
data class AppleArtwork(
    val url: String? = null,
    val bgColor: String? = null,
) {
    fun resolved(size: Int = 500) = url
        ?.replace("{w}", "$size")?.replace("{h}", "$size")?.replace("{f}", "jpg")
}

@JsonClass(generateAdapter = true)
data class ApplePreview(val url: String? = null)

@JsonClass(generateAdapter = true)
data class AppleSongAttrs(
    val name: String = "",
    val artistName: String = "",
    val albumName: String = "",
    val durationInMillis: Long = 0,
    // Apple's per-track popularity (0..1), returned with ?extend=popularity. Drives the album's
    // grey "popular" dot (Apple gates it on a threshold — see AlbumDetailScreen).
    val popularity: Double? = null,
    val artwork: AppleArtwork? = null,
    val previews: List<ApplePreview> = emptyList(),
    val hasLyrics: Boolean = false,
    val trackNumber: Int? = null,
    val genreNames: List<String> = emptyList(),
    val isVocalAttenuationAllowed: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class AppleAlbumAttrs(
    val name: String = "",
    val artistName: String = "",
    val artwork: AppleArtwork? = null,
    val releaseDate: String? = null,
    val trackCount: Int = 0,
    val genreNames: List<String> = emptyList(),
    val recordLabel: String? = null,
    val copyright: String? = null,
    val editorialArtwork: AppleEditorialArtwork? = null,
)

/** Apple's editorial hero art flavours (same shape the artist page reads, raw/untyped there).
 *  Only a few albums carry this — all fields nullable, pick the widest flavour present. */
@JsonClass(generateAdapter = true)
data class AppleEditorialArtwork(
    val subscriptionHero: AppleHeroArt? = null,
    val bannerUber: AppleHeroArt? = null,
    val centeredFullscreenBackground: AppleHeroArt? = null,
    val storeFlowcase: AppleHeroArt? = null,
    val superHeroWide: AppleHeroArt? = null,
    val brickPlus: AppleHeroArt? = null,
)

@JsonClass(generateAdapter = true)
data class AppleHeroArt(
    val url: String? = null,
    val bgColor: String? = null,
    val textColor1: String? = null,
)

@JsonClass(generateAdapter = true)
data class AppleArtistAttrs(
    val name: String = "",
    val artwork: AppleArtwork? = null,
    val genreNames: List<String> = emptyList(),
    val editorialNotes: AppleEditorialNotes? = null,
)

@JsonClass(generateAdapter = true)
data class ApplePlaylistAttrs(
    val name: String = "",
    val curatorName: String = "",
    val artwork: AppleArtwork? = null,
    val description: AppleEditorialNotes? = null,
    // "editorial" = Apple Music's own curated playlists (Sports, etc.) — ranked first.
    val playlistType: String? = null,
)

@JsonClass(generateAdapter = true)
data class AppleRecTitle(val stringForDisplay: String = "")

@JsonClass(generateAdapter = true)
data class AppleRecAttrs(val title: AppleRecTitle? = null)

@JsonClass(generateAdapter = true)
data class AppleRecContents(val data: List<AppleItem<AppleAlbumAttrs>> = emptyList())

@JsonClass(generateAdapter = true)
data class AppleRecRelationships(val contents: AppleRecContents? = null)

@JsonClass(generateAdapter = true)
data class AppleRecItem(
    val id: String = "",
    val attributes: AppleRecAttrs? = null,
    val relationships: AppleRecRelationships? = null,
)

@JsonClass(generateAdapter = true)
data class AppleEditorialNotes(
    val standard: String? = null,
    val short: String? = null,
)

@JsonClass(generateAdapter = true)
data class AppleRelId(val id: String = "")

@JsonClass(generateAdapter = true)
data class AppleRelList(val data: List<AppleRelId> = emptyList())

@JsonClass(generateAdapter = true)
data class AppleRelationships(
    val catalog: AppleRelList? = null,
    val artists: AppleRelList? = null,
    val albums: AppleRelList? = null,
)

@JsonClass(generateAdapter = true)
data class AppleItem<T>(
    val id: String = "",
    val type: String = "",
    val attributes: T? = null,
    val relationships: AppleRelationships? = null,
)

@JsonClass(generateAdapter = true)
data class AppleList<T>(
    val data: List<T> = emptyList(),
    val next: String? = null,
)

@JsonClass(generateAdapter = true)
data class AppleSearchResults(
    val songs: AppleList<AppleItem<AppleSongAttrs>> = AppleList(),
    val albums: AppleList<AppleItem<AppleAlbumAttrs>> = AppleList(),
    val artists: AppleList<AppleItem<AppleArtistAttrs>> = AppleList(),
    val playlists: AppleList<AppleItem<ApplePlaylistAttrs>> = AppleList(),
)

@JsonClass(generateAdapter = true)
data class AppleSearchResponse(val results: AppleSearchResults = AppleSearchResults())

// ── Normalizers → existing ProxyApi DTOs ─────────────────────────────────

fun AppleItem<AppleSongAttrs>.toSongDto() = SongDto(
    id             = id,
    type           = type.ifEmpty { "songs" },
    title          = attributes?.name ?: "",
    artistName     = attributes?.artistName ?: "",
    albumName      = attributes?.albumName ?: "",
    artistId       = relationships?.artists?.data?.firstOrNull()?.id,
    albumId        = relationships?.albums?.data?.firstOrNull()?.id,
    durationMs     = attributes?.durationInMillis ?: 0,
    popularity     = attributes?.popularity,
    artworkUrl     = attributes?.artwork?.url,
    artworkBgColor = attributes?.artwork?.bgColor,
    previewUrl     = attributes?.previews?.firstOrNull()?.url,
    previewHlsUrl  = null,
    hasLyrics      = attributes?.hasLyrics ?: false,
    trackNumber    = attributes?.trackNumber,
    genreNames     = attributes?.genreNames ?: emptyList(),
    isVocalAttenuationAllowed = attributes?.isVocalAttenuationAllowed ?: true,
)

fun AppleItem<AppleAlbumAttrs>.toAlbumDto(): AlbumDto {
    val ea = attributes?.editorialArtwork
    val heroArt = ea?.subscriptionHero ?: ea?.bannerUber ?: ea?.centeredFullscreenBackground
        ?: ea?.storeFlowcase ?: ea?.superHeroWide ?: ea?.brickPlus
    val heroUrl = heroArt?.url?.replace("{w}", "1600")?.replace("{h}", "900")?.replace("{f}", "jpg")
    return AlbumDto(
        id             = id,
        title          = attributes?.name ?: "",
        artistName     = attributes?.artistName ?: "",
        artworkUrl     = attributes?.artwork?.url,
        artworkBgColor = attributes?.artwork?.bgColor,
        releaseDate    = attributes?.releaseDate,
        trackCount     = attributes?.trackCount ?: 0,
        genreNames     = attributes?.genreNames ?: emptyList(),
        recordLabel    = attributes?.recordLabel,
        copyright      = attributes?.copyright,
        heroUrl        = heroUrl,
        heroBgColor    = heroArt?.bgColor?.let { "#$it" },
        heroTextColor  = heroArt?.textColor1?.let { "#$it" },
    )
}

fun AppleItem<AppleArtistAttrs>.toArtistDto() = ArtistDto(
    id             = id,
    name           = attributes?.name ?: "",
    artworkUrl     = attributes?.artwork?.url,
    genreNames     = attributes?.genreNames ?: emptyList(),
    editorialNotes = attributes?.editorialNotes?.standard,
)

/** Playlists surface in search folded into the album grid (id "pl.*" routes to the
 *  playlist screen). Named distinctly from the album mapper — same erased signature. */
fun AppleItem<ApplePlaylistAttrs>.toPlaylistAlbumDto() = AlbumDto(
    id             = id,
    title          = attributes?.name ?: "",
    artistName     = attributes?.curatorName ?: "",
    artworkUrl     = attributes?.artwork?.url,
    artworkBgColor = attributes?.artwork?.bgColor,
    releaseDate    = null,
)

fun AppleItem<ApplePlaylistAttrs>.toPlaylistDto() = PlaylistDto(
    id             = id,
    name           = attributes?.name ?: "",
    curatorName    = attributes?.curatorName ?: "",
    artworkUrl     = attributes?.artwork?.resolved(),
    artworkBgColor = attributes?.artwork?.bgColor,
    description    = attributes?.description?.short,
)

// ── Live-radio playback assets ────────────────────────────────────────────
@JsonClass(generateAdapter = true)
data class PlayAssetsResp(val results: PlayResults? = null)
@JsonClass(generateAdapter = true)
data class PlayResults(val assets: List<PlayAsset> = emptyList())
@JsonClass(generateAdapter = true)
data class PlayAsset(
    val url: String? = null,
    val keyServerUrl: String? = null,
    val widevineKeyCertificateUrl: String? = null,
)

// ── Retrofit interface (base URL: https://amp-api-edge.music.apple.com/) ─

interface DirectAppleApi {

    @GET("v1/catalog/{sf}/search")
    suspend fun search(
        @Path("sf") storefront: String,
        @Query("term") term: String,
        @Query("limit") limit: Int = 20,
        @Query("types") types: String = "songs,albums,artists,playlists",
    ): AppleSearchResponse

    @GET("v1/me/library/songs")
    suspend fun librarySongs(
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
        @Query("include") include: String = "catalog",
    ): AppleList<AppleItem<AppleSongAttrs>>

    @GET("v1/me/library/albums")
    suspend fun libraryAlbums(
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
    ): AppleList<AppleItem<AppleAlbumAttrs>>

    @GET("v1/me/library/playlists")
    suspend fun libraryPlaylists(
        @Query("limit") limit: Int = 100,
        @Query("include") include: String = "catalog",
    ): AppleList<AppleItem<ApplePlaylistAttrs>>

    /** Real Apple Music "Pins" — standalone mirror of `server/src/routes/library.ts` GET /pins.
     *  Raw JSON (polymorphic song/album/playlist/artist/music-video stubs + an included/resources
     *  lookup table, same shape the proxy route already parses) — parsed in
     *  [com.applemusicktv.data.datasource.DirectMusicDataSource.libraryPins]. Absolute @Url: the
     *  server deliberately hits `amp-api.music.apple.com` (non-edge) for this one, not the
     *  `amp-api-edge` host this interface otherwise defaults to — matched here for the same
     *  real result, not this interface's usual base. */
    @GET
    suspend fun libraryPins(
        @Url url: String = "https://amp-api.music.apple.com/v1/me/library/pins",
        @QueryMap params: Map<String, String> = mapOf(
            "art[url]" to "f",
            "fields[artists]" to "artwork",
            "format[resources]" to "map",
            "include[library-artists]" to "catalog",
            "include[library-music-videos]" to "albums,playlists,artists",
            "include[library-songs]" to "albums,playlists,artists",
            "l" to "en-US",
            "limit" to "30",
            "meta" to "libraryPin",
            "platform" to "web",
        ),
    ): Map<String, Any>

    // ── Library writes ──────────────────────────────────────────────────
    // Add a catalog item to the library. Empty body; ids[<type>]=<id> query. Returns 202.
    @POST("v1/me/library")
    suspend fun addToLibrary(@QueryMap ids: Map<String, String>): retrofit2.Response<Unit>

    // Love (value 1) / Dislike (-1) a catalog or library item directly on amp-api (standalone path).
    // Body shape is Apple's: {type:"rating",attributes:{value}}. DELETE clears it.
    @retrofit2.http.PUT("v1/me/ratings/{type}/{id}")
    suspend fun setRating(
        @Path("type") type: String,
        @Path("id") id: String,
        @Body body: AmpRatingBody,
    ): retrofit2.Response<Unit>

    @retrofit2.http.DELETE("v1/me/ratings/{type}/{id}")
    suspend fun clearRating(
        @Path("type") type: String,
        @Path("id") id: String,
    ): retrofit2.Response<Unit>

    // Current rating for the loved/disliked highlight. 404 = no rating (value 0).
    @GET("v1/me/ratings/{type}/{id}")
    suspend fun getRating(
        @Path("type") type: String,
        @Path("id") id: String,
    ): retrofit2.Response<RatingsEnvelope>

    // Append tracks to an editable library playlist.
    @POST("v1/me/library/playlists/{id}/tracks")
    suspend fun addTracksToPlaylist(
        @Path("id") id: String,
        @Body body: AddTracksBody,
    ): retrofit2.Response<Unit>

    @GET("v1/me/library/playlists/{id}/tracks")
    suspend fun playlistTracks(
        @Path("id") id: String,
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
    ): AppleList<AppleItem<AppleSongAttrs>>

    @GET("v1/catalog/{sf}/playlists/{id}/tracks")
    suspend fun catalogPlaylistTracks(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
    ): AppleList<AppleItem<AppleSongAttrs>>

    @GET("v1/me/recommendations")
    suspend fun recommendations(
        @Query("limit") limit: Int = 20,
        @Query("include[personal-recommendation]") include: String = "contents",
    ): AppleList<AppleRecItem>

    @GET("v1/me/library/recently-added")
    suspend fun recentlyAdded(@Query("limit") limit: Int = 20): AppleList<AppleItem<AppleAlbumAttrs>>

    @GET("v1/me/storefront")
    suspend fun storefront(): AppleList<AppleItem<Map<String, Any>>>

    // ── Detail endpoints (standalone port of the proxy's album/artist routes) ──

    @GET("v1/catalog/{sf}/albums/{id}")
    suspend fun catalogAlbum(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("extend") extend: String = "editorialArtwork",
    ): AppleList<AppleItem<AppleAlbumAttrs>>

    @GET("v1/catalog/{sf}/albums/{id}/tracks")
    suspend fun catalogAlbumTracks(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("limit") limit: Int = 100,
        // include=artists so each track carries relationships.artists → toSongDto fills artistId.
        // Without it artistId is null on the direct path, which breaks album MVs, the popular dot,
        // and related albums (all resolve the artist from a track).
        @Query("include") include: String = "artists",
        // extend=popularity → attributes.popularity for the grey popular dot (Apple's own signal).
        @Query("extend") extend: String = "popularity",
    ): AppleList<AppleItem<AppleSongAttrs>>

    /** Library albums need the library endpoint; `include=catalog` gives us the id. */
    @GET("v1/me/library/albums/{id}")
    suspend fun libraryAlbum(
        @Path("id") id: String,
        @Query("include") include: String = "catalog",
    ): AppleList<AppleItem<AppleAlbumAttrs>>

    @GET("v1/me/library/albums/{id}/tracks")
    suspend fun libraryAlbumTracks(
        @Path("id") id: String,
        @Query("include") include: String = "catalog",
        @Query("limit") limit: Int = 100,
    ): AppleList<AppleItem<AppleSongAttrs>>

    @GET("v1/catalog/{sf}/songs/{id}")
    suspend fun catalogSong(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("include") include: String = "artists,albums",
    ): AppleList<AppleItem<AppleSongAttrs>>

    /** Raw catalog song — extra attributes (composerName/isrc/releaseDate/contentRating)
     *  and the albums relationship's attributes (copyright/recordLabel) aren't on the
     *  typed DTOs, so songInfo reads them straight off the payload. */
    @GET("v1/catalog/{sf}/songs/{id}")
    suspend fun catalogSongRaw(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("include") include: String = "albums",
    ): Map<String, Any>

    /** Raw library song, for songInfo's catalog-relationship read (see catalogSongRaw). */
    @GET("v1/me/library/songs/{id}")
    suspend fun librarySongRaw(
        @Path("id") id: String,
        @Query("include") include: String = "catalog,albums",
    ): Map<String, Any>

    @GET("v1/me/library/songs/{id}")
    suspend fun librarySong(
        @Path("id") id: String,
        @Query("include") include: String = "catalog,artists,albums",
    ): AppleList<AppleItem<AppleSongAttrs>>

    @GET("v1/catalog/{sf}/artists/{id}")
    suspend fun catalogArtist(
        @Path("sf") storefront: String,
        @Path("id") id: String,
    ): AppleList<AppleItem<AppleArtistAttrs>>

    @GET("v1/me/library/artists/{id}")
    suspend fun libraryArtist(
        @Path("id") id: String,
        @Query("include") include: String = "catalog",
    ): AppleList<AppleItem<AppleArtistAttrs>>

    @GET("v1/me/library/artists")
    suspend fun libraryArtists(
        @Query("limit") limit: Int = 100,
        @Query("offset") offset: Int = 0,
        // catalog relationship carries the artist id we can resolve artwork from
        @Query("include") include: String = "catalog",
    ): AppleList<AppleItem<AppleArtistAttrs>>

    /** Batch catalog artist lookup — used to backfill artwork for library artists. */
    @GET("v1/catalog/{sf}/artists")
    suspend fun catalogArtistsByIds(
        @Path("sf") storefront: String,
        @Query("ids") ids: String,
    ): AppleList<AppleItem<AppleArtistAttrs>>

    /** Raw JSON — the artist page renders straight off Apple's `views` payload. */
    @GET("v1/catalog/{sf}/artists/{id}")
    suspend fun catalogArtistFull(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("views") views: String =
            "top-songs,latest-release,full-albums,featured-albums,similar-artists,top-music-videos,playlists",
        @Query("extend") extend: String = "editorialArtwork,editorialVideo,artistBio,bornOrFormed,origin",
    ): Map<String, Any>

    @GET("v1/catalog/{sf}/artists/{id}/albums")
    suspend fun catalogArtistAlbums(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("limit") limit: Int = 50,
    ): AppleList<AppleItem<AppleAlbumAttrs>>

    /** Motion artwork lives on the album, so a song has to be resolved to one first. */
    @GET("v1/catalog/{sf}/albums/{id}")
    suspend fun catalogAlbumWithMotion(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("extend") extend: String = "editorialVideo",
    ): Map<String, Any>

    /** Apple radio rolling queue — POST returns a small batch of catalog songs each call.
     *  (Verified via the web player: GET / /next / /queue all 405; only POST next-tracks works.) */
    @POST("v1/me/stations/next-tracks/{id}")
    suspend fun stationNextTracks(
        @Path("id") id: String,
        @Body body: Map<String, String> = emptyMap(),
    ): AppleList<AppleItem<AppleSongAttrs>>

    /** Raw station resource — used to probe what a personalized ra.* mix exposes. */
    @GET("v1/catalog/{sf}/stations/{id}")
    suspend fun catalogStation(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("include") include: String = "tracks,contents,radio-show",
    ): Map<String, Any>

    /** Batch station fetch (comma-separated ids) — used to seed the Radio page's live-station grid. */
    @GET("v1/catalog/{sf}/stations")
    suspend fun catalogStationsByIds(
        @Path("sf") storefront: String,
        @Query("ids") ids: String,
    ): Map<String, Any>

    /** Live-radio playback assets. Absolute @Url — lives on amp-api.music.apple.com, not the
     *  amp-api-edge base. The auth interceptor still adds bearer + Music-User-Token (both required). */
    @GET
    suspend fun playAssets(
        @Url url: String,
        @QueryMap params: Map<String, String>,
    ): PlayAssetsResp

    /** Editorial playlists carry their own motion artwork, same shape as albums. */
    @GET("v1/catalog/{sf}/playlists/{id}")
    suspend fun catalogPlaylistWithMotion(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("extend") extend: String = "editorialVideo",
    ): Map<String, Any>

    /** Apple's charts — what the proxy's Browse tab is built from. */
    @GET("v1/catalog/{sf}/charts")
    suspend fun charts(
        @Path("sf") storefront: String,
        @Query("types") types: String = "albums,playlists",
        @Query("limit") limit: Int = 20,
        @Query("genre") genre: String? = null,
    ): Map<String, Any>

    @GET("v1/me/recent/played")
    suspend fun recentPlayed(
        @Query("limit") limit: Int = 20,
        @Query("types") types: String? = null,
    ): Map<String, Any>

    @GET("v1/catalog/{sf}/groupings")
    suspend fun groupings(
        @Path("sf") storefront: String,
        @Query("ids") ids: String = "music-browse",
        @Query("include") include: String = "contents",
        @Query("limit") limit: Int = 8,
    ): Map<String, Any>

    /** The real music.apple.com Browse/New page — a single editorial GROUPING (name="music") whose
     *  default tab holds every shelf in Apple's order. With the MUT header it comes personalized. */
    @GET("v1/editorial/{sf}/groupings")
    suspend fun editorialGrouping(
        @Path("sf") storefront: String,
        @Query("name") name: String = "music",
        @Query("l") l: String = "en-US",
        @Query("platform") platform: String = "web",
        @Query("include") include: String = "tabs",
        @Query("extend") extend: String = "editorialArtwork",
        @Query("art[url]") artUrl: String = "f",
        @Query("limit[contents]") limitContents: Int = 24,
    ): Map<String, Any>

    /** Raw search — the typed one only maps songs/albums/artists. */
    @GET("v1/catalog/{sf}/search")
    suspend fun searchRaw(
        @Path("sf") storefront: String,
        @Query("term") term: String,
        @Query("types") types: String,
        @Query("limit") limit: Int = 10,
    ): Map<String, Any>

    @GET("v1/me/recommendations")
    suspend fun recommendationsRaw(
        @Query("limit") limit: Int = 20,
        @Query("include[personal-recommendation]") include: String = "contents",
    ): Map<String, Any>

    @GET("v1/catalog/{sf}/genres")
    suspend fun catalogGenres(
        @Path("sf") storefront: String,
        @Query("limit") limit: Int = 200,
    ): AppleList<AppleItem<AppleGenreAttrs>>

    // ── Editorial categories: curators + multirooms (standalone parity) ───────
    @GET("v1/catalog/{sf}/search")
    suspend fun edSearch(
        @Path("sf") storefront: String,
        @Query("term") term: String,
        @Query("types") types: String,
        @Query("with") with: String = "serverBubbles,topResults",
        @Query("limit") limit: Int = 6,
        @Query("platform") platform: String = "web",
        @Query("l") l: String = "en-US",
    ): EdSearchResponse

    @GET("v1/catalog/{sf}/{kind}/{id}")
    suspend fun edCurator(
        @Path("sf") storefront: String,
        @Path("kind") kind: String,
        @Path("id") id: String,
        @Query("include") include: String = "grouping,playlists",
        @Query("extend") extend: String = "editorialArtwork",
        @Query("limit[curators:playlists]") plLimit: Int = 10,
        @Query("l") l: String = "en-US",
        @Query("platform") platform: String = "web",
    ): EdDataResponse

    @GET("v1/editorial/{sf}/groupings/{id}")
    suspend fun edGrouping(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("include") include: String = "tabs",
        @Query("extend") extend: String = "editorialArtwork",
        @Query("l") l: String = "en-US",
        @Query("platform") platform: String = "web",
    ): EdDataResponse

    @GET("v1/editorial/{sf}/rooms/{id}")
    suspend fun edRoom(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("include") include: String = "contents",
        @Query("extend") extend: String = "editorialArtwork",
        @Query("limit[contents]") contentsLimit: Int = 200,
        @Query("l") l: String = "en-US",
        @Query("platform") platform: String = "web",
    ): EdDataResponse

    @GET("v1/editorial/{sf}/multirooms/{id}")
    suspend fun edMultiRoom(
        @Path("sf") storefront: String,
        @Path("id") id: String,
        @Query("extend") extend: String = "editorialArtwork",
        @Query("include[albums]") incAlbums: String = "artists",
        @Query("l") l: String = "en-US",
        @Query("platform") platform: String = "web",
    ): EdDataResponse

    /** Named recommendations feed — e.g. name="search-landing" is the real Search screen's
     *  "Browse Categories" grid on music.apple.com. Shape is too irregular (a resources map keyed
     *  by arbitrary ids, split across several differently-typed shelves) for a typed Moshi model,
     *  so this returns the raw body for org.json parsing in DirectMusicDataSource. */
    @GET("v1/recommendations/{sf}")
    suspend fun recommendations(
        @Path("sf") storefront: String,
        @Query("name") name: String,
        @Query("types") types: String,
        @Query("art[url]") artUrl: String = "c,f",
        @Query("extend") extend: String = "editorialArtwork",
        @Query("format[resources]") formatResources: String = "map",
        @Query("l") l: String = "en-US",
        @Query("omit[resource]") omitResource: String = "autos",
        @Query("platform") platform: String = "web",
    ): okhttp3.ResponseBody
}

@JsonClass(generateAdapter = true)
data class AppleGenreAttrs(val name: String = "")

// ── Editorial discovery DTOs (curators + multirooms) ─────────────────────────
@JsonClass(generateAdapter = true)
data class EdArtwork(val url: String? = null, val bgColor: String? = null)

@JsonClass(generateAdapter = true)
data class EdLink(val feature: String? = null, val url: String? = null)

@JsonClass(generateAdapter = true)
data class EdNotes(val name: String? = null, val tagline: String? = null)

@JsonClass(generateAdapter = true)
data class EdEditorialArtwork(
    val subscriptionCover: EdArtwork? = null,
    val brandLogo: EdArtwork? = null,
    val superHeroWide: EdArtwork? = null,
    val subscriptionHero: EdArtwork? = null,
)

@JsonClass(generateAdapter = true)
data class EdAttrs(
    val name: String? = null,
    val title: String? = null,
    val artistName: String? = null,
    val curatorName: String? = null,
    val artwork: EdArtwork? = null,
    val url: String? = null,
    val link: EdLink? = null,
    val editorialNotes: EdNotes? = null,
    val editorialArtwork: EdEditorialArtwork? = null,
    val editorialElementKind: String? = null,
)

@JsonClass(generateAdapter = true)
data class EdRels(
    val children: EdListRel? = null,
    val contents: EdListRel? = null,
    val tabs: EdListRel? = null,
    val grouping: EdListRel? = null,
    val playlists: EdListRel? = null,
)

@JsonClass(generateAdapter = true)
data class EdItem(
    val id: String = "",
    val type: String = "",
    val attributes: EdAttrs? = null,
    val relationships: EdRels? = null,
)

@JsonClass(generateAdapter = true)
data class EdListRel(val data: List<EdItem> = emptyList())

@JsonClass(generateAdapter = true)
data class EdSearchResponse(val results: Map<String, EdListRel> = emptyMap())

@JsonClass(generateAdapter = true)
data class EdDataResponse(val data: List<EdItem> = emptyList())
