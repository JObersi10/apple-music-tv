package com.applemusicktv.hiro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp4StripTest {
    private fun pack(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        val total = out.size
        out[0] = (total shr 24).toByte(); out[1] = (total shr 16).toByte()
        out[2] = (total shr 8).toByte(); out[3] = total.toByte()
        type.toByteArray(Charsets.ISO_8859_1).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private fun concat(vararg parts: ByteArray): ByteArray = parts.fold(ByteArray(0)) { a, b -> a + b }

    @Test
    fun stripsEncryptionBoxesAndFixesTrunOffset() {
        // trun: version/flags (data-offset present) + count=1 + data_offset placeholder.
        val trunPayload = ByteArray(12)
        trunPayload[3] = 0x01 // flags & 0x1
        trunPayload[7] = 0x01 // sample_count = 1
        val tfhd = pack("tfhd", ByteArray(16))
        val tfdt = pack("tfdt", ByteArray(12))
        val senc = pack("senc", ByteArray(40))
        val saiz = pack("saiz", ByteArray(9))
        val saio = pack("saio", ByteArray(12))
        val traf = pack("traf", concat(tfhd, tfdt, pack("trun", trunPayload), senc, saiz, saio))
        val mfhd = pack("mfhd", ByteArray(8))
        val moof = pack("moof", concat(mfhd, traf))
        // Real data_offset: points just past the whole moof + mdat header.
        val moofWithOffset = moof.copyOf()
        val trunStart = moofWithOffset.indexOfSubarray(byteArrayOf(0, 0, 0, 20, 't'.code.toByte(), 'r'.code.toByte(), 'u'.code.toByte(), 'n'.code.toByte()))
        val originalOffset = moof.size + 8
        moofWithOffset[trunStart + 16] = (originalOffset shr 24).toByte()
        moofWithOffset[trunStart + 17] = (originalOffset shr 16).toByte()
        moofWithOffset[trunStart + 18] = (originalOffset shr 8).toByte()
        moofWithOffset[trunStart + 19] = originalOffset.toByte()

        val stripped = Mp4.stripFragmentProtection(moofWithOffset)
        val text = String(stripped, Charsets.ISO_8859_1)
        assertFalse("senc must be stripped", text.contains("senc"))
        assertFalse("saiz must be stripped", text.contains("saiz"))
        assertFalse("saio must be stripped", text.contains("saio"))
        assertTrue(text.contains("trun"))
        val newTrunStart = stripped.indexOfSubarray(byteArrayOf(0, 0, 0, 20, 't'.code.toByte(), 'r'.code.toByte(), 'u'.code.toByte(), 'n'.code.toByte()))
        val newOffset = ((stripped[newTrunStart + 16].toInt() and 0xFF) shl 24) or
            ((stripped[newTrunStart + 17].toInt() and 0xFF) shl 16) or
            ((stripped[newTrunStart + 18].toInt() and 0xFF) shl 8) or
            (stripped[newTrunStart + 19].toInt() and 0xFF)
        assertEquals(stripped.size + 8, newOffset)
    }

    private fun ByteArray.indexOfSubarray(needle: ByteArray): Int {
        if (needle.isEmpty() || size < needle.size) return -1
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
