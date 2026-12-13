package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One pinned item. [type] ∈ {"playlist","album","artist","song"}. The title/subtitle/artwork are a
 * snapshot taken at pin time so the Pins shelf can render (and a song can play) even when the item
 * is not in the current library lists; Library resolves live objects first when available.
 */
data class PinItem(
    val type: String,
    val id: String,
    val title: String = "",
    val subtitle: String = "",
    val artworkUrl: String? = null,
)

/**
 * Local-only pins (no server sync — the sync endpoint is unverified, see temp/extras.md S5).
 * Migrates the old playlist-only `pinned_playlists` csv (library_cache prefs) into the typed
 * `pins_v2` JSON list on first read, and keeps the legacy csv in sync for playlist pins.
 */
@Singleton
class PinsPreferences @Inject constructor(
    @ApplicationContext private val context: Context,
    moshi: Moshi,
) {
    private val prefs = context.getSharedPreferences("pin_prefs", Context.MODE_PRIVATE)
    private val adapter = moshi.adapter<List<PinItem>>(
        Types.newParameterizedType(List::class.java, PinItem::class.java))

    private val _pins = MutableStateFlow(load())
    val pins: StateFlow<List<PinItem>> = _pins

    private fun load(): List<PinItem> {
        if (prefs.contains("pins_v2")) {
            return runCatching { adapter.fromJson(prefs.getString("pins_v2", "[]") ?: "[]") }
                .getOrNull() ?: emptyList()
        }
        // One-time migration from the legacy playlist-only csv.
        val legacy = context.getSharedPreferences("library_cache", Context.MODE_PRIVATE)
            .getString("pinned_playlists", "") ?: ""
        val migrated = legacy.split(",").filter { it.isNotBlank() }
            .map { PinItem(type = "playlist", id = it) }
        persist(migrated)
        return migrated
    }

    /** Write prefs only — safe to call during init, before [_pins] exists. */
    private fun persist(items: List<PinItem>) {
        prefs.edit { putString("pins_v2", adapter.toJson(items)) }
        // Keep the legacy csv truthful for playlist pins (older LibraryViewModel read it).
        context.getSharedPreferences("library_cache", Context.MODE_PRIVATE).edit {
            putString("pinned_playlists",
                items.filter { it.type == "playlist" }.joinToString(",") { it.id })
        }
    }

    private fun save(items: List<PinItem>) {
        persist(items)
        _pins.value = items
    }

    fun isPinned(type: String, id: String): Boolean = _pins.value.any { it.type == type && it.id == id }

    /** Pin if absent (with the given snapshot), unpin if present. */
    fun toggle(item: PinItem) {
        val cur = _pins.value.toMutableList()
        val idx = cur.indexOfFirst { it.type == item.type && it.id == item.id }
        if (idx >= 0) cur.removeAt(idx) else cur.add(item)
        save(cur)
    }

    fun remove(type: String, id: String) {
        save(_pins.value.filterNot { it.type == type && it.id == id })
    }

    fun idsOfType(type: String): Set<String> =
        _pins.value.filter { it.type == type }.map { it.id }.toSet()
}
