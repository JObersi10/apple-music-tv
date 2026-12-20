package com.applemusicktv.hiro

import java.math.BigInteger

/**
 * CPython-compatible `random.Random(seed)` — MT19937 with init_by_array
 * seeding and getrandbits word assembly, so seeded SPC generation matches
 * the Python toolkit byte-for-byte. Implements [Tllv.Rng].
 */
class PyRandom(seed: BigInteger) : Tllv.Rng {

    constructor(seed: Long) : this(BigInteger.valueOf(seed))
    constructor(seed: Int) : this(BigInteger.valueOf(seed.toLong()))

    private val mt = UIntArray(624)
    private var index: Int = 624

    init {
        val key = seedToKey(seed.abs())
        initByArray(key)
    }

    private fun seedToKey(absSeed: BigInteger): UIntArray {
        if (absSeed == BigInteger.ZERO) return uintArrayOf(0u)
        val words = mutableListOf<UInt>()
        var v = absSeed
        while (v > BigInteger.ZERO) {
            words.add(v.and(BigInteger.valueOf(0xFFFFFFFFL)).toLong().toUInt())
            v = v.shiftRight(32)
        }
        return words.toUIntArray()
    }

    private fun initGenrand(s: UInt) {
        mt[0] = s
        for (i in 1 until 624) {
            mt[i] = 1812433253u * (mt[i - 1] xor (mt[i - 1] shr 30)) + i.toUInt()
        }
        index = 624
    }

    private fun initByArray(key: UIntArray) {
        initGenrand(19650218u)
        var i = 1
        var j = 0
        var k = maxOf(624, key.size)
        while (k > 0) {
            mt[i] = (mt[i] xor ((mt[i - 1] xor (mt[i - 1] shr 30)) * 1664525u)) + key[j] + j.toUInt()
            i++; j++
            if (i >= 624) { mt[0] = mt[623]; i = 1 }
            if (j >= key.size) j = 0
            k--
        }
        k = 623
        while (k > 0) {
            mt[i] = (mt[i] xor ((mt[i - 1] xor (mt[i - 1] shr 30)) * 1566083941u)) - i.toUInt()
            i++
            if (i >= 624) { mt[0] = mt[623]; i = 1 }
            k--
        }
        mt[0] = 0x80000000u
        index = 624
    }

    private fun genrandUint32(): UInt {
        if (index >= 624) {
            for (i in 0 until 227) {
                val y = (mt[i] and 0x80000000u) or (mt[i + 1] and 0x7FFFFFFFu)
                mt[i] = mt[i + 397] xor (y shr 1) xor (if ((y and 1u) != 0u) 0x9908B0DFu else 0u)
            }
            for (i in 227 until 623) {
                val y = (mt[i] and 0x80000000u) or (mt[i + 1] and 0x7FFFFFFFu)
                mt[i] = mt[i - 227] xor (y shr 1) xor (if ((y and 1u) != 0u) 0x9908B0DFu else 0u)
            }
            val y = (mt[623] and 0x80000000u) or (mt[0] and 0x7FFFFFFFu)
            mt[623] = mt[396] xor (y shr 1) xor (if ((y and 1u) != 0u) 0x9908B0DFu else 0u)
            index = 0
        }
        var y = mt[index++]
        y = y xor (y shr 11)
        y = y xor ((y shl 7) and 0x9D2C5680u)
        y = y xor ((y shl 15) and 0xEFC60000u)
        y = y xor (y shr 18)
        return y
    }

    fun getrandbits(k: Int): BigInteger {
        require(k >= 0)
        if (k == 0) return BigInteger.ZERO
        if (k <= 32) {
            return BigInteger.valueOf((genrandUint32() shr (32 - k)).toLong())
        }
        val words = (k + 31) / 32
        var result = BigInteger.ZERO
        for (i in 0 until words) {
            var w = genrandUint32()
            if (i == words - 1) {
                val excess = words * 32 - k
                if (excess > 0) w = w shr excess
            }
            result = result or (BigInteger.valueOf(w.toLong()).shiftLeft(32 * i))
        }
        return result
    }

    override fun randbytes(n: Int): ByteArray {
        if (n == 0) return ByteArray(0)
        val bits = getrandbits(n * 8)
        val out = ByteArray(n)
        var v = bits
        for (i in 0 until n) {
            out[i] = v.and(BigInteger.valueOf(0xFF)).toInt().toByte()
            v = v.shiftRight(8)
        }
        return out
    }
}
