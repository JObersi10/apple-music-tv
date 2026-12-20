import hashlib, json, re, urllib.request, urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
HERE = Path(__file__).resolve().parent
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15"
ADAM = "635770202"
WRAPPER = "http://127.0.0.1:8080"

def http(method, url, headers=None, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("User-Agent", UA)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    if data:
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.status, r.read()

def scrape_bearer():
    _, htmlb = http("GET", "https://music.apple.com/")
    html = htmlb.decode("utf-8", "ignore")
    m = re.search(r'crossorigin src="(/assets/index.+?\.js)"', html)
    _, jsb = http("GET", "https://music.apple.com" + m.group(1))
    js = jsb.decode("utf-8", "ignore")
    return re.search(r"(eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*)", js).group(1)

def sanitize_url(u):
    p = urllib.parse.urlparse(u)
    return {"host": p.netloc, "path_prefix": p.path[:60]}

def walk_strings(obj, prefix="", depth=0):
    if depth > 4:
        return
    if isinstance(obj, dict):
        for k, v in obj.items():
            yield from walk_strings(v, prefix + "/" + str(k), depth + 1)
    elif isinstance(obj, list):
        for i, v in enumerate(obj[:4]):
            yield from walk_strings(v, prefix + f"[{i}]", depth + 1)
    elif isinstance(obj, str) and obj.startswith("http"):
        yield prefix, sanitize_url(obj)

def main():
    state = json.loads((ROOT / "server" / "auth-state.json").read_text())
    headers = {
        "Authorization": "Bearer " + scrape_bearer(),
        "Music-User-Token": state.get("mut", ""),
        "Origin": "https://music.apple.com",
    }
    out = {"adamId": ADAM}
    _, sess = http("GET", WRAPPER + "/session")
    out["session_before"] = json.loads(sess)
    _, respb = http("POST",
        "https://play.itunes.apple.com/WebObjects/MZPlay.woa/wa/webPlayback",
        headers, {"salableAdamId": ADAM, "language": "en-US"})
    song = json.loads(respb)["songList"][0]
    asset = next(a for a in song["assets"] if a.get("flavor") == "30:cbcp256")
    _, mediab = http("GET", asset["URL"], headers)
    media = mediab.decode("utf-8", "ignore")
    km = re.search(r'#EXT-X-KEY:METHOD=([^,]+),URI="([^"]+)"', media)
    skd_uri = km.group(2) if km else None
    out["cbcp_key_method"] = km.group(1) if km else None
    try:
        qs = urllib.parse.urlencode({"adam_id": ADAM})
        status, pb = http("GET", WRAPPER + "/playback?" + qs)
        out["playback_status"] = status
        pdata = json.loads(pb)
        out["playback_top_keys"] = sorted(pdata.keys()) if isinstance(pdata, dict) else type(pdata).__name__
        out["playback_urls"] = {k: v for k, v in walk_strings(pdata)}
        out["playback_bytes"] = len(pb)
    except Exception as e:
        out["playback_error"] = str(e)[:300]
    try:
        qs = urllib.parse.urlencode({"adamId": ADAM, "uri": skd_uri or ""})
        status, kb = http("GET", WRAPPER + "/key?" + qs)
        out["key_status"] = status
        out["key_bytes"] = len(kb)
        out["key_body_sha256_prefix"] = hashlib.sha256(kb).hexdigest()[:12]
        kdata = json.loads(kb)
        summary = {}
        if isinstance(kdata, dict):
            for k, v in kdata.items():
                if isinstance(v, str):
                    summary[k] = f"<str len {len(v)}>"
                elif isinstance(v, (dict, list)):
                    summary[k] = f"<{type(v).__name__} len {len(v)}>"
                else:
                    summary[k] = v
        out["key_fields"] = summary
    except Exception as e:
        out["key_error"] = str(e)[:300]
    _, sess2 = http("GET", WRAPPER + "/session")
    out["session_after"] = json.loads(sess2)
    path = HERE / "f2-results.json"
    path.write_text(json.dumps(out, indent=2))
    print(json.dumps(out, indent=2))
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
