package com.applemusicktv.util

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * In-app menu language controller.
 *
 * Modes:
 * - [MODE_AUTO]: Simplified Chinese when the Apple Music storefront is `cn`, English otherwise.
 * - [MODE_ZH]: Always Simplified Chinese.
 * - [MODE_EN]: Always English.
 *
 * Backed by Compose snapshot state so toggling in Settings → System recomposes every screen
 * immediately without restarting the app.
 */
object AppLang {
    const val MODE_AUTO = "auto"
    const val MODE_ZH = "zh"
    const val MODE_EN = "en"

    private const val PREFS_NAME = "app_lang_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_STOREFRONT = "last_storefront"

    private var prefs: SharedPreferences? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var _mode by mutableStateOf(MODE_AUTO)
    val mode: String get() = _mode

    private var _storefront by mutableStateOf("")
    val storefront: String get() = _storefront

    val isZh: Boolean
        get() = when (_mode) {
            MODE_ZH -> true
            MODE_EN -> false
            else -> _storefront.equals("cn", ignoreCase = true)
        }

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        val savedMode = p.getString(KEY_MODE, MODE_AUTO) ?: MODE_AUTO
        val savedSf = p.getString(KEY_STOREFRONT, "") ?: ""
        _mode = savedMode
        _storefront = savedSf
    }

    fun setMode(newMode: String) {
        val valid = when (newMode) {
            MODE_ZH, MODE_EN -> newMode
            else -> MODE_AUTO
        }
        prefs?.edit()?.putString(KEY_MODE, valid)?.apply()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _mode = valid
        } else {
            mainHandler.post { _mode = valid }
        }
    }

    fun updateStorefront(sf: String) {
        val normalized = sf.trim().lowercase()
        if (normalized.isEmpty()) return
        prefs?.edit()?.putString(KEY_STOREFRONT, normalized)?.apply()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _storefront = normalized
        } else {
            mainHandler.post { _storefront = normalized }
        }
    }
}

/** Reactive bilingual string helper: returns [zh] when Chinese menu mode is active, else [en]. */
fun tr(en: String, zh: String): String = if (AppLang.isZh) zh else en
