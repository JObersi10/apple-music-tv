package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's manual A/V "extra" offset — remembered PER OUTPUT ROUTE, not globally. Bluetooth and the
 * built-in output (speaker / HDMI) have very different latencies, so a single value is wrong on one of
 * them. Each route keeps its own saved offset; [setActiveRoute] flips which one is live when the output
 * changes, and `offsetMs` / [getOffset] always reflect the ACTIVE route (so the audio player, the video
 * player, and the Settings stepper all read/write the right bucket without knowing about routing).
 */
@Singleton
class LyricsOffsetPreferences @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("lyrics_prefs", Context.MODE_PRIVATE)

    private fun key(bt: Boolean) = if (bt) "offset_ms_bt" else "offset_ms_speaker"

    // Migration: the old single "offset_ms" seeds BOTH routes once, so an existing nudge isn't lost.
    init {
        if (prefs.contains("offset_ms") && !prefs.contains("offset_ms_speaker")) {
            val old = prefs.getLong("offset_ms", 0L)
            prefs.edit {
                putLong("offset_ms_speaker", old); putLong("offset_ms_bt", old); remove("offset_ms")
            }
        }
    }

    @Volatile private var activeBt = false

    private val _offsetMs = MutableStateFlow(prefs.getLong(key(false), 0L))
    /** The ACTIVE route's offset. Emits on every change so the UI follows edits (incl. from :8080). */
    val offsetMs: StateFlow<Long> = _offsetMs

    fun getOffset(): Long = _offsetMs.value

    /** Called when the live output route changes (true = Bluetooth). Swaps the exposed offset to that
     *  route's saved value — the stepper and both players then show/apply that route's own number. */
    fun setActiveRoute(bt: Boolean) {
        if (bt == activeBt) return
        activeBt = bt
        _offsetMs.value = prefs.getLong(key(bt), 0L)
    }

    /** Write the offset for the CURRENTLY ACTIVE route only. */
    fun setOffset(ms: Long) {
        prefs.edit { putLong(key(activeBt), ms) }
        _offsetMs.value = ms
    }
}
