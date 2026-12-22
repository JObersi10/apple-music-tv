package com.applemusicktv.hiro

/**
 * D-function (DASk = D(R2)) and SessionKeyR1 builder — port of kotone/session_key.py.
 * H16 = SHA1(R2 || TAIL27)[:16]; S3 = Stage3(R2||TAIL27); Y = AES128-ECB(K3, H16); DASk = Y ^ S3.
 * SessionKeyR1 = IV || AES128-CBC(DASk, IV, SK||HU||R1||Integrity).
 */
object SessionKey {

    private val tail27: ByteArray = Crypto.hexToBytes("80d35ce97a0fa845e68b34e1924700bd7e430cd9aa7f583516fbe4")
    private val stage3Init: ByteArray = Crypto.hexToBytes("0506899edfbe481c974f0add1b1872a5")
    private val k3: ByteArray = Crypto.hexToBytes("2c272cab2d8c32fcacb3a4aa37534563")

    private val stage3Sbox = intArrayOf(0xFD, 0x64, 0x21, 0x0E, 0xBA, 0x8C, 0xBF, 0xD7, 0xEE, 0x79, 0x86, 0x63, 0x16, 0x2B, 0xCD, 0x7A, 0xF5, 0x25, 0xC0, 0x14, 0xA5, 0x80, 0x52, 0x0B, 0xDC, 0xD8, 0xB7, 0x13, 0x7E, 0xC1, 0x2F, 0x2A, 0x56, 0x04, 0x1B, 0x4C, 0xF8, 0x54, 0x2E, 0xCE, 0x3B, 0xA8, 0xE8, 0xF1, 0x03, 0x6B, 0xED, 0xFE, 0x58, 0x37, 0x87, 0xDA, 0x93, 0xB6, 0xC9, 0x50, 0x0F, 0xA1, 0x35, 0x60, 0x66, 0x72, 0x6A, 0xDF, 0x32, 0x94, 0x42, 0xE3, 0x78, 0xE5, 0x5F, 0xB0, 0x19, 0xD9, 0xF0, 0x15, 0x17, 0xB1, 0xEA, 0xA9, 0x71, 0x73, 0x0D, 0x77, 0x31, 0x92, 0xCC, 0x44, 0xE2, 0xF9, 0x7C, 0x05, 0x9E, 0x97, 0x9D, 0xC8, 0xC3, 0x06, 0x5D, 0x43, 0x5C, 0x85, 0x6F, 0xBC, 0x3D, 0xF3, 0xD2, 0xAB, 0x09, 0x00, 0x5B, 0x51, 0x1C, 0xB8, 0x5A, 0xE4, 0x83, 0x38, 0xC2, 0xD3, 0xA7, 0x26, 0x8E, 0x70, 0xC7, 0x18, 0xCB, 0xBD, 0x74, 0x2D, 0xBE, 0x7F, 0xEF, 0x57, 0xD1, 0x99, 0xE6, 0x6D, 0xE9, 0xD0, 0x9B, 0x40, 0xA3, 0xDD, 0xCF, 0x90, 0x69, 0xCA, 0x48, 0xD4, 0xA6, 0xB9, 0x11, 0x8F, 0xB4, 0xAC, 0x7B, 0xD5, 0x59, 0xB2, 0x84, 0x55, 0x67, 0x65, 0x91, 0x1E, 0x3F, 0x82, 0x1F, 0x1D, 0x07, 0x9F, 0x45, 0x8D, 0x34, 0xEB, 0xE7, 0xC6, 0x88, 0x68, 0x36, 0x75, 0x53, 0x46, 0xAE, 0x89, 0xF7, 0x02, 0xF4, 0x41, 0x33, 0x98, 0xC5, 0x12, 0xA4, 0xA2, 0xAD, 0x0A, 0x4D, 0x10, 0xB5, 0xFB, 0x08, 0xE0, 0x01, 0x95, 0x22, 0x3C, 0xAF, 0x3E, 0x96, 0x29, 0x23, 0xFF, 0x49, 0xF6, 0xBB, 0xFA, 0xEC, 0x24, 0x9A, 0x0C, 0xE1, 0x20, 0x6C, 0x61, 0x28, 0x9C, 0x2C, 0x76, 0xFC, 0xD6, 0x4E, 0xC4, 0x8B, 0xF2, 0x4F, 0x47, 0xDB, 0x4B, 0x27, 0x4A, 0xDE, 0x30, 0x8A, 0xAA, 0x6E, 0xB3, 0x5E, 0x3A, 0xA0, 0x81, 0x39, 0x62, 0x7D, 0x1A)

    fun stage1(r2: ByteArray): ByteArray {
        require(r2.size == 21) { "R2 must be 21 bytes, got ${r2.size}" }
        return Crypto.sha1(r2 + tail27).copyOf(16)
    }

    fun stage3(r2: ByteArray): ByteArray {
        require(r2.size == 21) { "R2 must be 21 bytes, got ${r2.size}" }
        val buf48 = r2 + tail27
        var st = IntArray(16) { stage3Init[it].toInt() and 0xFF }
        for (i in 0 until 47) {
            val c = buf48[i].toInt() and 0xFF
            st = IntArray(16) { stage3Sbox[st[it] xor c] }
        }
        val last = buf48[47].toInt() and 0xFF
        return ByteArray(16) { (st[it] xor last).toByte() }
    }

    fun stage5Aes3(h16: ByteArray): ByteArray {
        require(h16.size == 16) { "H16 must be 16 bytes, got ${h16.size}" }
        return Crypto.ecbEncrypt(k3, h16)
    }

    fun dfunc(r2: ByteArray): ByteArray {
        val y = stage5Aes3(stage1(r2))
        val s3 = stage3(r2)
        return ByteArray(16) { (y[it].toInt() xor (s3[it].toInt() and 0xFF)).toByte() }
    }

    fun deriveHuFromConfig(configHex: String? = null, serialBytes: ByteArray? = null): ByteArray {
        if (serialBytes != null) return Crypto.sha1(serialBytes)
        if (configHex != null) {
            var cleaned = configHex.trim().lowercase()
            if (cleaned.startsWith("0x")) cleaned = cleaned.substring(2)
            return Crypto.sha1(cleaned.uppercase().toByteArray(Charsets.US_ASCII))
        }
        return Crypto.sha1("0123456789ABCDEF".toByteArray(Charsets.US_ASCII))
    }

    data class BuiltSessionKeyR1(val sessionKeyR1: ByteArray, val integrity: ByteArray, val r1: ByteArray, val sk: ByteArray)

    fun buildSessionKeyR1(
        r2: ByteArray,
        sk: ByteArray? = null,
        hu: ByteArray? = null,
        r1: ByteArray? = null,
        iv: ByteArray? = null,
        integrity: ByteArray? = null,
        rng: Tllv.Rng? = null,
    ): BuiltSessionKeyR1 {
        require(r2.size == 21) { "R2 must be 21 bytes, got ${r2.size}" }
        fun rand(n: Int) = rng?.randbytes(n) ?: java.security.SecureRandom().run { ByteArray(n).also { nextBytes(it) } }
        val skB = sk ?: rand(16); require(skB.size == 16) { "SK must be 16 bytes, got ${skB.size}" }
        val huB = hu ?: rand(20); require(huB.size == 20) { "HU must be 20 bytes, got ${huB.size}" }
        val r1B = r1 ?: rand(44); require(r1B.size == 44) { "R1 must be 44 bytes, got ${r1B.size}" }
        val ivB = iv ?: rand(16); require(ivB.size == 16) { "IV must be 16 bytes, got ${ivB.size}" }
        val intB = integrity ?: rand(16); require(intB.size == 16) { "Integrity must be 16 bytes, got ${intB.size}" }
        val ct96 = Crypto.cbcEncrypt(dfunc(r2), ivB, skB + huB + r1B + intB)
        return BuiltSessionKeyR1(ivB + ct96, intB, r1B, skB)
    }

    data class VerifyResult(
        val valid: Boolean, val dask: ByteArray, val sk: ByteArray,
        val hu: ByteArray, val r1: ByteArray, val integrityDecrypted: ByteArray,
    )

    fun verifySessionKeyR1(r2: ByteArray, sessionKeyR1: ByteArray, integrity: ByteArray): VerifyResult {
        require(sessionKeyR1.size == 112) { "SessionKeyR1 must be 112 bytes, got ${sessionKeyR1.size}" }
        require(integrity.size == 16) { "Integrity must be 16 bytes, got ${integrity.size}" }
        val dask = dfunc(r2)
        val pt96 = Crypto.cbcDecrypt(dask, sessionKeyR1.copyOfRange(0, 16), sessionKeyR1.copyOfRange(16, 112))
        return VerifyResult(
            valid = pt96.copyOfRange(80, 96).contentEquals(integrity),
            dask = dask,
            sk = pt96.copyOfRange(0, 16),
            hu = pt96.copyOfRange(16, 36),
            r1 = pt96.copyOfRange(36, 80),
            integrityDecrypted = pt96.copyOfRange(80, 96),
        )
    }
}
