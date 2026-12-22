package com.applemusicktv.hiro

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-ECB/CBC, SHA/HMAC digest, base64, and big-endian primitives.
 *  Kotlin port of hiro/crypto.py (same validation + error messages). */
object Crypto {
    const val BLOCK = 16

    fun requireKey(key: ByteArray): ByteArray {
        require(key.size in intArrayOf(16, 24, 32)) {
            "AES key must be 16/24/32 bytes, got ${key.size}"
        }
        return key
    }

    private fun runCipher(transformation: String, key: ByteArray, iv: ByteArray?, encrypt: Boolean, data: ByteArray): ByteArray {
        val t = Cipher.getInstance(transformation)
        val ks = SecretKeySpec(requireKey(key), "AES")
        if (iv == null) t.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, ks)
        else t.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, ks, IvParameterSpec(iv))
        return t.doFinal(data)
    }

    fun ecbEncrypt(key: ByteArray, data: ByteArray): ByteArray {
        require(data.size % BLOCK == 0) { "ECB data must be a multiple of 16 bytes" }
        return runCipher("AES/ECB/NoPadding", key, null, true, data)
    }

    fun ecbDecrypt(key: ByteArray, data: ByteArray): ByteArray {
        require(data.size % BLOCK == 0) { "ECB data must be a multiple of 16 bytes" }
        return runCipher("AES/ECB/NoPadding", key, null, false, data)
    }

    fun cbcEncrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        require(iv.size == BLOCK) { "IV must be 16 bytes" }
        require(data.size % BLOCK == 0) { "CBC data must be a multiple of 16 bytes" }
        return runCipher("AES/CBC/NoPadding", key, iv, true, data)
    }

    fun cbcDecrypt(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        require(iv.size == BLOCK) { "IV must be 16 bytes" }
        require(data.size % BLOCK == 0) { "CBC data must be a multiple of 16 bytes" }
        return runCipher("AES/CBC/NoPadding", key, iv, false, data)
    }

    fun sha1(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(data)
    fun md5(data: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(data)

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun b64decode(text: String): ByteArray {
        val padded = text + "=".repeat((4 - text.length % 4) % 4)
        return Base64.getDecoder().decode(padded)
    }

    fun b64encode(data: ByteArray): String = Base64.getEncoder().encodeToString(data)

    fun bytesToHex(data: ByteArray): String = data.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun be32(value: Int): ByteArray {
        require(value.toLong() and 0xFFFFFFFFL == value.toLong() && value >= 0) { "value does not fit in u32" }
        return byteArrayOf(
            (value ushr 24).toByte(), (value ushr 16).toByte(),
            (value ushr 8).toByte(), value.toByte(),
        )
    }

    fun readBe32(data: ByteArray, offset: Int = 0): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}
