import subprocess

def adb(*args):
    r = subprocess.run(["adb", "-s", "192.168.0.13:5555", *args],
                       capture_output=True, text=True, timeout=60)
    return r.stdout + r.stderr

out = adb("shell", "dumpsys", "audio")
lines = out.splitlines()
print("=== dolby/atmos/eac3/passthrough lines ===")
for i, l in enumerate(lines):
    low = l.lower()
    if any(k in low for k in ["dolby", "atmos", "eac3", "ac-3", "passthrough", "earc"]):
        print(l.strip()[:240])
print("=== audiotrack blocks (format/channelmask) ===")
for i, l in enumerate(lines):
    if "AudioTrack" in l and ("format" in l.lower() or "channel" in l.lower() or "mState" in l):
        print(l.strip()[:240])
print("=== output devices ===")
for l in lines:
    if "output device" in l.lower() or "device type" in l.lower():
        print(l.strip()[:240])
