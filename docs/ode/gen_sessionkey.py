"""Generate hiro/SessionKey.kt from kotone/session_key.py constants (no hand transcription)."""
import ast, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
src = (ROOT / "docs/ode/python-reference/kotone/session_key.py").read_text()
tree = ast.parse(src)
consts = {}
for n in tree.body:
    if isinstance(n, ast.Assign) and isinstance(n.value, ast.Call) and getattr(n.value.func, "attr", "") == "fromhex":
        for t in n.targets:
            if isinstance(t, ast.Name):
                consts[t.id] = n.value.args[0].value
    if isinstance(n, ast.AnnAssign) and isinstance(n.value, ast.Tuple):
        if isinstance(n.target, ast.Name) and n.target.id == "STAGE3_SBOX":
            consts["STAGE3_SBOX"] = [e.value for e in n.value.elts]
    if isinstance(n, ast.Assign) and isinstance(n.value, ast.Tuple):
        for t in n.targets:
            if isinstance(t, ast.Name) and t.id == "STAGE3_SBOX":
                consts["STAGE3_SBOX"] = [e.value for e in n.value.elts]
sbox = consts["STAGE3_SBOX"]
assert len(sbox) == 256
sbox_kt = ", ".join(f"0x{v:02X}" for v in sbox)

code = '''package com.applemusicktv.hiro

/**
 * D-function (DASk = D(R2)) and SessionKeyR1 builder — port of kotone/session_key.py.
 * H16 = SHA1(R2 || TAIL27)[:16]; S3 = Stage3(R2||TAIL27); Y = AES128-ECB(K3, H16); DASk = Y ^ S3.
 * SessionKeyR1 = IV || AES128-CBC(DASk, IV, SK||HU||R1||Integrity).
 */
object SessionKey {

    private val tail27: ByteArray = Crypto.hexToBytes("__TAIL27__")
    private val stage3Init: ByteArray = Crypto.hexToBytes("__INIT__")
    private val k3: ByteArray = Crypto.hexToBytes("__K3__")

    private val stage3Sbox = intArrayOf(__SBOX__)

    fun stage1(r2: ByteArray): ByteArray {
        require(r2.size == 21) { "R2 must be 21 bytes, got ${r2.size}" }
        return Crypto.sha1(r2 + tail27).copyOf(16)
    }

    fun stage3(r2: ByteArray): ByteArray {
        require(r2.size == 21) { "R2 must be 21 bytes, got ${r2.size}" }
        val buf48 = r2 + tail27
        var st = IntArray(16) { stage3Init[it].toInt() and 0xFF }
        for (i in 0 until 47) {
            val c = buf48[i].toInt() and 0xFF
            st = IntArray(16) { stage3Sbox[st[it] xor c] }
        }
        val last = buf48[47].toInt() and 0xFF
        return ByteArray(16) { (st[it] xor last).toByte() }
    }

    fun stage5Aes3(h16: ByteArray): ByteArray {
        require(h16.size == 16) { "H16 must be 16 bytes, got ${h16.size}" }
        return Crypto.ecbEncrypt(k3, h16)
    }

    fun dfunc(r2: ByteArray): ByteArray {
        val y = stage5Aes3(stage1(r2))
        val s3 = stage3(r2)
        return ByteArray(16) { (y[it].toInt() xor (s3[it].toInt() and 0xFF)).toByte() }
    }

    fun deriveHuFromConfig(configHex: String? = null, serialBytes: ByteArray? = null): ByteArray {
        if (serialBytes != null) return Crypto.sha1(serialBytes)
        if (configHex != null) {
            var cleaned = configHex.trim().lowercase()
            if (cleaned.startsWith("0x")) cleaned = cleaned.substring(2)
            return Crypto.sha1(cleaned.uppercase().toByteArray(Charsets.US_ASCII))
        }
        return Crypto.sha1("0123456789ABCDEF".toByteArray(Charsets.US_ASCII))
    }

    data class BuiltSessionKeyR1(val sessionKeyR1: ByteArray, val integrity: ByteArray)

    fun buildSessionKeyR1(
        r2: ByteArray,
        sk: ByteArray? = null,
        hu: ByteArray? = null,
        r1: ByteArray? = null,
        iv: ByteArray? = null,
        integrity: ByteArray? = null,
        rng: Tllv.Rng? = null,
    ): BuiltSessionKeyR1 {
        require(r2.size == 21) { "R2 must be 21 bytes, got ${r2.size}" }
        fun rand(n: Int) = rng?.randbytes(n) ?: java.security.SecureRandom().run { ByteArray(n).also { nextBytes(it) } }
        val skB = sk ?: rand(16); require(skB.size == 16) { "SK must be 16 bytes, got ${skB.size}" }
        val huB = hu ?: rand(20); require(huB.size == 20) { "HU must be 20 bytes, got ${huB.size}" }
        val r1B = r1 ?: rand(44); require(r1B.size == 44) { "R1 must be 44 bytes, got ${r1B.size}" }
        val ivB = iv ?: rand(16); require(ivB.size == 16) { "IV must be 16 bytes, got ${ivB.size}" }
        val intB = integrity ?: rand(16); require(intB.size == 16) { "Integrity must be 16 bytes, got ${intB.size}" }
        val ct96 = Crypto.cbcEncrypt(dfunc(r2), ivB, skB + huB + r1B + intB)
        return BuiltSessionKeyR1(ivB + ct96, intB)
    }

    data class VerifyResult(
        val valid: Boolean, val dask: ByteArray, val sk: ByteArray,
        val hu: ByteArray, val r1: ByteArray, val integrityDecrypted: ByteArray,
    )

    fun verifySessionKeyR1(r2: ByteArray, sessionKeyR1: ByteArray, integrity: ByteArray): VerifyResult {
        require(sessionKeyR1.size == 112) { "SessionKeyR1 must be 112 bytes, got ${sessionKeyR1.size}" }
        require(integrity.size == 16) { "Integrity must be 16 bytes, got ${integrity.size}" }
        val dask = dfunc(r2)
        val pt96 = Crypto.cbcDecrypt(dask, sessionKeyR1.copyOfRange(0, 16), sessionKeyR1.copyOfRange(16, 112))
        return VerifyResult(
            valid = pt96.copyOfRange(80, 96).contentEquals(integrity),
            dask = dask,
            sk = pt96.copyOfRange(0, 16),
            hu = pt96.copyOfRange(16, 36),
            r1 = pt96.copyOfRange(36, 80),
            integrityDecrypted = pt96.copyOfRange(80, 96),
        )
    }
}
'''
code = (code.replace("__TAIL27__", consts["TAIL27"])
            .replace("__INIT__", consts["STAGE3_INIT"])
            .replace("__K3__", consts["K3"])
            .replace("__SBOX__", sbox_kt))
out = ROOT / "android/app/src/main/java/com/applemusicktv/hiro/SessionKey.kt"
out.write_text(code)
print("wrote", out)
