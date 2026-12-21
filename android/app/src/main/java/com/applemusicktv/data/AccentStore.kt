package com.applemusicktv.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Accent color options (roadmap: classic Apple Music red, new blue,
 *  violet, green). Applied to settings toggles, Now Playing accents,
 *  the nav-bar playing animation, and the sing pill. */
object AccentStore {

    data class Option(val id: String, val label: String, val color: Color)

    val options = listOf(
        Option("red", "Apple Red", Color(0xFFFA233B)),
        Option("blue", "Apple Blue", Color(0xFF5491F4)),
        Option("violet", "Violet", Color(0xFF8A6CFF)),
        Option("green", "Green", Color(0xFF1DB954)),
    )

    private const val PREFS = "accent_prefs"
    private const val KEY = "accent_id"

    // Compose-observable (not a plain StateFlow): currentColor() is called directly, inline,
    // from ~80 call sites across every screen — none of them collectAsState() it. Backing it with
    // mutableStateOf means reading it DURING composition auto-subscribes that composable to the
    // snapshot system, so every one of those call sites recomposes live when the accent changes,
    // with no call-site changes needed. A plain StateFlow's .value read does NOT do this — that
    // was the actual gap behind "the accent picker doesn't reach everything live".
    private var colorState by mutableStateOf(options[0].color)
    private var current: Option = options[0]

    fun init(context: Context) {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, options[0].id) ?: options[0].id
        current = options.firstOrNull { it.id == id } ?: options[0]
        colorState = current.color
    }

    fun currentColor(): Color = colorState

    fun currentOption(): Option = current

    fun setOption(context: Context, option: Option) {
        current = option
        colorState = option.color
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, option.id).apply()
    }
}
