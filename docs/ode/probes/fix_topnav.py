import pathlib

p = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/android/app/src/main/java/com/applemusicktv/ui/components/TopNavBar.kt")
lines = p.read_text().splitlines(keepends=True)
start = next(i for i, l in enumerate(lines) if "if (onAccountClick != null)" in l)
start_indent = len(lines[start]) - len(lines[start].lstrip())
end = None
for i in range(start + 1, len(lines)):
    l = lines[i]
    if l.strip() == "}" and (len(l) - len(l.lstrip())) == start_indent:
        end = i
        break
assert end is not None, "block end not found"
block = lines[start:end + 1]
del lines[start:end + 1]
print("removed block lines", len(block), "at", start)
# forEach close: first line at/after start with indent 16 and lone }
ins = None
for i in range(start, len(lines)):
    l = lines[i]
    if l.strip() == "}" and (len(l) - len(l.lstrip())) == 16:
        ins = i
        break
assert ins is not None, "forEach close not found"
dedent = start_indent - 16
newblock = []
for l in block:
    if l.strip() == "":
        newblock.append(l)
    else:
        cut = min(dedent, len(l) - len(l.lstrip()))
        newblock.append(l[cut:])
for j, nl in enumerate(newblock):
    lines.insert(ins + 1 + j, nl)
p.write_text("".join(lines))
print("moved account button after tabs loop")
