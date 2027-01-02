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
enum class AutoMixPoint(val id: Int, private val enLabel: String, private val zhLabel: String, val frac: Float) {
    END(0, "End of song", "曲末过渡", 1f),
    DYNAMIC(1, "Dynamic (auto-detect)", "智能识别", 1f),
    LATER(2, "Last quarter", "后四分之一", 0.75f),
    HALF(3, "Halfway", "歌曲中段", 0.5f);

    val label: String get() = com.applemusicktv.util.tr(enLabel, zhLabel)
    companion object {
        fun from(id: Int) = entries.firstOrNull { it.id == id } ?: END
        /** Basic view cycles END↔DYNAMIC only; LATER/HALF are advanced manual overrides. */
        val basic = listOf(END, DYNAMIC)
    }
}

@Singleton
class AutoMixPreferences @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("automix_prefs", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", false))
    /** Emits on every change so playback picks up the toggle without an app restart. */
    val enabled: StateFlow<Boolean> = _enabled

    private val _point = MutableStateFlow(AutoMixPoint.from(prefs.getInt("point", 0)))
    val point: StateFlow<AutoMixPoint> = _point

    // Orpheon-style knobs. Defaults = today's behaviour.
    private val _maxStretch = MutableStateFlow(prefs.getFloat("max_stretch", 0.08f))
    /** Beat-match tempo tolerance: 0.04 / 0.08 / 0.12 (±4/8/12%). */
    val maxStretch: StateFlow<Float> = _maxStretch

    private val _tempoLock = MutableStateFlow(prefs.getBoolean("tempo_lock", true))
    val tempoLock: StateFlow<Boolean> = _tempoLock

    private val _transitionMs = MutableStateFlow(prefs.getLong("transition_ms", 10_000L))
    /** Length of the beat-matched fade, 4–16 s. */
    val transitionMs: StateFlow<Long> = _transitionMs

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

    fun cycleMaxStretch() {
        val next = when (_maxStretch.value) { 0.04f -> 0.08f; 0.08f -> 0.12f; else -> 0.04f }
        prefs.edit { putFloat("max_stretch", next) }
        _maxStretch.value = next
    }

    fun setTempoLock(on: Boolean) {
        prefs.edit { putBoolean("tempo_lock", on) }
        _tempoLock.value = on
    }

    /** [up] false = the "−" button: actually step DOWN (it used to increment like "+"). 4–16s, wraps. */
    fun cycleTransitionMs(up: Boolean = true) {
        val cur = _transitionMs.value
        val next = if (up) { if (cur >= 16_000L) 4_000L else cur + 2_000L }
                   else     { if (cur <= 4_000L) 16_000L else cur - 2_000L }
        prefs.edit { putLong("transition_ms", next) }
        _transitionMs.value = next
    }
}
