#!/usr/bin/env python3
"""Transpile kotone._guid_f1's generated straight-line functions to Kotlin.

The four giant functions (_c1_sl1, _c1_sl2, _c2_sl1, _c2_sl2) contain only
assignments of masked integer expressions — no loops/branches (verified via
AST). Kotlin ULong arithmetic wraps mod 2^64 exactly like Python's explicit
& 0xffffffffffffffff masks, bytearray reads are widened unsigned, stores
truncate via toByte(). Output: GuidF1Generated.kt (object GuidF1 body +
generated private functions). Hand-written helpers live in GuidF1.kt.
"""
import ast
import sys

SRC = sys.argv[1]
OUT = sys.argv[2]

tree = ast.parse(open(SRC).read())
funcs = {n.name: n for n in tree.body if isinstance(n, ast.FunctionDef)}
consts = {}
for n in tree.body:
    if isinstance(n, ast.Assign) and isinstance(n.value, ast.Call) and getattr(n.value.func, 'attr', '') == 'fromhex':
        for t in n.targets:
            if isinstance(t, ast.Name) and t.id in ("K1_INIT", "TBL1", "K2_INIT", "TBL2"):
                consts[t.id] = n.value.args[0].value

BYTEARRAYS = {"B", "K", "S", "M", "out", "TBL1", "TBL2"}


def emit_int(node):
    """Emit expression as plain Int (for indices / shift amounts)."""
    if isinstance(node, ast.Constant):
        return str(node.value)
    if isinstance(node, ast.Name):
        return f"{node.id}.toInt()"  # v-vars are ULong; N is Int (.toInt() is identity)
    return f"({emit(node)}).toInt()"


def emit(node):
    if isinstance(node, ast.Constant):
        return f"{node.value}uL"
    if isinstance(node, ast.Name):
        if node.id == "N":
            return "N.toULong()"
        return node.id
    if isinstance(node, ast.Subscript):
        assert isinstance(node.value, ast.Name), ast.dump(node)
        base = node.value.id
        idx = emit_int(node.slice)
        if base == "T":
            return f"(T[{idx}] ?: 0uL)"
        assert base in BYTEARRAYS, base
        return f"(({base}[{idx}].toInt() and 0xFF).toULong())"
    if isinstance(node, ast.BinOp):
        if isinstance(node.op, (ast.LShift, ast.RShift)):
            op = "shl" if isinstance(node.op, ast.LShift) else "shr"
            return f"({emit(node.left)} {op} {emit_int(node.right)})"
        op = {ast.BitAnd: "and", ast.BitOr: "or", ast.BitXor: "xor",
              ast.Add: "+", ast.Sub: "-", ast.Mult: "*", ast.Mod: "%"}.get(type(node.op))
        assert op, type(node.op).__name__
        return f"({emit(node.left)} {op} {emit(node.right)})"
    if isinstance(node, ast.UnaryOp):
        if isinstance(node.op, ast.USub):
            return f"(0uL - {emit(node.operand)})"
        if isinstance(node.op, ast.Invert):
            return f"({emit(node.operand)}).inv()"
        raise AssertionError(type(node.op).__name__)
    if isinstance(node, ast.IfExp):
        return f"(if ({emit_cmp(node.test)}) {emit(node.body)} else {emit(node.orelse)})"
    raise AssertionError(f"unsupported: {type(node).__name__}")


def emit_cmp(node):
    assert isinstance(node, ast.Compare) and len(node.ops) == 1 and len(node.comparators) == 1
    op = {ast.Eq: "==", ast.NotEq: "!=", ast.Lt: "<", ast.LtE: "<=", ast.Gt: ">", ast.GtE: ">="}[type(node.ops[0])]
    return f"{emit(node.left)} {op} {emit(node.comparators[0])}"


def emit_fn(fn):
    params = [a.arg for a in fn.args.args]
    sig_params = []
    for pname in params:
        if pname == "T":
            sig_params.append("T: MutableMap<Int, ULong>")
        elif pname == "N":
            sig_params.append("N: Int")
        else:
            sig_params.append(f"{pname}: ByteArray")
    sig = ", ".join(sig_params)
    callargs = ", ".join(params)
    # Chunked into <=400-statement methods sharing field state: a single
    # 3,877-statement method exceeds the JVM 64KB method-size limit and
    # kills the Kotlin daemon.
    var_order = []
    for stmt in fn.body:
        for t in stmt.targets:
            if isinstance(t, ast.Name) and t.id not in var_order:
                var_order.append(t.id)
    def emit_stmt(stmt):
        assert isinstance(stmt, ast.Assign), type(stmt).__name__
        assert len(stmt.targets) == 1
        target = stmt.targets[0]
        rhs = emit(stmt.value)
        if isinstance(target, ast.Name):
            return f"{target.id} = {rhs}"
        assert isinstance(target, ast.Subscript) and isinstance(target.value, ast.Name)
        base = target.value.id
        idx = emit_int(target.slice)
        if base == "T":
            return f"T[{idx}] = {rhs}"
        assert base in BYTEARRAYS, base
        return f"{base}[{idx}] = ({rhs}).toByte()"
    lines = [f"internal class _{fn.name}State {{"]
    for v in var_order:
        lines.append(f"    var {v}: ULong = 0uL")
    lines.append(f"    internal fun run({sig}) {{")
    nchunks = (len(fn.body) + 399) // 400
    for ci in range(nchunks):
        lines.append(f"        chunk{ci}({callargs})")
    lines.append("    }")
    for ci in range(nchunks):
        lines.append(f"    private fun chunk{ci}({sig}) {{")
        for stmt in fn.body[ci * 400:(ci + 1) * 400]:
            lines.append("        " + emit_stmt(stmt))
        lines.append("    }")
    lines.append("}")
    lines.append(f"internal fun {fn.name}({sig}) {{ _{fn.name}State().run({callargs}) }}")
    return "\n".join(lines)


def hex_template(name):
    hx = consts[name]
    parts = [hx[i:i + 2] for i in range(0, len(hx), 2)]
    body = ", ".join("0x" + p + ".toByte()" for p in parts)
    return f"    internal val {name} = byteArrayOf({body})"


header = '''package com.applemusicktv.hiro

/**
 * GENERATED by docs/ode/transpile_guid_f1.py from kotone._guid_f1 (MIT) —
 * straight-line transliteration of the device key engine GUID F1 digest.
 * Hand-written stage helpers live in GuidF1.kt. Do not edit by hand;
 * re-run the transpiler after changing the Python source.
 */
internal object GuidF1Generated {

'''
body = "\n\n".join(hex_template(n) for n in ("K1_INIT", "TBL1", "K2_INIT", "TBL2"))
body += "\n\n" + "\n\n".join(emit_fn(funcs[n]) for n in ("_c1_sl1", "_c1_sl2", "_c2_sl1", "_c2_sl2"))
open(OUT, "w").write(header + body + "\n}\n")
print(f"wrote {OUT}")
