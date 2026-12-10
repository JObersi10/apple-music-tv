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
enum class GuestLevel(val label: String, val hint: String) {
    OFF("Off", "Guests can't connect at all — every guest route returns 403."),
    ADD("Add only", "Guests can search and add songs / play-next. No reordering, no transport."),
    REORDER("+ Reorder", "Guests can also reorder the guest queue (↑ / ↓)."),
    TRANSPORT("+ Transport", "Guests can also play / pause from their phone.");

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

    fun level(): GuestLevel = _level.value
    fun token(): String = _token.value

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
