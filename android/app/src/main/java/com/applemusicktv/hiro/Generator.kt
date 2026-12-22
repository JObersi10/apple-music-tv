package com.applemusicktv.hiro

import java.math.BigInteger

/**
 * SPC v2 generation orchestration — port of kotone/generator.py.
 * Seeded contract (frozen): tllv_rng=Random(seed^0x544C4C56),
 * ext_rng=Random(seed^0x45585441), r1_rng=Random(seed^0x52314446),
 * spck=Random(seed^0x5350434B).randbytes(16), data_iv=Random(seed^0x44415441).randbytes(16),
 * movie_id=KDGenMovieId(seed).
 */
object Generator {

    const val SEED_TLLV = 0x544C4C56
    const val SEED_EXT = 0x45585441
    const val SEED_R1 = 0x52314446
    const val SEED_SPCK = 0x5350434B
    const val SEED_IV = 0x44415441

    data class SpcRequest(
        val certDer: ByteArray,
        val keyUri: String,
        val adamId: Long = 0,
        val movieId: ULong? = null,
        val now: Long? = null,
        val seed: Long? = null,
        val spck: ByteArray? = null,
        val dataIv: ByteArray? = null,
        val r2: ByteArray? = null,
        val sessionKeyR1: ByteArray? = null,
        val sessionKeyR1Integrity: ByteArray? = null,
        val sk: ByteArray? = null,
        val hu: ByteArray? = null,
        val r1: ByteArray? = null,
        val r1Iv: ByteArray? = null,
        val config: String? = null,
        val extDeviceAuthBody: ByteArray? = null,
        val extNonce16: ByteArray? = null,
        val extTail32: ByteArray? = null,
    )

    data class SpcResult(
        val data: ByteArray, val tllv: ByteArray, val summary: Map<String, Any?>,
        val r1: ByteArray = ByteArray(0), val sk: ByteArray = ByteArray(0),
        val antiReplaySeed: ByteArray = ByteArray(0),
    )

    private fun requireLen(value: ByteArray, n: Int, name: String): ByteArray {
        require(value.size == n) { "$name must be $n bytes, got ${value.size}" }
        return value
    }

    private fun makeRngs(seed: Long?): Triple<Tllv.Rng, Tllv.Rng, Tllv.Rng?> {
        if (seed == null) return Triple(Tllv.SecureRng, Tllv.SecureRng, null)
        fun py(xorConst: Long) = PyRandom(BigInteger.valueOf(seed) xor BigInteger.valueOf(xorConst))
        return Triple(py(SEED_TLLV.toLong()), py(SEED_EXT.toLong()), py(SEED_R1.toLong()))
    }

    data class SessionBlock(
        val r2: ByteArray, val sessionKeyR1: ByteArray, val integrity: ByteArray,
        val meta: Map<String, Any?>, val r1: ByteArray = ByteArray(0), val sk: ByteArray = ByteArray(0),
    )

    fun buildSessionBlock(request: SpcRequest, r1Rng: Tllv.Rng?): SessionBlock {
        val r2 = request.r2?.let { requireLen(it, 21, "r2") }
            ?: (r1Rng ?: Tllv.SecureRng).randbytes(21)
        var r1Blob = request.sessionKeyR1
        var r1Int = request.sessionKeyR1Integrity
        if (r1Blob != null) {
            r1Blob = requireLen(r1Blob, 112, "session_key_r1")
            if (r1Int == null) {
                val pt96 = Crypto.cbcDecrypt(SessionKey.dfunc(r2), r1Blob.copyOfRange(0, 16), r1Blob.copyOfRange(16, 112))
                r1Int = pt96.copyOfRange(80, 96)
            } else {
                r1Int = requireLen(r1Int, 16, "session_key_r1_integrity")
            }
        } else {
            var hu = request.hu
            if (hu == null && !request.config.isNullOrEmpty()) {
                hu = SessionKey.deriveHuFromConfig(request.config)
            }
            val built = SessionKey.buildSessionKeyR1(
                r2, sk = request.sk, hu = hu, r1 = request.r1,
                iv = request.r1Iv, integrity = r1Int, rng = r1Rng,
            )
            r1Blob = built.sessionKeyR1
            r1Int = built.integrity
        }
        val check = SessionKey.verifySessionKeyR1(r2, r1Blob, r1Int!!)
        if (!check.valid) throw IllegalStateException("SessionKeyR1 failed the D(R2) AES-128-CBC integrity self-check")
        val meta = mapOf<String, Any?>(
            "r2_hex" to Crypto.bytesToHex(r2),
            "dask_hex" to Crypto.bytesToHex(check.dask),
            "r1_integrity_hex" to Crypto.bytesToHex(r1Int),
        )
        return SessionBlock(r2, r1Blob, r1Int, meta, r1 = check.r1, sk = check.sk)
    }

    fun generate(request: SpcRequest): SpcResult {
        require(request.keyUri.isNotEmpty()) { "key_uri must not be empty" }
        require(request.certDer.isNotEmpty()) { "cert_der must be non-empty bytes" }
        val leaf = SpcContainer.selectLeafCert(request.certDer)
        val (tllvRng, extRng, r1Rng) = makeRngs(request.seed)
        val block = buildSessionBlock(request, r1Rng)

        val spck: ByteArray
        val dataIv: ByteArray
        val movieId: ULong
        if (request.seed != null) {
            val seed = request.seed
            spck = request.spck?.let { requireLen(it, 16, "spck") }
                ?: PyRandom(BigInteger.valueOf(seed) xor BigInteger.valueOf(SEED_SPCK.toLong())).randbytes(16)
            dataIv = request.dataIv?.let { requireLen(it, 16, "data_iv") }
                ?: PyRandom(BigInteger.valueOf(seed) xor BigInteger.valueOf(SEED_IV.toLong())).randbytes(16)
            movieId = request.movieId ?: MovieId.generateMovieId(seed = seed.toUInt())
        } else {
            spck = request.spck?.let { requireLen(it, 16, "spck") }
                ?: ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
            dataIv = request.dataIv?.let { requireLen(it, 16, "data_iv") }
                ?: ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
            movieId = request.movieId ?: MovieId.generateMovieId()
        }
        val nowTs = request.now ?: (System.currentTimeMillis() / 1000)

        val ext80 = if (request.extDeviceAuthBody != null) {
            requireLen(request.extDeviceAuthBody, 80, "ext_device_auth_body")
        } else {
            Fields.buildExtDeviceAuthBody(
                request.certDer, nonce16 = request.extNonce16,
                tail32 = request.extTail32, rng = extRng)
        }
        val extCheck = Fields.decryptExtDeviceAuthBody(ext80, expectedCertDer = request.certDer)
        if (!extCheck.valid) {
            throw IllegalStateException("ExtDeviceAuthBlock body failed the K_EXT/IV_EXT self-check: ${extCheck.checks}")
        }

        val layout = Fields.sampleDefaultLayout(request.keyUri.toByteArray(Charsets.UTF_8).size, tllvRng)
        val tllvBytes = Tllv.buildTllvStream(
            keyUri = request.keyUri, adamId = request.adamId, movieId = movieId, now = nowTs,
            rngIn = tllvRng, layoutIn = layout, extDeviceAuthBody = ext80,
            sessionKeyR1Integrity = block.integrity, sessionKeyR1 = block.sessionKeyR1, r2 = block.r2,
        )

        val spcBytes = SpcContainer.buildSpc(tllvBytes, request.certDer, spck = spck, dataIv = dataIv)
        val parsed = SpcContainer.parseSpc(spcBytes, expectedCertDer = request.certDer, spck = spck)
        if (!parsed.valid) {
            throw IllegalStateException("Generated SPC failed the container self-check: ${parsed.checks}")
        }
        if (parsed.plaintextTllv == null || !parsed.plaintextTllv.contentEquals(tllvBytes)) {
            throw IllegalStateException("Generated SPC failed the AES-128-CBC round-trip verification")
        }

        val blocks = Tllv.parseTllvStream(parsed.plaintextTllv)
        val semCount = blocks.count { it.isSemantic }
        val summary = mutableMapOf<String, Any?>(
            "total_len" to parsed.totalLen,
            "header_len" to SpcContainer.SPC_V2_HEADER_LEN,
            "version" to parsed.version,
            "reserved" to parsed.reserved,
            "data_iv" to Crypto.bytesToHex(parsed.dataIv),
            "cert_hash" to Crypto.bytesToHex(parsed.certHash),
            "leaf_cert_index" to leaf.index,
            "leaf_cert_offset" to leaf.offset,
            "leaf_cert_len" to leaf.length,
            "payload_len" to parsed.payloadLen,
            "payload_blocks_16b" to parsed.payloadLen / 16,
            "tllv_total_blocks" to blocks.size,
            "tllv_semantic_blocks" to semCount,
            "tllv_padding_blocks" to blocks.size - semCount,
            "movie_id" to "0x${movieId.toString(16).padStart(16, '0')}",
            "movie_id_valid" to MovieId.isValidMovieId(movieId),
            "adam_id" to request.adamId,
            "key_uri" to request.keyUri,
            "now" to nowTs,
            "seed" to request.seed?.toString(),
            "self_check_valid" to true,
            "self_checks" to mapOf(
                "container_roundtrip" to true, "r1_integrity" to true, "ext_device_auth" to true),
        )
        summary.putAll(block.meta)
        val antiReplaySeed = blocks.firstOrNull { it.tag == 0x89C90F12204106B2uL }?.value
            ?: ByteArray(0)
        return SpcResult(spcBytes, tllvBytes, summary,
            r1 = block.r1, sk = block.sk, antiReplaySeed = antiReplaySeed)
    }

    data class InspectedBlock(
        val index: Int, val offset: Int, val tagHex: String, val name: String,
        val isSemantic: Boolean, val total: Int, val vlen: Int, val valueHex: String,
    )

    fun inspectSpc(
        data: ByteArray,
        expectedCertDer: ByteArray? = null,
        spck: ByteArray? = null,
        privateKey: java.security.PrivateKey? = null,
    ): Map<String, Any?> {
        if (data.size >= 4 && java.nio.ByteBuffer.wrap(data, 0, 4).order(java.nio.ByteOrder.BIG_ENDIAN).int == SpcContainer.SPC_V3_VERSION) {
            val parsedV3 = SpcContainer.parseSpcV3Container(
                data, expectedCertDer = expectedCertDer, masterKey = spck, privateKey = privateKey)
            val plain = parsedV3.plaintextTllv
            val out = mutableMapOf<String, Any?>(
                "valid" to parsedV3.valid, "version" to parsedV3.version,
                "checks" to parsedV3.checks, "decrypted" to (plain != null),
                "plaintext_tllv" to plain,
                "master_key" to parsedV3.masterKey, "data_iv" to parsedV3.dataIv,
                "payload_length" to parsedV3.payloadLength,
            )
            out["blocks"] = plain?.let {
                Tllv.parseTllvStream(it).map { b ->
                    InspectedBlock(b.index, b.offset, "0x${b.tag.toString(16).padStart(16, '0')}",
                        b.name, b.isSemantic, b.total, b.vlen, Crypto.bytesToHex(b.value))
                }
            }
            return out
        }
        val parsed = SpcContainer.parseSpc(
            data, expectedCertDer = expectedCertDer, spck = spck, privateKey = privateKey)
        val blocks = parsed.plaintextTllv?.let {
            Tllv.parseTllvStream(it).map { b ->
                InspectedBlock(b.index, b.offset, "0x${b.tag.toString(16).padStart(16, '0')}",
                    b.name, b.isSemantic, b.total, b.vlen, Crypto.bytesToHex(b.value))
            }
        }
        return mapOf(
            "total_len" to parsed.totalLen, "header_len" to SpcContainer.SPC_V2_HEADER_LEN,
            "version" to parsed.version, "reserved" to parsed.reserved,
            "data_iv" to Crypto.bytesToHex(parsed.dataIv),
            "wrapped_key" to Crypto.bytesToHex(parsed.wrappedKey),
            "cert_hash" to Crypto.bytesToHex(parsed.certHash),
            "payload_len" to parsed.payloadLen, "checks" to parsed.checks,
            "valid" to parsed.valid, "decrypted" to (parsed.plaintextTllv != null),
            "blocks" to blocks,
        )
    }

    fun applyTllvOptions(
        spcBytes: ByteArray,
        certDer: ByteArray,
        spck: ByteArray,
        options: SpcTllvOptions,
        seed: Long? = null,
        containerVersion: Int = SpcContainer.SPC_V2_VERSION,
    ): Pair<ByteArray, ByteArray> {
        val parsed = SpcContainer.parseSpc(spcBytes, spck = spck)
        if (!parsed.valid || parsed.plaintextTllv == null) {
            throw IllegalArgumentException("base SPC failed validation before TLLV alignment")
        }
        val aligned = transformTllvStream(parsed.plaintextTllv, options, seed)
        if (containerVersion == SpcContainer.SPC_V3_VERSION) {
            val built = SpcContainer.buildSpcV3Container(aligned, certDer, masterKey = spck)
            val verify = SpcContainer.parseSpcV3Container(built.data, expectedCertDer = certDer, masterKey = spck)
            if (!verify.valid) {
                throw IllegalStateException("aligned SPC v3 failed container validation: ${verify.checks}")
            }
            return built.data to aligned
        }
        require(containerVersion == SpcContainer.SPC_V2_VERSION) { "unsupported SPC container version: $containerVersion" }
        val rebuilt = SpcContainer.buildSpc(aligned, certDer, spck = spck, dataIv = parsed.dataIv)
        val verify = SpcContainer.parseSpc(rebuilt, expectedCertDer = certDer, spck = spck)
        if (!verify.valid) {
            throw IllegalStateException("aligned SPC failed container validation: ${verify.checks}")
        }
        return rebuilt to aligned
    }

    fun buildSpcV3Video(
        certDer: ByteArray,
        keyUri: String,
        adamId: Long,
        config: String? = null,
        spck: ByteArray? = null,
        seed: Long? = null,
        now: Long? = null,
        tllvOptions: SpcTllvOptions? = null,
        protocolVersionUsed: Int = 2,
        r2V3: ByteArray? = null,
        skR1V3: ByteArray? = null,
        extDeviceAuth: ByteArray? = null,
        deviceIdentity: ByteArray? = null,
        windowsExtContext: ByteArray? = null,
    ): SpcResult {
        val opts = if (tllvOptions == null) {
            SpcTllvOptions.windowsV3Video(
                protocolVersionUsed = protocolVersionUsed, extDeviceAuth = extDeviceAuth,
                deviceIdentity = deviceIdentity, r2V3 = r2V3, skR1V3 = skR1V3,
                windowsExtContext = windowsExtContext)
        } else {
            tllvOptions.copy(
                extDeviceAuth = extDeviceAuth ?: tllvOptions.extDeviceAuth,
                deviceIdentity = deviceIdentity ?: tllvOptions.deviceIdentity,
                r2V3 = r2V3 ?: tllvOptions.r2V3,
                skR1V3 = skR1V3 ?: tllvOptions.skR1V3,
                windowsExtContext = windowsExtContext ?: tllvOptions.windowsExtContext)
        }
        val spckBytes = when {
            spck != null -> requireLen(spck, 16, "spck")
            seed != null -> PyRandom(BigInteger.valueOf(seed) xor BigInteger.valueOf(SEED_SPCK.toLong())).randbytes(16)
            else -> ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        }
        val base = generate(SpcRequest(
            certDer = certDer, keyUri = keyUri, adamId = adamId, config = config,
            spck = spckBytes, seed = seed, now = now))
        val (v3Bytes, alignedPlain) = applyTllvOptions(
            base.data, certDer, spckBytes, opts, seed = seed,
            containerVersion = SpcContainer.SPC_V3_VERSION)
        val summary = base.summary.toMutableMap()
        summary["tllv_options"] = opts.describe()
        summary["spc_version"] = SpcContainer.SPC_V3_VERSION
        summary["container_len"] = v3Bytes.size
        summary["has_video_session_key"] = (opts.r2V3 != null && opts.skR1V3 != null)
        return SpcResult(v3Bytes, alignedPlain, summary)
    }
}
