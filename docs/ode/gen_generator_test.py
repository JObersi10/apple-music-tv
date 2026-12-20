import sys, base64, re, pathlib, hashlib
sys.path.insert(0, 'docs/ode/python-reference')
from kotone.generator import generate, SpcRequest, apply_tllv_options, build_spc_v3_video
from kotone.options import SpcTllvOptions
from kotone.container import parse_spc, parse_spc_v3_container

tf = pathlib.Path('android/app/src/test/java/com/applemusicktv/hiro/KotlinPortVectorsTest.kt').read_text()
cert = base64.b64decode(re.search(r'decode\("([A-Za-z0-9+/=]{200,})"\)', tf).group(1))

res = generate(SpcRequest(cert_der=cert, key_uri="skd://itunes.apple.com/test", adam_id=12345, seed=42, now=1700000000))
s = res.summary
print("tllv_sha", hashlib.sha256(res.tllv).hexdigest())
for k in ["total_len","payload_len","tllv_total_blocks","tllv_semantic_blocks","movie_id","data_iv","cert_hash"]:
    print(k, s[k])
import random
spck = random.Random(42 ^ 0x5350434B).randbytes(16)
print("spck", spck.hex())
chk = parse_spc(res.data, expected_cert_der=cert, spck=spck)
print("parse_valid", chk["valid"], "plain_eq", chk["plaintext_tllv"] == res.tllv)

opts = SpcTllvOptions.windows_v3_video()
aligned_data, aligned_plain = apply_tllv_options(res.data, cert_der=cert, spck=spck, options=opts, seed=42)
print("aligned_sha", hashlib.sha256(aligned_plain).hexdigest(), "aligned_len", len(aligned_plain))
v3, _ = apply_tllv_options(res.data, cert_der=cert, spck=spck, options=opts, seed=42, container_version=3)
pv3 = parse_spc_v3_container(v3, expected_cert_der=cert, master_key=spck)
print("v3_valid", pv3["valid"], "v3_plain_eq", pv3["plaintext_tllv"] == aligned_plain)

video = build_spc_v3_video(cert_der=cert, key_uri="skd://itunes.apple.com/test", adam_id=12345, seed=7, now=1700000000)
print("video_summary", {k: video.summary[k] for k in ["total_len","payload_len","spc_version","container_len"] if k in video.summary})
print("video_tllv_sha", hashlib.sha256(video.tllv).hexdigest())
pv = parse_spc_v3_container(video.data, expected_cert_der=cert, master_key=random.Random(7 ^ 0x5350434B).randbytes(16))
print("video_valid", pv["valid"], "video_plain_eq", pv["plaintext_tllv"] == video.tllv)
