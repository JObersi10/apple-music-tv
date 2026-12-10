package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * AutoMix = a beat-matched, equal-power crossfade (an auto-DJ transition) instead of the plain
 * linear fade. Default OFF: when off, playback is byte-identical to today. When on, the end-of-song
 * crossfade additionally (a) uses an equal-power curve so loudness doesn't sag at the midpoint, and
 * (b) tempo-locks the incoming track to the outgoing one when their BPMs are close (ratios ½/1/2,
 * ≤8 % stretch) via pitch-preserving speed, then glides back to the track's own tempo after the swap.
 *
 * Deliberately cheap for the Fire TV: the only extra work is the existing bass-onset detector running
 * on the incoming player for the few seconds of the crossfade lead (orb/band DSP stays skipped there),
 * and a ≤8 % Sonic time-stretch Media3 already carries in the audio chain. Nothing runs when OFF.
 * Approach reimplemented from Orpheon (kota-zo/Orpheon, GPL-3.0) — no GPL code copied.
 */
/**
 * Where the beat-matched transition STARTS. END = the classic last-~10s crossfade. HALF / LATER
 * start the blend mid-song (a true DJ cut) — the outgoing track is faded out early at that point and
 * the next one mixed in on-beat. Tempo-lock still adapts automatically regardless of the start point.
 */
enum class AutoMixPoint(val id: Int, val label: String, val frac: Float) {
    END(0, "End of song", 1f),
    LATER(1, "Last quarter", 0.75f),
    HALF(2, "Halfway", 0.5f);
    companion object { fun from(id: Int) = entries.firstOrNull { it.id == id } ?: END }
}

@Singleton
class AutoMixPreferences @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("automix_prefs", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", false))
    /** Emits on every change so playback picks up the toggle without an app restart. */
    val enabled: StateFlow<Boolean> = _enabled

    private val _point = MutableStateFlow(AutoMixPoint.from(prefs.getInt("point", 0)))
    val point: StateFlow<AutoMixPoint> = _point

    fun isEnabled(): Boolean = _enabled.value

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean("enabled", on) }
        _enabled.value = on
    }

    fun point(): AutoMixPoint = _point.value

    fun setPoint(p: AutoMixPoint) {
        prefs.edit { putInt("point", p.id) }
        _point.value = p
    }
}
