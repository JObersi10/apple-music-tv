package com.applemusicktv.hiro

import java.security.MessageDigest
import java.security.SecureRandom

/** Windows GrandSlam (208-byte) device key + GSA hash/OTP — port of adi_windows.py. */
object AdiWindows {

    fun rotr32(value: UInt, shift: Int): UInt =
        (value shr shift) or (value shl (32 - shift))

    fun decodeWindowsSecondary(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size == 208) { "expected a 208-byte windows secondary state" }
        val params = Parameters.state().secondaryCipher
        var previous = params.iv
        val out = ByteArray(ciphertext.size)
        for (offset in ciphertext.indices step 16) {
            val block = ciphertext.copyOfRange(offset, offset + 16)
            val plaintext = AdiCore.aesBlockDecrypt(params.key, block)
            for (index in 0 until 16) {
                val value = (plaintext[index].toInt() and 0xFF) xor
                    (previous[index].toInt() and 0xFF) xor
                    (params.whitening[index].toInt() and 0xFF)
                out[offset + index] = params.outputMaps[index % 4].apply(value).toByte()
            }
            previous = block
        }
        return out
    }

    fun mixWindowsKeyState(state: ByteArray): ByteArray {
        require(state.size == 208) { "expected a 208-byte windows state" }
        val value = IntArray(208) { (state[it].toInt() and 0xFF) xor 5 }
        var feedback = (value[207] + value[147] + value[8] + value[123]) and 0xFF
        value[31] = (value[31] - feedback) and 0xFF
        for (destination in AdiWindowsTables.MIX_POSITIONS) {
            var current = value[destination]
            when (feedback and 7) {
                3 -> current = (current - feedback) and 0xFF
                5 -> current = (current + feedback) and 0xFF
                6, 7 -> current = current xor feedback
            }
            value[destination] = current
            feedback = ((feedback xor current) + 0x6E) and 0xFF
        }
        return ByteArray(208) { (value[it] xor 5).toByte() }
    }

    fun decodeWindowsFinalRoundKey(mixedState: ByteArray): ByteArray {
        require(mixedState.size == 208) { "expected a 208-byte mixed windows state" }
        val mixedKey = Parameters.state().mixedKey
        fun ms(i: Int) = mixedState[i].toInt() and 0xFF
        val roundKey = ByteArray(16)
        for (index in 0 until 16) {
            val sources = mixedKey.sources[index]
            require(sources.all { (it.toInt() and 0xFF) < 208 }) {
                "windows key source exceeds the 208-byte state"
            }
            val s = sources.map { it.toInt() and 0xFF }
            val mapped = ms(s[1]) xor ms(s[2])
            roundKey[index] = ((mixedKey.offsets[index].toInt() and 0xFF) xor ms(s[0]) xor
                mixedKey.mappedSources.apply(mapped)).toByte()
        }
        return roundKey
    }

    fun decodeWindowsDeviceKey(opaqueState: ByteArray): ByteArray {
        val decoded = decodeWindowsSecondary(opaqueState)
        val mixed = mixWindowsKeyState(decoded)
        return AdiBackend.recoverAes128Key(decodeWindowsFinalRoundKey(mixed))
    }

    private fun hashRound(state: UIntArray, message: UInt, constant: UInt): UIntArray {
        val a = state[0]; val b = state[1]; val c = state[2]; val d = state[3]
        val e = state[4]; val f = state[5]; val g = state[6]; val h = state[7]
        val sigmaA = (rotr32(a, 2) + rotr32(a, 13)) - rotr32(a, 22)
        val mixedAbc = ((a xor b) - (a xor c)) - b - c
        val sigmaE = ((rotr32(e, 6) - rotr32(e, 11))) xor rotr32(e, 25)
        val mixedEfg = (((f + e) xor e) xor g) + g
        val first = ((h + sigmaE - mixedEfg + constant)) xor message
        val second = sigmaA xor mixedAbc
        return uintArrayOf(first + second, a, b, c, d + first, e, f, g)
    }

    private fun scheduleWord(oldest: UInt, fifteen: UInt, seven: UInt, two: UInt): UInt {
        val first = (rotr32(fifteen, 7) - rotr32(fifteen, 18)) - (fifteen shr 3)
        val second = (rotr32(two, 17) xor rotr32(two, 19)) + (two shr 10)
        return (first - second - seven) xor oldest
    }

    private fun compress(initial: UIntArray, block: ByteArray): UIntArray {
        require(block.size == 64) { "windows GSA hash block must be 64 bytes" }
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
            state = hashRound(state, words[index], AdiWindowsTables.HASH_ROUND_CONSTANTS[index])
        }
        return uintArrayOf(
            state[0] - initial[0], state[1] + initial[1], state[2] xor initial[2],
            state[3] xor initial[3], state[4] - initial[4], state[5] - initial[5],
            state[6] - initial[6], state[7] + initial[7],
        )
    }

    fun windowsGsaHash(message: ByteArray): ByteArray {
        var state = AdiWindowsTables.HASH_INITIAL.copyOf()
        val complete = message.size - message.size % 64
        var offset = 0
        while (offset < complete) {
            state = compress(state, message.copyOfRange(offset, offset + 64))
            offset += 64
        }
        val remaining = message.size - complete
        val paddedSize = if (remaining < 56) 64 else 128
        val tail = ByteArray(paddedSize)
        message.copyInto(tail, 0, complete, message.size)
        tail[remaining] = 0x80.toByte()
        val bitLength = message.size.toLong() * 8
        for (byte in 0 until 8) {
            tail[paddedSize - 1 - byte] = ((bitLength shr (byte * 8)) and 0xFF).toByte()
        }
        offset = 0
        while (offset < paddedSize) {
            state = compress(state, tail.copyOfRange(offset, offset + 64))
            offset += 64
        }
        val out = ByteArray(32)
        for ((index, word) in state.withIndex()) {
            for (j in 0 until 4) out[index * 4 + j] = ((word shr (24 - 8 * j)) and 0xFFu).toByte()
        }
        return out
    }

    fun deriveWindowsHashMaterial(seed: ByteArray, counter: UInt): List<ByteArray> {
        val seedHash = windowsGsaHash(seed)
        return listOf(
            seedHash,
            windowsGsaHash(AdiCore.expandArithmeticDigest(seedHash)),
            windowsGsaHash(AdiCore.storeCounterMessage(seed, counter)),
        )
    }

    fun generateWindowsOtp(seed: ByteArray, counter: UInt, deviceKey: ByteArray): ByteArray =
        AdiCore.computeOtpMac(deriveWindowsHashMaterial(seed, counter), deviceKey)

    fun windowsMachineGuid(seed: ByteArray? = null): String {
        val raw = if (seed != null) MessageDigest.getInstance("SHA-256").digest(seed).copyOf(28)
            else ByteArray(28).also { SecureRandom().nextBytes(it) }
        return (0 until 28 step 4).joinToString(".") { off ->
            Crypto.bytesToHex(raw.copyOfRange(off, off + 4)).uppercase()
        }
    }
}
