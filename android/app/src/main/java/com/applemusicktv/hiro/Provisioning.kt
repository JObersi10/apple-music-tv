package com.applemusicktv.hiro

/** ADI provisioning response-key decoding + PTM packet decryption — port of provisioning.py. */
object Provisioning {

    val PTM_LENGTHS = intArrayOf(311, 375, 487, 503)
    const val PTM_MARKER: UInt = 0xED9281D8u

    data class MatrixColumn(val sourceByte: Int, val rowMask: Int, val columnMap: ByteArray)
    data class MatrixCodec(val offset: Int, val basisOffset: ByteArray, val columns: List<MatrixColumn>)
    data class ResponseKeyParameters(
        val inputMatrixCodecs: List<MatrixCodec>,
        val encodedKeyMaps: List<ByteArray>,
        val decodedKeyMaps: List<ByteArray>,
        val roundKeyMasks: ByteArray,
    )
    data class SpimParameters(val key: ByteArray, val iv: ByteArray)
    data class EndParameters(
        val spim: SpimParameters, val responseKey: ResponseKeyParameters, val keyDerivationKey: ByteArray,
    )
    data class EndPacketParameters(val payload: EndParameters, val authenticationKey: ByteArray)

    fun applyLinear(basis: ByteArray, value: Int): Int {
        var result = 0
        for (bit in 0 until 8) {
            if (((value shr bit) and 1) != 0) result = result xor (basis[bit].toInt() and 0xFF)
        }
        return result and 0xFF
    }

    fun invertProvisioningByteMap(basis: ByteArray): ByteArray {
        require(basis.size == 8) { "a byte linear map needs eight columns" }
        val rows = IntArray(8) { row ->
            var value = 1 shl (8 + row)
            for (column in 0 until 8) {
                if (((basis[column].toInt() and 0xFF) shr row and 1) != 0) value = value or (1 shl column)
            }
            value
        }
        for (column in 0 until 8) {
            var pivot = column
            while (pivot < 8 && ((rows[pivot] shr column) and 1) == 0) pivot++
            require(pivot < 8) { "the linear map is singular" }
            val tmp = rows[column]; rows[column] = rows[pivot]; rows[pivot] = tmp
            for (row in 0 until 8) {
                if (row != column && ((rows[row] shr column) and 1) != 0) rows[row] = rows[row] xor rows[column]
            }
        }
        val inverse = ByteArray(8)
        for (column in 0 until 8) {
            for (row in 0 until 8) {
                if (((rows[row] shr (8 + column)) and 1) != 0) inverse[column] = (inverse[column].toInt() or (1 shl row)).toByte()
            }
        }
        return inverse
    }

    fun decodeResponseInputMatrices(encoded: ByteArray, parameters: ResponseKeyParameters): List<ByteArray> {
        require(encoded.size == 64) { "expected a 64-byte matrix block" }
        val result = mutableListOf<ByteArray>()
        for (codec in parameters.inputMatrixCodecs) {
            val basis = codec.basisOffset.copyOf()
            for (column in codec.columns) {
                require(column.sourceByte < encoded.size) { "SPIM matrix codec has an invalid source byte" }
                val image = applyLinear(column.columnMap, encoded[column.sourceByte].toInt() and 0xFF)
                for (bit in 0 until 8) {
                    if (((column.rowMask shr bit) and 1) != 0) {
                        basis[bit] = ((basis[bit].toInt() and 0xFF) xor image).toByte()
                    }
                }
            }
            result.add(basis)
        }
        return result
    }

    fun decodeResponseRoundKeys(material: ByteArray, parameters: ResponseKeyParameters): List<ByteArray> {
        require(material.size == 240) { "expected 240 bytes of SPIM response material" }
        val matrices = decodeResponseInputMatrices(material.copyOfRange(176, 240), parameters)
        val inverses = matrices.map { invertProvisioningByteMap(it) }
        val schedule = Array(11) { ByteArray(16) }
        for (position in parameters.roundKeyMasks.indices) {
            val row = position % 4
            val encoded = applyLinear(
                parameters.encodedKeyMaps[row],
                material[position].toInt() and 0xFF) xor (parameters.roundKeyMasks[position].toInt() and 0xFF)
            val decoded = applyLinear(inverses[row], encoded and 0xFF)
            schedule[position / 16][position % 16] = applyLinear(parameters.decodedKeyMaps[row], decoded).toByte()
        }
        val roundKeys = schedule.toList()
        val expanded = AdiBackend.expandAes128Key(roundKeys[0])
        require(roundKeys.zip(expanded).all { (a, b) -> a.contentEquals(b) }) {
            "SPIM response round keys do not form an AES-128 schedule"
        }
        return roundKeys
    }

    fun decodeResponseKey(material: ByteArray, parameters: ResponseKeyParameters): ByteArray =
        decodeResponseRoundKeys(material, parameters)[0]

    fun decodeSpimMaterial(ciphertext: ByteArray, parameters: SpimParameters): ByteArray {
        require(ciphertext.size == 240) { "expected 240 SPIM ciphertext bytes" }
        var previous = parameters.iv
        val out = ByteArray(240)
        for (offset in 0 until 240 step 16) {
            val block = ciphertext.copyOfRange(offset, offset + 16)
            val plaintext = AdiCore.aesBlockDecrypt(parameters.key, block)
            for (index in 0 until 16) {
                out[offset + index] = ((plaintext[index].toInt() and 0xFF) xor
                    (previous[index].toInt() and 0xFF)).toByte()
            }
            previous = block
        }
        return out
    }

    fun deriveEndPayloadKey(spimCiphertext: ByteArray, trustKey: ByteArray, parameters: EndParameters): ByteArray {
        val material = decodeSpimMaterial(spimCiphertext, parameters.spim)
        val responseKey = decodeResponseKey(material, parameters.responseKey)
        val intermediate = AdiCore.aesBlockEncrypt(responseKey, trustKey)
        return AdiCore.aesBlockEncrypt(parameters.keyDerivationKey, intermediate)
    }

    fun readEndWord(data: ByteArray, offset: Int = 0): UInt {
        var v = 0u
        for (i in 0 until 4) v = (v shl 8) or (data[offset + i].toInt() and 0xFF).toUInt()
        return v
    }

    fun transformEndDigest(digest: ByteArray, key: ByteArray): ByteArray {
        require(digest.size == 20) { "digest must be 20 bytes" }
        return AdiCore.aesBlockEncrypt(key, digest.copyOfRange(0, 16)) + digest.copyOfRange(16, 20)
    }

    fun hasEndPacketFormat(packet: ByteArray): Boolean {
        if (packet.size !in PTM_LENGTHS) return false
        val version = readEndWord(packet, 0)
        val payloadSize = readEndWord(packet, 20)
        val marker = readEndWord(packet, packet.size - 31)
        return version == 4u && payloadSize == (packet.size - 55).toUInt() && marker == PTM_MARKER
    }

    fun computeEndPacketTag(packet: ByteArray, key: ByteArray): ByteArray {
        require(packet.size in PTM_LENGTHS) { "unsupported PTM version-4 packet length" }
        val body = packet.copyOfRange(4, packet.size - 27)
        return transformEndDigest(Crypto.sha1(body), key)
    }

    fun verifyEndPacket(packet: ByteArray, key: ByteArray): Boolean {
        if (!hasEndPacketFormat(packet)) return false
        val expected = computeEndPacketTag(packet, key)
        var difference = 0
        val start = packet.size - 27
        for (index in expected.indices) {
            if (start + index >= packet.size) return false
            difference = difference or
                ((expected[index].toInt() and 0xFF) xor (packet[start + index].toInt() and 0xFF))
        }
        return difference == 0
    }

    fun decryptAuthenticatedEndPacket(
        spimCiphertext: ByteArray, packet: ByteArray, trustKey: ByteArray,
        parameters: EndPacketParameters,
    ): ByteArray {
        require(verifyEndPacket(packet, parameters.authenticationKey)) {
            "PTM packet framing or authentication is invalid"
        }
        val key = deriveEndPayloadKey(spimCiphertext, trustKey, parameters.payload)
        var previous = packet.copyOfRange(4, 20)
        val size = packet.size - 55
        val out = ByteArray(size)
        for (offset in 0 until size step 16) {
            val block = packet.copyOfRange(24 + offset, minOf(24 + offset + 16, packet.size))
            val plaintext = AdiCore.aesBlockDecrypt(key, block)
            for (index in 0 until minOf(16, size - offset)) {
                out[offset + index] = ((plaintext[index].toInt() and 0xFF) xor
                    (previous[index].toInt() and 0xFF)).toByte()
            }
            previous = block
        }
        return out
    }
}
