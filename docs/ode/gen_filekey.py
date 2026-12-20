import ast, pathlib

SRC = pathlib.Path('docs/ode/python-reference/hiro/auth/file_key.py')
DEST = pathlib.Path('android/app/src/main/java/com/applemusicktv/hiro/FileKeyGenerated.kt')
tree = ast.parse(SRC.read_text())
fns = {n.name: n for n in tree.body if isinstance(n, ast.FunctionDef)}
fn = fns['mutate_file_key_state']

def emit(node):
    if isinstance(node, ast.Constant):
        return str(int(node.value))
    if isinstance(node, ast.Name):
        if node.id == "FILE_KEY_FIXED_TABLE":
            return "AdiTables.FILE_KEY_FIXED_TABLE"
        return node.id
    if isinstance(node, ast.Subscript):
        return f"{emit(node.value)}[{emit(node.slice)}]"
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
        raise AssertionError(ast.dump(node))
    if isinstance(node, ast.Call):
        name = node.func.id
        if name == "_byte":
            return f"(({emit(node.args[0])}) and 0xFF)"
        if name == "_cube":
            return f"cube({emit(node.args[0])})"
        if name == "_xor_shifts":
            return f"xorShifts({emit(node.args[0])}, {emit(node.args[1])}, {emit(node.args[2])})"
        if name == "_reduction_input":
            tup = node.args[0]
            assert isinstance(tup, ast.Tuple)
            return "reductionInput(" + ", ".join(emit(e) for e in tup.elts) + ")"
        raise AssertionError(f"call {name}")
    raise AssertionError(ast.dump(node)[:160])

def emit_int(node):
    if isinstance(node, ast.Constant):
        return str(int(node.value))
    if isinstance(node, ast.Name):
        return node.id
    return f"({emit(node)})"

lines = []
lines.append("package com.applemusicktv.hiro")
lines.append("")
lines.append("// Generated from hiro/auth/file_key.py mutate_file_key_state by docs/ode/gen_filekey.py - do not edit by hand.")
lines.append("internal object FileKeyGenerated {")
lines.append("    internal data class MutateResult(val state: IntArray, val tables: IntArray, val reduced: ByteArray)")
lines.append("")
lines.append("    private fun cube(value: Int): Int { val v = value and 0xFF; return (v * v * v) and 0xFF }")
lines.append("")
lines.append("    private fun xorShifts(value: Int, left: Int, right: Int): Int =")
lines.append("        ((value shl left) xor (value shr right)) and 0xFF")
lines.append("")
lines.append("    private fun reductionInput(vararg bias: Int): ByteArray {")
lines.append("        fun b(i: Int) = bias[i] and 0xFF")
lines.append("        fun by(v: Int): Byte = (v and 0xFF).toByte()")
lines.append("        val outB = ByteArray(16)")
lines.append("        outB[0] = by(b(7) + b(6) + 0x97)")
lines.append("        outB[1] = 0x27")
lines.append("        outB[2] = by((rotl8B(b(12), 6) xor 0x61) + 0x87)")
lines.append("        outB[3] = by(b(5) + b(8) + 0xA9)")
lines.append("        outB[4] = 0xD5.toByte()")
lines.append("        outB[5] = 0x0F")
lines.append("        outB[6] = by((b(1) xor 0x70) + 0xB9)")
lines.append("        outB[7] = by((b(2) xor 0xDA) + 0x47)")
lines.append("        outB[8] = by(b(11) + 3)")
lines.append("        outB[9] = 0x25")
lines.append("        outB[10] = by(-b(3) + 0x0E)")
lines.append("        outB[11] = 0x23")
lines.append("        outB[12] = by(-b(0) + 0xEB)")
lines.append("        outB[13] = by(b(4) + (b(10) xor 0x34) + 0x0B)")
lines.append("        outB[14] = 0x93.toByte()")
lines.append("        outB[15] = by((b(9) xor 0x24) + 0xCD)")
lines.append("        return outB")
lines.append("    }")
lines.append("    private fun rotl8B(value: Int, shift: Int): Int { val v = value and 0xFF; return ((v shl (shift and 7)) or (v shr ((8 - shift) and 7))) and 0xFF }")
lines.append("")
lines.append("    internal fun mutate(initialIn: ByteArray, tablesIn: ByteArray): MutateResult {")
lines.append("        val initial = IntArray(initialIn.size) { initialIn[it].toInt() and 0xFF }")
lines.append("        val st = initial.copyOf()")
lines.append("        val src = IntArray(tablesIn.size) { tablesIn[it].toInt() and 0xFF }")
lines.append("        val out = src.copyOf()")
declared = set()
for stmt in fn.body:
    if not isinstance(stmt, ast.Assign):
        continue
    target = stmt.targets[0]
    # skip setup assigns st/src/out
    if isinstance(target, ast.Name) and target.id in ("st", "src", "out") and isinstance(stmt.value, ast.Call):
        # st = bytearray(initial); src = list(tables); out = list(tables)
        if stmt.value.func.id in ("bytearray", "list"):
            continue
    if isinstance(stmt.value, ast.Call) and getattr(stmt.value.func, 'id', '') == "_reduction_input":
        lines.append(f"        val reduced = {emit(stmt.value)}")
        continue
    rhs = emit(stmt.value)
    if isinstance(target, ast.Subscript):
        lines.append(f"        {emit(target.value)}[{emit(target.slice)}] = ({rhs}) and 0xFF")
    elif isinstance(target, ast.Name):
        nm = target.id
        if nm in ("st", "src", "out"):
            continue
        if nm in declared:
            lines.append(f"        {nm} = {rhs}")
        else:
            declared.add(nm)
            lines.append(f"        var {nm}: Int = {rhs}")
    else:
        raise AssertionError(ast.dump(stmt)[:160])
lines.append("        return MutateResult(st, out, reduced)")
lines.append("    }")
lines.append("}")
DEST.write_text("\n".join(lines) + "\n")
print("wrote", DEST, DEST.stat().st_size)
