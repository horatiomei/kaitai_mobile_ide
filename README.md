# Kaitai IDE Mobile

> **本分支 `kotlin-compose`:Kotlin + Jetpack Compose 原生重写。**
> 功能/界面/使用逻辑与 main 分支(Flutter 版)对齐;CI 构建见
> `.github/workflows/build-apk.yml`(Gradle 直跑,引擎测试先于构建)。
> main 分支保留 Flutter 实现与历史 release。

仿照 [kaitai_struct_webide](https://github.com/kaitai-io/kaitai_struct_webide) 的
**纯 Kotlin/Compose 安卓应用**:编辑 `.ksy`、加载二进制、实时解析,以
「解析树 + Hex 对照」查看,内置官方格式库(192 个 .ksy)。

- APK 体积 ~19MB(仅 arm64-v8a),启动即原生,无 Python 运行时
- 解析引擎为**纯 Dart 解释执行器**(`lib/engine/`,可脱离 Flutter 单测)
- 大文件支持:>50MB 自动切换文件窗口读,**1GB 级文件可加载与 Hex 跳转**
- 格式库/示例走 Flutter assets(bundle);状态持久化用 `shared_preferences`

## 功能

三个页面(窄屏底部导航;宽屏 ≥900dp 三栏同屏):

| 页面 | 能力 |
|---|---|
| 文件 | **示例文件**(自带配对 schema)、**最近打开**(大文件免重选)、**官方格式库** (192,分类折叠)、**自定义格式库**(存 /sdcard/KaitaiIDE,➕ 手机添加 / 🌐 URL 导入 / 删除);搜索平铺命中项 |
| 定义 | .ksy 编辑器:**语法高亮**(配色随主题)、**自动补全**(键/类型/取值/当前 schema 的类型名)、**保存**(💾 到自定义库,来源感知+脏标记)、当前 schema 显示、**魔数识别**(数据与 schema 不符时一键「载入 PCAP 格式」) |
| 解析 | 上半**解析树**(懒加载、枚举标签、偏移/大小、错误保留部分树、**树过滤搜索**、长按菜单:复制值/hex/子树 JSON/跳 Hex、JSON 复制或存文件),下半 **Hex**(字节级高亮、点击反查节点、offset 跳转、**HEX/文本搜索**),**中间分割条可拖动调比例**(记忆位置) |

引擎支持:动态端序 switch、枚举(含表达式内 `scope::label`)、位域 b1..b64、
参数化类型 `protocol_body(protocol)`、跨文件 imports、instances(pos/value)、
repeat eos/expr/until、contents/valid 校验、zlib、C 风格三元与整数除法、
**惰性数组**(eos/until/大计数按需解析)。

大文件策略:≤50MB 进内存;>50MB 走 `FileSource`(RandomAccessFile + 256KB
窗口缓存);>16MB 的字节字段仅驻留头部并标注「截断」;Hex 视图上限 64MB
(超出用跳转框直达)。

惰性数组:`repeat: eos/until` 与超阈值的 `repeat-expr` 数组**按需解析**——
解析只做首批(20 个),解析树中点「加载更多」续载 50 个,1GB 级 pcap
无需全树展开即可逐包查看;表达式引用数组时取已解析部分。

主题:标题栏 🎨 选择,5 套预设(深空/石墨/森野/暖夜/日间),
界面元素与语法高亮配色联动,选择持久化。数据驱动实现,包体增量可忽略。

错误定位:解析错误自动提取字段 id 并给出 .ksy 中的**行号与原文**(定义页一键跳转)。

限制:无 calc-type / 多 IO 流 / 自定义 process / 代码生成;解析为同步执行
(惰性数组已使大文件首屏解析瞬时,真正后台 isolate 化与惰性续载的跨
isolate 架构列入后续版本)。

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
V=0.3.2; N=11       # 版本号 与 构建号(每次发布 +1)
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
lib/engine/         纯 Dart .ksy 解释引擎
  ├─ expr.dart      表达式解析与求值(词法 + 递归下降,受限白名单)
  ├─ source.dart    DataSource 抽象(MemorySource / FileSource 窗口读)
  ├─ node.dart      解析树节点与 JSON 导出
  └─ ksy_engine.dart 解释器主体(模块/import/枚举/位域/参数化类型)
lib/                UI 与状态
  ├─ app_state.dart 状态中心(数据源切换/格式注册表/自定义库/持久化)
  ├─ ksy_highlighter.dart  .ksy 语法高亮(buildTextSpan 覆写)
  ├─ main.dart      应用壳(响应式布局/导航/文件选择)
  └─ pages/         文件 / 定义 / 解析(树+Hex 可拖分栏)
assets/
  ├─ formats/       官方格式库源快照(kaitai_struct_formats)
  ├─ formats_bundle.json  打包产物(tools/gen_bundle.py 由 formats/ 生成)
  └─ samples/       演示二进制 + 配对 schema(tools/gen_samples.py 可再生)
test/               引擎回归测试
tools/              样本与 bundle 生成脚本
reference/          早期 Flet+Python 原型(留档,可对照语义)
```
