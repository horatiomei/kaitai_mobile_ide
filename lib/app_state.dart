/// 应用状态中心:格式库注册表、数据源(内存/文件)、解析结果、
/// 选中节点、自定义 .ksy 目录、持久化。
import 'dart:async';
import 'dart:convert';
import 'dart:math' as math;
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart' show rootBundle;
import 'package:path_provider/path_provider.dart';
import 'package:permission_handler/permission_handler.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'engine/ksy_engine.dart';
import 'engine/node.dart';
import 'engine/source.dart';
import 'theme.dart';

class FormatEntry {
  final String path;
  final int size;
  FormatEntry(this.path, this.size);
}

class AppState extends ChangeNotifier {
  String ksyText = '';
  Uint8List? data; // 小文件时驻留内存(兼持久化)
  DataSource? source; // 统一数据源(内存或文件窗口)
  int sourceLen = 0;
  String sourceKind = ''; // '内存' | '文件'
  String dataName = '';
  Node? root;
  String? parseError;
  Node? selected;
  List<FormatEntry> formats = [];
  bool formatsLoaded = false;
  List<FormatEntry> customFormats = [];
  int tab = 0;
  double splitRatio = 0.55; // 解析页:树 / Hex 高度比

  /// 当前 .ksy 的来源:official/sample/custom/external(用于保存策略)
  String? ksyOriginKind;
  String? ksyOriginName;
  bool ksyDirty = false;
  bool suggestOn = true; // 编辑器自动补全开关
  String themeId = 'github-dark';

  ThemeSpec get theme => themeById(themeId);

  Future<void> setTheme(String id) async {
    themeId = id;
    await _prefs?.setString('theme_id', id);
    notifyListeners();
  }

  SharedPreferences? _prefs;
  Directory? _supportDir;
  Timer? _ksySaveDebounce;

  static const int maxPersistData = 8 * 1024 * 1024;
  static const int maxHexBytes = 64 * 1024 * 1024; // Hex 视图上限
  static const int fileBackedThreshold = 50 * 1024 * 1024; // >50MB 走文件源
  static const int bigFieldCap = 16 * 1024 * 1024;

  /// 启动初始化:恢复持久化状态 + 载入格式库 bundle + 扫描自定义目录。
  Future<void> init() async {
    try {
      _prefs = await SharedPreferences.getInstance();
      _supportDir = await getApplicationSupportDirectory();
    } catch (_) {}
    try {
      ksyText = await rootBundle.loadString('assets/samples/demo_custom.ksy');
    } catch (_) {}
    final p = _prefs;
    if (p != null) {
      final saved = p.getString('ksy_text');
      if (saved != null && saved.isNotEmpty) ksyText = saved;
      tab = (p.getInt('tab') ?? 0).clamp(0, 2);
      splitRatio = (p.getDouble('split_ratio') ?? 0.55).clamp(0.12, 0.88);
      suggestOn = p.getBool('autosuggest') ?? true;
      themeId = p.getString('theme_id') ?? themeId;
      final dataName = p.getString('data_name');
      if (dataName != null && dataName.isNotEmpty && _supportDir != null) {
        try {
          final f = File('${_supportDir!.path}/last_data.bin');
          if (await f.exists()) {
            final b = await f.readAsBytes();
            if (b.length <= maxPersistData && b.isNotEmpty) {
              setData(dataName, b);
            }
          }
        } catch (_) {}
      }
    }
    await _loadRecentList();
    await loadFormats();
    await rescanCustom();
    notifyListeners();
  }

  // ---------------- 持久化 ----------------
  void _saveKsyDebounced() {
    _ksySaveDebounce?.cancel();
    _ksySaveDebounce = Timer(const Duration(milliseconds: 800), () async {
      await _prefs?.setString('ksy_text', ksyText);
    });
  }

  Future<void> _persistData() async {
    await _prefs?.setString('data_name', dataName);
    final dir = _supportDir;
    if (dir == null) return;
    try {
      final f = File('${dir.path}/last_data.bin');
      if (data != null && data!.length <= maxPersistData) {
        await f.writeAsBytes(data!);
      } else if (await f.exists()) {
        await f.delete(); // 大文件不持久化
      }
    } catch (_) {}
  }

  void setTab(int i) {
    tab = i;
    _prefs?.setInt('tab', i);
    notifyListeners();
  }

  void setSplitRatio(double v) {
    splitRatio = v;
    _prefs?.setDouble('split_ratio', v);
    notifyListeners();
  }

  void toggleSuggest() {
    suggestOn = !suggestOn;
    _prefs?.setBool('autosuggest', suggestOn);
    notifyListeners();
  }

  // ---------------- 格式库(bundle) ----------------
  final Map<String, String> _assetCache = {};

  Future<void> loadFormats() async {
    try {
      final raw = await rootBundle.loadString('assets/formats_bundle.json');
      final j = jsonDecode(raw) as Map<String, dynamic>;
      final files = j['files'] as Map<String, dynamic>;
      _assetCache.clear();
      files.forEach((k, v) {
        _assetCache[k] = v as String;
      });
      formats = [
        for (final e in files.entries)
          FormatEntry(e.key, utf8.encode(e.value as String).length)
      ];
      formatsLoaded = true;
    } catch (_) {
      formatsLoaded = true;
    }
    notifyListeners();
  }

  Future<void> loadFormatAsset(String rel) async {
    final text = _assetCache[rel];
    if (text == null) {
      parseError = '内置格式库中未找到 $rel';
      notifyListeners();
      return;
    }
    ksyText = text;
    ksyOriginKind = 'official';
    ksyOriginName = rel;
    ksyDirty = false;
    await _prefs?.setString('ksy_text', ksyText);
    notifyListeners();
  }

  /// 通用 .ksy 加载:优先内存注册表,回退资产文件。
  Future<void> loadKsyAsset(String assetPath) async {
    final rel = assetPath.replaceFirst(RegExp(r'^assets/'), '');
    final text = _assetCache[rel] ?? await _tryLoadAsset('assets/$rel');
    if (text != null) {
      ksyText = text;
      ksyOriginKind = 'official';
      ksyOriginName = rel;
      ksyDirty = false;
      await _prefs?.setString('ksy_text', ksyText);
    }
    notifyListeners();
  }

  Future<String?> _tryLoadAsset(String path) async {
    try {
      return await rootBundle.loadString(path);
    } catch (_) {
      return null;
    }
  }

  // ---------------- 自定义 .ksy 目录(/sdcard) ----------------
  static const String customRoot = '/storage/emulated/0/KaitaiIDE';
  bool storageDenied = false;
  bool _migrated = false;

  Directory get customDir => Directory(customRoot);

  /// 确保"所有文件"权限;首次授权成功后把私有目录的旧 .ksy 迁移过来。
  Future<bool> ensureStoragePermission() async {
    var st = await Permission.manageExternalStorage.status;
    if (!st.isGranted) {
      st = await Permission.manageExternalStorage.request();
    }
    if (!st.isGranted) {
      storageDenied = true;
      notifyListeners();
      return false;
    }
    storageDenied = false;
    if (!_migrated) {
      _migrated = true;
      try {
        final d = _supportDir;
        if (d != null) {
          final legacy = Directory('${d.path}/custom');
          if (await legacy.exists()) {
            await customDir.create(recursive: true);
            await for (final e in legacy.list()) {
              if (e is File) {
                final dst = File('$customRoot/${e.path.split('/').last}');
                if (!await dst.exists()) {
                  await dst.writeAsBytes(await e.readAsBytes());
                }
              }
            }
          }
        }
      } catch (_) {}
    }
    return true;
  }

  Future<void> rescanCustom() async {
    if (!await ensureStoragePermission()) {
      customFormats = [];
      notifyListeners();
      return;
    }
    try {
      if (!await customDir.exists()) {
        await customDir.create(recursive: true);
      }
      final out = <FormatEntry>[];
      await for (final e in customDir.list()) {
        if (e is File &&
            (e.path.endsWith('.ksy') ||
                e.path.endsWith('.yaml') ||
                e.path.endsWith('.yml'))) {
          out.add(FormatEntry(e.path.split('/').last, await e.length()));
        }
      }
      out.sort((a, b) => a.path.compareTo(b.path));
      customFormats = out;
    } catch (_) {}
    notifyListeners();
  }

  Future<void> addCustomKsy(String name, Uint8List bytes) async {
    if (!await ensureStoragePermission()) return;
    final safe = name.replaceAll(RegExp(r'[\\/:*?"<>|]'), '_');
    await customDir.create(recursive: true);
    await File('$customRoot/$safe').writeAsBytes(bytes);
    await rescanCustom();
  }

  Future<void> deleteCustom(String name) async {
    if (!await ensureStoragePermission()) return;
    try {
      await File('$customRoot/$name').delete();
    } catch (_) {}
    await rescanCustom();
  }

  Future<void> loadCustom(String name) async {
    if (!await ensureStoragePermission()) return;
    try {
      ksyText = await File('$customRoot/$name').readAsString();
      ksyOriginKind = 'custom';
      ksyOriginName = name;
      ksyDirty = false;
      await _prefs?.setString('ksy_text', ksyText);
    } catch (_) {}
    notifyListeners();
  }

  // ---------------- 数据 ----------------
  void setData(String name, Uint8List b) {
    data = b;
    source = MemorySource(b);
    sourceLen = b.length;
    sourceKind = '内存';
    dataName = name;
    root = null;
    parseError = null;
    selected = null;
    detectFormat();
    _persistData();
    notifyListeners();
  }

  /// 加载示例数据;schemaAsset 非空时自动配对 .ksy(内存注册表)。
  /// 返回实际加载到的 schema 名(失败为 null)。
  Future<String?> loadSampleAsset(String name, {String? schemaAsset}) async {
    final b = await rootBundle.load('assets/samples/$name');
    data = b.buffer.asUint8List();
    source = MemorySource(data!);
    sourceLen = data!.length;
    sourceKind = '内存';
    dataName = name;
    root = null;
    parseError = null;
    selected = null;
    String? loadedSchema;
    if (schemaAsset != null) {
      final t = _assetCache[schemaAsset] ??
          await _tryLoadAsset('assets/$schemaAsset');
      if (t != null) {
        ksyText = t;
        ksyOriginKind = 'sample';
        ksyOriginName = schemaAsset.split('/').last;
        ksyDirty = false;
        await _prefs?.setString('ksy_text', ksyText);
        loadedSchema = schemaAsset.split('/').last;
      }
    }
    detectFormat();
    await _persistData();
    notifyListeners();
    return loadedSchema;
  }

  /// 大文件入口:>50MB 不进内存,走 FileSource 窗口读。
  Future<void> loadDataFile(String path, String name, int size) async {
    try {
      if (size > fileBackedThreshold) {
        source?.close(); // 关闭旧文件句柄
        source = FileSource.open(path);
        sourceKind = '文件';
        data = null;
      } else {
        final b = await File(path).readAsBytes();
        data = b;
        source = MemorySource(b);
        sourceKind = '内存';
      }
      sourcePath = path;
      sourceLen = size;
      dataName = name;
      root = null;
      parseError = null;
      selected = null;
      searchHits = [];
      detectFormat();
      await _addRecent(path, name, size);
      notifyListeners();
    } catch (e) {
      parseError = '文件加载失败: $e';
      notifyListeners();
    }
  }

  // ---------------- 最近文件 ----------------
  Future<void> _addRecent(String path, String name, int size) async {
    recentFiles.removeWhere((e) => e['path'] == path);
    recentFiles.insert(0, {'path': path, 'name': name, 'size': size});
    if (recentFiles.length > 8) recentFiles.removeLast();
    await _prefs?.setString('recent_files', jsonEncode(recentFiles));
  }

  Future<void> loadRecent(int idx) async {
    if (idx < 0 || idx >= recentFiles.length) return;
    final e = recentFiles[idx];
    final path = e['path'] as String;
    final f = File(path);
    if (!await f.exists()) {
      recentFiles.removeAt(idx);
      await _prefs?.setString('recent_files', jsonEncode(recentFiles));
      parseError = '文件已不存在:${e['name']}';
      notifyListeners();
      return;
    }
    await loadDataFile(path, e['name'] as String, e['size'] as int);
  }

  Future<void> _loadRecentList() async {
    try {
      final raw = _prefs?.getString('recent_files');
      if (raw != null && raw.isNotEmpty) {
        recentFiles = (jsonDecode(raw) as List)
            .map((e) => Map<String, dynamic>.from(e as Map))
            .toList();
      }
    } catch (_) {}
  }

  // ---------------- Hex 搜索 ----------------
  static int _indexOf(List<int> hay, List<int> needle, int from) {
    if (needle.isEmpty || hay.length < needle.length) return -1;
    final first = needle[0];
    for (var i = from; i <= hay.length - needle.length; i++) {
      if (hay[i] != first) continue;
      var ok = true;
      for (var j = 1; j < needle.length; j++) {
        if (hay[i + j] != needle[j]) {
          ok = false;
          break;
        }
      }
      if (ok) return i;
    }
    return -1;
  }

  /// 分块搜索(带让步,UI 不冻结);返回命中数。上限 maxHits。
  Future<int> searchAll(List<int> pattern, {int maxHits = 300}) async {
    final s = source;
    if (s == null || pattern.isEmpty) return 0;
    searching = true;
    searchHits = [];
    notifyListeners();
    final len = math.min(s.length, maxHexBytes * 4); // 搜索范围上限 256MB
    const win = 1 << 20;
    var pos = 0;
    var found = 0;
    while (pos < len && found < maxHits) {
      final end = math.min(len, pos + win + pattern.length);
      final chunk = s.slice(pos, end);
      var i = 0;
      while (true) {
        final hit = _indexOf(chunk, pattern, i);
        if (hit < 0 || found >= maxHits) break;
        searchHits.add(pos + hit);
        found++;
        i = hit + 1;
      }
      pos += win;
      notifyListeners();
      await Future<void>.delayed(Duration.zero); // 让出一帧
    }
    searching = false;
    notifyListeners();
    return found;
  }

  // ---------------- 魔数识别 ----------------
  static const _magics = <List<Object>>[
    [0xd4, 0xc3, 0xb2, 0xa1, 'PCAP(小端)', 'network/pcap.ksy'],
    [0xa1, 0xb2, 0xc3, 0xd4, 'PCAP(大端)', 'network/pcap.ksy'],
    [0x4d, 0x3c, 0xb2, 0xa1, 'PCAP(纳秒)', 'network/pcap.ksy'],
    [0xa1, 0xb2, 0x3c, 0x4d, 'PCAP(纳秒)', 'network/pcap.ksy'],
    [0x50, 0x4b, 0x03, 0x04, 'ZIP', 'archive/zip.ksy'],
    [0x89, 0x50, 0x4e, 0x47, 'PNG', 'image/png.ksy'],
    [0x1f, 0x8b, 'GZIP', 'archive/gzip.ksy'],
    [0x7f, 0x45, 0x4c, 0x46, 'ELF', 'executable/elf.ksy'],
    [0x4d, 0x5a, 'PE/EXE', 'executable/microsoft_pe.ksy'],
    [0xff, 0xd8, 0xff, 'JPEG', 'image/jpeg.ksy'],
    [0x47, 0x49, 0x46, 0x38, 'GIF', 'image/gif.ksy'],
    [0x42, 0x4d, 'BMP', 'image/bmp.ksy'],
    [0xca, 0xfe, 0xba, 0xbe, 'Java class', 'executable/java_class.ksy'],
    [0x53, 0x51, 0x4c, 0x69, 0x74, 0x65, 'SQLite', 'database/sqlite3.ksy'],
  ];

  String? detectedLabel;
  String? detectedAsset;

  // 最近打开的数据文件
  List<Map<String, dynamic>> recentFiles = [];

  // Hex 搜索
  List<int> searchHits = [];
  bool searching = false;
  String? sourcePath; // 文件源的真实路径(大文件不驻留内存)

  void detectFormat() {
    detectedLabel = null;
    detectedAsset = null;
    final s = source;
    if (s == null || s.length == 0) return;
    for (final m in _magics) {
      final sigLen = m.length - 2;
      if (s.length < sigLen) continue;
      var ok = true;
      for (var i = 0; i < sigLen; i++) {
        if (s.u8(i) != (m[i] as int)) {
          ok = false;
          break;
        }
      }
      if (ok) {
        detectedLabel = m[sigLen] as String;
        detectedAsset = m[sigLen + 1] as String;
        return;
      }
    }
  }

  /// 一键切换到识别出的格式并重新解析。返回是否成功。
  Future<bool> applyDetectedSchema() async {
    final asset = detectedAsset;
    if (asset == null) return false;
    final t = _assetCache[asset] ?? await _tryLoadAsset('assets/$asset');
    if (t == null) {
      parseError = '识别到的格式资产缺失: $asset';
      notifyListeners();
      return false;
    }
    ksyText = t;
    await _prefs?.setString('ksy_text', ksyText);
    parse();
    return true;
  }

  /// 当前 .ksy 的 meta.id。
  String? get schemaId {
    final i = ksyText.indexOf('meta:');
    if (i < 0) return null;
    final end = ksyText.length < i + 600 ? ksyText.length : i + 600;
    final chunk = ksyText.substring(i, end);
    final m = RegExp(r'^\s+id:\s*([A-Za-z0-9_.\-]+)', multiLine: true)
        .firstMatch(chunk);
    return m?.group(1);
  }

  // ---------------- 解析 ----------------
  Interpreter? _itp; // 保留解释器实例供惰性数组续载

  void parse() {
    final s = source;
    if (s == null) {
      root = null;
      parseError = '尚未加载数据文件:请先在右上 📂 选择文件';
      notifyListeners();
      return;
    }
    try {
      final schema = loadKsy(ksyText);
      final itp = Interpreter.withSource(
        schema,
        s,
        loader: (p) => _assetCache['$p.ksy'],
      );
      _itp = itp;
      final r = itp.parse();
      root = r.root;
      if (r.error == null) {
        parseError = null;
      } else {
        final hint = detectedLabel != null ? '｜数据疑似 $detectedLabel' : '';
        parseError = '[schema: ${r.root.id}] ${r.error}$hint';
      }
    } catch (e) {
      root = null;
      parseError = '$e';
    }
    notifyListeners();
  }

  /// 惰性数组续载,返回本次新解析的元素数。
  int loadMoreArray(Node arr) {
    final itp = _itp;
    if (itp == null || !arr.isLazy || arr.arrayExhausted) return 0;
    final before = arr.children.length;
    itp.loadMoreArrayElements(arr, 50);
    notifyListeners();
    return arr.children.length - before;
  }

  // ---------------- 选择 ----------------
  void select(Node? n) {
    selected = n;
    notifyListeners();
  }

  Node? nodeAt(int off) {
    final r = root;
    if (r == null) return null;
    Node? best;
    final stack = <Node>[r];
    while (stack.isNotEmpty) {
      final n = stack.removeLast();
      if (n.start != null && n.end != null && n.start! <= off && off < n.end!) {
        final bs = n.end! - n.start!;
        final bsBest = best == null ? 1 << 62 : best.end! - best.start!;
        if (bs <= bsBest) best = n;
      }
      stack.addAll(n.children);
    }
    return best;
  }

  // ---------------- 错误定位 ----------------
  /// 从解析错误里提取字段 id,并定位到 ksyText 的行(1-based);找不到返回 null。
  (int, String)? errorLine() {
    final err = parseError;
    if (err == null) return null;
    final m = RegExp(r'字段\s+([A-Za-z_]\w*)|([A-Za-z_]\w*)\[\d+\]').firstMatch(err);
    final fid = m?.group(1) ?? m?.group(2);
    if (fid == null) return null;
    final lines = ksyText.split('\n');
    for (var i = 0; i < lines.length; i++) {
      final l = lines[i];
      if (RegExp('- id:\\s*$fid\\b').hasMatch(l) ||
          RegExp('^\\s{0,4}$fid:', multiLine: false).hasMatch(l)) {
        return (i + 1, l.trim());
      }
    }
    return null;
  }

  // ---------------- 导出 ----------------
  String? exportJson() {
    final r = root;
    if (r == null) return null;
    return const JsonEncoder.withIndent('  ').convert({
      'file': dataName,
      'size': sourceLen,
      'parse_error': parseError,
      'tree': r.toJson(),
    });
  }

  void setKsyText(String v) {
    if (v == ksyText) return;
    ksyText = v;
    ksyDirty = true;
    _saveKsyDebounced();
    notifyListeners();
  }

  /// 外部文件打开的 .ksy(不自动归属任何库)。
  void setExternalKsy(String text, String name) {
    ksyText = text;
    ksyOriginKind = 'external';
    ksyOriginName = name;
    ksyDirty = false;
    _prefs?.setString('ksy_text', ksyText);
    notifyListeners();
  }

  /// 保存当前 .ksy 到自定义格式库。成功返回 null,失败返回错误信息。
  Future<String?> saveToCustom(String name) async {
    if (!await ensureStoragePermission()) {
      return '需要「所有文件」权限(文件页·自定义格式库 → 点击授权)';
    }
    var safe = name.trim();
    if (safe.isEmpty) return '名称为空';
    safe = safe.replaceAll(RegExp(r'[\\/:*?"<>|]'), '_');
    if (!safe.endsWith('.ksy')) safe += '.ksy';
    try {
      await customDir.create(recursive: true);
      await File('$customRoot/$safe').writeAsString(ksyText);
    } catch (e) {
      return '写入失败: $e';
    }
    ksyOriginKind = 'custom';
    ksyOriginName = safe;
    ksyDirty = false;
    await _prefs?.setString('ksy_text', ksyText);
    await rescanCustom();
    return null;
  }
}
