import json, re, subprocess, tempfile, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
STATE = ROOT / "server" / "auth-state.json"
HERE = Path(__file__).resolve().parent
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15"
TRACKS = [("Hotel California", "635770202"), ("Time", "1065973706")]
FLAVORS = ["28:ctrp256", "30:cbcp256", "37:ibhp256"]

def http(method, url, body=None, headers=None, binary=False):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("User-Agent", UA)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    if data:
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=30) as r:
        out = r.read()
    return out if binary else out.decode("utf-8", "ignore")

def scrape_bearer():
    html = http("GET", "https://music.apple.com/")
    m = re.search(r'crossorigin src="(/assets/index.+?\.js)"', html)
    js = http("GET", "https://music.apple.com" + m.group(1))
    return re.search(r"(eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*)", js).group(1)

def scheme(uri):
    if not uri:
        return None
    if uri.startswith("data:"):
        return "data:"
    if uri.startswith("skd:"):
        return "skd:"
    if uri.startswith("http"):
        return "https:"
    return uri.split(":")[0] + ":"

def main():
    state = json.loads(STATE.read_text())
    headers = {
        "Authorization": "Bearer " + scrape_bearer(),
        "Music-User-Token": state.get("mut", ""),
        "Origin": "https://music.apple.com",
    }
    results = []
    for title, adam in TRACKS:
        resp = json.loads(http("POST",
            "https://play.itunes.apple.com/WebObjects/MZPlay.woa/wa/webPlayback",
            {"salableAdamId": adam, "language": "en-US"}, headers))
        song = resp["songList"][0]
        track_out = {"title": title, "adamId": adam, "flavors": {}}
        for flavor in FLAVORS:
            asset = next((a for a in song.get("assets", [])
                          if a.get("flavor") == flavor), None)
            info = {"present": asset is not None}
            if asset and asset.get("URL"):
                media_text = http("GET", asset["URL"])
                km = re.search(r'#EXT-X-KEY:METHOD=([^,]+)(?:,URI="([^"]*)")?', media_text)
                info["key_method"] = km.group(1) if km else None
                info["key_uri_scheme"] = scheme(km.group(2) if km else None)
                info["target_duration"] = (re.search(r"#EXT-X-TARGETDURATION:(\d+)", media_text).group(1)
                                           if re.search(r"#EXT-X-TARGETDURATION:(\d+)", media_text) else None)
                info["segment_count"] = media_text.count("#EXTINF")
                seg = re.search(r"(?m)^(\S+)$", media_text.split("#EXTINF")[-1]) if "#EXTINF" in media_text else None
                seg_uri = None
                for ln in media_text.splitlines():
                    ln = ln.strip()
                    if ln and not ln.startswith("#") and (".m4" in ln or ".ts" in ln or ".aac" in ln):
                        seg_uri = ln
                        break
                if seg_uri:
                    full = seg_uri if seg_uri.startswith("http") else \
                        asset["URL"].rsplit("/", 1)[0] + "/" + seg_uri
                    info["segment_ext"] = full.split("?")[0][-8:]
                    raw = http("GET", full, headers=headers, binary=True)
                    info["segment_bytes"] = len(raw)
                    info["segment_magic_hex"] = raw[:16].hex()
                    tmp = Path(tempfile.gettempdir()) / "am_probe_seg.bin"
                    tmp.write_bytes(raw)
                    try:
                        p = subprocess.run(["ffprobe", "-hide_banner", "-i", str(tmp)],
                                           capture_output=True, text=True, timeout=20)
                        tail = (p.stderr or "")[-400:].replace("\n", " ")
                        info["ffprobe_tail"] = tail
                    except Exception as e:
                        info["ffprobe_error"] = str(e)[:160]
                    finally:
                        tmp.unlink(missing_ok=True)
            track_out["flavors"][flavor] = info
            print(title, flavor, info.get("key_method"),
                  info.get("key_uri_scheme"), info.get("segment_bytes"))
        results.append(track_out)
    out = HERE / "segment-results.json"
    out.write_text(json.dumps(results, indent=2))
    print("wrote", out)
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
