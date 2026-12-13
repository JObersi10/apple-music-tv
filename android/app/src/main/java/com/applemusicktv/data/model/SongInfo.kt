package com.applemusicktv.data.model

/** Extra track metadata for the "Get Info" dialog. Every field is null when unavailable. */
data class SongInfo(
    val composer:      String? = null,
    val copyright:     String? = null,
    val recordLabel:   String? = null,
    val releaseDate:   String? = null,
    val isrc:          String? = null,
    val contentRating: String? = null,
)
