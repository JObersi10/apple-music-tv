import base64, struct, pathlib, sys
sys.path.insert(0, 'docs/ode/python-reference')
from hiro.crypto import cbc_encrypt

def box(t, payload):
    return struct.pack('>I', 8 + len(payload)) + t + payload

KEY = bytes(range(16, 32))
IV = bytes(range(16))
plain = bytes(range(64))
# subsamples (8,32),(8,16): encrypted stream = plain[8:40] + plain[48:64]
enc_stream = cbc_encrypt(KEY, IV, plain[8:40] + plain[48:64])
sample = plain[:8] + enc_stream[:32] + plain[40:48] + enc_stream[32:48]

tenc_payload = bytes([1, 0, 0, 0, 0, 0, 1, 16]) + bytes(range(16))
tenc = box(b'tenc', tenc_payload)
frma = box(b'frma', b'mp4a')
schi = box(b'schi', tenc)
sinf = box(b'sinf', frma + schi)
entry = box(b'enca', bytes(28) + sinf)
stsd = box(b'stsd', struct.pack('>II', 0, 1) + entry)
stbl = box(b'stbl', stsd)
minf = box(b'minf', stbl)
mdia = box(b'mdia', minf)
trak = box(b'trak', mdia)
moov = box(b'moov', trak)
ftyp = box(b'ftyp', b'isom' + struct.pack('>I', 0) + b'isom')
init = ftyp + moov

tfhd = box(b'tfhd', struct.pack('>II', 0x000001, 1) + struct.pack('>Q', 118))
trun = box(b'trun', struct.pack('>IIIi', 0x000201, 1, 118, 64))
senc_payload = struct.pack('>II', 0x000002, 1) + IV + struct.pack('>H', 2) + struct.pack('>HI', 8, 32) + struct.pack('>HI', 8, 16)
senc = box(b'senc', senc_payload)
traf = box(b'traf', tfhd + trun + senc)
moof = box(b'moof', traf)
assert len(moof) == 110, len(moof)
mdat = box(b'mdat', sample)
segment = moof + mdat

MASTER = """#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio-alac-stereo-96000-24",NAME="alac96",URI="alac96.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=2000000,CODECS="alac",AUDIO="audio-alac-stereo-96000-24"
alac96.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=900000,CODECS="ec-3",AUDIO="audio-atmos-256"
atmos.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=256000,CODECS="mp4a.40.2",AUDIO="audio-stereo-256"
aac.m3u8
"""
MEDIA = """#EXTM3U
#EXT-X-MAP:URI="init.mp4",BYTERANGE="100@0"
#EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://testkey",KEYFORMAT="com.apple.streamingkeydelivery"
#EXT-X-BYTERANGE:1000@100
seg1.m4s
seg2.m4s
"""

test_path = pathlib.Path('android/app/src/test/java/com/applemusicktv/hiro/KotlinPortVectorsTest.kt')
s = test_path.read_text()
assert 'mp4DecryptVectors' not in s
snippet = """
    @Test
    fun mp4DecryptVectors() {
        val init = java.util.Base64.getDecoder().decode("__INIT__")
        val segment = java.util.Base64.getDecoder().decode("__SEG__")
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
            "#EXTM3U\\n" +
            "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\\"audio-alac-stereo-96000-24\\",NAME=\\"alac96\\",URI=\\"alac96.m3u8\\"\\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=2000000,CODECS=\\"alac\\",AUDIO=\\"audio-alac-stereo-96000-24\\"\\n" +
            "alac96.m3u8\\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=900000,CODECS=\\"ec-3\\",AUDIO=\\"audio-atmos-256\\"\\n" +
            "atmos.m3u8\\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=256000,CODECS=\\"mp4a.40.2\\",AUDIO=\\"audio-stereo-256\\"\\n" +
            "aac.m3u8\\n")
        assertEquals("alac96.m3u8", master.byQuality("alac")!!.uri)
        assertEquals("atmos.m3u8", master.byQuality("atmos")!!.uri)
        assertEquals("aac.m3u8", master.byQuality("aac")!!.uri)
        assertEquals("alac96.m3u8", master.byQuality("auto")!!.uri)
        val media = M3u8.parseMedia(
            "#EXTM3U\\n" +
            "#EXT-X-MAP:URI=\\"init.mp4\\",BYTERANGE=\\"100@0\\"\\n" +
            "#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\\"skd://testkey\\",KEYFORMAT=\\"com.apple.streamingkeydelivery\\"\\n" +
            "#EXT-X-BYTERANGE:1000@100\\n" +
            "seg1.m4s\\nseg2.m4s\\n")
        assertEquals("init.mp4", media.mapUri)
        assertEquals("skd://testkey", media.parts[0].key!!.uri)
        assertTrue(media.parts[0].ranged)
        assertEquals(100, media.parts[0].offset)
        assertEquals(1000, media.parts[0].length)
    }
"""
snippet = snippet.replace("__INIT__", base64.b64encode(init).decode())
snippet = snippet.replace("__SEG__", base64.b64encode(segment).decode())
test_path.write_text(s.rstrip()[:-1].rstrip() + "\n" + snippet + "}\n")
print("appended mp4 test, init", len(init), "seg", len(segment))
