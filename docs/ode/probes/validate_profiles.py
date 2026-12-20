import json, os, subprocess, time, urllib.request, urllib.error

BASE = "http://127.0.0.1:3101"
SRV = "/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/server"

def req(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    r = urllib.request.Request(BASE + path, data=data, method=method)
    if data:
        r.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(r, timeout=20) as resp:
            return resp.status, json.loads(resp.read().decode() or "{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode() or "{}")
        except Exception:
            return e.code, {}

env = dict(os.environ, LOSSLESS_PLAYBACK="1", PORT="3101")
proc = subprocess.Popen(
    ["bun", "run", "src/index.ts"], cwd=SRV, env=env,
    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
)
try:
    for _ in range(30):
        try:
            s, _b = req("GET", "/health")
            if s == 200:
                break
        except Exception:
            pass
        time.sleep(1)
    print("profiles:", req("GET", "/api/profiles"))
    print("bad-login-start:", req("POST", "/api/profiles/device/login", {}))
    print("bogus-job:", req("GET", "/api/profiles/device/login/nope"))
    print("short-mut:", req("POST", "/api/profiles/mut", {"mut": "short"}))
    _s, lst = req("GET", "/api/profiles")
    for p in lst.get("profiles", []):
        if p.get("type") == "device":
            print("delete-test-device:", p.get("id"), req("DELETE", f"/api/profiles/{p['id']}"))
    print("profiles-after:", req("GET", "/api/profiles"))
finally:
    proc.terminate()
    try:
        proc.wait(timeout=10)
    except Exception:
        proc.kill()
print("server stopped")
