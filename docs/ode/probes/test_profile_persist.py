import json, subprocess, time, urllib.request, urllib.error

BASE = "http://127.0.0.1:3000"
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
        return e.code, {}

local_mut = json.load(open(SRV + "/auth-state.json"))["mut"]
env = dict(__import__("os").environ, LOSSLESS_PLAYBACK="1")
proc = subprocess.Popen(["bun", "run", "src/index.ts"], cwd=SRV, env=env,
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
try:
    for _ in range(30):
        try:
            if req("GET", "/health")[0] == 200:
                break
        except Exception:
            pass
        time.sleep(1)
    _s, lst = req("GET", "/api/profiles")
    dev = next(p for p in lst["profiles"] if p["type"] == "device")
    mutp = next(p for p in lst["profiles"] if p["type"] == "mut")
    print("initial active:", lst["activeId"][:8], "device:", dev["id"][:8], "mut:", mutp["id"][:8])
    print("activate device:", req("POST", f"/api/profiles/{dev['id']}/activate")[0])
    print("sync MUT (TV startup):", req("POST", "/auth/token", {"mut": local_mut})[0])
    _s, after = req("GET", "/api/profiles")
    print("active after sync (want device):", after["activeId"][:8], "PASS" if after["activeId"] == dev["id"] else "FAIL")
    print("activate mut:", req("POST", f"/api/profiles/{mutp['id']}/activate")[0])
    print("sync MUT again:", req("POST", "/auth/token", {"mut": local_mut})[0])
    _s, after2 = req("GET", "/api/profiles")
    print("active after mut switch+sync (want mut):", after2["activeId"][:8],
          "PASS" if after2["activeId"] == mutp["id"] else "FAIL")
    req("POST", f"/api/profiles/{dev['id']}/activate")
    print("restored active to device profile")
finally:
    proc.terminate()
    try:
        proc.wait(timeout=10)
    except Exception:
        proc.kill()
print("test server stopped")
