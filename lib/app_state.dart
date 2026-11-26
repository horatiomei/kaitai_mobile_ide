/// 应用状态中心:格式库注册表、数据、解析结果、选中节点、持久化。
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart' show rootBundle;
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
  double splitRatio = 0.55; // 解析页:树 / Hex 高度比

  void setSplitRatio(double v) {
    splitRatio = v;
    _prefs?.setDouble('split_ratio', v);
    notifyListeners();
  }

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
      tab = (p.getInt('tab') ?? 0).clamp(0, 2);
      splitRatio = (p.getDouble('split_ratio') ?? 0.55).clamp(0.15, 0.85);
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
  Future<void> loadFormatAsset(String rel) async {
    final text = _assetCache[rel];
    if (text == null) {
      parseError = '内置格式库中未找到 $rel(资产未打包?)';
      notifyListeners();
      return;
    }
    ksyText = text;
    await _prefs?.setString('ksy_text', ksyText);
    notifyListeners();
  }

  /// 通用 .ksy 加载:优先内存注册表,回退资产文件。
  Future<void> loadKsyAsset(String assetPath) async {
    final rel = assetPath.replaceFirst(RegExp(r'^assets/'), '');
    final text = _assetCache[rel];
    if (text != null) {
      ksyText = text;
    } else {
      ksyText = await rootBundle.loadString('assets/$assetPath');
    }
    await _prefs?.setString('ksy_text', ksyText);
    notifyListeners();
  }

  /// 加载示例数据;schemaAsset 非空时自动配对 .ksy。
  /// 返回实际加载到的 schema 名(失败返回 null,由调用方提示)。
  Future<String?> loadSampleAsset(String name, {String? schemaAsset}) async {
    final b = await rootBundle.load('assets/samples/$name');
    data = b.buffer.asUint8List();
    dataName = name;
    root = null;
    parseError = null;
    selected = null;
    String? loadedSchema;
    if (schemaAsset != null) {
      // 优先内存注册表(formats/ 已不再是独立资产目录)
      final t = _assetCache[schemaAsset] ??
          await _tryLoadAsset('assets/$schemaAsset');
      if (t != null) {
        ksyText = t;
        await _prefs?.setString('ksy_text', ksyText);
        loadedSchema = schemaAsset.split('/').last;
      }
    }
    detectFormat();
    await _persistData();
    notifyListeners();
    return loadedSchema;
  }

  // ---------------- 数据 ----------------
  void setData(String name, Uint8List b) {
    data = b;
    dataName = name;
    root = null;
    parseError = null;
    selected = null;
    detectFormat();
    _persistData();
    notifyListeners();
  }

  Future<String?> _tryLoadAsset(String path) async {
    try {
      return await rootBundle.loadString(path);
    } catch (_) {
      return null;
    }
  }

  // ---------------- 魔数识别 ----------------
  /// 常见格式的文件头 -> 内置 .ksy
  static const _magics = <List<Object>>[
    [0xd4, 0xc3, 0xb2, 0xa1, 'PCAP(小端)', 'formats/network/pcap.ksy'],
    [0xa1, 0xb2, 0xc3, 0xd4, 'PCAP(大端)', 'formats/network/pcap.ksy'],
    [0x4d, 0x3c, 0xb2, 0xa1, 'PCAP(纳秒)', 'formats/network/pcap.ksy'],
    [0xa1, 0xb2, 0x3c, 0x4d, 'PCAP(纳秒)', 'formats/network/pcap.ksy'],
    [0x50, 0x4b, 0x03, 0x04, 'ZIP', 'formats/archive/zip.ksy'],
    [0x89, 0x50, 0x4e, 0x47, 'PNG', 'formats/image/png.ksy'],
    [0x1f, 0x8b, 'GZIP', 'formats/archive/gzip.ksy'],
    [0x7f, 0x45, 0x4c, 0x46, 'ELF', 'formats/executable/elf.ksy'],
    [0x4d, 0x5a, 'PE/EXE', 'formats/executable/microsoft_pe.ksy'],
    [0xff, 0xd8, 0xff, 'JPEG', 'formats/image/jpeg.ksy'],
    [0x47, 0x49, 0x46, 0x38, 'GIF', 'formats/image/gif.ksy'],
    [0x42, 0x4d, 'BMP', 'formats/image/bmp.ksy'],
    [0xca, 0xfe, 0xba, 0xbe, 'Java class', 'formats/executable/java_class.ksy'],
    [0x53, 0x51, 0x4c, 0x69, 0x74, 0x65, 'SQLite', 'formats/database/sqlite3.ksy'],
  ];

  String? detectedLabel;
  String? detectedAsset;

  void detectFormat() {
    detectedLabel = null;
    detectedAsset = null;
    final b = data;
    if (b == null || b.isEmpty) return;
    for (final m in _magics) {
      final sig = m.sublist(0, m.length - 2).cast<int>();
      final label = m[m.length - 2] as String;
      final asset = m[m.length - 1] as String;
      if (b.length < sig.length) continue;
      var ok = true;
      for (var i = 0; i < sig.length; i++) {
        if (b[i] != sig[i]) {
          ok = false;
          break;
        }
      }
      if (ok) {
        detectedLabel = label;
        detectedAsset = asset;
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

  /// 当前 .ksy 的 meta.id(用于显示与配错提示)。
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
        loader: (p) => _assetCache['$p.ksy'],
      );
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

  final Map<String, String> _assetCache = {};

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
