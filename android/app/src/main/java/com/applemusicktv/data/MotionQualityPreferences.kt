package com.applemusicktv.data

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * User cap on motion-artwork resolution (Now Playing / Album / Playlist covers — NOT the artist
 * hero banner, which already picks its own larger size deliberately for a full-bleed backdrop).
 * 540p saves decode cost on a weak box, 1080p is sharper at the cost of more GPU/CPU; 720p is the
 * long-standing default used throughout this file before this toggle existed.
 */
@Singleton
class MotionQualityPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("motion_quality_prefs", Context.MODE_PRIVATE)

    data class Px(val width: Int, val height: Int, val bitrate: Int)

    private val _quality = MutableStateFlow(prefs.getString("quality", "720") ?: "720")
    val quality: StateFlow<String> = _quality
    fun getQuality(): String = _quality.value
    fun setQuality(q: String) { prefs.edit { putString("quality", q) }; _quality.value = q }

    fun px(): Px = LADDER[getQuality()] ?: LADDER.getValue("720")

    companion object {
        val OPTIONS = listOf("540", "720", "1080")
        private val LADDER = mapOf(
            "540"  to Px(540, 540, 1_200_000),
            "720"  to Px(720, 720, 2_500_000),
            "1080" to Px(1080, 1080, 6_000_000),
        )
        /** Plain-Context read for composables that have no Hilt injection point of their own
         *  (AlbumDetail/PlaylistDetail) — same SharedPreferences file+key as the injected
         *  instance above, so a change from Settings applies on their very next recomposition. */
        fun pxFor(context: Context): Px {
            val q = context.getSharedPreferences("motion_quality_prefs", Context.MODE_PRIVATE)
                .getString("quality", "720") ?: "720"
            return LADDER[q] ?: LADDER.getValue("720")
        }
    }
}
