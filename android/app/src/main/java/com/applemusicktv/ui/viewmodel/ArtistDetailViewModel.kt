package com.applemusicktv.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.applemusicktv.data.model.Album
import com.applemusicktv.data.model.Song
import com.applemusicktv.data.network.SimilarArtistDto
import com.applemusicktv.data.repository.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ArtistDetailUiState(
    val isLoading:      Boolean = true,
    val name:           String = "",
    val artworkUrl:     String? = null,
    /** Apple editorial wide hero banner + its theming colours (null when the artist has none). */
    val heroUrl:        String? = null,
    val logoUrl:        String? = null,
    val logoAspect:     Float? = null,
    val heroVideoUrl:   String? = null,
    val heroPosterUrl:  String? = null,
    val heroBgColor:    String? = null,
    val heroTextColor:  String? = null,
    val bio:            String? = null,
    /** Richer long-form artist bio (Apple `artistBio`); falls back to editorial notes. */
    val fullBio:        String? = null,
    /** About-box facts. origin = hometown ("Toronto, ON, Canada"), born = "February 16, 1990". */
    val origin:         String? = null,
    val born:           String? = null,
    val genres:         List<String> = emptyList(),
    val topSongs:       List<Song> = emptyList(),
    val musicVideos:    List<Song> = emptyList(),
    val latestRelease:  Album? = null,
    val albums:         List<Album> = emptyList(),
    val featuredAlbums: List<Album> = emptyList(),
    val playlists:      List<Album> = emptyList(),
    val similarArtists: List<SimilarArtistDto> = emptyList(),
    val error:          String? = null,
)

@HiltViewModel
class ArtistDetailViewModel @Inject constructor(
    private val repo: MusicRepository,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val artistId = savedState.get<String>("artistId") ?: ""
    private val _state = MutableStateFlow(ArtistDetailUiState())
    val state: StateFlow<ArtistDetailUiState> = _state

    init { if (artistId.isNotEmpty()) load() }

    private fun load() = viewModelScope.launch {
        repo.getArtistFull(artistId)
            .onSuccess { d ->
                _state.value = ArtistDetailUiState(
                    isLoading      = false,
                    name           = d.name,
                    artworkUrl     = d.artworkUrl,
                    heroUrl        = d.heroUrl,
                    logoUrl        = d.logoUrl,
                    logoAspect     = d.logoAspect,
                    heroVideoUrl   = d.heroVideoUrl,
                    heroPosterUrl  = d.heroPosterUrl,
                    heroBgColor    = d.heroBgColor,
                    heroTextColor  = d.heroTextColor,
                    bio            = d.editorialNotes,
                    fullBio        = d.artistBio ?: d.editorialNotes,
                    origin         = d.origin,
                    born           = d.bornOrFormed,
                    genres         = d.genreNames,
                    topSongs       = d.topSongs.map(repo::songFromDto),
                    musicVideos    = d.musicVideos.map(repo::songFromDto),
                    latestRelease  = d.latestRelease?.let(repo::albumFromDto),
                    albums         = d.albums.map(repo::albumFromDto),
                    featuredAlbums = d.featuredAlbums.map(repo::albumFromDto),
                    playlists      = d.playlists.map(repo::albumFromDto),
                    similarArtists = d.similarArtists,
                )
            }
            .onFailure { _state.value = ArtistDetailUiState(isLoading = false, error = it.message) }
    }

    /**
     * Artist station: a generated, endless-feeling queue built from this artist's
     * top songs interleaved with a few similar artists' top songs, then shuffled.
     * Plays through the normal engine (no live-radio stream needed).
     */
    fun playStation(onReady: (List<Song>) -> Unit) = viewModelScope.launch {
        val s = _state.value
        val pool = s.topSongs.toMutableList()
        s.similarArtists.take(3).forEach { sim ->
            repo.getArtistFull(sim.id).onSuccess { d ->
                pool += d.topSongs.map(repo::songFromDto)
            }
        }
        val station = pool.distinctBy { it.id }.shuffled().take(40)
        if (station.isNotEmpty()) onReady(station)
    }
}
