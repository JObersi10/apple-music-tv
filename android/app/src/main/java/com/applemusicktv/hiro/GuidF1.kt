package com.applemusicktv.hiro

/**
 * GUID segment F1 = G(android_id) — hand-written stage helpers around the
 * generated straight-line stages in [GuidF1Generated] (transpiled from
 * kotone._guid_f1 by docs/ode/transpile_guid_f1.py). Port of
 * kotone/guid.py + _guid_f1.py semantics; unit-tested against Python vectors.
 */
object GuidF1 {

    fun f1(androidId: String): ByteArray = f1Digest20(androidId).copyOf(18)

    fun f1Digest20(androidId: String): ByteArray {
        require(androidId.isNotEmpty()) { "android_id must be a non-empty ASCII string" }
        val aid = androidId.toByteArray(Charsets.US_ASCII)
        // Stage 1: aid -> intermediate buffer M of length N (80..200)
        val n = calcN(aid)
        val b1 = mix1312(aid, 0x54)
        val k1 = GuidF1Generated.K1_INIT.copyOf()
        val s1 = ByteArray(64)
        val t1 = mutableMapOf<Int, ULong>()
        GuidF1Generated._c1_sl1(b1, k1, s1, t1)
        val m = ByteArray(n) { 0x72 }
        GuidF1Generated._c1_sl2(m, n, t1)
        absorbXor(m, 0x54, s1, k1, b1)
        val mPlain = diffuse256Stage1(m)
        // Stage 2: M -> 20-byte output digest (first 18 bytes = F1)
        val b2 = mix1312(mPlain, 0x47)
        val k2 = GuidF1Generated.K2_INIT.copyOf()
        val s2 = ByteArray(64)
        val t2 = mutableMapOf<Int, ULong>()
        GuidF1Generated._c2_sl1(b2, k2, s2, t2)
        val out = ByteArray(20) { 0xc5.toByte() }
        GuidF1Generated._c2_sl2(out, t2)
        absorbXor(out, 0x47, s2, k2, b2)
        return diffuse256Stage2(out)
    }

    private fun rol8(x: Int, r: Int): Int = ((x shl r) or (x shr (8 - r))) and 0xFF
    private fun ror8(x: Int, r: Int): Int = ((x shr r) or (x shl (8 - r))) and 0xFF

    private fun calcN(aid: ByteArray): Int {
        var total = 0
        for (i in 0 until 371) total += aid[i % aid.size].toInt() and 0xFF
        return 80 + (5 - total).mod(121)
    }

    private fun mix1312(inp: ByteArray, xorMask: Int): ByteArray {
        val n = inp.size
        val b = IntArray(328) { inp[it % n].toInt() and 0xFF }
        for (i in 0 until 1312) {
            val idx = i % 328
            val a = rol8(b[(idx + 315) % 328], 3)
            val c = rol8(b[(idx + 271) % 328], 5)
            val d = ror8(b[(idx + 173) % 328], 1)
            b[idx] = ((a xor b[idx]) + c - d) and 0xFF
        }
        return ByteArray(328) { (b[it] xor xorMask).toByte() }
    }

    private fun absorbXor(out: ByteArray, mask: Int, vararg arrs: ByteArray) {
        val n = out.size
        for (arr in arrs) for (i in arr.indices) {
            out[i % n] = (out[i % n].toInt() xor ((arr[i].toInt() and 0xFF) xor mask)).toByte()
        }
    }

    private fun diffuse256Stage1(mEnc: ByteArray): ByteArray {
        val n = mEnc.size
        val m = IntArray(n) { (mEnc[it].toInt() xor 0x47) and 0xFF }
        for (i in 0 until 256) {
            val j = i % n
            val a = rol8(m[(i + n - (7 % n)) % n], 1)
            val b = rol8(m[(i + n - (37 % n)) % n], 6)
            val c = rol8(m[(i + n - (177 % n)) % n], 5)
            m[j] = m[j] xor a xor b xor c
        }
        return ByteArray(n) { m[it].toByte() }
    }

    private fun diffuse256Stage2(out: ByteArray): ByteArray {
        val o = IntArray(20) { out[it].toInt() and 0xFF }
        for (i in 0 until 256) {
            val j = i % 20
            val c = 20 + i
            val a = rol8(o[(c - 7) % 20], 1)
            // Python: ((c - 37) & 0xFFFFFFFF) % 20 — unsigned32 wrap BEFORE the mod,
            // which differs from mathematical mod for negative (c - 37) / (c - 177).
            val b = rol8(o[(((c - 37).toLong() and 0xFFFF_FFFFL) % 20).toInt()], 6)
            val d = rol8(o[(((c - 177).toLong() and 0xFFFF_FFFFL) % 20).toInt()], 5)
            o[j] = o[j] xor a xor b xor d
        }
        return ByteArray(20) { o[it].toByte() }
    }
}
