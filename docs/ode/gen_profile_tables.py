import ast, pathlib
src = pathlib.Path('docs/ode/python-reference/hiro/auth/profile.py').read_text()
tree = ast.parse(src)
vals = {}
for n in tree.body:
    if isinstance(n, ast.AnnAssign) and isinstance(n.target, ast.Name):
        vals[n.target.id] = ast.literal_eval(n.value)
cc = vals['STOREFRONT_COUNTRY_CODES']
rg = vals['STOREFRONT_REGION']
out = ["package com.applemusicktv.hiro\n\n// Generated from hiro/auth/profile.py storefront tables.\ninternal object ProfileTables {\n"]
out.append("    internal val COUNTRY_CODES = mapOf(\n" + ",\n".join(f'        "{k}" to "{v}"' for k, v in cc.items()) + "\n    )\n")
out.append("    internal val REGIONS = mapOf(\n" + ",\n".join(f'        "{k}" to ("{v[0]}" to "{v[1]}")' for k, v in rg.items()) + "\n    )\n")
out.append("}\n")
p = pathlib.Path('android/app/src/main/java/com/applemusicktv/hiro/ProfileTables.kt')
p.write_text("".join(out))
print("wrote", len(cc), len(rg))
