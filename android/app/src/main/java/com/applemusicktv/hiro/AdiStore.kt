package com.applemusicktv.hiro

/** Store secondary-state decoding + device-key extraction — port of adi_store.py. */
object AdiStore {

    val WORD_MASK: ByteArray = ByteArray(4) {
        AdiCore.xorshiftDecode(intArrayOf(0x7E, 0x20, 0xB9, 0x8B), 8, 0xC84575C4u)[it].toByte()
    }

    private fun linear(columns: ByteArray, value: Int): Int {
        var result = 0
        for (bit in 0 until 8) {
            if (((value shr bit) and 1) != 0) result = result xor (columns[bit].toInt() and 0xFF)
        }
        return result and 0xFF
    }

    data class AffineMap(val offset: Int, val basis: ByteArray) {
        fun apply(value: Int): Int = (offset xor linear(basis, value)) and 0xFF
    }

    fun decodeStoreSecondary(ciphertext: ByteArray): ByteArray {
        val parameters = Parameters.store().secondaryCipher
        require(ciphertext.isNotEmpty() && ciphertext.size % 16 == 0) {
            "store secondary input must be complete AES blocks"
        }
        var previous = parameters.iv
        val out = ByteArray(ciphertext.size)
        for (offset in ciphertext.indices step 16) {
            val block = ciphertext.copyOfRange(offset, offset + 16)
            val plaintext = AdiCore.aesBlockDecrypt(parameters.key, block)
            for (index in 0 until 16) {
                val value = (plaintext[index].toInt() and 0xFF) xor
                    (previous[index].toInt() and 0xFF) xor
                    (parameters.whitening[index].toInt() and 0xFF)
                out[offset + (index xor 3)] = parameters.outputMaps[index % 4].apply(value).toByte()
            }
            previous = block
        }
        return out
    }

    fun decodeStoreByteMaps(parameters: ByteArray): List<AffineMap> {
        require(parameters.size == 64) { "expected a 64-byte matrix block" }
        val maps = mutableListOf<AffineMap>()
        for (codec in 0 until 4) {
            val basis = when (codec) {
                0 -> AdiStoreTables.CODEC_BASIS_0.copyOf()
                1 -> AdiStoreTables.CODEC_BASIS_1.copyOf()
                2 -> AdiStoreTables.CODEC_BASIS_2.copyOf()
                else -> AdiStoreTables.CODEC_BASIS_3.copyOf()
            }
            for (col in 0 until 8) {
                val flat = codec * 8 + col
                val image = linear(
                    AdiStoreTables.CODEC_COLUMN_MAPS.copyOfRange(flat * 8, flat * 8 + 8),
                    parameters[AdiStoreTables.CODEC_SOURCES[flat]].toInt() and 0xFF)
                for (bit in 0 until 8) {
                    if (((AdiStoreTables.CODEC_ROW_MASKS[flat] shr bit) and 1) != 0) {
                        basis[bit] = ((basis[bit].toInt() and 0xFF) xor image).toByte()
                    }
                }
            }
            maps.add(AffineMap(AdiStoreTables.CODEC_OFFSETS[codec], basis))
        }
        return maps
    }

    fun decodeStoreDeviceKey(secondary: ByteArray): ByteArray {
        require(secondary.size == 272) { "expected a 272-byte store secondary block" }
        fun sec(i: Int) = secondary[i].toInt() and 0xFF
        val maps = decodeStoreByteMaps(secondary.copyOfRange(208, 272))
        val finalRoundKey = ByteArray(16)
        for (index in 0 until 16) {
            val position = 160 + index
            val encoded = (sec(position) xor sec(176 + position % 32) xor
                (WORD_MASK[index % 4].toInt() and 0xFF) xor
                (AdiTables.ADI_ENCODED_KEY_OFFSETS[index].toInt() and 0xFF)) and 0xFF
            val intermediate = linear(maps[index % 4].basis, encoded)
            finalRoundKey[index xor 3] = (linear(
                AdiStoreTables.KEY_OUTPUT_MAPS.copyOfRange(8 * (index % 4), 8 * (index % 4) + 8),
                intermediate) xor (AdiTables.ADI_DECODED_KEY_OFFSETS[index].toInt() and 0xFF)).toByte()
        }
        return AdiBackend.recoverAes128Key(finalRoundKey)
    }
}
