package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-app language override, independent of the TV's system language — the single biggest thing
 * that makes contributing a translation practical: a translator can preview their strings.xml
 * without hunting through Fire TV / Android TV system settings (often buried, sometimes not even
 * exposed per-app). "" = follow the system language (default, what every user gets today).
 *
 * Adding a language here (after its res/values-<lang>/strings.xml exists, per
 * docs/CONTRIBUTING-i18n.md) is one line in [AVAILABLE]: {code, display name}. The code is the
 * exact folder suffix (values-<code>) so this list and the resource folders never drift apart.
 */
@Singleton
class LanguagePreferences @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("language_prefs", Context.MODE_PRIVATE)

    var override: String
        get() = prefs.getString("language_override", "") ?: ""
        set(v) = prefs.edit { putString("language_override", v) }

    companion object {
        /** code (matches a values-<code>/ folder) to display name. "" = System default. */
        val AVAILABLE: List<Pair<String, String>> = listOf(
            "" to "Automatic (System)",
            "en" to "English",
            "nl" to "Nederlands",
        )
    }
}
