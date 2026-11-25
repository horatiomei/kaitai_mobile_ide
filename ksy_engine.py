"""
ksy_engine.py — 纯 Python 的 Kaitai Struct (.ksy) 解释执行引擎
=============================================================
仿照 kaitai_struct_webide "浏览器内编译 + 运行" 的思路,
在 Python / Android 端改为:直接解析 .ksy (YAML) 并按定义解释二进制数据。

支持的 .ksy 特性(覆盖官方格式库大多数常用格式):
  * meta: id / endian(常量 或 switch-on/cases 动态端序) / imports
  * seq 字段:
      - 整数 u1..u8 / s1..s8 / f4 / f8,含 u2le/u4be 等后缀
      - bytes(配合 size / size-eos / contents / process: zlib)
      - str / strz(encoding / size / terminator)
      - 自定义类型(含嵌套 types、递归)
      - repeat: eos / expr / until(表达式内可用 `_`)
      - if 条件、enum 标签、valid.eq 校验
      - 字段级/类型级 switch-on/cases(匹配不上回退原始字节)
  * instances:pos + type + size 惰性实例 / value 计算实例
  * 表达式:字段引用、_root/_parent、C 风格三元 `?:`、
    整数除法 `/` 按 C 语义转 `//`、常用内建(len/int/str/min/max/abs)
  * 跨文件 import:从内置格式库目录按路径解析

限制(相对完整编译器):
  * 不支持 param / 自定义 process / calc-type / 多 IO 流 / bit 级类型
  * 表达式为受限求值(无任意代码执行)
"""

from __future__ import annotations

import re
import struct
import zlib
from pathlib import Path

import yaml

MAX_NODES = 120_000          # 防大文件/错误格式撑爆内存


class KsyError(Exception):
    """解析/模式错误,信息面向用户展示。"""


# --------------------------------------------------------------------------
# 基础工具:类型名、表达式
# --------------------------------------------------------------------------

_INT_TYPES = {  # 名称 -> (字节数, 有符号/浮点)
    "u1": (1, False), "u2": (2, False), "u4": (4, False), "u8": (8, False),
    "s1": (1, True), "s2": (2, True), "s4": (4, True), "s8": (8, True),
    "f4": (4, "f"), "f8": (8, "f"),
}

_PRIMITIVES = set(_INT_TYPES) | {"bytes", "str", "strz"}


def split_int_type(t: str):
    """'u4be' -> ('u4', 'be');'u2' -> ('u2', None)。"""
    for suf in ("le", "be"):
        if t.endswith(suf) and t[:-2] in _INT_TYPES:
            return t[:-2], suf
    return t, None


def _scan_toplevel(s: str):
    """逐字符产出 (index, ch, depth, in_str),用于找顶层符号。"""
    depth = 0
    quote = None
    for i, ch in enumerate(s):
        if quote:
            if ch == quote:
                quote = None
            yield i, ch, depth, True
            continue
        if ch in "\"'":
            quote = ch
            yield i, ch, depth, True
            continue
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        yield i, ch, depth, False


def _find_toplevel(s: str, targets: str):
    for i, ch, depth, in_str in _scan_toplevel(s):
        if depth == 0 and not in_str and ch in targets:
            yield i, ch


def _ternary_to_python(expr: str) -> str:
    """C 风格 `cond ? a : b` -> `(a if cond else b)`(递归,含嵌套)。"""
    q = [i for i, ch in _find_toplevel(expr, "?")]
    if not q:
        return expr
    qi = q[0]
    cond = expr[:qi]
    rest = expr[qi + 1:]
    pending = 0
    ci = None
    for i, ch in _find_toplevel(rest, "?:"):
        if ch == "?":
            pending += 1
        elif pending:
            pending -= 1
        else:
            ci = i
            break
    if ci is None:
        raise KsyError(f"表达式三元符号不匹配: {expr!r}")
    a, b = rest[:ci], rest[ci + 1:]
    return (f"({_ternary_to_python(a)} if ({_ternary_to_python(cond)})"
            f" else {_ternary_to_python(b)})")


def _div_to_floordiv(expr: str) -> str:
    """kaitai 表达式的 `/` 对整数是 C 语义,统一转 `//`。"""
    out = []
    for i, ch, depth, in_str in _scan_toplevel(expr):
        if depth == 0 and not in_str and ch == "/":
            nxt = expr[i + 1:i + 2]
            prv = out[-1] if out else ""
            if nxt == "/" or prv == "/":
                out.append(ch)
            else:
                out.append("//")
            continue
        out.append(ch)
    return "".join(out)


_EXPR_GLOBALS = {
    "__builtins__": {},
    "len": len, "str": str, "int": int, "float": float,
    "min": min, "max": max, "abs": abs, "round": round,
    "true": True, "false": False, "null": None, "none": None,
}


def eval_expr(expr, scope: dict):
    """受限求值一条 kaitai 表达式。"""
    if isinstance(expr, (int, float)):
        return expr
    if not isinstance(expr, str):
        raise KsyError(f"不支持的表达式类型: {expr!r}")
    py = _div_to_floordiv(_ternary_to_python(expr.strip()))
    try:
        return eval(py, _EXPR_GLOBALS, scope)  # noqa: S307 表达式已白名单化
    except KsyError:
        raise
    except ZeroDivisionError:
        return 0
    except Exception as e:
        raise KsyError(f"表达式求值失败 `{expr}`: {type(e).__name__}: {e}")


class _ScopeDict(dict):
    """eval 的 locals:裸字段名按 __missing__ 回退到 ScopeObj 属性解析。"""

    def __init__(self, scope_obj, extra=None):
        super().__init__(extra or {})
        object.__setattr__(self, "_scope", scope_obj)

    def __missing__(self, key):
        try:
            sc = object.__getattribute__(self, "_scope")
            pv = sc.node._params
            if pv and key in pv:        # 类型参数优先于字段
                return pv[key]
            return getattr(sc, key)
        except AttributeError:
            raise KeyError(key)


# --------------------------------------------------------------------------
# 解析树节点
# --------------------------------------------------------------------------

class Node:
    __slots__ = ("id", "kind", "start", "end", "value", "children",
                 "type_label", "enum_label", "error", "doc", "is_instance",
                 "_parent_ref", "_typedef", "_td_module", "_params")

    def __init__(self, fid, kind, start=None, end=None, value=None,
                 type_label="", error=None, doc=None, is_instance=False):
        self.id = fid
        self.kind = kind      # scalar/bytes/str/struct/array/value/skip
        self.start = start
        self.end = end
        self.value = value
        self.children = []
        self.type_label = type_label
        self.enum_label = None
        self.error = error
        self.doc = doc
        self.is_instance = is_instance
        self._parent_ref = None
        self._typedef = None        # 所属类型的定义(供 value 实例即时求值)
        self._td_module = None
        self._params = None         # 参数化类型的实参 {param_id: value}

    def size(self):
        if self.start is None or self.end is None:
            return None
        return self.end - self.start

    def display_value(self, max_len: int = 64):
        if self.error:
            return f"错误: {self.error}"
        if self.kind == "scalar":
            v = self.value
            if isinstance(v, float):
                return f"{v:g}"
            if isinstance(v, int):
                s = str(v)
                if abs(v) > 0xFF:
                    s += f" (0x{v:x})"
                return s
            return repr(v)
        if self.kind == "bytes":
            b = self.value or b""
            return f"{len(b)} 字节 " + b[:12].hex(" ") + ("…" if len(b) > 12 else "")
        if self.kind == "str":
            s = self.value if isinstance(self.value, str) else ""
            shown = s[:max_len]
            return repr(shown) + ("…" if len(s) > max_len else "")
        if self.kind == "array":
            return f"{len(self.children)} 个元素"
        if self.kind == "value":
            v = self.value
            if isinstance(v, bytes):
                return f"{len(v)} 字节"
            if isinstance(v, str) and len(v) > max_len:
                return repr(v[:max_len]) + "…"
            return str(v)
        if self.kind == "skip":
            return "(条件不满足,已跳过)"
        return ""


class ScopeObj:
    """表达式作用域:把解析树字段暴露为属性(贴近 kaitai 语义)。"""

    def __init__(self, interp: "Interpreter", node: Node):
        object.__setattr__(self, "interp", interp)
        object.__setattr__(self, "node", node)

    def __getattr__(self, name):
        node = object.__getattribute__(self, "node")
        interp = object.__getattribute__(self, "interp")
        if name == "_root":
            return ScopeObj(interp, interp.root_node)
        if name == "_parent":
            p = node._parent_ref
            return ScopeObj(interp, p) if p is not None else None
        for c in node.children:
            if c.id == name:
                return interp.scope_value(c)
        # value 实例按需求值(kaitai 语义:实例是惰性的)
        td = node._typedef
        if td:
            spec = (td.get("instances") or {}).get(name)
            if isinstance(spec, dict) and spec.get("value") is not None:
                return interp._eval(spec["value"],
                                    interp._expr_scope(ScopeObj(interp, node)),
                                    node._td_module)
        # 当前层找不到:向父层找(宽松处理)
        p = node._parent_ref
        if p is not None:
            return getattr(ScopeObj(interp, p), name)
        raise AttributeError(name)


# --------------------------------------------------------------------------
# 解释器
# --------------------------------------------------------------------------

class Interpreter:
    """
    用法:
        itp = Interpreter(schema_dict, data_bytes, formats_dir=Path("formats"))
        root, err = itp.parse()
    """

    def __init__(self, schema: dict, data: bytes, formats_dir=None):
        self.data = data
        self.formats_dir = Path(formats_dir) if formats_dir else None
        self.modules: dict = {}          # module_id -> {"types","enums"}
        self.root_node: Node | None = None
        self.root_mid: str | None = None
        self._node_count = 0
        self._load_module(schema, module_id=None)
        self._root_schema = schema

    # ---------- 模块与 import ----------
    def _load_module(self, schema: dict, module_id: str | None):
        meta = schema.get("meta") or {}
        mid = module_id or meta.get("id") or "root"
        types: dict = {}

        def walk(tdefs, prefix=""):
            for name, td in (tdefs or {}).items():
                full = prefix + name
                types[full] = td
                walk(td.get("types"), prefix=full + ".")

        walk(schema.get("types"))
        enums = {}
        for ename, emap in (schema.get("enums") or {}).items():
            enums[ename] = self._norm_enum(emap)

        def walk_enums(tdefs):
            for td in (tdefs or {}).values():
                for ename, emap in (td.get("enums") or {}).items():
                    enums.setdefault(ename, self._norm_enum(emap))
                walk_enums(td.get("types"))

        walk_enums(schema.get("types"))
        if self.root_mid is None:
            self.root_mid = mid
        self.modules[mid] = {"types": types, "enums": enums, "raw": schema}
        for imp in (meta.get("imports") or []):
            self._import(imp)

    @staticmethod
    def _norm_enum(emap: dict) -> dict:
        """枚举值可能是 int->label 或 int->{id: label};返回 label->int 反查表。"""
        lab2val = {}
        for val, lab in (emap or {}).items():
            if isinstance(lab, dict):
                lab = lab.get("id")
            lab2val[str(lab)] = int(val)
        return lab2val

    def _import(self, path: str):
        p = str(path).lstrip("/")
        mod_id = p.rsplit("/", 1)[-1]
        if mod_id in self.modules:
            return
        if not self.formats_dir:
            raise KsyError(f"该格式需要导入 `{path}`,但未提供内置格式库")
        f = self.formats_dir / (p + ".ksy")
        if not f.exists():
            raise KsyError(f"导入的格式库文件不存在: {path}")
        try:
            sch = yaml.safe_load(f.read_text(encoding="utf-8"))
        except Exception as e:
            raise KsyError(f"导入 {path} 解析 YAML 失败: {e}")
        self._load_module(sch, module_id=mod_id)

    def _module_enums(self, module_id):
        m = self.modules.get(module_id)
        return m["enums"] if m else {}

    def _enum_lookup(self, ename, module_id):
        """按 当前模块 -> 根模块 -> 其他已加载模块 顺序找枚举。"""
        mids = [module_id, self.root_mid] + list(self.modules.keys())
        seen = set()
        for m in mids:
            if m is None or m in seen:
                continue
            seen.add(m)
            mp = self._module_enums(m).get(ename)
            if mp:
                return mp
        return None

    # ---------- 类型解析 ----------
    def _flat_types(self, module_id):
        m = self.modules.get(module_id)
        return m["types"] if m else {}

    def _root_td(self, module_id):
        """模块(文件)的根类型定义:gallery 新版主体直接写在文件顶层。"""
        raw = self.modules[module_id]["raw"]
        return {"seq": raw.get("seq"),
                "instances": raw.get("instances"),
                "enums": raw.get("enums"),
                "params": raw.get("params"),
                "meta": raw.get("meta") or {}}

    def _lookup_type(self, name: str, module_id):
        if not isinstance(name, str) or not name:
            return None
        if "." in name:
            mid, tname = name.split(".", 1)
            m = self.modules.get(mid)
            if m is None and self.formats_dir:
                self._import(mid)
                m = self.modules.get(mid)
            if m is None:
                return None
            td = m["types"].get(tname)
            if td:
                return td, mid
            if tname == mid:      # mod.mod 自引用 -> 根类型
                return self._root_td(mid), mid
            return None
        mids, seen = [], set()
        for m in (module_id, self.root_mid, *self.modules.keys()):
            if m is not None and m not in seen:
                seen.add(m)
                mids.append(m)
        for m in mids:
            td = self._flat_types(m).get(name)
            if td:
                return td, m
        # 模块 id 同名 -> 该文件的根类型(gallery 常用写法)
        if name in self.modules:
            return self._root_td(name), name
        return None

    # ---------- 主入口 ----------
    _ENUM_LIT_RE = re.compile(r"\b([A-Za-z_]\w*)::([A-Za-z_]\w*)\b")
    _CALL_RE = re.compile(r"^([A-Za-z_]\w*)\s*\((.*)\)$", re.S)

    def _eval(self, expr, scope, module_id=None):
        """求值表达式;先把 `enum_scope::label` 字面量翻译成对应整数。"""
        if isinstance(expr, str) and "::" in expr:
            def sub(m):
                mp = self._enum_lookup(m.group(1), module_id)
                if mp and m.group(2) in mp:
                    return str(mp[m.group(2)])
                return m.group(0)
            expr = self._ENUM_LIT_RE.sub(sub, expr)
        return eval_expr(expr, scope)

    def parse(self):
        schema = self._root_schema
        root_td = {"seq": schema.get("seq"),
                   "instances": schema.get("instances"),
                   "enums": schema.get("enums"),
                   "meta": schema.get("meta") or {}}
        root = Node(schema.get("meta", {}).get("id", "root"), "struct",
                    start=0, end=len(self.data))
        self.root_node = root
        self._node_count = 1
        err = None
        scope = ScopeObj(self, root)
        try:
            self._parse_fields(root_td, self.root_mid, scope, 0, len(self.data),
                               root, None)
            self._parse_instances(root_td, self.root_mid, scope, root, None)
        except KsyError as e:
            err = str(e)
        except RecursionError:
            err = "递归过深:格式可能存在无限自引用"
        except Exception as e:  # 防御:任何内部错误都不要白屏
            err = f"内部错误 {type(e).__name__}: {e}"
        return root, err

    # ---------- seq 解析 ----------
    def _parse_fields(self, td, td_module, parent_scope, start, end,
                      owner: Node, owner_node, inherited_endian=None):
        meta = td.get("meta") or {}
        endian = (self._resolve_endian(meta.get("endian"), parent_scope, td_module)
                  or inherited_endian)
        scope = ScopeObj(self, owner)
        owner._parent_ref = owner_node
        owner._typedef = td
        owner._td_module = td_module
        pos = start
        cur_bit = pos * 8           # 位域游标(bit-sized 类型用)

        for spec in (td.get("seq") or []):
            if not isinstance(spec, dict) or "id" not in spec:
                continue
            fid = spec["id"]
            if_expr = spec.get("if")
            repeat = spec.get("repeat")
            rep_n = 0
            if repeat == "expr":
                rep_n = int(self._eval(spec.get("repeat-expr", 0),
                                       self._expr_scope(scope), td_module) or 0)

            # ---- 非数组字段 ----
            if repeat is None:
                if if_expr is not None:
                    try:
                        ok = self._eval(if_expr, self._expr_scope(scope), td_module)
                    except KsyError as e:
                        raise KsyError(f"字段 {fid} 的 if 条件: {e}")
                    if not ok:
                        owner.children.append(Node(fid, "skip", pos, pos))
                        continue
                m_bit = re.fullmatch(r"b(\d+)", str(spec.get("type") or ""))
                if m_bit:                       # bit 级类型 b1..b64(大端位序)
                    n = int(m_bit.group(1))
                    if n < 1 or n > 64:
                        raise KsyError(f"不支持的位宽 b{n}")
                    start_byte = cur_bit // 8
                    val = self._read_bits(cur_bit, n, end)
                    cur_bit += n
                    pos = (cur_bit + 7) // 8
                    node = Node(fid, "scalar", start_byte, pos, value=val,
                                type_label=spec["type"],
                                doc=spec.get("doc") if isinstance(spec.get("doc"), str) else None)
                    owner.children.append(node)
                    continue
                pos = (cur_bit + 7) // 8        # 位域组结束 -> 字节对齐
                node, pos = self._parse_one(spec, fid, pos, end, endian,
                                            scope, owner, td_module)
                owner.children.append(node)
                cur_bit = pos * 8
                continue

            # ---- 数组字段 ----
            if isinstance(spec.get("type"), str) and \
                    re.fullmatch(r"b\d+", spec["type"]):
                raise KsyError(f"字段 {fid}: 暂不支持数组中的 bit 级类型")
            arr = Node(fid, "array", pos, pos)
            arr._parent_ref = owner_node
            t = spec.get("type")
            arr.type_label = (f"{t}[]" if isinstance(t, str) else "[]")
            owner.children.append(arr)

            i = 0
            while True:
                if repeat == "expr":
                    if i >= rep_n:
                        break
                else:  # eos / until
                    if pos >= end:
                        break
                if pos > end:
                    raise KsyError(f"字段 {fid}: 数据越界 (offset {pos} > {end})")
                pre = pos
                try:
                    if if_expr is not None:
                        ok = self._eval(if_expr, self._expr_scope(scope), td_module)
                        if not ok:
                            i += 1
                            continue
                    node, pos = self._parse_one(spec, f"{fid}[{len(arr.children)}]",
                                                pos, end, endian, scope,
                                                owner, td_module)
                except KsyError as e:
                    raise KsyError(f"{fid}[{i}]: {e}")
                arr.children.append(node)
                arr.end = pos
                if repeat == "until":
                    us = self._expr_scope(scope, {"_": self.scope_value(node)})
                    try:
                        if self._eval(spec.get("repeat-until", "true"), us, td_module):
                            break
                    except KsyError as e:
                        raise KsyError(f"字段 {fid} 的 repeat-until: {e}")
                if pos == pre:
                    break  # 零长度元素:防止死循环
                i += 1

        # 记录本类型实例实际消费到的位置(供父级推进 pos / 数组元素边界)
        if owner.end is None or pos > (owner.end or -1):
            owner.end = pos

    def _parse_one(self, spec, fid, pos, end, default_endian,
                   outer_scope, owner, module_id):
        """解析一个字段元素;返回 (Node, 新 pos)。"""
        self._node_count += 1
        if self._node_count > MAX_NODES:
            raise KsyError(f"解析节点数超过上限 ({MAX_NODES}),已中止。"
                           f"文件可能过大或格式与数据不匹配。")

        tspec = spec.get("type")
        size_spec = spec.get("size")
        size_eos = spec.get("size-eos")
        doc = spec.get("doc") if isinstance(spec.get("doc"), str) else None

        # 类型归类:base 为原始类型名 / 用户类型名;forced 为 le/be 后缀;
        # resolved_td 为用户类型的 (typedef, module_id)
        base = forced = None
        resolved_td = None
        call_args = None
        if isinstance(tspec, str):
            s = tspec.strip()
            mcall = self._CALL_RE.match(s)
            if mcall:                                   # 带参类型调用 name(a, b)
                s = mcall.group(1)
                call_args = self._split_call_args(mcall.group(2))
            base, forced = split_int_type(s)
            if base not in _PRIMITIVES:
                resolved_td = self._lookup_type(s, module_id)
                if resolved_td is None:
                    raise KsyError(f"未知类型 `{tspec}`")
                base = s
                forced = None
        elif isinstance(tspec, dict) and "switch-on" in tspec:
            on = self._eval(tspec["switch-on"], self._expr_scope(outer_scope), module_id)
            chosen = None
            for key, tname in (tspec.get("cases") or {}).items():
                try:
                    kv = self._resolve_case_key(key, module_id)
                except KsyError:
                    kv = None
                if kv == on:
                    chosen = tname
                    break
            if chosen is None:
                chosen = tspec.get("default")
            if chosen is None:
                base, forced = "bytes", None        # 匹配不上 -> 原始字节
            elif isinstance(chosen, str):
                base, forced = split_int_type(chosen)
                if base not in _PRIMITIVES:
                    resolved_td = self._lookup_type(chosen, module_id)
                    if resolved_td is None:
                        raise KsyError(f"未知类型 `{chosen}`")
                    base = chosen
                    forced = None

        expected = self._expected_contents(spec)

        # 本元素边界
        f_end = end
        if size_eos:
            f_end = end
        elif size_spec is not None:
            n = int(self._eval(size_spec, self._expr_scope(outer_scope), module_id) or 0)
            if n < 0:
                raise KsyError(f"size 为负数 ({n})")
            f_end = pos + n
            if f_end > end:
                raise KsyError(f"需要的字节数超过剩余数据(需要 {n},仅剩 {end - pos})")
        elif expected is not None:
            f_end = pos + len(expected)             # 仅 contents:定长

        # ---- 原始字节 ----
        if base == "bytes" or (base is None and
                               (size_spec is not None or expected is not None)):
            if pos > f_end:
                raise KsyError("边界错误")
            raw = self.data[pos:f_end]
            self._check_contents(spec, raw, fid)
            raw2 = self._apply_process(spec, raw, fid)
            tl = "bytes" if raw2 is raw else "bytes (zlib)"
            return Node(fid, "bytes", pos, f_end, value=raw2, type_label=tl,
                        doc=doc), f_end

        if base is None:
            raise KsyError("缺少 type 且没有 size/contents")

        # ---- 字符串 ----
        if base in ("str", "strz"):
            enc = spec.get("encoding") or "UTF-8"
            if base == "strz" or spec.get("terminator") is not None:
                term = spec.get("terminator")
                term = 0 if term is None else int(term)
                i = self.data.find(bytes([term & 0xFF]), pos, f_end)
                if i < 0:
                    raise KsyError(f"未找到字符串终止符 {term}")
                stop = i if spec.get("consume", True) is False else i + 1
                v = self._decode(self.data[pos:i], enc, fid)
                return Node(fid, "str", pos, max(pos, stop), value=v,
                            type_label=f"str({enc})", doc=doc), max(pos, stop)
            v = self._decode(self.data[pos:f_end], enc, fid)
            return Node(fid, "str", pos, f_end, value=v,
                        type_label=f"str({enc})", doc=doc), f_end

        # ---- 整数 / 浮点 ----
        if base in _INT_TYPES:
            byte_len, sg = _INT_TYPES[base]
            f_end = pos + byte_len
            if f_end > end:
                raise KsyError(f"数据不足(读 {tspec} 需要 {byte_len} 字节,"
                               f"仅剩 {end - pos}) @offset {pos}")
            chunk = self.data[pos:f_end]
            endian = forced or default_endian or "be"
            order = "little" if endian == "le" else "big"
            if sg == "f":
                fmt = ("<" if endian == "le" else ">") + ("f" if byte_len == 4 else "d")
                v = struct.unpack(fmt, chunk)[0]
            elif sg:
                v = int.from_bytes(chunk, order, signed=True)
            else:
                v = int.from_bytes(chunk, order, signed=False)
            node = Node(fid, "scalar", pos, f_end, value=v,
                        type_label=base + (forced or ""), doc=doc)
            self._apply_enum(spec, node, module_id)
            self._check_valid(spec, node, fid)
            return node, f_end

        # ---- 用户自定义类型 ----
        td, td_module = resolved_td
        child = Node(fid, "struct", pos,
                     f_end if (size_spec is not None or size_eos) else None,
                     type_label=(td.get("meta", {}) or {}).get("id") or str(base),
                     doc=doc)
        child._parent_ref = owner
        param_ids = self._param_ids(td)
        if param_ids or call_args is not None:
            vals = [self._eval(a, self._expr_scope(outer_scope), module_id)
                    for a in (call_args or [])]
            if call_args is None or len(vals) != len(param_ids):
                raise KsyError(f"类型 `{base}` 需要 {len(param_ids)} 个参数,"
                               f"收到 {0 if call_args is None else len(vals)} 个")
            child._params = dict(zip(param_ids, vals))
        inner_scope = ScopeObj(self, child)
        sub_end = f_end if (size_spec is not None or size_eos) else end
        self._parse_fields(td, td_module, outer_scope, pos, sub_end, child,
                           owner, forced or default_endian)
        self._parse_instances(td, td_module, inner_scope, child, owner)
        new_pos = max(child.end if child.end is not None else pos, pos)
        if size_spec is not None or size_eos:
            new_pos = f_end
        child.end = max(new_pos, child.end or new_pos)
        return child, new_pos

    @staticmethod
    def _expected_contents(spec):
        want = spec.get("contents")
        if want is None:
            return None
        if isinstance(want, str):
            return want.encode("latin-1", "replace")
        return bytes((int(x) & 0xFF) for x in want)

    # ---------- instances ----------
    def _parse_instances(self, td, td_module, outer_scope, owner: Node, owner_node):
        for iid, spec in (td.get("instances") or {}).items():
            if not isinstance(spec, dict):
                continue
            if spec.get("value") is not None:
                try:
                    v = self._eval(spec["value"], self._expr_scope(outer_scope), td_module)
                except KsyError as e:
                    owner.children.append(Node(iid, "value", error=str(e),
                                               is_instance=True))
                    continue
                tl = "calc"
                if isinstance(v, bytes):
                    tl = "bytes"
                owner.children.append(Node(iid, "value", value=v, type_label=tl,
                                           is_instance=True, doc=spec.get("doc")
                                           if isinstance(spec.get("doc"), str) else None))
                continue
            pos = 0
            if spec.get("pos") is not None:
                pos = int(self._eval(spec["pos"], self._expr_scope(outer_scope), td_module) or 0)
            if pos > len(self.data):
                owner.children.append(Node(iid, "value",
                                           error=f"pos {pos} 超出文件", is_instance=True))
                continue
            f_end = len(self.data)
            if spec.get("size") is not None:
                f_end = pos + int(self._eval(spec["size"],
                                             self._expr_scope(outer_scope), td_module) or 0)
            pseudo = dict(spec)
            pseudo.setdefault("id", iid)
            try:
                node, _ = self._parse_one(pseudo, iid, pos, f_end, None,
                                          outer_scope, owner, td_module)
                node.is_instance = True
                if node.kind == "struct" and node.type_label:
                    node.type_label += " (instance)"
                owner.children.append(node)
            except KsyError as e:
                owner.children.append(Node(iid, "value",
                                           error=f"实例解析失败: {e}", is_instance=True))

    # ---------- 杂项 ----------
    @staticmethod
    def _param_ids(td) -> list:
        params = td.get("params")
        if params is None:
            params = (td.get("meta") or {}).get("params")
        if not isinstance(params, list):
            return []
        return [p["id"] for p in params
                if isinstance(p, dict) and "id" in p]

    @staticmethod
    def _split_call_args(s: str) -> list:
        """顶层逗号切分类型调用参数(括号/引号感知)。"""
        s = s.strip()
        if not s:
            return []
        parts, depth, quote, cur = [], 0, None, []
        for ch in s:
            if quote:
                cur.append(ch)
                if ch == quote:
                    quote = None
                continue
            if ch in "\"'":
                quote = ch
                cur.append(ch)
                continue
            if ch in "([{":
                depth += 1
            elif ch in ")]}":
                depth -= 1
            if ch == "," and depth == 0:
                parts.append("".join(cur).strip())
                cur = []
            else:
                cur.append(ch)
        tail = "".join(cur).strip()
        if tail:
            parts.append(tail)
        return parts

    def _read_bits(self, cur_bit: int, n: int, end) -> int:
        """从绝对位偏移 cur_bit 读 n 位(大端位序)。"""
        val = 0
        need = n
        limit = len(self.data) if end is None else min(end, len(self.data))
        while need > 0:
            byte_i, off = divmod(cur_bit, 8)
            if byte_i >= limit:
                raise KsyError(f"位数据不足 @byte {byte_i}")
            avail = 8 - off
            take = min(need, avail)
            b = self.data[byte_i]
            val = (val << take) | ((b >> (avail - take)) & ((1 << take) - 1))
            cur_bit += take
            need -= take
        return val

    def scope_value(self, node: Node):
        """把解析树节点转成表达式作用域里的值。"""
        if node.kind == "struct":
            return ScopeObj(self, node)
        if node.kind == "array":
            return [self.scope_value(c) for c in node.children]
        if node.kind == "skip":
            return None
        return node.value

    def _resolve_endian(self, endian_spec, scope, module_id):
        if endian_spec is None:
            return None
        if isinstance(endian_spec, str):
            return endian_spec
        if isinstance(endian_spec, dict) and "switch-on" in endian_spec:
            on = self._eval(endian_spec["switch-on"], self._expr_scope(scope), module_id)
            for key, val in (endian_spec.get("cases") or {}).items():
                try:
                    kv = self._resolve_case_key(key, module_id)
                except KsyError:
                    kv = None
                if kv == on:
                    return val
            return endian_spec.get("default") or None
        return None

    def _resolve_case_key(self, key, module_id):
        """case 键:'scope::label'(枚举)/ 数字串 / 带引号字符串。"""
        s = str(key)
        if "::" in s:
            sc, lab = s.split("::", 1)
            m = self._enum_lookup(sc, module_id)
            if m and lab in m:
                return m[lab]
            raise KsyError(f"未找到枚举 {s}")
        try:
            return int(s, 0)
        except ValueError:
            pass
        if len(s) >= 2 and s[0] == s[-1] and s[0] in "'\"":
            return s[1:-1]
        return s

    def _expr_scope(self, scope: ScopeObj, extra: dict | None = None) -> dict:
        base = {"_root": ScopeObj(self, self.root_node),
                "_parent": scope._parent,
                "self": scope}
        if extra:
            base.update(extra)
        return _ScopeDict(scope, base)

    def _decode(self, b: bytes, enc: str, fid: str) -> str:
        try:
            return b.decode(enc)
        except Exception:
            return b.decode("utf-8", "replace")

    def _check_contents(self, spec, raw: bytes, fid: str):
        want = spec.get("contents")
        if want is None:
            return
        if isinstance(want, str):
            expected = want.encode("latin-1", "replace")
        else:
            expected = bytes((int(x) & 0xFF) for x in want)
        if raw[:len(expected)] != expected:
            raise KsyError(f"内容不匹配,期望 {expected.hex(' ')},"
                           f"实际 {raw[:len(expected)].hex(' ')}")

    def _apply_process(self, spec, raw: bytes, fid: str):
        proc = spec.get("process")
        if proc in (None, False):
            return raw
        is_zlib = proc == "zlib" or (isinstance(proc, dict) and proc.get("zlib"))
        if is_zlib:
            try:
                return zlib.decompress(raw)
            except Exception as e:
                raise KsyError(f"zlib 解压失败: {e}")
        return raw

    def _apply_enum(self, spec, node: Node, module_id):
        ename = spec.get("enum")
        if not ename or node.kind != "scalar" or not isinstance(node.value, int):
            return
        m = self._enum_lookup(ename, module_id)
        label = None
        if m:
            for lab, val in m.items():
                if val == node.value:
                    label = lab
                    break
        node.enum_label = label or f"未知枚举({node.value})"

    def _check_valid(self, spec, node: Node, fid: str):
        valid = spec.get("valid")
        if not isinstance(valid, dict):
            return
        if "eq" in valid and node.value != valid["eq"]:
            raise KsyError(f"校验失败 valid.eq={valid['eq']!r},"
                           f"实际 {node.value!r} @offset {node.start}")


# --------------------------------------------------------------------------
# 导出为 JSON 友好结构(对应 WebIDE 的 ExportToJson)
# --------------------------------------------------------------------------

def node_to_dict(node: Node) -> dict:
    d = {"id": node.id, "type": node.type_label}
    if node.start is not None:
        d["start"] = node.start
        if node.end is not None:
            d["size"] = node.end - node.start
    if node.kind in ("struct", "array"):
        if node.kind == "array":
            d["value"] = f"[{len(node.children)} items]"
        d["children"] = [node_to_dict(c) for c in node.children]
    else:
        v = node.value
        if isinstance(v, bytes):
            v = v.hex()
        elif isinstance(v, float):
            v = f"{v:g}"
        d["value"] = v
        if node.enum_label:
            d["enum"] = node.enum_label
    if node.error:
        d["error"] = node.error
    return d
