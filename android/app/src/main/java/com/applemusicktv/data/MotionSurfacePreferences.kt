package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Motion-artwork renderer tier (docs/motion-surfacecontrol-plan.md): ON (default) uses the
 * SurfaceControl child-layer path on API 29+; OFF forces the proven plain-SurfaceView path
 * on any device. Doubles as the kill-switch if the modern path misbehaves on some box.
 */
@Singleton
class MotionSurfacePreferences @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("motion_prefs", Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean("motion_modern_surface", true))
    /** Emits on every change so the toggle applies live, no restart. */
    val enabled: StateFlow<Boolean> = _enabled

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean("motion_modern_surface", on) }
        _enabled.value = on
    }
}
