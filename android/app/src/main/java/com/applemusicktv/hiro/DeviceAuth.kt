package com.applemusicktv.hiro

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ExtDeviceAuthBlock (88 B) and compact macOS DeviceIdentity (36 B) codecs —
 * port of kotone/device_auth.py.
 */
object DeviceAuth {

    const val EXT_DEVICE_AUTH_VERSION = 2
    const val EXT_DEVICE_AUTH_BODY_LEN = 80
    const val EXT_DEVICE_AUTH_TOTAL_LEN = 88
    const val EXT_DEVICE_AUTH_NONCE_LEN = 16
    const val EXT_DEVICE_AUTH_CERT_SHA1_LEN = 20
    const val EXT_DEVICE_AUTH_SESSION_MATERIAL_LEN = 32
    val EXT_DEVICE_AUTH_FLAGS: Int = 0x14080100
    const val EXT_DEVICE_AUTH_TYPE = 4
    const val EXT_DEVICE_AUTH_TYPE_MACOS = 2
    const val MACOS_DEVICE_IDENTITY_LEN = 36

    private fun requireLen(value: ByteArray, size: Int, name: String): ByteArray {
        require(value.size == size) { "$name must be $size bytes, got ${value.size}" }
        return value
    }

    fun resolveExtDeviceAuthCertSha1(certSha1: ByteArray? = null, certDer: ByteArray? = null): ByteArray {
        if (certSha1 != null) return requireLen(certSha1, EXT_DEVICE_AUTH_CERT_SHA1_LEN, "cert_sha1")
        require(certDer != null && certDer.isNotEmpty()) {
            "either cert_sha1 or cert_der is required for ExtDeviceAuthBlock"
        }
        return try {
            SpcContainer.selectLeafCert(certDer).sha1
        } catch (e: IllegalArgumentException) {
            Crypto.sha1(SpcContainer.splitDerCerts(certDer)[0].second)
        }
    }

    fun encodeExtDeviceAuthValue(body: ByteArray, version: Int = EXT_DEVICE_AUTH_VERSION): ByteArray {
        require(body.isNotEmpty()) { "ext_device_auth body must not be empty" }
        return ByteBuffer.allocate(8 + body.size).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(version); putInt(body.size); put(body)
        }.array()
    }

    fun encodeExtDeviceAuthPlaintext(
        certSha1: ByteArray? = null,
        certDer: ByteArray? = null,
        nonce: ByteArray? = null,
        sessionMaterial: ByteArray? = null,
        flags: Int = EXT_DEVICE_AUTH_FLAGS,
        authType: Int = EXT_DEVICE_AUTH_TYPE,
    ): ByteArray {
        val nonceBytes = if (nonce != null) requireLen(nonce, EXT_DEVICE_AUTH_NONCE_LEN, "nonce")
            else ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val certDigest = resolveExtDeviceAuthCertSha1(certSha1, certDer)
        val material = if (sessionMaterial != null)
            requireLen(sessionMaterial, EXT_DEVICE_AUTH_SESSION_MATERIAL_LEN, "session_material")
            else ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        return nonceBytes +
            ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
                .putInt(flags).putInt(authType).array() +
            certDigest +
            ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(material.size).array() +
            material
    }

    fun encodeExtDeviceAuthBlock(
        certSha1: ByteArray? = null,
        certDer: ByteArray? = null,
        nonce: ByteArray? = null,
        sessionMaterial: ByteArray? = null,
        plaintextBody: ByteArray? = null,
        flags: Int = EXT_DEVICE_AUTH_FLAGS,
        authType: Int = EXT_DEVICE_AUTH_TYPE,
        version: Int = EXT_DEVICE_AUTH_VERSION,
    ): ByteArray {
        val bodyPlain = if (plaintextBody != null) requireLen(plaintextBody, EXT_DEVICE_AUTH_BODY_LEN, "plaintext_body")
            else encodeExtDeviceAuthPlaintext(certSha1, certDer, nonce, sessionMaterial, flags, authType)
        val encrypted = SpcContainer.aes128CbcEncryptNoPad(Fields.K_EXT, Fields.IV_EXT, bodyPlain)
        return encodeExtDeviceAuthValue(encrypted, version)
    }

    data class DecodedExtDeviceAuthBlock(
        val version: Int, val bodyLen: Int, val nonce: ByteArray, val flags: Int,
        val authType: Int, val certSha1: ByteArray, val sessionMaterialLen: Int,
        val sessionMaterial: ByteArray, val plaintextBody: ByteArray,
    )

    fun decodeExtDeviceAuthBlock(raw: ByteArray): DecodedExtDeviceAuthBlock {
        require(raw.size == EXT_DEVICE_AUTH_TOTAL_LEN) { "ExtDeviceAuthBlock must be 88 bytes, got ${raw.size}" }
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        val version = bb.int; val bodyLen = bb.int
        require(bodyLen == EXT_DEVICE_AUTH_BODY_LEN) { "ExtDeviceAuthBlock body length must be 80 bytes, got $bodyLen" }
        val bodyPlain = SpcContainer.aes128CbcDecryptNoPad(Fields.K_EXT, Fields.IV_EXT, raw.copyOfRange(8, raw.size))
        val flags = ByteBuffer.wrap(bodyPlain, 16, 4).order(ByteOrder.BIG_ENDIAN).int
        val authType = ByteBuffer.wrap(bodyPlain, 20, 4).order(ByteOrder.BIG_ENDIAN).int
        val materialLen = ByteBuffer.wrap(bodyPlain, 44, 4).order(ByteOrder.BIG_ENDIAN).int
        return DecodedExtDeviceAuthBlock(
            version, bodyLen, bodyPlain.copyOfRange(0, 16), flags, authType,
            bodyPlain.copyOfRange(24, 44), materialLen,
            bodyPlain.copyOfRange(48, 80), bodyPlain,
        )
    }

    fun encodeMacosDeviceIdentityValue(
        platformUuid: ByteArray,
        version: Int = 1, flags: Int = 0, osVersion: Int = 0,
    ): ByteArray {
        val uuidBytes = requireLen(platformUuid, 16, "platform_uuid")
        val bb = ByteBuffer.allocate(36).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(version); bb.putInt(flags); bb.put(uuidBytes); bb.putInt(0); bb.putInt(0); bb.putInt(osVersion)
        return bb.array()
    }

    fun encodeMacosDeviceIdentityFromUuid(
        ioPlatformUuid: String,
        version: Int = 1, flags: Int = 0, osVersion: Int = 0,
    ): ByteArray {
        val uuid = try {
            java.util.UUID.fromString(ioPlatformUuid.trim())
        } catch (e: Exception) {
            throw IllegalArgumentException("io_platform_uuid must be a valid UUID string", e)
        }
        val bytes = ByteArray(16)
        ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(uuid.mostSignificantBits); putLong(uuid.leastSignificantBits)
        }
        return encodeMacosDeviceIdentityValue(bytes, version, flags, osVersion)
    }

    data class DecodedMacosDeviceIdentity(
        val version: Int, val flags: Int, val platformUuid: ByteArray,
        val platformUuidStr: String, val reserved0: Int, val reserved1: Int, val osVersion: Int,
    )

    fun decodeMacosDeviceIdentityValue(raw: ByteArray): DecodedMacosDeviceIdentity {
        requireLen(raw, MACOS_DEVICE_IDENTITY_LEN, "device_identity")
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        val version = bb.int; val flags = bb.int
        val uuidBytes = raw.copyOfRange(8, 24)
        bb.position(24)
        val reserved0 = bb.int; val reserved1 = bb.int; val osVersion = bb.int
        val uuidStr = ByteBuffer.wrap(uuidBytes).order(ByteOrder.BIG_ENDIAN).let {
            java.util.UUID(it.long, it.long).toString().uppercase()
        }
        return DecodedMacosDeviceIdentity(version, flags, uuidBytes, uuidStr, reserved0, reserved1, osVersion)
    }
}
