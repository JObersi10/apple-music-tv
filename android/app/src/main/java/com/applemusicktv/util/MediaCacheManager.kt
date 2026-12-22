package com.applemusicktv.util

import android.content.Context
import java.io.File

/**
 * Bounds the app's on-device downloaded-media scratch — the standalone in-app decrypt output
 * (`clear_*.mp4` / `standalone_*.m3u8` / `*.tmp`), the music-video cache, and the native
 * lossless/Atmos files in the `lossless2/` (and legacy `lossless/`) subdirectories — which
 * Coil's image-cache cap does NOT govern and which otherwise grew unbounded (observed >300 MB
 * on device). The subdirectory files were added after this manager was written and initially
 * evaded the cap entirely; they are included now.
 *
 * Only media-scratch files are touched: top-level files in `cacheDir`, plus files inside the
 * `lossless/` and `lossless2/` subdirectories. Coil's `cacheDir/image_cache/` and the updater's
 * `cacheDir/updates/` subdirectories are left alone.
 * Coil's artwork cache is capped separately in [com.applemusicktv.AppleMusicApp].
 */
object MediaCacheManager {

    private val MEDIA_SUBDIRS = listOf("lossless", "lossless2")

    private fun mediaFiles(context: Context): List<File> {
        val top = context.cacheDir.listFiles()?.filter { it.isFile }.orEmpty()
        val nested = MEDIA_SUBDIRS.flatMap { sub ->
            java.io.File(context.cacheDir, sub).listFiles()?.filter { it.isFile }.orEmpty()
        }
        return top + nested
    }

    /** Total bytes of the app's media scratch right now. */
    fun currentBytes(context: Context): Long = mediaFiles(context).sumOf { it.length() }

    /**
     * LRU-evicts (oldest `lastModified` first) down to [capBytes]. Never deletes the single newest
     * file — that is the one most likely being played or just written — so `capBytes == 0` collapses
     * the cache to just the active file rather than breaking playback.
     */
    fun trim(context: Context, capBytes: Long) {
        val files = mediaFiles(context).sortedBy { it.lastModified() }   // oldest first
        if (files.size <= 1) return
        val newest = files.last()
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= capBytes) break
            if (f === newest) continue
            val len = f.length()
            if (f.delete()) total -= len
        }
    }
}
