import ast, pathlib

SRC = pathlib.Path('docs/ode/python-reference/hiro/auth/provisioning_adjust.py')
DEST = pathlib.Path('android/app/src/main/java/com/applemusicktv/hiro/ProvisioningAdjustGenerated.kt')
tree = ast.parse(SRC.read_text())
fns = {n.name: n for n in tree.body if isinstance(n, ast.FunctionDef)}

BYTE_ARRAYS = {"parameters", "output"}

def emit(node):
    if isinstance(node, ast.Constant):
        return str(int(node.value))
    if isinstance(node, ast.Name):
        return node.id
    if isinstance(node, ast.Subscript):
        arr = node.value.id
        idx = emit(node.slice)
        if arr in BYTE_ARRAYS:
            return f"({arr}[{idx}].toInt() and 0xFF)"
        return f"{arr}[{idx}]"
    if isinstance(node, ast.BinOp):
        op = {ast.Add: "+", ast.Sub: "-", ast.Mult: "*", ast.BitAnd: "and", ast.BitOr: "or",
              ast.BitXor: "xor", ast.LShift: "shl", ast.RShift: "shr", ast.FloorDiv: "/"}[type(node.op)]
        if op in ("shl", "shr"):
            return f"({emit(node.left)} {op} {emit_int(node.right)})"
        return f"({emit(node.left)} {op} {emit(node.right)})"
    if isinstance(node, ast.UnaryOp):
        if isinstance(node.op, ast.USub):
            return f"(-{emit(node.operand)})"
        if isinstance(node.op, ast.Invert):
            return f"({emit(node.operand)}.inv())"
        raise AssertionError(f"unary {ast.dump(node)}")
    if isinstance(node, ast.Call):
        name = node.func.id
        if name == "_byte":
            return f"(({emit(node.args[0])}) and 0xFF)"
        if name == "_word":
            return emit(node.args[0])
        if name == "_cube":
            return f"cube({emit(node.args[0])})"
        if name == "_xor_shifts":
            return f"xorShifts({emit(node.args[0])}, {emit(node.args[1])}, {emit(node.args[2])})"
        if name == "_rotl":
            return f"rotl8({emit(node.args[0])}, {emit(node.args[1])})"
        raise AssertionError(f"call {name}")
    if isinstance(node, ast.List):
        return "intArrayOf(" + ", ".join(emit(e) for e in node.elts) + ")"
    raise AssertionError(f"node {ast.dump(node)[:120]}")

def emit_int(node):
    if isinstance(node, ast.Constant):
        return str(int(node.value))
    if isinstance(node, ast.Name):
        return node.id
    return f"({emit(node)})"

def core_stmts(fn):
    body = fn.body
    fors = [i for i, s in enumerate(body) if isinstance(s, ast.For)]
    start = fors[0] + 1
    end = fors[1]
    return body[start:end]

def emit_fn(pyname, ktname, base_table):
    fn = fns[pyname]
    stmts = core_stmts(fn)
    lines = []
    lines.append(f"    internal fun {ktname}(initialIn: IntArray, parameters: ByteArray): AdjustCoreResult {{")
    lines.append("        val state = initialIn.copyOf()")
    lines.append("        val initial = initialIn")
    lines.append(f"        val working = {base_table}.copyOf()")
    lines.append("        val local = IntArray(64)")
    lines.append("        val fixed = IntArray(64)")
    lines.append("        for (index in 0 until 64) {")
    if pyname == "adjust_hardware_seed":
        lines.append("            local[index] = ((parameters[64 + index].toInt() and 0xFF) xor 0x78) and 0xFF")
        lines.append("            fixed[index] = ((parameters[index].toInt() and 0xFF) + 0xE9) and 0xFF")
    else:
        lines.append("            local[index] = ((parameters[64 + index].toInt() and 0xFF) xor 0x7D) and 0xFF")
        lines.append("            fixed[index] = ((parameters[index].toInt() and 0xFF) + 0xBA) and 0xFF")
    lines.append("        }")
    declared = set()
    for stmt in stmts:
        assert isinstance(stmt, ast.Assign), (pyname, ast.dump(stmt)[:200])
        target = stmt.targets[0]
        if isinstance(target, ast.Name) and target.id in ("result_state", "result_tables", "result_input"):
            continue
        rhs = emit(stmt.value)
        if isinstance(target, ast.Subscript):
            arr = target.value.id
            idx = emit(target.slice)
            if arr in BYTE_ARRAYS:
                lines.append(f"        {arr}[{idx}] = ({rhs}).toByte()")
            else:
                lines.append(f"        {arr}[{idx}] = ({rhs}) and 0xFF")
        elif isinstance(target, ast.Name):
            nm = target.id
            if nm == "adjustments":
                lines.append(f"        val adjustments = {rhs}")
            elif nm in declared:
                lines.append(f"        {nm} = {rhs}")
            else:
                declared.add(nm)
                lines.append(f"        var {nm}: Int = {rhs}")
        else:
            raise AssertionError("target type")
    lines.append("        return AdjustCoreResult(state, working, local, fixed, adjustments)")
    lines.append("    }")
    return lines

header = """package com.applemusicktv.hiro

// Generated from hiro/auth/provisioning_adjust.py by docs/ode/gen_adjust.py - do not edit by hand.
internal object ProvisioningAdjustGenerated {
    internal data class AdjustCoreResult(
        val state: IntArray, val working: IntArray, val local: IntArray,
        val fixed: IntArray, val adjustments: IntArray,
    )

    private fun cube(value: Int): Int {
        val v = value and 0xFF
        return (v * v * v) and 0xFF
    }

    private fun xorShifts(value: Int, left: Int, right: Int): Int =
        ((value shl left) xor (value shr right)) and 0xFF

    private fun rotl8(value: Int, count: Int): Int {
        val v = value and 0xFF
        val c = count and 7
        return ((v shl c) or (v shr (8 - c))) and 0xFF
    }

"""
body = []
body += emit_fn("adjust_hardware_seed", "adjustHardwareSeedCore", "AdiTables.PROV_WORKING_BASE_SEED")
body.append("")
body += emit_fn("adjust_hardware_mixer", "adjustHardwareMixerCore", "AdiTables.PROV_WORKING_BASE_MIXER")
DEST.write_text(header + "\n".join(body) + "\n}\n")
print("wrote", DEST, DEST.stat().st_size)
