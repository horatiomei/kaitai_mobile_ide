#!/usr/bin/env python3
"""UI 无头冒烟测试:不启动 flet 窗口,验证控件树构建与核心交互逻辑。"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import main as m

ok_all = True


def check(name, cond, extra=""):
    global ok_all
    print(f"[{'PASS' if cond else 'FAIL'}] {name} {extra}")
    if not cond:
        ok_all = False


app = m.KaitaiApp()
events = {"scroll": [], "info": [], "tabs": [], "toasts": []}
app.ui.update({
    "update": lambda: None,
    "toast": lambda msg: events["toasts"].append(msg),
    "scroll_hex": lambda row: events["scroll"].append(row),
    "show_node_info": lambda n: events["info"].append(n),
    "goto_tab": lambda i: events["tabs"].append(i),
})

# 1) 布局构建(窄屏)
layout = app.build_layout(wide=False)
check("窄屏布局构建", layout is not None)
check("四个视图就绪", all(v is not None for v in
                          (app.lib_view, app.edit_view, app.tree_view, app.hex_view)))
check("默认显示第 0 个 tab", app.lib_view.visible and not app.hex_view.visible)

# 2) 宽屏布局
layout_w = app.build_layout(wide=True)
check("宽屏三栏布局构建", layout_w is not None)

# 3) 加载示例并解析
data = (m.SAMPLES_DIR / "demo_custom.bin").read_bytes()
app.load_file_bytes("demo_custom.bin", data)
check("数据已加载", app.data == data and len(app._hex_rows) >= 2)
check("hex 行数与文件匹配", len(app._hex_rows) == 2, f"{len(app._hex_rows)}")

app.do_parse()
check("解析无错误", app.parse_err is None, str(app.parse_err))
check("解析树非空", app.root is not None and len(app.root.children) >= 5)

# 4) 选中节点 -> hex 联动
readings = [c for c in app.root.children if c.id == "readings"][0]
app.select(readings)
check("选中 readings", app.selected is readings)
check("hex 高亮行设置", app._sel_rows is not None)
check("scroll_hex 回调触发", len(events["scroll"]) >= 1)
row_hit = [r for r in app._hex_rows if app._row_bg(r["off"]) is not None]
check("有行被高亮", len(row_hit) >= 1)

# 5) 深层节点选择(reading[0].value)
r0 = readings.children[0]
v0 = r0.children[1]
app.select(v0)
check("选中标量 value", abs(app.selected.value - 25.5) < 1e-6)
check("高亮覆盖 [9,13)", app._sel_rows == (0, 16), str(app._sel_rows))

# 6) hex 行点击
app.on_hex_row_click(0)
check("行点击不崩溃", True)

# 7) JSON 导出
payload = app.export_json()
check("导出 JSON", payload is not None and "readings" in payload and "25.5" in payload)

# 8) 截断数据错误路径
app.load_file_bytes("bad.bin", data[:5])
app.do_parse()
check("截断数据:报错可见", app.parse_err is not None and "不足" in app.parse_err)
tree_status_text = app.build_tree_view()
check("错误态树视图可构建", tree_status_text is not None)

# 9) 格式库列表与过滤
app._filter = ""
n_all = len(app.list_formats())
app._filter = "network/pcap"
n_filtered = len(app.list_formats())
check("格式库全量>150", n_all > 150, str(n_all))
check("过滤 pcap 命中", n_filtered >= 1, str(n_filtered))
lib = app.build_library_view()
check("格式库视图构建", lib is not None)

# 10) 懒加载扩容
big = m.KaitaiApp()
big.ui.update(app.ui)
big.load_file_bytes("big.bin", bytes(range(256)) * 300)  # 76800 B
check("初始 hex 行 256", len(big._hex_rows) == 256, str(len(big._hex_rows)))
added = big.ensure_hex_rows(30000)
check("扩容到覆盖 30000B", len(big._hex_rows) >= 1875, str(len(big._hex_rows)))

# 11) 默认编辑器内容 = demo schema
check("默认 ksy 含 demo_custom", "demo_custom" in app.ksy_text)

print()
print("结果:", "全部通过 ✅" if ok_all else "存在失败 ❌")
sys.exit(0 if ok_all else 1)
