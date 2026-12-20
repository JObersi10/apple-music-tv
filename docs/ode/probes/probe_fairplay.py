import json, re, urllib.request, urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
HERE = Path(__file__).resolve().parent
UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15"
ADAM = "635770202"

def http(method, url, headers=None, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("User-Agent", UA)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    if data:
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.status, dict(r.headers), r.read().decode("utf-8", "ignore")

def scrape_bearer():
    _, _, html = http("GET", "https://music.apple.com/")
    m = re.search(r'crossorigin src="(/assets/index.+?\.js)"', html)
    _, _, js = http("GET", "https://music.apple.com" + m.group(1))
    return re.search(r"(eyJ[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]+\.[A-Za-z0-9\-_]*)", js).group(1)

def sanitize(s):
    return re.sub(r"[A-Za-z0-9_\-]{24,}", "<id>", s)

def host_of(u):
    return re.sub(r"^https?://([^/]+)/.*", r"\1", u or "")

def main():
    state = json.loads((ROOT / "server" / "auth-state.json").read_text())
    headers = {
        "Authorization": "Bearer " + scrape_bearer(),
        "Music-User-Token": state.get("mut", ""),
        "Origin": "https://music.apple.com",
    }
    out = {"adamId": ADAM}
    resp = json.loads(http(
        "POST",
        "https://play.itunes.apple.com/WebObjects/MZPlay.woa/wa/webPlayback",
        headers,
        {"salableAdamId": ADAM, "language": "en-US"})[2])
    song = resp["songList"][0]
    asset = next(a for a in song["assets"] if a.get("flavor") == "30:cbcp256")
    _, _, media = http("GET", asset["URL"], headers)
    keep = []
    for ln in media.splitlines():
        if ln.startswith(("#EXT-X-KEY", "#EXT-X-SESSION-KEY", "#EXT-X-MAP",
                          "#EXT-X-STREAM-INF", "#EXT-X-TARGETDURATION")):
            keep.append(sanitize(ln))
    out["cbcp_playlist_key_lines"] = keep
    out["cbcp_segment_count"] = media.count("#EXTINF")
    q = urllib.parse.urlencode({
        "id": ADAM, "kind": "song", "includeLicenseUrls": "false",
        "hlsEncryption": "CBC", "hlsProfile": "enhancedHls",
    })
    data = json.loads(http(
        "GET",
        "https://amp-api.music.apple.com/v1/play/assets?" + q,
        headers)[2])
    a0 = data["results"]["assets"][0]
    out["assets_key_hosts"] = {
        "keyServerUrl_host": host_of(a0.get("keyServerUrl", "")),
        "widevineKeyCertificateUrl_host": host_of(a0.get("widevineKeyCertificateUrl", "")),
        "fairPlayKeyCertificateUrl": a0.get("fairPlayKeyCertificateUrl"),
    }
    status, hdrs, _ = http("HEAD", a0["fairPlayKeyCertificateUrl"])
    out["skdtool_head"] = {
        "status": status,
        "content_length": hdrs.get("Content-Length"),
        "content_type": hdrs.get("Content-Type"),
        "etag_present": "ETag" in hdrs or "etag" in hdrs,
    }
    path = HERE / "fairplay-results.json"
    path.write_text(json.dumps(out, indent=2))
    print(json.dumps(out, indent=2))
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
