package com.applemusicktv.hiro

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** 708-byte sbsync packet generation — port of hiro/sbsync.py (auth+acquire scope only). */
object Sbsync {
    val HEADER_4B = Crypto.hexToBytes("04020001")
    val MAC_KEY_MASK_20B = Crypto.hexToBytes("298b81fbf2218cfdf4dafd4f09990ea5c67a26c1")
    val WB3_MASTER_KEY = Crypto.hexToBytes("7a957c7bca06e4622d6ceaaac939c690")
    val INNER_IV_16B = Crypto.hexToBytes("26ec5af12f71ab6ad2943eae684dd8c3")
    const val FSI_EXPIRY_WINDOW_SECONDS = 30L * 86400L
    const val PROV_BLOB_DEFAULT_LEN = 103

    data class TlvTag(val name: String, val tag: ByteArray, val paddedLen: Int, val defaultValLen: Int)

    val TLV_TAGS = listOf(
        TlvTag("sync_type", Crypto.hexToBytes("0fce6514f2ff4860"), 16, 4),
        TlvTag("dsid", Crypto.hexToBytes("8e338ed8f25c1ca1"), 16, 8),
        TlvTag("const_42", Crypto.hexToBytes("5fcac2ce0b03ac4a"), 16, 4),
        TlvTag("const_0", Crypto.hexToBytes("31aec49c4e24b122"), 16, 4),
        TlvTag("version_0149", Crypto.hexToBytes("991cf04adddb793e"), 16, 4),
        TlvTag("unix_ts", Crypto.hexToBytes("191244a82046603d"), 16, 8),
        TlvTag("in_payload_60", Crypto.hexToBytes("7cec558d741cf3f5"), 64, 60),
        TlvTag("nonce_4b", Crypto.hexToBytes("2c23cac3ac541d05"), 16, 4),
        TlvTag("token_48b", Crypto.hexToBytes("9c89d589224c9b38"), 64, 48),
        TlvTag("field_16b", Crypto.hexToBytes("5581caa1d0a845b3"), 32, 16),
        TlvTag("prov_blob_103", Crypto.hexToBytes("8ae076c3bcdfd5d8"), 112, 103),
        TlvTag("fsi_expiry", Crypto.hexToBytes("38ed5984ca76529d"), 16, 8),
        TlvTag("const_16b", Crypto.hexToBytes("c48273000e5f4895"), 32, 16),
        TlvTag("const_12b", Crypto.hexToBytes("bdc367843cf56853"), 16, 12),
    )
    val TLV12_CONST16 = Crypto.hexToBytes("00000001000000000000000000000000")
    val TLV13_CONST12 = Crypto.hexToBytes("000000010000000005000002")

    fun machineId18FromGuid(guid: String): ByteArray {
        require(guid.isNotBlank()) {
            "guid must be a non-empty string with a 36-hex (18-byte) first segment"
        }
        val first = guid.trim().substringBefore('.')
        require(first.length == 36) {
            "guid first segment must be 36 hex chars (18 bytes), got ${first.length}"
        }
        val mid18 = try { Crypto.hexToBytes(first) } catch (e: Exception) {
            throw IllegalArgumentException("guid first segment is not valid hex", e)
        }
        require(mid18.size == 18) { "machine_id18 must be 18 bytes, got ${mid18.size}" }
        return mid18
    }

    private fun be32(v: Int): ByteArray = byteArrayOf(
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    private fun be64(v: Long): ByteArray = ByteArray(8) { ((v shr (56 - 8 * it)) and 0xFF).toByte() }

    fun deriveKeys(
        context12b: ByteArray,
        dsid: Long,
        machineId18: ByteArray,
        header4b: ByteArray = HEADER_4B,
    ): Triple<ByteArray, ByteArray, ByteArray> {
        require(header4b.size == 4 && machineId18.size == 18 && context12b.size == 12) {
            "header(4B), machine_id18(18B), context(12B) length mismatch"
        }
        val msg42 = header4b + machineId18 + be64(dsid) + context12b
        val h20 = MessageDigest.getInstance("SHA-1").digest(msg42)
        val macKey = ByteArray(20) { (h20[it].toInt() xor (MAC_KEY_MASK_20B[it].toInt() and 0xFF)).toByte() }
        val rawK16 = Crypto.ecbEncrypt(WB3_MASTER_KEY, h20.copyOf(16))
        return Triple(h20, macKey, rawK16)
    }

    private val secureRandom = SecureRandom()
    private fun urandom(n: Int): ByteArray = ByteArray(n).also { secureRandom.nextBytes(it) }

    fun buildPlaintext672(
        dsid: Long,
        syncType: Int,
        in60: ByteArray,
        timestamp: Long? = null,
        nonce4: ByteArray? = null,
        tlv8: ByteArray? = null,
        tlv9: ByteArray? = null,
        tlv10: ByteArray? = null,
        tlv11: ByteArray? = null,
        tlv12: ByteArray = TLV12_CONST16,
        tlv13: ByteArray = TLV13_CONST12,
        tlvPads: List<ByteArray>? = null,
    ): ByteArray {
        require(in60.size == 60) { "in60 must be 60 bytes, got ${in60.size}" }
        val ts = timestamp ?: (System.currentTimeMillis() / 1000)
        val n4 = nonce4 ?: urandom(4)
        val t8 = tlv8 ?: urandom(48)
        val t9 = tlv9 ?: (be64(0) + be64(ts))
        val t10 = tlv10 ?: urandom(PROV_BLOB_DEFAULT_LEN)
        val expiryTs = if (syncType == 303) ts else ts + FSI_EXPIRY_WINDOW_SECONDS
        val t11 = tlv11 ?: be64(expiryTs)
        require(n4.size == 4) { "nonce4 must be 4 bytes, got ${n4.size}" }
        require(t8.size == 48) { "tlv8 must be 48 bytes, got ${t8.size}" }
        require(t9.size == 16) { "tlv9 must be 16 bytes, got ${t9.size}" }
        require(t10.size in 1..112) { "tlv10 length must be in 1..112, got ${t10.size}" }
        require(t11.size == 8) { "tlv11 must be 8 bytes, got ${t11.size}" }
        require(tlv12.size == 16) { "tlv12 must be 16 bytes, got ${tlv12.size}" }
        require(tlv13.size in 1..16) { "tlv13 length must be in 1..16, got ${tlv13.size}" }
        val values = listOf(
            be32(syncType), be64(dsid), be32(0x42), be32(0), Crypto.hexToBytes("01490000"),
            be64(ts), in60, n4, t8, t9, t10, t11, tlv12, tlv13,
        )
        if (tlvPads != null) {
            require(tlvPads.size == 14) { "tlv_pads must have 14 entries, got ${tlvPads.size}" }
        }
        val out = java.io.ByteArrayOutputStream()
        for ((idx, tagged) in TLV_TAGS.withIndex()) {
            val (_, tag, plen, _) = tagged
            val value = values[idx]
            val vlen = value.size
            val padLen = plen - vlen
            require(padLen >= 0) { "TLV #$idx value length $vlen exceeds plen $plen" }
            val pad = if (tlvPads != null) {
                require(tlvPads[idx].size == padLen) {
                    "TLV #$idx pad length mismatch: expected $padLen, got ${tlvPads[idx].size}"
                }
                tlvPads[idx]
            } else urandom(padLen)
            out.write(tag)
            out.write(be32(plen))
            out.write(be32(vlen))
            out.write(value)
            out.write(pad)
        }
        val plain = out.toByteArray()
        require(plain.size == 672) { "plain length=${plain.size}" }
        return plain
    }

    fun generateSbsync(
        dsid: Long,
        syncType: Int,
        in60: ByteArray,
        machineId18: ByteArray,
        context: ByteArray? = null,
        tlv8: ByteArray? = null,
        tlv10: ByteArray? = null,
        timestamp: Long? = null,
        nonce4: ByteArray? = null,
        tlv9: ByteArray? = null,
        tlv11: ByteArray? = null,
        tlv12: ByteArray = TLV12_CONST16,
        tlv13: ByteArray = TLV13_CONST12,
        tlvPads: List<ByteArray>? = null,
    ): ByteArray {
        val ctx = context ?: urandom(12)
        require(ctx.size == 12) { "context must be 12 bytes, got ${ctx.size}" }
        val (_, macKey, rawK16) = deriveKeys(ctx, dsid, machineId18)
        val plain672 = buildPlaintext672(
            dsid, syncType, in60, timestamp, nonce4, tlv8, tlv9, tlv10, tlv11, tlv12, tlv13, tlvPads)
        val ct672 = Crypto.cbcEncrypt(rawK16, INNER_IV_16B, plain672)
        val body688 = HEADER_4B + ctx + ct672
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(macKey, "HmacSHA1"))
        val pkt = body688 + mac.doFinal(body688)
        require(pkt.size == 708)
        return pkt
    }

    data class ParsedTlv(
        val idx: Int, val name: String, val tagOk: Boolean, val plenOk: Boolean,
        val vlenDefaultOk: Boolean, val plen: Int, val vlen: Int,
        val value: ByteArray, val pad: ByteArray,
    )

    fun parsePlaintext672(plain: ByteArray): List<ParsedTlv> {
        require(plain.size == 672) { "plain_672b must be 672 bytes, got ${plain.size}" }
        val out = mutableListOf<ParsedTlv>()
        var off = 0
        fun be32At(o: Int): Int {
            var v = 0
            for (j in 0 until 4) v = (v shl 8) or (plain[o + j].toInt() and 0xFF)
            return v
        }
        for ((idx, tagged) in TLV_TAGS.withIndex()) {
            val (name, expTag, expPlen, expVlen) = tagged
            require(off + 16 <= 672) { "TLV #$idx header exceeds 672B plaintext at offset $off" }
            val tag = plain.copyOfRange(off, off + 8)
            val plen = be32At(off + 8)
            val vlen = be32At(off + 12)
            require(vlen <= plen && off + 16 + plen <= 672) {
                "TLV #$idx invalid lengths plen=$plen vlen=$vlen at offset $off"
            }
            out.add(ParsedTlv(
                idx, name, tag.contentEquals(expTag), plen == expPlen, vlen == expVlen,
                plen, vlen,
                plain.copyOfRange(off + 16, off + 16 + vlen),
                plain.copyOfRange(off + 16 + vlen, off + 16 + plen)))
            off += 16 + plen
        }
        require(off == 672) { "TLV total offset mismatch: $off" }
        return out
    }

    data class DecryptedSbsync(
        val headerOk: Boolean, val macOk: Boolean, val context: ByteArray,
        val h20: ByteArray, val macKey: ByteArray, val rawK16: ByteArray,
        val plain672: ByteArray, val tlvs: List<ParsedTlv>,
    )

    fun decryptSbsync(pkt: ByteArray, dsid: Long, machineId18: ByteArray): DecryptedSbsync {
        require(pkt.size == 708) { "packet must be 708 bytes, got ${pkt.size}" }
        val hdr = pkt.copyOfRange(0, 4)
        val ctx = pkt.copyOfRange(4, 16)
        val ct672 = pkt.copyOfRange(16, 688)
        val mac20 = pkt.copyOfRange(688, 708)
        val (h20, macKey, rawK16) = deriveKeys(ctx, dsid, machineId18, hdr)
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(macKey, "HmacSHA1"))
        val expMac = mac.doFinal(pkt.copyOfRange(0, 688))
        val macOk = expMac.contentEquals(mac20)
        val plain672 = Crypto.cbcDecrypt(rawK16, INNER_IV_16B, ct672)
        val tlvs = try { parsePlaintext672(plain672) } catch (e: Exception) { emptyList() }
        return DecryptedSbsync(hdr.contentEquals(HEADER_4B), macOk, ctx, h20, macKey, rawK16, plain672, tlvs)
    }
}
