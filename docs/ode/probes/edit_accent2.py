import pathlib, re

ROOT = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/android/app/src/main/java/com/applemusicktv")
ACCENT = "com.applemusicktv.data.AccentStore.currentColor()"

def sub_file(p, fn):
    s = p.read_text()
    s2, n = fn(s)
    p.write_text(s2)
    print(p.name, "replacements:", n)

# DevMenuScreen: all remaining plain accent-red spots (stepper values,
# field cursor, focus tint, section bar)
p = ROOT / "ui/screens/DevMenuScreen.kt"
sub_file(p, lambda s: (s.replace("Color(0xFFFA233B)", ACCENT), s.count("Color(0xFFFA233B)")))

# ProfileSwitcherDialog: text-field cursor
p = ROOT / "ui/components/ProfileSwitcherDialog.kt"
sub_file(p, lambda s: (s.replace("Color(0xFFFA233B)", ACCENT), s.count("Color(0xFFFA233B)")))

# NowPlayingScreen: all accent reds incl alpha tints -> accent color
p = ROOT / "ui/screens/NowPlayingScreen.kt"
def np_sub(s):
    def repl(m):
        aa = int(m.group(1), 16)
        if aa == 255:
            return ACCENT
        return f"{ACCENT}.copy(alpha={aa / 255:.2f}f)"
    return re.subn(r"Color\(0x([0-9A-Fa-f]{2})FA233B\)", repl, s)
sub_file(p, np_sub)
print("DONE accent2 (no build)")
