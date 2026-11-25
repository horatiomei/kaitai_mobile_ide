/// 应用状态中心:格式库注册表、数据、解析结果、选中节点、持久化。
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart'
    show rootBundle, AssetManifest;
import 'package:path_provider/path_provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'engine/ksy_engine.dart';
import 'engine/node.dart';

class FormatEntry {
  final String path;
  final int size;
  FormatEntry(this.path, this.size);
}

class AppState extends ChangeNotifier {
  String ksyText = '';
  Uint8List? data;
  String dataName = '';
  Node? root;
  String? parseError;
  Node? selected;
  List<FormatEntry> formats = [];
  bool formatsLoaded = false;
  int tab = 0;

  SharedPreferences? _prefs;
  Directory? _supportDir;
  Timer? _ksySaveDebounce;

  static const int maxPersistData = 8 * 1024 * 1024;
  static const int maxHexBytes = 4 * 1024 * 1024;

  /// 启动初始化:恢复持久化状态 + 加载格式库索引。
  Future<void> init() async {
    try {
      _prefs = await SharedPreferences.getInstance();
      _supportDir = await getApplicationSupportDirectory();
    } catch (_) {}
    // 默认 schema(内置演示),再被持久化内容覆盖
    try {
      ksyText =
          await rootBundle.loadString('assets/samples/demo_custom.ksy');
    } catch (_) {}
    final p = _prefs;
    if (p != null) {
      final saved = p.getString('ksy_text');
      if (saved != null && saved.isNotEmpty) ksyText = saved;
      tab = p.getInt('tab') ?? 0;
      final dataName = p.getString('data_name');
      if (dataName != null && dataName.isNotEmpty && _supportDir != null) {
        try {
          final f = File('${_supportDir!.path}/last_data.bin');
          if (await f.exists()) {
            final b = await f.readAsBytes();
            if (b.length <= maxPersistData) {
              data = b;
              this.dataName = dataName;
            }
          }
        } catch (_) {}
      }
    }
    await loadFormats();
    notifyListeners();
  }

  Future<void> loadFormats() async {
    try {
      final raw = await rootBundle.loadString('assets/formats_index.json');
      final j = jsonDecode(raw) as Map<String, dynamic>;
      formats = [
        for (final e in (j['formats'] as List))
          FormatEntry(e['path'] as String, e['size'] as int)
      ];
      formatsLoaded = true;
    } catch (_) {
      formatsLoaded = true;
    }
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
        await f.delete();
      }
    } catch (_) {}
  }

  void setTab(int i) {
    tab = i;
    _prefs?.setInt('tab', i);
    notifyListeners();
  }

  // ---------------- 格式库 ----------------
  Future<void> loadFormatAsset(String rel) => loadKsyAsset('formats/$rel');

  /// 通用 .ksy 资产加载(formats/ 与 samples/ 下的 schema 均可)。
  Future<void> loadKsyAsset(String assetPath) async {
    ksyText = await rootBundle.loadString('assets/$assetPath');
    await _prefs?.setString('ksy_text', ksyText);
    notifyListeners();
  }

  /// 加载示例数据;schemaAsset 非空时自动配对对应的 .ksy。
  Future<void> loadSampleAsset(String name, {String? schemaAsset}) async {
    final b = await rootBundle.load('assets/samples/$name');
    data = b.buffer.asUint8List();
    dataName = name;
    root = null;
    parseError = null;
    selected = null;
    if (schemaAsset != null) {
      try {
        ksyText = await rootBundle.loadString('assets/$schemaAsset');
        await _prefs?.setString('ksy_text', ksyText);
      } catch (_) {}
    }
    await _persistData();
    notifyListeners();
  }

  // ---------------- 数据 ----------------
  void setData(String name, Uint8List b) {
    data = b;
    dataName = name;
    root = null;
    parseError = null;
    selected = null;
    _persistData();
    notifyListeners();
  }

  // ---------------- 解析 ----------------
  void parse() {
    if (data == null) {
      root = null;
      parseError = '尚未加载数据文件:请先在顶部 📂 选择二进制文件';
      notifyListeners();
      return;
    }
    try {
      final schema = loadKsy(ksyText);
      final itp = Interpreter(
        schema,
        data!,
        loader: (p) {
          // 同步资产读取不可行,依赖预载注册表:
          final cached = _assetCache['formats/$p.ksy'];
          return cached;
        },
      );
      final r = itp.parse();
      root = r.root;
      parseError = r.error == null ? null : '[schema: ${r.root.id}] ${r.error}';
    } catch (e) {
      root = null;
      parseError = '$e';
    }
    notifyListeners();
  }

  final Map<String, String> _assetCache = {};

  /// 预载全部格式文本(2MB 级别,一次性),供引擎同步 import。
  Future<void> preloadAllFormats() async {
    final manifest = await AssetManifest.loadFromAssetBundle(rootBundle);
    final keys = manifest.listAssets().where((k) => k.endsWith('.ksy'));
    for (final k in keys) {
      _assetCache[k] = await rootBundle.loadString(k);
    }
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
        final bsBest =
            best == null ? 1 << 62 : best.end! - best.start!;
        if (bs <= bsBest) best = n;
      }
      stack.addAll(n.children);
    }
    return best;
  }

  // ---------------- 导出 ----------------
  String? exportJson() {
    final r = root;
    if (r == null) return null;
    return const JsonEncoder.withIndent('  ').convert({
      'file': dataName,
      'size': data?.length ?? 0,
      'parse_error': parseError,
      'tree': r.toJson(),
    });
  }

  void setKsyText(String v) {
    ksyText = v;
    _saveKsyDebounced();
    notifyListeners();
  }
}
