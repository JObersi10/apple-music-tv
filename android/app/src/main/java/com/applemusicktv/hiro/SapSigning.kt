package com.applemusicktv.hiro

/** SAP request digest, inverse AES-CBC-MAC authenticator, signature assembly — port of sap_signing.py. */
object SapSigning {

    const val MIN_BLOB = 448
    const val MAX_BLOB = 464

    fun requestDigest(sessionBlob: ByteArray, body: ByteArray): ByteArray {
        require(sessionBlob.size == MIN_BLOB || sessionBlob.size == MAX_BLOB) {
            "unsupported SAP session blob length"
        }
        require(body.size <= 1024 * 1024) { "SAP request body is too large" }
        return Crypto.sha1(sessionBlob + body)
    }

    fun authenticatorMessage(sessionBlob: ByteArray, body: ByteArray): ByteArray =
        requestDigest(sessionBlob, body) + ByteArray(12)

    fun requestAuthenticator(
        sessionKey: ByteArray, nonce: ByteArray, sessionBlob: ByteArray, body: ByteArray,
    ): ByteArray {
        val message = authenticatorMessage(sessionBlob, body)
        var previous = nonce.copyOf()
        var offset = 0
        while (offset < message.size) {
            val block = ByteArray(16) { i ->
                ((previous[i].toInt() and 0xFF) xor (message[offset + i].toInt() and 0xFF)).toByte()
            }
            previous = AdiCore.aesBlockDecrypt(sessionKey, block)
            offset += 16
        }
        return previous
    }

    fun assembleSignature(nonce: ByteArray, authenticator: ByteArray, sessionBlob: ByteArray): ByteArray {
        require(sessionBlob.size == MIN_BLOB || sessionBlob.size == MAX_BLOB) {
            "unsupported SAP session blob length"
        }
        val out = java.io.ByteArrayOutputStream()
        out.write(2)
        out.write(nonce); out.write(authenticator)
        out.write(ByteArray(4) { i -> ((sessionBlob.size shr (24 - 8 * i)) and 0xFF).toByte() })
        out.write(sessionBlob)
        return out.toByteArray()
    }

    fun signRequest(
        sessionKey: ByteArray, nonce: ByteArray, sessionBlob: ByteArray, body: ByteArray,
    ): ByteArray {
        require(sessionKey.size == 16 && nonce.size == 16) { "SAP session key and nonce must be 16 bytes" }
        AdiBackend.expandAes128Key(sessionKey)
        return assembleSignature(
            nonce, requestAuthenticator(sessionKey, nonce, sessionBlob, body), sessionBlob)
    }
}
