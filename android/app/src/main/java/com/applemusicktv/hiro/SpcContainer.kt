package com.applemusicktv.hiro

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import java.security.spec.MGF1ParameterSpec

/**
 * SPC v2/v3 container builder+parser — port of kotone/container.py.
 * v2 header (304 B): version=2 | reserved=0 | dataIV(16) | wrappedKey RSA-OAEP-SHA256(256)
 * | certHash SHA1(leaf)(20) | payloadLen(4) | AES-128-CBC payload.
 */
object SpcContainer {

    const val SPC_V2_VERSION = 2
    const val SPC_V2_RESERVED = 0
    const val SPC_V2_HEADER_LEN = 304
    const val SPC_V3_VERSION = 3
    const val SPC_V3_RESERVED = 0
    const val SPC_V3_HEADER_LEN = 328
    const val SPC_V3_INTEGRITY_TAG_LEN = 16
    const val SPC_V3_MIN_LEN = SPC_V3_HEADER_LEN + SPC_V3_INTEGRITY_TAG_LEN
    const val SPC_V3_WRAPPED_KEY_LEN = 256
    const val SPC_V3_CERT_HASH_LEN = 32

    val SPC_V3_PROTOCOL_VERSION_UUID: ByteArray = Crypto.hexToBytes("6644ff2ba87c99b6ff9655270cd068a6")
    private val SPC_V3_ENCRYPTION_KEY_SEED: ByteArray = Crypto.hexToBytes("70d1e6c34f07e849b3a624340f4f176d")
    private val SPC_V3_INTEGRITY_KEY_SEED: ByteArray = Crypto.hexToBytes("96d3435f6ef08d7d121fa86b253e4ac9")
    private val SPC_V3_ENCRYPTION_IV_SEED: ByteArray = Crypto.hexToBytes("c11b3ed1a3803f4e1322a08803145ac6")

    const val OFF_VERSION = 0x00
    const val OFF_RESERVED = 0x04
    const val OFF_DATA_IV = 0x08
    const val OFF_WRAPPED_KEY = 0x18
    const val OFF_CERT_HASH = 0x118
    const val OFF_PAYLOAD_LEN = 0x12C
    const val OFF_PAYLOAD = 0x130
    const val LEN_DATA_IV = 16
    const val LEN_SPCK = 16
    const val LEN_WRAPPED_KEY = 256
    const val LEN_CERT_HASH = 20

    fun splitDerCerts(certBundle: ByteArray): List<Pair<Int, ByteArray>> {
        require(certBundle.isNotEmpty()) { "Empty certificate buffer" }
        val out = mutableListOf<Pair<Int, ByteArray>>()
        var off = 0
        val total = certBundle.size
        while (off < total) {
            require(off + 2 <= total && certBundle[off].toInt() == 0x30) {
                "Expected ASN.1 SEQUENCE (0x30) at offset $off"
            }
            val lenByte = certBundle[off + 1].toInt() and 0xFF
            val elemLen: Int
            if (lenByte and 0x80 != 0) {
                val numOctets = lenByte and 0x7F
                require(numOctets != 0 && off + 2 + numOctets <= total) {
                    "Invalid DER indefinite/truncated length at offset $off"
                }
                var bodyLen = 0
                for (i in 0 until numOctets) {
                    bodyLen = (bodyLen shl 8) or (certBundle[off + 2 + i].toInt() and 0xFF)
                }
                elemLen = 2 + numOctets + bodyLen
            } else {
                elemLen = 2 + lenByte
            }
            require(off + elemLen <= total) {
                "DER certificate at offset $off extends beyond buffer ($off + $elemLen > $total)"
            }
            out.add(off to certBundle.copyOfRange(off, off + elemLen))
            off += elemLen
        }
        return out
    }

    data class LeafCert(
        val index: Int, val offset: Int, val length: Int, val der: ByteArray,
        val sha1: ByteArray, val publicKey: RSAPublicKey, val keySize: Int, val subject: String,
    )

    fun selectLeafCert(certBundle: ByteArray): LeafCert {
        val entries = splitDerCerts(certBundle)
        val cf = CertificateFactory.getInstance("X.509")
        val parsed = entries.mapIndexed { idx, (off, raw) ->
            val cert = cf.generateCertificate(raw.inputStream())
            val pub = cert.publicKey
            require(pub is RSAPublicKey) { "cert[$idx] public key is not RSA" }
            LeafCert(idx, off, raw.size, raw, Crypto.sha1(raw), pub, pub.modulus.bitLength(),
                "")
        }
        val rsa2048 = parsed.filter { it.keySize == 2048 }
        if (rsa2048.isEmpty()) {
            val sizes = parsed.joinToString(", ") { "(${it.index}, ${it.keySize}, ${it.subject})" }
            throw IllegalArgumentException("No RSA-2048 leaf certificate found in bundle: $sizes")
        }
        return rsa2048.last()
    }

    /** First RSA cert (2048 required) as (der, publicKey) — SPC v3 leaf rule (no fallback). */
    fun selectRsa2048LeafCertV3(certBundle: ByteArray): Pair<ByteArray, RSAPublicKey> {
        val cf = CertificateFactory.getInstance("X.509")
        var fallbackSeen = false
        for ((_, der) in splitDerCerts(certBundle)) {
            val pub = cf.generateCertificate(der.inputStream()).publicKey
            if (pub is RSAPublicKey) {
                if (pub.modulus.bitLength() == 2048) return der to pub
                fallbackSeen = true
            }
        }
        if (fallbackSeen) throw IllegalArgumentException("SPC v3 requires a 2048-bit RSA leaf certificate")
        throw IllegalArgumentException("no RSA certificate found in certificate bundle")
    }

    fun certSha1(certDer: ByteArray): ByteArray = selectLeafCert(certDer).sha1

    private fun oaep(mode: Int, key: java.security.Key): Cipher {
        val spec = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
        return Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply { init(mode, key, spec) }
    }

    fun rsaOaepSha256Encrypt(publicKey: RSAPublicKey, plaintext: ByteArray): ByteArray {
        require(publicKey.modulus.bitLength() == 2048) { "RSA-2048 public key is required for SPC v2" }
        val wrapped = oaep(Cipher.ENCRYPT_MODE, publicKey).doFinal(plaintext)
        require(wrapped.size == LEN_WRAPPED_KEY) { "Unexpected wrapped key length ${wrapped.size} != $LEN_WRAPPED_KEY" }
        return wrapped
    }

    fun rsaOaepSha256Decrypt(privateKey: PrivateKey, ciphertext: ByteArray): ByteArray {
        require(ciphertext.size == LEN_WRAPPED_KEY) { "Expected $LEN_WRAPPED_KEY-byte wrapped key, got ${ciphertext.size}" }
        return oaep(Cipher.DECRYPT_MODE, privateKey).doFinal(ciphertext)
    }

    fun aes128CbcEncryptNoPad(key: ByteArray, iv: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == LEN_SPCK) { "AES-128 key must be 16 bytes, got ${key.size}" }
        require(iv.size == LEN_DATA_IV) { "AES-128-CBC IV must be 16 bytes, got ${iv.size}" }
        require(plaintext.isNotEmpty() && plaintext.size % 16 == 0) {
            "Plaintext TLLV length must be a positive multiple of 16, got ${plaintext.size}"
        }
        return Crypto.cbcEncrypt(key, iv, plaintext)
    }

    fun aes128CbcDecryptNoPad(key: ByteArray, iv: ByteArray, ciphertext: ByteArray): ByteArray {
        require(key.size == LEN_SPCK) { "AES-128 key must be 16 bytes, got ${key.size}" }
        require(iv.size == LEN_DATA_IV) { "AES-128-CBC IV must be 16 bytes, got ${iv.size}" }
        require(ciphertext.isNotEmpty() && ciphertext.size % 16 == 0) {
            "Encrypted payload length must be a positive multiple of 16, got ${ciphertext.size}"
        }
        return Crypto.cbcDecrypt(key, iv, ciphertext)
    }

    fun aes128EcbEncrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == 16) { "AES-128 key must be 16 bytes, got ${key.size}" }
        require(plaintext.isNotEmpty() && plaintext.size % 16 == 0) {
            "ECB plaintext length must be a positive multiple of 16, got ${plaintext.size}"
        }
        return Crypto.ecbEncrypt(key, plaintext)
    }

    fun aes128EcbDecrypt(key: ByteArray, ciphertext: ByteArray): ByteArray {
        require(key.size == 16) { "AES-128 key must be 16 bytes, got ${key.size}" }
        require(ciphertext.isNotEmpty() && ciphertext.size % 16 == 0) {
            "ECB ciphertext length must be a positive multiple of 16, got ${ciphertext.size}"
        }
        return Crypto.ecbDecrypt(key, ciphertext)
    }

    fun buildSpc(
        tllvBytes: ByteArray,
        certDer: ByteArray,
        spck: ByteArray? = null,
        dataIv: ByteArray? = null,
    ): ByteArray {
        require(tllvBytes.isNotEmpty() && tllvBytes.size % 16 == 0) {
            "tllv_bytes length must be a positive multiple of 16, got ${tllvBytes.size}"
        }
        val key = spck ?: ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val iv = dataIv ?: ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        require(key.size == LEN_SPCK) { "spck must be 16 bytes, got ${key.size}" }
        require(iv.size == LEN_DATA_IV) { "data_iv must be 16 bytes, got ${iv.size}" }
        val leaf = selectLeafCert(certDer)
        val wrappedKey = rsaOaepSha256Encrypt(leaf.publicKey, key)
        val payload = aes128CbcEncryptNoPad(key, iv, tllvBytes)
        val header = ByteBuffer.allocate(SPC_V2_HEADER_LEN).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(SPC_V2_VERSION); putInt(SPC_V2_RESERVED); put(iv); put(wrappedKey); put(leaf.sha1); putInt(payload.size)
        }.array()
        return header + payload
    }

    data class ParsedSpc(
        val totalLen: Int, val version: Int, val reserved: Int, val dataIv: ByteArray,
        val wrappedKey: ByteArray, val certHash: ByteArray, val payloadLen: Int, val payload: ByteArray,
        val unwrappedSpck: ByteArray?, val plaintextTllv: ByteArray?,
        val checks: Map<String, Boolean>,
    ) {
        val valid: Boolean get() = checks.values.all { it }
    }

    fun parseSpc(
        data: ByteArray,
        expectedCertDer: ByteArray? = null,
        expectedCertHash: ByteArray? = null,
        spck: ByteArray? = null,
        privateKey: PrivateKey? = null,
    ): ParsedSpc {
        require(data.size >= SPC_V2_HEADER_LEN) { "SPC buffer too short: ${data.size} < $SPC_V2_HEADER_LEN" }
        val bb = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        val version = bb.getInt(OFF_VERSION)
        val reserved = bb.getInt(OFF_RESERVED)
        val dataIv = data.copyOfRange(OFF_DATA_IV, OFF_WRAPPED_KEY)
        val wrappedKey = data.copyOfRange(OFF_WRAPPED_KEY, OFF_CERT_HASH)
        val cHash = data.copyOfRange(OFF_CERT_HASH, OFF_PAYLOAD_LEN)
        val payloadLen = bb.getInt(OFF_PAYLOAD_LEN)
        val payload = data.copyOfRange(OFF_PAYLOAD, data.size)

        val expHash: ByteArray? = when {
            expectedCertHash != null -> expectedCertHash
            expectedCertDer != null -> certSha1(expectedCertDer)
            else -> null
        }
        val checks = mutableMapOf(
            "version_eq_2" to (version == SPC_V2_VERSION),
            "reserved_eq_0" to (reserved == SPC_V2_RESERVED),
            "wrapped_len_256" to (wrappedKey.size == LEN_WRAPPED_KEY),
            "cert_hash_len_20" to (cHash.size == LEN_CERT_HASH),
            "payload_non_empty" to (payloadLen > 0),
            "payload_len_mod16" to (payloadLen % 16 == 0),
            "size_conservation" to (SPC_V2_HEADER_LEN + payloadLen == data.size),
        )
        if (expHash != null) checks["cert_hash_match"] = cHash.contentEquals(expHash)

        var unwrappedSpck: ByteArray? = null
        if (privateKey != null) {
            unwrappedSpck = rsaOaepSha256Decrypt(privateKey, wrappedKey)
            checks["oaep_unwrap_len_16"] = unwrappedSpck.size == LEN_SPCK
            if (spck != null) checks["oaep_spck_match"] = unwrappedSpck.contentEquals(spck)
        }
        val decryptKey = unwrappedSpck ?: spck
        var plaintext: ByteArray? = null
        if (decryptKey != null && checks["size_conservation"] == true &&
            checks["payload_len_mod16"] == true && checks["payload_non_empty"] == true) {
            plaintext = aes128CbcDecryptNoPad(decryptKey, dataIv, payload)
        }
        return ParsedSpc(data.size, version, reserved, dataIv, wrappedKey, cHash,
            payloadLen, payload, unwrappedSpck, plaintext, checks)
    }

    fun deriveSpcV3Keys(masterKey: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
        require(masterKey.size == 16) { "master_key must be 16 bytes, got ${masterKey.size}" }
        return Triple(
            aes128EcbEncrypt(masterKey, SPC_V3_ENCRYPTION_KEY_SEED),
            aes128EcbEncrypt(masterKey, SPC_V3_ENCRYPTION_IV_SEED),
            aes128EcbEncrypt(masterKey, SPC_V3_INTEGRITY_KEY_SEED),
        )
    }

    /** AES-128-CMAC (RFC 4493) over the data, manual subkey derivation. */
    fun computeSpcV3Cmac(integrityKey: ByteArray, data: ByteArray): ByteArray {
        require(integrityKey.size == 16) { "integrity_key must be 16 bytes, got ${integrityKey.size}" }
        fun dbl(b: ByteArray): ByteArray {
            val out = ByteArray(16)
            var carry = 0
            for (i in 15 downTo 0) {
                val v = b[i].toInt() and 0xFF
                out[i] = ((v shl 1) or carry).toByte()
                carry = v ushr 7
            }
            if (carry != 0) out[15] = (out[15].toInt() xor 0x87).toByte()
            return out
        }
        val l = Crypto.ecbEncrypt(integrityKey, ByteArray(16))
        val k1 = dbl(l)
        val k2 = dbl(k1)
        val nBlocks = maxOf(1, (data.size + 15) / 16)
        var x = ByteArray(16)
        for (i in 0 until nBlocks) {
            val isLast = i == nBlocks - 1
            val start = i * 16
            val remaining = data.size - start
            val block = ByteArray(16)
            if (isLast) {
                if (remaining == 16) {
                    for (j in 0 until 16) block[j] = (data[start + j].toInt() xor k1[j].toInt()).toByte()
                } else {
                    if (remaining > 0) data.copyInto(block, 0, start, start + remaining)
                    block[remaining.coerceAtLeast(0)] = (block[remaining.coerceAtLeast(0)].toInt() xor 0x80).toByte()
                    for (j in 0 until 16) block[j] = (block[j].toInt() xor k2[j].toInt()).toByte()
                }
            } else {
                for (j in 0 until 16) block[j] = data[start + j]
            }
            val input = ByteArray(16) { (x[it].toInt() xor block[it].toInt()).toByte() }
            x = Crypto.ecbEncrypt(integrityKey, input)
        }
        return x
    }

    data class BuiltSpcV3(val data: ByteArray, val masterKey: ByteArray, val dataIv: ByteArray)

    fun buildSpcV3Container(
        plaintextTllv: ByteArray,
        certDer: ByteArray,
        masterKey: ByteArray? = null,
        protocolVersionUuid: ByteArray = SPC_V3_PROTOCOL_VERSION_UUID,
    ): BuiltSpcV3 {
        require(plaintextTllv.isNotEmpty() && plaintextTllv.size % 16 == 0) {
            "SPC v3 plaintext TLLV payload must be non-empty and 16-byte aligned, got ${plaintextTllv.size}"
        }
        require(protocolVersionUuid.size == 16) { "protocol_version_uuid must be 16 bytes, got ${protocolVersionUuid.size}" }
        val mk = masterKey ?: ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        require(mk.size == 16) { "master_key must be 16 bytes, got ${mk.size}" }
        val (leafDer, pubKey) = selectRsa2048LeafCertV3(certDer)
        val wrappedKey = rsaOaepSha256Encrypt(pubKey, mk)
        require(wrappedKey.size == SPC_V3_WRAPPED_KEY_LEN) { "wrapped master key must be 256 bytes, got ${wrappedKey.size}" }
        val certHash256 = Crypto.sha256(leafDer)
        val (encKey, encIv, intKey) = deriveSpcV3Keys(mk)
        val encPayload = aes128CbcEncryptNoPad(encKey, encIv, plaintextTllv)
        val lenField = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            put(ByteArray(12)); putInt(encPayload.size)
        }.array()
        val cmacInput = wrappedKey + certHash256 + lenField + encPayload
        val integrityTag = computeSpcV3Cmac(intKey, cmacInput)
        val raw = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(SPC_V3_VERSION); putInt(SPC_V3_RESERVED)
        }.array() + protocolVersionUuid + cmacInput + integrityTag
        return BuiltSpcV3(raw, mk.copyOf(), encIv)
    }

    data class ParsedSpcV3(
        val valid: Boolean, val version: Int?, val checks: Map<String, Boolean>,
        val plaintextTllv: ByteArray?, val masterKey: ByteArray?, val dataIv: ByteArray?,
        val payloadLength: Int?,
    )

    fun parseSpcV3Container(
        spcBytes: ByteArray,
        expectedCertDer: ByteArray? = null,
        masterKey: ByteArray? = null,
        privateKey: PrivateKey? = null,
    ): ParsedSpcV3 {
        val checks = mutableMapOf<String, Boolean>()
        if (spcBytes.size < SPC_V3_MIN_LEN) {
            checks["min_length"] = false
            return ParsedSpcV3(false, null, checks, null, null, null, null)
        }
        checks["min_length"] = true
        val bb = ByteBuffer.wrap(spcBytes).order(ByteOrder.BIG_ENDIAN)
        val version = bb.getInt(0); val reserved = bb.getInt(4)
        val protoUuid = spcBytes.copyOfRange(8, 24)
        val wrappedKey = spcBytes.copyOfRange(24, 280)
        val certHash256 = spcBytes.copyOfRange(280, 312)
        val reservedPad = spcBytes.copyOfRange(312, 324)
        val payloadLength = bb.getInt(324)
        val expectedTotal = SPC_V3_HEADER_LEN + payloadLength + SPC_V3_INTEGRITY_TAG_LEN
        checks["version_is_3"] = version == SPC_V3_VERSION
        checks["reserved_zero"] = reserved == SPC_V3_RESERVED
        checks["protocol_version_uuid"] = protoUuid.contentEquals(SPC_V3_PROTOCOL_VERSION_UUID)
        checks["reserved_pad_zero"] = reservedPad.contentEquals(ByteArray(12))
        checks["payload_aligned_16"] = payloadLength > 0 && payloadLength % 16 == 0
        checks["length_matches"] = spcBytes.size == expectedTotal
        if (expectedCertDer != null) {
            val (leafDer, _) = selectRsa2048LeafCertV3(expectedCertDer)
            checks["cert_hash_matches"] = certHash256.contentEquals(Crypto.sha256(leafDer))
        }
        val encPayload = if (checks["length_matches"] == true)
            spcBytes.copyOfRange(SPC_V3_HEADER_LEN, SPC_V3_HEADER_LEN + payloadLength) else ByteArray(0)
        val integrityTag = if (checks["length_matches"] == true)
            spcBytes.copyOfRange(SPC_V3_HEADER_LEN + payloadLength, spcBytes.size) else ByteArray(0)

        var mkResolved: ByteArray? = null
        if (masterKey != null) {
            require(masterKey.size == 16) { "master_key must be 16 bytes, got ${masterKey.size}" }
            mkResolved = masterKey
        } else if (privateKey != null && checks["length_matches"] == true) {
            try {
                val dec = rsaOaepSha256Decrypt(privateKey, wrappedKey)
                if (dec.size >= 16) { mkResolved = dec.copyOf(16); checks["rsa_decrypt_ok"] = true }
                else checks["rsa_decrypt_ok"] = false
            } catch (e: Exception) {
                checks["rsa_decrypt_ok"] = false
            }
        }
        var encIv: ByteArray? = null
        var plaintext: ByteArray? = null
        if (mkResolved != null && checks["length_matches"] == true && checks["payload_aligned_16"] == true) {
            val (encKey, iv2, intKey) = deriveSpcV3Keys(mkResolved)
            encIv = iv2
            val calc = computeSpcV3Cmac(intKey, spcBytes.copyOfRange(24, SPC_V3_HEADER_LEN + payloadLength))
            checks["cmac_valid"] = calc.contentEquals(integrityTag)
            if (checks["cmac_valid"] == true) {
                plaintext = aes128CbcDecryptNoPad(encKey, iv2, encPayload)
            }
        }
        return ParsedSpcV3(checks.values.all { it }, version, checks, plaintext, mkResolved, encIv, payloadLength)
    }
}
