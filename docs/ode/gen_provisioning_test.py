import sys, hashlib, pathlib, base64
sys.path.insert(0, 'docs/ode/python-reference')
from hiro.auth.provisioning_session import *
from hiro.auth.provisioning import *
from hiro.auth.provisioning_messages import BodyEntropy
from hiro.auth.backend import expand_aes128_key
from hiro.auth.adi_core import aes_block_encrypt as abe

def apply_linear(basis, value):
    r = 0
    for bit in range(8):
        if (value >> bit) & 1: r ^= basis[bit]
    return r & 0xFF

start = parse_start_parameters()
end = parse_end_parameters()
IDB = bytes([1,2,4,8,16,32,64,128])
eqs = []
for c, codec in enumerate(start.response_key.input_matrix_codecs):
    for bit in range(8):
        for outbit in range(8):
            mask = 0
            for col in codec.columns:
                if (col.row_mask >> bit) & 1:
                    for varbit in range(8):
                        if (apply_linear(col.column_map, 1 << varbit) >> outbit) & 1:
                            mask |= 1 << (col.source_byte * 8 + varbit)
            rhs = ((IDB[bit] ^ codec.basis_offset[bit]) >> outbit) & 1
            eqs.append([mask, rhs])
rows = eqs[:]
pivots = []
r = 0
col_of_row = []
for col in range(512):
    piv = None
    for i in range(r, len(rows)):
        if (rows[i][0] >> col) & 1:
            piv = i; break
    if piv is None: continue
    rows[r], rows[piv] = rows[piv], rows[r]
    for i in range(len(rows)):
        if i != r and ((rows[i][0] >> col) & 1):
            rows[i][0] ^= rows[r][0]; rows[i][1] ^= rows[r][1]
    pivots.append(col); col_of_row.append(col); r += 1
    if r >= len(rows): break
free = [c for c in range(512) if c not in set(pivots)]
sol = [0]*512
for i, col in enumerate(col_of_row):
    v = rows[i][1]
    m = rows[i][0]
    for f in free:
        if (m >> f) & 1: v ^= sol[f]
    sol[col] = v
E = bytes(sum(sol[b*8+t] << t for t in range(8)) for b in range(64))
mats = decode_response_input_matrices(E, start.response_key)
assert all(m == IDB for m in mats), [m.hex() for m in mats]
print("matrices solved ok, free vars:", len(free))
KEY = bytes(range(16))
sched = expand_aes128_key(KEY)
material = bytearray(240)
inv = []
for row in range(4):
    inv.append((invert_provisioning_byte_map(start.response_key.encoded_key_maps[row]),
                invert_provisioning_byte_map(start.response_key.decoded_key_maps[row])))
for pos in range(176):
    row = pos % 4
    final = sched[pos//16][pos % 16]
    decoded_needed = apply_linear(inv[row][1], final)
    encoded_out = decoded_needed
    material[pos] = apply_linear(inv[row][0], encoded_out ^ start.response_key.round_key_masks[pos])
material[176:240] = E
material = bytes(material)
assert decode_response_key(material, start.response_key) == KEY
print("material ok")

def cbc_encrypt(data, key, iv):
    out = bytearray(); prev = iv
    for off in range(0, len(data), 16):
        block = bytes(a ^ b for a, b in zip(data[off:off+16], prev))
        prev = abe(key, block); out += prev
    return bytes(out)

enc_material = cbc_encrypt(material, start.spim.key, start.spim.iv)
enc_param = abe(start.digest_key, bytes(range(16, 32)))
echoed = bytearray((i*9+1) & 0xff for i in range(60))
echoed[0:4] = (52).to_bytes(4, 'big'); echoed[4:8] = (4).to_bytes(4, 'big')
echoed[56:60] = (0xED9281D8).to_bytes(4, 'big')
challenge_store = (4).to_bytes(4,'big') + (240).to_bytes(4,'big') + enc_material + enc_param + bytes(echoed)
entropy = BodyEntropy(session_random=bytes([1]*32), first_nonce=bytes([2]*20),
                      second_nonce=bytes([3]*20), padding=bytes([4]*12))
selector_random = bytes(((i % 7) or 1) for i in range(80))
hardware_hash = bytes(range(20))
nonce = bytes(range(16, 32))
sess = StoreProvisioningSession(challenge_store, selector_random, hardware_hash, entropy, nonce, 1700000000)
print("store_request_sha", hashlib.sha256(sess.request()).hexdigest(), len(sess.request()))
trust = bytes(range(32, 48))
payload = bytearray(320)
payload[0:4] = (272).to_bytes(4, 'big')
payload[4:276] = bytes((i*5+2) & 0xff for i in range(272))
payload[276:280] = (32).to_bytes(4, 'big')
payload[280:312] = sess.start_body[40:72]
key = derive_end_payload_key(enc_material, trust, EndParameters(end.spim, end.response_key, end.key_derivation_key))
iv = bytes(range(48, 64))
ptm = bytearray(375)
ptm[0:4] = (4).to_bytes(4, 'big')
ptm[4:20] = iv
ptm[20:24] = (320).to_bytes(4, 'big')
ptm[24:344] = cbc_encrypt(bytes(payload), key, iv)
ptm[344:348] = (0xED9281D8).to_bytes(4, 'big')
ptm[348:368] = transform_end_digest(hashlib.sha1(bytes(ptm[4:348])).digest(), end.authentication_key)
body = sess.finish(bytes(ptm), trust)
print("store_finish ok secondary_sha", hashlib.sha256(body.secondary).hexdigest())
gsa_chal = bytearray(challenge_store)
gsa_tag = transform_end_digest(hashlib.sha1(bytes(gsa_chal[4:324])).digest(), end.authentication_key)
gsa_chal = bytes(gsa_chal) + gsa_tag + bytes(3)
print("gsa_chal len", len(gsa_chal), "verify", verify_challenge(gsa_chal, end.authentication_key))
gsess = GrandSlamProvisioningSession(gsa_chal, selector_random, hardware_hash, entropy, nonce, 1700000000, platform=PLATFORM_ANDROID)
print("gsa_request_sha", hashlib.sha256(gsess.request()).hexdigest(), len(gsess.request()))
payload2 = bytearray(432)
payload2[0:4] = (384).to_bytes(4, 'big')
payload2[4:388] = bytes((i*3+1) & 0xff for i in range(384))
payload2[388:392] = (32).to_bytes(4, 'big')
payload2[392:424] = gsess.start_body[40:72]
ptm2 = bytearray(487)
ptm2[0:4] = (4).to_bytes(4, 'big')
ptm2[4:20] = iv
ptm2[20:24] = (432).to_bytes(4, 'big')
ptm2[24:456] = cbc_encrypt(bytes(payload2), key, iv)
ptm2[456:460] = (0xED9281D8).to_bytes(4, 'big')
ptm2[460:480] = transform_end_digest(hashlib.sha1(bytes(ptm2[4:460])).digest(), end.authentication_key)
body2 = gsess.finish(bytes(ptm2), trust)
print("gsa_finish ok secondary_sha", hashlib.sha256(body2.secondary).hexdigest())
print("PTM_B64", base64.b64encode(bytes(ptm)).decode())
print("PTM2_B64", base64.b64encode(bytes(ptm2)).decode())
print("CHAL_B64", base64.b64encode(challenge_store).decode())
print("GSA_CHAL_B64", base64.b64encode(gsa_chal).decode())

snippet = '''
    @Test
    fun provisioningSessionVectors() {
        val entropy = ProvisioningMessages.BodyEntropy(
            ByteArray(32) { 1 }, ByteArray(20) { 2 }, ByteArray(20) { 3 }, ByteArray(12) { 4 })
        val selectorRandom = ByteArray(80) { i -> ((i % 7).takeIf { it != 0 } ?: 1).toByte() }
        val hardwareHash = ByteArray(20) { it.toByte() }
        val nonce = ByteArray(16) { (it + 16).toByte() }
        val trust = ByteArray(16) { (it + 32).toByte() }
        val chal = java.util.Base64.getDecoder().decode("__CHAL__")
        val sess = ProvisioningSession.StoreProvisioningSession(
            chal, selectorRandom, hardwareHash, entropy, nonce, 1700000000)
        assertEquals(260, sess.request().size)
        assertEquals("__STORE_SHA__", Crypto.bytesToHex(Crypto.sha256(sess.request())))
        val ptm = java.util.Base64.getDecoder().decode("__PTM__")
        val body = sess.finish(ptm, trust)
        assertEquals(AdiState.PROFILE_STORE, body.profile)
        assertEquals("__SEC_SHA__", Crypto.bytesToHex(Crypto.sha256(body.secondary)))
        assertEquals(272, body.secondary.size)
        val gsaChal = java.util.Base64.getDecoder().decode("__GSA_CHAL__")
        val gsess = ProvisioningSession.GrandSlamProvisioningSession(
            gsaChal, selectorRandom, hardwareHash, entropy, nonce, 1700000000,
            platform = ProvisioningSession.PLATFORM_ANDROID)
        assertEquals(276, gsess.request().size)
        assertEquals("__GSA_SHA__", Crypto.bytesToHex(Crypto.sha256(gsess.request())))
        val ptm2 = java.util.Base64.getDecoder().decode("__PTM2__")
        val body2 = gsess.finish(ptm2, trust)
        assertEquals(AdiState.PROFILE_GRANDSLAM, body2.profile)
        assertEquals(384, body2.secondary.size)
        assertEquals("__SEC2_SHA__", Crypto.bytesToHex(Crypto.sha256(body2.secondary)))
    }
'''
snippet = snippet.replace("__CHAL__", base64.b64encode(challenge_store).decode())
snippet = snippet.replace("__PTM__", base64.b64encode(bytes(ptm)).decode())
snippet = snippet.replace("__PTM2__", base64.b64encode(bytes(ptm2)).decode())
snippet = snippet.replace("__GSA_CHAL__", base64.b64encode(gsa_chal).decode())
snippet = snippet.replace("__STORE_SHA__", hashlib.sha256(sess.request()).hexdigest())
snippet = snippet.replace("__SEC_SHA__", hashlib.sha256(body.secondary).hexdigest())
snippet = snippet.replace("__GSA_SHA__", hashlib.sha256(gsess.request()).hexdigest())
snippet = snippet.replace("__SEC2_SHA__", hashlib.sha256(body2.secondary).hexdigest())
tf = pathlib.Path('android/app/src/test/java/com/applemusicktv/hiro/KotlinPortVectorsTest.kt').read_text().rstrip()
assert tf.endswith("}")
pathlib.Path('android/app/src/test/java/com/applemusicktv/hiro/KotlinPortVectorsTest.kt').write_text(
    tf[:tf.rfind("}")] + snippet + "}\n")
print("appended provisioning session test")
