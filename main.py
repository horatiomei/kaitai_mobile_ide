"""
main.py — Kaitai IDE Mobile
===========================
仿照 kaitai_struct_webide 的 Flet 安卓应用:
  * .ksy 编辑器(YAML,等宽字体)
  * 二进制文件加载(系统文件选择器)
  * 内置官方格式库(192 个 .ksy,含 pcap / udp 等)
  * 解析树(懒加载,联动 Hex 视图)
  * Hex 视图(懒加载、行点击、跳转、选区高亮)
  * JSON 导出(剪贴板)
手机优先:窄屏底部 NavigationBar + 懒加载;宽屏(≥900dp)三栏同屏(近似 WebIDE)。

运行:
    python3 main.py            # 桌面窗口
    flet run --android         # 真机预览(同一 Wi-Fi)
    flet build apk             # 打包安卓 APK(需 Android SDK)
"""

from __future__ import annotations

import asyncio
import json
import math
from pathlib import Path

import flet as ft
import yaml

from ksy_engine import Interpreter, KsyError, node_to_dict

APP_DIR = Path(__file__).parent
FORMATS_DIR = APP_DIR / "formats"
SAMPLES_DIR = APP_DIR / "samples"
SETTINGS_FILE = APP_DIR / ".settings.json"

HEX_ROW_BYTES = 16
HEX_ROW_H = 22
HEX_CHUNK_ROWS = 256          # 懒加载步长
HEX_MAX_BYTES = 1 << 20       # hex 视图最多展示 1MB

# ---- 配色(仿 WebIDE 深色工作区)----
C_BAR = "#1e2530"
C_PANEL = "#141a22"
C_TILE = "#1b2330"
C_ACCENT = "#4f8cff"
C_OK = "#39d98a"
C_ERR = "#ff6b6b"
C_DIM = "#8a94a6"
C_HL = "#2b4a77"
C_HL_STRONG = "#3e6cb0"
MONO = "Monospace"


def default_ksy() -> str:
    f = SAMPLES_DIR / "demo_custom.ksy"
    if f.exists():
        try:
            return f.read_text(encoding="utf-8")
        except Exception:
            pass
    return "meta:\n  id: demo\n  endian: le\nseq:\n  - id: value\n    type: u4\n"


# ==========================================================================
# 核心状态 + 视图构建(与 flet 页面解耦,便于无头测试)
# ==========================================================================

class KaitaiApp:
    """状态 + 控件树。flet 绑定通过 ui 回调注入(toast/切页/选择器等)。"""

    def __init__(self, ui=None):
        self.ui = ui or {}
        self.ksy_text = default_ksy()
        self.data: bytes | None = None
        self.data_name = ""
        self.root = None
        self.parse_err: str | None = None
        self.selected = None          # 当前选中的 Node
        # 视图内部状态
        self._hex_rows = []           # [{c,t,off,end}]
        self._hex_shown = 0
        self._sel_rows = None         # (lo_row, hi_row)
        self._tree_built: set = set()
        self._filter = ""

    # ---------------- 解析(纯逻辑,可在线程中跑) ----------------
    def do_parse(self):
        if self.data is None:
            self.parse_err = "尚未加载数据文件:请先在顶部 📂 选择二进制文件"
            self.root = None
            return
        try:
            schema = yaml.safe_load(self.ksy_text)
            if not isinstance(schema, dict):
                raise KsyError("YAML 解析结果不是映射,请检查 .ksy 内容")
            itp = Interpreter(schema, self.data, formats_dir=FORMATS_DIR)
            self.root, self.parse_err = itp.parse()
        except yaml.YAMLError as e:
            self.root, self.parse_err = None, f"YAML 语法错误: {e}"
        except KsyError as e:
            self.root, self.parse_err = None, str(e)
        except Exception as e:  # 防御
            self.root, self.parse_err = None, f"内部错误 {type(e).__name__}: {e}"
        self._tree_built.clear()

    # ---------------- 格式库 ----------------
    def list_formats(self):
        """[(relpath, size)] 按 relpath 过滤。"""
        out = []
        if FORMATS_DIR.exists():
            for p in sorted(FORMATS_DIR.rglob("*.ksy")):
                rel = p.relative_to(FORMATS_DIR).as_posix()
                if self._filter and self._filter not in rel.lower():
                    continue
                out.append((rel, p.stat().st_size))
        return out

    def list_samples(self):
        out = []
        if SAMPLES_DIR.exists():
            for p in sorted(SAMPLES_DIR.iterdir()):
                if p.suffix in (".bin", ".pcap"):
                    out.append((p.name, p.stat().st_size))
        return out

    # ---------------- Hex 数据 ----------------
    @staticmethod
    def hex_row_text(data: bytes, off: int) -> str:
        chunk = data[off:off + HEX_ROW_BYTES]
        hx = " ".join(f"{b:02x}" for b in chunk)
        hx = f"{hx:<47}"
        asc = "".join(chr(b) if 32 <= b < 127 else "." for b in chunk)
        return f"{off:08x}  {hx}  |{asc}|"

    def ensure_hex_rows(self, upto_byte: int):
        """确保 hex 行覆盖到 upto_byte(懒加载)。返回是否新增。"""
        if self.data is None:
            return False
        target = min(len(self.data), max(upto_byte, HEX_CHUNK_ROWS * HEX_ROW_BYTES),
                     HEX_MAX_BYTES)
        need_rows = math.ceil(target / HEX_ROW_BYTES)
        added = False
        while len(self._hex_rows) < need_rows:
            i = len(self._hex_rows)
            off = i * HEX_ROW_BYTES
            t = ft.Text(self.hex_row_text(self.data, off), size=12,
                        font_family=MONO, color="#d8e0ea", no_wrap=True)
            c = ft.Container(content=t, height=HEX_ROW_H, padding=0, margin=0,
                             bgcolor=self._row_bg(off),
                             on_click=lambda e, o=off: self.on_hex_row_click(o))
            self._hex_rows.append({"c": c, "t": t, "off": off,
                                   "end": off + HEX_ROW_BYTES})
            added = True
        self._hex_shown = len(self._hex_rows) * HEX_ROW_BYTES
        return added

    def _row_bg(self, off: int):
        if self._sel_rows and self._sel_rows[0] <= off < self._sel_rows[1]:
            first_row = (self.selected is not None and self.selected.start is not None
                         and (self.selected.start // HEX_ROW_BYTES) == off // HEX_ROW_BYTES)
            return C_HL_STRONG if first_row else C_HL
        return None

    def on_hex_row_click(self, off: int):
        if self.data is None:
            return
        node = self._node_at(off)
        self.select(node or self.selected, scroll=False)
        toast = self.ui.get("toast")
        if toast and node is None:
            toast(f"offset 0x{off:x}:该位置不在解析树中")

    def _node_at(self, off: int):
        """找覆盖 offset 的最深节点。"""
        best = None
        if self.root is None:
            return None
        stack = [self.root]
        while stack:
            n = stack.pop()
            if n.start is not None and n.end is not None and n.start <= off < n.end:
                if best is None or (n.end - n.start) <= (best.end - best.start):
                    best = n
            stack.extend(n.children)
        return best

    def select(self, node, scroll=True):
        """选中解析树节点:更新 hex 高亮与信息条。"""
        self.selected = node
        if node is not None and node.start is not None and node.end is not None:
            lo, hi = node.start, max(node.end, node.start + 1)
            self._sel_rows = (lo - lo % HEX_ROW_BYTES,
                              ((hi + HEX_ROW_BYTES - 1) // HEX_ROW_BYTES) * HEX_ROW_BYTES)
            if self.data is not None and hi > self._hex_shown:
                self.ensure_hex_rows(min(len(self.data), hi + 64 * HEX_ROW_BYTES))
        else:
            self._sel_rows = None
        self.refresh_hex_colors()
        info = self.ui.get("show_node_info")
        if info:
            info(node)
        if scroll and self._sel_rows and self.ui.get("scroll_hex"):
            self.ui["scroll_hex"](self._sel_rows[0] // HEX_ROW_BYTES)

    def refresh_hex_colors(self):
        for r in self._hex_rows:
            r["c"].bgcolor = self._row_bg(r["off"])

    # ---------------- 视图 ----------------
    def build_layout(self, wide: bool) -> ft.Control:
        self._is_wide = wide
        self.lib_view = self.build_library_view()
        self.edit_view = self.build_editor_view()
        self.tree_view = self.build_tree_view()
        self.hex_view = self.build_hex_view()
        if wide:
            return ft.Row([
                ft.Container(self.lib_view, width=300, bgcolor=C_PANEL),
                ft.VerticalDivider(width=1, color="#0c1014"),
                ft.Container(self.edit_view, expand=3, bgcolor=C_PANEL),
                ft.VerticalDivider(width=1, color="#0c1014"),
                ft.Column([
                    ft.Container(self.tree_view, expand=1),
                    ft.Container(self.hex_view, expand=1),
                ], expand=4, spacing=0),
            ], spacing=0, expand=True)
        # 窄屏:四个视图叠放,按 tab 显隐(Row 中 visible=False 不占空间)
        self._tab = getattr(self, "_tab", 0)
        for i, v in enumerate([self.lib_view, self.edit_view,
                               self.tree_view, self.hex_view]):
            v.expand = True
            v.visible = (i == self._tab)
        return ft.Row([self.lib_view, self.edit_view, self.tree_view,
                       self.hex_view], spacing=0, expand=True)

    def switch_tab(self, idx: int):
        self._tab = idx
        if getattr(self, "_is_wide", False):
            return                      # 宽屏四视图同显,无 tab 概念
        for i, v in enumerate([self.lib_view, self.edit_view,
                               self.tree_view, self.hex_view]):
            v.visible = (i == idx)
        on_switch = self.ui.get("after_switch_tab")
        if on_switch:
            on_switch()

    # ---- 格式库 ----
    def build_library_view(self) -> ft.Control:
        search = ft.TextField(
            hint_text="搜索格式库(pc / png / zip / elf …)",
            on_change=self._on_search, dense=True, border_radius=8,
            prefix_icon=ft.Icons.SEARCH, text_size=13, content_padding=10)
        items: list[ft.Control] = []

        samples = self.list_samples()
        if samples:
            sample_tiles = [
                ft.ListTile(
                    leading=ft.Icon(ft.Icons.FOLDER_SPECIAL,
                                    color="#e8c268", size=20),
                    title=ft.Text(name, size=13, font_family=MONO),
                    subtitle=ft.Text(f"示例文件 · {size} B", size=11, color=C_DIM),
                    on_click=lambda e, n=name: self._load_sample(n),
                    dense=True)
                for name, size in samples]
            items.append(ft.ExpansionTile(
                title=ft.Text("示例文件", size=14, weight=ft.FontWeight.BOLD),
                controls=sample_tiles, maintain_state=True, icon_color=C_ACCENT))

        cats: dict[str, list] = {}
        for rel, size in self.list_formats():
            cats.setdefault(rel.split("/", 1)[0], []).append((rel, size))
        for cat in sorted(cats):
            tiles = [
                ft.ListTile(
                    leading=ft.Icon(ft.Icons.INSERT_DRIVE_FILE_OUTLINED,
                                    color=C_ACCENT, size=18),
                    title=ft.Text(rel, size=12.5, font_family=MONO, no_wrap=True),
                    trailing=ft.Text(f"{size // 1024 or 1}K", size=10, color=C_DIM),
                    on_click=lambda e, r=rel: self._load_format(r),
                    dense=True)
                for rel, size in cats[cat]]
            items.append(ft.ExpansionTile(
                title=ft.Text(f"{cat} ({len(tiles)})", size=14,
                              weight=ft.FontWeight.BOLD),
                controls=tiles, maintain_state=True, icon_color=C_ACCENT))

        header = ft.Container(ft.Column([
            ft.Text("内置格式库", size=16, weight=ft.FontWeight.BOLD),
            ft.Text(f"来自 kaitai_struct_formats(共 {len(self.list_formats())} 个)",
                    size=11, color=C_DIM),
        ], spacing=2), padding=12)
        return ft.Column([header, search,
                          ft.ListView(items, expand=True, spacing=2)],
                        spacing=8, expand=True)

    def _on_search(self, e):
        self._filter = (e.data or "").strip().lower()
        rebuilt = self.build_library_view()
        self._swap_view(self.lib_view, rebuilt, "lib_view")

    def _swap_view(self, old, new, attr):
        """把旧视图控件替换为新构建的(保持显隐状态)。"""
        setattr(self, attr, new)
        parent = old.parent
        new.expand = old.expand
        new.visible = old.visible
        if parent is not None:
            ctrl_list = parent.controls
            i = ctrl_list.index(old)
            ctrl_list[i] = new
        upd = self.ui.get("update")
        if upd:
            upd()

    def _load_format(self, rel: str):
        p = FORMATS_DIR / rel
        try:
            self.ksy_text = p.read_text(encoding="utf-8")
        except Exception as e:
            toast = self.ui.get("toast")
            if toast:
                toast(f"读取失败: {e}")
            return
        self.edit_view = None  # 标记:编辑器内容需刷新
        self._refresh_editor_text()
        toast = self.ui.get("toast")
        if toast:
            toast(f"已加载 {rel},切到「定义」编辑,再 ▶ 解析")
        sw = self.ui.get("goto_tab")
        if sw:
            sw(1)

    def _load_sample(self, name: str):
        p = SAMPLES_DIR / name
        try:
            self.data = p.read_bytes()
            self.data_name = name
        except Exception as e:
            toast = self.ui.get("toast")
            if toast:
                toast(f"读取失败: {e}")
            return
        self._refresh_editor_info()
        toast = self.ui.get("toast")
        if toast:
            toast(f"已加载数据 {name}({len(self.data)} B)")
        self.ensure_hex_rows(HEX_CHUNK_ROWS * HEX_ROW_BYTES)
        self.refresh_hex_colors()
        upd = self.ui.get("update")
        if upd:
            upd()

    def _refresh_editor_text(self):
        ev = getattr(self, "edit_view", None)
        tf = getattr(self, "_ksy_field", None)
        if tf is not None:
            tf.value = self.ksy_text
        upd = self.ui.get("update")
        if upd:
            upd()

    def _refresh_editor_info(self):
        lab = getattr(self, "_data_label", None)
        if lab is not None:
            if self.data is None:
                lab.value = "数据:未加载"
            else:
                lab.value = f"数据:{self.data_name}({len(self.data)} 字节)"
        upd = self.ui.get("update")
        if upd:
            upd()

    # ---- 编辑器 ----
    def build_editor_view(self) -> ft.Control:
        self._data_label = ft.Text(
            "数据:未加载" if self.data is None else
            f"数据:{self.data_name}({len(self.data)} 字节)",
            size=12, color=C_DIM)
        self._ksy_field = ft.TextField(
            value=self.ksy_text, multiline=True, min_lines=1, expand=True,
            text_size=12.5, content_padding=10,
            text_style=ft.TextStyle(font_family=MONO, size=12.5),
            border_color="#2a3444", border_radius=8, cursor_color=C_ACCENT,
            on_change=self._on_ksy_change, expand_loose=False)
        bar = ft.Row([
            ft.FilledButton("▶ 解析", icon=ft.Icons.PLAY_ARROW,
                            on_click=lambda e: self.ui.get("parse", lambda *_: None)()),
            self._data_label,
        ], spacing=10, wrap=False)
        return ft.Column([
            ft.Container(bar, padding=ft.Padding(10, 8, 10, 0)),
            ft.Container(self._ksy_field, expand=True,
                         padding=ft.Padding(10, 8, 10, 10)),
        ], spacing=0, expand=True)

    def _on_ksy_change(self, e):
        self.ksy_text = e.data or ""

    # ---- 解析树 ----
    def build_tree_view(self) -> ft.Control:
        status_color = C_OK if self.parse_err is None else C_ERR
        if self.root is None and self.parse_err is None:
            status = "未解析:加载数据后点 ▶ 解析"
            status_color = C_DIM
        elif self.parse_err:
            status = f"⚠ {self.parse_err}"
        else:
            n = self._count_nodes(self.root)
            status = f"✔ 解析成功,共 {n} 个节点"

        bar = ft.Row([
            ft.IconButton(ft.Icons.REFRESH, tooltip="重新解析", icon_size=20,
                          on_click=lambda e: self.ui.get("parse", lambda *_: None)()),
            ft.IconButton(ft.Icons.CODE, tooltip="导出 JSON 到剪贴板",
                          icon_size=20, on_click=lambda e: self.ui.get("export", lambda *_: None)()),
            ft.Container(ft.Text(status, size=12, color=status_color,
                                 expand=True, overflow=ft.TextOverflow.ELLIPSIS),
                         alignment=ft.Alignment(-1, 0)),
        ], spacing=4)

        tiles: list[ft.Control] = []
        if self.root is not None:
            for c in self.root.children:
                tiles.append(self._node_tile(c, depth=0))
        if not tiles:
            tiles = [ft.Container(ft.Text("暂无解析结果", color=C_DIM, size=13),
                                  padding=16)]
        return ft.Column([ft.Container(bar, padding=ft.Padding(6, 4, 6, 0)),
                          ft.ListView(tiles, expand=True, spacing=1)],
                        spacing=4, expand=True)

    @staticmethod
    def _count_nodes(n) -> int:
        cnt = 1
        for c in n.children:
            cnt += KaitaiApp._count_nodes(c)
        return cnt

    _KIND_ICON = {
        "struct": ft.Icons.ACCOUNT_TREE_OUTLINED,
        "array": ft.Icons.LIST,
        "bytes": ft.Icons.DATA_OBJECT,
        "scalar": ft.Icons.TAG,
        "str": ft.Icons.TEXT_FIELDS,
        "value": ft.Icons.CALCULATE,
        "skip": ft.Icons.REMOVE_CIRCLE_OUTLINE,
    }

    def _node_tile(self, node, depth: int = 0) -> ft.Control:
        icon = self._KIND_ICON.get(node.kind, ft.Icons.TAG)
        color = C_ERR if node.error else (C_ACCENT if node.is_instance else C_DIM)
        sub_bits = [node.type_label] if node.type_label else []
        if node.enum_label:
            sub_bits.append(f"枚举:{node.enum_label}")
        sub_bits.append(node.display_value())
        if node.start is not None:
            sub_bits.append(f"@0x{node.start:x} +{node.size()}B")
        sub = " · ".join(b for b in sub_bits if b)

        title = ft.Row([
            ft.Text(node.id, size=13.5, weight=ft.FontWeight.W_600,
                    font_family=MONO, color=C_ERR if node.error else None,
                    no_wrap=True, overflow=ft.TextOverflow.ELLIPSIS),
        ], spacing=4)

        if node.kind in ("struct", "array"):
            tile = ft.ExpansionTile(
                leading=ft.Icon(icon, size=16, color=color),
                title=title,
                subtitle=ft.Text(sub, size=10.5, color=C_DIM, max_lines=2,
                                 overflow=ft.TextOverflow.ELLIPSIS),
                controls=[],
                maintain_state=True, icon_color=C_ACCENT,
                on_change=lambda e, n=node, t=None: self._on_tile_toggle(n))
            tile.data = node
            self._remember_tile(node, tile)
            return tile
        leaf = ft.ListTile(
            leading=ft.Icon(icon, size=16, color=color),
            title=ft.Text(node.id, size=13.5, weight=ft.FontWeight.W_600,
                          font_family=MONO, no_wrap=True),
            subtitle=ft.Text(sub, size=10.5, color=C_DIM, max_lines=2,
                             overflow=ft.TextOverflow.ELLIPSIS),
            dense=True, on_click=lambda e, n=node: self.select(n),
            on_long_press=lambda e, n=node: self.select(n),
            content_padding=ft.Padding(12, 0, 8, 0))
        self._remember_tile(node, leaf)
        return leaf

    def _remember_tile(self, node, ctrl):
        if not hasattr(self, "_tiles"):
            self._tiles = {}
        self._tiles[id(node)] = ctrl

    def _on_tile_toggle(self, node):
        """首次展开时填充子节点,并同步选中(联动 hex)。"""
        tile = self._tiles.get(id(node))
        if tile is None:
            return
        if id(node) not in self._tree_built:
            self._tree_built.add(id(node))
            tile.controls = [self._node_tile(c) for c in node.children]
            upd = self.ui.get("update")
            if upd:
                upd()
        self.select(node)

    # ---- Hex ----
    def build_hex_view(self) -> ft.Control:
        self._hex_info = ft.Text(self._hex_info_text(), size=11.5, color=C_DIM,
                                 no_wrap=True, overflow=ft.TextOverflow.ELLIPSIS,
                                 expand=True)
        self._jump_field = ft.TextField(
            hint_text="跳转 offset(如 0x2a)", dense=True, text_size=12,
            border_radius=8, content_padding=ft.Padding(10, 4, 10, 4),
            width=200, on_submit=self._on_jump, cursor_color=C_ACCENT)
        self.ensure_hex_rows(HEX_CHUNK_ROWS * HEX_ROW_BYTES)
        self._hex_list = ft.ListView(
            [r["c"] for r in self._hex_rows], spacing=0, padding=0,
            expand=True, on_scroll=self._on_hex_scroll)
        bar = ft.Row([self._hex_info, self._jump_field], spacing=8)
        return ft.Column([
            ft.Container(bar, padding=ft.Padding(10, 6, 10, 6)),
            self._hex_list,
        ], spacing=0, expand=True)

    def _hex_info_text(self):
        if self.data is None:
            return "未加载数据"
        s = f"{self.data_name} · {len(self.data)} B · 显示 0x0-0x{self._hex_shown:x}"
        if self.selected is not None and self.selected.start is not None:
            s += f" · 选中:{self.selected.id} [0x{self.selected.start:x},0x{self.selected.end:x})"
        if len(self.data) > self._hex_shown:
            s += "(滚动加载更多)"
        return s

    def _on_hex_scroll(self, e):
        # 接近底部 -> 追加一批
        try:
            if (e.max_scroll_extent - e.pixels) < 700 and \
                    self._hex_shown < len(self.data or b""):
                if self.ensure_hex_rows(self._hex_shown + HEX_CHUNK_ROWS * HEX_ROW_BYTES):
                    self._hex_list.controls = [r["c"] for r in self._hex_rows]
                    self._hex_info.value = self._hex_info_text()
                    upd = self.ui.get("update")
                    if upd:
                        upd()
        except Exception:
            pass

    def _on_jump(self, e):
        s = (self._jump_field.value or "").strip().lower()
        if not s:
            return
        try:
            off = int(s, 16) if s.startswith("0x") else int(s, 0)
        except ValueError:
            toast = self.ui.get("toast")
            if toast:
                toast(f"无法解析 offset: {s}")
            return
        if self.data is None or off >= len(self.data):
            toast = self.ui.get("toast")
            if toast:
                toast("offset 超出数据范围")
            return
        if off > self._hex_shown:
            self.ensure_hex_rows(off + HEX_CHUNK_ROWS * HEX_ROW_BYTES)
            self._hex_list.controls = [r["c"] for r in self._hex_rows]
        self.select(self._node_at(off) or self.selected, scroll=True)
        self.ui.get("scroll_hex", lambda *_: None)(off // HEX_ROW_BYTES)

    def scroll_hex_to_row(self, row: int):
        self.ui.get("scroll_hex", lambda *_: None)(row)

    # ---- 树重建 / hex 重建(解析后调用) ----
    def rebuild_views(self):
        if getattr(self, "tree_view", None) is None:
            # 视图尚未构建(如仅做无头解析):下次 build_layout 自然生效
            return
        new_tree = self.build_tree_view()
        self._swap_view(self.tree_view, new_tree, "tree_view")
        self._hex_rows = []
        self.ensure_hex_rows(max(HEX_CHUNK_ROWS * HEX_ROW_BYTES,
                                 self._hex_shown))
        new_hex = self.build_hex_view()
        # 保留已加载进度
        self._swap_view(self.hex_view, new_hex, "hex_view")
        self.refresh_hex_colors()

    # ---- 选择器装填 ----
    def load_file_bytes(self, name: str, data: bytes):
        self.data = data
        self.data_name = name or "未命名"
        self.root = None
        self.parse_err = None
        self.selected = None
        self._sel_rows = None
        self._hex_rows = []
        self.ensure_hex_rows(HEX_CHUNK_ROWS * HEX_ROW_BYTES)
        self._refresh_editor_info()
        self.rebuild_views()
        toast = self.ui.get("toast")
        if toast:
            toast(f"已加载 {self.data_name}({len(data)} 字节),点 ▶ 解析")
        sw = self.ui.get("goto_tab")
        if sw:
            sw(1)

    def export_json(self) -> str | None:
        if self.root is None:
            return None
        payload = {
            "file": self.data_name,
            "size": len(self.data or b""),
            "parse_error": self.parse_err,
            "tree": node_to_dict(self.root),
        }
        return json.dumps(payload, ensure_ascii=False, indent=1)


# ==========================================================================
# Flet 绑定层
# ==========================================================================

def main(page: ft.Page):
    page.title = "Kaitai IDE Mobile"
    page.bgcolor = C_PANEL
    page.padding = 0
    page.theme_mode = ft.ThemeMode.DARK
    page.theme = ft.Theme(color_scheme_seed=ft.Colors.BLUE_400,
                          font_family="Roboto")

    app = KaitaiApp()
    state = {"tab": 0, "wide": None}

    # ---- 服务 ----
    picker = ft.FilePicker()
    clipboard = ft.Clipboard()
    page.services.append(picker)
    page.services.append(clipboard)

    def toast(msg: str):
        try:
            page.show_dialog(ft.SnackBar(ft.Text(msg, size=13), duration=2500))
        except Exception:
            pass

    async def open_file(e):
        try:
            files = await picker.pick_files(dialog_title="打开二进制 / .ksy 文件",
                                            with_data=True, allow_multiple=False)
        except Exception as ex:
            toast(f"文件选择器不可用: {ex}")
            return
        if not files:
            return
        f = files[0]
        data = getattr(f, "bytes", None)
        path = getattr(f, "path", None) or ""
        name = getattr(f, "name", None) or (Path(path).name if path else "文件")
        if data is None and path and Path(path).exists():
            data = Path(path).read_bytes()
        if data is None:
            toast("未能读取文件内容")
            return
        if str(name).lower().endswith((".ksy", ".yaml", ".yml")):
            app.ksy_text = data.decode("utf-8", "replace")
            app._refresh_editor_text()
            toast(f"已载入 .ksy:{name}")
        else:
            await asyncio.to_thread(app.load_file_bytes, str(name), data)

    async def do_parse(e=None):
        toast("解析中…")
        await asyncio.to_thread(app.do_parse)
        app.rebuild_views()
        wide = (page.width or 0) >= 900
        if wide != state["wide"]:
            _apply_layout()
        elif not wide:
            _goto_tab(2)                # 手机上解析完自动跳到解析树
        else:
            page.update()
        if app.parse_err:
            toast(f"解析失败:{app.parse_err}")
        else:
            toast("解析完成 ✔")

    async def do_export(e=None):
        payload = app.export_json()
        if payload is None:
            toast("还没有解析结果")
            return
        try:
            await clipboard.set(payload)
            toast(f"已复制 JSON({len(payload)} 字符)到剪贴板")
        except Exception as ex:
            toast(f"复制失败:{ex};JSON 长度 {len(payload)}")

    # ---- UI 回调 ----
    app.ui.update({
        "toast": toast,
        "update": page.update,
        "parse": lambda e=None: page.run_task(do_parse) if hasattr(page, "run_task") else asyncio.ensure_future(do_parse()),
        "export": lambda e=None: asyncio.ensure_future(do_export()) if not hasattr(page, "run_task") else page.run_task(do_export()),
        "scroll_hex": lambda row: _scroll_hex(row),
        "show_node_info": lambda n: _show_node_info(n),
        "goto_tab": lambda i: _goto_tab(i),
        "after_switch_tab": lambda: page.update(),
    })

    def _scroll_hex(row: int):
        try:
            app._hex_list.scroll_to(offset=row * HEX_ROW_H, duration=150)
            page.update()
        except Exception:
            pass

    def _show_node_info(node):
        try:
            app._hex_info.value = app._hex_info_text()
            page.update()
        except Exception:
            pass

    def _goto_tab(i: int):
        if not state["wide"]:
            app.switch_tab(i)
            nb.selected_index = i
            page.update()

    # ---- 布局 ----
    nav = ft.NavigationBar(
        destinations=[
            ft.NavigationBarDestination(icon=ft.Icons.FOLDER_OPEN_OUTLINED,
                                        selected_icon=ft.Icons.FOLDER_OPEN,
                                        label="格式库"),
            ft.NavigationBarDestination(icon=ft.Icons.EDIT_NOTE_OUTLINED,
                                        selected_icon=ft.Icons.EDIT_NOTE,
                                        label="定义"),
            ft.NavigationBarDestination(icon=ft.Icons.ACCOUNT_TREE_OUTLINED,
                                        selected_icon=ft.Icons.ACCOUNT_TREE,
                                        label="解析树"),
            ft.NavigationBarDestination(icon=ft.Icons.GRID_ON_OUTLINED,
                                        selected_icon=ft.Icons.GRID_ON,
                                        label="Hex"),
        ],
        selected_index=0,
        on_change=_on_nav,
        bgcolor=C_BAR,
    )
    page.navigation_bar = nav

    def _on_nav(e):
        try:
            idx = e.data if isinstance(e.data, int) else int(e.data)
        except (TypeError, ValueError):
            idx = getattr(e.control, "selected_index", 0) or 0
        state["tab"] = idx
        if not state["wide"]:
            app.switch_tab(idx)
            page.update()

    def _apply_layout(force=False):
        w = page.width or 0
        wide = w >= 900
        if force or wide != state["wide"]:
            state["wide"] = wide
            page.navigation_bar = None if wide else nav
            page.controls.clear()
            page.controls.append(app.build_layout(wide))
            page.update()

    def _on_resize(e):
        _apply_layout()

    page.on_resize = _on_resize

    page.appbar = ft.AppBar(
        title=ft.Text("Kaitai IDE Mobile", size=16, weight=ft.FontWeight.BOLD),
        bgcolor=C_BAR, center_title=False,
        actions=[
            ft.IconButton(ft.Icons.FOLDER_OPEN, tooltip="打开文件",
                          on_click=lambda e: asyncio.ensure_future(open_file(e))
                          if not hasattr(page, "run_task") else page.run_task(open_file(e))),
            ft.IconButton(ft.Icons.PLAY_ARROW, tooltip="解析",
                          on_click=lambda e: app.ui["parse"](e)),
        ],
    )

    _apply_layout(force=True)
    toast("就绪:先选「格式库」加载格式与示例,或 📂 打开本地文件")


if __name__ == "__main__":
    ft.run(main)
