package com.applemusicktv.hiro

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** CPIM provisioning request assembly + body encryption — port of provisioning_messages.py. */
object ProvisioningMessages {

    data class BodyEntropy(
        val sessionRandom: ByteArray, val firstNonce: ByteArray,
        val secondNonce: ByteArray, val padding: ByteArray,
    )

    data class CipherParameters(val key: ByteArray, val iv: ByteArray, val inputMask: ByteArray)

    fun makeBody(
        encryptedMaterial: ByteArray, deviceTag: ByteArray, entropy: BodyEntropy,
        dsid: Long, unixSeconds: Long, platform: Int = 2,
    ): ByteArray {
        require(encryptedMaterial.size == 32 && deviceTag.size == 20) {
            "expected 32 bytes of material and a 20-byte device tag"
        }
        require(entropy.sessionRandom.size == 32 && entropy.firstNonce.size == 20) {
            "invalid provisioning body entropy lengths"
        }
        require(entropy.secondNonce.size == 20 && entropy.padding.size == 12) {
            "invalid provisioning body entropy lengths"
        }
        val body = ByteArray(160)
        fun put32(off: Int, v: Int) {
            ByteBuffer.wrap(body, off, 4).order(ByteOrder.BIG_ENDIAN).putInt(v)
        }
        fun put64(off: Int, v: Long) {
            ByteBuffer.wrap(body, off, 8).order(ByteOrder.BIG_ENDIAN).putLong(v)
        }
        put32(0, 32)
        encryptedMaterial.copyInto(body, 4)
        put32(36, 32)
        entropy.sessionRandom.copyInto(body, 40)
        deviceTag.copyInto(body, 72)
        entropy.firstNonce.copyInto(body, 92)
        entropy.secondNonce.copyInto(body, 112)
        put64(132, dsid)
        put32(140, unixSeconds.toInt())
        put32(144, platform)
        entropy.padding.copyInto(body, 148)
        return body
    }

    fun encryptInput(data: ByteArray, parameters: CipherParameters): ByteArray {
        require(data.size == 32) { "expected a 32-byte provisioning input" }
        var previous = parameters.iv
        val out = ByteArray(32)
        for (offset in 0 until 32 step 16) {
            val block = ByteArray(16) { index ->
                ((data[offset + index].toInt() and 0xFF) xor
                    (parameters.inputMask[index].toInt() and 0xFF) xor
                    (previous[index].toInt() and 0xFF)).toByte()
            }
            previous = AdiCore.aesBlockEncrypt(parameters.key, block)
            previous.copyInto(out, offset)
        }
        return out
    }

    fun assembleCpim(nonce: ByteArray, response: ByteArray, echoedServerField: ByteArray): ByteArray {
        require(nonce.size == 16 && response.size == 192 && echoedServerField.size == 60) {
            "invalid CPIM field lengths"
        }
        val packet = ByteArray(276)
        packet[3] = 5
        nonce.copyInto(packet, 4)
        packet[23] = 160.toByte()
        response.copyInto(packet, 24)
        echoedServerField.copyInto(packet, 216)
        return packet
    }

    fun decryptDigestParameter(ciphertext: ByteArray, key: ByteArray): ByteArray {
        require(ciphertext.size == 16 && key.size == 16) { "digest parameter and key must be 16 bytes" }
        return AdiCore.aesBlockDecrypt(key, ciphertext)
    }

    fun payloadDigest(ciphertext: ByteArray, parameter: ByteArray, suffix: ByteArray): ByteArray {
        require(ciphertext.size == 160 && parameter.size == 16 && suffix.size == 24) {
            "invalid provisioning payload digest inputs"
        }
        return Crypto.sha256(ciphertext + parameter + suffix)
    }

    fun makePayload(ciphertext: ByteArray, parameter: ByteArray, suffix: ByteArray): ByteArray =
        ciphertext + payloadDigest(ciphertext, parameter, suffix)

    fun encryptResponseBody(plaintext: ByteArray, key: ByteArray, nonce: ByteArray): ByteArray {
        require(plaintext.size == 160 && nonce.size == 16) { "expected a 160-byte body and a 16-byte nonce" }
        var previous = nonce.copyOf()
        val out = ByteArray(160)
        for (offset in 0 until 160 step 16) {
            val block = ByteArray(16) { index ->
                ((plaintext[offset + index].toInt() and 0xFF) xor (previous[index].toInt() and 0xFF)).toByte()
            }
            previous = AdiCore.aesBlockEncrypt(key, block)
            previous.copyInto(out, offset)
        }
        return out
    }
}
