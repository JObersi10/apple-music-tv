import ast, pathlib
src = pathlib.Path('docs/ode/python-reference/hiro/errors.py').read_text()
vals = {}
for n in ast.parse(src).body:
    if isinstance(n, ast.AnnAssign) and isinstance(n.target, ast.Name):
        try: vals[n.target.id] = ast.literal_eval(n.value)
        except Exception: pass
hints = vals.get('SERVICE_ERROR_HINTS', {})
out = ["package com.applemusicktv.hiro\n\n// Generated from hiro/errors.py SERVICE_ERROR_HINTS.\ninternal object ErrorHints {\n"]
out.append("    internal val SERVICE_ERROR_HINTS = mapOf(\n" + ",\n".join(
    f'        "{k}" to ("{v[0]}" to "{v[1]}")' for k, v in hints.items()) + "\n    )\n")
out.append("    fun serviceErrorHint(vararg codes: Any?): String {\n")
out.append("        for (raw in codes) {\n")
out.append("            if (raw == null || raw is Boolean) continue\n")
out.append("            val key = raw.toString().trim()\n")
out.append("            SERVICE_ERROR_HINTS[key]?.let { (summary, guidance) -> return \"[$key] $summary. Next: $guidance\" }\n")
out.append("        }\n        return \"\"\n    }\n}\n")
p = pathlib.Path('android/app/src/main/java/com/applemusicktv/hiro/ErrorHints.kt')
p.write_text("".join(out))
print("hints", len(hints))
