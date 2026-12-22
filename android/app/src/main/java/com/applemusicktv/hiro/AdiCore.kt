package com.applemusicktv.hiro

import java.util.Base64

/**
 * Android ADI core: custom hash + OTP MAC — port of hiro/auth/adi_core.py.
 * All word arithmetic is UInt (wraps mod 2^32 like Python's masked ints).
 */
object AdiCore {

    fun rotr32(value: UInt, count: Int): UInt =
        (value shr count) or (value shl (32 - count))

    fun xorshiftDecode(values: IntArray, width: Int, seed: UInt): IntArray {
        var state = seed
        val mask = (1u shl width) - 1u
        val out = IntArray(values.size)
        for ((i, value) in values.withIndex()) {
            state = state xor (state shl 13)
            state = state xor (state shr 17)
            state = state xor (state shl 5)
            out[i] = ((value.toUInt() xor (state and mask)) and mask).toInt()
        }
        return out
    }

    fun aesBlockEncrypt(key: ByteArray, block: ByteArray): ByteArray =
        Crypto.ecbEncrypt(key, block)

    fun aesBlockDecrypt(key: ByteArray, block: ByteArray): ByteArray =
        Crypto.ecbDecrypt(key, block)

    private fun hashRound(state: UIntArray, message: UInt, constant: UInt): UIntArray {
        val a = state[0]; val b = state[1]; val c = state[2]; val d = state[3]
        val e = state[4]; val f = state[5]; val g = state[6]; val h = state[7]
        val sigmaE = rotr32(e, 25) - rotr32(e, 6) - rotr32(e, 11)
        val mixedEfg = ((e + g) xor (e + f)) xor g
        val first = h + sigmaE + mixedEfg + message + constant
        val sigmaA = (rotr32(a, 2) - rotr32(a, 13)) xor rotr32(a, 22)
        val mixedAbc = (b xor c) + ((a xor b) xor (a + c))
        val second = sigmaA xor mixedAbc
        return uintArrayOf(first + second, a, b, c, d + first, e, f, g)
    }

    private fun scheduleWord(oldest: UInt, fifteen: UInt, seven: UInt, two: UInt): UInt {
        val first = ((rotr32(fifteen, 7) xor rotr32(fifteen, 18)) + (fifteen shr 3))
        val second = ((rotr32(two, 17) - rotr32(two, 19)) xor (two shr 10))
        return (first xor seven xor second) - oldest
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
            state = hashRound(state, words[index], AdiTables.ANDROID_ROUND_CONSTANTS[index])
        }
        return uintArrayOf(
            state[0] - initial[0], state[1] + initial[1], state[2] + initial[2],
            state[3] + initial[3], state[4] xor initial[4], state[5] - initial[5],
            state[6] + initial[6], state[7] xor initial[7],
        )
    }

    fun androidHash(message: ByteArray): ByteArray {
        var state = AdiTables.ANDROID_INITIAL.copyOf()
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
        val digest = ByteArray(32)
        for ((index, word) in state.withIndex()) {
            for (j in 0 until 4) {
                digest[index * 4 + j] = ((word shr (24 - 8 * j)) and 0xFFu).toByte()
            }
        }
        return digest
    }

    fun expandArithmeticDigest(digest: ByteArray): ByteArray {
        val out = ByteArray(64)
        val size = digest.size
        for (index in 0 until 64) {
            val left = (5 * index + 7) % size
            val right = (5 * index * index + 9) % size
            val adjusted = (digest[right].toInt() and 0xFF) + 42 and 0xFF
            out[index] = ((digest[left].toInt() and 0xFF) xor adjusted).toByte()
        }
        return out
    }

    val COUNTER_MODULI: UIntArray = uintArrayOf(
        1000001393u, 2524101529u, 69541079u, 878525863u)

    fun storeCounterMessage(seed: ByteArray, counter: UInt): ByteArray {
        val message = ByteArray(55)
        for ((index, modulus) in COUNTER_MODULI.withIndex()) {
            val remainder = counter % modulus
            message[index * 2] = ((remainder shr 8) and 0xFFu).toByte()
            message[index * 2 + 1] = (remainder and 0xFFu).toByte()
        }
        var rolling = 0x6B532D89u
        for (index in 0 until seed.size * 3) {
            val destination = (index + 7) % 55
            val mixed = (((rolling xor 0x1Au) and 0xFFu) +
                (seed[(index * 2 + 1) % seed.size].toInt() and 0xFF).toUInt()) and 0xFFu
            message[destination] = (message[destination].toInt() and 0xFF xor mixed.toInt()).toByte()
            rolling = rolling xor (message[destination].toInt() and 0xFF).toUInt() * 0x5D809044u
        }
        return message
    }

    fun computeOtpMac(hashes: List<ByteArray>, deviceKey: ByteArray): ByteArray {
        require(deviceKey.size == 16) { "device key must be 16 bytes" }
        var state = ByteArray(16)
        for (digest in hashes) {
            var offset = 0
            while (offset < digest.size) {
                val block = digest.copyOfRange(offset, minOf(offset + 16, digest.size))
                val xored = ByteArray(16) { i ->
                    ((state[i].toInt() and 0xFF) xor (block[i].toInt() and 0xFF)).toByte()
                }
                state = aesBlockEncrypt(deviceKey, xored)
                offset += 16
            }
        }
        return state
    }

    fun deriveAndroidHashMaterial(seed: ByteArray, counter: UInt): List<ByteArray> {
        val seedHash = androidHash(seed)
        return listOf(
            seedHash,
            androidHash(expandArithmeticDigest(seedHash)),
            androidHash(storeCounterMessage(seed, counter)),
        )
    }

    fun generateAndroidOtp(seed: ByteArray, counter: UInt, deviceKey: ByteArray): ByteArray =
        computeOtpMac(deriveAndroidHashMaterial(seed, counter), deviceKey)

    fun otpEnvelope(payload: ByteArray, grandslam: Boolean, platform: Int): ByteArray {
        var body = byteArrayOf(0, 0, 0, (if (grandslam) 5 else 4).toByte(), 0, 0, 0, 16) + payload
        if (grandslam) body += byteArrayOf(0, 0, 0, (platform and 0xFF).toByte())
        return body
    }

    fun otpHeader(payload: ByteArray, grandslam: Boolean = false, platform: Int = 4): String =
        Base64.getEncoder().encodeToString(otpEnvelope(payload, grandslam, platform))

    fun machineIdHeader(machineId: ByteArray): String =
        Base64.getEncoder().encodeToString(machineId)

    fun timeCounter(seconds: Long): UInt {
        require(seconds >= 0 && seconds / 30 <= 0xFFFFFFFFL) { "time is outside the supported OTP counter range" }
        return (seconds / 30).toUInt()
    }
}
