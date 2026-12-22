package com.applemusicktv.hiro

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Configurable SPC TLLV options, client presets, and stream alignment —
 * port of kotone/options.py.
 */
data class SpcTllvOptions(
    val securityLevel: ULong = SECURITY_LEVEL_MAIN,
    val securityLevelKdl: Int = 0,
    val capabilitiesLow: Int = CAPABILITIES_MAIN,
    val capabilitiesHigh: Int = 0,
    val protocolVersionUsed: Int = 1,
    val protocolVersionsSupported: List<Int> = listOf(1, 2),
    val supportedKeyFormats: List<ULong>? = DEFAULT_SUPPORTED_KEY_FORMATS,
    val deviceType: ULong? = null,
    val deviceOsVersion: Int = 0x000F0000,
    val deviceClass: Int = 1,
    val kextDenyListVersion: Int? = null,
    val streamingIndicator: ULong? = null,
    val windowsExtFlags: Int? = null,
    val windowsExtContext: ByteArray? = null,
    val extDeviceAuth: ByteArray? = null,
    val deviceIdentity: ByteArray? = null,
    val r2V3: ByteArray? = null,
    val skR1V3: ByteArray? = null,
    val macosPlatformExt: ByteArray? = null,
    val appleSiliconAttestation: ByteArray? = null,
    val appleSiliconChipId: ByteArray? = null,
) {
    companion object {
        val SECURITY_LEVEL_AUDIO = 0x17D99D574EED567DuL
        val SECURITY_LEVEL_BASELINE = 0x32F0004966A5C4F8uL
        val SECURITY_LEVEL_MAIN = 0x4E7FD92421D588B4uL
        const val CAPABILITIES_BASELINE = 0x5F
        const val CAPABILITIES_MAIN = 0x7F
        val DEVICE_TYPE_ANDROID = 0x61F568A4799CEF9BuL
        val DEVICE_TYPE_MAC = 0x358C41B1EC78F599uL
        val DEVICE_TYPE_IOS = 0x8551FD5E31F479B3uL
        val DEVICE_TYPE_TV = 0xC1500767C86C1FAEuL
        val DEVICE_TYPE_WINDOWS = 0xFFFFFFFFF1832AC9uL
        val KEY_FORMAT_V1_ENCRYPTED_CK = 0x58B38165AF0E3D5AuL
        val KEY_FORMAT_EXTENDED_ALT = 0xC548FE97476B5220uL
        val KEY_FORMAT_VIDEO_EXTENDED = 0x657F8B8DA628EF83uL
        val DEFAULT_SUPPORTED_KEY_FORMATS = listOf(
            KEY_FORMAT_V1_ENCRYPTED_CK, KEY_FORMAT_EXTENDED_ALT, KEY_FORMAT_VIDEO_EXTENDED)
        val MACOS_SUPPORTED_KEY_FORMATS = DEFAULT_SUPPORTED_KEY_FORMATS
        val KEY_FORMAT_V1_ENCRYPTED_CK_WINDOWS = 0xFFFFFFFFAF0E3D5AuL
        val KEY_FORMAT_EXTENDED_ALT_WINDOWS = 0x00000000476B5220uL
        val KEY_FORMAT_VIDEO_EXTENDED_WINDOWS = 0xFFFFFFFFA628EF83uL
        val WINDOWS_SUPPORTED_KEY_FORMATS = listOf(
            KEY_FORMAT_V1_ENCRYPTED_CK_WINDOWS, KEY_FORMAT_EXTENDED_ALT_WINDOWS, KEY_FORMAT_VIDEO_EXTENDED_WINDOWS)
        val WINDOWS_PROTOCOL_VERSIONS_SUPPORTED = listOf(1, 2, 4)
        val MACOS_PROTOCOL_VERSIONS_SUPPORTED = listOf(1, 2, 4)
        val STREAMING_INDICATOR_DEFAULT = 0xABB0256A31843974uL
        val STREAMING_INDICATOR_ALT = 0xB25E8ADBEE01F4D5uL
        val WINDOWS_EXT_CONTEXT_MAGIC: Int = 0x87E5AC08.toInt()
        val SKR1_V3_VERSION_UUID: ByteArray = Crypto.hexToBytes("6de84b4dcbe428b1c3d5a6cc0dcfaa34")
        const val SKR1_V3_MAX_LEN = 256
        const val R2_V3_MAX_LEN = 64
        const val MACOS_PLATFORM_EXT_LEN = 8
        const val APPLE_SILICON_CHIP_ID_LEN = 28

        // Extended TLLV tags (kotone.tllv extended set)
        val TAG_SUPPORTED_KEY_FORMATS = 0x8D8E84FA6CC35EB7uL
        val TAG_KEXT_DENY_LIST = 0x70ECA6573388E329uL
        val TAG_DEVICE_IDENTITY = 0x94C17CD676C69B59uL
        val TAG_SKR1_V3 = 0x697AF6213858562FuL
        val TAG_R2_V3 = 0xDB30B89DCB5834B3uL
        val TAG_WINDOWS_EXT_CONTEXT = 0xC7C67FDBAF10FB7EuL
        val TAG_WINDOWS_EXT_FLAGS = 0xCDE1413EB749A58CuL
        val TAG_MACOS_PLATFORM_EXT = 0x44D4A37A8E2A749EuL
        val TAG_APPLE_SILICON_ATTESTATION = 0x43EFAE046D5449A5uL
        val TAG_APPLE_SILICON_CHIP_ID = 0x756440E240499F70uL

        fun referenceClient() = SpcTllvOptions(
            securityLevel = SECURITY_LEVEL_MAIN, capabilitiesLow = CAPABILITIES_MAIN,
            protocolVersionUsed = 1, protocolVersionsSupported = listOf(1, 2),
            supportedKeyFormats = DEFAULT_SUPPORTED_KEY_FORMATS, deviceType = DEVICE_TYPE_MAC)

        fun windowsClient() = SpcTllvOptions(
            securityLevel = SECURITY_LEVEL_MAIN, securityLevelKdl = 0,
            capabilitiesLow = CAPABILITIES_MAIN, capabilitiesHigh = 0,
            protocolVersionUsed = 1, protocolVersionsSupported = WINDOWS_PROTOCOL_VERSIONS_SUPPORTED,
            supportedKeyFormats = WINDOWS_SUPPORTED_KEY_FORMATS, deviceType = DEVICE_TYPE_WINDOWS,
            deviceOsVersion = 0, deviceClass = 1, streamingIndicator = null, windowsExtFlags = 0)

        fun windowsV3Video(
            protocolVersionUsed: Int = 2,
            extDeviceAuth: ByteArray? = null,
            deviceIdentity: ByteArray? = null,
            r2V3: ByteArray? = null,
            skR1V3: ByteArray? = null,
            windowsExtContext: ByteArray? = null,
        ) = windowsClient().copy(
            protocolVersionUsed = protocolVersionUsed, extDeviceAuth = extDeviceAuth,
            deviceIdentity = deviceIdentity, r2V3 = r2V3, skR1V3 = skR1V3,
            windowsExtContext = windowsExtContext)

        fun macosClient(
            main: Boolean = true,
            deviceOsVersion: Int = 0x001A0703,
            kextDenyListVersion: Int? = 0,
            protocolVersionUsed: Int = 1,
            extDeviceAuth: ByteArray? = null,
            deviceIdentity: ByteArray? = null,
            windowsExtContext: ByteArray? = null,
            macosPlatformExt: ByteArray? = null,
            appleSiliconAttestation: ByteArray? = null,
            appleSiliconChipId: ByteArray? = null,
            r2V3: ByteArray? = null,
            skR1V3: ByteArray? = null,
        ) = SpcTllvOptions(
            securityLevel = if (main) SECURITY_LEVEL_MAIN else SECURITY_LEVEL_BASELINE,
            securityLevelKdl = 0,
            capabilitiesLow = if (main) CAPABILITIES_MAIN else CAPABILITIES_BASELINE,
            capabilitiesHigh = 0, protocolVersionUsed = protocolVersionUsed,
            protocolVersionsSupported = MACOS_PROTOCOL_VERSIONS_SUPPORTED,
            supportedKeyFormats = MACOS_SUPPORTED_KEY_FORMATS, deviceType = DEVICE_TYPE_MAC,
            deviceOsVersion = deviceOsVersion, deviceClass = 1,
            kextDenyListVersion = kextDenyListVersion, streamingIndicator = null,
            windowsExtFlags = null, windowsExtContext = windowsExtContext,
            extDeviceAuth = extDeviceAuth, deviceIdentity = deviceIdentity,
            r2V3 = r2V3, skR1V3 = skR1V3, macosPlatformExt = macosPlatformExt,
            appleSiliconAttestation = appleSiliconAttestation, appleSiliconChipId = appleSiliconChipId)

        fun macosV3Video(
            main: Boolean = true,
            deviceOsVersion: Int = 0x001A0703,
            kextDenyListVersion: Int? = 0,
            protocolVersionUsed: Int = 2,
            extDeviceAuth: ByteArray? = null,
            deviceIdentity: ByteArray? = null,
            windowsExtContext: ByteArray? = null,
            macosPlatformExt: ByteArray? = null,
            appleSiliconAttestation: ByteArray? = null,
            appleSiliconChipId: ByteArray? = null,
            r2V3: ByteArray? = null,
            skR1V3: ByteArray? = null,
        ) = macosClient(main, deviceOsVersion, kextDenyListVersion, protocolVersionUsed,
            extDeviceAuth, deviceIdentity, windowsExtContext, macosPlatformExt,
            appleSiliconAttestation, appleSiliconChipId, r2V3, skR1V3)

        fun baseline() = SpcTllvOptions(
            securityLevel = SECURITY_LEVEL_BASELINE, capabilitiesLow = CAPABILITIES_BASELINE,
            protocolVersionUsed = 1, protocolVersionsSupported = listOf(1),
            supportedKeyFormats = null, deviceType = null)

        fun encodeWindowsExtContextValue(
            valueU64: ULong, magic: Int = WINDOWS_EXT_CONTEXT_MAGIC,
            reserved: Int = 0, trailing: ByteArray = ByteArray(0),
        ): ByteArray = ByteBuffer.allocate(20 + trailing.size).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(magic); putInt(reserved); putLong(valueU64.toLong()); putInt(trailing.size); put(trailing)
        }.array()

        fun encodeExtDeviceAuthValue(body: ByteArray, version: Int = 2): ByteArray =
            DeviceAuth.encodeExtDeviceAuthValue(body, version)

        fun encodeMacosDeviceIdentityValue(
            platformUuid: ByteArray, version: Int = 1, flags: Int = 0, osVersion: Int = 0,
        ): ByteArray = DeviceAuth.encodeMacosDeviceIdentityValue(platformUuid, version, flags, osVersion)

        fun encodeMacosDeviceIdentityFromUuid(
            ioPlatformUuid: String, version: Int = 1, flags: Int = 0, osVersion: Int = 0,
        ): ByteArray = DeviceAuth.encodeMacosDeviceIdentityFromUuid(ioPlatformUuid, version, flags, osVersion)

        fun decodeMacosDeviceIdentityValue(raw: ByteArray): DeviceAuth.DecodedMacosDeviceIdentity =
            DeviceAuth.decodeMacosDeviceIdentityValue(raw)
    }

    private fun beInts(vararg ints: Int): ByteArray =
        ByteBuffer.allocate(ints.size * 4).order(ByteOrder.BIG_ENDIAN).apply {
            for (i in ints) putInt(i)
        }.array()

    fun encodeSecurityLevelReport(): ByteArray =
        ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1); putInt(0); putLong(securityLevel.toLong()); putInt(securityLevelKdl)
        }.array()

    fun encodeCapabilities(): ByteArray =
        ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(capabilitiesHigh.toLong()); putLong(capabilitiesLow.toLong())
        }.array()

    fun encodeProtocolVersionUsed(): ByteArray {
        require(protocolVersionUsed > 0) { "protocol_version_used must be positive (version=$protocolVersionUsed)" }
        return beInts(protocolVersionUsed)
    }

    fun encodeProtocolVersionsSupported(): ByteArray {
        require(protocolVersionsSupported.isNotEmpty()) { "protocol_versions_supported must not be empty" }
        return beInts(*protocolVersionsSupported.toIntArray())
    }

    fun encodeSupportedKeyFormats(): ByteArray? {
        val formats = supportedKeyFormats
        if (formats.isNullOrEmpty()) return null
        val out = ByteArrayOutputStreamHelper()
        out.write(beInts(1, 0, formats.size))
        for (t in formats) out.writeLong(t)
        return out.bytes()
    }

    fun encodeDeviceInfo(): ByteArray? {
        val dt = deviceType ?: return null
        return ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(dt.toLong()); putInt(deviceOsVersion); putInt(deviceClass)
        }.array()
    }

    fun encodeKextDenyList(): ByteArray? = kextDenyListVersion?.let { beInts(it) }

    fun encodeStreamingIndicator(): ByteArray? = streamingIndicator?.let {
        ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(it.toLong()).array()
    }

    fun encodeWindowsExtFlags(): ByteArray? = windowsExtFlags?.let { beInts(it) }

    fun encodeWindowsExtContext(): ByteArray? {
        val raw = windowsExtContext ?: return null
        require(raw.isNotEmpty()) { "windows_ext_context must not be empty when configured" }
        return raw
    }

    fun encodeExtDeviceAuth(): ByteArray? {
        val raw = extDeviceAuth ?: return null
        require(raw.isNotEmpty()) { "ext_device_auth must not be empty when configured" }
        return raw
    }

    fun encodeDeviceIdentity(): ByteArray? {
        val raw = deviceIdentity ?: return null
        require(raw.isNotEmpty()) { "device_identity must not be empty when configured" }
        return raw
    }

    fun encodeMacosPlatformExt(): ByteArray? {
        val raw = macosPlatformExt ?: return null
        require(raw.size == MACOS_PLATFORM_EXT_LEN) { "macos_platform_ext must be $MACOS_PLATFORM_EXT_LEN bytes" }
        return raw
    }

    fun encodeAppleSiliconAttestation(): ByteArray? {
        val raw = appleSiliconAttestation ?: return null
        require(raw.isNotEmpty()) { "apple_silicon_attestation must not be empty when configured" }
        return raw
    }

    fun encodeAppleSiliconChipId(): ByteArray? {
        val raw = appleSiliconChipId ?: return null
        require(raw.size == APPLE_SILICON_CHIP_ID_LEN) { "apple_silicon_chip_id must be $APPLE_SILICON_CHIP_ID_LEN bytes" }
        return raw
    }

    fun encodeR2V3(): ByteArray? {
        val raw = r2V3 ?: return null
        require(raw.size in 1..R2_V3_MAX_LEN) { "r2_v3 length must be between 1 and 64 bytes (length=${raw.size})" }
        return raw
    }

    fun encodeSkR1V3(): ByteArray? {
        val raw = skR1V3 ?: return null
        require(raw.size in 1..SKR1_V3_MAX_LEN) { "sk_r1_v3 length must be between 1 and 256 bytes (length=${raw.size})" }
        return raw
    }

    fun toOverrides(): Map<ULong, ByteArray> {
        val overrides = mutableMapOf(
            Tllv.TAG_SECURITY_LEVEL_REPORT to encodeSecurityLevelReport(),
            Tllv.TAG_CLIENT_CAPABILITIES to encodeCapabilities(),
            Tllv.TAG_PROTOCOL_VERSION_USED to encodeProtocolVersionUsed(),
            Tllv.TAG_PROTOCOL_VERSIONS_SUPPORTED to encodeProtocolVersionsSupported(),
        )
        encodeDeviceInfo()?.let { overrides[Tllv.TAG_DEVICE_INFO] = it }
        encodeStreamingIndicator()?.let { overrides[Tllv.TAG_STREAMING_INDICATOR] = it }
        encodeExtDeviceAuth()?.let { overrides[Tllv.TAG_EXT_DEVICE_AUTH_BLOCK] = it }
        return overrides
    }

    fun toInsertions(): Map<ULong, List<Pair<ULong, ByteArray>>> {
        val insertions = mutableMapOf<ULong, MutableList<Pair<ULong, ByteArray>>>()
        fun add(anchor: ULong, tag: ULong, value: ByteArray) {
            insertions.getOrPut(anchor) { mutableListOf() }.add(tag to value)
        }
        encodeSupportedKeyFormats()?.let { add(Tllv.TAG_SECURITY_LEVEL_REPORT, TAG_SUPPORTED_KEY_FORMATS, it) }
        encodeWindowsExtContext()?.let { add(Tllv.TAG_OFFLINE_SYNC, TAG_WINDOWS_EXT_CONTEXT, it) }
        encodeDeviceIdentity()?.let { add(Tllv.TAG_DEVICE_INFO, TAG_DEVICE_IDENTITY, it) }
        encodeKextDenyList()?.let { add(Tllv.TAG_DEVICE_INFO, TAG_KEXT_DENY_LIST, it) }
        encodeWindowsExtFlags()?.let { add(Tllv.TAG_DEVICE_INFO, TAG_WINDOWS_EXT_FLAGS, it) }
        encodeMacosPlatformExt()?.let { add(Tllv.TAG_DEVICE_INFO, TAG_MACOS_PLATFORM_EXT, it) }
        encodeAppleSiliconAttestation()?.let { add(Tllv.TAG_DEVICE_INFO, TAG_APPLE_SILICON_ATTESTATION, it) }
        encodeAppleSiliconChipId()?.let { add(Tllv.TAG_DEVICE_INFO, TAG_APPLE_SILICON_CHIP_ID, it) }
        encodeR2V3()?.let { add(Tllv.TAG_R2, TAG_R2_V3, it) }
        encodeSkR1V3()?.let { add(Tllv.TAG_R2, TAG_SKR1_V3, it) }
        return insertions
    }

    fun describe(): Map<String, Any?> = mapOf(
        "security_level" to "0x${securityLevel.toString(16)}",
        "capabilities" to if (capabilitiesHigh == 0) "0x${capabilitiesLow.toUInt().toString(16)}"
            else "0x${capabilitiesHigh.toUInt().toString(16)}${capabilitiesLow.toUInt().toString(16).padStart(16, '0')}",
        "protocol_version_used" to protocolVersionUsed,
        "protocol_versions_supported" to protocolVersionsSupported,
        "supported_key_formats" to supportedKeyFormats?.map { "0x${it.toString(16)}" },
        "device_type" to deviceType?.let { "0x${it.toString(16)}" },
        "device_os_version" to deviceType?.let { "0x${deviceOsVersion.toUInt().toString(16)}" },
        "device_class" to if (deviceType != null) deviceClass else null,
        "kext_deny_list_version" to kextDenyListVersion,
        "streaming_indicator" to streamingIndicator?.let { "0x${it.toString(16)}" },
        "windows_ext_flags" to windowsExtFlags?.let { "0x${it.toUInt().toString(16)}" },
        "windows_ext_context_len" to windowsExtContext?.size,
        "ext_device_auth_len" to extDeviceAuth?.size,
        "device_identity_len" to deviceIdentity?.size,
        "r2_v3_len" to r2V3?.size,
        "sk_r1_v3_len" to skR1V3?.size,
        "macos_platform_ext_len" to macosPlatformExt?.size,
        "apple_silicon_attestation_len" to appleSiliconAttestation?.size,
        "apple_silicon_chip_id_len" to appleSiliconChipId?.size,
    )

    // ByteArray fields defeat data-class equals/hashCode (matches Python frozen dataclass
    // semantics only loosely) — not used for equality anywhere in the port.

}

fun transformTllvStream(
            plaintextTllv: ByteArray,
            options: SpcTllvOptions,
            seed: Long? = null,
        ): ByteArray {
            val blocks = Tllv.parseTllvStream(plaintextTllv)
            val rng: Tllv.Rng = if (seed != null) PyRandom(java.math.BigInteger.valueOf(seed) xor
                java.math.BigInteger.valueOf(0x13572468L)) else Tllv.SecureRng
            val overrides = options.toOverrides()
            val insertions = options.toInsertions()
            val out = java.io.ByteArrayOutputStream()
            val seen = mutableSetOf<ULong>()
            for (block in blocks) {
                val tag = block.tag
                seen.add(tag)
                val overrideVal = overrides[tag]
                if (overrideVal != null) {
                    out.write(Tllv.packTllvBlock(tag, overrideVal, rng, minTotal = block.total))
                } else {
                    out.write(ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
                        putLong(tag.toLong()); putInt(block.total); putInt(block.vlen)
                    }.array())
                    out.write(block.value); out.write(block.pad)
                }
                insertions[tag]?.forEach { (insertTag, insertValue) ->
                    if (insertTag !in seen) {
                        out.write(Tllv.packTllvBlock(insertTag, insertValue, rng))
                        seen.add(insertTag)
                    }
                }
            }
            for ((tag, value) in overrides) {
                if (tag !in seen) {
                    out.write(Tllv.packTllvBlock(tag, value, rng))
                    seen.add(tag)
                }
            }
            for ((_, entries) in insertions) {
                for ((insertTag, insertValue) in entries) {
                    if (insertTag !in seen) {
                        out.write(Tllv.packTllvBlock(insertTag, insertValue, rng))
                        seen.add(insertTag)
                    }
                }
            }
            return out.toByteArray()
}

// Small BE writer used by encodeSupportedKeyFormats.
private class ByteArrayOutputStreamHelper {
    private val out = java.io.ByteArrayOutputStream()
    fun write(b: ByteArray) { out.write(b) }
    fun writeLong(v: ULong) {
        out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(v.toLong()).array())
    }
    fun bytes(): ByteArray = out.toByteArray()
}
