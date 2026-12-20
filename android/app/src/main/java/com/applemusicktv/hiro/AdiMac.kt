package com.applemusicktv.hiro

/** macOS (400-byte GrandSlam) device key + OTP — port of adi_mac.py. */
object AdiMac {

    fun macSecondaryParameters(data: ByteArray = AdiTables.MAC_SECONDARY): AdiDevice.SecondaryCipherParameters {
        require(data.size == 80) { "expected the 80-byte mac secondary cipher block" }
        return AdiDevice.SecondaryCipherParameters(
            key = data.copyOfRange(0, 16), iv = data.copyOfRange(16, 32),
            whitening = data.copyOfRange(32, 48),
            outputMaps = (0 until 4).map { data.copyOfRange(48 + 8 * it, 48 + 8 * it + 8) },
        )
    }

    fun mixMacKeyState(state: ByteArray): ByteArray {
        require(state.size == 400) { "expected a 400-byte mac opaque state" }
        val value = IntArray(400) { (state[it].toInt() and 0xFF) xor 0x4D }
        var feedback = (value[14] + value[292] + value[290] + value[319]) and 0xFF
        value[108] = (value[108] - feedback) and 0xFF
        for (destination in AdiTables.MAC_MIXING_POSITIONS) {
            var current = value[destination]
            when (feedback and 7) {
                0 -> current = (current - feedback) and 0xFF
                1 -> current = (current + feedback) and 0xFF
                2, 3 -> current = current xor feedback
            }
            value[destination] = current
            feedback = ((feedback xor current) + 0x12) and 0xFF
        }
        return ByteArray(400) { (value[it] xor 0x4D).toByte() }
    }

    private fun linear(columns: ByteArray, value: Int): Int {
        var result = 0
        for (bit in 0 until 8) {
            if (((value shr bit) and 1) != 0) result = result xor (columns[bit].toInt() and 0xFF)
        }
        return result and 0xFF
    }

    fun decodeMacFinalRoundKey(mixedState: ByteArray): ByteArray {
        val key = AdiTables.MAC_KEY_OFFSETS.copyOf()
        fun ms(i: Int) = mixedState[i].toInt() and 0xFF
        for (index in 0 until 16) {
            val base = index * 4
            val s0 = AdiTables.MAC_KEY_SOURCES[base]
            val s1 = AdiTables.MAC_KEY_SOURCES[base + 1]
            val s2 = AdiTables.MAC_KEY_SOURCES[base + 2]
            val s3 = AdiTables.MAC_KEY_SOURCES[base + 3]
            val encoded = ms(s1) xor ms(s2) xor ms(s3)
            key[index] = ((key[index].toInt() and 0xFF) xor ms(s0) xor
                linear(AdiTables.MAC_KEY_MAP, encoded)).toByte()
        }
        return key
    }

    fun decodeMacDeviceKey(opaqueState: ByteArray): ByteArray {
        require(opaqueState.size == 400) { "expected a 400-byte mac opaque state" }
        val decoded = AdiDevice.decodeGsaSecondary(opaqueState, macSecondaryParameters())
        return AdiBackend.recoverAes128Key(decodeMacFinalRoundKey(mixMacKeyState(decoded)))
    }

    private fun rotr(value: UInt, count: Int): UInt =
        (value shr count) or (value shl (32 - count))

    private fun hashRound(state: UIntArray, message: UInt, constant: UInt): UIntArray {
        val a = state[0]; val b = state[1]; val c = state[2]; val d = state[3]
        val e = state[4]; val f = state[5]; val g = state[6]; val h = state[7]
        val sigmaE = (rotr(e, 6) - rotr(e, 11)) + rotr(e, 25)
        val first = ((sigmaE xor h) + 2u * g) - e - (f xor e) + constant - message
        val mixedAbc = ((a xor b) - (a xor c)) + c - b
        val second = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22) xor mixedAbc
        return uintArrayOf(first + second, a, b, c, d + first, e, f, g)
    }

    private fun scheduleWord(oldest: UInt, fifteen: UInt, seven: UInt, two: UInt): UInt {
        val first = ((rotr(fifteen, 7) xor rotr(fifteen, 18)) - (fifteen shr 3))
        val second = (rotr(two, 17) xor rotr(two, 19)) xor (two shr 10)
        return oldest + (first xor seven xor second)
    }

    private fun compress(initial: UIntArray, block: ByteArray): UIntArray {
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
            state = hashRound(state, words[index], AdiTables.MAC_HASH_ROUND_CONSTANTS[index])
        }
        return uintArrayOf(
            state[0] - initial[0], state[1] xor initial[1], state[2] - initial[2],
            state[3] xor initial[3], state[4] + initial[4], state[5] xor initial[5],
            state[6] - initial[6], state[7] - initial[7],
        )
    }

    private fun hashWithPadding(message: ByteArray, compressFn: (UIntArray, ByteArray) -> UIntArray, initial: UIntArray): ByteArray {
        var state = initial.copyOf()
        val complete = message.size - message.size % 64
        var offset = 0
        while (offset < complete) {
            state = compressFn(state, message.copyOfRange(offset, offset + 64))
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
            state = compressFn(state, tail.copyOfRange(offset, offset + 64))
            offset += 64
        }
        val out = ByteArray(32)
        for ((index, word) in state.withIndex()) {
            for (j in 0 until 4) out[index * 4 + j] = ((word shr (24 - 8 * j)) and 0xFFu).toByte()
        }
        return out
    }

    fun macHash(message: ByteArray): ByteArray =
        hashWithPadding(message, ::compress, AdiTables.MAC_HASH_INITIAL.copyOf())

    fun deriveMacHashMaterial(seed: ByteArray, counter: UInt): List<ByteArray> {
        val seedHash = macHash(seed)
        return listOf(
            seedHash,
            macHash(AdiCore.expandArithmeticDigest(seedHash)),
            macHash(AdiCore.storeCounterMessage(seed, counter)),
        )
    }

    fun generateMacOtp(seed: ByteArray, counter: UInt, deviceKey: ByteArray): ByteArray =
        AdiCore.computeOtpMac(deriveMacHashMaterial(seed, counter), deviceKey)
}
