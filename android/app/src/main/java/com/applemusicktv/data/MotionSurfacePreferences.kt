package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Motion-artwork renderer tier (docs/motion-surfacecontrol-plan.md): ON uses the
 * SurfaceControl child-layer path on API 29+; OFF (default) forces the proven
 * plain-SurfaceView path on any device.
 *
 * Default flipped OFF 2026-12-13 after device repro: on cold NP entry the Tier-A
 * child layer never gets a queued buffer (SF dump: slot=-1, geomBufferSize unset,
 * opaque black layer over the cover) — frames decode, firstFrame fires, picture
 * absent, every cold entry. Tier B cold entry verified clean the same night.
 * Tier A stays behind this toggle for a future producer-connect fix; do not
 * re-default ON without a cold-entry screencap pass on device.
 */
@Singleton
class MotionSurfacePreferences @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("motion_prefs", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean("motion_modern_surface", false))
    /** Emits on every change so the toggle applies live, no restart. */
    val enabled: StateFlow<Boolean> = _enabled

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean("motion_modern_surface", on) }
        _enabled.value = on
    }
}
