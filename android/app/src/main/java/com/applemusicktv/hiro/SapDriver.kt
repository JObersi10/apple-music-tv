package com.applemusicktv.hiro

/** HTTP callable abstraction shared by the provisioning/session layers.
 *  Mirrors hiro's http(url, body, headers, method) -> (status, body, headers). */
fun interface HiroHttp {
    fun execute(url: String, body: ByteArray, headers: Map<String, String>, method: String): HiroHttpResponse
}

data class HiroHttpResponse(
    val status: Int,
    val body: ByteArray,
    val headers: Map<String, String> = emptyMap(),
    val setCookies: List<String> = emptyList(),
)

/** SAP setup driver — port of hiro/auth/sap_driver.py. */
object SapDriver {
    const val XP_REGISTER_URL = "https://xp.apple.com/register"
    private val CONTENT_TYPES = mapOf(
        "android" to "application/x-apple-plist",
        "macos" to "application/x-plist",
        "windows" to "application/x-plist",
    )

    fun bytesField(document: Map<*, *>, key: String): ByteArray {
        val value = document[key] ?: throw IllegalArgumentException("missing binary field: $key")
        return when (value) {
            is ByteArray -> value
            is String -> {
                val padded = value + "==".take((-value.length) % 4)
                java.util.Base64.getDecoder().decode(padded)
            }
            else -> throw IllegalArgumentException("missing binary field: $key")
        }
    }

    fun decodeBody(body: ByteArray): Any? {
        val stripped = body.dropWhile {
            it == ' '.code.toByte() || it == '\n'.code.toByte() ||
                it == '\r'.code.toByte() || it == '\t'.code.toByte()
        }.toByteArray()
        if (stripped.isNotEmpty() &&
            (stripped[0] == '{'.code.toByte() || stripped[0] == '['.code.toByte())) {
            return JsonLite.parse(stripped.decodeToString())
        }
        return Plist.parse(body)
    }

    @Suppress("UNCHECKED_CAST")
    fun asDocument(value: Any?): Map<*, *> = value as? Map<*, *>
        ?: throw IllegalArgumentException("expected a plist document")

    fun openSapSession(
        http: HiroHttp,
        bag: Map<*, *>,
        commonHeaders: Map<String, String> = emptyMap(),
        deviceType: Int = 66,
        entropy: SapSetupSession.SapEntropy? = null,
        platform: String = "android",
    ): SapSetupSession {
        val contentType = CONTENT_TYPES[platform]
            ?: throw IllegalArgumentException("unsupported SAP platform: '$platform'")
        val certificateUrl = bag["sign-sap-setup-cert"] as? String
        val setupUrl = bag["sign-sap-setup"] as? String
        if (!certificateUrl.isNullOrEmpty() == false || setupUrl.isNullOrEmpty()) {
            throw IllegalArgumentException("bag is missing the SAP endpoints")
        }
        if (platform == "android") {
            val probeHeaders = mapOf("User-Agent" to (commonHeaders["User-Agent"] ?: ""))
            try {
                http.execute(XP_REGISTER_URL, ByteArray(0), probeHeaders, "GET")
            } catch (e: Exception) {
                // Registration probe is best-effort.
            }
        }
        val certificateResponse = http.execute(certificateUrl!!, ByteArray(0), LinkedHashMap(commonHeaders), "GET")
        if (certificateResponse.status != 200) {
            throw IllegalArgumentException("SAP certificate HTTP ${certificateResponse.status}")
        }
        val certificate = bytesField(asDocument(decodeBody(certificateResponse.body)), "sign-sap-setup-cert")
        val session = SapSetupSession(certificate, entropy, deviceType)
        val body = Plist.writeXml(mapOf("sign-sap-setup-buffer" to session.request))
        val headers = LinkedHashMap(commonHeaders)
        headers["Content-Type"] = contentType
        val setupResponse = http.execute(setupUrl!!, body, headers, "POST")
        if (setupResponse.status != 200) {
            throw IllegalArgumentException("SAP setup HTTP ${setupResponse.status}")
        }
        val reply = bytesField(asDocument(decodeBody(setupResponse.body)), "sign-sap-setup-buffer")
        session.finish(reply)
        if (!session.ready()) throw IllegalArgumentException("SAP session did not become ready")
        return session
    }
}
