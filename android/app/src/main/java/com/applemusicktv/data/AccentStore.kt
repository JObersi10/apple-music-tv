package com.applemusicktv.data

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow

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

    val flow = MutableStateFlow(options[0].color)
    private var current: Option = options[0]

    fun init(context: Context) {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, options[0].id) ?: options[0].id
        current = options.firstOrNull { it.id == id } ?: options[0]
        flow.value = current.color
    }

    fun currentColor(): Color = flow.value

    fun currentOption(): Option = current

    fun setOption(context: Context, option: Option) {
        current = option
        flow.value = option.color
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, option.id).apply()
    }
}
