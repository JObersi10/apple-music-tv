package com.applemusicktv.hiro

/**
 * KDGenMovieId PRNG — port of kotone/movieid.py. MT19937 variant that twists
 * the full 624-word state before EVERY extraction; each word's bytes (LSB→MSB)
 * are XORed with 0x47, zero bytes rejected, accepted bytes fill out[7..0].
 */
object MovieId {

    const val MT_N = 624
    const val MT_M = 397
    val MT_MATRIX_A = 0x9908B0DFu
    val MT_UPPER_MASK = 0x80000000u
    val MT_LOWER_MASK = 0x7FFFFFFFu
    val MT_INIT_MULT = 0x6C078965u
    const val MOVIE_ID_XOR = 0x47

    fun mtInitState(seed: UInt): UIntArray {
        val mt = UIntArray(MT_N)
        mt[0] = seed
        for (i in 1 until MT_N) {
            val prev = mt[i - 1]
            mt[i] = MT_INIT_MULT * (prev xor (prev shr 30)) + i.toUInt()
        }
        return mt
    }

    fun mtTwist(mt: UIntArray) {
        for (kk in 0 until MT_N - MT_M) {
            val y = (mt[kk] and MT_UPPER_MASK) or (mt[kk + 1] and MT_LOWER_MASK)
            mt[kk] = mt[kk + MT_M] xor (y shr 1) xor (if ((y and 1u) != 0u) MT_MATRIX_A else 0u)
        }
        for (kk in MT_N - MT_M until MT_N - 1) {
            val y = (mt[kk] and MT_UPPER_MASK) or (mt[kk + 1] and MT_LOWER_MASK)
            mt[kk] = mt[kk - (MT_N - MT_M)] xor (y shr 1) xor (if ((y and 1u) != 0u) MT_MATRIX_A else 0u)
        }
        val y = (mt[MT_N - 1] and MT_UPPER_MASK) or (mt[0] and MT_LOWER_MASK)
        mt[MT_N - 1] = mt[MT_M - 1] xor (y shr 1) xor (if ((y and 1u) != 0u) MT_MATRIX_A else 0u)
    }

    fun mtTemper(yIn: UInt): UInt {
        var y = yIn
        y = y xor (y shr 11)
        y = y xor ((y shl 7) and 0x9D2C5680u)
        y = y xor ((y shl 15) and 0xEFC60000u)
        y = y xor (y shr 18)
        return y
    }

    fun mixEntropySeed(arc4Words: List<UInt>, gtodPairs: List<Pair<Long, Long>>): UInt {
        require(arc4Words.size == 3) { "Expected 3 arc4random 32-bit words, got ${arc4Words.size}" }
        require(gtodPairs.size == 2) { "Expected 2 gettimeofday (tv_sec, tv_usec) pairs, got ${gtodPairs.size}" }
        var acc = 0x811C9DC5u
        val words = arc4Words.toMutableList()
        for ((sec, usec) in gtodPairs) {
            words.add(sec.toUInt()); words.add((sec shr 32).toUInt()); words.add(usec.toUInt())
        }
        for ((idx, w) in words.withIndex()) {
            acc = acc xor (w + idx.toUInt() * 0x9E3779B9u)
            acc = acc * MT_INIT_MULT + 1u
        }
        return acc
    }

    fun collectSystemEntropy(): Pair<Triple<UInt, UInt, UInt>, Pair<Pair<Long, Long>, Pair<Long, Long>>> {
        val bytes = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        fun u32le(off: Int) = (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)
        val ns0 = System.nanoTime()
        val ns1 = System.nanoTime()
        fun secUsec(ns: Long) = (ns / 1_000_000_000L) to ((ns % 1_000_000_000L) / 1000)
        // Note: Python uses time.time_ns() (epoch); nanoTime differs in origin but both mix entropy only.
        return Triple(u32le(0).toUInt(), u32le(4).toUInt(), u32le(8).toUInt()) to (secUsec(ns0) to secUsec(ns1))
    }

    fun isValidMovieId(movieId: ULong): Boolean {
        for (i in 0 until 8) {
            if (((movieId shr (i * 8)) and 0xFFuL) == 0uL) return false
        }
        return true
    }

    data class Trace(
        val movieId: ULong, val twists: Int, val words: Int,
        val rejectedZeroBytes: Int, val mtiAfter: Int,
    )

    class Generator(
        seed: UInt? = null,
        arc4Words: List<UInt>? = null,
        gtodPairs: List<Pair<Long, Long>>? = null,
        mtState: List<UInt>? = null,
        mtiIn: Int = 0,
    ) {
        private val mt: UIntArray
        private var mti: Int
        val initialSeed: UInt?

        init {
            if (mtState != null) {
                require(mtState.size == MT_N) { "mt_state must have $MT_N uint32 words, got ${mtState.size}" }
                mt = UIntArray(MT_N) { mtState[it] }
                mti = mtiIn
                initialSeed = null
            } else if (seed != null) {
                initialSeed = seed
                mt = mtInitState(seed)
                mti = mtiIn
            } else {
                var aw = arc4Words
                var gp = gtodPairs
                if (aw == null || gp == null) {
                    val (sysArc, sysGtod) = collectSystemEntropy()
                    if (aw == null) aw = listOf(sysArc.first, sysArc.second, sysArc.third)
                    if (gp == null) gp = listOf(sysGtod.first, sysGtod.second)
                }
                initialSeed = mixEntropySeed(aw, gp)
                mt = mtInitState(initialSeed)
                mti = mtiIn
            }
        }

        fun nextMovieIdWithTrace(): Trace {
            val out = ByteArray(8)
            var pos = 7
            var twists = 0
            var words = 0
            var rejected = 0
            while (pos >= 0) {
                mtTwist(mt)
                twists++
                if (mti >= MT_N) mti = 0
                val w = mtTemper(mt[mti])
                mti++
                words++
                for (shift in listOf(0, 8, 16, 24)) {
                    val b = (((w shr shift) and 0xFFu).toInt() xor MOVIE_ID_XOR)
                    if (b == 0) {
                        rejected++
                        continue
                    }
                    out[pos] = b.toByte()
                    pos--
                    if (pos < 0) break
                }
            }
            var movieId = 0uL
            for (by in out) movieId = (movieId shl 8) or (by.toInt() and 0xFF).toULong()
            return Trace(movieId, twists, words, rejected, mti)
        }

        fun nextMovieId(): ULong = nextMovieIdWithTrace().movieId
    }

    fun generateMovieId(seed: UInt? = null): ULong = Generator(seed = seed).nextMovieId()
}
