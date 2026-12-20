package com.applemusicktv.hiro

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Offline CKC container parse + content-key unwrap — port of kotone/ckc.py. */
object Ckc {

    class CkcError(message: String, val detail: Map<String, Any?> = emptyMap()) :
        IllegalArgumentException(
            if (detail.isEmpty()) message
            else message + detail.entries.joinToString(", ", " (", ")") { "${it.key}=${it.value}" }
        )

    val TAG_R1 = 0xEA74C4645D5EFEE9uL
    val TAG_ENCRYPTED_CK = 0x58B38165AF0E3D5AuL
    val TAG_EXTENDED_CK = 0x657F8B8DA628EF83uL
    val TAG_SESSION_KEY_VERSION_USED = 0x42CA089E8E9FA924uL
    val TAG_DURATION_CK = 0x47ACF6A418CD091AuL
    val TAG_HDCP = 0x2E52F1530D8DDB4AuL
    val TAG_SECURITY_LEVEL_REQUIRED = 0x644CB1DAC0313250uL
    val TAG_OFFLINE_KEY = 0x6375D9727060218CuL

    val SESSION_KEY_GENERIC = 0x182B0BB9F37383D1uL
    val SESSION_KEY_VIDEO = 0x02A69D25F4B94C7CuL
    val HDCP_NOT_REQUIRED = 0xEF72894CA7895B78uL
    val HDCP_TYPE_0 = 0x40791AC78BD5C571uL
    val HDCP_TYPE_1 = 0x285A0863BBA8E1D3uL
    val SECURITY_LEVEL_AUDIO = 0x17D99D574EED567DuL
    val SECURITY_LEVEL_BASELINE = 0x32F0004966A5C4F8uL
    val SECURITY_LEVEL_MAIN = 0x4E7FD92421D588B4uL

    const val EXTENDED_CK_PRIMARY_LEN = 0x20
    const val EXTENDED_CK_HEADER_LEN = 32
    const val HEADER_LEN = 28
    const val SLAB_HEADER_LEN = 16

    val KNOWN_SLABS: Map<String, ULong> = mapOf(
        "R1" to TAG_R1, "EncryptedCK" to TAG_ENCRYPTED_CK, "ExtendedCK" to TAG_EXTENDED_CK,
        "SessionKeyVersionUsed" to TAG_SESSION_KEY_VERSION_USED, "DurationCK" to TAG_DURATION_CK,
        "HDCPEnforcement" to TAG_HDCP, "SecurityLevelRequired" to TAG_SECURITY_LEVEL_REQUIRED,
        "OfflineKey" to TAG_OFFLINE_KEY,
    )

    private val sessionKeyNames = mapOf(SESSION_KEY_GENERIC to "generic", SESSION_KEY_VIDEO to "video")
    private val hdcpNames = mapOf(HDCP_NOT_REQUIRED to "none", HDCP_TYPE_0 to "type-0", HDCP_TYPE_1 to "type-1")
    private val securityLevelNames = mapOf(
        SECURITY_LEVEL_AUDIO to "audio", SECURITY_LEVEL_BASELINE to "baseline", SECURITY_LEVEL_MAIN to "main")

    data class CkcMessage(val version: Int, val reserved: Int, val iv: ByteArray, val payload: ByteArray) {
        val payloadLen: Int get() = payload.size
    }

    data class Slab(val tag: ULong, val value: ByteArray, val total: Int) {
        val name: String get() = KNOWN_SLABS.entries.firstOrNull { it.value == tag }?.key ?: "0x${tag.toString(16)}"
    }

    data class SessionKeyVersionInfo(val version: Int, val reserved: Int, val value: ULong) {
        val kind: String get() = sessionKeyNames[value] ?: "0x${value.toString(16)}"
    }

    data class ExtendedCkPayload(
        val primaryLen: Int, val extendedLen: Int, val contentIv: ByteArray, val wrappedKey: ByteArray,
        val headerVersion: Int, val headerMagic: Int, val headerExtra: ByteArray, val extendedBlob: ByteArray,
    )

    data class CkcMetadata(
        val keyFormatTag: ULong?, val sessionKeyVersion: SessionKeyVersionInfo?,
        val hdcpLevel: String?, val securityLevelRequired: String?, val extendedCk: ExtendedCkPayload?,
    )

    data class CkcKey(val key: ByteArray, val iv: ByteArray, val r1: ByteArray, val slabs: List<Slab>)

    private fun readBe32(data: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(data, offset, 4).order(ByteOrder.BIG_ENDIAN).int

    private fun readBe64(data: ByteArray, offset: Int): ULong =
        ByteBuffer.wrap(data, offset, 8).order(ByteOrder.BIG_ENDIAN).long.toULong()

    fun parseSessionKeyVersion(value: ByteArray): SessionKeyVersionInfo {
        require(value.size == 16) { throw CkcError("SessionKeyVersionUsed must be 16 bytes", mapOf("length" to value.size)) }
        val bb = ByteBuffer.wrap(value).order(ByteOrder.BIG_ENDIAN)
        return SessionKeyVersionInfo(bb.int, bb.int, bb.long.toULong())
    }

    fun parseExtendedCk(value: ByteArray): ExtendedCkPayload {
        if (value.size < 8 + EXTENDED_CK_PRIMARY_LEN + EXTENDED_CK_HEADER_LEN) {
            throw CkcError("ExtendedCK block is truncated", mapOf("length" to value.size))
        }
        val bb = ByteBuffer.wrap(value).order(ByteOrder.BIG_ENDIAN)
        val primaryLen = bb.int; val extendedLen = bb.int
        if (primaryLen != EXTENDED_CK_PRIMARY_LEN) {
            throw CkcError("ExtendedCK primary block length must be 32 bytes", mapOf("primary_len" to primaryLen))
        }
        val expected = 8 + primaryLen + EXTENDED_CK_HEADER_LEN + extendedLen
        if (value.size != expected) {
            throw CkcError("ExtendedCK length does not match declared header sizes",
                mapOf("declared" to expected, "actual" to value.size,
                    "primary_len" to primaryLen, "extended_len" to extendedLen))
        }
        val headerVersion = readBe32(value, 40); val headerMagic = readBe32(value, 44)
        return ExtendedCkPayload(
            primaryLen, extendedLen,
            value.copyOfRange(8, 24), value.copyOfRange(24, 40),
            headerVersion, headerMagic,
            value.copyOfRange(48, 72), value.copyOfRange(72, 72 + extendedLen),
        )
    }

    fun inspectCkcSlabs(slabs: List<Slab>): CkcMetadata {
        val byTag = slabs.associateBy { it.tag }
        var keyFormatTag: ULong? = null
        var extendedCk: ExtendedCkPayload? = null
        if (TAG_ENCRYPTED_CK in byTag) {
            keyFormatTag = TAG_ENCRYPTED_CK
        } else if (TAG_EXTENDED_CK in byTag) {
            keyFormatTag = TAG_EXTENDED_CK
            extendedCk = parseExtendedCk(byTag.getValue(TAG_EXTENDED_CK).value)
        }
        val skVer = byTag[TAG_SESSION_KEY_VERSION_USED]?.let { parseSessionKeyVersion(it.value) }
        val hdcpLevel = byTag[TAG_HDCP]?.value?.takeIf { it.size == 16 }
            ?.let { v -> val n = readBe64(v, 0); hdcpNames[n] ?: "0x${n.toString(16)}" }
        val secReq = byTag[TAG_SECURITY_LEVEL_REQUIRED]?.value?.takeIf { it.size == 16 }
            ?.let { v -> val n = readBe64(v, 8); securityLevelNames[n] ?: "0x${n.toString(16)}" }
        return CkcMetadata(keyFormatTag, skVer, hdcpLevel, secReq, extendedCk)
    }

    fun parseCkc(data: ByteArray): CkcMessage {
        if (data.size < HEADER_LEN) throw CkcError("CKC is shorter than its header", mapOf("length" to data.size))
        val version = readBe32(data, 0)
        val reserved = readBe32(data, 4)
        val iv = data.copyOfRange(8, 24)
        val payloadLen = readBe32(data, 24)
        if (payloadLen % 16 != 0) throw CkcError("CKC payload is not 16-byte aligned", mapOf("payload_len" to payloadLen))
        val expected = HEADER_LEN + payloadLen
        if (data.size != expected) {
            throw CkcError("CKC length does not match its declared payload",
                mapOf("declared" to expected, "actual" to data.size))
        }
        return CkcMessage(version, reserved, iv, data.copyOfRange(HEADER_LEN, data.size))
    }

    fun parseSlabs(buffer: ByteArray): List<Slab> {
        val slabs = mutableListOf<Slab>()
        var offset = 0
        while (offset < buffer.size) {
            if (buffer.size - offset < SLAB_HEADER_LEN) {
                throw CkcError("truncated TLV header", mapOf("offset" to offset))
            }
            val tag = readBe64(buffer, offset)
            val total = readBe32(buffer, offset + 8)
            val vlen = readBe32(buffer, offset + 12)
            if (total % 16 != 0) throw CkcError("TLV total is not 16-byte aligned", mapOf("tag" to "0x${tag.toString(16)}", "total" to total))
            if (vlen > total) throw CkcError("TLV value is longer than its block", mapOf("tag" to "0x${tag.toString(16)}", "vlen" to vlen, "total" to total))
            val end = offset + SLAB_HEADER_LEN + total
            if (end > buffer.size) throw CkcError("TLV overruns the buffer", mapOf("tag" to "0x${tag.toString(16)}", "offset" to offset))
            slabs.add(Slab(tag, buffer.copyOfRange(offset + SLAB_HEADER_LEN, offset + SLAB_HEADER_LEN + vlen), total))
            offset = end
        }
        return slabs
    }

    fun ckcWrapKey(r1: ByteArray, antiReplaySeed: ByteArray): ByteArray {
        if (antiReplaySeed.size != 16) throw CkcError("anti-replay seed must be 16 bytes", mapOf("length" to antiReplaySeed.size))
        if (r1.isEmpty()) throw CkcError("R1 is empty")
        return Crypto.ecbEncrypt(Crypto.sha1(r1).copyOf(16), antiReplaySeed)
    }

    fun decryptCkcSlabs(ckc: CkcMessage, r1: ByteArray, antiReplaySeed: ByteArray): List<Slab> {
        val wrapKey = ckcWrapKey(r1, antiReplaySeed)
        val plaintext = Crypto.cbcDecrypt(wrapKey, ckc.iv, ckc.payload)
        val slabs = parseSlabs(plaintext)
        val byTag = slabs.associateBy { it.tag }
        if (TAG_R1 in byTag && !byTag.getValue(TAG_R1).value.contentEquals(r1)) {
            throw CkcError("CKC R1 does not echo the SPC R1")
        }
        return slabs
    }

    fun unwrapCkcExtended(ckc: CkcMessage, r1: ByteArray, antiReplaySeed: ByteArray): Triple<ExtendedCkPayload, CkcMetadata, List<Slab>> {
        val slabs = decryptCkcSlabs(ckc, r1, antiReplaySeed)
        val meta = inspectCkcSlabs(slabs)
        val ext = meta.extendedCk ?: throw CkcError(
            "CKC has no ExtendedCK (0x657f8b8da628ef83) block",
            mapOf("tags" to slabs.map { "0x${it.tag.toString(16)}" }))
        return Triple(ext, meta, slabs)
    }

    fun unwrapCkc(ckc: CkcMessage, r1: ByteArray, antiReplaySeed: ByteArray, sk: ByteArray): CkcKey {
        if (sk.size != 16) throw CkcError("session key must be 16 bytes", mapOf("length" to sk.size))
        val slabs = decryptCkcSlabs(ckc, r1, antiReplaySeed)
        val byTag = slabs.associateBy { it.tag }
        if (TAG_ENCRYPTED_CK !in byTag) {
            if (TAG_EXTENDED_CK in byTag) {
                val meta = inspectCkcSlabs(slabs)
                val ext = meta.extendedCk
                throw CkcError(
                    "CKC uses extended video key format (0x657f8b8da628ef83) instead of v1 EncryptedCK",
                    mapOf(
                        "key_format" to "0x${TAG_EXTENDED_CK.toString(16)}",
                        "session_key_version" to meta.sessionKeyVersion?.kind,
                        "hdcp_level" to meta.hdcpLevel,
                        "security_level_required" to meta.securityLevelRequired,
                        "primary_len" to ext?.primaryLen,
                        "extended_len" to ext?.extendedLen,
                        "header_magic" to ext?.let { "0x${it.headerMagic.toUInt().toString(16)}" },
                        "content_iv_hex" to ext?.contentIv?.let { Crypto.bytesToHex(it) },
                    ))
            }
            throw CkcError("CKC has no EncryptedCK block",
                mapOf("tags" to slabs.map { "0x${it.tag.toString(16)}" }))
        }
        val encrypted = byTag.getValue(TAG_ENCRYPTED_CK).value
        if (encrypted.size != 32) {
            throw CkcError("EncryptedCK must hold a 16-byte IV and a 16-byte parcel", mapOf("length" to encrypted.size))
        }
        val contentIv = encrypted.copyOfRange(0, 16)
        val contentKey = Crypto.ecbDecrypt(sk, encrypted.copyOfRange(16, 32))
        return CkcKey(contentKey, contentIv, r1.copyOf(), slabs)
    }
}
