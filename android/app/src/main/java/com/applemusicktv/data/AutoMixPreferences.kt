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
@Singleton
class AutoMixPreferences @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("automix_prefs", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", false))
    /** Emits on every change so playback picks up the toggle without an app restart. */
    val enabled: StateFlow<Boolean> = _enabled

    fun isEnabled(): Boolean = _enabled.value

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean("enabled", on) }
        _enabled.value = on
    }
}
