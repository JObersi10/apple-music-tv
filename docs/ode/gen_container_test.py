import base64, hashlib, pathlib, sys
sys.path.insert(0, 'docs/ode/python-reference')
from cryptography import x509
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
import datetime
from kotone import container

ROOT = pathlib.Path(__file__).resolve().parents[2]
key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
subject = issuer = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "test-fps")])
cert = (x509.CertificateBuilder()
        .subject_name(subject).issuer_name(issuer)
        .public_key(key.public_key())
        .serial_number(12345)
        .not_valid_before(datetime.datetime(2020, 1, 1, tzinfo=datetime.timezone.utc))
        .not_valid_after(datetime.datetime(2035, 1, 1, tzinfo=datetime.timezone.utc))
        .sign(key, hashes.SHA256()))
cert_der = cert.public_bytes(serialization.Encoding.DER)
pk_der = key.private_bytes(serialization.Encoding.DER, serialization.PrivateFormat.PKCS8,
                           serialization.NoEncryption())
cert_b64 = base64.b64encode(cert_der).decode()
pk_b64 = base64.b64encode(pk_der).decode()
sha1_hex = hashlib.sha1(cert_der).hexdigest()

plain = bytes(range(256))
spck = bytes(range(16)); iv = bytes(range(16, 32))
spc = container.build_spc(plain, cert_der, spck=spck, data_iv=iv)
parsed = container.parse_spc(spc, expected_cert_der=cert_der, spck=spck)
assert parsed["valid"] and parsed["plaintext_tllv"] == plain, parsed["checks"]

mk = bytes(range(16))
enc_key, enc_iv, int_key = container.derive_spc_v3_keys(mk)
cmac = container.compute_spc_v3_cmac(int_key, b"hello container cmac test!!")  # 27 bytes -> incomplete final block
spc3, mk2, iv3 = container.build_spc_v3_container(plain, cert_der, master_key=mk)
p3 = container.parse_spc_v3_container(spc3, expected_cert_der=cert_der, master_key=mk)
assert p3["valid"] and p3["plaintext_tllv"] == plain, p3["checks"]

snippet = '''
    @Test
    fun spcContainerVectors() {
        val certDer = java.util.Base64.getDecoder().decode("__CERT_B64__")
        val leaf = SpcContainer.selectLeafCert(certDer)
        assertEquals("__SHA1__", Crypto.bytesToHex(leaf.sha1))
        assertEquals(2048, leaf.keySize)
        val bundle = certDer + certDer
        val parts = SpcContainer.splitDerCerts(bundle)
        assertEquals(2, parts.size)
        assertEquals(0, parts[0].first)
        assertEquals(certDer.size, parts[1].first)

        val plain = ByteArray(256) { it.toByte() }
        val spck = ByteArray(16) { it.toByte() }
        val iv = ByteArray(16) { (it + 16).toByte() }
        val spc = SpcContainer.buildSpc(plain, certDer, spck = spck, dataIv = iv)
        assertEquals(304 + 256, spc.size)
        val priv = java.security.KeyFactory.getInstance("RSA")
            .generatePrivate(java.security.spec.PKCS8EncodedKeySpec(
                java.util.Base64.getDecoder().decode("__PK_B64__")))
        val parsed = SpcContainer.parseSpc(spc, expectedCertDer = certDer, spck = spck, privateKey = priv)
        assertTrue("checks=${parsed.checks}", parsed.valid)
        assertTrue(plain.contentEquals(parsed.plaintextTllv!!))
        assertTrue(spck.contentEquals(parsed.unwrappedSpck!!))

        // SPC v3 CMAC + roundtrip
        val mk = ByteArray(16) { it.toByte() }
        val (encKey, encIv, intKey) = SpcContainer.deriveSpcV3Keys(mk)
        assertEquals("__CMAC__", Crypto.bytesToHex(
            SpcContainer.computeSpcV3Cmac(intKey, "hello container cmac test!!".toByteArray())))
        val built3 = SpcContainer.buildSpcV3Container(plain, certDer, masterKey = mk)
        val parsed3 = SpcContainer.parseSpcV3Container(built3.data, expectedCertDer = certDer, masterKey = mk)
        assertTrue("checks3=${parsed3.checks}", parsed3.valid)
        assertTrue(plain.contentEquals(parsed3.plaintextTllv!!))
    }
'''
snippet = (snippet.replace("__CERT_B64__", cert_b64).replace("__PK_B64__", pk_b64)
            .replace("__SHA1__", sha1_hex).replace("__CMAC__", cmac.hex()))
test_path = ROOT / "android/app/src/test/java/com/applemusicktv/hiro/KotlinPortVectorsTest.kt"
t = test_path.read_text()
assert t.rstrip().endswith("}")
t = t.rstrip()
t = t[:t.rfind("}")] + snippet + "}\n"
test_path.write_text(t)
print("appended spcContainerVectors; cert", len(cert_der), "sha1", sha1_hex, "cmac", cmac.hex())
