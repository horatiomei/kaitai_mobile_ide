# Kaitai IDE Mobile

> **本分支 `kotlin-compose`:Kotlin + Jetpack Compose 原生实现,当前开发线。**
> 功能/界面/使用逻辑与 main 分支(Flutter 版)对齐;main 分支保留 Flutter
> 实现与历史 release。CI 构建:`.github/workflows/build-apk.yml`
> (Gradle 直跑,引擎测试先于构建)。

仿照 [kaitai_struct_webide](https://github.com/kaitai-io/kaitai_struct_webide) 的
**纯 Kotlin/Compose 安卓应用**:编辑 `.ksy`、加载二进制、实时解析,以
「解析树 + Hex 对照」查看,内置官方格式库(192 个 .ksy)。

- APK 体积 ~1.7MB(仅 arm64-v8a,R8 摇树 + minSdk<28 的压缩 dex),无任何脚本运行时
- 系统要求:Android 7.0+(API 24);「所有文件」权限仅 Android 11+ 需要
- 解析引擎为**纯 Kotlin 解释执行器**(`app/.../ide/engine/`,可脱离 Android 单测)
- 大文件支持:>50MB 自动切换文件窗口读,**1GB 级文件可加载与 Hex 跳转**
- 格式库/示例走 assets 注册表(formats_bundle.json);状态持久化用 SharedPreferences

## 开发平台变迁

本项目在四天内经历三次技术栈切换,时间线如下:

### ① Flet 原型(2026-11-25,止于 v0.1.1)

最初用 [Flet](https://flet.dev)(Python → Flutter)快速搭出原型。两条硬伤导致放弃:

- **工具链锁死**:flet 1.1.3 精确锁定 Flutter 3.47.9,而开发环境是手机上的
  ARM64 proot 沙箱,官方无 Linux ARM64 的 Flutter 包,本地无法构建,只能全程
  GitHub Actions 云端打包;
- **运行即崩**:v0.1.1 安装后启动报 `_on_nav UnboundLocalError`,属 Flet
  生成代码的缺陷,不可修。

原型留档在 `reference/`(Flet + Python,可对照早期语义)。v0.1.0–v0.1.1 的
release 已清理。

### ② 纯 Flutter(2026-11-26–27,v0.2.0–v0.6.0,main 分支)

改用纯 Flutter/Dart 完整重写,是功能成型的主线:纯 Dart 解释引擎(表达式从
Python eval 改为词法 + 递归下降)、单一 formats_bundle.json 注册表(修复子目录
资产不打包)、惰性数组(1GB 级 pcap 秒开)、5 套预设主题、/sdcard/KaitaiIDE
共享存储、Hex 搜索、自动补全 dock、长按菜单等。Flutter 终版保留在 main
分支,其历史 release 仍在。

### ③ Kotlin/Compose(2026-11-27 起,v0.7.0+,本分支)

出于对 Flutter 长期维护性的顾虑(工具链体积/演进方向),决定换 Kotlin 原生:

- 引擎全量移植为纯 Kotlin/JVM,8 项单测逐一对照 Dart 版断言;
- UI 以 Compose 重写,三页结构、主题调色板、使用逻辑与 Flutter 版一一对应;
- CI 更薄:Gradle 直跑(引擎测试 → 构建 → Release),无需 manifest 补丁步骤;
- release 开启 R8 后,APK 从 Flutter 版的 ~19MB 降到 **~2.7MB**。

### 版本与分支对应

| 阶段 | 分支 | 版本 | 引擎 |
|---|---|---|---|
| Flet 原型 | main(已清理) | v0.1.0–v0.1.1 | Python/Flet |
| 纯 Flutter | main | v0.2.0–v0.6.0 | 纯 Dart(`lib/engine/`) |
| Kotlin/Compose | **kotlin-compose** | **v0.7.0+** | 纯 Kotlin(`app/.../engine/`) |

### v0.7.x 各版要点

- **v0.7.0** Kotlin/Compose 首发:引擎 8 项单测对照 Dart 版,CI 改 Gradle 直跑
- **v0.7.1** release 开启 R8 摇树:APK 39.8MB → 2.74MB(全量 material-icons 是旧包主因)
- **v0.7.2** 修三页叠压(Compose 页面误作构造值),窄屏切 tab 恢复正常
- **v0.7.3** 修示例配对 ksy 静默失败;Hex 负号/等宽字体;复制十六进制
- **v0.7.4** minSdk 29→24(支持 Android 7.0+;dex 转压缩,包再降至 1.66MB)
- **v0.7.5** 补 `state.init()`(官方库/示例配对/全部持久化恢复生效)、折叠 chevron、
  标题栏重排(常驻「数据 · ksy」小字)、💡 开关挪入定义页、文件页搜索框紧凑化
- **v0.7.6** 解析与 Hex 搜索移入后台协程(Dispatchers.Default):1GB 级文件解析/
  全量搜索不再卡 UI;换数据或重复触发自动取消旧任务,状态回主线程提交
- **v0.7.7** 修官方格式库条目不显示(Composable 返回 lambda 被丢弃,同 v0.7.2 错误族)
- **v0.7.8** FileSource 换 mmap 只读内存映射(>2GB 自动分段):大文件读免系统调用、
  数据不占 JVM 堆、GC 零扫描;新增 FileSource 单测(10 项回归);段缓存加并发同步;
  修惰性数组「加载更多」点击不刷新(原地改树后以 treeRev 驱动重组)
- **v0.8.0** 补齐 legacy 启动图标(Android 7.x 不再显示系统默认机器人,
  自适应图标 v26+ 不变;含圆形变体与 manifest roundIcon)
- **v0.8.1** 解析页 Hex 区新增**选中字节换算**:选中 1–4 字节即显示十进制与
  二进制(按实际位宽、每 4 位分组),BE/LE 一键切换;跳转行输入框与「跳转」按钮右对齐
- **v0.8.2** 解析树:STRUCT/ARRAY 行加展开 chevron,**前两层默认展开**
  (readings→元素→字段开树即见),深层仍手动展开;展开状态 key 防同 id 同起点串扰
- **v0.8.3** 修深层树永远展不开(递归把空过滤列表当结果,Elvis 陷阱,v0.7.0 起潜伏);
  改用**固定签名**(signing/release.keystore.p12 入库),所有版本可覆盖安装,
  不再需要先卸载旧版

## 功能

三个页面(窄屏底部导航;宽屏 ≥900dp 三栏同屏):

| 页面 | 能力 |
|---|---|
| 文件 | **示例文件**(自带配对 schema)、**最近打开**(大文件免重选)、**官方格式库** (192,分类折叠)、**自定义格式库**(存 /sdcard/KaitaiIDE,➕ 手机添加 / 🌐 URL 导入 / 删除);搜索平铺命中项 |
| 定义 | .ksy 编辑器:**语法高亮**(配色随主题)、**自动补全**(键/类型/取值/当前 schema 的类型名;💡 开关在本页信息行右端)、**保存**(💾 到自定义库,来源感知+脏标记)、当前 schema 显示、**魔数识别**(数据与 schema 不符时一键「载入 XX 格式」) |
| 解析 | 上半**解析树**(懒加载、枚举标签、偏移/大小、错误保留部分树、**树过滤搜索**、长按菜单:复制值/hex/子树 JSON/跳 Hex、JSON 复制),下半 **Hex**(等宽字体、字节级选中高亮、点击反查节点、offset 跳转、**HEX/文本搜索**、**选中 1–4 字节的十进制/二进制换算**(BE/LE 可切)),**中间分割条可拖动调比例**(记忆位置) |

引擎支持:动态端序 switch、枚举(含表达式内 `scope::label`)、位域 b1..b64、
参数化类型 `protocol_body(protocol)`、跨文件 imports、instances(pos/value)、
repeat eos/expr/until、contents/valid 校验、zlib、C 风格三元与整数除法、
**惰性数组**(eos/until/大计数按需解析)。

大文件策略:≤50MB 进内存;>50MB 走 `FileSource`(**mmap 只读内存映射**,
数据页由 OS 页缓存管理、不占 JVM 堆、GC 零扫描,>2GB 自动按 1GB 分段);
>16MB 的字节字段仅驻留头部并标注「截断」;Hex 视图上限 64MB
(超出用跳转框直达)。

惰性数组:`repeat: eos/until` 与超阈值的 `repeat-expr` 数组**按需解析**——
解析只做首批(20 个),解析树中点「加载更多」续载 50 个,1GB 级 pcap
无需全树展开即可逐包查看;表达式引用数组时取已解析部分。

主题:标题栏 🎨 选择,5 套预设(深空/石墨/森野/暖夜/日间),
界面元素与语法高亮配色联动,选择持久化。数据驱动实现,包体增量可忽略。

错误定位:解析错误自动提取字段 id 并给出 .ksy 中的**行号与原文**(定义页一键跳转)。

限制:无 calc-type / 多 IO 流 / 自定义 process / 代码生成。解析与 Hex 搜索在
**后台协程执行**(Dispatchers.Default,不卡 UI;换数据自动取消旧任务);
惰性数组续载仍同步(每次 50 个,量可忽略)。>50MB 文件的读路径为 mmap
只读映射,数据不占 JVM 堆;已知边界:**解析进行中删除/替换底层数据文件**
的行为未定义(Android 无 munmap 通道),请等待解析完成后再操作文件。

## 开发

环境:JDK 17 + Android SDK(compileSdk 35)。仓库不带 Gradle wrapper
(CI 用 `gradle/actions/setup-gradle@v4` 装 Gradle 8.10.2),本地装了
Gradle 的话:

```bash
gradle :app:testDebugUnitTest    # 引擎回归(8 项,JVM 单测,无需模拟器)
gradle :app:assembleRelease      # 构建 release APK(debug 签名,直接可装)
```

纯引擎调试甚至不需要 Android SDK:引擎与测试只依赖 kotlin-stdlib +
snakeyaml,可用任意 JVM 编译器独立编译 `engine/` 与 `EngineTest.kt` 运行。

## CI 与发版:两种触发,同一个工作流

`build-apk.yml` 对两种事件执行**相同的步骤**(引擎单测 → 构建 APK),
区别只在最后一步 `Release on tag` 是否执行:

| | 触发方式 | 产物 | 用途 |
|---|---|---|---|
| 只 CI | push `kotlin-compose` 分支;或 Actions 页手动 **Run workflow** | Actions run 底部的 artifact(临时,默认 90 天过期),不进 Releases 页 | 验证编译与测试 |
| 发版 | push `v*` 标签 | **Releases** 页正式 APK(永久,有下载直链) | 交付可安装版本 |

```bash
# 只 CI:推分支即自动跑
git push origin kotlin-compose

# 发版:先按下一节做版本号同步,再打标签
git tag vX.Y.Z && git push origin vX.Y.Z
```

## 下载与安装

- 从仓库 **Releases** 页下载 `kaitai_ide_mobile.apk` 安装(arm64-v8a,约 1.7MB)
- **本仓库为私有**:release 直链在未登录 GitHub 的浏览器里会返回 404——
  先在浏览器/GitHub App 登录,再打开直链或从 Releases 页进入
- 系统要求 Android 7.0+(API 24);「所有文件」权限仅 Android 11+ 使用共享存储时需要
- release 包用 debug 签名,覆盖安装无碍;Flutter 版(main 分支 v0.6.0)与
  Kotlin 版包名相同,可互相覆盖升级

## 确认代码 → 发布版本(标准流程)

### 0. 版本号两处同步(最容易漏)

`app/build.gradle.kts` 与 `app/src/main/java/com/kaitai/ide/Version.kt`
必须一致,并与 git 标签名对应:

```bash
V=0.7.4; N=22       # 版本号 与 构建号(每次发布 +1)
sed -i "s/versionCode = .*/versionCode = $N/; s/versionName = .*/versionName = \"$V\"/" app/build.gradle.kts
sed -i "s/const val appVersion = .*/const val appVersion = \"$V\"/; s/const val appBuild = .*/const val appBuild = \"$N\"/" app/src/main/java/com/kaitai/ide/Version.kt
grep -E "versionCode|versionName" app/build.gradle.kts && cat app/src/main/java/com/kaitai/ide/Version.kt   # 核对
```

> **版本策略**:无特别说明时**只递增末位**(0.8.0 → 0.8.1 → …),每次发布
> versionCode 同步 +1;进入新 minor(如 0.9.0 / 1.0.0)需明确指令。
>
> **签名**:release 由仓库 **Actions Secrets**(MARKOR_KEYSTORE_BASE64 / 密码 /
> 别名,PKCS12)注入签名,CI 构建前解码并自检,**版本间可直接覆盖安装**;
> 仓库内 `signing/release.keystore.p12` 仅作本地兜底,更换密钥需重装一次。

### 1. 确认代码

```bash
gradle :app:testDebugUnitTest      # 引擎 8 项全绿
```

本地没装 Gradle/SDK 时可跳过,直接靠 CI 兜底(push 后看 Actions)。

### 2. 提交推送

```bash
git add -A
git commit -m "feat: 本次改动摘要"
git push origin kotlin-compose
```

### 3. 打标签触发发布

```bash
git tag vX.Y.Z && git push origin vX.Y.Z
```

推 `v*` 标签 → CI 自动执行:引擎单测 → 构建 release APK(R8)→
创建 Release 并附上 `kaitai_ide_mobile.apk`(工作流:`.github/workflows/build-apk.yml`)。

构建失败需要重发时,修复后**删除并重打**标签:

```bash
git tag -f vX.Y.Z && git push -f origin vX.Y.Z
```

### 4. 确认 CI 结果

网页:仓库 **Actions** 页 → 最新 "Build APK (Kotlin)" run → 绿勾后去
**Releases** 看资产。命令行(纯 curl,token 需 Actions:read):

```bash
curl -s -H "Authorization: Bearer $GH_TOKEN" \
  "https://api.github.com/repos/horatiomei/kaitai_mobile_ide/actions/runs?per_page=1" \
  | python3 -c "import json,sys; r=json.load(sys.stdin)['workflow_runs'][0]; \
print(r['head_sha'][:7], r['status'], r['conclusion'])"
```

失败时:点开 run → 失败 job → 日志;按报错修复后回到第 2 步,再重打标签(第 3 步)。

### 5. 安装前验收

- Release 页 APK 体积应在 ~2.7MB(异常大说明 R8 未生效,异常小说明 assets 没打包进去)
- 手机安装后,标题栏下方应显示 `vX.Y.Z (N)`
- 三个示例自检:`sample_raw.pcap` / `sample_eth.pcap` 解析出
  pcap→ethernet→IPv4→UDP 树(定义页自动切到 pcap.ksy);`demo_custom.bin`
  出枚举 + 浮点读数
- 底部导航三页互不叠压、切换正常

## 结构

```
app/                                Android 工程(Gradle KTS,AGP 8.7.3,Kotlin 2.0.21)
  ├─ src/main/java/com/kaitai/ide/
  │   ├─ engine/          纯 Kotlin .ksy 解释引擎
  │   │   ├─ Expr.kt      表达式解析与求值(词法 + 递归下降,受限白名单)
  │   │   ├─ Source.kt    DataSource 抽象(MemorySource / FileSource 窗口读)
  │   │   ├─ Node.kt      解析树节点与 JSON 导出
  │   │   └─ KsyEngine.kt 解释器主体(模块/import/枚举/位域/参数化类型/惰性数组)
  │   ├─ ui/              解析页(ParsePage)/ 定义页(EditorPage)
  │   ├─ MainActivity.kt  应用壳(Shell/文件页/对话框/导航)
  │   ├─ AppState.kt      状态中心(数据源/格式注册表/自定义库/搜索/持久化)
  │   ├─ Themes.kt        5 套预设主题(界面 + 高亮调色板)
  │   ├─ KsyHighlight.kt  .ksy 语法高亮(VisualTransformation)
  │   └─ Version.kt       版本号(与 build.gradle.kts 同步)
  ├─ src/test/            EngineTest.kt(引擎回归,8 项,JVM 单测)
  ├─ src/main/assets/     formats_bundle.json(打包产物)+ samples/
  └─ proguard-rules.pro   R8 规则(保留 snakeyaml)
formats/                  官方格式库源快照(kaitai_struct_formats)
tools/                    gen_bundle.py / gen_samples.py(生成 assets,改 formats/ 后需重跑);gen_icons.py(legacy 启动图标再生成);gen_index.py 为 Flutter 版遗留
reference/                早期 Flet+Python 原型(留档,可对照语义)
```
