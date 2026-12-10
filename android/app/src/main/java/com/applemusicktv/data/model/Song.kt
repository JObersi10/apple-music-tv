package com.applemusicktv.data.model

data class Song(
    val id:             String,
    val title:          String,
    val artistName:     String,
    val albumName:      String,
    val durationMs:     Long,
    val popularity:     Double? = null,
    val artworkUrl:     String?,
    val artworkBgColor: String?,
    val previewUrl:     String?,
    val hasLyrics:      Boolean = false,
    val trackNumber:    Int?    = null,
    val genreNames:     List<String> = emptyList(),
    val artistId:       String? = null,
    val albumId:        String? = null,
    val type:           String  = "songs",
    /** Apple cleared this track for Sing-style vocal attenuation (catalog attr of the same name).
     *  Defaults true — unknown/older payloads stay eligible; the player gates on it per track. */
    val isVocalAttenuationAllowed: Boolean = true,
) {
    /** Music-video rows (catalog `music-videos` / library `library-music-videos`)
     *  play through the fullscreen video path, not the audio player. */
    val isMusicVideo: Boolean get() = type.contains("music-video")

    fun artworkUrl(size: Int) = artworkUrl
        ?.replace("{w}", "$size")
        ?.replace("{h}", "$size")
        ?.replace("{f}", "jpg")

    val durationFormatted: String get() {
        val s = durationMs / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
