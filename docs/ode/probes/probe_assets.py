import json, re, urllib.request, urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
STATE = ROOT / "server" / "auth-state.json"
HERE = Path(__file__).resolve().parent
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15"
TRACKS = [("Hotel California", "635770202"), ("Time", "1065973706"),
          ("Blinding Lights", "1488408568")]

def http(method, url, headers=None):
    req = urllib.request.Request(url, method=method)
    req.add_header("User-Agent", UA)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.read().decode("utf-8", "ignore")

def scrape_bearer():
    html = http("GET", "https://music.apple.com/")
    m = re.search(r'crossorigin src="(/assets/index.+?\.js)"', html)
    js = http("GET", "https://music.apple.com" + m.group(1))
    return re.search(r"(eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*)", js).group(1)

def summarize_asset(a):
    out = {}
    for k in ("flavor", "type", "format"):
        if a.get(k) is not None:
            out[k] = a[k]
    md = a.get("metadata") or {}
    for k in ("bitRate", "sampleRate", "fileExtension", "kind"):
        if md.get(k) is not None:
            out[k] = md[k]
    for k in ("hlsManifestUrl", "monophonicLibraryPlistUrl"):
        if a.get(k):
            out[k + "_host"] = re.sub(r"^https?://([^/]+)/.*", r"\1", a[k])
    return out

def main():
    state = json.loads(STATE.read_text())
    headers = {
        "Authorization": "Bearer " + scrape_bearer(),
        "Music-User-Token": state.get("mut", ""),
        "Origin": "https://music.apple.com",
    }
    results = []
    for title, adam in TRACKS:
        q = urllib.parse.urlencode({
            "id": adam, "kind": "song",
            "includeLicenseUrls": "false",
            "hlsEncryption": "CBC",
            "hlsProfile": "enhancedHls",
        })
        url = "https://amp-api.music.apple.com/v1/play/assets?" + q
        track = {"title": title, "adamId": adam}
        try:
            data = json.loads(http("GET", url, headers))
            assets = data.get("assets") or data.get("data") or []
            if isinstance(assets, dict):
                assets = assets.get("assets", [])
            track["assets"] = [summarize_asset(a) for a in assets
                               if isinstance(a, dict)]
            track["top_keys"] = sorted(data.keys()) if isinstance(data, dict) else []
        except Exception as e:
            track["error"] = str(e)[:300]
        results.append(track)
        print(title, [a.get("flavor") for a in track.get("assets", [])],
              track.get("error", ""))
    out = HERE / "assets-results.json"
    out.write_text(json.dumps(results, indent=2))
    print("wrote", out)
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
