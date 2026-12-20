package com.applemusicktv.hiro

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SPC v2 plaintext TLLV stream serializer/parser — port of kotone/tllv.py.
 * 19 semantic tags in client-engine emission order, 16-byte-aligned blocks
 * (u64 tag | u32 total | u32 vlen | value | random pad) interleaved with
 * decoy padding blocks whose layout mimics real captures.
 */
object Tllv {

    fun interface Rng {
        fun randbytes(n: Int): ByteArray
    }

    object SecureRng : Rng {
        private val sr = java.security.SecureRandom()
        override fun randbytes(n: Int): ByteArray = ByteArray(n).also { sr.nextBytes(it) }
    }

    class FixedByteRng(
        private val fillByte: Int = 0xAA,
        queue: List<ByteArray> = emptyList(),
    ) : Rng {
        private val chunks = ArrayDeque(queue)
        override fun randbytes(n: Int): ByteArray {
            if (chunks.isNotEmpty()) {
                val chunk = chunks.removeFirst()
                require(chunk.size == n) { "Queued RNG chunk length ${chunk.size} != requested $n" }
                return chunk
            }
            return ByteArray(n) { fillByte.toByte() }
        }
    }

    // Tags (emission order = SEGMENT1_TAGS + SEGMENT2_TAGS)
    val TAG_SECURITY_LEVEL_REPORT = 0xB18EE16EA50F6C02uL
    val TAG_ANTI_REPLAY_SEED = 0x89C90F12204106B2uL
    val TAG_ASSET_ID = 0x1BF7F53F5D5D5A1FuL
    val TAG_TRANSACTION_ID = 0x47AA7AD3440577DEuL
    val TAG_PROTOCOL_VERSION_USED = 0x5D81BCBCC7F61703uL
    val TAG_PROTOCOL_VERSIONS_SUPPORTED = 0x67B8FB79ECCE1A13uL
    val TAG_EXT_CLIENT_VERSION = 0x90AC153DACFF0416uL
    val TAG_EXT_DEVICE_AUTH_BLOCK = 0x82C2A59E989CD817uL
    val TAG_RETURN_REQUEST = 0x19F9D4E5AB7609CBuL
    val TAG_STREAMING_INDICATOR = 0xABB0256A31843974uL
    val TAG_EXT_BUILD_CAPABILITY = 0xA8F47E43AF7E84E8uL
    val TAG_MEDIA_PLAYBACK_STATE = 0xEB8EFDF2B25AB3A0uL
    val TAG_EXT_SESSION_NONCE = 0xC392EC5891EFA7D0uL
    val TAG_OFFLINE_SYNC = 0x77966DE1DC1083ADuL
    val TAG_CLIENT_CAPABILITIES = 0x9C02AF3253C07FB2uL
    val TAG_DEVICE_INFO = 0xD43FC6ABC596AAE7uL
    val TAG_SESSION_KEY_R1_INTEGRITY = 0xB349D4809E910687uL
    val TAG_SESSION_KEY_R1 = 0x3D1A10B8BFFAC2ECuL
    val TAG_R2 = 0x71B5595AC1521133uL

    val SEGMENT1_TAGS = listOf(
        TAG_SECURITY_LEVEL_REPORT, TAG_ANTI_REPLAY_SEED, TAG_ASSET_ID, TAG_TRANSACTION_ID,
        TAG_PROTOCOL_VERSION_USED, TAG_PROTOCOL_VERSIONS_SUPPORTED, TAG_EXT_CLIENT_VERSION,
        TAG_EXT_DEVICE_AUTH_BLOCK, TAG_RETURN_REQUEST, TAG_STREAMING_INDICATOR,
        TAG_EXT_BUILD_CAPABILITY, TAG_MEDIA_PLAYBACK_STATE, TAG_EXT_SESSION_NONCE,
        TAG_OFFLINE_SYNC, TAG_CLIENT_CAPABILITIES, TAG_DEVICE_INFO,
    )
    val SEGMENT2_TAGS = listOf(TAG_SESSION_KEY_R1_INTEGRITY, TAG_SESSION_KEY_R1, TAG_R2)
    val ALL_SEMANTIC_TAGS = SEGMENT1_TAGS + SEGMENT2_TAGS
    val KNOWN_TAG_SET: Set<ULong> = ALL_SEMANTIC_TAGS.toSet()

    val TAG_NAMES: Map<ULong, String> = mapOf(
        TAG_SECURITY_LEVEL_REPORT to "SecurityLevelReport",
        TAG_ANTI_REPLAY_SEED to "AntiReplaySeed",
        TAG_ASSET_ID to "AssetID",
        TAG_TRANSACTION_ID to "TransactionID",
        TAG_PROTOCOL_VERSION_USED to "ProtocolVersionUsed",
        TAG_PROTOCOL_VERSIONS_SUPPORTED to "ProtocolVersionsSupported",
        TAG_EXT_CLIENT_VERSION to "ExtClientVersion",
        TAG_EXT_DEVICE_AUTH_BLOCK to "ExtDeviceAuthBlock",
        TAG_RETURN_REQUEST to "ReturnRequest",
        TAG_STREAMING_INDICATOR to "StreamingIndicator",
        TAG_EXT_BUILD_CAPABILITY to "ExtBuildCapability",
        TAG_MEDIA_PLAYBACK_STATE to "MediaPlaybackState",
        TAG_EXT_SESSION_NONCE to "ExtSessionNonce",
        TAG_OFFLINE_SYNC to "OfflineSync",
        TAG_CLIENT_CAPABILITIES to "ClientCapabilities",
        TAG_DEVICE_INFO to "DeviceInfo",
        TAG_SESSION_KEY_R1_INTEGRITY to "SessionKeyR1Integrity",
        TAG_SESSION_KEY_R1 to "SessionKeyR1",
        TAG_R2 to "R2",
    )

    fun nameOf(tag: ULong): String = TAG_NAMES[tag] ?: "PaddingDecoy"
    fun isSemantic(tag: ULong): Boolean = tag in KNOWN_TAG_SET

    // Verified constant payloads
    private fun beBytes(size: Int, block: ByteBuffer.() -> Unit): ByteArray {
        val bb = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN)
        bb.block()
        return bb.array()
    }

    val CONST_SECURITY_LEVEL_REPORT: ByteArray = beBytes(20) {
        putInt(1); putInt(0); putLong(0x32F0004966A5C4F8uL.toLong()); putInt(0)
    }
    val CONST_PROTOCOL_VERSION_USED: ByteArray = beBytes(4) { putInt(1) }
    val CONST_PROTOCOL_VERSIONS_SUPPORTED: ByteArray = beBytes(4) { putInt(1) }
    val CONST_EXT_CLIENT_VERSION: ByteArray = beBytes(16) { putLong(1); putLong(10) }
    val CONST_EXT_DEVICE_AUTH_HEADER: ByteArray = beBytes(8) { putInt(2); putInt(0x50) }
    val CONST_RETURN_REQUEST_FIXED_TAGS: ByteArray = beBytes(24) {
        putLong(TAG_ASSET_ID.toLong()); putLong(TAG_TRANSACTION_ID.toLong()); putLong(TAG_EXT_SESSION_NONCE.toLong())
    }
    val CONST_EXT_BUILD_CAPABILITY: ByteArray = beBytes(8) { putLong(0x000000018A447B20uL.toLong()) }
    const val CONST_PLAYBACK_STATE_READY_TO_START: Int = 0xF4DEE5A2.toInt()
    const val CONST_PLAYBACK_STATE_UNREGISTERED: Int = 0x5991BF20.toInt()
    val CONST_OFFLINE_SYNC_VERSION: ByteArray = beBytes(4) { putInt(0) }
    val CONST_CLIENT_CAPABILITIES: ByteArray = beBytes(16) { putLong(0); putLong(0x5F) }
    val CONST_DEVICE_INFO: ByteArray = beBytes(16) { putLong(0x61F568A4799CEF9BuL.toLong()); putLong(1) }

    data class PaddingBlockSpec(val total: Int, val vlen: Int, val tag: ULong? = null)

    sealed interface Gap {
        data class Raw(val len: Int) : Gap
        data class Specs(val specs: MutableList<PaddingBlockSpec>) : Gap
    }

    data class StreamLayout(
        val semanticTotals: Map<ULong, Int> = emptyMap(),
        val gapsBefore: List<Gap> = emptyList(),
        val tailGap: Gap = Gap.Specs(mutableListOf()),
        val returnRequestDecoyCount: Int = 5,
        val includeSegment2: Boolean = true,
        val truncateToBytes: Int? = null,
        val rawGapFillByte: Int? = null,
    )

    fun align16Min(vlen: Int): Int = if (vlen == 0) 16 else (vlen + 15) and -16

    private fun randU32(rng: Rng): Int =
        ByteBuffer.wrap(rng.randbytes(4)).order(ByteOrder.BIG_ENDIAN).int

    private fun randInt(rng: Rng, lo: Int, hi: Int): Int {
        val span = hi - lo + 1
        if (span <= 1) return lo
        return lo + (randU32(rng).toUInt().toULong() % span.toULong()).toInt()
    }

    private fun randDecoyTag(rng: Rng, used: MutableSet<ULong>): ULong {
        for (attempt in 0 until 16) {
            var t = ByteBuffer.wrap(rng.randbytes(8)).order(ByteOrder.BIG_ENDIAN).long.toULong()
            if (attempt > 0) t = t xor (attempt.toULong() * 0x9E3779B97F4A7C15uL)
            if (t !in KNOWN_TAG_SET && t !in used && t != 0uL) {
                used.add(t); return t
            }
        }
        var t = (0x5A5A5A5A5A5A5A5AuL xor used.size.toULong())
        while (t in KNOWN_TAG_SET || t in used || t == 0uL) t += 1uL
        used.add(t)
        return t
    }

    private fun packTllv(tag: ULong, value: ByteArray, total: Int, rng: Rng): ByteArray {
        require(total % 16 == 0) { "TLLV 0x${tag.toString(16).padStart(16, '0')}: total=$total is not a multiple of 16" }
        require(total >= value.size) { "TLLV 0x${tag.toString(16).padStart(16, '0')}: total=$total < vlen=${value.size}" }
        val padLen = total - value.size
        val pad = if (padLen > 0) rng.randbytes(padLen) else ByteArray(0)
        val bb = ByteBuffer.allocate(16 + total).order(ByteOrder.BIG_ENDIAN)
        bb.putLong(tag.toLong()); bb.putInt(total); bb.putInt(value.size)
        bb.put(value); bb.put(pad)
        return bb.array()
    }

    fun packTllvBlock(tag: ULong, value: ByteArray, rng: Rng, minTotal: Int = 0): ByteArray {
        val vlen = value.size
        var baseTotal = if (vlen > 0) ((vlen + 15) / 16) * 16 else 16
        var total = maxOf(baseTotal, minTotal)
        if (total % 16 != 0) total = ((total + 15) / 16) * 16
        return packTllv(tag, value, total, rng)
    }

    private fun generateDefaultLayout(
        rng: Rng,
        emittedTags: List<ULong>,
        returnRequestDecoyCount: Int,
    ): StreamLayout {
        val gapsBefore = mutableListOf<Gap>()
        for (i in emittedTags.indices) {
            if (i == 0) {
                gapsBefore.add(Gap.Specs(mutableListOf())); continue
            }
            val nDec = if (i <= 8) randInt(rng, 1, 3) else randInt(rng, 0, 3)
            val specs = mutableListOf<PaddingBlockSpec>()
            repeat(nDec) {
                val vlen = randInt(rng, 0, 80)
                val extra = randInt(rng, 0, 6) * 16
                specs.add(PaddingBlockSpec(total = align16Min(vlen) + extra, vlen = vlen))
            }
            gapsBefore.add(Gap.Specs(specs))
        }
        val rrIdx = emittedTags.indexOf(TAG_RETURN_REQUEST)
        if (rrIdx > 0) {
            var preceding = gapsBefore.subList(0, rrIdx + 1).sumOf {
                if (it is Gap.Specs) it.specs.size else 0
            }
            while (preceding < returnRequestDecoyCount) {
                val vlen = randInt(rng, 4, 48)
                (gapsBefore[1] as Gap.Specs).specs.add(
                    PaddingBlockSpec(total = align16Min(vlen) + 16, vlen = vlen))
                preceding++
            }
        }
        val nTail = randInt(rng, 1, 3)
        val tailSpecs = mutableListOf<PaddingBlockSpec>()
        repeat(nTail) {
            val vl = randInt(rng, 0, 64)
            tailSpecs.add(PaddingBlockSpec(
                total = align16Min(vl) + randInt(rng, 0, 4) * 16, vlen = vl))
        }
        return StreamLayout(
            gapsBefore = gapsBefore,
            tailGap = Gap.Specs(tailSpecs),
            returnRequestDecoyCount = returnRequestDecoyCount,
            includeSegment2 = true,
        )
    }

    fun buildTllvStream(
        keyUri: String,
        adamId: Long,
        movieId: ULong,
        now: Long,
        rngIn: Rng? = null,
        layoutIn: StreamLayout? = null,
        returnRequestDecoyCount: Int = 5,
        extDeviceAuthBody: ByteArray? = null,
        sessionKeyR1Integrity: ByteArray? = null,
        sessionKeyR1: ByteArray? = null,
        r2: ByteArray? = null,
        playbackState: Int = CONST_PLAYBACK_STATE_READY_TO_START,
        includeSegment2: Boolean = true,
    ): ByteArray {
        @Suppress("UNUSED_VARIABLE") val unusedAdam = adamId
        val rng = rngIn ?: SecureRng
        var layout = layoutIn
        val useSeg2 = layout?.includeSegment2 ?: includeSegment2
        val emittedTags = if (useSeg2) ALL_SEMANTIC_TAGS else SEGMENT1_TAGS
        val rrDecoyCnt = layout?.returnRequestDecoyCount ?: returnRequestDecoyCount
        if (layout == null) layout = generateDefaultLayout(rng, emittedTags, rrDecoyCnt)
        val lay = layout

        val keyUriBytes = keyUri.toByteArray(Charsets.UTF_8)
        val usedTags = KNOWN_TAG_SET.toMutableSet()
        val renderedGaps = mutableListOf<ByteArray>()
        val decoyTagsBeforeRr = mutableListOf<ULong>()
        val rrPos = emittedTags.indexOf(TAG_RETURN_REQUEST).let { if (it < 0) emittedTags.size else it }

        for (i in emittedTags.indices) {
            val g: Gap = if (i < lay.gapsBefore.size) lay.gapsBefore[i] else Gap.Specs(mutableListOf())
            when (g) {
                is Gap.Raw -> {
                    if (g.len > 0) {
                        val fillByte = lay.rawGapFillByte
                        renderedGaps.add(
                            if (fillByte != null) ByteArray(g.len) { fillByte.toByte() }
                            else rng.randbytes(g.len))
                    } else renderedGaps.add(ByteArray(0))
                }
                is Gap.Specs -> {
                    val buf = java.io.ByteArrayOutputStream()
                    for (spec in g.specs) {
                        val dtag = spec.tag ?: randDecoyTag(rng, usedTags)
                        usedTags.add(dtag)
                        if (i <= rrPos) decoyTagsBeforeRr.add(dtag)
                        val dval = if (spec.vlen > 0) rng.randbytes(spec.vlen) else ByteArray(0)
                        buf.write(packTllv(dtag, dval, spec.total, rng))
                    }
                    renderedGaps.add(buf.toByteArray())
                }
            }
        }

        val rrDecoys = mutableListOf<ULong>()
        val pool = decoyTagsBeforeRr.toMutableList()
        while (rrDecoys.size < rrDecoyCnt && pool.isNotEmpty()) {
            val pick = randInt(rng, 0, pool.size - 1)
            rrDecoys.add(pool.removeAt(pick))
        }
        while (rrDecoys.size < rrDecoyCnt) rrDecoys.add(randDecoyTag(rng, usedTags))

        val ext88Body = extDeviceAuthBody ?: rng.randbytes(80)
        require(ext88Body.size == 80) { "ext_device_auth_body must be 80 bytes, got ${ext88Body.size}" }
        val r1IntVal = sessionKeyR1Integrity ?: rng.randbytes(16)
        require(r1IntVal.size == 16) { "session_key_r1_integrity must be 16 bytes, got ${r1IntVal.size}" }
        val r1Val = sessionKeyR1 ?: rng.randbytes(112)
        require(r1Val.size == 112) { "session_key_r1 must be 112 bytes, got ${r1Val.size}" }
        val r2Val = r2 ?: rng.randbytes(21)
        require(r2Val.size == 21) { "r2 must be 21 bytes, got ${r2Val.size}" }

        val rrFixed = beBytes(24 + rrDecoys.size * 8) {
            put(CONST_RETURN_REQUEST_FIXED_TAGS)
            for (t in rrDecoys) putLong(t.toLong())
        }
        val mpsVal = beBytes(16) {
            putInt((now and 0xFFFFFFFFL).toInt()); putInt(playbackState); putLong(movieId.toLong())
        }
        val semanticValues: Map<ULong, ByteArray> = mapOf(
            TAG_SECURITY_LEVEL_REPORT to CONST_SECURITY_LEVEL_REPORT,
            TAG_ANTI_REPLAY_SEED to rng.randbytes(16),
            TAG_ASSET_ID to keyUriBytes,
            TAG_TRANSACTION_ID to rng.randbytes(8),
            TAG_PROTOCOL_VERSION_USED to CONST_PROTOCOL_VERSION_USED,
            TAG_PROTOCOL_VERSIONS_SUPPORTED to CONST_PROTOCOL_VERSIONS_SUPPORTED,
            TAG_EXT_CLIENT_VERSION to CONST_EXT_CLIENT_VERSION,
            TAG_EXT_DEVICE_AUTH_BLOCK to CONST_EXT_DEVICE_AUTH_HEADER + ext88Body,
            TAG_RETURN_REQUEST to rrFixed,
            TAG_STREAMING_INDICATOR to rng.randbytes(8),
            TAG_EXT_BUILD_CAPABILITY to CONST_EXT_BUILD_CAPABILITY,
            TAG_MEDIA_PLAYBACK_STATE to mpsVal,
            TAG_EXT_SESSION_NONCE to rng.randbytes(8),
            TAG_OFFLINE_SYNC to CONST_OFFLINE_SYNC_VERSION + rng.randbytes(36),
            TAG_CLIENT_CAPABILITIES to CONST_CLIENT_CAPABILITIES,
            TAG_DEVICE_INFO to CONST_DEVICE_INFO,
            TAG_SESSION_KEY_R1_INTEGRITY to r1IntVal,
            TAG_SESSION_KEY_R1 to r1Val,
            TAG_R2 to r2Val,
        )

        val out = java.io.ByteArrayOutputStream()
        for (i in emittedTags.indices) {
            out.write(renderedGaps[i])
            val tag = emittedTags[i]
            val value = semanticValues.getValue(tag)
            val total = lay.semanticTotals[tag]
                ?: (align16Min(value.size) + randInt(rng, 0, 10) * 16)
            out.write(packTllv(tag, value, total, rng))
        }

        when (val tg = lay.tailGap) {
            is Gap.Raw -> {
                if (tg.len > 0) {
                    val fillByte = lay.rawGapFillByte
                    out.write(
                        if (fillByte != null) ByteArray(tg.len) { fillByte.toByte() }
                        else rng.randbytes(tg.len))
                }
            }
            is Gap.Specs -> {
                for (spec in tg.specs) {
                    val dtag = spec.tag ?: randDecoyTag(rng, usedTags)
                    usedTags.add(dtag)
                    val dval = if (spec.vlen > 0) rng.randbytes(spec.vlen) else ByteArray(0)
                    out.write(packTllv(dtag, dval, spec.total, rng))
                }
            }
        }

        val bytes = out.toByteArray()
        val trunc = lay.truncateToBytes
        return if (trunc != null) bytes.copyOf(trunc) else bytes
    }

    data class Block(
        val index: Int, val offset: Int, val tag: ULong, val name: String,
        val isSemantic: Boolean, val total: Int, val vlen: Int,
        val value: ByteArray, val pad: ByteArray,
    )

    fun parseTllvStream(data: ByteArray): List<Block> {
        val blocks = mutableListOf<Block>()
        var off = 0
        var idx = 0
        while (off < data.size) {
            require(off + 16 <= data.size) { "Truncated TLLV header at offset $off" }
            val bb = ByteBuffer.wrap(data, off, 16).order(ByteOrder.BIG_ENDIAN)
            val tag = bb.long.toULong()
            val total = bb.int
            val vlen = bb.int
            require(total % 16 == 0 && total >= vlen && off + 16 + total <= data.size) {
                "Invalid TLLV at offset $off: tag=0x${tag.toString(16).padStart(16, '0')}, total=$total, vlen=$vlen, len=${data.size}"
            }
            val value = data.copyOfRange(off + 16, off + 16 + vlen)
            val pad = data.copyOfRange(off + 16 + vlen, off + 16 + total)
            blocks.add(Block(idx, off, tag, nameOf(tag), isSemantic(tag), total, vlen, value, pad))
            off += 16 + total
            idx++
        }
        return blocks
    }
}
