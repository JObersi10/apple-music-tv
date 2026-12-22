package com.applemusicktv.hiro

import java.util.Base64

/** subPlaybackDispatch + lease lifecycle — port of hiro/subplayback.py + live.py dispatch helpers (auth+acquire scope). */
object Subplayback {
    /** Best-effort human-readable reason from a non-200 dispatch response body (plist or
     *  JSON error document), truncated so a log line stays short. Never throws. */
    fun describeDispatchError(body: ByteArray): String {
        if (body.isEmpty()) return ""
        runCatching {
            val doc = Plist.parse(body)
            if (doc is Map<*, *>) {
                val msg = doc["customerMessage"] ?: doc["errorMessage"] ?: doc["failureType"]
                if (msg != null) return msg.toString().take(160)
            }
        }
        return runCatching { String(body, Charsets.UTF_8).take(160) }.getOrDefault("")
    }
    const val SYNC_TYPE_TRACK = 302
    const val SYNC_TYPE_LEASE = 308
    const val LEASE_ACTION_START = "lease-start"
    const val LEASE_ACTION_RENEW = "lease-renew"
    const val DEFAULT_LEASE_RENEW_BUFFER_SECONDS = 60.0
    const val PLAY_HOST = "https://play.itunes.apple.com"
    const val DISPATCH_URL = "$PLAY_HOST/WebObjects/MZPlay.woa/wa/subPlaybackDispatch"

    data class LeaseState(
        val guid: String,
        var active: Boolean = true,
        var startedAt: Double = 0.0,
        var renewedAt: Double = 0.0,
        var durationSeconds: Int = 0,
        var expiresAt: Double = 0.0,
        var offlineSlotAvailable: Boolean? = null,
        var renewCount: Int = 0,
        var stoppedAt: Double? = null,
        var stopMode: String? = null,
        var subKeyBag: ByteArray? = null,
        var subKeyBagBytes: Int = 0,
        var lastDocument: Map<*, *>? = null,
    ) {
        fun needsRenew(now: Double? = null, bufferSeconds: Double = DEFAULT_LEASE_RENEW_BUFFER_SECONDS): Boolean {
            if (!active || durationSeconds <= 0 || expiresAt <= 0.0) return false
            val current = now ?: (System.currentTimeMillis() / 1000.0)
            val effectiveBuffer = minOf(maxOf(0.0, bufferSeconds), durationSeconds / 2.0)
            return current >= expiresAt - effectiveBuffer
        }

        fun toSummary(): Map<String, Any?> = mapOf(
            "active" to active,
            "duration_seconds" to durationSeconds,
            "started_at" to if (startedAt != 0.0) startedAt else null,
            "renewed_at" to if (renewedAt != 0.0) renewedAt else null,
            "expires_at" to if (expiresAt != 0.0) expiresAt else null,
            "stopped_at" to stoppedAt,
            "renew_count" to renewCount,
            "offline_slot_available" to offlineSlotAvailable,
            "has_sub_key_bag" to (subKeyBagBytes > 0),
            "sub_key_bag_bytes" to subKeyBagBytes,
            "stop_mode" to stopMode,
        )
    }

    fun buildSbsync(profile: DeviceProfile, dsid: String, syncType: Int = SYNC_TYPE_TRACK): ByteArray {
        if (dsid.isBlank()) throw IllegalArgumentException("dsid is required for sbsync generation")
        val mid18 = Sbsync.machineId18FromGuid(profile.guid)
        return Sbsync.generateSbsync(
            dsid = dsid.toLong(),
            syncType = syncType,
            in60 = profile.state.profileData,
            machineId18 = mid18,
        )
    }

    fun buildDispatchBody(
        guid: String,
        adamId: String,
        kbsync: ByteArray = ByteArray(0),
        sbsync: String = "",
        price: String = "0",
        pricingParameters: String = "SUBS",
        productType: String = "S",
    ): ByteArray {
        val document = LinkedHashMap<String, Any?>()
        document["guid"] = guid
        document["salableAdamId"] = adamId
        document["productType"] = productType
        document["pricingParameters"] = pricingParameters
        document["price"] = price
        if (kbsync.isNotEmpty()) document["kbsync"] = kbsync
        if (sbsync.isNotEmpty()) document["sbsync"] = sbsync
        return Plist.writeXml(document)
    }

    fun buildLeaseBody(guid: String, action: String, sbsync: String = "", adamId: Any? = null): ByteArray {
        require(action.isNotBlank()) { "lease action must be a non-empty string" }
        val document = LinkedHashMap<String, Any?>()
        document["guid"] = guid
        document["action"] = action.trim()
        if (sbsync.isNotEmpty()) document["sbsync"] = sbsync
        if (adamId != null && adamId.toString().isNotBlank()) {
            val raw = adamId.toString().trim()
            document["salableAdamId"] = if (raw.all { it.isDigit() }) raw.toLong() else raw
        }
        return jsonWrite(document).toByteArray(Charsets.UTF_8)
    }

    private fun jsonWrite(value: Any?): String {
        val sb = StringBuilder()
        fun esc(s: String): String {
            val out = StringBuilder("\"")
            for (c in s) {
                when (c) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    '\b' -> out.append("\\b")
                    '' -> out.append("\\f")
                    else -> if (c.code < 0x20) out.append(String.format("\\u%04x", c.code)) else out.append(c)
                }
            }
            return out.append("\"").toString()
        }
        fun write(v: Any?) {
            when (v) {
                null -> sb.append("null")
                is String -> sb.append(esc(v))
                is Number, is Boolean -> sb.append(v.toString())
                is Map<*, *> -> {
                    sb.append("{")
                    var first = true
                    for ((k, value) in v) {
                        if (!first) sb.append(",")
                        first = false
                        sb.append(esc(k.toString())).append(":")
                        write(value)
                    }
                    sb.append("}")
                }
                is List<*> -> {
                    sb.append("[")
                    var first = true
                    for (item in v) {
                        if (!first) sb.append(",")
                        first = false
                        write(item)
                    }
                    sb.append("]")
                }
                else -> sb.append(esc(v.toString()))
            }
        }
        write(value)
        return sb.toString()
    }

    fun requestSubPlaybackDispatch(
        storeClient: StoreClient,
        session: StoreSession,
        adamId: String,
        kbsync: ByteArray = ByteArray(0),
        sbsync: String = "",
        guid: String? = null,
        requireItems: Boolean = true,
    ): Map<String, Any?> {
        val body = buildDispatchBody(guid ?: session.guid, adamId, kbsync, sbsync)
        val headers = mapOf("Content-Type" to "application/x-apple-plist", "Accept" to "*/*")
        val response = storeClient.request(session, DISPATCH_URL, body, "POST", headers)
        if (response.status != 200) {
            // The actual Apple error (failureType/customerMessage, or an auth-renewal hint) was
            // being discarded here — every caller only ever logged the bare status code, which
            // made a real cause (expired SAP session, revoked device slot, no entitlement, rate
            // limit) indistinguishable from any other 401. Surface the body (plist or JSON) so
            // HIRODL logs actually say why.
            val detail = describeDispatchError(response.body)
            throw PlaylistError("subPlaybackDispatch HTTP ${response.status}${if (detail.isNotEmpty()) " — $detail" else ""}")
        }
        val document = try {
            Plist.parse(response.body)
        } catch (e: Exception) {
            throw PlaylistError("subPlaybackDispatch returned an unreadable body")
        }
        if (document !is Map<*, *>) {
            throw PlaylistError("subPlaybackDispatch returned an unexpected document")
        }
        @Suppress("UNCHECKED_CAST")
        val doc = document as Map<String, Any?>
        if (requireItems && ((doc["songList"] as? List<*>)?.isEmpty() != false)) {
            if (doc["songList"] == null || (doc["songList"] as? List<*>)?.isEmpty() == true) {
                throw PlaylistError("subPlaybackDispatch returned no items")
            }
        }
        return doc
    }

    fun requestLeaseDispatch(
        storeClient: StoreClient,
        session: StoreSession,
        action: String,
        sbsync: String = "",
        guid: String? = null,
        adamId: Any? = null,
    ): Map<String, Any?> {
        val body = buildLeaseBody(guid ?: session.guid, action, sbsync, adamId)
        val headers = mapOf("Content-Type" to "application/json", "Accept" to "*/*")
        val response = storeClient.request(session, DISPATCH_URL, body, "POST", headers)
        if (response.status != 200) {
            throw PlaylistError(
                "subPlaybackDispatch lease HTTP ${response.status}",
                mapOf("action" to action, "status" to response.status))
        }
        val raw = response.body
        val stripped = raw.dropWhile { it == ' '.code.toByte() || it == '\n'.code.toByte() ||
            it == '\r'.code.toByte() || it == '\t'.code.toByte() }.toByteArray()
        val document: Any? = try {
            val prefix = stripped.copyOf(minOf(5, stripped.size)).decodeToString()
            when {
                prefix.startsWith("<?xml") || prefix.startsWith("<plist") -> Plist.parse(raw)
                stripped.isNotEmpty() && stripped[0] == '{'.code.toByte() ->
                    JsonLite.parse(raw.decodeToString())
                else -> Plist.parse(raw)
            }
        } catch (e: Exception) {
            throw PlaylistError("subPlaybackDispatch lease returned an unreadable body", mapOf("action" to action))
        }
        if (document !is Map<*, *>) {
            throw PlaylistError(
                "subPlaybackDispatch lease returned an unexpected document", mapOf("action" to action))
        }
        @Suppress("UNCHECKED_CAST")
        return document as Map<String, Any?>
    }

    fun dispatchDocument(
        storeClient: StoreClient,
        session: StoreSession,
        profile: DeviceProfile,
        adamId: String,
        syncType: Int = SYNC_TYPE_TRACK,
        kbsync: ByteArray = ByteArray(0),
        guid: String? = null,
    ): Map<String, Any?> {
        val packet = buildSbsync(profile, session.dsid, syncType)
        val effectiveGuid = guid ?: profile.guid.ifEmpty { session.guid }
        return requestSubPlaybackDispatch(
            storeClient, session, adamId,
            kbsync = kbsync,
            sbsync = Base64.getEncoder().encodeToString(packet),
            guid = effectiveGuid,
            requireItems = false,
        )
    }

    private fun firstSong(document: Map<*, *>): Map<*, *> {
        val list = document["songList"] as? List<*>
        return (list?.firstOrNull() as? Map<*, *>) ?: emptyMap<String, Any>()
    }

    /** Shape summary of a dispatch reply for diagnostics (keys/sizes only, no values). */
    fun describeDispatch(document: Map<*, *>): String {
        val item = firstSong(document)
        val assets = item["assets"] as? List<*>
        return "docKeys=${document.keys} songListSize=${(document["songList"] as? List<*>)?.size ?: -1} " +
            "itemKeys=${item.keys} assets=${assets?.size ?: -1}"
    }

    fun dispatchPlaylistUrl(document: Map<*, *>): String {
        val item = firstSong(document)
        for (key in listOf("mp-hls-playlist-url", "hls-playlist-url")) {
            val value = item[key] as? String
            if (!value.isNullOrEmpty()) return value
        }
        val assets = item["assets"] as? List<*>
        for (asset in assets.orEmpty()) {
            val url = (asset as? Map<*, *>)?.get("URL") as? String
            if (!url.isNullOrEmpty()) return url
        }
        throw PlaylistError("subPlaybackDispatch returned no playlist URL")
    }

    fun dispatchCkc(document: Map<*, *>): ByteArray? {
        val encoded = firstSong(document)["ckc"] as? String
        if (!encoded.isNullOrEmpty()) return Base64.getDecoder().decode(encoded)
        return null
    }

    fun keyBag(document: Map<*, *>): ByteArray? {
        val sources = listOf(document, firstSong(document))
        for (source in sources) {
            for (key in listOf("subKeyBag", "sub-key-bag", "subscription-key-bag")) {
                when (val value = source[key]) {
                    is ByteArray -> if (value.isNotEmpty()) return value
                    is String -> if (value.isNotBlank()) {
                        try {
                            val decoded = Base64.getDecoder().decode(value.trim())
                            if (decoded.isNotEmpty()) return decoded
                        } catch (e: Exception) {
                            continue
                        }
                    }
                }
            }
        }
        return null
    }

    private fun cleanDocStr(value: Any?): String {
        if (value == null || value is Boolean) return ""
        return value.toString().trim()
    }

    private fun validateLeaseDocument(document: Map<*, *>, action: String): Triple<Int, Boolean?, ByteArray?> {
        val failureType = document["failureType"]
        val mAllowed = document["m-allowed"]
        if ((failureType != null && failureType.toString().trim().isNotEmpty()) || mAllowed == false) {
            val codeStr = failureType?.toString()?.trim() ?: ""
            val customerMsg = document["customerMessage"]?.toString()?.trim() ?: ""
            val hint = ErrorHints.serviceErrorHint(document["errorCode"], failureType, document["status"])
            val parts = mutableListOf("subPlaybackDispatch $action rejected")
            if (codeStr.isNotEmpty()) parts.add("failureType=$codeStr")
            if (customerMsg.isNotEmpty()) parts.add(customerMsg)
            var message = parts.joinToString(": ")
            if (hint.isNotEmpty()) message += " — $hint"
            throw PlaylistError(message, mapOf(
                "action" to action,
                "failure_type" to codeStr.ifEmpty { null },
                "customer_message" to customerMsg.ifEmpty { null },
            ))
        }
        val rawDuration = document["leaseDurationInSeconds"]
        if (rawDuration is Boolean || rawDuration !is Number || rawDuration.toInt() <= 0) {
            throw PlaylistError(
                "subPlaybackDispatch $action returned no valid leaseDurationInSeconds",
                mapOf("action" to action))
        }
        val duration = rawDuration.toInt()
        val offlineSlot = document["offlineSlotAvailable"] as? Boolean
        return Triple(duration, offlineSlot, keyBag(document))
    }

    fun leaseStart(
        storeClient: StoreClient,
        session: StoreSession,
        profile: DeviceProfile,
        syncType: Int = SYNC_TYPE_LEASE,
        guid: String? = null,
        now: Double? = null,
    ): LeaseState {
        val packet = buildSbsync(profile, session.dsid, syncType)
        val effectiveGuid = guid ?: profile.guid.ifEmpty { session.guid }
        val document = requestLeaseDispatch(
            storeClient, session, LEASE_ACTION_START,
            sbsync = Base64.getEncoder().encodeToString(packet), guid = effectiveGuid)
        val (duration, offlineSlot, bag) = validateLeaseDocument(document, LEASE_ACTION_START)
        val ts = now ?: (System.currentTimeMillis() / 1000.0)
        return LeaseState(
            guid = effectiveGuid, active = true, startedAt = ts, renewedAt = ts,
            durationSeconds = duration, expiresAt = ts + duration,
            offlineSlotAvailable = offlineSlot, renewCount = 0,
            subKeyBag = bag, subKeyBagBytes = bag?.size ?: 0, lastDocument = document)
    }

    fun leaseRenew(
        storeClient: StoreClient,
        session: StoreSession,
        profile: DeviceProfile,
        lease: LeaseState? = null,
        adamId: Any? = null,
        syncType: Int = SYNC_TYPE_LEASE,
        guid: String? = null,
        now: Double? = null,
    ): LeaseState {
        val packet = buildSbsync(profile, session.dsid, syncType)
        val effectiveGuid = guid
            ?: lease?.guid?.takeIf { it.isNotEmpty() }
            ?: profile.guid.ifEmpty { session.guid }
        val document = requestLeaseDispatch(
            storeClient, session, LEASE_ACTION_RENEW,
            sbsync = Base64.getEncoder().encodeToString(packet), guid = effectiveGuid, adamId = adamId)
        val (duration, offlineSlot, bag) = validateLeaseDocument(document, LEASE_ACTION_RENEW)
        val ts = now ?: (System.currentTimeMillis() / 1000.0)
        if (lease == null) {
            return LeaseState(
                guid = effectiveGuid, active = true, startedAt = ts, renewedAt = ts,
                durationSeconds = duration, expiresAt = ts + duration,
                offlineSlotAvailable = offlineSlot, renewCount = 1,
                subKeyBag = bag, subKeyBagBytes = bag?.size ?: 0, lastDocument = document)
        }
        lease.active = true
        lease.renewedAt = ts
        lease.durationSeconds = duration
        lease.expiresAt = ts + duration
        if (offlineSlot != null) lease.offlineSlotAvailable = offlineSlot
        lease.renewCount += 1
        lease.stoppedAt = null
        lease.stopMode = null
        if (bag != null) {
            lease.subKeyBag = bag
            lease.subKeyBagBytes = bag.size
        }
        lease.lastDocument = document
        return lease
    }

    fun leaseStop(lease: LeaseState? = null, now: Double? = null): LeaseState {
        val ts = now ?: (System.currentTimeMillis() / 1000.0)
        if (lease == null) {
            return LeaseState(
                guid = "", active = false, startedAt = 0.0, renewedAt = 0.0,
                durationSeconds = 0, expiresAt = 0.0, offlineSlotAvailable = null,
                renewCount = 0, stoppedAt = ts, stopMode = "local",
                subKeyBag = null, subKeyBagBytes = 0, lastDocument = null)
        }
        if (lease.active || lease.stoppedAt == null) lease.stoppedAt = ts
        lease.active = false
        lease.expiresAt = 0.0
        lease.stopMode = "local"
        lease.subKeyBag = null
        lease.lastDocument = null
        return lease
    }

    fun isAmdClockRetryable(document: Map<*, *>?): Boolean {
        if (document == null) return false
        val songList = document["songList"] as? List<*>
        if (!songList.isNullOrEmpty()) return false
        if (document["m-allowed"] != false) return false
        if (cleanDocStr(document["failureType"]).isNotEmpty()) return false
        return cleanDocStr(document["customerMessage"]).startsWith("AMD-Action:subPlaybackDispatch")
    }

    fun diagnoseDispatchDocument(document: Map<*, *>?): Map<String, Any?>? {
        if (document == null) return null
        val failureType = cleanDocStr(document["failureType"])
        val errorCode = cleanDocStr(document["errorCode"])
        val statusStr = cleanDocStr(document["status"])
        val hasNonzeroErr = errorCode.isNotEmpty() && errorCode != "0"
        val hasNonzeroStatus = statusStr.isNotEmpty() && statusStr != "0"
        val mAllowed = document["m-allowed"]
        val customerMsg = cleanDocStr(document["customerMessage"])
        val dialog = document["dialog"] as? Map<*, *>
        var dialogMsg = ""
        if (dialog != null) {
            val parts = mutableListOf<String>()
            for (key in listOf("message", "explanation")) {
                val v = cleanDocStr(dialog[key])
                if (v.isNotEmpty() && v !in parts) parts.add(v)
            }
            dialogMsg = parts.joinToString(" — ")
        }
        val hint = ErrorHints.serviceErrorHint(
            document["errorCode"], document["failureType"], document["status"],
            customerMsg.ifEmpty { null })
        if (!(failureType.isNotEmpty() || hasNonzeroErr || hasNonzeroStatus ||
                mAllowed == false || customerMsg.isNotEmpty() || dialogMsg.isNotEmpty() || hint.isNotEmpty())) {
            return null
        }
        return mapOf(
            "failure_type" to failureType.ifEmpty { null },
            "error_code" to if (hasNonzeroErr) errorCode else null,
            "status" to if (hasNonzeroStatus) statusStr else null,
            "m_allowed" to if (mAllowed == false) false else null,
            "customer_message" to customerMsg.ifEmpty { null },
            "dialog_message" to dialogMsg.ifEmpty { null },
            "hint" to hint.ifEmpty { null },
        )
    }

    fun formatDispatchFailure(
        document: Map<*, *>?,
        defaultMessage: String = "subPlaybackDispatch returned no playlist URL",
    ): Pair<String, Map<String, Any?>> {
        val diag = diagnoseDispatchDocument(document) ?: return defaultMessage to emptyMap()
        val parts = mutableListOf<String>()
        val detail = LinkedHashMap<String, Any?>()
        if (diag["failure_type"] != null) { parts.add("failureType=${diag["failure_type"]}"); detail["failure_type"] = diag["failure_type"] }
        if (diag["error_code"] != null) { parts.add("errorCode=${diag["error_code"]}"); detail["error_code"] = diag["error_code"] }
        if (diag["status"] != null) { parts.add("status=${diag["status"]}"); detail["status"] = diag["status"] }
        if (diag["m_allowed"] == false) { parts.add("m-allowed=false"); detail["m_allowed"] = false }
        if (diag["customer_message"] != null) { parts.add("customerMessage=${diag["customer_message"]}"); detail["customer_message"] = diag["customer_message"] }
        if (diag["dialog_message"] != null) { parts.add("dialog=${diag["dialog_message"]}"); detail["dialog_message"] = diag["dialog_message"] }
        val base = if (parts.isNotEmpty()) "subPlaybackDispatch rejected (${parts.joinToString(", ")})" else defaultMessage
        val hint = diag["hint"] as? String
        return (if (!hint.isNullOrEmpty()) "$base — $hint" else base) to detail
    }
}
