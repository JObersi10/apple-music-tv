package com.applemusicktv.hiro

/** SAP key-material stream unmasking, block decryption, field parsing — port of sap_core.py. */
object SapCore {

    data class KeyStreamState(val first: UInt, val second: UInt, val third: UInt, val fourth: UInt)

    fun initialState(): KeyStreamState = AdiTables.SAP_INITIAL_KEY_STREAM.let {
        KeyStreamState(it[0], it[1], it[2], it[3])
    }

    fun decodeKeyStreamByte(state: KeyStreamState, value: Int): Pair<Int, KeyStreamState> {
        val (a, b, c, d) = state
        val v = value.toUInt()
        val mixed = a + v * AdiTables.SAP_KEY_STREAM_COEFFICIENTS[0] + AdiTables.SAP_KEY_STREAM_COEFFICIENTS[1]
        val reduced = mixed xor (mixed % 257u)
        val combined = reduced + b - c
        val feedback = (combined xor d) + AdiTables.SAP_KEY_STREAM_COEFFICIENTS[2]
        val first = ((b + feedback + c - (d xor feedback)) xor AdiTables.SAP_KEY_STREAM_COEFFICIENTS[3])
        val output = ((value.toUInt() xor a) and 0xFFu).toInt()
        return output to KeyStreamState(
            first = first,
            second = (b + feedback) xor first,
            third = (c xor feedback) - first,
            fourth = (d xor feedback) - first,
        )
    }

    fun unmaskKeyMaterial(data: ByteArray): ByteArray {
        require(data.size == 1248) { "expected a 1248-byte SAP key-material block" }
        val mask = AdiTables.SAP_KEY_MATERIAL_MASK
        return ByteArray(data.size) { i ->
            ((data[i].toInt() and 0xFF) xor (mask[i % mask.size].toInt() and 0xFF)).toByte()
        }
    }

    data class KeyMaterialParameters(
        val key: ByteArray, val iv: ByteArray, val inputMask: ByteArray, val outputMask: ByteArray,
    )

    fun decodeKeyMaterialBlocks(data: ByteArray, parameters: KeyMaterialParameters): ByteArray {
        require(data.size == 1248) { "expected a 1248-byte SAP key-material block" }
        var state = initialState()
        var previous = parameters.iv
        val out = ByteArray(data.size)
        var offset = 0
        while (offset < data.size) {
            val ciphertext = ByteArray(16)
            for (byte in 0 until 16) {
                val decoded = ((data[offset + byte].toInt() and 0xFF) xor state.first.toInt()) and 0xFF
                val decodedOut = decodeKeyStreamByte(state, decoded)
                state = decodedOut.second
                ciphertext[byte] = (decoded xor (parameters.inputMask[byte].toInt() and 0xFF)).toByte()
            }
            val plaintext = AdiCore.aesBlockDecrypt(parameters.key, ciphertext)
            for (byte in 0 until 16) {
                out[offset + byte] = ((plaintext[byte].toInt() and 0xFF) xor
                    (previous[byte].toInt() and 0xFF) xor
                    (parameters.outputMask[byte].toInt() and 0xFF)).toByte()
            }
            previous = ciphertext
            offset += 16
        }
        return out
    }

    fun decodeKeyMaterial(data: ByteArray, parameters: KeyMaterialParameters): ByteArray {
        val unmasked = unmaskKeyMaterial(data)
        var state = initialState()
        val staged = ByteArray(unmasked.size)
        for ((index, byte) in unmasked.withIndex()) {
            val (output, next) = decodeKeyStreamByte(state, byte.toInt() and 0xFF)
            staged[index] = output.toByte()
            state = next
        }
        return decodeKeyMaterialBlocks(staged, parameters)
    }

    data class KeyMaterialFields(
        val smallFields: List<ByteArray>, val largeFields: List<ByteArray>, val finalField: ByteArray,
    )

    fun parseKeyMaterialFields(material: ByteArray, positionMask: ByteArray): KeyMaterialFields {
        require(material.size == 1248) { "expected a 1248-byte SAP key-material block" }
        var offset = 0
        fun readByte(): Int {
            val value = (material[offset].toInt() and 0xFF) xor (positionMask[offset % 16].toInt() and 0xFF)
            offset++
            return value
        }
        fun readField(size: Int): ByteArray {
            var length = 0
            repeat(4) { length = (length shl 8) or readByte() }
            require(length == size) { "unexpected SAP material field length $length" }
            return ByteArray(size) { readByte().toByte() }
        }
        val small = List(3) { readField(16) }
        val large = List(2) { readField(576) }
        val final = readField(16)
        while (offset < material.size) {
            require(readByte() == 0) { "SAP material tail is not zero padded" }
        }
        return KeyMaterialFields(small, large, final)
    }
}
