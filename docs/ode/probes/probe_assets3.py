import json, re, urllib.request, urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
HERE = Path(__file__).resolve().parent
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15"
TRACKS = [("Hotel California", "635770202"), ("Time", "1065973706")]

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

def main():
    state = json.loads((ROOT / "server" / "auth-state.json").read_text())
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
        data = json.loads(http(
            "GET",
            "https://amp-api.music.apple.com/v1/play/assets?" + q,
            headers))
        asset_url = data["results"]["assets"][0]["url"]
        master = http("GET", asset_url, headers)
        rec = {"title": title, "adamId": adam}
        rec["media_lines"] = [ln for ln in master.splitlines()
                              if ln.startswith("#EXT-X-MEDIA")
                              or ln.startswith("#EXT-X-STREAM-INF")]
        results.append(rec)
        print(title, "media:", sum(1 for ln in rec["media_lines"]
              if ln.startswith("#EXT-X-MEDIA")), "streams:",
              sum(1 for ln in rec["media_lines"]
                  if ln.startswith("#EXT-X-STREAM-INF")))
    out = HERE / "assets3-results.json"
    out.write_text(json.dumps(results, indent=2))
    print("wrote", out)
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
