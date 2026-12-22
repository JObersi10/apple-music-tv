import zipfile, io, struct

APKM = "/Users/jobersi10/Downloads/com.apple.android.music_3.6.0-beta-1109_2arch_2dpi_d17c9d486201413b9aa9a1d62bc7b1d3_apkmirror.com.apkm"

z = zipfile.ZipFile(APKM)
base = zipfile.ZipFile(io.BytesIO(z.read("base.apk")))
names = base.namelist()
print("base.apk entries:", len(names))
print("--- assets ---")
for n in names:
    if n.startswith("assets/"):
        print(base.getinfo(n).file_size, n)
print("--- dex/classes ---")
for n in names:
    if n.endswith(".dex") or n.startswith("lib/"):
        print(base.getinfo(n).file_size, n)
man = base.read("AndroidManifest.xml")
text = "".join(chr(b) if 32 <= b < 127 else " " for b in man)
print("--- manifest ascii hints ---")
for kw in ["dolby", "atmos", "audio", "spatial", "ec3", "eac3"]:
    print(kw, text.lower().count(kw))
utf16 = man.decode("utf-16-le", "ignore")
for kw in ["dolby", "atmos", "spatial"]:
    print("utf16", kw, utf16.lower().count(kw))
