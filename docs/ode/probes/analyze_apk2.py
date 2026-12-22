import zipfile, io, re

APKM = "/Users/jobersi10/Downloads/com.apple.android.music_3.6.0-beta-1109_2arch_2dpi_d17c9d486201413b9aa9a1d62bc7b1d3_apkmirror.com.apkm"
z = zipfile.ZipFile(APKM)
base = zipfile.ZipFile(io.BytesIO(z.read("base.apk")))
man = base.read("AndroidManifest.xml")
u = man.decode("utf-16-le", "ignore")
for kw in ["dolby", "atmos", "spatial"]:
    for m in re.finditer(kw, u, re.I):
        s = max(0, m.start() - 60)
        e = min(len(u), m.end() + 60)
        ctx = "".join(c if 32 <= ord(c) < 127 else "." for c in u[s:e])
        print(kw, "@", m.start(), ctx)
split = zipfile.ZipFile(io.BytesIO(z.read("split_config.arm64_v8a.apk")))
libs = [n for n in split.namelist() if n.endswith(".so")]
print("arm64 split .so count:", len(libs))
for n in libs:
    if "dolby" in n.lower() or "atmos" in n.lower():
        print("DOLBY LIB:", n)
