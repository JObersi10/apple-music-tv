package com.applemusicktv.data

/**
 * Tri-state artwork setting: Auto / On / Off, stored as an Int pref.
 *  - [AUTO] — the historic default behaviour for the feature.
 *  - [ON]   — always on, even where Auto would back off (e.g. Low Power for motion).
 *  - [OFF]  — never on; for motion this means not even fetching the motion URL.
 */
enum class ArtworkMode(val id: Int, val label: String) {
    AUTO(0, "Auto"),
    ON(1, "On"),
    OFF(2, "Off");

    companion object {
        fun fromId(id: Int): ArtworkMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}
