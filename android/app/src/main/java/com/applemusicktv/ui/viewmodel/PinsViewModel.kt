package com.applemusicktv.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.applemusicktv.data.PinItem
import com.applemusicktv.data.PinsPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * Thin facade over [PinsPreferences] for composables that have no LibraryViewModel in scope
 * (the shared long-press [com.applemusicktv.ui.components.CardContextMenu]). Backed by the same
 * singleton store the Library shelf reads, so pins made anywhere show up everywhere.
 */
@HiltViewModel
class PinsViewModel @Inject constructor(
    private val pinsPrefs: PinsPreferences,
) : ViewModel() {
    val pins: StateFlow<List<PinItem>> = pinsPrefs.pins
    fun isPinned(type: String, id: String): Boolean = pinsPrefs.isPinned(type, id)
    fun togglePin(item: PinItem) = pinsPrefs.toggle(item)
}
