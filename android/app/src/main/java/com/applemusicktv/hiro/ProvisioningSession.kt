package com.applemusicktv.hiro

/** Store + GrandSlam provisioning sessions — port of provisioning_session.py. */
object ProvisioningSession {

    const val STORE_PACKET_LEN = 260
    const val CHALLENGE_MIN = 324
    const val GSA_PACKET_LEN = 276
    const val PLATFORM_MAC = 1
    const val PLATFORM_WINDOWS = 2
    const val PLATFORM_ANDROID = 4
    val SUPPORTED_GSA_PLATFORMS = intArrayOf(PLATFORM_MAC, PLATFORM_WINDOWS, PLATFORM_ANDROID)
    private val GSA_SECONDARY_SIZES = mapOf(
        PLATFORM_MAC to 400, PLATFORM_WINDOWS to 208, PLATFORM_ANDROID to 384)

    data class SelectorParameters(val key: ByteArray, val iv: ByteArray, val inputMask: ByteArray)
    data class StartParameters(
        val selector: SelectorParameters,
        val hardware: ByteArray,
        val spim: Provisioning.SpimParameters,
        val responseKey: Provisioning.ResponseKeyParameters,
        val hashSuffix: ByteArray,
        val digestKey: ByteArray,
    )
    data class EndPacketParametersFull(
        val spim: Provisioning.SpimParameters,
        val responseKey: Provisioning.ResponseKeyParameters,
        val keyDerivationKey: ByteArray,
        val authenticationKey: ByteArray,
    )
    data class ChallengeFields(
        val encryptedMaterial: ByteArray, val encryptedDigestParameter: ByteArray, val echoedServerField: ByteArray,
    )

    private fun matrixCodec(r: Parameters.Reader): Provisioning.MatrixCodec {
        val offset = r.byte()
        val basisOffset = r.read(8)
        val columns = List(8) {
            Provisioning.MatrixColumn(
                sourceByte = r.byte(), rowMask = r.byte(), columnMap = r.read(8))
        }
        return Provisioning.MatrixCodec(offset, basisOffset, columns)
    }

    private fun responseKey(r: Parameters.Reader): Provisioning.ResponseKeyParameters {
        val codecs = List(4) { matrixCodec(r) }
        val encoded = List(4) { r.read(8) }
        val decoded = List(4) { r.read(8) }
        val masks = r.read(176)
        return Provisioning.ResponseKeyParameters(codecs, encoded, decoded, masks)
    }

    fun parseStartParameters(): StartParameters {
        val r = Parameters.Reader(AdiTables.ADI_REQUEST_DATA)
        val selector = SelectorParameters(r.read(16), r.read(16), r.read(16))
        val hardware = r.read(272)
        val spim = Provisioning.SpimParameters(r.read(16), r.read(16))
        val responseKey = responseKey(r)
        val hashSuffix = r.read(24)
        val digestKey = r.read(16)
        require(r.cursor == 988) { "request parameters do not match the documented layout" }
        return StartParameters(selector, hardware, spim, responseKey, hashSuffix, digestKey)
    }

    fun parseSelectorSource(): Pair<ByteArray, ByteArray> {
        val data = AdiTables.ADI_REQUEST_DATA
        require(data.size == 1020) { "request_data must be 1020 bytes" }
        return data.copyOfRange(988, 1004) to data.copyOfRange(1004, 1020)
    }

    fun parseEndParameters(): EndPacketParametersFull {
        val r = Parameters.Reader(AdiTables.ADI_END_DATA)
        val spim = Provisioning.SpimParameters(r.read(16), r.read(16))
        val responseKey = responseKey(r)
        val keyDerivation = r.read(16)
        val authentication = r.read(16)
        require(r.cursor == r.data.size) { "end parameters have unread bytes" }
        return EndPacketParametersFull(spim, responseKey, keyDerivation, authentication)
    }

    private fun word(data: ByteArray, offset: Int): UInt {
        var v = 0u
        for (i in 0 until 4) v = (v shl 8) or (data[offset + i].toInt() and 0xFF).toUInt()
        return v
    }

    fun readChallengeFields(spim: ByteArray): ChallengeFields {
        require(spim.size >= CHALLENGE_MIN) { "provisioning challenge is truncated" }
        require(word(spim, 0) == 4u && word(spim, 4) == 240u &&
            word(spim, 264) == 52u && word(spim, 268) == 4u) {
            "unsupported provisioning challenge field layout"
        }
        return ChallengeFields(
            encryptedMaterial = spim.copyOfRange(8, 248),
            encryptedDigestParameter = spim.copyOfRange(248, 264),
            echoedServerField = spim.copyOfRange(264, 324),
        )
    }

    fun verifyChallenge(spim: ByteArray, authenticationKey: ByteArray): Boolean {
        if (spim.size != 347) return false
        if (word(spim, 0) != 4u || word(spim, 4) != 240u || word(spim, 264) != 52u ||
            word(spim, 268) != 4u || word(spim, 320) != 0xED9281D8u) return false
        val tag = Provisioning.transformEndDigest(Crypto.sha1(spim.copyOfRange(4, 324)), authenticationKey)
        var differences = 0
        for (index in tag.indices) {
            if (324 + index >= spim.size) return false
            differences = differences or
                ((tag[index].toInt() and 0xFF) xor (spim[324 + index].toInt() and 0xFF))
        }
        return differences == 0
    }

    fun takeSelectorEntropy(randomBytes: ByteArray): ByteArray {
        val accepted = mutableListOf<Byte>()
        for (value in randomBytes) {
            if (value.toInt() != 0) {
                accepted.add(value)
                if (accepted.size == 32) return ByteArray(32) { accepted[it] }
            }
        }
        throw IllegalArgumentException("provisioning selector needs 32 nonzero random bytes")
    }

    fun makeSelectorInput(
        randomBytes: ByteArray, sourceKey: ByteArray, sourceIv: ByteArray, inputMask: ByteArray,
    ): ByteArray {
        val params = ProvisioningMessages.CipherParameters(sourceKey, sourceIv, ByteArray(16))
        val output = ProvisioningMessages.encryptInput(randomBytes, params)
        for (index in output.indices) {
            output[index] = ((output[index].toInt() and 0xFF) xor
                (inputMask[index % 16].toInt() and 0xFF)).toByte()
        }
        return output
    }

    fun hardwareTag(hardwareHash: ByteArray, parameters: ByteArray): ByteArray {
        require(parameters.size == 272) { "hardware parameters must be 272 bytes" }
        val digest = ProvisioningHardware.makeProvisioningHardwareDigest(
            hardwareHash, parameters.copyOfRange(0, 256))
        val encrypted = AdiCore.aesBlockEncrypt(parameters.copyOfRange(256, 272), digest.copyOfRange(0, 16))
        encrypted.copyInto(digest, 0)
        return digest
    }

    fun makeStartBody(
        selectorInput: ByteArray, hardwareHash: ByteArray, entropy: ProvisioningMessages.BodyEntropy,
        dsid: Long, seconds: Long, parameters: StartParameters, platform: Int = 2,
    ): ByteArray {
        val encrypted = ProvisioningMessages.encryptInput(selectorInput, ProvisioningMessages.CipherParameters(
            parameters.selector.key, parameters.selector.iv, parameters.selector.inputMask))
        val tag = hardwareTag(hardwareHash, parameters.hardware)
        return ProvisioningMessages.makeBody(encrypted, tag, entropy, dsid, seconds, platform)
    }

    private fun endPacketParameters(end: EndPacketParametersFull) = Provisioning.EndPacketParameters(
        payload = Provisioning.EndParameters(end.spim, end.responseKey, end.keyDerivationKey),
        authenticationKey = end.authenticationKey,
    )

    private fun cbcEncryptAll(data: ByteArray, key: ByteArray, nonce: ByteArray): ByteArray {
        var previous = nonce.copyOf()
        val out = ByteArray(data.size)
        for (offset in data.indices step 16) {
            val block = ByteArray(16) { i ->
                ((previous[i].toInt() and 0xFF) xor (data[offset + i].toInt() and 0xFF)).toByte()
            }
            previous = AdiCore.aesBlockEncrypt(key, block)
            previous.copyInto(out, offset)
        }
        return out
    }

    class StoreProvisioningSession(
        challenge: ByteArray,
        selectorRandom: ByteArray,
        hardwareHash: ByteArray,
        entropy: ProvisioningMessages.BodyEntropy,
        nonce: ByteArray,
        seconds: Long,
    ) {
        private val packet: ByteArray
        internal val startBody: ByteArray
        internal val challenge: ByteArray = challenge.copyOf()

        init {
            require(nonce.size == 16 && hardwareHash.size == 20) {
                "nonce must be 16 bytes and the hardware hash 20 bytes"
            }
            val start = parseStartParameters()
            val (sourceKey, sourceIv) = parseSelectorSource()
            val selected = takeSelectorEntropy(selectorRandom)
            val selectorInput = makeSelectorInput(selected, sourceKey, sourceIv, start.selector.inputMask)
            startBody = makeStartBody(selectorInput, hardwareHash, entropy, -1, seconds, start, 2)
            val fields = readChallengeFields(challenge)
            val material = Provisioning.decodeSpimMaterial(fields.encryptedMaterial, start.spim)
            val responseKey = Provisioning.decodeResponseKey(material, start.responseKey)
            val cipher = cbcEncryptAll(startBody.copyOfRange(0, 144), responseKey, nonce)
            val parameter = ProvisioningMessages.decryptDigestParameter(
                fields.encryptedDigestParameter, start.digestKey)
            val tag = Crypto.sha256(cipher + parameter + start.hashSuffix)
            val pkt = ByteArray(STORE_PACKET_LEN)
            pkt[3] = 4
            nonce.copyInto(pkt, 4)
            pkt[23] = 144.toByte()
            cipher.copyInto(pkt, 24)
            tag.copyInto(pkt, 168)
            fields.echoedServerField.copyInto(pkt, 200)
            packet = pkt
        }

        fun request(): ByteArray = packet

        fun finish(ptm: ByteArray, trustKey: ByteArray): AdiState.StateBody {
            val end = parseEndParameters()
            require(Provisioning.verifyEndPacket(ptm, end.authenticationKey)) {
                "PTM packet framing or authentication is invalid"
            }
            val payload = Provisioning.decryptAuthenticatedEndPacket(
                challenge.copyOfRange(8, 248), ptm, trustKey, endPacketParameters(end))
            require(payload.size == 320) { "unsupported store provisioning payload length" }
            require(word(payload, 0) == 272u && word(payload, 276) == 32u) {
                "unsupported store provisioning payload fields"
            }
            var difference = 0
            for (index in 0 until 32) {
                difference = difference or
                    ((startBody[40 + index].toInt() and 0xFF) xor (payload[280 + index].toInt() and 0xFF))
            }
            require(difference == 0) { "store response belongs to a different start session" }
            return AdiState.StateBody(
                profile = AdiState.PROFILE_STORE,
                profileData = startBody.copyOfRange(72, 132),
                secondary = payload.copyOfRange(4, 276),
                encryptedSeed = startBody.copyOfRange(4, 36),
                extraData = ByteArray(8),
            )
        }
    }

    class GrandSlamProvisioningSession(
        challenge: ByteArray,
        selectorRandom: ByteArray,
        hardwareHash: ByteArray,
        entropy: ProvisioningMessages.BodyEntropy,
        nonce: ByteArray,
        seconds: Long,
        platform: Int = PLATFORM_WINDOWS,
    ) {
        private val packet: ByteArray
        internal val startBody: ByteArray
        internal val challenge: ByteArray = challenge.copyOf()

        init {
            require(platform in SUPPORTED_GSA_PLATFORMS) {
                "unsupported GrandSlam provisioning platform: $platform"
            }
            require(nonce.size == 16 && hardwareHash.size == 20) {
                "nonce must be 16 bytes and the hardware hash 20 bytes"
            }
            val end = parseEndParameters()
            require(verifyChallenge(challenge, end.authenticationKey)) {
                "SPIM challenge framing or authentication is invalid"
            }
            val start = parseStartParameters()
            val (sourceKey, sourceIv) = parseSelectorSource()
            val selected = takeSelectorEntropy(selectorRandom)
            val selectorInput = makeSelectorInput(selected, sourceKey, sourceIv, start.selector.inputMask)
            startBody = makeStartBody(selectorInput, hardwareHash, entropy, -2, seconds, start, platform)
            val fields = readChallengeFields(challenge)
            val material = Provisioning.decodeSpimMaterial(fields.encryptedMaterial, start.spim)
            val responseKey = Provisioning.decodeResponseKey(material, start.responseKey)
            val cipher = cbcEncryptAll(startBody, responseKey, nonce)
            val parameter = ProvisioningMessages.decryptDigestParameter(
                fields.encryptedDigestParameter, start.digestKey)
            val tag = Crypto.sha256(cipher + parameter + start.hashSuffix)
            val pkt = ByteArray(GSA_PACKET_LEN)
            pkt[3] = 5
            nonce.copyInto(pkt, 4)
            pkt[23] = 160.toByte()
            cipher.copyInto(pkt, 24)
            tag.copyInto(pkt, 184)
            fields.echoedServerField.copyInto(pkt, 216)
            packet = pkt
        }

        fun request(): ByteArray = packet

        fun finish(ptm: ByteArray, trustKey: ByteArray): AdiState.StateBody {
            val end = parseEndParameters()
            require(Provisioning.verifyEndPacket(ptm, end.authenticationKey)) {
                "PTM packet framing or authentication is invalid"
            }
            val payload = Provisioning.decryptAuthenticatedEndPacket(
                challenge.copyOfRange(8, 248), ptm, trustKey, endPacketParameters(end))
            val platform = word(startBody, 144).toInt()
            val secondarySize = GSA_SECONDARY_SIZES[platform]
            require(secondarySize != null && payload.size == secondarySize + 48) {
                "unsupported GrandSlam provisioning payload length"
            }
            require(word(payload, 0) == secondarySize.toUInt() &&
                word(payload, secondarySize + 4) == 32u) {
                "unsupported GrandSlam provisioning payload fields"
            }
            var difference = 0
            for (index in 0 until 32) {
                difference = difference or ((startBody[40 + index].toInt() and 0xFF) xor
                    (payload[secondarySize + 8 + index].toInt() and 0xFF))
            }
            require(difference == 0) { "GrandSlam response belongs to a different start session" }
            return AdiState.StateBody(
                profile = AdiState.PROFILE_GRANDSLAM,
                profileData = startBody.copyOfRange(72, 132),
                secondary = payload.copyOfRange(4, 4 + secondarySize),
                encryptedSeed = startBody.copyOfRange(4, 36),
                extraData = ByteArray(8),
            )
        }
    }
}
