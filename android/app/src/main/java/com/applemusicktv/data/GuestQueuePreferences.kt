package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/** What a guest phone may do, set on the TV. Ordered — each level includes everything below it. */
enum class GuestLevel(private val enLabel: String, private val zhLabel: String, private val enHint: String, private val zhHint: String) {
    OFF("Off", "关闭", "Guests can't connect at all — every guest route returns 403.", "禁止访客连接，所有访客请求将被拒绝。"),
    ADD("Add only", "仅点歌", "Guests can search and add songs / play-next. No reordering, no transport.", "允许访客搜索并添加歌曲或下一首播放，不可排序或控制播放。"),
    REORDER("+ Reorder", "+ 调整顺序", "Guests can also reorder the guest queue (↑ / ↓).", "同时允许访客调整待播清单中的歌曲顺序。"),
    TRANSPORT("+ Transport", "+ 播放控制", "Guests can also play / pause from their phone.", "同时允许访客在手机端控制播放与暂停。");

    val label: String get() = com.applemusicktv.util.tr(enLabel, zhLabel)
    val hint: String get() = com.applemusicktv.util.tr(enHint, zhHint)

    val canAdd: Boolean get() = ordinal >= ADD.ordinal
    val canReorder: Boolean get() = ordinal >= REORDER.ordinal
    val canTransport: Boolean get() = ordinal >= TRANSPORT.ordinal
}

/**
 * Guest Queue (S6) permission level + rotating access token. Default OFF — guests are blocked
 * until the TV user turns it on. The token rotates every time the QR is displayed
 * ([rotateToken]); a stale token is rejected server-side in InAppWebServer.
 */
@Singleton
class GuestQueuePreferences @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("guest_queue_prefs", Context.MODE_PRIVATE)

    private val _level = MutableStateFlow(
        GuestLevel.entries.getOrElse(prefs.getInt("level", GuestLevel.OFF.ordinal)) { GuestLevel.OFF })
    val level: StateFlow<GuestLevel> = _level

    private val _token = MutableStateFlow(prefs.getString("token", "") ?: "")
    val token: StateFlow<String> = _token

    // Master switch (default OFF). When on, the ⋯ menu shows the Guest Queue entry and the
    // on-screen corner QR becomes eligible. When off, the whole feature is hidden.
    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", false))
    val enabled: StateFlow<Boolean> = _enabled

    // Whether the always-on QR renders in the Now Playing top-right corner (only when enabled
    // AND the level isn't OFF). Default ON so an enabled feature is visibly joinable.
    private val _cornerQr = MutableStateFlow(prefs.getBoolean("corner_qr", true))
    val cornerQr: StateFlow<Boolean> = _cornerQr

    fun level(): GuestLevel = _level.value
    fun token(): String = _token.value
    fun enabled(): Boolean = _enabled.value
    fun cornerQr(): Boolean = _cornerQr.value

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean("enabled", on) }
        _enabled.value = on
        if (on && _token.value.isBlank()) rotateToken()
    }

    fun setCornerQr(on: Boolean) {
        prefs.edit { putBoolean("corner_qr", on) }
        _cornerQr.value = on
    }

    /** A stable token for the always-on corner QR — only mints one if none exists (never rotates a live one). */
    fun ensureToken(): String {
        if (_token.value.isBlank()) rotateToken()
        return _token.value
    }

    fun setLevel(level: GuestLevel) {
        prefs.edit { putInt("level", level.ordinal) }
        _level.value = level
    }

    /** Fresh token for a new QR display. Old QR screenshots stop working immediately. */
    fun rotateToken(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        val rnd = SecureRandom()
        val t = (1..8).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
        prefs.edit { putString("token", t) }
        _token.value = t
        return t
    }
}
