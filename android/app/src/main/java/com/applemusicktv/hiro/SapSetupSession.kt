package com.applemusicktv.hiro

import java.security.SecureRandom

/** Stateful SAP handshake + signing session — port of hiro/auth/sap.py. */
class SapSetupSession(
    certificateContainer: ByteArray,
    entropy: SapEntropy? = null,
    val deviceType: Int = 66,
) {

    data class SapEntropy(val initial: ByteArray, val profile: ByteArray, val certificate: ByteArray) {
        companion object {
            fun random(): SapEntropy {
                val rnd = SecureRandom()
                val certificate = ByteArray(16)
                rnd.nextBytes(certificate)
                for (i in certificate.indices) {
                    while (certificate[i].toInt() == 0) {
                        val b = ByteArray(1); rnd.nextBytes(b); certificate[i] = b[0]
                    }
                }
                val initial = ByteArray(104).also { rnd.nextBytes(it) }
                val profile = ByteArray(33).also { rnd.nextBytes(it) }
                return SapEntropy(initial, profile, certificate.copyOf())
            }
        }
    }

    val identifier: ByteArray
    val loader: ByteArray
    val setupNonce: ByteArray
    val profile: ByteArray
    val certificate: ByteArray
    val request: ByteArray
    var mac: ByteArray = ByteArray(0)
        private set
    var blob: ByteArray = ByteArray(0)
        private set

    fun ready(): Boolean = blob.isNotEmpty()

    init {
        val ent = entropy ?: SapEntropy.random()
        val parameters = SapCertificate.certificateParameters(certificateContainer)
        require(ent.initial.size == 104) { "SAP entropy must carry 104 initial bytes" }
        val data = ent.initial
        identifier = parameters.identifier
        loader = data.copyOfRange(56, 72)
        setupNonce = data.copyOfRange(72, 88)
        profile = makeProfileInfo(ent.profile)
        certificate = makeProfileCertificate()
        val oaep = SapInitial.encodeInitialOaep(data.copyOfRange(0, 36), data.copyOfRange(36, 56))
        val rsaBlock = SapInitial.rsaPublic(oaep, parameters.modulus)
        val ciphertext = SapInitial.encryptInitialPayload(
            loader, setupNonce, AdiTables.SAP_PAYLOAD_PADDING,
            data.copyOfRange(0, 16), data.copyOfRange(88, 104), deviceType)
        request = SapInitial.assembleInitialRequest(
            parameters.identifier, rsaBlock, data.copyOfRange(88, 104), ciphertext,
            data.copyOfRange(16, 36))
    }

    fun finish(reply: ByteArray) {
        check(!ready()) { "SAP session is already completed" }
        require(reply.size == REPLY_LEN && reply[0].toInt() == 2) { "unsupported SAP setup reply framing" }
        require(reply[17].toInt() == 0 && reply[18].toInt() == 0 &&
            reply[19].toInt() == 4 && (reply[20].toInt() and 0xFF) == 0xE0) {
            "unsupported SAP setup reply framing"
        }
        val constants = AdiTables.SAP_DECODER_CONSTANTS
        val loaderParams = SapCore.KeyMaterialParameters(
            key = loader, iv = reply.copyOfRange(1, 17),
            inputMask = constants.copyOfRange(0, 16), outputMask = constants.copyOfRange(16, 32))
        val positionMask = constants.copyOfRange(32, 48)
        val parameters = SapSession.macParameters(constants)
        val pairMasks = constants.copyOfRange(596, 596 + 2304)
        val (macKey, profileKey) = SapSession.decodeSessionKeys(
            reply.copyOfRange(21, 21 + MATERIAL_LEN), loaderParams, positionMask,
            parameters, pairMasks, setupNonce)
        mac = macKey
        blob = makeSessionBlob(
            certificate, profile, profileKey, reply.copyOfRange(TICKET_OFFSET, reply.size), deviceType)
    }

    fun sign(body: ByteArray, nonce: ByteArray? = null): ByteArray {
        check(ready()) { "SAP session is not established" }
        return SapSigning.signRequest(
            mac, nonce ?: ByteArray(16).also { SecureRandom().nextBytes(it) }, blob, body)
    }

    companion object {
        const val REPLY_LEN = 1428
        const val MATERIAL_LEN = 1248
        const val TICKET_OFFSET = 1269
        const val PROFILE_CERT_LEN = 256

        fun makeProfileInfo(entropy: ByteArray): ByteArray {
            require(entropy.size == 33) { "expected SAP profile entropy33" }
            return entropy.copyOf(16 + (entropy[32].toInt() and 0xFF) % 17)
        }

        fun makeProfileCertificate(): ByteArray {
            val pattern = AdiTables.SAP_PROFILE_PATTERN
            return ByteArray(PROFILE_CERT_LEN) { pattern[it % pattern.size] }
        }

        fun makeSessionBlob(
            certificate: ByteArray, profileInfo: ByteArray, profileKey: ByteArray,
            serverTicket: ByteArray, deviceType: Int = 66,
        ): ByteArray {
            require(certificate.size == PROFILE_CERT_LEN) { "expected a 256-byte profile certificate" }
            require(profileInfo.size in 16..32) { "profile info must be 16..32 bytes" }
            require(profileKey.size == 16) { "profile key must be 16 bytes" }
            require(serverTicket.size == 159) { "server ticket must be 159 bytes" }
            val size = (432 + profileInfo.size + 15) and -16
            val out = ByteArray(size)
            var cursor = 0
            fun append(value: ByteArray) { value.copyInto(out, cursor); cursor += value.size }
            fun appendLength(value: Int) {
                for (i in 0 until 4) out[cursor + i] = ((value shr (24 - 8 * i)) and 0xFF).toByte()
                cursor += 4
            }
            out[cursor] = 3; cursor += 1
            appendLength(deviceType)
            appendLength(certificate.size)
            append(certificate)
            appendLength(profileInfo.size)
            append(AdiCore.aesBlockEncrypt(profileKey, profileInfo.copyOfRange(0, 16)))
            append(profileInfo.copyOfRange(16, profileInfo.size))
            appendLength(serverTicket.size)
            append(serverTicket)
            return out
        }
    }
}
