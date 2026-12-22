package com.applemusicktv.data.datasource

import com.applemusicktv.data.model.SongInfo
import com.applemusicktv.data.network.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DirectMusicDataSource @Inject constructor(private val api: DirectAppleApi) {

    var storefront: String = "us"
        private set

    // ── Library writes (standalone path) ────────────────────────────────
    /** Add a catalog item to the user's library. type is "songs"/"albums"/"music-videos"/"playlists". */
    suspend fun addToLibrary(id: String, type: String): Result<Unit> = runCatching {
        val res = api.addToLibrary(mapOf("ids[$type]" to id))
        if (!res.isSuccessful) error("HTTP ${res.code()}")
    }

    /** Love (1) / Dislike (-1) / clear (0) directly on amp-api — the standalone mirror of the proxy
     *  ratings route, so loving a song works even when the PC server is off. [type] is already
     *  resolved to catalog/library by the caller (library ids → library-songs, etc.). */
    suspend fun setRating(id: String, type: String, value: Int): Boolean = runCatching {
        val res = if (value == 0) api.clearRating(type, id)
                  else api.setRating(type, id,
                      com.applemusicktv.data.network.AmpRatingBody(
                          com.applemusicktv.data.network.AmpRatingAttrs(value)))
        if (!res.isSuccessful) {
            // Apple's JSON:API error body (errors[].detail) says WHY — e.g. a plain "wrong
            // type for this id" vs. "ratings aren't supported for this item" vs. an auth
            // problem all show up as a bare 404/403 otherwise, with nothing to tell them apart.
            val detail = runCatching { res.errorBody()?.string()?.take(300) }.getOrNull()
            android.util.Log.e("AMRATE", "direct rating HTTP ${res.code()} $type/$id${if (!detail.isNullOrBlank()) " — $detail" else ""}")
            error("HTTP ${res.code()}")
        }
        true
    }.getOrDefault(false)

    /** Current rating (1 loved / -1 disliked / 0 none) directly from amp-api. */
    suspend fun getRating(id: String, type: String): Int = runCatching {
        val res = api.getRating(type, id)
        if (!res.isSuccessful) 0 else res.body()?.data?.firstOrNull()?.attributes?.value ?: 0
    }.getOrDefault(0)

    /** Append a song to an editable library playlist. */
    suspend fun addToPlaylist(playlistId: String, songId: String, type: String = "songs"): Result<Unit> = runCatching {
        android.util.Log.i("AMPL", "addToPlaylist pl=$playlistId id=$songId type=$type")
        val res = api.addTracksToPlaylist(playlistId,
            com.applemusicktv.data.network.AddTracksBody(listOf(com.applemusicktv.data.network.AddTrackRef(songId, type))))
        if (!res.isSuccessful) {
            val body = runCatching { res.errorBody()?.string() }.getOrNull()
            android.util.Log.e("AMPL", "add FAILED http=${res.code()} id=$songId type=$type body=${body?.take(300)}")
            error("HTTP ${res.code()}")
        }
    }

    suspend fun detectStorefront() {
        runCatching {
            val sf = api.storefront().data.firstOrNull()?.id
            if (!sf.isNullOrEmpty()) storefront = sf
        }
    }

    suspend fun search(term: String, limit: Int = 20): Result<SearchResponse> = runCatching {
        val res = api.search(storefront, term, limit)
        SearchResponse(
            songs   = res.results.songs.data.map { it.toSongDto() },
            albums  = res.results.albums.data.map { it.toAlbumDto() },
            artists = res.results.artists.data.map { it.toArtistDto() },
            // Apple Music's own editorial playlists (Sports: F1, etc.) first.
            playlists = res.results.playlists.data
                .sortedByDescending { it.attributes?.playlistType == "editorial" }
                .map { it.toPlaylistDto() },
            curators = searchCurators(term),
        )
    }

    // ── Editorial categories (curators + multirooms) — standalone parity ──────
    // Some editorialArtwork (brandLogo/subscriptionCover) templates carry a literal "{c}" crop-mode
    // placeholder instead of a baked-in one — left unresolved it 404s. "bb" is Apple's default crop.
    private fun resolveArt(url: String?, size: Int = 400): String? = url
        ?.replace("{w}", "$size")?.replace("{h}", "$size")?.replace("{c}", "bb")?.replace("{f}", "jpg")

    private fun edItemToAlbumDto(it: EdItem): AlbumDto? {
        val a = it.attributes ?: return null
        // Curators (genre/mood/decade tiles, radio shows) carry editorial artwork, not `artwork`,
        // and MUST be id-prefixed so the Category screen opens them as a nested page (not an album).
        if (it.type == "apple-curators" || it.type == "curators") {
            val ea = a.editorialArtwork
            val curUrl = (ea?.subscriptionCover ?: ea?.brandLogo)?.url ?: a.artwork?.url ?: return null
            val name = (a.name ?: "Unknown").replace(Regex("^Apple Music (?=\\S)"), "").replace(Regex("^Apple (?=\\S)"), "")
            return AlbumDto(
                id = (if (it.type == "apple-curators") "ac-" else "c-") + it.id,
                title = name, artistName = "", artworkUrl = curUrl, type = "curators",
                artworkBgColor = null, releaseDate = null,
            )
        }
        val url = a.artwork?.url ?: return null   // require artwork, same as the proxy
        return AlbumDto(
            id             = it.id,
            title          = a.name ?: "Unknown",
            artistName     = a.artistName ?: a.curatorName ?: "",
            artworkUrl     = url,
            type           = it.type ?: "albums",
            artworkBgColor = a.artwork.bgColor,
            releaseDate    = null,
        )
    }

    /** Curators + multirooms, tagged by kind (multirooms first). Empty on any failure. */
    suspend fun searchCurators(term: String): List<CuratorDto> = runCatching {
        val res = api.edSearch(
            storefront, term,
            // editorial-items (multirooms) is only accepted alongside a broad type set.
            types = "artists,albums,songs,playlists,curators,apple-curators,music-videos,stations,editorial-items",
        )
        val multirooms = mutableListOf<CuratorDto>()
        val curators   = mutableListOf<CuratorDto>()
        val seen = HashSet<String>()
        val idRe = Regex("""multi-?room[s]?/(\d+)""")
        for (group in res.results.values) for (item in group.data) {
            val a = item.attributes ?: continue
            when (item.type) {
                "editorial-items" -> {
                    if (a.link?.feature != "multirooms") continue
                    val id = idRe.find(a.link.url ?: a.url ?: "")?.groupValues?.get(1) ?: continue
                    if (!seen.add("mr$id")) continue
                    multirooms += CuratorDto(
                        id = id, name = a.editorialNotes?.name ?: a.name ?: "Unknown",
                        kind = "multiroom", isApple = false,
                        artworkUrl = resolveArt(a.editorialArtwork?.subscriptionCover?.url ?: a.editorialArtwork?.brandLogo?.url),
                    )
                }
                "curators", "apple-curators" -> {
                    if (!seen.add(item.id)) continue
                    curators += CuratorDto(
                        id = item.id, name = a.name ?: "Unknown",
                        kind = if (item.type == "apple-curators") "apple-curator" else "curator",
                        isApple = item.type == "apple-curators",
                        artworkUrl = resolveArt(a.artwork?.url),
                    )
                }
            }
        }
        multirooms + curators
    }.getOrDefault(emptyList())

    // Genre/mood/decade grid — three editorial rooms of apple-curators. Mirrors the proxy.
    suspend fun getCategories(): List<CategorySectionDto> {
        val rooms = listOf("Genres" to "6456176470", "Moods & Activities" to "6456176472", "Decades" to "6456176471")
        val drop = Regex("rewind|replay|year in|wrapped", RegexOption.IGNORE_CASE)
        return rooms.mapNotNull { (title, room) ->
            val items = runCatching {
                api.edRoom(storefront, room).data.firstOrNull()?.relationships?.contents?.data.orEmpty()
                    .filter { it.type == "apple-curators" || it.type == "curators" }
                    .filter { !drop.containsMatchIn(it.attributes?.name ?: "") }
                    .map {
                        val a = it.attributes
                        val ea = a?.editorialArtwork
                        CuratorDto(
                            id = it.id,
                            name = (a?.name ?: "Unknown").replace(Regex("^Apple Music (?=\\S)"), "").replace(Regex("^Apple (?=\\S)"), ""),
                            kind = if (it.type == "apple-curators") "apple-curator" else "curator",
                            isApple = it.type == "apple-curators",
                            artworkUrl = resolveArt(ea?.subscriptionCover?.url ?: ea?.brandLogo?.url ?: a?.artwork?.url, 600),
                        )
                    }
            }.getOrDefault(emptyList())
            if (items.isEmpty()) null else CategorySectionDto(title, items)
        }
    }

    // Search screen's "Browse Categories" grid — a distinct named recommendations feed
    // (recommendations?name=search-landing), NOT the Genres/Moods/Decades rooms above. Apple's own
    // page splits it into a short "Holiday"-only shelf plus a long unlabeled continuation shelf;
    // concatenating every shelf's contents in data[] order reconstructs the single flat grid.
    suspend fun getSearchLandingCategories(): List<CategorySectionDto> = runCatching {
        val body = api.recommendations(storefront, name = "search-landing", types = "activities,apple-curators,editorial-items").string()
        val root = org.json.JSONObject(body)
        val top = root.optJSONArray("data") ?: org.json.JSONArray()
        val resources = root.optJSONObject("resources") ?: org.json.JSONObject()
        val curators = resources.optJSONObject("apple-curators") ?: org.json.JSONObject()
        val edits = resources.optJSONObject("editorial-items") ?: org.json.JSONObject()
        val shelves = resources.optJSONObject("personal-recommendation") ?: org.json.JSONObject()
        val items = mutableListOf<CuratorDto>()
        for (i in 0 until top.length()) {
            val shelfId = top.getJSONObject(i).optString("id")
            val shelf = shelves.optJSONObject(shelfId) ?: continue
            val contents = shelf.optJSONObject("relationships")?.optJSONObject("contents")?.optJSONArray("data") ?: continue
            for (j in 0 until contents.length()) {
                val it = contents.getJSONObject(j)
                val type = it.optString("type")
                val id = it.optString("id")
                if (type == "apple-curators") {
                    val a = curators.optJSONObject(id)?.optJSONObject("attributes") ?: continue
                    val ea = a.optJSONObject("editorialArtwork")
                    val url = resolveArt(
                        ea?.optJSONObject("subscriptionCover")?.optString("url")
                            ?: ea?.optJSONObject("brandLogo")?.optString("url")
                            ?: a.optJSONObject("artwork")?.optString("url"), 600,
                    ) ?: continue
                    val name = a.optString("name", "Unknown")
                        .replace(Regex("^Apple Music (?=\\S)"), "").replace(Regex("^Apple (?=\\S)"), "")
                    items += CuratorDto(id = id, name = name, kind = "apple-curator", isApple = true, artworkUrl = url)
                } else if (type == "editorial-items") {
                    val a = edits.optJSONObject(id)?.optJSONObject("attributes") ?: continue
                    val link = a.optJSONObject("link")
                    val feature = link?.optString("feature") ?: ""
                    val name = a.optJSONObject("editorialNotes")?.optString("name") ?: ""
                    val ea = a.optJSONObject("editorialArtwork")
                    val url = resolveArt(
                        ea?.optJSONObject("subscriptionCover")?.optString("url")
                            ?: ea?.optJSONObject("brandLogo")?.optString("url")
                            ?: a.optJSONObject("artwork")?.optString("url"), 600,
                    ) ?: continue
                    if (feature == "multirooms") {
                        val linkUrl = link?.optString("url") ?: a.optString("url", "")
                        Regex("multi-?room[s]?/(\\d+)").find(linkUrl)?.let { m ->
                            items += CuratorDto(id = m.groupValues[1], name = name, kind = "multiroom", isApple = false, artworkUrl = url)
                        }
                    } else if (Regex("top-charts|charts", RegexOption.IGNORE_CASE).containsMatchIn(feature) ||
                        name.equals("Charts", ignoreCase = true)) {
                        // "Charts" links to an old iTunes WebObjects URL we can't open — route to
                        // our own in-app Charts room instead (same room "More to Explore" uses).
                        items += CuratorDto(id = "6503108310", name = "Charts", kind = "room", isApple = false, artworkUrl = url)
                    }
                    // feature == "external" (e.g. "Concerts") has no in-app destination — skip.
                }
            }
        }
        if (items.isEmpty()) emptyList() else listOf(CategorySectionDto("Browse Categories", items))
    }.getOrDefault(emptyList())

    suspend fun getCurator(id: String, isApple: Boolean): MultiRoomDto {
        val kind = if (isApple) "apple-curators" else "curators"
        val cur = api.edCurator(storefront, kind, id).data.firstOrNull()
            ?: return MultiRoomDto(id = id)
        var sections = cur.relationships?.grouping?.data?.firstOrNull()?.id
            ?.let { groupingSections(it) } ?: emptyList()
        if (sections.isEmpty()) {
            val items = cur.relationships?.playlists?.data?.mapNotNull(::edItemToAlbumDto).orEmpty()
            if (items.isNotEmpty()) sections = listOf(HomeSection("Playlists", items))
        }
        val ea = cur.attributes?.editorialArtwork
        val hero = resolveArt(ea?.superHeroWide?.url ?: ea?.brandLogo?.url ?: cur.attributes?.artwork?.url, 1600)
        return MultiRoomDto(id = id, title = cur.attributes?.name ?: "", artworkUrl = hero, sections = sections)
    }

    private suspend fun groupingSections(groupingId: String): List<HomeSection> = runCatching {
        val tab = api.edGrouping(storefront, groupingId).data.firstOrNull()
            ?.relationships?.tabs?.data?.firstOrNull()
        (tab?.relationships?.children?.data ?: emptyList()).mapNotNull { k ->
            val kind = k.attributes?.editorialElementKind
            if (kind != "326" && kind != "345") return@mapNotNull null
            val title = k.attributes?.name ?: k.attributes?.title ?: return@mapNotNull null
            val albums = k.relationships?.contents?.data?.mapNotNull(::edItemToAlbumDto).orEmpty()
            if (albums.isEmpty()) null else HomeSection(title, albums)
        }
    }.getOrDefault(emptyList())

    // Multiroom hero blurb is skipped on the direct path (its description is a string|object
    // union that the typed parser can't take); shelves are what matter.
    /** A plain editorial ROOM — the "see all" page behind a Browse shelf. Its contents are a flat
     *  list (e.g. room 6503108310 "Daily Top 100" = 100 country playlists), so it renders as one
     *  section. This is what the "More" card at the end of a shelf opens. */
    suspend fun getRoom(id: String): MultiRoomDto {
        val room = api.edRoom(storefront, id).data.firstOrNull() ?: return MultiRoomDto(id = id)
        val items = room.relationships?.contents?.data?.mapNotNull(::edItemToAlbumDto).orEmpty()
        val title = room.attributes?.title ?: room.attributes?.name ?: ""
        return MultiRoomDto(
            id = id, title = title,
            sections = if (items.isEmpty()) emptyList() else listOf(HomeSection(title, items)),
        )
    }

    /** A catalog grouping (e.g. Music Videos = grouping 34). Video shelves become `videos` sections
     *  so CategoryScreen plays them in the video player; everything else is album/curator cards. */
    // Apple Music Radio landing grouping. The live-station grid (editorial kind 316) doesn't expand
    // its children here, so seed the marquee stations by id — matches the proxy `/browse/grouping`.
    private val RADIO_GROUPING_ID = "168577"
    private val RADIO_LIVE_IDS = listOf(
        "ra.978194965", "ra.1498155548", "ra.1498157166", "ra.1740613864", "ra.1740613859", "ra.1740614260",
    )

    private suspend fun radioLiveSection(): HomeSection? = runCatching {
        val raw = api.catalogStationsByIds(storefront, RADIO_LIVE_IDS.joinToString(","))
        val byId = ((raw["data"] as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList())
            .associateBy { it["id"] as? String }
        val albums = RADIO_LIVE_IDS.mapNotNull { sid ->
            val n = byId[sid] ?: return@mapNotNull null
            val a = n["attributes"] as? Map<*, *> ?: return@mapNotNull null
            val url = (a["artwork"] as? Map<*, *>)?.get("url") as? String ?: return@mapNotNull null
            AlbumDto(id = sid, title = a["name"] as? String ?: "", artistName = "", artworkUrl = url,
                type = "stations", artworkBgColor = (a["artwork"] as? Map<*, *>)?.get("bgColor") as? String, releaseDate = null)
        }
        if (albums.isEmpty()) null else HomeSection("Apple Music Radio", albums)
    }.getOrNull()

    suspend fun getGrouping(id: String): MultiRoomDto {
        val g = api.edGrouping(storefront, id).data.firstOrNull() ?: return MultiRoomDto(id = id)
        val tab = g.relationships?.tabs?.data?.firstOrNull()
        val live = if (id == RADIO_GROUPING_ID) radioLiveSection() else null
        val sections = (tab?.relationships?.children?.data ?: emptyList()).mapNotNull { k ->
            val kind = k.attributes?.editorialElementKind
            if (kind != "326" && kind != "327") return@mapNotNull null
            val title = k.attributes?.name ?: k.attributes?.title ?: return@mapNotNull null
            // Radio: "Watch Interviews" uploaded-videos 404 on download — drop it (matches proxy).
            if (id == RADIO_GROUPING_ID && title == "Watch Interviews") return@mapNotNull null
            val contents = k.relationships?.contents?.data ?: emptyList()
            val types = contents.map { it.type }.toSet()
            if (types.isNotEmpty() && types.all { it == "music-videos" || it == "uploaded-videos" }) {
                val videos = contents.mapNotNull(::edItemToVideo)
                if (videos.isEmpty()) null else HomeSection(title, videos = videos)
            } else {
                val albums = contents.mapNotNull(::edItemToAlbumDto)
                if (albums.isEmpty()) null else HomeSection(title, albums)
            }
        }
        val allSections = if (live != null) listOf(live) + sections else sections
        val title = if (id == RADIO_GROUPING_ID) "Radio" else (g.attributes?.title ?: g.attributes?.name ?: "")
        return MultiRoomDto(id = id, title = title, sections = allSections)
    }

    private fun edItemToVideo(it: EdItem): com.applemusicktv.data.network.SongDto? {
        val a = it.attributes ?: return null
        val url = a.artwork?.url ?: return null
        return com.applemusicktv.data.network.SongDto(
            id = it.id, type = "music-videos", title = a.name ?: "Unknown",
            artistName = a.artistName ?: "", albumName = "", durationMs = 0L,
            artworkUrl = url, artworkBgColor = a.artwork.bgColor, previewUrl = null, previewHlsUrl = null,
        )
    }

    suspend fun getMultiRoom(id: String): MultiRoomDto {
        val room = api.edMultiRoom(storefront, id).data.firstOrNull()
            ?: return MultiRoomDto(id = id)
        val sections = (room.relationships?.children?.data ?: emptyList()).mapNotNull { k ->
            if (k.attributes?.editorialElementKind != "345") return@mapNotNull null
            val title = k.attributes.title ?: return@mapNotNull null
            val albums = k.relationships?.contents?.data?.mapNotNull(::edItemToAlbumDto).orEmpty()
            if (albums.isEmpty()) null else HomeSection(title, albums)
        }
        return MultiRoomDto(id = id, title = room.attributes?.title ?: "", sections = sections)
    }

    suspend fun librarySongs(): Result<LibrarySongsResponse> = runCatching {
        val all = mutableListOf<AppleItem<AppleSongAttrs>>()
        var offset = 0
        while (true) {
            val page = api.librarySongs(limit = 100, offset = offset)
            all += page.data
            if (page.next == null || page.data.isEmpty()) break
            offset += 100
            if (all.size >= 2000) break
        }
        LibrarySongsResponse(songs = all.map { it.toSongDto() })
    }

    suspend fun libraryAlbums(): Result<LibraryAlbumsResponse> = runCatching {
        val all = mutableListOf<AppleItem<AppleAlbumAttrs>>()
        var offset = 0
        while (true) {
            val page = api.libraryAlbums(limit = 100, offset = offset)
            all += page.data
            if (page.next == null || page.data.isEmpty()) break
            offset += 100
            if (all.size >= 2000) break
        }
        LibraryAlbumsResponse(albums = all.map { it.toAlbumDto() })
    }

    suspend fun libraryPlaylists(): Result<LibraryPlaylistsResponse> = runCatching {
        val page = api.libraryPlaylists(limit = 100)
        LibraryPlaylistsResponse(playlists = page.data.map { it.toPlaylistDto() })
    }

    /** Real Apple Music "Pins" — standalone mirror of `server/src/routes/library.ts` GET /pins
     *  (previously proxy-only: standalone users never saw Apple-sourced pins at all, only local
     *  ones). Same defensive included[]/resources-map handling as the server route — a stub's
     *  real object can live in either shape depending on the exact amp-api build that answers. */
    suspend fun libraryPins(): Result<List<com.applemusicktv.data.PinItem>> = runCatching {
        @Suppress("UNCHECKED_CAST")
        val body = api.libraryPins()
        val stubs = (body["data"] as? List<Map<String, Any>>) ?: emptyList()
        val byId = mutableMapOf<String, Map<String, Any>>()
        fun index(r: Any?) {
            val m = r as? Map<String, Any> ?: return
            val id = m["id"] as? String ?: return
            val type = m["type"] as? String ?: return
            byId["$type:$id"] = m
        }
        (body["included"] as? List<Any>)?.forEach(::index)
        (body["resources"] as? Map<String, Any>)?.values?.forEach { byType ->
            (byType as? Map<String, Any>)?.forEach { (id, r) ->
                val m = r as? Map<String, Any> ?: return@forEach
                index(m + mapOf("id" to (m["id"] ?: id), "type" to (m["type"] ?: "")))
            }
        }
        stubs.mapNotNull { stub ->
            val type = stub["type"] as? String ?: return@mapNotNull null
            val id = stub["id"] as? String ?: return@mapNotNull null
            val resolved = byId["$type:$id"] ?: stub
            val attrs = resolved["attributes"] as? Map<String, Any>
            if (attrs == null && resolved["relationships"] == null) return@mapNotNull null
            val resolvedType = resolved["type"] as? String ?: type
            val name = attrs?.get("name") as? String ?: return@mapNotNull null
            val artworkUrl = (attrs["artwork"] as? Map<String, Any>)?.get("url") as? String
            val (kind, subtitle) = when (resolvedType) {
                "library-songs"        -> "song" to (attrs["artistName"] as? String).orEmpty()
                "library-albums"       -> "album" to (attrs["artistName"] as? String).orEmpty()
                "library-playlists"    -> "playlist" to (attrs["curatorName"] as? String).orEmpty()
                "library-artists"      -> "artist" to ""
                "library-music-videos" -> "song" to (attrs["artistName"] as? String).orEmpty()
                else -> return@mapNotNull null
            }
            com.applemusicktv.data.PinItem(type = kind, id = id, title = name, subtitle = subtitle, artworkUrl = artworkUrl)
        }
    }

    suspend fun recommendations(): Result<List<Pair<String, List<AlbumDto>>>> = runCatching {
        val recs = api.recommendations()
        val sections = mutableListOf<Pair<String, List<AlbumDto>>>()
        for (rec in recs.data) {
            val title = rec.attributes?.title?.stringForDisplay?.takeIf { it.isNotEmpty() } ?: "For You"
            val items = rec.relationships?.contents?.data
                ?.mapNotNull { item -> item.takeIf { it.attributes != null }?.toAlbumDto() }
                ?: emptyList()
            if (items.isNotEmpty()) sections.add(title to items)
        }
        // Recently added
        val recent = api.recentlyAdded(20).data
            .mapNotNull { it.takeIf { i -> i.attributes != null }?.toAlbumDto() }
        if (recent.isNotEmpty()) sections.add("Recently Added" to recent)
        sections
    }

    /**
     * Library ids (l./r./i.) have to go through the library endpoints; everything else
     * is a catalog id. Where a library row carries a catalog relationship we prefer the
     * catalog copy — it has the richer metadata the detail screens expect.
     */
    private fun isLibraryId(id: String) =
        id.startsWith("l.") || id.startsWith("r.") || id.startsWith("i.") || id.startsWith("p.")

    private suspend fun catalogIdForAlbum(id: String): String? = runCatching {
        api.libraryAlbum(id).data.firstOrNull()?.relationships?.catalog?.data?.firstOrNull()?.id
    }.getOrNull()

    private suspend fun catalogIdForArtist(id: String): String? = runCatching {
        api.libraryArtist(id).data.firstOrNull()?.relationships?.catalog?.data?.firstOrNull()?.id
    }.getOrNull()

    private suspend fun catalogIdForSong(id: String): String? = runCatching {
        api.librarySong(id).data.firstOrNull()?.relationships?.catalog?.data?.firstOrNull()?.id
    }.getOrNull()

    suspend fun album(id: String): Result<AlbumDto> = runCatching {
        if (isLibraryId(id)) {
            val catId = catalogIdForAlbum(id)
            if (catId != null) return@runCatching api.catalogAlbum(storefront, catId).data.first().toAlbumDto()
            api.libraryAlbum(id).data.first().toAlbumDto()
        } else {
            api.catalogAlbum(storefront, id).data.first().toAlbumDto()
        }
    }

    suspend fun albumTracks(id: String): Result<List<SongDto>> = runCatching {
        if (isLibraryId(id)) {
            val catId = catalogIdForAlbum(id)
            if (catId != null) return@runCatching api.catalogAlbumTracks(storefront, catId).data.map { it.toSongDto() }
            api.libraryAlbumTracks(id).data.map { it.toSongDto() }
        } else {
            api.catalogAlbumTracks(storefront, id).data.map { it.toSongDto() }
        }
    }

    suspend fun song(id: String): Result<SongDto> = runCatching {
        if (isLibraryId(id)) {
            val catId = catalogIdForSong(id)
            if (catId != null) return@runCatching api.catalogSong(storefront, catId).data.first().toSongDto()
            api.librarySong(id).data.first().toSongDto()
        } else {
            api.catalogSong(storefront, id).data.first().toSongDto()
        }
    }

    /**
     * Extra track metadata for the "Get Info" dialog — the standalone mirror of the
     * proxy's `/:id/info`. The typed song DTOs don't carry composerName/isrc/… or the
     * album's copyright/recordLabel, so this reads the raw payload (like artistFull).
     * All-null on any failure; never throws.
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun songInfo(id: String): SongInfo = runCatching {
        fun attrsOf(item: Map<*, *>?): Map<*, *>? = item?.get("attributes") as? Map<*, *>
        fun relFirst(item: Map<*, *>?, rel: String): Map<*, *>? =
            (((item?.get("relationships") as? Map<*, *>)?.get(rel) as? Map<*, *>)
                ?.get("data") as? List<*>)?.firstOrNull() as? Map<*, *>
        fun firstData(raw: Map<String, Any>): Map<*, *>? =
            (raw["data"] as? List<*>)?.firstOrNull() as? Map<*, *>

        var songAttrs: Map<*, *>? = null
        var fallbackAttrs: Map<*, *>? = null
        var albumAttrs: Map<*, *>? = null

        if (isLibraryId(id)) {
            // Library songs (`i.…`) carry thin attributes — prefer the catalog copy.
            val song = firstData(api.librarySongRaw(id)) ?: return@runCatching SongInfo()
            fallbackAttrs = attrsOf(song)
            val catalog = relFirst(song, "catalog")
            songAttrs = attrsOf(catalog)
            albumAttrs = attrsOf(relFirst(catalog, "albums")) ?: attrsOf(relFirst(song, "albums"))
        } else {
            val song = firstData(api.catalogSongRaw(storefront, id)) ?: return@runCatching SongInfo()
            songAttrs = attrsOf(song)
            albumAttrs = attrsOf(relFirst(song, "albums"))
        }

        fun pick(key: String): String? =
            (songAttrs?.get(key) ?: fallbackAttrs?.get(key)) as? String
        SongInfo(
            composer      = pick("composerName"),
            copyright     = albumAttrs?.get("copyright") as? String,
            recordLabel   = albumAttrs?.get("recordLabel") as? String,
            releaseDate   = pick("releaseDate"),
            isrc          = pick("isrc"),
            contentRating = pick("contentRating"),
        )
    }.getOrDefault(SongInfo())

    suspend fun artist(id: String): Result<ArtistDto> = runCatching {
        val catId = if (isLibraryId(id)) catalogIdForArtist(id) else id
        api.catalogArtist(storefront, catId ?: id).data.first().toArtistDto()
    }

    /** Related albums, standalone: Apple has no "related" endpoint, so use other albums by the same
     *  artist (derived from the album's first track), minus the album itself. */
    suspend fun relatedAlbums(id: String): Result<List<AlbumDto>> = runCatching {
        val artistId = albumTracks(id).getOrNull()?.firstOrNull()?.artistId ?: return@runCatching emptyList()
        artistAlbums(artistId).getOrNull().orEmpty().filter { it.id != id }
    }

    /** Apple system status (Music services), standalone: fetch Apple's public status feed directly. */
    suspend fun appleStatus(): Result<com.applemusicktv.data.network.AppleStatusResponse> = runCatching {
        val txt = plainHttpText("https://www.apple.com/support/systemstatus/data/system_status_en_US.js")
        val json = txt.trim().let { if (it.startsWith("{")) it else it.replace(Regex("^[^(]*\\("), "").replace(Regex("\\)\\s*;?\\s*$"), "") }
        val obj = org.json.JSONObject(json)
        val now = System.currentTimeMillis()
        val keywords = listOf("Apple Music", "iTunes Match")
        val out = ArrayList<com.applemusicktv.data.network.AppleServiceStatus>()
        val services = obj.optJSONArray("services")
        if (services != null) for (i in 0 until services.length()) {
            val svc = services.getJSONObject(i)
            val name = svc.optString("serviceName")
            if (keywords.none { name.contains(it) }) continue
            val events = svc.optJSONArray("events")
            var live = 0
            if (events != null) for (j in 0 until events.length()) {
                val end = events.getJSONObject(j).opt("epochEndDate")
                val ongoing = end == null || end == org.json.JSONObject.NULL ||
                    ((end as? Number)?.toLong() ?: 0L) > now
                if (ongoing) live++
            }
            out += com.applemusicktv.data.network.AppleServiceStatus(name, if (live > 0) "issue" else "operational")
        }
        com.applemusicktv.data.network.AppleStatusResponse(
            ok = out.all { it.status == "operational" }, services = out, checkedAt = "")
    }

    /** Standalone autoplay: Apple's song radio needs a bearer we don't hold on-disk, so
     *  derive a comparable queue from the seed's artist + similar artists' top songs. */
    suspend fun relatedSongs(seedId: String): Result<List<SongDto>> = runCatching {
        val artistId = song(seedId).getOrNull()?.artistId ?: return@runCatching emptyList()
        val seed = artistFull(artistId).getOrNull() ?: return@runCatching emptyList()
        val pool = seed.topSongs.toMutableList()
        seed.similarArtists.take(3).forEach { sim ->
            artistFull(sim.id).getOrNull()?.let { pool += it.topSongs }
        }
        pool.distinctBy { it.id }.filter { it.id != seedId }.shuffled()
    }

    /** Top songs for a genre (Apple charts) → a shuffled genre station queue. */
    @Suppress("UNCHECKED_CAST")
    /** Build a playable queue from a station's rolling next-tracks feed (standalone path). */
    suspend fun stationTracks(id: String): Result<List<SongDto>> = runCatching {
        val out = LinkedHashMap<String, SongDto>()
        repeat(12) {
            if (out.size >= 20) return@repeat
            val batch = runCatching { api.stationNextTracks(id).data }.getOrDefault(emptyList())
            for (item in batch) {
                val dto = item.toSongDto()
                if (dto.id.isNotEmpty()) out[dto.id] = dto
            }
        }
        out.values.toList()
    }

    /** Live-radio stream + Widevine key server, no proxy. Mirrors the server's /station/:id/stream:
     *  play/assets for the live HLS + key server, then the media playlist for the Widevine EXT-X-KEY
     *  URI (the license body's `uri`). The CDN rejects the auth headers our Retrofit client injects,
     *  so the m3u8 fetches use a bare OkHttp client. */
    suspend fun stationStream(id: String): Result<StationStreamResponse> = runCatching {
        val res = api.playAssets(
            "https://amp-api.music.apple.com/v1/play/assets",
            mapOf("format" to "stream", "hasDrm" to "true", "id" to id,
                  "kind" to "radioStation", "mediaType" to "0", "keyFormat" to "web"),
        )
        val asset = res.results?.assets?.firstOrNull() ?: error("no play asset")
        val url = asset.url ?: error("no stream url")
        val wvKeyUri = runCatching {
            val master = plainHttpText(url)
            val mediaUrl = master.lineSequence().firstOrNull { it.startsWith("http") }?.trim()
                ?: return@runCatching null
            val media = plainHttpText(mediaUrl)
            media.lineSequence().firstOrNull {
                it.startsWith("#EXT-X-KEY") && it.contains("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
            }?.let { Regex("URI=\"([^\"]*)\"").find(it)?.groupValues?.getOrNull(1) }
        }.getOrNull()
        StationStreamResponse(
            liveStreamUrl = url,
            drmKeyUri     = asset.keyServerUrl,
            certUrl       = asset.widevineKeyCertificateUrl,
            wvKeyUri      = wvKeyUri,
            adamId        = id.removePrefix("ra."),
        )
    }

    private val plainHttp by lazy { okhttp3.OkHttpClient() }
    private suspend fun plainHttpText(url: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        plainHttp.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
            r.body?.string() ?: ""
        }
    }

    suspend fun genreStationSongs(genreId: String): Result<List<SongDto>> = runCatching {
        val raw = api.charts(storefront, types = "songs", limit = 50, genre = genreId)
        val results = raw["results"] as? Map<*, *> ?: return@runCatching emptyList()
        val songCharts = results["songs"] as? List<*> ?: return@runCatching emptyList()
        val out = mutableListOf<SongDto>()
        for (chart in songCharts) {
            val data = (chart as? Map<*, *>)?.get("data") as? List<*> ?: continue
            for (e in data) {
                val n = e as? Map<*, *> ?: continue
                val a = n["attributes"] as? Map<*, *> ?: continue
                val art = a["artwork"] as? Map<*, *>
                out += SongDto(
                    id = n["id"] as? String ?: continue,
                    title = a["name"] as? String ?: "",
                    artistName = a["artistName"] as? String ?: "",
                    albumName = a["albumName"] as? String ?: "",
                    durationMs = (a["durationInMillis"] as? Number)?.toLong() ?: 0L,
                    artworkUrl = art?.get("url") as? String,
                    artworkBgColor = art?.get("bgColor") as? String,
                    previewUrl = null,
                    previewHlsUrl = null,
                    hasLyrics = (a["hasLyrics"] as? Boolean) ?: false,
                )
            }
        }
        out.distinctBy { it.id }.shuffled()
    }

    /**
     * The artist page's payload, mapped from Apple's `views` into the same shape the
     * proxy returns so the screen doesn't care which path it came from.
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun artistFull(id: String): Result<ArtistFullDto> = runCatching {
        val catId = (if (isLibraryId(id)) catalogIdForArtist(id) else id) ?: id
        val raw = api.catalogArtistFull(storefront, catId)
        val item = (raw["data"] as? List<*>)?.firstOrNull() as? Map<*, *>
            ?: error("artist $catId not found")
        val attrs = item["attributes"] as? Map<*, *> ?: emptyMap<String, Any>()
        val views = item["views"] as? Map<*, *> ?: emptyMap<String, Any>()

        fun artwork(m: Map<*, *>?): String? =
            (m?.get("artwork") as? Map<*, *>)?.get("url") as? String

        fun songs(key: String, forceType: String? = null): List<SongDto> =
            ((views[key] as? Map<*, *>)?.get("data") as? List<*>)?.mapNotNull { e ->
                val n = e as? Map<*, *> ?: return@mapNotNull null
                val a = n["attributes"] as? Map<*, *> ?: return@mapNotNull null
                SongDto(
                    id = n["id"] as? String ?: return@mapNotNull null,
                    type = forceType ?: (n["type"] as? String ?: "songs"),
                    title = a["name"] as? String ?: "",
                    artistName = a["artistName"] as? String ?: "",
                    albumName = a["albumName"] as? String ?: "",
                    durationMs = (a["durationInMillis"] as? Number)?.toLong() ?: 0L,
                    artworkUrl = artwork(a),
                    artworkBgColor = (a["artwork"] as? Map<*, *>)?.get("bgColor") as? String,
                    previewUrl = ((a["previews"] as? List<*>)?.firstOrNull() as? Map<*, *>)
                        ?.get("url") as? String,
                    previewHlsUrl = null,
                    trackNumber = (a["trackNumber"] as? Number)?.toInt(),
                )
            } ?: emptyList()

        fun albums(key: String): List<AlbumDto> =
            ((views[key] as? Map<*, *>)?.get("data") as? List<*>)?.mapNotNull { e ->
                val n = e as? Map<*, *> ?: return@mapNotNull null
                val a = n["attributes"] as? Map<*, *> ?: return@mapNotNull null
                AlbumDto(
                    id = n["id"] as? String ?: return@mapNotNull null,
                    title = a["name"] as? String ?: "",
                    artistName = a["artistName"] as? String ?: "",
                    artworkUrl = artwork(a),
                    artworkBgColor = (a["artwork"] as? Map<*, *>)?.get("bgColor") as? String,
                    releaseDate = a["releaseDate"] as? String,
                    trackCount = (a["trackCount"] as? Number)?.toInt() ?: 0,
                )
            } ?: emptyList()

        val similar = ((views["similar-artists"] as? Map<*, *>)?.get("data") as? List<*>)
            ?.mapNotNull { e ->
                val n = e as? Map<*, *> ?: return@mapNotNull null
                val a = n["attributes"] as? Map<*, *> ?: return@mapNotNull null
                SimilarArtistDto(
                    id = n["id"] as? String ?: return@mapNotNull null,
                    name = a["name"] as? String ?: "",
                    artworkUrl = artwork(a),
                )
            } ?: emptyList()

        // Apple editorial wide hero (editorialArtwork) — pick the widest flavour present.
        val ea = attrs["editorialArtwork"] as? Map<*, *>
        val heroArt = (ea?.get("subscriptionHero") ?: ea?.get("bannerUber")
            ?: ea?.get("centeredFullscreenBackground") ?: ea?.get("storeFlowcase")
            ?: ea?.get("superHeroWide") ?: ea?.get("brickPlus")) as? Map<*, *>
        val heroUrl = (heroArt?.get("url") as? String)
            ?.replace("{w}", "1600")?.replace("{h}", "900")?.replace("{f}", "jpg")
        // Custom artist logo + hero motion video — same flavours the proxy parses (HAR-verified).
        val logoArt = ea?.get("musicContentColorLogoTrimmed") as? Map<*, *>
        val logoW = (logoArt?.get("width") as? Number)?.toDouble() ?: 0.0
        val logoH = (logoArt?.get("height") as? Number)?.toDouble() ?: 0.0
        val logoUrl = (logoArt?.get("url") as? String)?.takeIf { logoW > 0 && logoH > 0 }
            ?.replace("{w}", "1200")?.replace("{h}", (1200 * logoH / logoW).toInt().toString())
            ?.replace(Regex("\\.(jpg|webp)$"), ".png")
        val heroVid = ((attrs["editorialVideo"] as? Map<*, *>)?.get("motionArtistFullscreen16x9") as? Map<*, *>)
        val heroVideoUrl = heroVid?.get("video") as? String
        val heroPosterUrl = ((heroVid?.get("previewFrame") as? Map<*, *>)?.get("url") as? String)
            ?.replace("{w}", "1600")?.replace("{h}", "900")?.replace("{c}", "bb")?.replace("{f}", "jpg")

        ArtistFullDto(
            id = item["id"] as? String ?: catId,
            name = attrs["name"] as? String ?: "",
            artworkUrl = artwork(attrs),
            heroUrl = heroUrl,
            logoUrl = logoUrl,
            logoAspect = if (logoW > 0 && logoH > 0) (logoW / logoH).toFloat() else null,
            heroVideoUrl = heroVideoUrl,
            heroPosterUrl = heroPosterUrl,
            heroBgColor = (heroArt?.get("bgColor") as? String)?.let { "#$it" },
            heroTextColor = (heroArt?.get("textColor1") as? String)?.let { "#$it" },
            genreNames = (attrs["genreNames"] as? List<*>)?.filterIsInstance<String>() ?: emptyList(),
            editorialNotes = ((attrs["editorialNotes"] as? Map<*, *>)?.get("standard")
                ?: (attrs["editorialNotes"] as? Map<*, *>)?.get("short")) as? String,
            origin = attrs["origin"] as? String,
            bornOrFormed = attrs["bornOrFormed"] as? String,
            artistBio = attrs["artistBio"] as? String,
            topSongs = songs("top-songs"),
            musicVideos = songs("top-music-videos", forceType = "music-videos"),
            latestRelease = albums("latest-release").firstOrNull(),
            albums = albums("full-albums"),
            featuredAlbums = albums("featured-albums"),
            playlists = albums("playlists"),
            similarArtists = similar,
        )
    }

    suspend fun artistAlbums(id: String): Result<List<AlbumDto>> = runCatching {
        val catId = if (isLibraryId(id)) catalogIdForArtist(id) else id
        api.catalogArtistAlbums(storefront, catId ?: id).data.map { it.toAlbumDto() }
    }

    suspend fun libraryArtists(): Result<List<ArtistDto>> = runCatching {
        val libArtists = mutableListOf<AppleItem<AppleArtistAttrs>>()
        var offset = 0
        while (true) {
            val page = api.libraryArtists(limit = 100, offset = offset)
            libArtists += page.data
            if (page.next == null || page.data.isEmpty()) break
            offset += 100
            if (libArtists.size >= 1000) break
        }
        // Library artist objects carry no artwork — resolve it from the catalog artist
        // the library entry points at (batched, ~20 ids/request).
        val catIdByLib = libArtists.associate { it.id to it.relationships?.catalog?.data?.firstOrNull()?.id }
        val artworkByCatId = HashMap<String, String?>()
        catIdByLib.values.filterNotNull().distinct().chunked(20).forEach { chunk ->
            runCatching {
                api.catalogArtistsByIds(storefront, chunk.joinToString(",")).data.forEach { ca ->
                    artworkByCatId[ca.id] = ca.attributes?.artwork?.url
                }
            }
        }
        libArtists.map { item ->
            val dto = item.toArtistDto()
            if (dto.artworkUrl != null) return@map dto
            val art = catIdByLib[item.id]?.let { artworkByCatId[it] }
            if (art != null) dto.copy(artworkUrl = art) else dto
        }
    }

    /**
     * Charts, shaped like the proxy's Browse/genre payload. Apple nests these as
     * results.albums[] -> { name, data[] }, one entry per chart.
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun charts(genre: String? = null): Result<List<Pair<String, List<AlbumDto>>>> = runCatching {
        val raw = api.charts(storefront, genre = genre)
        val results = raw["results"] as? Map<*, *> ?: return@runCatching emptyList()
        val out = mutableListOf<Pair<String, List<AlbumDto>>>()
        for (kind in listOf("albums", "playlists")) {
            val charts = results[kind] as? List<*> ?: continue
            for (chart in charts) {
                val c = chart as? Map<*, *> ?: continue
                val title = c["name"] as? String ?: continue
                val items = (c["data"] as? List<*>)?.mapNotNull { e ->
                    val n = e as? Map<*, *> ?: return@mapNotNull null
                    val a = n["attributes"] as? Map<*, *> ?: return@mapNotNull null
                    AlbumDto(
                        id = n["id"] as? String ?: return@mapNotNull null,
                        title = a["name"] as? String ?: "",
                        artistName = (a["artistName"] ?: a["curatorName"]) as? String ?: "",
                        artworkUrl = (a["artwork"] as? Map<*, *>)?.get("url") as? String,
                        type = if (kind == "playlists") "playlists" else "albums",
                        artworkBgColor = (a["artwork"] as? Map<*, *>)?.get("bgColor") as? String,
                        releaseDate = a["releaseDate"] as? String,
                        trackCount = (a["trackCount"] as? Number)?.toInt() ?: 0,
                    )
                } ?: emptyList()
                if (items.isNotEmpty()) out.add(title to items)
            }
        }
        out
    }

    suspend fun genres(): Result<List<GenreDto>> = runCatching {
        api.catalogGenres(storefront).data.map { GenreDto(id = it.id, name = it.attributes?.name ?: "") }
    }

    /**
     * Motion artwork hangs off the album, not the song, so resolve song -> album first.
     * Returns null rather than failing — a missing loop is not an error.
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun motion(songId: String): Result<com.applemusicktv.data.repository.MotionUrls> = runCatching {
        val none = com.applemusicktv.data.repository.MotionUrls(null, null)
        val catSongId = if (isLibraryId(songId)) catalogIdForSong(songId) ?: return@runCatching none else songId
        val song = api.catalogSong(storefront, catSongId).data.firstOrNull() ?: return@runCatching none
        val albumId = song.relationships?.albums?.data?.firstOrNull()?.id
            ?: song.relationships?.catalog?.data?.firstOrNull()?.id
            ?: return@runCatching none
        val raw = api.catalogAlbumWithMotion(storefront, albumId)
        val data = (raw["data"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: return@runCatching none
        val attrs = data["attributes"] as? Map<*, *> ?: return@runCatching none
        val ev = attrs["editorialVideo"] as? Map<*, *> ?: return@runCatching none
        com.applemusicktv.data.repository.MotionUrls(square = evVideo(ev, "motionSquareVideo1x1", "motionDetailSquare"), tall = evVideo(ev, "motionDetailTall", "motionSquareVideo3x4", "motionTallVideo3x4"))
    }

    /** First present `.video` string among the given editorialVideo variant keys. */
    @Suppress("UNCHECKED_CAST")
    private fun evVideo(ev: Map<*, *>, vararg keys: String): String? {
        for (k in keys) {
            val v = (ev[k] as? Map<*, *>)?.get("video") as? String
            if (v != null) return v
        }
        return null
    }

    /** Motion artwork for an album card directly (l.* resolves to catalog first). Null if none. */
    @Suppress("UNCHECKED_CAST")
    suspend fun albumMotion(albumId: String): Result<String?> = runCatching {
        val catId = if (isLibraryId(albumId)) catalogIdForAlbum(albumId) ?: return@runCatching null else albumId
        val raw = api.catalogAlbumWithMotion(storefront, catId)
        val attrs = ((raw["data"] as? List<*>)?.firstOrNull() as? Map<*, *>)?.get("attributes") as? Map<*, *>
        val ev = attrs?.get("editorialVideo") as? Map<*, *> ?: return@runCatching null
        val square = (ev["motionSquareVideo1x1"] ?: ev["motionDetailSquare"]) as? Map<*, *>
            ?: return@runCatching null
        (square["video"] as? String)
    }

    /** Probe: log what a personalized station (ra.*) actually returns. */
    suspend fun probeStation(id: String): Result<String> = runCatching {
        val raw = api.catalogStation(storefront, id)
        val json = org.json.JSONObject(raw as Map<String, Any?>).toString()
        android.util.Log.i("StationProbe", "id=$id keys=${(raw["data"] as? List<*>)?.firstOrNull()?.let { (it as? Map<*,*>)?.keys }}")
        android.util.Log.i("StationProbe", "body=${json.take(1200)}")
        json
    }

    /** Motion artwork for an editorial playlist (pl.*). Null for user playlists. */
    @Suppress("UNCHECKED_CAST")
    suspend fun playlistMotion(playlistId: String): Result<String?> = runCatching {
        if (!playlistId.startsWith("pl.")) return@runCatching null
        val raw = api.catalogPlaylistWithMotion(storefront, playlistId)
        val data = (raw["data"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: return@runCatching null
        val attrs = data["attributes"] as? Map<*, *> ?: return@runCatching null
        val video = attrs["editorialVideo"] as? Map<*, *> ?: return@runCatching null
        val square = (video["motionSquareVideo1x1"] ?: video["motionDetailSquare"]) as? Map<*, *>
            ?: return@runCatching null
        (square["video"] as? String)
    }

    suspend fun playlistTracks(id: String): Result<LibrarySongsResponse> = runCatching {
        // "pl.*" = catalog playlist; "p.*" (and everything else) = the user's library
        // playlist — routing library ids to the catalog endpoint 404'd them. Paginate
        // both so playlists longer than 100 tracks come back whole.
        val isCatalog = id.startsWith("pl.")
        val all = mutableListOf<AppleItem<AppleSongAttrs>>()
        var offset = 0
        while (true) {
            val page = if (isCatalog) api.catalogPlaylistTracks(storefront, id, limit = 100, offset = offset)
                       else api.playlistTracks(id, limit = 100, offset = offset)
            all += page.data
            if (page.next == null || page.data.isEmpty()) break
            offset += 100
            if (all.size >= 1000) break
        }
        LibrarySongsResponse(songs = all.map { it.toSongDto() })
    }
}
