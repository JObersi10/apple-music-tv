package com.applemusicktv.hiro

/** Software AES-128 S-box + key-schedule inversion — port of hiro/auth/backend.py (subset). */
object AdiBackend {

    internal fun aesMultiply(left0: Int, right0: Int): Int {
        var result = 0
        var left = left0 and 0xFF
        var right = right0 and 0xFF
        while (right != 0) {
            if ((right and 1) != 0) result = result xor left
            val highBit = left and 0x80
            left = (left shl 1) and 0xFF
            if (highBit != 0) left = left xor 0x1B
            right = right shr 1
        }
        return result and 0xFF
    }

    private fun invertFieldByte(value0: Int): Int {
        val value = value0 and 0xFF
        var inverse = if (value == 0) 0 else 1
        var power = value
        var exponent = 254
        while (exponent != 0) {
            if ((exponent and 1) != 0) inverse = aesMultiply(inverse, power)
            power = aesMultiply(power, power)
            exponent = exponent shr 1
        }
        return inverse
    }

    private fun aesSubstitute(value: Int): Int {
        val inverse = invertFieldByte(value)
        var result = (inverse xor 0x63) and 0xFF
        for (rotation in 1..4) {
            val rotated = ((inverse shl rotation) or (inverse shr (8 - rotation))) and 0xFF
            result = result xor rotated
        }
        return result and 0xFF
    }

    internal val AES_SBOX: IntArray = IntArray(256) { aesSubstitute(it) }

    private val ROUND_CONSTANTS = intArrayOf(0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80, 0x1B, 0x36)

    fun expandAes128Key(key: ByteArray): List<ByteArray> {
        require(key.size == 16) { "AES-128 key must be 16 bytes" }
        val schedule = mutableListOf(key.copyOf())
        var roundConstant = 1
        for (round in 1..10) {
            val previous = schedule.last()
            fun p(i: Int) = previous[i].toInt() and 0xFF
            val transformed = intArrayOf(
                AES_SBOX[p(13)] xor roundConstant, AES_SBOX[p(14)],
                AES_SBOX[p(15)], AES_SBOX[p(12)])
            val current = ByteArray(16)
            for (index in 0 until 16) {
                val word = if (index < 4) transformed[index] else current[index - 4].toInt() and 0xFF
                current[index] = ((p(index)) xor word).toByte()
            }
            schedule.add(current)
            roundConstant = aesMultiply(roundConstant, 2)
        }
        return schedule
    }

    fun recoverAes128Key(current0: ByteArray): ByteArray {
        require(current0.size == 16) { "round key must be 16 bytes" }
        var current = current0.copyOf()
        for (roundIndex in ROUND_CONSTANTS.size downTo 1) {
            val previous = ByteArray(16)
            fun c(i: Int) = current[i].toInt() and 0xFF
            for (byte in 4 until 16) {
                previous[byte] = (c(byte) xor c(byte - 4)).toByte()
            }
            fun p(i: Int) = previous[i].toInt() and 0xFF
            val transformed = intArrayOf(
                AES_SBOX[p(13)] xor ROUND_CONSTANTS[roundIndex - 1], AES_SBOX[p(14)],
                AES_SBOX[p(15)], AES_SBOX[p(12)])
            for (byte in 0 until 4) {
                previous[byte] = (c(byte) xor transformed[byte]).toByte()
            }
            current = previous
        }
        return current
    }
}
