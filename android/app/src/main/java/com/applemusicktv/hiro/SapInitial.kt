package com.applemusicktv.hiro

import java.math.BigInteger
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Initial SAP setup packet encryption, RSA-OAEP framing, HMAC tagging — port of sap_initial.py. */
object SapInitial {

    const val PACKET_LEN = 354

    fun encryptInitialPayload(
        loaderKey: ByteArray, payloadNonce: ByteArray, padding: ByteArray,
        transportKey: ByteArray, iv: ByteArray, deviceType: Int = 66,
    ): ByteArray {
        require(loaderKey.size == 16 && payloadNonce.size == 16 && padding.size == 11) {
            "expected loader key16, nonce16, padding11"
        }
        require(transportKey.size == 16 && iv.size == 16) { "expected transport key16 and IV16" }
        val plaintext = ByteArray(48)
        plaintext[0] = 2
        for (byte in 0 until 4) {
            plaintext[1 + byte] = ((deviceType shr (24 - 8 * byte)) and 0xFF).toByte()
        }
        loaderKey.copyInto(plaintext, 5)
        payloadNonce.copyInto(plaintext, 21)
        padding.copyInto(plaintext, 37)
        val ciphertext = ByteArray(48)
        var previous = iv
        for (offset in 0 until 48 step 16) {
            val block = ByteArray(16) { i ->
                ((plaintext[offset + i].toInt() and 0xFF) xor (previous[i].toInt() and 0xFF)).toByte()
            }
            previous = AdiCore.aesBlockEncrypt(transportKey, block)
            previous.copyInto(ciphertext, offset)
        }
        return ciphertext
    }

    fun mgf1Sha1(seed: ByteArray, length: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var counter = 0
        val digest = MessageDigest.getInstance("SHA-1")
        while (out.size() < length) {
            digest.update(seed)
            digest.update(byteArrayOf(
                (counter shr 24 and 0xFF).toByte(), (counter shr 16 and 0xFF).toByte(),
                (counter shr 8 and 0xFF).toByte(), (counter and 0xFF).toByte()))
            out.write(digest.digest())
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    fun encodeInitialOaep(message: ByteArray, seed: ByteArray): ByteArray {
        require(message.size <= 214 && seed.size == 20) {
            "expected OAEP message up to 214 bytes and a 20-byte seed"
        }
        val encoded = ByteArray(256)
        val labelHash = Crypto.sha1(ByteArray(0))
        val database = ByteArray(235)
        labelHash.copyInto(database, 0)
        database[database.size - message.size - 1] = 1
        message.copyInto(database, database.size - message.size)
        val dbMask = mgf1Sha1(seed, database.size)
        for (index in database.indices) {
            database[index] = ((database[index].toInt() and 0xFF) xor (dbMask[index].toInt() and 0xFF)).toByte()
        }
        val seedMask = mgf1Sha1(database, seed.size)
        val maskedSeed = ByteArray(seed.size) { i ->
            ((seed[i].toInt() and 0xFF) xor (seedMask[i].toInt() and 0xFF)).toByte()
        }
        maskedSeed.copyInto(encoded, 1)
        database.copyInto(encoded, 21)
        return encoded
    }

    fun hmacSha1(key: ByteArray, message: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        return mac.doFinal(message)
    }

    fun assembleInitialRequest(
        keyIdentifier: ByteArray, rsaBlock: ByteArray, iv: ByteArray,
        encrypted: ByteArray, authenticationKey: ByteArray,
    ): ByteArray {
        require(keyIdentifier.size == 8 && rsaBlock.size == 256 && iv.size == 16) {
            "expected key id8, rsa256, iv16"
        }
        require(encrypted.size == 48 && authenticationKey.size == 20) {
            "expected ciphertext48 and MAC key20"
        }
        val packet = ByteArray(PACKET_LEN)
        packet[0] = 1
        packet[1] = 8
        keyIdentifier.copyInto(packet, 2)
        rsaBlock.copyInto(packet, 10)
        iv.copyInto(packet, 266)
        packet[285] = 48
        encrypted.copyInto(packet, 286)
        hmacSha1(authenticationKey, encrypted).copyInto(packet, 334)
        return packet
    }

    fun rsaPublic(block: ByteArray, modulus: ByteArray, exponent: BigInteger = BigInteger.valueOf(65537)): ByteArray {
        val value = BigInteger(1, block)
        val mod = BigInteger(1, modulus)
        require(value < mod) { "RSA input must be smaller than the modulus" }
        var out = value.modPow(exponent, mod).toByteArray()
        if (out.size > modulus.size) out = out.copyOfRange(out.size - modulus.size, out.size)
        else if (out.size < modulus.size) out = ByteArray(modulus.size - out.size) + out
        return out
    }
}
