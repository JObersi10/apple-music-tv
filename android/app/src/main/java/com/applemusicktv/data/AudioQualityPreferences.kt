package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Separate toggles for proxy-served quality tiers. All default
 * OFF so the stock AAC path is unchanged until the user opts in.
 * Precedence when several are on: atmos > hi-res > alac.
 * Effective only with a device profile active on the server;
 * with a MUT profile the server ignores the quality request
 * and serves AAC (the fallback).
 */
@Singleton
class AudioQualityPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("audio_quality_prefs", Context.MODE_PRIVATE)

    private val _lossless = MutableStateFlow(prefs.getBoolean("lossless", false))
    val lossless: StateFlow<Boolean> = _lossless
    fun isLossless(): Boolean = _lossless.value
    fun setLossless(on: Boolean) { prefs.edit { putBoolean("lossless", on) }; _lossless.value = on }

    private val _hiRes = MutableStateFlow(prefs.getBoolean("hires", false))
    val hiRes: StateFlow<Boolean> = _hiRes
    fun isHiRes(): Boolean = _hiRes.value
    fun setHiRes(on: Boolean) { prefs.edit { putBoolean("hires", on) }; _hiRes.value = on }

    private val _atmos = MutableStateFlow(prefs.getBoolean("atmos", false))
    val atmos: StateFlow<Boolean> = _atmos
    fun isAtmos(): Boolean = _atmos.value
    fun setAtmos(on: Boolean) { prefs.edit { putBoolean("atmos", on) }; _atmos.value = on }

    // At track start, briefly wait for the lossless file before falling back to AAC
    // ("load highest quality first"). Default ON: quality toggles imply the listener
    // wants the best available rendition for THIS play, not just the next one.
    private val _loadBestFirst = MutableStateFlow(prefs.getBoolean("best_first", true))
    val loadBestFirst: StateFlow<Boolean> = _loadBestFirst
    fun loadBestFirst(): Boolean = _loadBestFirst.value
    fun setLoadBestFirst(on: Boolean) { prefs.edit { putBoolean("best_first", on) }; _loadBestFirst.value = on }

    // Atmos passthrough: build song-player sinks with NO processor chain so E-AC-3 JOC
    // can bitstream to the AVR (true Atmos). Trade-off: beat/tempo/gain/vocal processing
    // bypassed for song playback. Applied at player build (app restart).
    private val _atmosPassthrough = MutableStateFlow(prefs.getBoolean("atmos_passthrough", false))
    val atmosPassthrough: StateFlow<Boolean> = _atmosPassthrough
    fun atmosPassthrough(): Boolean = _atmosPassthrough.value
    fun setAtmosPassthrough(on: Boolean) { prefs.edit { putBoolean("atmos_passthrough", on) }; _atmosPassthrough.value = on }

    /** Quality value sent to the proxy, or null when all off. */
    fun requestedQuality(): String? = when {
        _atmos.value -> "atmos"
        _hiRes.value -> "hi-res"
        _lossless.value -> "alac"
        else -> null
    }
}
