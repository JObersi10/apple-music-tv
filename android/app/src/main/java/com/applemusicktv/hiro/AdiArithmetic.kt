package com.applemusicktv.hiro

/** Store-profile arithmetic hash + OTP — port of hiro/auth/adi_arithmetic.py. */
object AdiArithmetic {

    private fun rotr(value: UInt, bits: Int): UInt =
        (value shr bits) or (value shl (32 - bits))

    private fun round(state: UIntArray, message: UInt, constant: UInt): UIntArray {
        val a = state[0]; val b = state[1]; val c = state[2]; val d = state[3]
        val e = state[4]; val f = state[5]; val g = state[6]; val h = state[7]
        val first = h + rotr(e, 25) + (rotr(e, 6) xor rotr(e, 11)) + 2u * g + e + (f xor e) + message + constant
        val second = c - a - (a xor c) + 2u * b + rotr(a, 2) - rotr(a, 13) - rotr(a, 22)
        return uintArrayOf(first + second, a, b, c, d + first, e, f, g)
    }

    private fun scheduleWord(oldest: UInt, fifteen: UInt, seven: UInt, two: UInt): UInt {
        val first = (rotr(fifteen, 7) + rotr(fifteen, 18)) - (fifteen shr 3)
        val second = (rotr(two, 17) - rotr(two, 19)) - (two shr 10)
        return seven - oldest + (first xor second)
    }

    private fun compress(initial: UIntArray, block: ByteArray): UIntArray {
        require(block.size == 64) { "arithmetic_hash compression groups must be 64 bytes" }
        val words = UIntArray(64)
        for (index in 0 until 16) {
            var w = 0u
            for (j in 0 until 4) w = (w shl 8) or (block[index * 4 + j].toInt() and 0xFF).toUInt()
            words[index] = w
        }
        for (index in 16 until 64) {
            words[index] = scheduleWord(words[index - 16], words[index - 15], words[index - 7], words[index - 2])
        }
        var state = initial.copyOf()
        for (index in 0 until 64) {
            state = round(state, words[index], AdiTables.ARITHMETIC_ROUND_CONSTANTS[index])
        }
        return uintArrayOf(
            state[0] - initial[0], state[1] - initial[1], state[2] - initial[2],
            state[3] + initial[3], state[4] - initial[4], state[5] + initial[5],
            state[6] xor initial[6], state[7] xor initial[7],
        )
    }

    fun arithmeticHash(message: ByteArray): ByteArray {
        var state = AdiTables.ARITHMETIC_INITIAL.copyOf()
        val complete = message.size - message.size % 64
        var offset = 0
        while (offset < complete) {
            state = compress(state, message.copyOfRange(offset, offset + 64))
            offset += 64
        }
        val remaining = message.size - complete
        val tail = ByteArray(128)
        message.copyInto(tail, 0, complete, message.size)
        tail[remaining] = 0x80.toByte()
        val padded = if (remaining < 56) 64 else 128
        val bitLength = message.size.toLong() * 8
        for (byte in 0 until 8) {
            tail[padded - 1 - byte] = ((bitLength shr (byte * 8)) and 0xFF).toByte()
        }
        offset = 0
        while (offset < padded) {
            state = compress(state, tail.copyOfRange(offset, offset + 64))
            offset += 64
        }
        val out = ByteArray(32)
        for ((index, word) in state.withIndex()) {
            for (j in 0 until 4) {
                out[index * 4 + j] = ((word shr (24 - 8 * j)) and 0xFFu).toByte()
            }
        }
        return out
    }

    fun deriveArithmeticHashMaterial(seed: ByteArray, counter: UInt): List<ByteArray> {
        val seedHash = arithmeticHash(seed)
        return listOf(
            seedHash,
            arithmeticHash(AdiCore.expandArithmeticDigest(seedHash)),
            arithmeticHash(AdiCore.storeCounterMessage(seed, counter)),
        )
    }

    fun generateStoreOtp(seed: ByteArray, counter: UInt, deviceKey: ByteArray): ByteArray =
        AdiCore.computeOtpMac(deriveArithmeticHashMaterial(seed, counter), deviceKey)
}
