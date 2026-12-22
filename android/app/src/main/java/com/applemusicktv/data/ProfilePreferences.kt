package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** One server-side account profile as mirrored on this device. */
data class ProfileMirror(
    val id: String,
    val label: String,
    val type: String, // "mut" | "device"
    val email: String? = null,
    val storefront: String? = null,
    val hasMut: Boolean = false,
    /** Native only: the on-device session 401'd (classify_session_failure in the Hiro reference
     *  treats any 401/403 as an expired session) and needs a fresh sign-in from the phone page.
     *  Cleared on a successful native login, not on acquire success (acquire isn't attempted at
     *  all once this is set — see PlayerViewModel.acquireNativeLosslessDeferred's cooldown — so a
     *  "clear on success" rule alone would never actually clear it again). */
    val expired: Boolean = false,
)

/**
 * Local mirror of the server's profile list (server is source of
 * truth). The local MUT in MutPreferences stays the fallback
 * token for direct catalog calls when a device profile is
 * active; the server resolves catalog MUT the same way.
 */
@Singleton
class ProfilePreferences @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("profile_prefs", Context.MODE_PRIVATE)

    private val _profiles = MutableStateFlow<List<ProfileMirror>>(loadProfiles())
    val profiles: StateFlow<List<ProfileMirror>> = _profiles

    private val _activeId = MutableStateFlow(prefs.getString("active_id", null))
    val activeId: StateFlow<String?> = _activeId

    fun active(): ProfileMirror? = _profiles.value.firstOrNull { it.id == _activeId.value }
        ?: _profiles.value.firstOrNull()
    fun activeIdValue(): String? = _activeId.value
    fun activeType(): String? = active()?.type
    fun isDeviceActive(): Boolean = active()?.type == "device"

    /**
     * The on-device native (Kotlin Hiro) account as a local profile entry. It lives only
     * on this TV — the PC proxy's profile list knows nothing about it — so refreshes merge
     * it back in after every server sync (see MusicRepository.refreshProfiles).
     */
    fun upsertNativeProfile(email: String?, storefront: String?, activate: Boolean) {
        val cleanEmail = email?.takeIf { it.isNotBlank() }
        // A server device profile for the same account already represents this login —
        // don't add a second row; just activate the existing one when asked.
        val sameAccount = cleanEmail?.let { em ->
            _profiles.value.firstOrNull {
                it.type == "device" && it.id != NATIVE_ID && it.email.equals(em, ignoreCase = true)
            }
        }
        if (sameAccount != null) {
            // The PC proxy also carries this account as a (server-side) device profile.
            // Keep the LOCAL synthetic row (it activates offline and carries the native
            // session's storefront) but name it by email; the switcher hides the server
            // duplicate while this row exists. Never delete both representations.
            val updated = ProfileMirror(
                id = NATIVE_ID, label = cleanEmail ?: "Native device", type = "device",
                email = cleanEmail, storefront = storefront, hasMut = false,
            )
            val list = _profiles.value.filter { it.id != NATIVE_ID } + updated
            val cur = _activeId.value
            val newActive = when {
                activate -> NATIVE_ID
                cur == null -> NATIVE_ID
                else -> cur
            }
            store(list, newActive)
            return
        }
        val profile = ProfileMirror(
            id = NATIVE_ID,
            label = cleanEmail ?: "Native device",
            type = "device",
            email = cleanEmail,
            storefront = storefront,
            hasMut = false,
        )
        val list = _profiles.value.filter { it.id != NATIVE_ID } + profile
        val newActive = when {
            activate -> NATIVE_ID
            _activeId.value == null -> NATIVE_ID
            else -> _activeId.value
        }
        store(list, newActive)
    }

    fun removeNativeProfile() {
        val list = _profiles.value.filter { it.id != NATIVE_ID }
        val newActive = if (_activeId.value == NATIVE_ID) list.firstOrNull()?.id else _activeId.value
        store(list, newActive)
    }

    /** Local-only activation (native profile has no server row to activate). */
    fun setActiveLocal(id: String) {
        _activeId.value = id
        prefs.edit { putString("active_id", id) }
    }

    companion object {
        const val NATIVE_ID = "native-device"
    }

    /** Flip the native row's expired flag (true on a 401, false on a fresh successful login).
     *  No-op if the native row doesn't exist. */
    fun setNativeExpired(expired: Boolean) {
        val list = _profiles.value
        val idx = list.indexOfFirst { it.id == NATIVE_ID }
        if (idx < 0 || list[idx].expired == expired) return
        val updated = list.toMutableList().also { it[idx] = it[idx].copy(expired = expired) }
        store(updated, _activeId.value)
    }

    fun store(list: List<ProfileMirror>, activeId: String?) {
        val arr = JSONArray()
        for (p in list) {
            val o = JSONObject()
            o.put("id", p.id); o.put("label", p.label); o.put("type", p.type)
            if (p.email != null) o.put("email", p.email)
            if (p.storefront != null) o.put("storefront", p.storefront)
            o.put("hasMut", p.hasMut)
            o.put("expired", p.expired)
            arr.put(o)
        }
        prefs.edit {
            putString("profiles_json", arr.toString())
            putString("active_id", activeId)
        }
        _profiles.value = list
        _activeId.value = activeId
    }

    private fun loadProfiles(): List<ProfileMirror> {
        val raw = prefs.getString("profiles_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ProfileMirror(
                    id = o.getString("id"),
                    label = o.optString("label", o.getString("id")),
                    type = o.optString("type", "mut"),
                    email = if (o.has("email") && !o.isNull("email")) o.getString("email") else null,
                    storefront = if (o.has("storefront") && !o.isNull("storefront")) o.getString("storefront") else null,
                    hasMut = o.optBoolean("hasMut", false),
                    expired = o.optBoolean("expired", false),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
