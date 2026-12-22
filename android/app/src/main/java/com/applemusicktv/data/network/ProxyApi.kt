package com.applemusicktv.data.network

import com.squareup.moshi.JsonClass
import retrofit2.http.*

@JsonClass(generateAdapter = true)
data class RatingBody(val value: Int)

@JsonClass(generateAdapter = true)
data class RatingValue(val value: Int = 0)

/** Play-reporting (Apple listening history) — proxy injects live bearer+MUT server-side. */
data class ReportPlayBody(
    val songId: String,
    val event: String,                 // "start" | "stop"
    val durationMs: Long = 0,
    val endPositionMs: Long? = null,
    val utcOffsetSeconds: Int? = null,
    // Playlist context (web-player container-ids): which playlist the song was played FROM.
    val containerGlobalId: String? = null,    // pl.* catalog playlist
    val containerLibraryId: String? = null,   // p.* library playlist
    val containerType: Int? = null,           // 2 = playlist (spec capture)
    val featureName: String? = null,          // e.g. "playlist_detail"
    val albumAdamId: String? = null,          // catalog album adam id (HAR: container-type 3)
)

/** Spotify audio features via the proxy ({} → all-null on a miss). */
data class AudioFeaturesDto(
    val bpm: Double? = null,
    val key: Int? = null,
    val timeSignature: Int? = null,
    val loudnessDb: Double? = null,
    val danceability: Double? = null,
    val energy: Double? = null,
)

@JsonClass(generateAdapter = true)
data class SongInfoDto(
    val composer:      String? = null,
    val copyright:     String? = null,
    val recordLabel:   String? = null,
    val releaseDate:   String? = null,
    val isrc:          String? = null,
    val contentRating: String? = null,
)

@JsonClass(generateAdapter = true)
data class SongDto(
    val id:             String,
    val type:           String       = "songs",
    val title:          String,
    val artistName:     String,
    val artistId:       String? = null,
    val albumId:        String? = null,
    val albumName:      String,
    val durationMs:     Long,
    val popularity:     Double?      = null,
    val artworkUrl:     String?,
    val artworkBgColor: String?,
    val previewUrl:     String?,
    val previewHlsUrl:  String?,
    val hasLyrics:      Boolean      = false,
    val trackNumber:    Int?         = null,
    val genreNames:     List<String> = emptyList(),
    /** Sing gate from the proxy's normaliseSong (catalog attr `isVocalAttenuationAllowed`).
     *  Default true so older proxy payloads without the field stay eligible. */
    val isVocalAttenuationAllowed: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class AlbumDto(
    val id:             String,
    val title:          String,
    val artistName:     String,
    val artworkUrl:     String?,
    val type:           String       = "albums",
    val artworkBgColor: String?,
    val releaseDate:    String?,
    val trackCount:     Int          = 0,
    val genreNames:     List<String> = emptyList(),
    val recordLabel:    String?      = null,
    val copyright:      String?      = null,
    val editorialNotes: String?      = null,
    val isMasteredForItunes: Boolean = false,
    /** Square motion-artwork HLS loop (Apple `editorialVideo.motionSquareVideo1x1`). Only populated
     *  for shelves we deliberately animate — today just "Playlists Made for You". */
    val motionUrl:      String?      = null,
    /** Editorial tagline for spotlight cards ("New Release", "New Music Daily"). */
    val tagline:        String?      = null,
    /** Pre-filled landscape editorial image URL (superHeroWide/subscriptionHero/storeFlowcase). */
    val wideArtworkUrl: String?      = null,
    /** Apple editorial hero colour (editorialArtwork), same recipe as the artist page — themes
     *  AlbumDetail's backdrop when present; null for most albums (no editorial art). */
    val heroUrl:        String?      = null,
    val heroBgColor:    String?      = null,
    val heroTextColor:  String?      = null,
)

@JsonClass(generateAdapter = true)
data class ArtistDto(
    val id:             String,
    val name:           String,
    val artworkUrl:     String?,
    val genreNames:     List<String> = emptyList(),
    val editorialNotes: String?      = null,
)

@JsonClass(generateAdapter = true)
data class SimilarArtistDto(
    val id:         String,
    val name:       String,
    val artworkUrl: String?,
)

@JsonClass(generateAdapter = true)
data class IdentifyDto(
    val title:   String? = null,
    val artist:  String? = null,
    val artwork: String? = null,
)

@JsonClass(generateAdapter = true)
data class ArtistFullDto(
    val id:             String,
    val name:           String,
    val artworkUrl:     String?,
    val heroUrl:        String?               = null,
    val logoUrl:        String?               = null,
    val logoAspect:     Float?                = null,
    val heroVideoUrl:   String?               = null,
    val heroPosterUrl:  String?               = null,
    val heroBgColor:    String?               = null,
    val heroTextColor:  String?               = null,
    val genreNames:     List<String>          = emptyList(),
    val editorialNotes: String?               = null,
    val origin:         String?               = null,
    val bornOrFormed:   String?               = null,
    val artistBio:      String?               = null,
    val topSongs:       List<SongDto>         = emptyList(),
    val musicVideos:    List<SongDto>         = emptyList(),
    val latestRelease:  AlbumDto?             = null,
    val albums:         List<AlbumDto>        = emptyList(),
    val featuredAlbums: List<AlbumDto>        = emptyList(),
    val playlists:      List<AlbumDto>        = emptyList(),
    val similarArtists: List<SimilarArtistDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class PlaylistDto(
    val id:             String,
    val name:           String,
    val curatorName:    String,
    val artworkUrl:     String?,
    val artworkBgColor: String?,
    val description:    String?,
    val playlistType:   String? = null,
) {
    fun artworkUrl(size: Int) = artworkUrl
        ?.replace("{w}", "$size")
        ?.replace("{h}", "$size")
        ?.replace("{f}", "jpg")
}

@JsonClass(generateAdapter = true)
data class CuratorDto(
    val id:         String,
    val name:       String,
    val kind:       String  = "curator",   // "multiroom" | "curator" | "apple-curator"
    val isApple:    Boolean = false,
    val artworkUrl: String? = null,
)

@JsonClass(generateAdapter = true)
data class SearchResponse(
    val songs:     List<SongDto>     = emptyList(),
    val albums:    List<AlbumDto>    = emptyList(),
    val artists:   List<ArtistDto>   = emptyList(),
    val playlists: List<PlaylistDto> = emptyList(),
    val curators:  List<CuratorDto>  = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TracksResponse(val tracks: List<SongDto>, val next: String? = null)

@JsonClass(generateAdapter = true)
data class AlbumsResponse(val albums: List<AlbumDto> = emptyList())

@JsonClass(generateAdapter = true)
data class SongsResponse(val songs: List<SongDto> = emptyList())

data class MusicVideosResponse(val musicVideos: List<SongDto> = emptyList())

@JsonClass(generateAdapter = true)
data class StationStreamResponse(
    val liveStreamUrl: String? = null,
    val drmKeyUri:     String? = null,   // Widevine key server (linear.tv.apple.com)
    val certUrl:       String? = null,   // Widevine service certificate URL
    val wvKeyUri:      String? = null,   // Widevine EXT-X-KEY URI → license body `uri`
    val adamId:        String? = null,
    val isLive:        Boolean = true,
)

@JsonClass(generateAdapter = true)
data class LibrarySongsResponse(val songs: List<SongDto> = emptyList())

@JsonClass(generateAdapter = true)
data class LibraryAlbumsResponse(val albums: List<AlbumDto> = emptyList())

@JsonClass(generateAdapter = true)
data class LibraryPlaylistsResponse(val playlists: List<PlaylistDto> = emptyList())

/** One item from the real Apple Music "Pins" folder. Every field is nullable/defaulted because
 *  the server sends the union of song/album/playlist/artist shapes and only [kind] says which
 *  subset is actually populated for a given row — see server/src/routes/library.ts GET /pins. */
@JsonClass(generateAdapter = true)
data class ApplePinDto(
    val kind:           String, // "song" | "album" | "playlist" | "artist"
    val id:              String  = "",
    val title:           String? = null,
    val name:            String? = null,
    val curatorName:     String? = null,
    val artistName:      String? = null,
    val artworkUrl:      String? = null,
)

@JsonClass(generateAdapter = true)
data class LibraryPinsResponse(val pins: List<ApplePinDto> = emptyList())

@JsonClass(generateAdapter = true)
data class LibraryArtistsResponse(val artists: List<ArtistDto> = emptyList())

@JsonClass(generateAdapter = true)
data class LyricWord(val startMs: Long, val endMs: Long, val text: String)

@JsonClass(generateAdapter = true)
data class LyricBackground(
    val startMs: Long,
    val endMs:   Long = 0L,
    val text:    String,
    val words:   List<LyricWord> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class LyricLine(
    val startMs:    Long,
    val endMs:      Long = 0L,
    val text:       String,
    val words:      List<LyricWord> = emptyList(),
    val background: LyricBackground? = null,
    /** Duet/alternate-vocal line — right-aligned in the v2 renderer. */
    val oppositeAligned: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class LyricsCreditDto(val name: String, val url: String? = null, val avatar: String? = null)

@JsonClass(generateAdapter = true)
data class LyricsResponse(
    val lines: List<LyricLine> = emptyList(),
    val source: String? = null,
    val writtenBy: List<String> = emptyList(),
    /** Spicy "source" origin, e.g. "Apple Music" / "Spicy Lyrics Community". */
    val origin: String? = null,
    val maker: LyricsCreditDto? = null,
    val uploader: LyricsCreditDto? = null,
)

/** Lyrics plus their footer credits, from either the proxy or the standalone path. */
data class LyricsResult(
    val lines: List<LyricLine> = emptyList(),
    val writtenBy: List<String> = emptyList(),
    val origin: String? = null,
    val maker: LyricsCreditDto? = null,
    val uploader: LyricsCreditDto? = null,
    /** "none" ONLY when all three sources (Spicy/Apple/lrclib) confirmed-missed; null on a failed
     *  fetch. Lets the UI hold "No Lyrics Found" until a real all-sources miss, not a transient error. */
    val source: String? = null,
)

@JsonClass(generateAdapter = true)
data class TranslateRequest(val lines: List<String>, val to: String)

@JsonClass(generateAdapter = true)
data class TranslateResponse(val lines: List<String> = emptyList(), val to: String? = null)

@JsonClass(generateAdapter = true)
data class MotionResponse(val video: String? = null, val videoTall: String? = null)

@JsonClass(generateAdapter = true)
data class GenreDto(val id: String, val name: String)

@JsonClass(generateAdapter = true)
data class GenresResponse(val genres: List<GenreDto> = emptyList())

@JsonClass(generateAdapter = true)
data class HomeSection(
    val title: String,
    val albums: List<AlbumDto> = emptyList(),
    val videos: List<SongDto> = emptyList(),
    /** Apple editorial ROOM id for this shelf (the editorial-element's own id). When present the row
     *  ends with a "More" card that opens the full room — e.g. Daily Top 100 → all 100 country lists. */
    val roomId: String? = null,
    /** Presentation hint: "spotlight" (big landscape cards) | "gradient" (big gradient cards) | null. */
    val style: String? = null,
)

@JsonClass(generateAdapter = true)
data class HomeResponse(val sections: List<HomeSection> = emptyList())

@JsonClass(generateAdapter = true)
data class CategorySectionDto(val title: String, val items: List<CuratorDto> = emptyList())

@JsonClass(generateAdapter = true)
data class CategoriesResponse(val sections: List<CategorySectionDto> = emptyList())

@JsonClass(generateAdapter = true)
data class MultiRoomDto(
    val id: String = "",
    val title: String = "",
    val description: String? = null,
    val artworkUrl: String? = null,
    val sections: List<HomeSection> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class AuthStatus(
    val hasMUT:     Boolean,
    val mutSetAt:   String?,
    val hasBearer:  Boolean,
)

/** Server-side account profile (sanitized: never carries tokens). */
data class ProfileDto(
    val id: String,
    val label: String,
    val type: String, // "mut" | "device"
    val email: String? = null,
    val storefront: String? = null,
    val hasMut: Boolean = false,
    val createdAt: Long = 0,
)

data class ProfilesResponse(
    val profiles: List<ProfileDto> = emptyList(),
    val activeId: String? = null,
)

data class CreateMutProfileBody(val label: String = "", val mut: String)

data class CreateDeviceProfileBody(val label: String = "", val email: String)

data class DeviceLoginStartBody(val email: String, val password: String, val label: String = "")

data class DeviceLoginStartResponse(val jobId: String = "", val state: String = "")

data class DeviceLoginStatusResponse(
    val jobId: String = "",
    val state: String = "", // starting|waiting_code|done|failed
    val exitCode: Int? = null,
    val outputTail: String = "",
)

data class DeviceLoginCodeBody(val code: String)

interface ProxyApi {
    // ── Catalog ───────────────────────────────────────────────────────────
    @GET("api/search")
    suspend fun search(
        @Query("term")  term:  String,
        @Query("limit") limit: Int    = 20,
        @Query("types") types: String = "songs,albums,artists,playlists,curators",
    ): SearchResponse

    @GET("api/albums/{id}")
    suspend fun getAlbum(@Path("id") id: String): AlbumDto

    @GET("api/albums/{id}/tracks")
    suspend fun getAlbumTracks(@Path("id") id: String, @Query("limit") limit: Int = 100): TracksResponse

    @GET("api/albums/{id}/related")
    suspend fun getRelatedAlbums(@Path("id") id: String): AlbumsResponse

    @GET("api/albums/{id}/music-videos")
    suspend fun getAlbumMusicVideos(@Path("id") id: String): MusicVideosResponse

    @GET("api/albums/station/{id}/tracks")
    suspend fun getStationTracks(@Path("id") id: String): SongsResponse

    @GET("api/albums/station/{id}/stream")
    suspend fun getStationStream(@Path("id") id: String): StationStreamResponse

    @GET("api/songs/{id}")
    suspend fun getSong(@Path("id") id: String): SongDto

    /** Extra track metadata (composer / copyright / ISRC …) for the "Get Info" dialog.
     *  The proxy returns all-nulls rather than erroring, so this never fails on a miss. */
    @GET("api/songs/{id}/info")
    suspend fun songInfo(@Path("id") id: String): SongInfoDto

    // Love (value 1) / Dislike (value -1) / clear (0). X-Music-User-Token added by the OkHttp interceptor.
    @retrofit2.http.PUT("api/ratings/{type}/{id}")
    suspend fun setRating(@Path("type") type: String, @Path("id") id: String, @Body body: RatingBody)

    // Current rating → { value: 1 | -1 | 0 }. Drives the loved/disliked highlight in the ⋯ menu.
    @GET("api/ratings/{type}/{id}")
    suspend fun getRating(@Path("type") type: String, @Path("id") id: String): RatingValue

    // Report a play START/STOP to Apple listening history via the proxy. Fire-and-forget.
    @POST("api/report/play")
    suspend fun reportPlay(@Body body: ReportPlayBody): Map<String, Any>

    // Real BPM/key/time-signature from Spotify's audio analysis (via proxy). Proxy-only.
    @GET("api/audiofeatures/{id}")
    suspend fun getAudioFeatures(@Path("id") id: String): AudioFeaturesDto

    @GET("api/songs")
    suspend fun getSongs(@Query("ids") ids: String): SongsResponse

    @GET("api/artists/{id}")
    suspend fun getArtist(@Path("id") id: String): ArtistDto

    @GET("api/artists/{id}/albums")
    suspend fun getArtistAlbums(@Path("id") id: String, @Query("limit") limit: Int = 25): AlbumsResponse

    @GET("api/artists/{id}/full")
    suspend fun getArtistFull(@Path("id") id: String): ArtistFullDto

    // ── Home / Listen Now ─────────────────────────────────────────────────
    @GET("api/home")
    suspend fun getHome(): HomeResponse

    @GET("api/browse")
    suspend fun getBrowse(): HomeResponse

    @GET("api/browse/curator/{id}")
    suspend fun getCurator(
        @Path("id") id: String,
        @Query("apple") apple: Int = 0,
    ): MultiRoomDto

    @GET("api/browse/room/{id}")
    suspend fun getRoom(@Path("id") id: String): MultiRoomDto

    @GET("api/browse/multiroom/{id}")
    suspend fun getMultiRoom(@Path("id") id: String): MultiRoomDto

    @GET("api/browse/grouping/{id}")
    suspend fun getGrouping(@Path("id") id: String): MultiRoomDto

    /** Shazam song-ID for an internet-radio stream. Returns nulls on a miss. */
    @GET("api/identify")
    suspend fun identifyStream(@Query("url") url: String): IdentifyDto

    @GET("api/browse/categories")
    suspend fun getCategories(): CategoriesResponse

    /** The Search screen's "Browse Categories" grid — a different, hand-curated Apple feed
     *  (recommendations?name=search-landing), not the Genres/Moods/Decades rooms above. */
    @GET("api/browse/search-landing")
    suspend fun getSearchLandingCategories(): CategoriesResponse

    @GET("api/browse/genres")
    suspend fun getGenres(): GenresResponse

    @GET("api/browse/genres/{id}")
    suspend fun getGenreContent(@Path("id") id: String): HomeResponse

    @GET("api/songs/{id}/related")
    suspend fun getRelatedSongs(@Path("id") id: String): SongsResponse

    // ── Lyrics ────────────────────────────────────────────────────────────
    @GET("api/lyrics/{id}")
    suspend fun getLyrics(@Path("id") id: String, @retrofit2.http.Query("only") only: String? = null): LyricsResponse

    // ── Motion artwork ────────────────────────────────────────────────────
    @GET("api/motion/{id}")
    suspend fun getMotion(@Path("id") id: String): MotionResponse

    /** Animated artwork for any card (album/playlist/song), resolved on focus — proxy-path parity. */
    @GET("api/motion/card/{type}/{id}")
    suspend fun getCardMotion(@Path("type") type: String, @Path("id") id: String): MotionResponse


    // (stream URL is built client-side from PROXY_BASE_URL)

    // ── Library ───────────────────────────────────────────────────────────
    @GET("api/library/songs")
    suspend fun getLibrarySongs(@Query("limit") limit: Int = 25, @Query("offset") offset: Int = 0): LibrarySongsResponse

    @GET("api/library/music-videos")
    suspend fun getLibraryMusicVideos(@Query("limit") limit: Int = 100): LibrarySongsResponse

    @GET("api/library/albums")
    suspend fun getLibraryAlbums(@Query("limit") limit: Int = 25, @Query("offset") offset: Int = 0): LibraryAlbumsResponse

    @GET("api/library/playlists")
    suspend fun getLibraryPlaylists(@Query("limit") limit: Int = 100): LibraryPlaylistsResponse

    @GET("api/library/artists")
    suspend fun getLibraryArtists(@Query("limit") limit: Int = 25): LibraryArtistsResponse

    // The official app's own "Pins" folder (confirmed real via a live music.apple.com network
    // capture — GET /v1/me/library/pins). Read-only here: no confirmed write endpoint, so pin/
    // unpin from this app still goes through the local-only PinsPreferences as before; this is
    // additive, for showing what's already pinned in the real Apple Music app.
    @GET("api/library/pins")
    suspend fun getLibraryPins(): LibraryPinsResponse

    @GET("api/library/playlists/{id}/tracks")
    suspend fun getPlaylistTracks(@Path("id") id: String): LibrarySongsResponse

    @POST("api/library/add")
    suspend fun addToLibrary(@Body body: Map<String, String>): Map<String, Any>

    @POST("api/library/playlists/{id}/tracks/add")
    suspend fun addTrackToPlaylist(@Path("id") id: String, @Body body: Map<String, String>): Map<String, Any>

    @POST("api/translate")
    suspend fun translate(@Body body: TranslateRequest): TranslateResponse

    /** Apple-native (proxy) per-line lyric translation; falls back to machine translate server-side. */
    @GET("api/lyrics/{songId}/translation")
    suspend fun getLyricTranslation(
        @Path("songId") songId: String,
        @Query("to") to: String,
    ): TranslateResponse

    // ── Auth ──────────────────────────────────────────────────────────────
    @GET("auth/status")
    suspend fun getAuthStatus(): AuthStatus

    @POST("auth/token")
    suspend fun setMUT(@Body body: Map<String, String>): Map<String, Any>

    @DELETE("auth/token")
    suspend fun clearMUT(): Map<String, Any>

    // Developer token for on-TV MusicKit sign-in ("Connect to Apple Music").
    @GET("auth/developer-token")
    suspend fun getDeveloperToken(): Map<String, String>

    // ── Profiles (MUT fallback + device/Hiro playback) ───────
    @GET("api/profiles")
    suspend fun getProfiles(): ProfilesResponse

    @POST("api/profiles/mut")
    suspend fun addMutProfile(@Body body: CreateMutProfileBody): Map<String, Any>

    @POST("api/profiles/device")
    suspend fun addDeviceProfile(@Body body: CreateDeviceProfileBody): Map<String, Any>

    @POST("api/profiles/device/login")
    suspend fun startDeviceLogin(@Body body: DeviceLoginStartBody): DeviceLoginStartResponse

    @GET("api/profiles/device/login/{jobId}")
    suspend fun deviceLoginStatus(@Path("jobId") jobId: String): DeviceLoginStatusResponse

    @POST("api/profiles/device/login/{jobId}/code")
    suspend fun submitDeviceLoginCode(
        @Path("jobId") jobId: String,
        @Body body: DeviceLoginCodeBody,
    ): Map<String, Any>

    @POST("api/profiles/{id}/activate")
    suspend fun activateProfile(@Path("id") id: String): Map<String, Any>

    @DELETE("api/profiles/{id}")
    suspend fun deleteProfile(@Path("id") id: String): Map<String, Any>

    @GET("health")
    suspend fun health(): Map<String, Boolean>

    @GET("api/status/apple")
    suspend fun appleStatus(): AppleStatusResponse
}

data class AppleStatusResponse(
    val ok: Boolean,
    val services: List<AppleServiceStatus>,
    val checkedAt: String,
)

data class AppleServiceStatus(
    val name: String,
    val status: String,
)
