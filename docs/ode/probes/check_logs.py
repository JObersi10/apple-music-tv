import re, collections

lines = open("/Volumes/DockerVM/tmp/server-main.log", errors="ignore").read().splitlines()
print("total lines:", len(lines))
routes = collections.Counter()
codes = collections.Counter()
bad = []
reqs = []
for ln in lines:
    m = re.match(r"<-- (\w+) (\S+)", ln)
    if m:
        path = m.group(2).split("?")[0]
        path = re.sub(r"/[0-9a-f-]{8,}", "/:id", path)
        routes[(m.group(1), path)] += 1
        reqs.append(path)
    m2 = re.search(r"--> (\w+) (\S+) (\d{3})", ln)
    if m2:
        codes[m2.group(3)] += 1
        if m2.group(3).startswith(("4", "5")):
            bad.append(ln.strip())
print("status codes:", dict(codes))
print("unique routes:", len(routes))
for (meth, path), n in routes.most_common(40):
    print(n, meth, path)
print("bad responses sample:")
for b in bad[:20]:
    print(" ", b[:200])
print("total bad:", len(bad))
