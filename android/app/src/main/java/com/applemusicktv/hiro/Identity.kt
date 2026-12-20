package com.applemusicktv.hiro

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Device identity derivation — Kotlin port of hiro/identity.py (FNV-1a with
 * the wrapper's non-standard offset basis, GUID segments, store/device IDs,
 * deterministic Android model/UA selection). F1 comes from [GuidF1].
 * Byte-identical outputs are pinned by unit tests against Python vectors.
 */
object Identity {
    private val FNV_OFFSET: ULong = 1469598103934665603uL // wrapper basis (NOT the standard FNV basis)
    private val FNV_PRIME: ULong = 1099511628211uL

    const val SEGMENT_LEN = 14
    const val F1_LEN = 36
    const val GUID_LEN = 111
    const val STORE_GUID_LEN = 12
    const val DEVICE_ID_LEN = 36
    const val ZERO_SEGMENT = "00000000000000"
    const val DEVICE_INFO_PREFIX = "amp/5.0.2/Android/10/Pixel 8/7663314/en-US/en-US"

    fun androidIdFromUsername(username: String): String {
        require(username.isNotEmpty()) { "username must not be empty" }
        var h = FNV_OFFSET
        for (byte in username.toByteArray(Charsets.UTF_8)) {
            h = h xor (byte.toInt() and 0xFF).toULong()
            h *= FNV_PRIME
        }
        return h.toString(16).padStart(16, '0')
    }

    fun f2FromAndroidId(androidId: String): String =
        sha1Hex("hiro:guid-f2:v1:$androidId").substring(0, SEGMENT_LEN)

    fun f4FromAndroidId(androidId: String): String =
        sha1Hex(androidId).takeLast(SEGMENT_LEN)

    fun f1FromAndroidId(androidId: String): String =
        GuidF1.f1(androidId).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun deviceInfo(androidId: String, prefix: String = DEVICE_INFO_PREFIX): String =
        "$prefix/$androidId"

    fun buildIdentity(androidIdRaw: String, f2: String = ZERO_SEGMENT, origin: String = "derived"): DeviceIdentity {
        val androidId = androidIdRaw.trim()
        if (androidId.length != 16 || androidId.any { it !in "0123456789abcdef" }) {
            throw IdentityError("android_id must be 16 lowercase hex characters", mapOf("value" to androidId))
        }
        if (f2.length != SEGMENT_LEN || '.' in f2) {
            throw IdentityError("f2 must be 14 characters without a dot")
        }
        val f1 = f1FromAndroidId(androidId)
        if (f1.length != F1_LEN) {
            throw IdentityError("GUID segment 1 has unexpected length", mapOf("length" to f1.length))
        }
        val deviceId = deviceIdFromAndroidId(androidId)
        val guid = listOf(f1, f2, ZERO_SEGMENT, f4FromAndroidId(androidId), ZERO_SEGMENT, ZERO_SEGMENT).joinToString(".")
        if (guid.length != GUID_LEN) {
            throw IdentityError("GUID must be 111 characters", mapOf("length" to guid.length))
        }
        return DeviceIdentity(androidId = androidId, guid = guid, deviceId = deviceId, origin = origin)
    }

    fun identityFromUsername(username: String, f2: String? = null): DeviceIdentity {
        val androidId = androidIdFromUsername(username)
        val resolvedF2 = f2 ?: f2FromAndroidId(androidId)
        return buildIdentity(androidId, f2 = resolvedF2, origin = "username")
    }

    fun storeGuidFromAndroidId(androidId: String): String =
        sha1Hex("hiro:store-guid:v1:$androidId").substring(0, STORE_GUID_LEN).uppercase()

    fun deviceIdFromAndroidId(androidId: String): String {
        val d = sha1Hex("hiro:device-id:v1:$androidId").substring(0, 32)
        return listOf(d.substring(0, 8), d.substring(8, 12), d.substring(12, 16), d.substring(16, 20), d.substring(20, 32)).joinToString("-")
    }

    fun hardwareHashFromAndroidId(androidId: String): ByteArray {
        require(androidId.isNotEmpty()) { "android_id must not be empty" }
        return MessageDigest.getInstance("SHA-1").digest(("hiro:hardware:v1:$androidId").toByteArray(Charsets.UTF_8))
    }

    private fun sha1Hex(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    // ---- deterministic Android model / UA (hiro/identity.py tables) ----
    val androidDeviceModels: List<Array<String>> = listOf(
        arrayOf("Pixel 7", "13", "TQ3A.230805.001", "66"),
        arrayOf("Pixel 8", "14", "UQ1A.240205.004", "66"),
        arrayOf("Pixel 8 Pro", "14", "UQ1A.240205.004", "66"),
        arrayOf("SM-S918B", "14", "UP1A.231005.007", "66"),
        arrayOf("SM-G991B", "13", "TP1A.220624.014", "66"),
        arrayOf("22081212C", "13", "TP1A.220624.014", "66"),
        arrayOf("V2134A", "13", "TP1A.220624.014", "66"),
        arrayOf("SM-A536B", "14", "UP1A.231005.007", "66"),
        arrayOf("moto g84 5G", "14", "U1SMS34.102-13-6", "66"),
        arrayOf("CPH2451", "13", "TP1A.220905.001", "66"),
    )

    const val ANDROID_UA_SALT = "hiro:ua-model:v1:"
    private val androidUaDtRegex = Regex("""^(Music/\S+\s+Android/.*)\(dt:(?!66\))\d+\)$""")

    fun normalizeAndroidUserAgent(userAgent: String): String {
        if (userAgent.isBlank()) return userAgent
        return androidUaDtRegex.replace(userAgent.trim()) { "${it.groupValues[1]}(dt:66)" }
    }

    fun androidDeviceModel(androidId: String): Array<String> {
        val digest = MessageDigest.getInstance("SHA-1").digest((ANDROID_UA_SALT + androidId).toByteArray(Charsets.UTF_8))
        val index = BigInteger(1, digest).mod(BigInteger.valueOf(androidDeviceModels.size.toLong())).toInt()
        return androidDeviceModels[index]
    }

    fun androidUserAgent(androidId: String): String {
        val (model, osVersion, build, dt) = androidDeviceModel(androidId)
        return "Music/6.0 Android/$osVersion model/$model build/$build (dt:$dt)"
    }

    fun androidClientInfo(androidId: String): String {
        val (model, osVersion, build) = androidDeviceModel(androidId)
        return "<$model> <Android;$osVersion;$build> <com.apple.AuthKit/1 (com.apple.android.music/6.0)>"
    }
}

data class DeviceIdentity(
    val androidId: String,
    val guid: String,
    val deviceId: String = "",
    val origin: String = "derived",
) {
    val f1: String get() = guid.split('.')[0]
    val f4: String get() = guid.split('.')[3]
    val deviceInfo: String get() = Identity.deviceInfo(androidId)
    val hardwareHash: ByteArray get() = Identity.hardwareHashFromAndroidId(androidId)

    fun toMap(): Map<String, String> = mapOf(
        "android_id" to androidId,
        "device_id" to deviceId,
        "guid" to guid,
        "origin" to origin,
        "device_info" to deviceInfo,
    )

    // ByteArray field via computed property only — data class equals unaffected.
    override fun equals(other: Any?): Boolean =
        this === other || (other is DeviceIdentity && androidId == other.androidId && guid == other.guid &&
            deviceId == other.deviceId && origin == other.origin)
    override fun hashCode(): Int = listOf(androidId, guid, deviceId, origin).hashCode()
}
