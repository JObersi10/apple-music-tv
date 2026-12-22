package com.applemusicktv.hiro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors generated from the Python originals (hiro.identity, kotone.f1,
 *  hiro.crypto) — the Kotlin port must reproduce them byte-identically. */
class KotlinPortVectorsTest {

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun guidF1Vectors() {
        assertEquals("8b8b4e6a39ef24afd3bd1de82b7c0ccebfd0", GuidF1.f1("0000000000000000").hex())
        assertEquals("7fbe646bcd4d162291e240cfa89313660770", GuidF1.f1("0123456789abcdef").hex())
        assertEquals("d2acbf71a51822f7a3c82a5f91f1089d5ccd", GuidF1.f1("ffffffffffffffff").hex())
    }

    @Test
    fun identityFromUsernameVectors() {
        val a = Identity.identityFromUsername("test@example.com")
        assertEquals("401b8e5900e399b6", a.androidId)
        assertEquals(
            "8d99b97c8811c0ad2e4ab287dcb5fab1cb6d.002dc4e2c3debc.00000000000000.ff1ea1f25e0b3e.00000000000000.00000000000000",
            a.guid,
        )
        assertEquals("01cc8cda-faa0-1b11-d837-3e92fbdf1ca2", a.deviceId)
        assertEquals("859D13404D52", Identity.storeGuidFromAndroidId(a.androidId))
        assertEquals(
            "Music/6.0 Android/14 model/Pixel 8 Pro build/UQ1A.240205.004 (dt:66)",
            Identity.androidUserAgent(a.androidId),
        )
        assertEquals(
            "<Pixel 8 Pro> <Android;14;UQ1A.240205.004> <com.apple.AuthKit/1 (com.apple.android.music/6.0)>",
            Identity.androidClientInfo(a.androidId),
        )

        val b = Identity.identityFromUsername("alice@example.org")
        assertEquals("ea9ae2144aa9c3c7", b.androidId)
        assertEquals(
            "a2a8211ae73e165fe5c336faad3a2ef24fd6.4b9a4b5521a669.00000000000000.937123556fbdbe.00000000000000.00000000000000",
            b.guid,
        )
        assertEquals("99b1d7b7-a76b-9835-bcd1-20af6cd5346a", b.deviceId)
        assertEquals("B8B762D3045D", Identity.storeGuidFromAndroidId(b.androidId))
    }

    @Test
    fun identityValidation() {
        assertTrue(runCatching { Identity.buildIdentity("XYZ") }.isFailure)
        assertTrue(runCatching { Identity.buildIdentity("0123456789ABCDEF") }.isFailure)
        assertEquals(111, Identity.identityFromUsername("test@example.com").guid.length)
    }

    @Test
    fun cryptoVectors() {
        val key = ByteArray(32) { it.toByte() }
        val data = ByteArray(32) { (it % 16).toByte() }
        assertEquals(
            "5a6e045708fb7196f02e553d02c3a6925a6e045708fb7196f02e553d02c3a692",
            Crypto.ecbEncrypt(key, data).hex(),
        )
        assertEquals(
            "a17f5ce454a48227b9eb4403eabfb54c",
            Crypto.cbcEncrypt(key, ByteArray(16) { it.toByte() }, "hello world!!!!!".toByteArray()).hex(),
        )
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Crypto.sha1("abc".toByteArray()).hex())
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Crypto.sha256("abc".toByteArray()).hex(),
        )
        assertEquals(
            "5031fe3d989c6d1537a013fa6e739da23463fdaec3b70137d828e36ace221bd0",
            Crypto.hmacSha256("key".toByteArray(), "data".toByteArray()).hex(),
        )
        // roundtrip + b64/be32 sanity
        val ct = Crypto.cbcEncrypt(key, ByteArray(16) { it.toByte() }, "hello world!!!!!".toByteArray())
        assertEquals("hello world!!!!!", Crypto.cbcDecrypt(key, ByteArray(16) { it.toByte() }, ct).decodeToString())
        assertEquals("aGVsbG8=", Crypto.b64encode("hello".toByteArray()))
        assertEquals("hello", Crypto.b64decode("aGVsbG8").decodeToString())
        assertEquals(0x01020304, Crypto.readBe32(Crypto.be32(0x01020304)))
        assertEquals("00ff", hexToBytes("00ff").hex())
    }

    @Test
    fun sessionKeyVectors() {
        val r2 = ByteArray(21) { it.toByte() }
        assertEquals("0eb83b1d1b437acce3fb5163a3e99f8c", SessionKey.dfunc(r2).hex())
        val built = SessionKey.buildSessionKeyR1(
            r2,
            sk = ByteArray(16) { it.toByte() },
            hu = ByteArray(20) { it.toByte() },
            r1 = ByteArray(44) { it.toByte() },
            iv = ByteArray(16) { it.toByte() },
            integrity = ByteArray(16) { 0xEE.toByte() },
        )
        assertEquals(112, built.sessionKeyR1.size)
        assertEquals("4c2ebac7f62ab07694962e73381c376462e7d2828944cc4bd459a4933cc6968e",
            Crypto.sha256(built.sessionKeyR1).hex())
        assertEquals("000102030405060708090a0b0c0d0e0f", built.sessionKeyR1.copyOfRange(0, 16).hex())
        val v = SessionKey.verifySessionKeyR1(r2, built.sessionKeyR1, built.integrity)
        assertTrue(v.valid)
        assertEquals("000102030405060708090a0b0c0d0e0f", v.sk.hex())
        assertEquals("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", v.integrityDecrypted.hex())
    }

    @Test
    fun tllvVectors() {
        val stream = Tllv.buildTllvStream(
            keyUri = "skd://itunes.apple.com/test",
            adamId = 12345,
            movieId = 0x1122334455667788uL,
            now = 1700000000L,
            rngIn = Tllv.FixedByteRng(0xAA),
            extDeviceAuthBody = ByteArray(80),
            sessionKeyR1Integrity = ByteArray(16),
            sessionKeyR1 = ByteArray(112),
            r2 = ByteArray(21),
        )
        assertEquals(4528, stream.size)
        assertEquals("5c57c00af2f1de3d4ca7846142a35a783deb494ecc0bededa2686aaaa54c4751",
            Crypto.sha256(stream).hex())
        val blocks = Tllv.parseTllvStream(stream)
        assertEquals(66, blocks.size)
        val sem = blocks.filter { it.isSemantic }
        assertEquals(19, sem.size)
        assertEquals("AssetID", sem[2].name)
        assertEquals("skd://itunes.apple.com/test", sem[2].value.decodeToString())
        assertEquals("6553f100f4dee5a21122334455667788", sem.first { it.name == "MediaPlaybackState" }.value.hex())
    }

    @Test
    fun ckcUnwrapVector() {
        val ckcHex = "0000000200000000101112131415161718191a1b1c1d1e1f000000b08e83010d252005497ac5a48c9b8a4578e6e98a3454b1eeb8a12a48eabcf43ed5e914bef3ff9609cd4737453048a5b163263fb3015e6727c6926aa3cf03a3e5a1d6a502c0f17b3d8c8425fb2bfb018d2240625f8e6d676d7ba92f56c76e73f2edf2c0f3f4ea86e03d339152ac0ca3067f1f5c4ed3ec2a460ef9d63bf5a95effc7bc00d59878229aef9471a48c62632beff3061e487fe067a54da8efff574cf451cfac581e2974fd1e638d3becd587afb7"
        val msg = Ckc.parseCkc(hexToBytes(ckcHex))
        assertEquals(2, msg.version)
        assertEquals(176, msg.payloadLen)
        val key = Ckc.unwrapCkc(
            msg,
            r1 = ByteArray(112) { it.toByte() },
            antiReplaySeed = ByteArray(16) { 0xAB.toByte() },
            sk = ByteArray(16) { (it + 16).toByte() },
        )
        assertEquals("42424242424242424242424242424242", key.key.hex())
        assertEquals("101112131415161718191a1b1c1d1e1f", key.iv.hex())
        assertEquals(listOf("R1", "EncryptedCK"), key.slabs.map { it.name })
    }

    @Test
    fun spcContainerVectors() {
        val certDer = java.util.Base64.getDecoder().decode("MIICoDCCAYigAwIBAgICMDkwDQYJKoZIhvcNAQELBQAwEzERMA8GA1UEAwwIdGVzdC1mcHMwHhcNMjAwMTAxMDAwMDAwWhcNMzUwMTAxMDAwMDAwWjATMREwDwYDVQQDDAh0ZXN0LWZwczCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAMJdJmGbI04PJ2SiRP5tKuzrEqsxOZ0TqUTyNYTGeJWv4VsReLR2w6ysDvaRNNXSAe2CS6k1oClp5GQ67ctBYRsieViUXJpuYfk18gPAP+j95JHYE3JyuPqzJfktj4NWN3y6dZ4lktdeKLbfdlg1w9CMSblc0znLAmWTQmLp55p86hVt1LZ35eLZqk7utsjPOPXBms5CtqdRvIJiXBXfwp/j/8HUpmvko/KttO1pgmRxiCi9V0Ipg1np8rAy51QzKY94L70STrDEg+ZfgzAUpZu1oDJyW0OUEggqiSMxVhGvMt+DLm/hUbDxftzubm9K2XVt8EMgm457X0Azj3arzlMCAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAVHyHxqRu98+dSnvLQ+NC/u1kLC7/c/eKS/ALApxVgvjs+mahLXEEmtcJblp83RjFiuY9REN/KxSJI9A/TSG/5CIy2o6YmrOcpaKw02EcFn9BRVnaE8WUFpdE+cSHU1ZAHC4wfB9jGurlEUkIriETd3UVuO8r0zZMsVXHyaDlD7/+5LYbiv5LIbbItVo2ZPPsZJjrpoMc+Tl24D7Old8UUP7RALh6Wh8j4V6ym0H+q3ZTAWXLBZw+wkb1DT4qwM4PDBFYLjWmqrS8AnRE1V7xw0Ftr1jvtCb3dS6QEj565WHnl7e71BycV+629WVOAoq51h0rH3LPBArnOzdHIjO4VQ==")
        val leaf = SpcContainer.selectLeafCert(certDer)
        assertEquals("3bfd4f45554dd570f67a990ece1f0ec2da9c9e98", Crypto.bytesToHex(leaf.sha1))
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
                java.util.Base64.getDecoder().decode("MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQDCXSZhmyNODydkokT+bSrs6xKrMTmdE6lE8jWExniVr+FbEXi0dsOsrA72kTTV0gHtgkupNaApaeRkOu3LQWEbInlYlFyabmH5NfIDwD/o/eSR2BNycrj6syX5LY+DVjd8unWeJZLXXii233ZYNcPQjEm5XNM5ywJlk0Ji6eeafOoVbdS2d+Xi2apO7rbIzzj1wZrOQranUbyCYlwV38Kf4//B1KZr5KPyrbTtaYJkcYgovVdCKYNZ6fKwMudUMymPeC+9Ek6wxIPmX4MwFKWbtaAycltDlBIIKokjMVYRrzLfgy5v4VGw8X7c7m5vStl1bfBDIJuOe19AM492q85TAgMBAAECggEAQYXgkggYS1DtgU34/2KzFWKcDQ1PtGXz6vPSWfwEm8XKrYZC0Ge3SIdKlhHWo3ykPLrvodAbucpife2ly58zStAA431EiKVMrxRiDaSqhvPMseQLjkohlRZ+5zVWS7rtgsVjMFjPW355MEk+HrelVzFsCyrBZJrNKIwP1cOv2dLLOrzPNfK6nSZPUrUrKSh94jDDSt/utXZWLdzEqbQ6pghoD50Uxkct0kted0PaR7ya+wlErrxlfQXaGlX/sKG1AvaoRfnkauGPsCW84FPR+qcLpnrcvqD04l5ArVAP4qYvp/p7pYLq+FBvQlagDPapxs093X60CV8+Vps3rLB32QKBgQDgVT3VOTsj8lgdl4/p4ZJMUtViAwC5gkuYGhqlx0gwbSjfz5+H7uca2P+CMLQ2i9/nOmnIyaWugs0KJiq95WS0pYLqFOyyNg2dWfAQsA1A8u/FJXVR8GEUH/OSw9+X3/jacG1tjI5Yj69k2U2kwR//yCk+JiWxOE74fV6ZDRIvKQKBgQDdzOjh9lXDCS6ERl32PI1bGaASTkbI8iT5UX6igUOIC3khF8/U43SvSrEXimYmYj+SapzcIiTHmN5n7nw31wQzrqc8ZDE9eqyU2ebhl0I/FSKkTSJy2VdG2B/Ydxlei75NYL6KpJi0ZHbwIpoOloEG1okgmXQ2+o6AVegSfrXNGwKBgCwxvte1yafgQ2m5BRoPXVH58522d7sUJy5U3jEQnHEl4CqPbZ9K+m54l4WfcLFaRwb3pAVxbFl/3UMFl+AHRBqujKbu7l6BdZctM7Ul6caE1aWiJoW49HcRgFvGiNMTxaPLCFPPn+9khyo4ASrW/SXX2gArZbuPG0eq8yr1v0JZAoGBAKHDEVHDa7br2l4kR+EPNnTrkn/nUN67I1YmJnp0VgFBhN0q1avJG8/AZLnreSajXwP092PhDvv3NLWODFBZY7ohtdxoojTZZEbHSQjcXTdOvc4gZ3BlrK6Bb3BbJEh9GJSsaysIckqWPtxSEBN1lrKbArWg1U5HnGhivvfGK+djAoGADdcJ+vKaQh6PQHcR0LRFYai4Oro26PEJpdDDi6NzUkPJbrcqOwXnydfP0uytqhvqzXF2dGXjv4JWs9ZYILzzFCi7ZTmiG7sCfq9TQ3EC40cvzOzbgVR116EGSsdYoaVQ7Ho0Bx79tJEExsbJg0fEAqWxjzDBIRCdZelo4lsIqAI=")))
        val parsed = SpcContainer.parseSpc(spc, expectedCertDer = certDer, spck = spck, privateKey = priv)
        assertTrue("checks=${parsed.checks}", parsed.valid)
        assertTrue(plain.contentEquals(parsed.plaintextTllv!!))
        assertTrue(spck.contentEquals(parsed.unwrappedSpck!!))

        // SPC v3 CMAC + roundtrip
        val mk = ByteArray(16) { it.toByte() }
        val (encKey, encIv, intKey) = SpcContainer.deriveSpcV3Keys(mk)
        assertEquals("dfc856ebfbe4bc6f22f767e2b7d7565f", Crypto.bytesToHex(
            SpcContainer.computeSpcV3Cmac(intKey, "hello container cmac test!!".toByteArray())))
        val built3 = SpcContainer.buildSpcV3Container(plain, certDer, masterKey = mk)
        val parsed3 = SpcContainer.parseSpcV3Container(built3.data, expectedCertDer = certDer, masterKey = mk)
        assertTrue("checks3=${parsed3.checks}", parsed3.valid)
        assertTrue(plain.contentEquals(parsed3.plaintextTllv!!))
    }

    @Test
    fun fieldsVectors() {
        val certDer = java.util.Base64.getDecoder().decode("MIICoDCCAYigAwIBAgICMDkwDQYJKoZIhvcNAQELBQAwEzERMA8GA1UEAwwIdGVzdC1mcHMwHhcNMjAwMTAxMDAwMDAwWhcNMzUwMTAxMDAwMDAwWjATMREwDwYDVQQDDAh0ZXN0LWZwczCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAMJdJmGbI04PJ2SiRP5tKuzrEqsxOZ0TqUTyNYTGeJWv4VsReLR2w6ysDvaRNNXSAe2CS6k1oClp5GQ67ctBYRsieViUXJpuYfk18gPAP+j95JHYE3JyuPqzJfktj4NWN3y6dZ4lktdeKLbfdlg1w9CMSblc0znLAmWTQmLp55p86hVt1LZ35eLZqk7utsjPOPXBms5CtqdRvIJiXBXfwp/j/8HUpmvko/KttO1pgmRxiCi9V0Ipg1np8rAy51QzKY94L70STrDEg+ZfgzAUpZu1oDJyW0OUEggqiSMxVhGvMt+DLm/hUbDxftzubm9K2XVt8EMgm457X0Azj3arzlMCAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAVHyHxqRu98+dSnvLQ+NC/u1kLC7/c/eKS/ALApxVgvjs+mahLXEEmtcJblp83RjFiuY9REN/KxSJI9A/TSG/5CIy2o6YmrOcpaKw02EcFn9BRVnaE8WUFpdE+cSHU1ZAHC4wfB9jGurlEUkIriETd3UVuO8r0zZMsVXHyaDlD7/+5LYbiv5LIbbItVo2ZPPsZJjrpoMc+Tl24D7Old8UUP7RALh6Wh8j4V6ym0H+q3ZTAWXLBZw+wkb1DT4qwM4PDBFYLjWmqrS8AnRE1V7xw0Ftr1jvtCb3dS6QEj565WHnl7e71BycV+629WVOAoq51h0rH3LPBArnOzdHIjO4VQ==")
        val body = Fields.buildExtDeviceAuthBody(
            certDer,
            nonce16 = ByteArray(16) { it.toByte() },
            tail32 = ByteArray(32) { it.toByte() },
        )
        assertEquals(
            "e92c2ed8770c3303ccd8a474b1bf1d54ee1ec1f3452e3659aebb40867e4aaddc6889fad7c7d9a6e25fbdc1e9a8e3cb159f916b8c9c5a44715c1d896ef441805e701b7a4edbb1af09f68ec230eb397de5",
            Crypto.bytesToHex(body),
        )
        val chk = Fields.decryptExtDeviceAuthBody(body, expectedCertDer = certDer)
        assertTrue(chk.valid)
        assertEquals(32, chk.tailLen)
        assertEquals(144, Fields.sampleSemanticPadLen(64, Tllv.FixedByteRng(queue = listOf(byteArrayOf(200.toByte())))))
        assertEquals(listOf(304 to 298), Fields.sampleGapDecoys(Tllv.FixedByteRng(0xAA)))
        val layout = Fields.sampleDefaultLayout(28, Tllv.FixedByteRng(0xAA))
        assertEquals(19, layout.semanticTotals.size)
        assertEquals(64, layout.semanticTotals[Tllv.TAG_SECURITY_LEVEL_REPORT])
        assertEquals(64, layout.semanticTotals[Tllv.TAG_ASSET_ID])
        assertEquals(128, layout.semanticTotals[Tllv.TAG_EXT_DEVICE_AUTH_BLOCK])
        assertEquals(112, layout.semanticTotals[Tllv.TAG_RETURN_REQUEST])
        assertEquals(160, layout.semanticTotals[Tllv.TAG_SESSION_KEY_R1])
        assertEquals(19, layout.gapsBefore.size)
        assertEquals(0, (layout.gapsBefore[0] as Tllv.Gap.Specs).specs.size)
        assertTrue(layout.gapsBefore.drop(1).all { (it as Tllv.Gap.Specs).specs.size == 1 })
    }

    @Test
    fun movieIdVectors() {
        val g42 = MovieId.Generator(seed = 42u)
        val t = g42.nextMovieIdWithTrace()
        assertEquals(0x68773a9e18a69b21uL, t.movieId)
        assertEquals(2, t.twists); assertEquals(2, t.words); assertEquals(0, t.rejectedZeroBytes); assertEquals(2, t.mtiAfter)
        assertEquals(0xc0d0af3819365891uL, g42.nextMovieId())
        assertEquals(0x076f88c6cb384debuL, MovieId.generateMovieId(seed = 0u))
        assertEquals(0x607704515fb92ee4uL, MovieId.generateMovieId(seed = 0xFFFFFFFFu))
        val g7 = MovieId.Generator(seed = 7u)
        assertEquals(0x5cbde29b54cfb7e8uL, g7.nextMovieId())
        assertEquals(0x43d8a770060531b8uL, g7.nextMovieId())
        assertEquals(0xDFF4EC1Au, MovieId.mixEntropySeed(
            listOf(1u, 2u, 3u),
            listOf(1700000000L to 123456L, 1700000001L to 654321L)))
        val mt = MovieId.mtInitState(42u)
        assertEquals(0x2Au, mt[0]); assertEquals(0x0197B52Au, mt[623])
        assertTrue(MovieId.isValidMovieId(0x1122334455667788uL))
        assertTrue(!MovieId.isValidMovieId(0x1122334455667700uL))
    }

    @Test
    fun pyRandomVectors() {
        assertEquals("9d79b1a37f31801cd11a6706fb40d6bd", Crypto.bytesToHex(PyRandom(42).randbytes(16)))
        assertEquals("cd072cd8be6f9f62ac4c09c28206e7e3", Crypto.bytesToHex(PyRandom(0).randbytes(16)))
        assertEquals("b7d432a47c7738717feacc8acba3bfb5", Crypto.bytesToHex(PyRandom(123456789).randbytes(16)))
        assertEquals("f8eed4f595b91070b47be7f1f9356ee2",
            Crypto.bytesToHex(PyRandom(java.math.BigInteger("1180591620717411315769")).randbytes(16)))
        assertEquals("38b4e652e44da7f2", Crypto.bytesToHex(PyRandom(-7L).randbytes(8)))
        val seq = PyRandom(42)
        assertEquals("9d79b1a3", Crypto.bytesToHex(seq.randbytes(4)))
        assertEquals("1c", Crypto.bytesToHex(seq.randbytes(1)))
        assertEquals("d11a6706fb40d6bd57526846903bb13ede562439e9c1b823a96089bca71f3d1aad",
            Crypto.bytesToHex(seq.randbytes(33)))
        assertEquals(java.math.BigInteger("4517457392071889495"), PyRandom(42).apply { randbytes(16) }.getrandbits(64))
    }

    @Test
    fun deviceAuthVectors() {
        val certDer = java.util.Base64.getDecoder().decode("MIICoDCCAYigAwIBAgICMDkwDQYJKoZIhvcNAQELBQAwEzERMA8GA1UEAwwIdGVzdC1mcHMwHhcNMjAwMTAxMDAwMDAwWhcNMzUwMTAxMDAwMDAwWjATMREwDwYDVQQDDAh0ZXN0LWZwczCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAMJdJmGbI04PJ2SiRP5tKuzrEqsxOZ0TqUTyNYTGeJWv4VsReLR2w6ysDvaRNNXSAe2CS6k1oClp5GQ67ctBYRsieViUXJpuYfk18gPAP+j95JHYE3JyuPqzJfktj4NWN3y6dZ4lktdeKLbfdlg1w9CMSblc0znLAmWTQmLp55p86hVt1LZ35eLZqk7utsjPOPXBms5CtqdRvIJiXBXfwp/j/8HUpmvko/KttO1pgmRxiCi9V0Ipg1np8rAy51QzKY94L70STrDEg+ZfgzAUpZu1oDJyW0OUEggqiSMxVhGvMt+DLm/hUbDxftzubm9K2XVt8EMgm457X0Azj3arzlMCAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAVHyHxqRu98+dSnvLQ+NC/u1kLC7/c/eKS/ALApxVgvjs+mahLXEEmtcJblp83RjFiuY9REN/KxSJI9A/TSG/5CIy2o6YmrOcpaKw02EcFn9BRVnaE8WUFpdE+cSHU1ZAHC4wfB9jGurlEUkIriETd3UVuO8r0zZMsVXHyaDlD7/+5LYbiv5LIbbItVo2ZPPsZJjrpoMc+Tl24D7Old8UUP7RALh6Wh8j4V6ym0H+q3ZTAWXLBZw+wkb1DT4qwM4PDBFYLjWmqrS8AnRE1V7xw0Ftr1jvtCb3dS6QEj565WHnl7e71BycV+629WVOAoq51h0rH3LPBArnOzdHIjO4VQ==")
        val blk = DeviceAuth.encodeExtDeviceAuthBlock(
            certDer = certDer,
            nonce = ByteArray(16) { it.toByte() },
            sessionMaterial = ByteArray(32) { it.toByte() },
        )
        assertEquals(
            "0000000200000050e92c2ed8770c3303ccd8a474b1bf1d54101185cd1e0c76943a5fa49c3943197232950f6b3375c9adb7ba4901a7b7b13ad0c3407a3da14778c6907e40d2fdcaf2affb298aadfad7b7544efe4f05f16cfd",
            Crypto.bytesToHex(blk),
        )
        val dec = DeviceAuth.decodeExtDeviceAuthBlock(blk)
        assertEquals(2, dec.version)
        assertEquals(0x14080100, dec.flags)
        assertEquals(4, dec.authType)
        assertEquals(32, dec.sessionMaterialLen)
        val ident = DeviceAuth.encodeMacosDeviceIdentityFromUuid(
            "123e4567-e89b-12d3-a456-426614174000", version = 1, flags = 7, osVersion = 0x001A0703)
        assertEquals("0000000100000007123e4567e89b12d3a4564266141740000000000000000000001a0703",
            Crypto.bytesToHex(ident))
        val decIdent = DeviceAuth.decodeMacosDeviceIdentityValue(ident)
        assertEquals("123E4567-E89B-12D3-A456-426614174000", decIdent.platformUuidStr)
        assertEquals(0x001A0703, decIdent.osVersion)
    }

    @Test
    fun generatorSeededVectors() {
        val cert = java.util.Base64.getDecoder().decode("MIICoDCCAYigAwIBAgICMDkwDQYJKoZIhvcNAQELBQAwEzERMA8GA1UEAwwIdGVzdC1mcHMwHhcNMjAwMTAxMDAwMDAwWhcNMzUwMTAxMDAwMDAwWjATMREwDwYDVQQDDAh0ZXN0LWZwczCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAMJdJmGbI04PJ2SiRP5tKuzrEqsxOZ0TqUTyNYTGeJWv4VsReLR2w6ysDvaRNNXSAe2CS6k1oClp5GQ67ctBYRsieViUXJpuYfk18gPAP+j95JHYE3JyuPqzJfktj4NWN3y6dZ4lktdeKLbfdlg1w9CMSblc0znLAmWTQmLp55p86hVt1LZ35eLZqk7utsjPOPXBms5CtqdRvIJiXBXfwp/j/8HUpmvko/KttO1pgmRxiCi9V0Ipg1np8rAy51QzKY94L70STrDEg+ZfgzAUpZu1oDJyW0OUEggqiSMxVhGvMt+DLm/hUbDxftzubm9K2XVt8EMgm457X0Azj3arzlMCAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAVHyHxqRu98+dSnvLQ+NC/u1kLC7/c/eKS/ALApxVgvjs+mahLXEEmtcJblp83RjFiuY9REN/KxSJI9A/TSG/5CIy2o6YmrOcpaKw02EcFn9BRVnaE8WUFpdE+cSHU1ZAHC4wfB9jGurlEUkIriETd3UVuO8r0zZMsVXHyaDlD7/+5LYbiv5LIbbItVo2ZPPsZJjrpoMc+Tl24D7Old8UUP7RALh6Wh8j4V6ym0H+q3ZTAWXLBZw+wkb1DT4qwM4PDBFYLjWmqrS8AnRE1V7xw0Ftr1jvtCb3dS6QEj565WHnl7e71BycV+629WVOAoq51h0rH3LPBArnOzdHIjO4VQ==")
        val res = Generator.generate(Generator.SpcRequest(
            certDer = cert, keyUri = "skd://itunes.apple.com/test",
            adamId = 12345, seed = 42, now = 1700000000))
        assertEquals(6448, res.summary["total_len"])
        assertEquals(6144, res.summary["payload_len"])
        assertEquals(60, res.summary["tllv_total_blocks"])
        assertEquals(19, res.summary["tllv_semantic_blocks"])
        assertEquals("0x68773a9e18a69b21", res.summary["movie_id"])
        assertEquals("d5d7d487ff2a0f07dd2c593b45c9573e", res.summary["data_iv"])
        assertEquals("3bfd4f45554dd570f67a990ece1f0ec2da9c9e98", res.summary["cert_hash"])
        assertEquals("2aba83527aed094dea7e004d4cb05401b9e347aebded1fee2543f3d19eda1bda",
            Crypto.bytesToHex(Crypto.sha256(res.tllv)))
        val spck = Crypto.hexToBytes("00d67111e5137d75c377f11ad86c65ab")
        val parsed = SpcContainer.parseSpc(res.data, expectedCertDer = cert, spck = spck)
        assertTrue(parsed.valid)
        assertTrue(parsed.plaintextTllv!!.contentEquals(res.tllv))

        // windows v3 video alignment (seeded transform)
        val opts = SpcTllvOptions.windowsV3Video()
        val (alignedData, alignedPlain) = Generator.applyTllvOptions(res.data, cert, spck, opts, seed = 42)
        assertEquals("a921d4ab963d12ec7031c3fb4597728fde96e3ceb34b3a41b96b6dad1e0ea93e",
            Crypto.bytesToHex(Crypto.sha256(alignedPlain)))
        assertEquals(6240, alignedPlain.size)
        val v3 = SpcContainer.parseSpcV3Container(
            Generator.applyTllvOptions(res.data, cert, spck, opts, seed = 42, containerVersion = 3).first,
            expectedCertDer = cert, masterKey = spck)
        assertTrue(v3.valid)
        assertTrue(v3.plaintextTllv!!.contentEquals(alignedPlain))

        // full v3 video build, seed 7
        val video = Generator.buildSpcV3Video(
            certDer = cert, keyUri = "skd://itunes.apple.com/test", adamId = 12345,
            seed = 7, now = 1700000000)
        assertEquals(6296, video.summary["container_len"])
        assertEquals("94e194415fd0ab344c49738d532f611fb2296a391cd8bd266a30d21bb907c9a4",
            Crypto.bytesToHex(Crypto.sha256(video.tllv)))
        val videoSpck = PyRandom(java.math.BigInteger.valueOf(7) xor java.math.BigInteger.valueOf(0x5350434BL)).randbytes(16)
        val pv = SpcContainer.parseSpcV3Container(video.data, expectedCertDer = cert, masterKey = videoSpck)
        assertTrue(pv.valid)
        assertTrue(pv.plaintextTllv!!.contentEquals(video.tllv))
    }

    @Test
    fun adiVectors() {
        assertEquals("7f687a5423b2726f8c71a5ca6526a811dcf58b70a8f0c87b21ac983c51cddf13",
            Crypto.bytesToHex(AdiCore.androidHash(ByteArray(0))))
        assertEquals("e6c9121b5907d6dd09a6cd9291d9653c2247dc979e125eb05459941fac306b43",
            Crypto.bytesToHex(AdiCore.androidHash("abc".toByteArray(Charsets.UTF_8))))
        assertEquals("469653f32f9d306945a2c750a17a0981813d2adfaac5edfed70a01173df7ba36",
            Crypto.bytesToHex(AdiCore.androidHash(ByteArray(100) { it.toByte() })))
        assertEquals("00216d5756f55fbf02be016f8ca97e62974e5f397bd168d7e7884b8e8c170c04",
            Crypto.bytesToHex(AdiArithmetic.arithmeticHash("abc".toByteArray(Charsets.UTF_8))))
        assertEquals("ed6dd66333791fd0a4b7fc178fdcb8a5",
            Crypto.bytesToHex(AdiCore.generateAndroidOtp(
                ByteArray(32) { it.toByte() }, 123456u, ByteArray(16) { it.toByte() })))
        assertEquals("cc048ce4f4f19a39c010cbc38a606627",
            Crypto.bytesToHex(AdiArithmetic.generateStoreOtp(
                ByteArray(32) { it.toByte() }, 123456u, ByteArray(16) { it.toByte() })))
        assertEquals("AAAABAAAABAAAQIDBAUGBwgJCgsMDQ4P",
            AdiCore.otpHeader(ByteArray(16) { it.toByte() }))
        val opaque = ByteArray(384) { ((it * 7 + 3) and 0xFF).toByte() }
        assertEquals("9dfe2802b41bb313487dcdd5e80784eb",
            Crypto.bytesToHex(AdiDevice.decodeAndroidDeviceKey(opaque)))
        assertEquals(
            "082c5764ad2493b32b838bf741280cc548e89bea37ad1114a98c0cdd491bdc73b796df5e691707489dbeba5ccf1e8c275915cb12ae831ac1ec151ca846b8624a",
            Crypto.bytesToHex(AdiDevice.decodeGsaSecondary(
                opaque.copyOf(64), AdiDevice.androidSecondaryParameters())))
        val key = ByteArray(16) { it.toByte() }
        val lastRound = AdiBackend.expandAes128Key(key).last()
        assertEquals(Crypto.bytesToHex(key), Crypto.bytesToHex(AdiBackend.recoverAes128Key(lastRound)))
    }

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
        assertTrue(sig.copyOfRange(37, sig.size).contentEquals(ByteArray(448)))
        // certificate container
        val container = java.util.Base64.getDecoder().decode("AQEAAAKkMIICoDCCAYigAwIBAgICMDkwDQYJKoZIhvcNAQELBQAwEzERMA8GA1UEAwwIdGVzdC1mcHMwHhcNMjAwMTAxMDAwMDAwWhcNMzUwMTAxMDAwMDAwWjATMREwDwYDVQQDDAh0ZXN0LWZwczCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAMJdJmGbI04PJ2SiRP5tKuzrEqsxOZ0TqUTyNYTGeJWv4VsReLR2w6ysDvaRNNXSAe2CS6k1oClp5GQ67ctBYRsieViUXJpuYfk18gPAP+j95JHYE3JyuPqzJfktj4NWN3y6dZ4lktdeKLbfdlg1w9CMSblc0znLAmWTQmLp55p86hVt1LZ35eLZqk7utsjPOPXBms5CtqdRvIJiXBXfwp/j/8HUpmvko/KttO1pgmRxiCi9V0Ipg1np8rAy51QzKY94L70STrDEg+ZfgzAUpZu1oDJyW0OUEggqiSMxVhGvMt+DLm/hUbDxftzubm9K2XVt8EMgm457X0Azj3arzlMCAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAVHyHxqRu98+dSnvLQ+NC/u1kLC7/c/eKS/ALApxVgvjs+mahLXEEmtcJblp83RjFiuY9REN/KxSJI9A/TSG/5CIy2o6YmrOcpaKw02EcFn9BRVnaE8WUFpdE+cSHU1ZAHC4wfB9jGurlEUkIriETd3UVuO8r0zZMsVXHyaDlD7/+5LYbiv5LIbbItVo2ZPPsZJjrpoMc+Tl24D7Old8UUP7RALh6Wh8j4V6ym0H+q3ZTAWXLBZw+wkb1DT4qwM4PDBFYLjWmqrS8AnRE1V7xw0Ftr1jvtCb3dS6QEj565WHnl7e71BycV+629WVOAoq51h0rH3LPBArnOzdHIjO4VVRBSUw=")
        val (chain, tail) = SapCertificate.splitChain(container)
        assertEquals(1, chain.size)
        assertEquals("TAIL", String(tail, Charsets.UTF_8))
        val cp = SapCertificate.certificateParameters(container)
        assertEquals("a7faf73077bdbe203e75652d233e624b348b89e7eb510502e14a24f3b819a153", Crypto.bytesToHex(Crypto.sha256(cp.modulus)))
        assertEquals("0000000000003039", Crypto.bytesToHex(cp.identifier))
    }

    @Test
    fun sapSessionInitialVectors() {
        val params = SapSession.macParameters()
        assertEquals("db150d4d", Crypto.bytesToHex(params.wordBias))
        assertEquals(8, params.rounds.size)
        val field = ByteArray(576) { ((it * 3 + 1) and 0xFF).toByte() }
        assertEquals("cb051d5dab859ddd2be5fd5d9b554d0d",
            Crypto.bytesToHex(SapSession.macRawRoundWords(field, params.wordBias).copyOf(16)))
        val prog = SapSession.macControlProgram(field)
        assertEquals(listOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 3), prog[0])
        assertEquals(listOf(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 5), prog[15])
        val masks = ByteArray(2304) { ((it * 11 + 2) and 0xFF).toByte() }
        assertEquals("0065006500eb00d100af00e500e300cf",
            Crypto.bytesToHex(SapSession.prepareMacPairSums(field, masks).copyOf(16)))
        val key = ByteArray(16) { it.toByte() }
        val sched = AdiBackend.expandAes128Key(key)
        val observed = (0 until 8).map { sched[9 - it].copyOfRange(4, 8) }
        assertEquals(Crypto.bytesToHex(key),
            Crypto.bytesToHex(SapSession.recoverMacKeyFromSecondWords(observed)))
        val enc = SapInitial.encryptInitialPayload(
            ByteArray(16) { it.toByte() }, ByteArray(16) { (it + 16).toByte() },
            ByteArray(11) { 0xAA.toByte() }, ByteArray(16) { (it + 32).toByte() }, ByteArray(16))
        assertEquals("cacf4ef781d0a9b578470a5040c77befb5e3755d47d3a95d6d4885cdbb9a4bbb60e354fc2be434a849379aba70fca0b1",
            Crypto.bytesToHex(enc))
        val oaep = SapInitial.encodeInitialOaep(
            "hello sap".toByteArray(Charsets.UTF_8), ByteArray(20) { it.toByte() })
        assertEquals("007e26057a2432f305b3f08ab7887457", Crypto.bytesToHex(oaep.copyOf(16)))
        val pkt = SapInitial.assembleInitialRequest(ByteArray(8), oaep, ByteArray(16), enc, ByteArray(20))
        assertEquals(354, pkt.size)
        assertEquals("01080000000000000000", Crypto.bytesToHex(pkt.copyOf(10)))
    }

    @Test
    fun sapSetupSessionAndPlistVectors() {
        val cert = java.util.Base64.getDecoder().decode("MIICoDCCAYigAwIBAgICMDkwDQYJKoZIhvcNAQELBQAwEzERMA8GA1UEAwwIdGVzdC1mcHMwHhcNMjAwMTAxMDAwMDAwWhcNMzUwMTAxMDAwMDAwWjATMREwDwYDVQQDDAh0ZXN0LWZwczCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAMJdJmGbI04PJ2SiRP5tKuzrEqsxOZ0TqUTyNYTGeJWv4VsReLR2w6ysDvaRNNXSAe2CS6k1oClp5GQ67ctBYRsieViUXJpuYfk18gPAP+j95JHYE3JyuPqzJfktj4NWN3y6dZ4lktdeKLbfdlg1w9CMSblc0znLAmWTQmLp55p86hVt1LZ35eLZqk7utsjPOPXBms5CtqdRvIJiXBXfwp/j/8HUpmvko/KttO1pgmRxiCi9V0Ipg1np8rAy51QzKY94L70STrDEg+ZfgzAUpZu1oDJyW0OUEggqiSMxVhGvMt+DLm/hUbDxftzubm9K2XVt8EMgm457X0Azj3arzlMCAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAVHyHxqRu98+dSnvLQ+NC/u1kLC7/c/eKS/ALApxVgvjs+mahLXEEmtcJblp83RjFiuY9REN/KxSJI9A/TSG/5CIy2o6YmrOcpaKw02EcFn9BRVnaE8WUFpdE+cSHU1ZAHC4wfB9jGurlEUkIriETd3UVuO8r0zZMsVXHyaDlD7/+5LYbiv5LIbbItVo2ZPPsZJjrpoMc+Tl24D7Old8UUP7RALh6Wh8j4V6ym0H+q3ZTAWXLBZw+wkb1DT4qwM4PDBFYLjWmqrS8AnRE1V7xw0Ftr1jvtCb3dS6QEj565WHnl7e71BycV+629WVOAoq51h0rH3LPBArnOzdHIjO4VQ==")
        val container = byteArrayOf(1, 1) +
            ByteArray(4) { i -> ((cert.size shr (24 - 8 * i)) and 0xFF).toByte() } + cert
        val ent = SapSetupSession.SapEntropy(
            ByteArray(104) { ((it * 3) and 0xFF).toByte() },
            ByteArray(33) { ((it * 7) and 0xFF).toByte() },
            ByteArray(16) { (it + 1).toByte() })
        val s = SapSetupSession(container, ent)
        assertEquals(354, s.request.size)
        assertEquals("f7cd66c28ecb6bf1e51c292610d46fe60d392442b2c42501b42811d90bd2a65b",
            Crypto.bytesToHex(Crypto.sha256(s.request)))
        assertEquals("a8abaeb1b4b7babdc0c3c6c9cccfd2d5", Crypto.bytesToHex(s.loader))
        assertEquals("d8dbdee1e4e7eaedf0f3f6f9fcff0205", Crypto.bytesToHex(s.setupNonce))
        assertEquals(19, s.profile.size)
        val blob = SapSetupSession.makeSessionBlob(
            s.certificate, s.profile, ByteArray(16) { it.toByte() }, ByteArray(159) { 9 })
        assertEquals(464, blob.size)
        assertEquals("030000004200000100abcdefabcdefab", Crypto.bytesToHex(blob.copyOf(16)))
        val bin = java.util.Base64.getDecoder().decode(
            "YnBsaXN0MDDVAQIDBAUGBwsMDVRibG9iVWl0ZW1zUW5UbmFtZVJva08QIAABAgMEBQYHCAkKCwwNDg8QERITFBUWFxgZGhscHR4fowgJChABU3R3byNADAAAAAAAABAqVHRlc3QJCBMYHiAlKEtPUVVeYGUAAAAAAAABAQAAAAAAAAAOAAAAAAAAAAAAAAAAAAAAZg==")
        @Suppress("UNCHECKED_CAST")
        val parsed = Plist.parse(bin) as Map<String, Any?>
        assertEquals("test", parsed["name"])
        assertEquals(42L, parsed["n"])
        assertEquals(true, parsed["ok"])
        assertEquals(listOf(1L, "two", 3.5), parsed["items"])
        assertTrue((parsed["blob"] as ByteArray).contentEquals(ByteArray(32) { it.toByte() }))
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>sign-sap-setup-buffer</key>
	<data>
	AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEy
	MzQ1Njc4OTo7PD0+Pw==
	</data>
</dict>
</plist>
"""
        @Suppress("UNCHECKED_CAST")
        val parsedXml = Plist.parseXml(xml) as Map<String, Any?>
        assertTrue((parsedXml["sign-sap-setup-buffer"] as ByteArray)
            .contentEquals(ByteArray(64) { it.toByte() }))
        val written = Plist.writeXml(mapOf("k" to "v<i>&", "n" to 7L, "d" to ByteArray(4) { it.toByte() }))
        @Suppress("UNCHECKED_CAST")
        val reparsed = Plist.parse(written) as Map<String, Any?>
        assertEquals("v<i>&", reparsed["k"])
        assertEquals(7L, reparsed["n"])
        assertTrue((reparsed["d"] as ByteArray).contentEquals(byteArrayOf(0, 1, 2, 3)))
    }

    @Test
    fun provisioningHardwareMessagesVectors() {
        val hh = ByteArray(20) { it.toByte() }
        val params = ByteArray(256) { ((it * 13 + 7) and 0xFF).toByte() }
        val seed = ProvisioningHardware.makeProvisioningHardwareSeed(hh, params.copyOf(128))
        assertEquals(191, seed.size)
        assertEquals("80c0586f1fa132161da5d997b89560f5856660ddac28f3779e317812f61b11f9",
            Crypto.bytesToHex(Crypto.sha256(seed)))
        assertEquals("0b9a09a0b4f78e9b08c69600b5d07cec3bf0e7f8",
            Crypto.bytesToHex(ProvisioningHardware.makeProvisioningHardwareDigest(hh, params)))
        val ent = ProvisioningMessages.BodyEntropy(
            ByteArray(32) { 1 }, ByteArray(20) { 2 }, ByteArray(20) { 3 }, ByteArray(12) { 4 })
        val body = ProvisioningMessages.makeBody(
            ByteArray(32) { 5 }, ByteArray(20) { 6 }, ent, 1234567890123L, 1700000000L)
        assertEquals("1f5c2363c039be957f962f63d39b3635516df2c333ea449b34281a90c0e41b03",
            Crypto.bytesToHex(Crypto.sha256(body)))
        val enc = ProvisioningMessages.encryptResponseBody(
            body, ByteArray(16) { it.toByte() }, ByteArray(16) { (it + 16).toByte() })
        assertEquals("d76baf6dd0db0d08c633eef9eba384cdb0138ee9e606c4cbbc4f599f4c12a726",
            Crypto.bytesToHex(Crypto.sha256(enc)))
        assertEquals("853458a5dd3e15e2d2652c494dc1a00a11f485b21b96d61fb4a64cac01edb136",
            Crypto.bytesToHex(ProvisioningMessages.payloadDigest(enc, ByteArray(16) { 7 }, ByteArray(24) { 8 })))
        val cpim = ProvisioningMessages.assembleCpim(ByteArray(16), ByteArray(192), ByteArray(60))
        assertEquals("0000000500000000000000000000000000000000000000a0000000000000",
            Crypto.bytesToHex(cpim.copyOf(30)))
    }

    @Test
    fun provisioningSessionVectors() {
        val entropy = ProvisioningMessages.BodyEntropy(
            ByteArray(32) { 1 }, ByteArray(20) { 2 }, ByteArray(20) { 3 }, ByteArray(12) { 4 })
        val selectorRandom = ByteArray(80) { i -> ((i % 7).takeIf { it != 0 } ?: 1).toByte() }
        val hardwareHash = ByteArray(20) { it.toByte() }
        val nonce = ByteArray(16) { (it + 16).toByte() }
        val trust = ByteArray(16) { (it + 32).toByte() }
        val chal = java.util.Base64.getDecoder().decode("AAAABAAAAPAs5T/PySoa9ighF0+t+9BuigZj7zmsNfXceM3dD9a/R8uJAjSwEVo1vZqbIiw7wsblvRkXUmO91IR5YZng0ig25Li6b3YnIZ0pFM6YiLEF0jfjhWrt82XSgF3U1LxcDhaA5pxj+RjtRyw4ArAy9CmZYfmg5pkEctQiGfjvtbOx5p1ZouuuMIIYKGdQQOSyQzjhrcs91BdKOLkPYuqGXzqBs28qOWbvj1wWCFWRktaxEZyXvphWHOoKjiqaz1xd2xSCirVRc15MQvwtMwbG6Q4KRLy4Zn+RYcUAWTsRERE7UETBkgq8Q4dM7X9mw31chpc3C/WiwdTXTcsYffi2/fJ8AAAANAAAAARJUltkbXZ/iJGao6y1vsfQ2eLr9P0GDxghKjM8RU5XYGlye4SNlp+osbrDzNXe5/DtkoHY")
        val sess = ProvisioningSession.StoreProvisioningSession(
            chal, selectorRandom, hardwareHash, entropy, nonce, 1700000000)
        assertEquals(260, sess.request().size)
        assertEquals("0df3afc172a4170d42ecf8f1cced9da0246530662239eb1ea63480831d0f7b7e", Crypto.bytesToHex(Crypto.sha256(sess.request())))
        val ptm = java.util.Base64.getDecoder().decode("AAAABDAxMjM0NTY3ODk6Ozw9Pj8AAAFAFpmccfbDz5sld0uoIIzpunufuncgWhnKT17+0OUkLziop6vJl/smNZpjSdDLbWHuEZX4wOXAHJUmczMmjJq6VCpi/2UWYv64wVTh5jKr65JSAcIZmTBAF964u26W0bYGy9W6i4NdicDPZD/6lJS+jcfMlXaQUHyPWgdgHrWQyMWrES2QndnR9ofbPCKIwwUdpwD6jKIp7WopaRQMMSDe6Mdm0AzxVkOWDhBK0XLFgplVADvYyVShUCifrat1fNs2nefv9pIq+1mVJXGS9enPMmCZUCB3HFQxVBlYT/JRHqeC7S2mj07agyOgbUwlWXn7JCipGoEPGIuF1JnbLkoj9jsytQ6iL+ct5kSwhkR+C9nOlMwDrheQ/DZJwTubmHg2krKJBKFPKIFwVIiOX3/RnCvFttXt7llcZuqe7SyHJfHtkoHYXKNImuj07Fzs+BIq/dQsdfbRLDoAAAAAAAAA")
        val body = sess.finish(ptm, trust)
        assertEquals(AdiState.PROFILE_STORE, body.profile)
        assertEquals("a18bb8b9701ff8f8a377cc3d0ffd4941354f3f24b50db98f438fac086e678a67", Crypto.bytesToHex(Crypto.sha256(body.secondary)))
        assertEquals(272, body.secondary.size)
        val gsaChal = java.util.Base64.getDecoder().decode("AAAABAAAAPAs5T/PySoa9ighF0+t+9BuigZj7zmsNfXceM3dD9a/R8uJAjSwEVo1vZqbIiw7wsblvRkXUmO91IR5YZng0ig25Li6b3YnIZ0pFM6YiLEF0jfjhWrt82XSgF3U1LxcDhaA5pxj+RjtRyw4ArAy9CmZYfmg5pkEctQiGfjvtbOx5p1ZouuuMIIYKGdQQOSyQzjhrcs91BdKOLkPYuqGXzqBs28qOWbvj1wWCFWRktaxEZyXvphWHOoKjiqaz1xd2xSCirVRc15MQvwtMwbG6Q4KRLy4Zn+RYcUAWTsRERE7UETBkgq8Q4dM7X9mw31chpc3C/WiwdTXTcsYffi2/fJ8AAAANAAAAARJUltkbXZ/iJGao6y1vsfQ2eLr9P0GDxghKjM8RU5XYGlye4SNlp+osbrDzNXe5/DtkoHYvsVhFdXKXnkridubFlHPy3xvl2kAAAA=")
        val gsess = ProvisioningSession.GrandSlamProvisioningSession(
            gsaChal, selectorRandom, hardwareHash, entropy, nonce, 1700000000,
            platform = ProvisioningSession.PLATFORM_ANDROID)
        assertEquals(276, gsess.request().size)
        assertEquals("261ce4a508b846149c0505878798f33ce454005b18a3a1b2f3d7cb14910242f8", Crypto.bytesToHex(Crypto.sha256(gsess.request())))
        val ptm2 = java.util.Base64.getDecoder().decode("AAAABDAxMjM0NTY3ODk6Ozw9Pj8AAAGwkIuC9Sm72fhY8wUSzTDga55iqh8+VyajQmun5h0MDELrj/aQpA3jgKsFle5s+xxnM7vnEUkExkyJ4jCCy9lGvhZFsT7x3ROdX5bI03j0ruc3nytQd7e0y9uGAdm4LH+Cngy6oK0aMg+J+vZfdAptF5lqMBdDRRFeEvbV7zcswRDFTkhxMn4IXnfoldh/KA7eQssa4AO2Ms+s1f/5/xlmc0XwtlcFcblyBX7xih+Zxm5u4jtRs61iM540zxgMhNiF3Mv3g6FKoygd0wWE0/yB67w612b6FWrFqpMGR4a8K2AkdZoS9x4MW9qUbyFLfoed2zWLBar+tK0eL2TlrEiWiTDW7I+v4NGqCZgFs8WYhQRdcLA1Cps1sz4YTSFFxfH43PCdg8ad1NyoKpefV49AJyytyX9AlwPu+crwNElYX5jj2bFjtG2T6KIp25ioBF2C3nyqzwQXmzys2L7JAptTV1mImF1F8cSz9Rpug3/cMTG5MY9ugsAahv81QSolG0/gIFha4hEAtG89jEL15pNJbgRwfYFXnyIZjl/zaZ2OwSvYIF53cqmZPtJQwFJ+IJoa7ZKB2AQtSF0oV2N0NeUoMmMtVaTGNc2oAAAAAAAAAA==")
        val body2 = gsess.finish(ptm2, trust)
        assertEquals(AdiState.PROFILE_GRANDSLAM, body2.profile)
        assertEquals(384, body2.secondary.size)
        assertEquals("003af7d8d1d75a158278557948e5c6a21d03e7050f247980bc23eae2299682cb", Crypto.bytesToHex(Crypto.sha256(body2.secondary)))
    }

    @Test
    fun fileKeyAndAdiStoreVectors() {
        val hh = ByteArray(20) { it.toByte() }
        val prefix = "ABC-test-prefix".toByteArray(Charsets.UTF_8)
        assertEquals("244e64a95a26667d7da2fdf351031f27",
            Crypto.bytesToHex(FileKey.deriveFileKeyDigest(hh, prefix)))
        assertEquals("0ec811df1bb3da6e37a9501c67355c85",
            Crypto.bytesToHex(FileKey.deriveFileKeyDigest(hh, prefix, bindingWord = 0x12345678u)))
        val sec = ByteArray(272) { ((it * 7 + 1) and 0xFF).toByte() }
        assertEquals("71c4647d06fd7bcd2ecd238a95a6824a",
            Crypto.bytesToHex(AdiStore.decodeStoreDeviceKey(sec)))
        assertEquals("2bea1c1b0a399a24016bf0a015ccaaa5",
            Crypto.bytesToHex(AdiStore.decodeStoreSecondary(sec).copyOf(16)))
    }

    @Test
    fun macWindowsVectors() {
        val pat400 = ByteArray(400) { ((it * 31 + 7) and 0xFF).toByte() }
        assertEquals("c3ffca58138e34d09f315a83223c1e3fd1de82be822dd28dc219eaf126ec2721", Crypto.bytesToHex(AdiMac.macHash(ByteArray(0))))
        assertEquals("9113c400cb5e58824dd7793dabc6d341c10489b9c4b71d85c3ff8d706b9b0c34",
            Crypto.bytesToHex(AdiMac.macHash("hello hiro".toByteArray())))
        assertEquals("7fc31ad7d61c02e986591ca551ab10e4",
            Crypto.bytesToHex(AdiMac.generateMacOtp(ByteArray(32) { it.toByte() }, 123456u, ByteArray(16) { it.toByte() })))
        val pat208 = ByteArray(208) { ((it * 31 + 7) and 0xFF).toByte() }
        assertEquals("97bd8e4357ce0413acda6b765566eb695288311b7b7751c06d8195d3177351e8",
            Crypto.bytesToHex(AdiWindows.windowsGsaHash("hello hiro".toByteArray())))
        assertEquals("60e1b2fa829e00501dd1b9ddbf92c098",
            Crypto.bytesToHex(AdiWindows.generateWindowsOtp(ByteArray(32) { it.toByte() }, 123456u, ByteArray(16) { it.toByte() })))
        assertEquals("E7AEBF57.7F60412F.0312D442.C70A1FA6.148C090B.F5BAB404.CAEC2948",
            AdiWindows.windowsMachineGuid(ByteArray(20) { it.toByte() }))
    }

    @Test
    fun sbsyncVectors() {
        val pads = listOf(12, 8, 12, 12, 12, 8, 4, 12, 16, 16, 9, 8, 16, 4)
            .map { ByteArray(it) { 0xEE.toByte() } }
        val pkt = Sbsync.generateSbsync(
            dsid = 123456789L, syncType = 302,
            in60 = ByteArray(60) { it.toByte() },
            machineId18 = ByteArray(18) { it.toByte() },
            context = ByteArray(12) { it.toByte() },
            tlv8 = ByteArray(48) { 7 },
            tlv10 = ByteArray(103) { 9 },
            timestamp = 1700000000L,
            nonce4 = "abcd".toByteArray(),
            tlvPads = pads,
        )
        assertEquals(708, pkt.size)
        assertEquals("743c8c313be50a3b1b0cddfe14e9c907ed4ef079d1dd38153fab50365829e8aa",
            Crypto.bytesToHex(java.security.MessageDigest.getInstance("SHA-256").digest(pkt)))
        val dec = Sbsync.decryptSbsync(pkt, 123456789L, ByteArray(18) { it.toByte() })
        assertTrue(dec.macOk)
        assertEquals("0000012e", Crypto.bytesToHex(dec.tlvs[0].value))
        assertEquals("00000000075bcd15", Crypto.bytesToHex(dec.tlvs[1].value))
        assertEquals(14, dec.tlvs.size)
        assertTrue(dec.tlvs.all { it.tagOk && it.plenOk })
    }

    @Test
    fun mp4DecryptVectors() {
        val init = java.util.Base64.getDecoder().decode("AAAAFGZ0eXBpc29tAAAAAGlzb20AAACYbW9vdgAAAJB0cmFrAAAAiG1kaWEAAACAbWluZgAAAHhzdGJsAAAAcHN0c2QAAAAAAAAAAQAAAGBlbmNhAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAADxzaW5mAAAADGZybWFtcDRhAAAAKHNjaGkAAAAgdGVuYwEAAAAAAAEQAAECAwQFBgcICQoLDA0ODw==")
        val segment = java.util.Base64.getDecoder().decode("AAAAbm1vb2YAAABmdHJhZgAAABh0ZmhkAAAAAQAAAAEAAAAAAAAAdgAAABh0cnVuAAACAQAAAAEAAAB2AAAAQAAAAC5zZW5jAAAAAgAAAAEAAQIDBAUGBwgJCgsMDQ4PAAIACAAAACAACAAAABAAAABIbWRhdAABAgMEBQYHnCNDqJKUMhivPLymvNTErIHRXvtgLTpA0UgCAvTPucEoKSorLC0uLyPrDfMibVTHI5A7DrMmV/I=")
        val key = ByteArray(16) { (16 + it).toByte() }
        val tencs = Mp4.parseTencEntries(init)
        assertEquals(1, tencs.size)
        assertTrue(tencs.getValue(1).isProtected)
        assertEquals(16, tencs.getValue(1).ivSize)
        val stripped = Mp4.stripProtection(init)
        assertTrue(String(stripped, Charsets.ISO_8859_1).contains("mp4a"))
        assertTrue(!String(stripped, Charsets.ISO_8859_1).contains("sinf"))
        assertTrue(Mp4.parseTencEntries(stripped).isEmpty())
        val plain = Mp4.decryptSegment(segment, key, tencs)
        val mdatStart = plain.size - 64
        assertTrue(plain.copyOfRange(mdatStart, plain.size).contentEquals(ByteArray(64) { it.toByte() }))
        val master = M3u8.parseMaster(
            "#EXTM3U\n" +
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio-alac-stereo-96000-24\",NAME=\"alac96\",URI=\"alac96.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=2000000,CODECS=\"alac\",AUDIO=\"audio-alac-stereo-96000-24\"\n" +
            "alac96.m3u8\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=900000,CODECS=\"ec-3\",AUDIO=\"audio-atmos-256\"\n" +
            "atmos.m3u8\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=256000,CODECS=\"mp4a.40.2\",AUDIO=\"audio-stereo-256\"\n" +
            "aac.m3u8\n")
        assertEquals("alac96.m3u8", master.byQuality("alac")!!.uri)
        assertEquals("atmos.m3u8", master.byQuality("atmos")!!.uri)
        assertEquals("aac.m3u8", master.byQuality("aac")!!.uri)
        assertEquals("alac96.m3u8", master.byQuality("auto")!!.uri)
        val media = M3u8.parseMedia(
            "#EXTM3U\n" +
            "#EXT-X-MAP:URI=\"init.mp4\",BYTERANGE=\"100@0\"\n" +
            "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://testkey\",KEYFORMAT=\"com.apple.streamingkeydelivery\"\n" +
            "#EXT-X-BYTERANGE:1000@100\n" +
            "seg1.m4s\nseg2.m4s\n")
        assertEquals("init.mp4", media.mapUri)
        assertEquals("skd://testkey", media.parts[0].key!!.uri)
        assertTrue(media.parts[0].ranged)
        assertEquals(100, media.parts[0].offset)
        assertEquals(1000, media.parts[0].length)
    }
}
