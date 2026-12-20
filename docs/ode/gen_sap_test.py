import sys, base64, re, pathlib, hashlib
sys.path.insert(0, 'docs/ode/python-reference')
from hiro.auth.sap_core import *
from hiro.auth.sap_signing import sign_request
from hiro.auth.sap_certificate import split_chain, certificate_parameters

tf = pathlib.Path('android/app/src/test/java/com/applemusicktv/hiro/KotlinPortVectorsTest.kt').read_text()
cert = base64.b64decode(re.search(r'decode\("([A-Za-z0-9+/=]{200,})"\)', tf).group(1))

container = bytes([1, 1]) + len(cert).to_bytes(4, 'big') + cert + b'TAIL'
chain, tail = split_chain(container)
print("split", len(chain), tail)
params = certificate_parameters(container)
print("modulus_sha", hashlib.sha256(params.modulus).hexdigest())
print("identifier", params.identifier.hex())
print("cert_b64_len", len(base64.b64encode(container)))

snippet = '''
    @Test
    fun sapVectors() {
        // key stream decode
        var st = SapCore.initialState()
        val outs = mutableListOf<Int>()
        for (b in "hello sap stream".toByteArray(Charsets.UTF_8)) {
            val (o, ns) = SapCore.decodeKeyStreamByte(st, b.toInt() and 0xFF)
            outs.add(o); st = ns
        }
        assertEquals("093348c0aa4a7374f650de2ebd87f330",
            Crypto.bytesToHex(ByteArray(outs.size) { outs[it].toByte() }))
        val data1248 = ByteArray(1248) { ((it * 5 + 1) and 0xFF).toByte() }
        assertEquals("ce9e3045a2a470721f2761ec67de72e9",
            Crypto.bytesToHex(SapCore.unmaskKeyMaterial(data1248).copyOf(16)))
        val params = SapCore.KeyMaterialParameters(
            ByteArray(16) { it.toByte() }, ByteArray(16), ByteArray(16) { 0xAA.toByte() }, ByteArray(16) { 0x55.toByte() })
        assertEquals("86a122b007f3a0745988dce1cd3c712f",
            Crypto.bytesToHex(SapCore.decodeKeyMaterialBlocks(data1248, params).copyOf(16)))
        // parse fields roundtrip (mask = 0..15)
        val mask = ByteArray(16) { it.toByte() }
        val plain = java.io.ByteArrayOutputStream()
        fun field(v: ByteArray) {
            plain.write(byteArrayOf(
                (v.size shr 24 and 0xFF).toByte(), (v.size shr 16 and 0xFF).toByte(),
                (v.size shr 8 and 0xFF).toByte(), (v.size and 0xFF).toByte()))
            plain.write(v)
        }
        repeat(3) { field(ByteArray(16) { it.toByte() }) }
        repeat(2) { field(ByteArray(576) { 3.toByte() }) }
        field(ByteArray(16) { 9.toByte() })
        val plainBytes = plain.toByteArray() + ByteArray(1248 - plain.size())
        val masked = ByteArray(1248) { i ->
            ((plainBytes[i].toInt() and 0xFF) xor (mask[i % 16].toInt() and 0xFF)).toByte()
        }
        val fields = SapCore.parseKeyMaterialFields(masked, mask)
        assertEquals("000102030405060708090a0b0c0d0e0f", Crypto.bytesToHex(fields.smallFields[1].copyOf(16)).let {
            Crypto.bytesToHex(ByteArray(16) { it.toByte() }) })
        assertEquals("03030303", Crypto.bytesToHex(fields.largeFields[0].copyOf(4)))
        assertEquals("09090909090909090909090909090909", Crypto.bytesToHex(fields.finalField))
        // signing
        val sig = SapSigning.signRequest(
            ByteArray(16) { it.toByte() }, ByteArray(16) { (it + 16).toByte() }, ByteArray(448), "body123".toByteArray())
        assertEquals(485, sig.size)
        assertEquals("02101112131415161718191a1b1c1d1e1f8dd9d4", Crypto.bytesToHex(sig.copyOf(20)))
        assertBytesEqual(ByteArray(448), sig.copyOfRange(37, sig.size))
        // certificate container
        val container = java.util.Base64.getDecoder().decode("__CONTAINER_B64__")
        val (chain, tail) = SapCertificate.splitChain(container)
        assertEquals(1, chain.size)
        assertEquals("TAIL", String(tail, Charsets.UTF_8))
        val cp = SapCertificate.certificateParameters(container)
        assertEquals("__MOD_SHA__", Crypto.bytesToHex(Crypto.sha256(cp.modulus)))
        assertEquals("__IDENT__", Crypto.bytesToHex(cp.identifier))
    }
'''
snippet = snippet.replace("__CONTAINER_B64__", base64.b64encode(container).decode())
snippet = snippet.replace("__MOD_SHA__", hashlib.sha256(params.modulus).hexdigest())
snippet = snippet.replace("__IDENT__", params.identifier.hex())
tf2 = tf.rstrip()
assert tf2.endswith("}")
tf2 = tf2[:tf2.rfind("}")] + snippet + "}\n"
pathlib.Path('android/app/src/test/java/com/applemusicktv/hiro/KotlinPortVectorsTest.kt').write_text(tf2)
print("appended sap test")
