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

## 确认代码 → 发布版本(标准流程)

### 0. 版本号三处同步(最容易漏)

`pubspec.yaml`、`lib/version.dart`、git 标签名三者必须一致:

```bash
V=0.2.6; N=8        # 版本号 与 构建号(每次发布 +1)
sed -i "s/^version: .*/version: $V+$N/" pubspec.yaml
sed -i "s/const String appVersion = '.*';/const String appVersion = '$V';/" lib/version.dart
sed -i "s/const String appBuild = '.*';/const String appBuild = '$N';/" lib/version.dart
grep -E "^version" pubspec.yaml && cat lib/version.dart   # 核对
```

### 1. 确认代码

```bash
flutter analyze                      # 0 error 才继续(warning 不阻断)
flutter test test/engine_test.dart   # 引擎 6 项全绿
```

本地没装 Flutter 时可跳过,直接靠 CI 兜底(push 后看 Actions)。

### 2. 提交推送

```bash
git add -A
git commit -m "feat: 本次改动摘要"
git push origin main
```

### 3. 打标签触发发布

```bash
git tag vX.Y.Z
git push origin vX.Y.Z
```

推 `v*` 标签 → CI 自动执行:analyze → 引擎测试 → 构建 arm64 APK →
创建 Release 并附上 APK(工作流:`.github/workflows/build-apk.yml`)。

构建失败需要重发时,修复后**删除并重打**标签:

```bash
git tag -f vX.Y.Z && git push -f origin vX.Y.Z
```

### 4. 确认 CI 结果

网页:仓库 **Actions** 页 → 最新 "Build APK" run → 绿勾后去 **Releases** 看资产。

命令行(二选一):

```bash
gh run list --workflow build-apk.yml --limit 3 && gh run watch
```

```bash
# 纯 curl(token 需 Actions:read)
curl -s -H "Authorization: Bearer $GH_TOKEN" \
  "https://api.github.com/repos/horatiomei/kaitai_mobile_ide/actions/runs?per_page=1" \
  | python3 -c "import json,sys; r=json.load(sys.stdin)['workflow_runs'][0]; \
print(r['head_sha'][:7], r['status'], r['conclusion'])"
```

失败时:点开 run → 失败 job → 日志;按报错修复后回到第 2 步,再重打标签(第 3 步)。

### 5. 安装前验收

- Release 页 APK 体积应在 ~19MB(异常小说明资产没打包进去)
- 手机安装后,标题栏下方应显示 `vX.Y.Z (N)`
- 三个示例自检:`sample_raw.pcap` / `sample_eth.pcap` 解析出
  pcap→ethernet→IPv4→UDP 树;`demo_custom.bin` 出枚举 + 浮点读数
- 「定义」页的 `schema:xxx` 应随示例自动切换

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
