package com.applemusicktv.hiro

/**
 * Android GrandSlam 384-byte opaque state decoding + device-key recovery —
 * port of hiro/auth/adi_device.py.
 */
object AdiDevice {

    data class SecondaryCipherParameters(
        val key: ByteArray, val iv: ByteArray, val whitening: ByteArray,
        val outputMaps: List<ByteArray>,
    ) {
        fun apply(index: Int, value: Int): Int {
            val columns = outputMaps[index % 4]
            var result = 0
            for (bit in 0 until 8) {
                if (((value shr bit) and 1) != 0) result = result xor (columns[bit].toInt() and 0xFF)
            }
            return result and 0xFF
        }
    }

    fun androidSecondaryParameters(data: ByteArray = AdiTables.ANDROID_SECONDARY): SecondaryCipherParameters {
        require(data.size == 80) { "expected the 80-byte android secondary cipher block" }
        return SecondaryCipherParameters(
            key = data.copyOfRange(0, 16), iv = data.copyOfRange(16, 32),
            whitening = data.copyOfRange(32, 48),
            outputMaps = (0 until 4).map { data.copyOfRange(48 + 8 * it, 48 + 8 * it + 8) },
        )
    }

    fun decodeGsaSecondary(ciphertext: ByteArray, parameters: SecondaryCipherParameters): ByteArray {
        require(ciphertext.isNotEmpty() && ciphertext.size % 16 == 0) {
            "secondary cipher input must be complete AES blocks"
        }
        var previous = parameters.iv
        val out = ByteArray(ciphertext.size)
        var offset = 0
        while (offset < ciphertext.size) {
            val block = ciphertext.copyOfRange(offset, offset + 16)
            val plaintext = AdiCore.aesBlockDecrypt(parameters.key, block)
            for (index in 0 until 16) {
                val value = (plaintext[index].toInt() and 0xFF) xor
                    (previous[index].toInt() and 0xFF) xor
                    (parameters.whitening[index].toInt() and 0xFF)
                out[offset + index] = parameters.apply(index, value).toByte()
            }
            previous = block
            offset += 16
        }
        return out
    }

    private fun linear(columns: ByteArray, value: Int): Int {
        var result = 0
        for (bit in 0 until 8) {
            if (((value shr bit) and 1) != 0) result = result xor (columns[bit].toInt() and 0xFF)
        }
        return result and 0xFF
    }

    fun mixAndroidKeyState(state: ByteArray): ByteArray {
        require(state.size == 384) { "expected a 384-byte android opaque state" }
        val value = IntArray(384) { (state[it].toInt() and 0xFF) xor 0x46 }
        var feedback = (value[378] + value[286] + value[106] + value[93]) and 0xFF
        value[74] = (value[74] - feedback) and 0xFF
        for (destination in AdiTables.ANDROID_MIXING_POSITIONS) {
            var current = value[destination]
            when (feedback and 3) {
                0 -> current = (current + feedback) and 0xFF
                1 -> current = (current - feedback) and 0xFF
                2 -> current = current xor feedback
            }
            value[destination] = current
            feedback = ((feedback xor current) + 0x1B) and 0xFF
        }
        return ByteArray(384) { (value[it] xor 0x46).toByte() }
    }

    fun decodeAndroidFinalRoundKey(mixedState: ByteArray): ByteArray {
        require(mixedState.size == 384) { "expected a 384-byte mixed state" }
        val key = AdiTables.ANDROID_KEY_OFFSETS.copyOf()
        val stride = AdiTables.ANDROID_KEY_SOURCES.size / 16
        fun ms(i: Int) = mixedState[i].toInt() and 0xFF
        for (index in 0 until 16) {
            val base = stride * index
            val s0 = AdiTables.ANDROID_KEY_SOURCES[base]
            val s1 = AdiTables.ANDROID_KEY_SOURCES[base + 1]
            val s2 = AdiTables.ANDROID_KEY_SOURCES[base + 2]
            key[index] = ((key[index].toInt() and 0xFF) xor ms(s0) xor
                linear(AdiTables.ANDROID_KEY_MAP, ms(s1) xor ms(s2))).toByte()
        }
        return key
    }

    fun decodeAndroidDeviceKey(opaqueState: ByteArray): ByteArray {
        require(opaqueState.size == 384) { "expected a 384-byte android opaque state" }
        val decoded = decodeGsaSecondary(opaqueState, androidSecondaryParameters())
        val mixed = mixAndroidKeyState(decoded)
        return AdiBackend.recoverAes128Key(decodeAndroidFinalRoundKey(mixed))
    }
}
