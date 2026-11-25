# Kaitai IDE Mobile

仿照 [kaitai_struct_webide](https://github.com/kaitai-io/kaitai_struct_webide) 的
**纯 Flutter 安卓应用**:编辑 `.ksy`、加载二进制、实时解析,以
「解析树 + Hex 对照」查看,内置官方格式库(192 个 .ksy)。

- APK 体积 ~55MB(仅 arm64-v8a),启动即原生,无 Python 运行时
- 解析引擎为**纯 Dart 解释执行器**(`lib/engine/`,可脱离 Flutter 单测)
- 格式库/示例走 Flutter assets;状态持久化用 `shared_preferences`

## 功能

| 页面 | 能力 |
|---|---|
| 格式库 | 分类浏览 + 搜索全部 192 个官方格式;一键加载示例(sample_raw.pcap / sample_eth.pcap / demo_custom.bin) |
| 定义 | .ksy 等宽编辑器;解析按钮;数据信息 |
| 解析树 | 懒加载树、枚举标签、偏移/大小、错误节点保留部分树、导出 JSON 到剪贴板 |
| Hex | 字节级选区高亮、点击反查所属节点、随树选择自动滚动、offset 跳转 |

引擎支持:动态端序 switch、枚举(含表达式内 `scope::label`)、位域 b1..b64、
参数化类型 `protocol_body(protocol)`、跨文件 imports、instances(pos/value)、
repeat eos/expr/until、contents/valid 校验、zlib、C 风格三元与整数除法。
限制:无 calc-type / 多 IO 流 / 自定义 process / 代码生成。

## 开发

```bash
flutter create --platforms=android --project-name kaitai_ide_mobile .   # 生成平台目录(不入库)
flutter pub get
flutter analyze
flutter test test/engine_test.dart     # 引擎回归(纯 Dart,无需模拟器)
flutter run                            # 桌面/设备调试
flutter build apk --release --target-platform android-arm64
```

## 发版

推 `v*` 标签 → GitHub Actions 自动:analyze → 引擎测试 → 构建 arm64 APK →
创建 Release 并附上 APK(工作流见 `.github/workflows/build-apk.yml`)。

```bash
git tag v0.2.0 && git push origin v0.2.0
```

## 结构

```
lib/engine/         纯 Dart .ksy 解释引擎(expr 表达式解析器 / node / ksy_engine)
lib/                UI(格式库 / 编辑 / 解析树 / Hex)+ 状态中心
assets/formats/     官方格式库快照(kaitai_struct_formats)
assets/samples/     演示二进制(tools/gen_samples.py 可再生)
test/               引擎回归测试
tools/              资产索引/样本生成脚本
reference/          早期 Flet+Python 原型(留档,可对照语义)
```
