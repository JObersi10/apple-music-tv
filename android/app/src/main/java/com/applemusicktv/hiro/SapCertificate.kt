package com.applemusicktv.hiro

import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.math.BigInteger

/** SAP X.509 certificate chain parsing + RSA parameter extraction — port of sap_certificate.py. */
object SapCertificate {

    data class CertificateParameters(val modulus: ByteArray, val identifier: ByteArray)

    fun splitChain(data: ByteArray): Pair<List<ByteArray>, ByteArray> {
        require(data.size >= 6 && data[0].toInt() == 1) { "unsupported SAP certificate container" }
        val count = data[1].toInt() and 0xFF
        require(count in 1..8) { "unsupported SAP certificate count" }
        var offset = 2
        val chain = mutableListOf<ByteArray>()
        repeat(count) {
            require(data.size - offset >= 4) { "truncated certificate length" }
            var length = 0
            for (j in 0 until 4) length = (length shl 8) or (data[offset + j].toInt() and 0xFF)
            offset += 4
            require(length != 0 && length <= data.size - offset) { "truncated certificate data" }
            chain.add(data.copyOfRange(offset, offset + length))
            offset += length
        }
        return chain to data.copyOfRange(offset, data.size)
    }

    fun certificateParameters(data: ByteArray): CertificateParameters {
        val (chain, _) = splitChain(data)
        val cf = CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(chain.last().inputStream()) as X509Certificate
        val publicKey = cert.publicKey
        require(publicKey is RSAPublicKey) { "SAP certificate key must be RSA" }
        val rsa = publicKey as RSAPublicKey
        require(rsa.publicExponent == BigInteger.valueOf(65537)) { "unsupported SAP certificate exponent" }
        val modulus = rsa.modulus
        require(modulus.bitLength() == 2048) { "SAP certificate key must be 2048-bit" }
        var modulusBytes = modulus.toByteArray()
        if (modulusBytes.size > 256) modulusBytes = modulusBytes.copyOfRange(modulusBytes.size - 256, modulusBytes.size)
        else if (modulusBytes.size < 256) modulusBytes = ByteArray(256 - modulusBytes.size) + modulusBytes
        var serialBytes = cert.serialNumber.toByteArray()
        if (serialBytes.size > 1 && serialBytes[0].toInt() == 0) {
            serialBytes = serialBytes.copyOfRange(1, serialBytes.size)
        }
        if (serialBytes.size < 8) serialBytes = ByteArray(8 - serialBytes.size) + serialBytes
        return CertificateParameters(modulusBytes, serialBytes.copyOf(8))
    }
}
