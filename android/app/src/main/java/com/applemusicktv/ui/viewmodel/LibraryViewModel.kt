package com.applemusicktv.ui.viewmodel

import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.model.Album
import com.applemusicktv.data.model.Artist
import com.applemusicktv.data.model.Song
import com.applemusicktv.data.network.PlaylistDto
import com.applemusicktv.data.repository.MusicRepository
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SortField { DEFAULT, NAME, ARTIST, DATE }
enum class SortDir   { ASC, DESC }

data class SortState(val field: SortField = SortField.DEFAULT, val dir: SortDir = SortDir.ASC)

data class LibraryState(
    val isLoading: Boolean = false,
    val hasMut: Boolean = false,
    val playlists: List<PlaylistDto> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val songs: List<Song> = emptyList(),
    val videos: List<Song> = emptyList(),
    val error: String? = null,
    val sort: SortState = SortState(),
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: MusicRepository,
    private val mutPrefs: MutPreferences,
    private val moshi: Moshi,
    private val pinsPrefs: com.applemusicktv.data.PinsPreferences,
) : ViewModel() {

    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state

    private val cachePrefs = context.getSharedPreferences("library_cache", Context.MODE_PRIVATE)
    private val playlistsAdapter = moshi.adapter<List<PlaylistDto>>(Types.newParameterizedType(List::class.java, PlaylistDto::class.java))
    private val albumsAdapter    = moshi.adapter<List<Album>>(Types.newParameterizedType(List::class.java, Album::class.java))
    private val artistsAdapter   = moshi.adapter<List<Artist>>(Types.newParameterizedType(List::class.java, Artist::class.java))
    private val songsAdapter     = moshi.adapter<List<Song>>(Types.newParameterizedType(List::class.java, Song::class.java))

    init {
        loadCache()
        loadSavedSort()
        refresh()
    }

    private fun loadSavedSort() {
        val fieldIdx = cachePrefs.getInt("sort_field", -1)
        if (fieldIdx < 0) return
        val field = SortField.entries.getOrNull(fieldIdx) ?: return
        val dir = SortDir.entries.getOrNull(cachePrefs.getInt("sort_dir", 0)) ?: SortDir.ASC
        _state.value = _state.value.copy(sort = SortState(field, dir))
    }

    /** Load the persisted library so content shows immediately on cold start. */
    private fun loadCache() {
        if (mutPrefs.getMUT().isEmpty()) return
        try {
            val playlists = cachePrefs.getString("playlists", null)?.let { playlistsAdapter.fromJson(it) } ?: emptyList()
            val albums    = cachePrefs.getString("albums", null)?.let { albumsAdapter.fromJson(it) } ?: emptyList()
            val artists   = cachePrefs.getString("artists", null)?.let { artistsAdapter.fromJson(it) } ?: emptyList()
            val songs     = cachePrefs.getString("songs", null)?.let { songsAdapter.fromJson(it) } ?: emptyList()
            val videos    = cachePrefs.getString("videos", null)?.let { songsAdapter.fromJson(it) } ?: emptyList()
            if (playlists.isNotEmpty() || albums.isNotEmpty() || songs.isNotEmpty()) {
                _state.value = _state.value.copy(hasMut = true, playlists = playlists, albums = albums, artists = artists, songs = songs, videos = videos)
            }
        } catch (_: Exception) {}
    }

    private fun saveCache(playlists: List<PlaylistDto>, albums: List<Album>, artists: List<Artist>, songs: List<Song>) {
        try {
            cachePrefs.edit {
                putString("playlists", playlistsAdapter.toJson(playlists))
                putString("albums", albumsAdapter.toJson(albums))
                putString("artists", artistsAdapter.toJson(artists))
                putString("songs", songsAdapter.toJson(songs))
            }
        } catch (_: Exception) {}
    }

    fun setSort(field: SortField) {
        val cur = _state.value.sort
        val newDir = if (cur.field == field && cur.dir == SortDir.ASC) SortDir.DESC else SortDir.ASC
        setSort(field, newDir)
    }

    /** Explicit field + direction — used by the sort popup, which picks both. */
    fun setSort(field: SortField, dir: SortDir) {
        val newSort = SortState(field, dir)
        _state.value = _state.value.copy(sort = newSort)
        cachePrefs.edit {
            putInt("sort_field", newSort.field.ordinal)
            putInt("sort_dir", newSort.dir.ordinal)
        }
    }

    /** The real Apple Music "Pins" (official app's own Library > Pins folder), fetched once —
     *  read-only, merged into [pins] below rather than replacing the local pin store. */
    private val _applePins = MutableStateFlow<List<com.applemusicktv.data.PinItem>>(emptyList())

    /** All pins (S5 local store + real Apple pins merged in, Apple's own de-duped against a
     *  local pin of the same type+id so an item pinned both ways doesn't show twice). The Pins
     *  shelf reads this. */
    val pins: StateFlow<List<com.applemusicktv.data.PinItem>> =
        kotlinx.coroutines.flow.combine(pinsPrefs.pins, _applePins) { local, apple ->
            val localKeys = local.map { it.type to it.id }.toSet()
            local + apple.filterNot { (it.type to it.id) in localKeys }
        }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, pinsPrefs.pins.value, )

    /** True only for a pin actually stored in PinsPreferences — an Apple-sourced pin has no
     *  confirmed write endpoint, so [togglePinItem] must not pretend to unpin it. */
    fun isLocalPin(type: String, id: String) = pinsPrefs.isPinned(type, id)

    private val _pinnedIds = MutableStateFlow(pinsPrefs.idsOfType("playlist"))
    val pinnedIds: StateFlow<Set<String>> = _pinnedIds

    init {
        viewModelScope.launch {
            pinsPrefs.pins.collect { items ->
                _pinnedIds.value = items.filter { it.type == "playlist" }.map { it.id }.toSet()
            }
        }
        viewModelScope.launch {
            repo.getApplePins().onSuccess { _applePins.value = it }
        }
    }

    /** Playlist hold-to-pin — gesture unchanged, now backed by the typed pin store. */
    fun togglePin(id: String) {
        val pl = _state.value.playlists.firstOrNull { it.id == id }
        pinsPrefs.toggle(
            com.applemusicktv.data.PinItem(
                type = "playlist", id = id,
                title = pl?.name ?: "",
                subtitle = pl?.curatorName ?: "",
                artworkUrl = pl?.artworkUrl,
            ))
    }

    fun togglePin(playlist: PlaylistDto) {
        pinsPrefs.toggle(
            com.applemusicktv.data.PinItem(
                type = "playlist", id = playlist.id,
                title = playlist.name,
                subtitle = playlist.curatorName,
                artworkUrl = playlist.artworkUrl,
            ))
    }

    fun togglePinItem(item: com.applemusicktv.data.PinItem) = pinsPrefs.toggle(item)

    fun isPinned(id: String) = pinsPrefs.isPinned("playlist", id)
    fun isPinned(type: String, id: String) = pinsPrefs.isPinned(type, id)

    fun sortedPlaylists(): List<PlaylistDto> {
        val s = _state.value
        val pinned = _pinnedIds.value
        val list = s.playlists
        val sorted = when (s.sort.field) {
            SortField.NAME -> list.sortedBy { it.name.lowercase() }
            else           -> list
        }
        val ordered = if (s.sort.dir == SortDir.DESC) sorted.reversed() else sorted
        val (pins, rest) = ordered.partition { it.id in pinned }
        return pins.sortedBy { it.name.lowercase() } + rest
    }

    fun sortedAlbums(): List<Album> {
        val s = _state.value
        val list = s.albums
        val sorted = when (s.sort.field) {
            SortField.NAME   -> list.sortedBy { it.title.lowercase() }
            SortField.ARTIST -> list.sortedBy { it.artistName.lowercase() }
            else             -> list
        }
        return if (s.sort.dir == SortDir.DESC) sorted.reversed() else sorted
    }

    fun sortedSongs(): List<Song> {
        val s = _state.value
        val list = s.songs
        val sorted = when (s.sort.field) {
            SortField.NAME   -> list.sortedBy { it.title.lowercase() }
            SortField.ARTIST -> list.sortedBy { it.artistName.lowercase() }
            else             -> list
        }
        return if (s.sort.dir == SortDir.DESC) sorted.reversed() else sorted
    }

    fun sortedArtists(): List<Artist> {
        val s = _state.value
        val list = s.artists
        val sorted = when (s.sort.field) {
            SortField.NAME -> list.sortedBy { it.name.lowercase() }
            else           -> list
        }
        return if (s.sort.dir == SortDir.DESC) sorted.reversed() else sorted
    }

    fun playPlaylist(id: String, playerVm: PlayerViewModel) = viewModelScope.launch {
        repo.getPlaylistTracks(id).onSuccess { songs ->
            if (songs.isNotEmpty()) playerVm.playAlbum(songs, 0)
        }
    }

    fun refresh() {
        val mut = mutPrefs.getMUT()
        if (mut.isEmpty()) {
            _state.value = LibraryState(hasMut = false)
            return
        }
        // Keep showing the cached lists while refreshing; only swap a section when it ACTUALLY changed, so
        // reopening Library never blanks or re-decodes identical covers (the "covers refresh" flicker).
        _state.update { it.copy(isLoading = true, hasMut = true) }
        // Fetch each section independently — each shows up the moment it arrives.
        val job = viewModelScope.launch {
            launch {
                repo.getLibraryPlaylists().onSuccess { p ->
                    if (p != _state.value.playlists) {
                        _state.update { it.copy(playlists = p) }
                        cachePrefs.edit { putString("playlists", playlistsAdapter.toJson(p)) }
                    }
                }
            }
            launch {
                repo.getLibraryAlbums().onSuccess { a ->
                    if (a != _state.value.albums) {
                        _state.update { it.copy(albums = a) }
                        cachePrefs.edit { putString("albums", albumsAdapter.toJson(a)) }
                    }
                }
            }
            launch {
                repo.getLibraryArtists().onSuccess { art ->
                    if (art != _state.value.artists) {
                        _state.update { it.copy(artists = art) }
                        cachePrefs.edit { putString("artists", artistsAdapter.toJson(art)) }
                    }
                }
            }
            launch {
                repo.getLibrarySongs().onSuccess { s ->
                    if (s != _state.value.songs) {
                        _state.update { it.copy(songs = s) }
                        cachePrefs.edit { putString("songs", songsAdapter.toJson(s)) }
                    }
                }
            }
            launch {
                repo.getLibraryMusicVideos().onSuccess { v ->
                    if (v != _state.value.videos) {
                        _state.update { it.copy(videos = v) }
                        cachePrefs.edit { putString("videos", songsAdapter.toJson(v)) }
                    }
                }
            }
        }
        job.invokeOnCompletion { _state.update { it.copy(isLoading = false) } }
    }
}
