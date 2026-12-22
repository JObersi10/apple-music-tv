package com.applemusicktv.hiro

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ExtDeviceAuthBlock body builder/checker + padding-layout sampling —
 * port of kotone/fields.py.
 */
object Fields {

    internal val K_EXT: ByteArray = Crypto.hexToBytes("f715c8febb21243c64c45613cf9242d5")
    internal val IV_EXT: ByteArray = Crypto.hexToBytes("3a27b20fcb62675af49a43a879178f67")
    val EXT_AUTH_CONST8: ByteArray = Crypto.hexToBytes("0a0e000000000006")
    private val EXT_AUTH_TAIL_LEN_BE: ByteArray = byteArrayOf(0, 0, 0, 32)

    fun buildExtDeviceAuthBody(
        certDer: ByteArray,
        nonce16: ByteArray? = null,
        tail32: ByteArray? = null,
        rng: Tllv.Rng? = null,
    ): ByteArray {
        val leaf = SpcContainer.selectLeafCert(certDer)
        val certHash = Crypto.sha1(leaf.der)
        val nonce = nonce16 ?: (rng ?: Tllv.SecureRng).randbytes(16)
        val tail = tail32 ?: (rng ?: Tllv.SecureRng).randbytes(32)
        require(nonce.size == 16) { "nonce16 must be 16 bytes, got ${nonce.size}" }
        require(tail.size == 32) { "tail32 must be 32 bytes, got ${tail.size}" }
        val pt80 = nonce + EXT_AUTH_CONST8 + certHash + EXT_AUTH_TAIL_LEN_BE + tail
        check(pt80.size == 80)
        return Crypto.cbcEncrypt(K_EXT, IV_EXT, pt80)
    }

    data class ExtCheck(
        val valid: Boolean, val checks: Map<String, Boolean>, val nonce16: ByteArray,
        val const8: ByteArray, val certHash: ByteArray, val tailLen: Int, val tail32: ByteArray,
    )

    fun decryptExtDeviceAuthBody(body80: ByteArray, expectedCertDer: ByteArray? = null): ExtCheck {
        require(body80.size == 80) { "ExtDeviceAuthBlock body must be 80 bytes, got ${body80.size}" }
        val pt80 = Crypto.cbcDecrypt(K_EXT, IV_EXT, body80)
        val nonce16 = pt80.copyOfRange(0, 16)
        val const8 = pt80.copyOfRange(16, 24)
        val certHash = pt80.copyOfRange(24, 44)
        val tailLen = ByteBuffer.wrap(pt80, 44, 4).order(ByteOrder.BIG_ENDIAN).int
        val tail32 = pt80.copyOfRange(48, 80)
        val checks = mutableMapOf(
            "const8_ok" to const8.contentEquals(EXT_AUTH_CONST8),
            "tail_len_ok" to (tailLen == 32),
        )
        if (expectedCertDer != null) {
            val leaf = SpcContainer.selectLeafCert(expectedCertDer)
            checks["cert_hash_ok"] = certHash.contentEquals(Crypto.sha1(leaf.der))
        }
        return ExtCheck(checks.values.all { it }, checks, nonce16, const8, certHash, tailLen, tail32)
    }

    fun buildOfflineSyncValue(body36: ByteArray? = null, rng: Tllv.Rng? = null): ByteArray {
        val body = body36 ?: (rng ?: Tllv.SecureRng).randbytes(36)
        require(body.size == 36) { "OfflineSync[4:40] must be 36 bytes, got ${body.size}" }
        return Tllv.CONST_OFFLINE_SYNC_VERSION + body
    }

    fun sampleSemanticPadLen(vlen: Int, rng: Tllv.Rng): Int {
        val extraBlocks = (rng.randbytes(1)[0].toInt() and 0xFF) % 12
        val basePad = 16 - (vlen % 16)
        return basePad + 16 * extraBlocks
    }

    fun sampleGapDecoys(rng: Tllv.Rng): List<Pair<Int, Int>> {
        val budgetBlocks = (rng.randbytes(1)[0].toInt() and 0xFF) % 25
        if (budgetBlocks < 2) return emptyList()
        val rem = (rng.randbytes(1)[0].toInt() and 0xFF) % 16
        var remBlocks = budgetBlocks
        val out = mutableListOf<Pair<Int, Int>>()
        while (remBlocks >= 2) {
            val maxBody = remBlocks - 1
            val totalBlocks: Int
            if (remBlocks <= 3) {
                totalBlocks = maxBody
            } else {
                val r = rng.randbytes(1)[0].toInt() and 0xFF
                var k = 1 + (r % maxBody)
                if (remBlocks - (1 + k) == 1) k = maxBody
                totalBlocks = k
            }
            val vlenBlocks = (rng.randbytes(1)[0].toInt() and 0xFF) % totalBlocks
            out.add((totalBlocks * 16) to (vlenBlocks * 16 + rem))
            remBlocks -= 1 + totalBlocks
        }
        return out
    }

    fun sampleDefaultLayout(keyUriLen: Int, rng: Tllv.Rng): Tllv.StreamLayout {
        val semVlens = listOf(
            20, 16, keyUriLen, 8, 4, 4, 16, 88, 64, 8, 8, 16, 8, 40, 16, 16, 16, 112, 21,
        )
        val semanticTotals = mutableMapOf<ULong, Int>()
        val gapsBefore = mutableListOf<Tllv.Gap>(Tllv.Gap.Specs(mutableListOf()))
        var padsBeforeRr = 0
        var tailGap: Tllv.Gap = Tllv.Gap.Specs(mutableListOf())
        for ((semIdx, tag) in Tllv.ALL_SEMANTIC_TAGS.withIndex()) {
            val vl = semVlens[semIdx]
            val padLen = sampleSemanticPadLen(vl, rng)
            semanticTotals[tag] = vl + padLen
            var gapPads = sampleGapDecoys(rng)
            if (semIdx == 7) {
                while (padsBeforeRr + gapPads.size < 5) {
                    val extra = sampleGapDecoys(rng)
                    gapPads = gapPads + (extra.ifEmpty {
                        listOf(32 to ((rng.randbytes(1)[0].toInt() and 0xFF) % 16))
                    })
                }
            }
            val specs = gapPads.map { (tot, pvl) ->
                Tllv.PaddingBlockSpec(total = tot, vlen = pvl)
            }.toMutableList()
            if (semIdx < 18) gapsBefore.add(Tllv.Gap.Specs(specs)) else tailGap = Tllv.Gap.Specs(specs)
            if (semIdx < 8) padsBeforeRr += specs.size
        }
        return Tllv.StreamLayout(
            semanticTotals = semanticTotals,
            gapsBefore = gapsBefore,
            tailGap = tailGap,
            returnRequestDecoyCount = 5,
        )
    }
}
