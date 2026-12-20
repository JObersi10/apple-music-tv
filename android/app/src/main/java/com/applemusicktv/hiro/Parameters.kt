package com.applemusicktv.hiro

/** Binary algorithm-parameter decoders + cached state/store parameters — port of parameters.py. */
object Parameters {

    class Reader(val data: ByteArray) {
        var cursor: Int = 0
            private set

        fun byte(): Int {
            check(cursor < data.size) { "truncated algorithm parameters" }
            return data[cursor++].toInt() and 0xFF
        }

        fun word(): Int {
            var value = 0
            repeat(4) { value = (value shl 8) or byte() }
            return value
        }

        fun read(size: Int): ByteArray {
            check(size <= data.size - cursor) { "truncated algorithm parameters" }
            val v = data.copyOfRange(cursor, cursor + size)
            cursor += size
            return v
        }
    }

    data class BodyKey(val programKey: ByteArray, val inputWhitening: ByteArray, val outputWhitening: ByteArray)
    data class Schema(val fieldMask: ByteArray, val outerTag: Int, val recordTags: List<Int>)
    data class SeedCipher(val key: ByteArray, val iv: ByteArray)
    data class LinearMap(val basis: ByteArray) {
        fun apply(value: Int): Int {
            var result = 0
            for (bit in 0 until 8) if ((value shr bit) and 1 == 1) result = result xor (basis[bit].toInt() and 0xFF)
            return result and 0xFF
        }
    }
    data class SecondaryCipher(
        val key: ByteArray, val iv: ByteArray, val whitening: ByteArray, val outputMaps: List<LinearMap>,
    )
    data class MixedKey(val sources: List<ByteArray>, val offsets: ByteArray, val mappedSources: LinearMap)
    data class StateParameters(
        val bodyKey: BodyKey, val schema: Schema, val seedCipher: SeedCipher,
        val secondaryCipher: SecondaryCipher, val mixedKey: MixedKey,
    )
    data class StoreParameters(
        val bodyKey: BodyKey, val schema: Schema, val seedCipher: SeedCipher,
        val secondaryCipher: SecondaryCipher,
    )

    private fun readBodyKey(r: Reader) = BodyKey(r.read(16), r.read(16), r.read(16))

    private fun readSchema(r: Reader): Schema {
        val fieldMask = r.read(16)
        val outerTag = r.word()
        val recordTags = List(6) { r.word() }
        return Schema(fieldMask, outerTag, recordTags)
    }

    private fun readSecondaryCipher(r: Reader): SecondaryCipher {
        val key = r.read(16); val iv = r.read(16); val whitening = r.read(16)
        val maps = List(4) { LinearMap(r.read(8)) }
        return SecondaryCipher(key, iv, whitening, maps)
    }

    private fun readState(): StateParameters {
        val r = Reader(AdiTables.ADI_STATE_DATA)
        val bodyKey = readBodyKey(r)
        val schema = readSchema(r)
        val seedCipher = SeedCipher(r.read(16), r.read(16))
        val secondary = readSecondaryCipher(r)
        val sources = List(16) { r.read(3) }
        val offsets = r.read(16)
        val mapped = LinearMap(r.read(8))
        require(r.cursor == r.data.size) { "state parameters have ${r.data.size - r.cursor} unread bytes" }
        return StateParameters(bodyKey, schema, seedCipher, secondary, MixedKey(sources, offsets, mapped))
    }

    private fun readStore(state: StateParameters): StoreParameters {
        val r = Reader(AdiTables.ADI_STORE_DATA)
        val secondary = readSecondaryCipher(r)
        require(r.cursor == r.data.size) { "store parameters have unread bytes" }
        return StoreParameters(state.bodyKey, state.schema, state.seedCipher, secondary)
    }

    private var cachedState: StateParameters? = null
    private var cachedStore: StoreParameters? = null

    fun state(): StateParameters = cachedState ?: readState().also { cachedState = it }
    fun store(): StoreParameters = cachedStore ?: readStore(state()).also { cachedStore = it }
}
