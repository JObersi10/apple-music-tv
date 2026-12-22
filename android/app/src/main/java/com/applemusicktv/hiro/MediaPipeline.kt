package com.applemusicktv.hiro

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import java.io.File
import java.net.URI

/** Sequential HLS segment download + CBCS decrypt to file — port of media_pipeline.download_and_decrypt_segments (acquire scope). */
object MediaPipeline {
    data class KeyMaterial(val key: ByteArray, val iv: ByteArray, val keyUri: String, val ckcBytes: ByteArray = ByteArray(0))

    private val RETRYABLE_STATUSES = setOf(408, 429, 500, 502, 503, 504)

    fun joinMediaUrl(baseUrl: String, uri: String): String {
        if (uri.startsWith("http://") || uri.startsWith("https://")) return uri
        return try {
            URI(baseUrl).resolve(uri).toString()
        } catch (e: Exception) {
            if (baseUrl.endsWith("/")) baseUrl + uri.trimStart('/') else "$baseUrl/$uri"
        }
    }

    // No longer private: LiveAcquire prefetches segment 0's raw bytes with this while the CKC
    // key exchange is in flight (see acquireToFile), instead of only fetching it afterward.
    fun fetchRange(
        http: HiroHttp,
        url: String,
        headers: Map<String, String>?,
        byteRange: Pair<Int, Int>?,
        label: String,
        retries: Int = 2,
    ): ByteArray {
        var lastError: Exception? = null
        var attempt = 0
        while (attempt <= retries) {
            try {
                val reqHeaders = LinkedHashMap(headers ?: emptyMap())
                if (byteRange != null) {
                    reqHeaders["Range"] = "bytes=${byteRange.first}-${byteRange.first + byteRange.second - 1}"
                }
                val response = http.execute(url, ByteArray(0), reqHeaders, "GET")
                if (response.status == 200 || response.status == 206) return response.body
                if (response.status !in RETRYABLE_STATUSES || attempt == retries) {
                    throw MediaError("$label HTTP ${response.status}", mapOf("status" to response.status))
                }
            } catch (e: MediaError) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt == retries) throw MediaError("$label failed: ${e.message}")
            }
            attempt++
            Thread.sleep((500L shl attempt.coerceAtMost(4)))
        }
        throw MediaError("$label failed: ${lastError?.message}")
    }

    fun requireTencEntries(init: ByteArray): Map<Int, Mp4.Tenc> {
        val entries = Mp4.parseTencEntries(init)
        if (entries.isEmpty()) throw MediaError("no tenc box under stsd")
        if (entries.values.none { it.isProtected }) {
            throw MediaError("init segment does not declare protected samples")
        }
        return entries
    }

    fun downloadAndDecryptSegments(
        http: HiroHttp,
        media: M3u8.MediaPlaylist,
        key: ByteArray,
        iv: ByteArray,
        baseUrl: String,
        outPath: File,
        headers: Map<String, String>? = null,
        keysByUri: Map<String, KeyMaterial>? = null,
        overwrite: Boolean = true,
        /** Segment index -> already-downloaded raw (still-encrypted) bytes, fetched ahead of
         *  time while the CKC key exchange was in flight (see LiveAcquire.acquireToFile). A
         *  miss just falls back to the normal fetch below — purely a head start, never
         *  required. */
        prefetched: Map<Int, ByteArray> = emptyMap(),
        log: (String) -> Unit = {},
        /** Checked before starting each window — a stale acquire (song skipped past) bails out
         *  here instead of running every remaining window to completion regardless, which is
         *  what `Deferred.cancel()` alone did: it stopped the CALLER from using the result, but
         *  this `runBlocking` loop has no link to that Job and kept fetching/decrypting anyway. */
        isCancelled: () -> Boolean = { false },
    ): File {
        if (!overwrite && outPath.exists()) {
            throw MediaError(
                "output file already exists; refusing to overwrite " +
                    "(remove the existing file, choose another output path, or pass overwrite=True)",
                mapOf("path" to outPath.absolutePath))
        }
        val initBytes = if (media.mapUri.isNotEmpty()) {
            val mapRange = if (media.mapRange.isNotEmpty()) M3u8.parseRange(media.mapRange) else null
            fetchRange(http, joinMediaUrl(baseUrl, media.mapUri), headers, mapRange, "init segment")
        } else ByteArray(0)
        val parts = media.parts.ifEmpty { media.segments.map { M3u8.MediaPart(uri = it) } }
        val tencs = requireTencEntries(initBytes)
        log("init segment ${initBytes.size}B, ${parts.size} segment(s) to download+decrypt")
        outPath.parentFile?.mkdirs()
        val partFile = File(outPath.parentFile, outPath.name + ".part")
        val initOut = Mp4.stripProtection(initBytes)
        val initDelta = initOut.size - initBytes.size
        try {
            partFile.outputStream().buffered().use { out ->
                out.write(initOut)
                // Parallel download+decrypt in bounded windows (segments are independent;
                // the sequential loop took 20–60s on Fire TV). Writes stay in file order,
                // memory stays bounded by the window size.
                val windowSize = 8
                var windowStart = 0
                while (windowStart < parts.size) {
                    if (isCancelled()) {
                        log("download aborted at segment $windowStart/${parts.size} (superseded)")
                        throw MediaError("acquire cancelled (superseded by newer skip)", mapOf("at" to "$windowStart/${parts.size}"))
                    }
                    val window = parts.subList(windowStart, minOf(windowStart + windowSize, parts.size))
                    val plains = runBlocking {
                        val sema = Semaphore(4)
                        window.mapIndexed { off, part ->
                            val index = windowStart + off
                            async(Dispatchers.IO) {
                                sema.acquire()
                                try {
                                    val segment = prefetched[index] ?: run {
                                        val byteRange = if (part.ranged) part.offset to part.length else null
                                        fetchRange(http, joinMediaUrl(baseUrl, part.uri), headers, byteRange, "segment $index")
                                    }
                                    val entry = part.key?.uri?.let { keysByUri?.get(it) }
                                    val segKey = entry?.key ?: key
                                    val segIv = entry?.iv ?: iv
                                    var plain = Mp4.decryptSegment(segment, segKey, tencs, segIv)
                                    if (initDelta != 0) plain = Mp4.shiftSegmentBaseOffsets(plain, initDelta)
                                    plain
                                } finally {
                                    sema.release()
                                }
                            }
                        }.map { it.await() }
                    }
                    plains.forEachIndexed { off, plain ->
                        out.write(plain)
                        val index = windowStart + off
                        if ((index + 1) % 32 == 0 || index + 1 == parts.size) {
                            log("segment ${index + 1}/${parts.size}")
                        }
                    }
                    windowStart += window.size
                }
                out.flush()
            }
            log("download+decrypt done: ${partFile.length()}B → ${outPath.name}")
            if (!partFile.renameTo(outPath)) {
                partFile.copyTo(outPath, overwrite = true)
                partFile.delete()
            }
        } catch (e: Exception) {
            partFile.delete()
            throw e
        }
        return outPath
    }
}
