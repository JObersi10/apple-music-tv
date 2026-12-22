package com.applemusicktv.hiro

/** SAP session MAC key recovery + pair-sum preparation — port of sap_session.py. */
object SapSession {

    fun applyByteLinearMap(columns: ByteArray, value: Int): Int {
        var result = 0
        for (bit in 0 until 8) {
            if (((value shr bit) and 1) != 0) result = result xor (columns[bit].toInt() and 0xFF)
        }
        return result and 0xFF
    }

    fun aesMixColumns(block: ByteArray): ByteArray {
        val out = block.copyOf()
        for (base in 0 until 16 step 4) {
            val col = IntArray(4) { block[base + it].toInt() and 0xFF }
            for (row in 0 until 4) {
                out[base + row] = (AdiBackend.aesMultiply(col[row], 2) xor
                    AdiBackend.aesMultiply(col[(row + 1) % 4], 3) xor
                    col[(row + 2) % 4] xor col[(row + 3) % 4]).toByte()
            }
        }
        return out
    }

    data class MacRound(
        val wordColumns: List<ByteArray>, val pairColumns: List<ByteArray>, val constant: ByteArray,
    )

    data class MacParameters(val wordBias: ByteArray, val rounds: List<MacRound>)

    fun macParameters(constants: ByteArray = AdiTables.SAP_DECODER_CONSTANTS): MacParameters {
        require(constants.size >= 596) { "decoder constants are too short for MAC parameters" }
        var cursor = 48
        val wordBias = constants.copyOfRange(cursor, cursor + 4); cursor += 4
        val rounds = mutableListOf<MacRound>()
        repeat(8) {
            val wordColumns = (0 until 4).map { i -> constants.copyOfRange(cursor + 8 * i, cursor + 8 * i + 8) }
            cursor += 32
            val pairColumns = (0 until 4).map { i -> constants.copyOfRange(cursor + 8 * i, cursor + 8 * i + 8) }
            cursor += 32
            val constant = constants.copyOfRange(cursor, cursor + 4)
            cursor += 4
            rounds.add(MacRound(wordColumns, pairColumns, constant))
        }
        return MacParameters(wordBias, rounds)
    }

    fun macRawRoundWords(field: ByteArray, bias: ByteArray): ByteArray {
        require(field.size == 576) { "expected SAP MAC field576" }
        fun f(i: Int) = field[i].toInt() and 0xFF
        val result = ByteArray(144)
        for (roundIndex in 0 until 9) {
            for (word in 0 until 4) {
                for (byte in 0 until 4) {
                    val src = AdiTables.SAP_MAC_SOURCES[roundIndex * 4 + word]
                    result[16 * roundIndex + 4 * word + byte] = (f(src + byte) xor
                        f(208 + 4 * ((roundIndex + word) % 4) + byte) xor
                        (bias[byte].toInt() and 0xFF)).toByte()
                }
            }
        }
        return result
    }

    fun recoverMacKeyFromSecondWords(observed: List<ByteArray>): ByteArray {
        val second = Array(10) { ByteArray(4) }
        for ((index, word) in observed.withIndex()) {
            second[9 - index] = word.copyOf()
        }
        val first = Array(16) { ByteArray(4) }
        for (roundIndex in 3 until 10) {
            first[roundIndex] = ByteArray(4) { b ->
                ((second[roundIndex][b].toInt() and 0xFF) xor (second[roundIndex - 1][b].toInt() and 0xFF)).toByte()
            }
        }
        fun last(roundIndex: Int): ByteArray {
            fun f(i: Int) = first[roundIndex + 1][i].toInt() and 0xFF
            fun f0(i: Int) = first[roundIndex][i].toInt() and 0xFF
            val diff = IntArray(4) { f(it) xor f0(it) }
            return byteArrayOf(
                AdiTables.SAP_AES_INV_SBOX[diff[3]].toByte(),
                (AdiTables.SAP_AES_INV_SBOX[diff[0] xor (AdiTables.SAP_MAC_RCON[roundIndex + 1].toInt() and 0xFF)]).toByte(),
                AdiTables.SAP_AES_INV_SBOX[diff[1]].toByte(),
                AdiTables.SAP_AES_INV_SBOX[diff[2]].toByte(),
            )
        }
        val last3 = last(3); val last4 = last(4)
        val initial = ByteArray(16)
        for (byte in 0 until 4) {
            initial[byte] = first[4][byte]
            initial[4 + byte] = second[4][byte]
            initial[8 + byte] = ((last4[byte].toInt() and 0xFF) xor (last3[byte].toInt() and 0xFF)).toByte()
            initial[12 + byte] = last4[byte]
        }
        var current = initial
        for (roundIndex in 4 downTo 1) {
            val previous = ByteArray(16)
            fun c(i: Int) = current[i].toInt() and 0xFF
            for (byte in 4 until 16) previous[byte] = (c(byte) xor c(byte - 4)).toByte()
            fun p(i: Int) = previous[i].toInt() and 0xFF
            val transformed = intArrayOf(
                AdiTables.SAP_AES_SBOX[p(13)] xor (AdiTables.SAP_MAC_RCON[roundIndex].toInt() and 0xFF),
                AdiTables.SAP_AES_SBOX[p(14)], AdiTables.SAP_AES_SBOX[p(15)], AdiTables.SAP_AES_SBOX[p(12)])
            for (byte in 0 until 4) previous[byte] = (c(byte) xor transformed[byte]).toByte()
            current = previous
        }
        val schedule = AdiBackend.expandAes128Key(current)
        for ((index, word) in observed.withIndex()) {
            val expected = schedule[9 - index].copyOfRange(4, 8)
            require(word.contentEquals(expected)) {
                "prepared SAP material does not form an AES-128 key schedule"
            }
        }
        return current
    }

    fun recoverMacKey(field: ByteArray, preparedPool: ByteArray, parameters: MacParameters): ByteArray {
        require(preparedPool.size == 576) { "expected prepared SAP pool576" }
        val words = macRawRoundWords(field, parameters.wordBias)
        val observed = List(8) { ByteArray(4) }
        fun pp(i: Int) = preparedPool[i].toInt() and 0xFF
        for (roundIndex in 0 until 8) {
            val item = parameters.rounds[roundIndex]
            val transformed = ByteArray(4) { byte ->
                applyByteLinearMap(
                    item.wordColumns[byte],
                    words[16 * (8 - roundIndex) + 4 + byte].toInt() and 0xFF).toByte()
            }
            val mixed = aesMixColumns(transformed + ByteArray(12))
            for (byte in 0 until 4) {
                observed[roundIndex][byte] = ((mixed[byte].toInt() and 0xFF) xor
                    (item.constant[byte].toInt() and 0xFF)).toByte()
            }
            for (j in 0 until 4) {
                val address = AdiTables.SAP_MAC_OFFSETS[roundIndex] + 2 * AdiTables.SAP_MAC_PAIRS[j]
                val total = (pp(address) + pp(address + 1)) and 0xFF
                val row = AdiTables.SAP_MAC_ROWS[j]
                observed[roundIndex][row] = ((observed[roundIndex][row].toInt() and 0xFF) xor
                    applyByteLinearMap(item.pairColumns[j], total)).toByte()
            }
        }
        return recoverMacKeyFromSecondWords(observed)
    }

    fun macControlProgram(field: ByteArray): List<List<Int>> {
        require(field.size == 576) { "expected SAP MAC field576" }
        fun f(i: Int) = field[i].toInt() and 0xFF
        val program = List(16) { MutableList(11) { 0 } }
        val divisors = (0 until 3).map { d -> AdiTables.SAP_MAC_DIVISORS.slice(d * 4 until d * 4 + 4) }
        for (index in 0 until 44) {
            val source = if (index < 32) 224 + index else 192 + index - 32
            val value = f(source) xor f(48 + index % 16)
            for (digit in 0 until 4) {
                program[4 * (index % 4) + digit][index / 4] =
                    AdiTables.SAP_MAC_WIDTHS[(value % divisors[index / 16][digit]) and 3]
            }
        }
        var seed = (f(193) xor f(49)) and 15
        for (column in 0 until 11) {
            var cost = program.sumOf { it[column] }
            var row = seed
            while (cost > 32) {
                cost -= program[row][column] - 1
                program[row][column] = 1
                row = (row + 5) and 15
            }
        }
        return program
    }

    fun prepareMacPairSums(field: ByteArray, masks: ByteArray): ByteArray {
        require(masks.size == 2304) { "expected SAP pair masks2304" }
        fun f(i: Int) = field[i].toInt() and 0xFF
        val program = macControlProgram(field)
        val pool = ByteArray(576)
        for (stage in 0 until 9) {
            var cursor = 0
            for (row in 0 until 16) {
                val width = program[row][stage + 1]
                var value = 0x66
                for (byte in 0 until width) {
                    value = value xor f(AdiTables.SAP_PAIR_SOURCES[stage] + cursor + byte)
                    value = value xor (masks[256 * stage + 16 * row + ((cursor + byte) and 15)].toInt() and 0xFF)
                }
                pool[AdiTables.SAP_PAIR_OUTPUTS[stage] + 2 * AdiTables.SAP_PAIR_PERMUTATION[row] + 1] =
                    (value and 0xFF).toByte()
                cursor += width
            }
        }
        return pool
    }

    fun recoverMacKeyFromField(field: ByteArray, parameters: MacParameters, masks: ByteArray): ByteArray =
        recoverMacKey(field, prepareMacPairSums(field, masks), parameters)

    fun decodeSessionKeys(
        encodedMaterial: ByteArray,
        loader: SapCore.KeyMaterialParameters,
        positionMask: ByteArray,
        parameters: MacParameters,
        pairMasks: ByteArray,
        expectedNonce: ByteArray = ByteArray(0),
    ): Pair<ByteArray, ByteArray> {
        val logical = SapCore.decodeKeyMaterial(encodedMaterial, loader)
        val fields = SapCore.parseKeyMaterialFields(logical, positionMask)
        if (expectedNonce.isNotEmpty()) {
            require(expectedNonce.size == 16) { "expected SAP setup nonce16" }
            var difference = 0
            for (byte in 0 until 16) {
                difference = difference or
                    ((fields.finalField[byte].toInt() and 0xFF) xor (expectedNonce[byte].toInt() and 0xFF))
            }
            require(difference == 0) { "SAP reply does not match the setup nonce" }
        }
        val mac = recoverMacKeyFromField(fields.largeFields[1], parameters, pairMasks)
        return mac to fields.smallFields[2]
    }
}
