import urllib.request, re

BASE = "https://raw.githubusercontent.com/SyngUp/Hiro/main/hiro/"
FILES = ["subplayback.py", "spc.py", "ckc.py", "crypto.py", "media_pipeline.py", "tokens.py", "session.py"]
URLRE = re.compile(r"https?://[A-Za-z0-9._~:/?#\[\]@!$&'()*+,;=%-]+")
DEFRE = re.compile(r"^(?:class|def|async def) ([A-Za-z0-9_]+)")
for name in FILES:
    try:
        raw = urllib.request.urlopen(BASE + name, timeout=30).read().decode("utf-8", "ignore")
    except Exception as e:
        print(name, "FETCH FAIL", e)
        continue
    print("===", name, "lines:", raw.count("\n"))
    defs = [m.group(1) for line in raw.splitlines() for m in [DEFRE.match(line)] if m]
    print(" defs:", ", ".join(defs[:25]))
    urls = sorted(set(u.rstrip(")\"',") for u in URLRE.findall(raw)))
    for u in urls[:12]:
        print(" url:", u[:110])
