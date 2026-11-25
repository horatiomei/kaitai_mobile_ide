# Kaitai IDE Mobile

仿照 [kaitai_struct_webide](https://github.com/kaitai-io/kaitai_struct_webide) 的
**Flet 安卓应用**:在手机上编辑 `.ksy`、加载二进制、实时解析并以
「解析树 + Hex 对照」查看,内置官方格式库。

## 功能对照 WebIDE

| WebIDE | 本应用 |
|---|---|
| Ace 编辑器写 .ksy | 「定义」页等宽编辑器 |
| 浏览器内编译 kaitai-struct-compiler | 纯 Python 解释执行引擎 `ksy_engine.py` |
| 左侧格式树 / GitHub 格式库 | 「格式库」页:内置 192 个官方 .ksy + 搜索 |
| 解析树(TabularData) | 「解析树」页:懒加载树、枚举标签、偏移/大小 |
| HexViewer 联动 | 「Hex」页:行点击、选区高亮、自动滚动、offset 跳转 |
| Export JSON | 「解析树」页 ⤓:JSON 复制到剪贴板 |
| 桌面多栏布局 | 窄屏底部 4 tab;宽屏(≥900dp)三栏同屏 |

内置示例:打开 `sample_raw.pcap` / `sample_eth.pcap`,配合默认编辑器内容或格式库中的
`network/pcap.ksy` 即可体验 **pcap → ethernet/IPv4 → UDP → 载荷** 的完整解析链
(协议体路由 `protocol_body(protocol)` 参数化类型、动态端序 switch、枚举均已支持)。

## 运行

```bash
pip install -r requirements.txt
python3 main.py            # 桌面窗口
flet run                   # 等价
```

### 手机预览(无需 Android SDK)

电脑与手机连同一 Wi-Fi:

```bash
flet run --android         # 手机装 Flet App 扫码即可
```

### 打包 APK

**方式一:GitHub Actions 云端打包(推荐,本机无任何环境要求)**

```bash
# 推送到 GitHub 后:
#   Actions 页 -> Build APK -> Run workflow → 下载 artifact 里的 APK
#   或推 v* 标签: git tag v0.1.0 && git push --tags → 自动发布 Release
```
工作流见 `.github/workflows/build-apk.yml`(ubuntu-x64 runner,Flutter 3.47.9)。

**方式二:本地打包**

```bash
./build_android.sh
# 需要 x86_64 Linux 或 macOS + Flutter SDK 3.47.9 + JDK17 + Android SDK
# 注意:ARM64 Linux 上官方无 Flutter 版本(手机/树莓派等),无法本地构建
```

## 测试

```bash
python3 test_engine.py     # 引擎 23 项断言(demo/pcap/udp/截断/JSON)
python3 test_ui_smoke.py   # UI 无头冒烟 24 项(布局/解析/选中/高亮/导出)
```

## 引擎支持的 .ksy 特性

- `meta`: id / endian(常量与 **switch-on/cases 动态端序**)/ imports(跨文件)
- 字段类型:`u1..u8` `s1..s8` `f4/f8`(含 `u2le/u4be` 后缀)、`bytes`(size /
  size-eos / contents / **process: zlib**)、`str` / `strz`(encoding/terminator)、
  **位级类型 `b1..b64`**(大端位序)
- 数组:`repeat: eos / expr / until`(until 表达式可用 `_`)
- `if` 条件、`enum` 标签、`valid.eq` 校验
- 字段级 / 类型级 `switch-on/cases`(无匹配回退原始字节)
- `instances`:pos+type(+size)惰性实例、`value` 计算实例(seq 中亦可即时引用)
- **参数化类型** `protocol_body(protocol)`(顶层 `params:`)
- 表达式:字段引用、`_root`/`_parent`、C 风格三元 `?:`、整数除法 `/` 按 C 语义、
  枚举字面量 `enum_scope::label`、白名单内建(len/int/str/min/max/abs/round)

### 已知限制

- 不支持 `param`(旧式)、自定义 `process`、多 IO 流、`calc-type`、字节对齐 bitEnd 类高级特性
- 表达式为受限求值(无任意代码执行);Hex 视图最多展示前 1MB(滚动增量加载)
- 重启后不保留上次状态(如需持久化可扩展 `.settings.json`)

## 目录结构

```
main.py            Flet UI(flet 1.1.3)
ksy_engine.py      .ksy 解释执行引擎(无 UI 依赖)
formats/           官方格式库快照(kaitai_struct_formats)
samples/           演示二进制 + 生成脚本(gen_samples.py)
test_engine.py     引擎回归测试
test_ui_smoke.py   UI 无头冒烟测试
build_android.sh   APK 打包脚本
```
