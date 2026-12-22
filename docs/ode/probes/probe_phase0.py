import json, re, sys, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
STATE = ROOT / "server" / "auth-state.json"
OUT = Path(__file__).resolve().parent / "results.json"
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15"

TEST_TRACKS = [
    ("Time", "Pink Floyd", "1065973706"),
    ("Dreams", "Fleetwood Mac", "202272624"),
    ("Hotel California", "Eagles", "635770202"),
    ("So What", "Miles Davis", "268443097"),
    ("Blinding Lights", "The Weeknd", "1488408568"),
]

def http(method, url, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("User-Agent", UA)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    if data:
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.read().decode("utf-8", "ignore")

def scrape_bearer():
    html = http("GET", "https://music.apple.com/")
    m = re.search(r'crossorigin src="(/assets/index.+?\.js)"', html)
    js = http("GET", "https://music.apple.com" + m.group(1))
    return re.search(r"(eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*)", js).group(1)

def main():
    state = json.loads(STATE.read_text())
    mut = state.get("mut", "")
    bearer = state.get("bearerToken", "")
    if not mut:
        print("FATAL: no MUT in auth-state.json", file=sys.stderr); return 2
    try:
        bearer = scrape_bearer()
        print("bearer: fresh scrape ok")
    except Exception as e:
        print("bearer scrape failed, using stored:", e)
    headers = {
        "Authorization": "Bearer " + bearer,
        "Music-User-Token": mut,
        "Origin": "https://music.apple.com",
    }
    results = []
    for title, artist, adam in TEST_TRACKS:
        entry = {"title": title, "artist": artist, "adamId": adam}
        try:
            cat = json.loads(http("GET",
                f"https://amp-api-edge.music.apple.com/v1/catalog/us/songs/{adam}",
                headers=headers))
            attrs = cat["data"][0].get("attributes", {})
            keep = {}
            for k in sorted(attrs):
                if re.search(r"lossless|atmos|audio|dolby|codec|bitrate|trait",
                             k, re.I):
                    keep[k] = attrs[k]
            entry["catalog_audio_attrs"] = keep
        except Exception as e:
            entry["catalog_error"] = str(e)[:200]
        try:
            resp = json.loads(http("POST",
                "https://play.itunes.apple.com/WebObjects/MZPlay.woa/wa/webPlayback",
                {"salableAdamId": adam, "language": "en-US"}, headers))
            song = resp["songList"][0]
            entry["songId"] = song.get("songId")
            assets = []
            for a in song.get("assets", []):
                assets.append({
                    "flavor": a.get("flavor"),
                    "metadata": a.get("metadata"),
                    "url_host": re.sub(r"^https?://([^/]+)/.*", r"\1", a.get("URL", "")),
                })
            entry["assets"] = assets
            asset = next((a for a in song.get("assets", [])
                          if a.get("flavor") == "28:ctrp256"), None)
            if asset is None:
                asset = next((a for a in song.get("assets", [])
                              if a.get("URL")), None)
            if asset and asset.get("URL"):
                master = http("GET", asset["URL"])
                variants = []
                lines = [ln.strip() for ln in master.splitlines()]
                for i, ln in enumerate(lines):
                    if ln.startswith("#EXT-X-STREAM-INF") and i + 1 < len(lines):
                        uri = lines[i + 1]
                        v = {"inf": ln}
                        full = uri if uri.startswith("http") else \
                            asset["URL"].rsplit("/", 1)[0] + "/" + uri
                        try:
                            media = http("GET", full)
                            km = re.search(r'#EXT-X-KEY:METHOD=([^,]+)(?:,URI="([^"]*)")?', media)
                            v["media_key"] = {
                                "method": km.group(1) if km else None,
                                "uri_scheme": (km.group(2)[:30] if km and km.group(2) else None),
                            }
                            seg = re.search(r"(?m)^(\S+\.(?:aac|m4a|mp4|ts)\S*)$", media)
                            v["segment_ext"] = (seg.group(1).split("?")[0][-12:]
                                                 if seg else None)
                        except Exception as e:
                            v["media_error"] = str(e)[:160]
                        variants.append(v)
                entry["master_variants"] = variants
                if not variants:
                    entry["media_playlist_head"] = master.splitlines()[:2]
        except Exception as e:
            entry["playback_error"] = str(e)[:300]
        results.append(entry)
        print(f"{title}: assets={[a.get('flavor') for a in entry.get('assets', [])]}")
    OUT.write_text(json.dumps(results, indent=2))
    print("wrote", OUT)
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
