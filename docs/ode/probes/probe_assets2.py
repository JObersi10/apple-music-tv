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

def key_method(text):
    km = re.search(r'#EXT-X-KEY:METHOD=([^,]+)(?:,URI="([^"]*)")?', text)
    if not km:
        return {"method": None, "scheme": None}
    uri = km.group(2) or ""
    scheme = "data:" if uri.startswith("data:") else uri.split(":")[0] + ":"
    return {"method": km.group(1), "scheme": scheme}

def variants_of(url, headers):
    text = http("GET", url, headers)
    lines = [ln.strip() for ln in text.splitlines()]
    out = []
    for i, ln in enumerate(lines):
        if ln.startswith("#EXT-X-STREAM-INF") and i + 1 < len(lines):
            uri = lines[i + 1]
            full = uri if uri.startswith("http") else url.rsplit("/", 1)[0] + "/" + uri
            bw = re.search(r"BANDWIDTH=(\d+)", ln)
            codecs = re.search(r'CODECS="([^"]+)"', ln)
            item = {
                "bandwidth": int(bw.group(1)) if bw else None,
                "codecs": codecs.group(1) if codecs else None,
            }
            try:
                item["media_key"] = key_method(http("GET", full, headers))
            except Exception as e:
                item["media_error"] = str(e)[:160]
            out.append(item)
    return out, text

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
        rec = {"title": title, "adamId": adam}
        try:
            data = json.loads(http(
                "GET",
                "https://amp-api.music.apple.com/v1/play/assets?" + q,
                headers))
            assets = data["results"]["assets"]
            rec["asset_count"] = len(assets)
            rec["asset_keys"] = sorted(assets[0].keys()) if assets else []
            if assets and assets[0].get("url"):
                vs, text = variants_of(assets[0]["url"], headers)
                rec["manifest_is_master"] = "#EXT-X-STREAM-INF" in text
                rec["variants"] = vs
                if not vs:
                    rec["single_media_key"] = key_method(text)
        except Exception as e:
            rec["error"] = str(e)[:300]
        results.append(rec)
        print(title, rec.get("asset_count"),
              [v.get("codecs") for v in rec.get("variants", [])],
              rec.get("single_media_key"), rec.get("error", ""))
    out = HERE / "assets2-results.json"
    out.write_text(json.dumps(results, indent=2))
    print("wrote", out)
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
