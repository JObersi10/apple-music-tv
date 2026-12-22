package com.applemusicktv.hiro

import java.io.File
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

/** Minimal native acquire: dispatch -> variant -> CKC -> segment decrypt. Port of live.py/runtime.py run flow (auth+lossless scope). */
object LiveAcquire {
    const val FPS_URL = Subplayback.PLAY_HOST + "/WebObjects/MZPlay.woa/music/fps"
    const val FPS_CERT_URL = "https://s.mzstatic.com/skdtool_2021_certbundle.bin"

    class FpsError(message: String, detail: Map<String, Any?> = emptyMap()) :
        HiroError(message, detail) {
        override val stage: String = "fps"
    }

    fun selectVariant(
        http: HiroHttp,
        masterUrl: String,
        quality: String,
        headers: Map<String, String>? = null,
        alacMax: Int = 192000,
    ): Pair<M3u8.Variant, String> {
        val validated = M3u8.validateQuality(quality)
        val response = http.execute(masterUrl, ByteArray(0), headers ?: emptyMap(), "GET")
        if (response.status != 200) throw PlaylistError("master playlist HTTP ${response.status}")
        val master = M3u8.parseMaster(String(response.body, Charsets.UTF_8))
        val variant = master.byQuality(validated, alacMax)
            ?: throw PlaylistError("no variant matches the requested quality", mapOf("quality" to validated))
        return variant to MediaPipeline.joinMediaUrl(masterUrl, variant.uri)
    }

    /** Human-readable rendition list for the dispatched master playlist (Get Info). */
    fun listVariantLabels(
        http: HiroHttp,
        storeClient: StoreClient,
        session: StoreSession,
        profile: DeviceProfile,
        adamId: String,
        headers: Map<String, String>? = null,
    ): List<String> {
        val document = Subplayback.dispatchDocument(storeClient, session, profile, adamId)
        val masterUrl = Subplayback.dispatchPlaylistUrl(document)
        if (masterUrl.isEmpty()) return emptyList()
        val response = http.execute(masterUrl, ByteArray(0), headers ?: emptyMap(), "GET")
        if (response.status != 200) return emptyList()
        val master = M3u8.parseMaster(String(response.body, Charsets.UTF_8))
        val out = linkedSetOf<String>()
        for (v in master.variants) {
            val kbps = if (v.bandwidth > 0) "${v.bandwidth / 1000} kbps" else ""
            val label = when {
                v.isAtmos -> "Dolby Atmos · E-AC-3 JOC" + if (kbps.isNotEmpty()) " · $kbps" else ""
                v.isHiRes -> "Hi-Res Lossless · ALAC ${v.sampleRate} Hz/${v.bitDepth}-bit" + if (kbps.isNotEmpty()) " · $kbps" else ""
                v.isAlac -> "Lossless · ALAC ${v.sampleRate} Hz/${v.bitDepth}-bit" + if (kbps.isNotEmpty()) " · $kbps" else ""
                v.isAc3 -> "Dolby Digital+ · E-AC-3" + if (kbps.isNotEmpty()) " · $kbps" else ""
                v.isAac -> "AAC" + if (kbps.isNotEmpty()) " · $kbps" else ""
                else -> continue
            }
            out.add(label)
        }
        return out.toList()
    }

    fun fetchMediaPlaylist(
        http: HiroHttp,
        variantUrl: String,
        headers: Map<String, String>? = null,
    ): M3u8.MediaPlaylist {
        val response = http.execute(variantUrl, ByteArray(0), headers ?: emptyMap(), "GET")
        if (response.status != 200) throw PlaylistError("media playlist HTTP ${response.status}")
        return M3u8.parseMedia(String(response.body, Charsets.UTF_8))
    }

    fun fetchFpsCertificate(http: HiroHttp, headers: Map<String, String>? = null): ByteArray {
        val response = http.execute(FPS_CERT_URL, ByteArray(0), headers ?: emptyMap(), "GET")
        if (response.status != 200) throw FpsError("fps certificate HTTP ${response.status}")
        if (response.body.isEmpty()) throw FpsError("fps certificate response was empty")
        return response.body
    }

    fun requestCkc(
        storeClient: StoreClient,
        session: StoreSession,
        keyUri: String,
        adamId: String,
        certDer: ByteArray,
        guid: String,
        ckc: ByteArray? = null,
    ): MediaPipeline.KeyMaterial {
        val artifact = Generator.generate(
            Generator.SpcRequest(certDer = certDer, keyUri = keyUri, adamId = adamId.toLong()))
        val blob: ByteArray = if (ckc != null) {
            ckc
        } else {
            val payload = LinkedHashMap<String, Any?>()
            payload["guid"] = guid
            payload["offline"] = "true"
            payload["adamId"] = adamId
            payload["spc"] = Base64.getEncoder().encodeToString(artifact.data)
            payload["keyUri"] = keyUri
            val body = jsonEncode(payload).toByteArray(Charsets.UTF_8)
            val response = storeClient.request(
                session, FPS_URL, body, "POST", mapOf("Content-Type" to "application/json"))
            if (response.status != 200) throw FpsError("fps HTTP ${response.status}")
            val reply = JsonLite.parse(String(response.body, Charsets.UTF_8)) as? Map<*, *>
                ?: throw FpsError("fps reply was not a JSON document")
            val status = (reply["status"] as? Number)?.toInt()
            if (status != null && status != 0) {
                throw FpsError("fps rejected the SPC",
                    mapOf<String, Any?>("status" to status, "code" to reply["errorCode"]))
            }
            val encoded = reply["ckc"] as? String
                ?: throw FpsError("fps reply carried no CKC", mapOf<String, Any?>("keys" to reply.keys.map { it.toString() }.sorted()))
            Base64.getDecoder().decode(encoded)
        }
        val message = Ckc.parseCkc(blob)
        val key = Ckc.unwrapCkc(message, artifact.r1, artifact.antiReplaySeed, artifact.sk)
        return MediaPipeline.KeyMaterial(key = key.key, iv = key.iv, keyUri = keyUri, ckcBytes = blob)
    }

    private fun jsonEncode(value: Any?): String {
        fun esc(s: String): String {
            val out = StringBuilder("\"")
            for (c in s) {
                when (c) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    '\b' -> out.append("\\b")
                    '' -> out.append("\\f")
                    else -> if (c.code < 0x20) out.append(String.format("\\u%04x", c.code)) else out.append(c)
                }
            }
            return out.append("\"").toString()
        }
        val sb = StringBuilder()
        fun write(v: Any?) {
            when (v) {
                null -> sb.append("null")
                is String -> sb.append(esc(v))
                is Number, is Boolean -> sb.append(v.toString())
                is Map<*, *> -> {
                    sb.append("{")
                    var first = true
                    for ((k, value) in v) {
                        if (!first) sb.append(",")
                        first = false
                        sb.append(esc(k.toString())).append(":")
                        write(value)
                    }
                    sb.append("}")
                }
                is List<*> -> {
                    sb.append("[")
                    var first = true
                    for (item in v) {
                        if (!first) sb.append(",")
                        first = false
                        write(item)
                    }
                    sb.append("]")
                }
                else -> sb.append(esc(v.toString()))
            }
        }
        write(value)
        return sb.toString()
    }

    data class AcquireResult(
        val output: File,
        val variantUri: String,
        val quality: String,
        val keyUri: String,
        val keyUris: List<String>,
        val bytes: Long,
        val inlineCkc: Boolean,
    )

    fun acquireToFile(
        http: HiroHttp,
        storeClient: StoreClient,
        session: StoreSession,
        profile: DeviceProfile,
        adamId: String,
        quality: String,
        outFile: File,
        headers: Map<String, String>? = null,
        certificateDer: ByteArray? = null,
        overwrite: Boolean = true,
        allowAlac: Boolean = true,
        log: (String) -> Unit = {},
        /** Checked between the major phases below AND inside the segment-download loop — a
         *  cancelled `Deferred` on the CALLING side otherwise has no effect here: this whole
         *  function runs inside its own `runBlocking`, a root scope with no link to that Job. */
        isCancelled: () -> Boolean = { false },
    ): AcquireResult = runBlocking {
        // The FairPlay certificate depends on nothing below — a static, unrelated download —
        // so start it now and overlap it with dispatch + variant selection + media playlist
        // fetch, instead of paying for it afterward, sequentially, right before CKC key exchange.
        val certDeferred = certificateDer?.let { CompletableDeferred(it) }
            ?: async(Dispatchers.IO) { fetchFpsCertificate(http, headers) }

        log("dispatch adam=$adamId q=$quality")
        val document = Subplayback.dispatchDocument(storeClient, session, profile, adamId)
        val masterUrl = Subplayback.dispatchPlaylistUrl(document)
        if (masterUrl.isEmpty()) {
            log("dispatch reply shape: ${Subplayback.describeDispatch(document)}")
            throw PlaylistError("subPlaybackDispatch returned no playlist URL")
        }
        val dispCkc = Subplayback.dispatchCkc(document)
        // Quality is a preference, not a requirement: a track with no Atmos rendition must
        // degrade to hi-res/ALAC instead of failing to AAC (toggle subtext promises this).
        // Codec-level ALAC gate: on devices with no ALAC decoder (Fire TV), an ALAC variant
        // counts as "no variant" so the chain degrades gracefully — FLAC variants still pass.
        fun selectGuarded(q: String): Pair<M3u8.Variant, String> {
            val r = selectVariant(http, masterUrl, q, headers)
            if (r.first.isAlac && !allowAlac) {
                throw PlaylistError("no variant matches the requested quality", mapOf("quality" to q))
            }
            return r
        }
        val (variant, variantUrl) = try {
            selectGuarded(quality)
        } catch (e: PlaylistError) {
            if (e.message?.contains("no variant matches") != true) throw e
            val fallbacks = when (M3u8.validateQuality(quality)) {
                // Devices without an ALAC decoder (Fire TV MTK) must not walk atmos→alac:
                // the file would download, then end instantly in the player. AAC instead.
                "atmos" -> if (allowAlac) listOf("hi-res", "alac") else emptyList()
                "hi-res" -> if (allowAlac) listOf("alac") else emptyList()
                else -> emptyList()
            }
            var found: Pair<M3u8.Variant, String>? = null
            var lastErr: PlaylistError = e
            for (q in fallbacks) {
                try {
                    found = selectGuarded(q)
                    log("variant fallback $quality -> $q (no $quality rendition on this track)")
                    break
                } catch (e2: PlaylistError) {
                    lastErr = e2
                }
            }
            found ?: throw lastErr
        }
        // Log the variant's ACTUAL tier, not the requested one — selectVariant can silently land
        // on an ALAC/hi-res rendition for an "atmos" request with no explicit fallback branch
        // taken (no PlaylistError thrown), so every downstream log line kept saying "q=atmos" for
        // a track that was never Atmos at all (e.g. Machine Love → real EAC3-JOC fields absent,
        // genuinely ALAC 44100/stereo, but logged/cached/shown as "atmos").
        val actualTier = when {
            variant.isAtmos -> "atmos"
            variant.isHiRes -> "hi-res"
            variant.isAlac -> "alac"
            else -> M3u8.validateQuality(quality)
        }
        log("variant selected uri=${variant.uri} q=$actualTier")
        if (isCancelled()) throw MediaError("acquire cancelled (superseded by newer skip)", mapOf("at" to "variant-selected"))
        val media = fetchMediaPlaylist(http, variantUrl, headers)
        val uniqueUris = mutableListOf<String>()
        for (part in media.parts) {
            val uri = part.key?.uri ?: ""
            if (uri.isNotEmpty() && uri !in uniqueUris) uniqueUris.add(uri)
        }
        if (uniqueUris.isEmpty() && !media.key?.uri.isNullOrEmpty()) uniqueUris.add(media.key!!.uri)
        if (uniqueUris.isEmpty()) throw ConfigError("media playlist has no key URI")

        // Segment 0's raw bytes need no key, only the media playlist we just fetched —
        // prefetch it now so it's already in hand once the CKC key exchange below returns,
        // instead of paying that download afterward on the critical path to first audio.
        val firstPart = (media.parts.ifEmpty { media.segments.map { M3u8.MediaPart(uri = it) } }).firstOrNull()
        val seg0Deferred = firstPart?.let { part ->
            async(Dispatchers.IO) {
                runCatching {
                    val byteRange = if (part.ranged) part.offset to part.length else null
                    MediaPipeline.fetchRange(http, MediaPipeline.joinMediaUrl(variantUrl, part.uri), headers, byteRange, "segment 0 (prefetch)")
                }.getOrNull()
            }
        }

        val certificate = certDeferred.await()
        val effectiveGuid = profile.guid.ifEmpty { session.guid }.ifEmpty { profile.storeId }
        val keysByUri = LinkedHashMap<String, MediaPipeline.KeyMaterial>()
        for (uri in uniqueUris) {
            keysByUri[uri] = requestCkc(
                storeClient, session, uri, adamId, certificate, effectiveGuid,
                ckc = if (dispCkc != null && uniqueUris.size == 1) dispCkc else null)
        }
        val primary = keysByUri.getValue(uniqueUris.last())
        log("keys: ${uniqueUris.size} key uri(s), segments=${media.parts.size.coerceAtLeast(media.segments.size)}")
        val seg0Bytes = seg0Deferred?.await()
        val prefetched = if (seg0Bytes != null) mapOf(0 to seg0Bytes) else emptyMap()
        if (seg0Bytes != null) log("segment 0 prefetched during key exchange (${seg0Bytes.size}B)")
        MediaPipeline.downloadAndDecryptSegments(
            http, media, primary.key, primary.iv, variantUrl, outFile,
            headers = headers, keysByUri = keysByUri, overwrite = overwrite, prefetched = prefetched, log = log,
            isCancelled = isCancelled)
        return@runBlocking AcquireResult(
            // actualTier (from the variant that was really fetched), not the requested quality —
            // same "Machine Love logged as atmos" bug as the variant-selected log line above.
            output = outFile, variantUri = variant.uri, quality = actualTier,
            keyUri = primary.keyUri, keyUris = uniqueUris,
            bytes = outFile.length(), inlineCkc = dispCkc != null && uniqueUris.size == 1)
    }
}
