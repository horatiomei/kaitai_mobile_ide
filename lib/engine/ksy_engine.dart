/// 纯 Dart 的 Kaitai Struct (.ksy) 解释执行引擎。
/// 与 Python 参考实现(../reference/ksy_engine.py)语义一致:
/// 动态端序 switch、枚举(含表达式内 `scope::label` 字面量)、位域 b1..b64、
/// 参数化类型、跨模块 imports、instances(pos/type/size 与 value 即时求值)、
/// repeat eos/expr/until、contents 校验、valid.eq、zlib。
library;

import 'dart:convert';
import 'dart:io' show ZLibCodec;
import 'dart:typed_data';

import 'package:yaml/yaml.dart';

import 'expr.dart';
import 'node.dart';
import 'source.dart';

const int maxNodes = 120000;

class KsyError implements Exception {
  final String msg;
  KsyError(this.msg);
  @override
  String toString() => msg;
}

/// 便捷入口:.ksy 文本 -> 归一化 schema。
Map<String, dynamic> loadKsy(String text) {
  final v = Interpreter._plain(loadYaml(text));
  return v is Map ? v.cast<String, dynamic>() : <String, dynamic>{};
}

/// 求值环境:当前节点 + repeat-until 的 `_`。
class Env {
  final Interpreter itp;
  final Node node;
  final dynamic lastItem; // `_`
  final String? moduleId;
  Env(this.itp, this.node, {this.lastItem, this.moduleId});

  dynamic lookup(String name) {
    if (name == '_') {
      if (lastItem != null) return lastItem;
      throw EvalError('`_` 仅在 repeat-until 表达式中可用');
    }
    if (name == '_root') return NodeScope(itp, itp.rootNode!);
    if (name == '_parent') {
      final p = node.parentRef;
      return p != null ? NodeScope(itp, p) : null;
    }
    final pv = node.params;
    if (pv != null && pv.containsKey(name)) return pv[name];
    // 字段(含向上层回退与 value 实例)
    return NodeScope(itp, node).field(name);
  }
}

class _Module {
  final String id;
  final Map<String, dynamic> raw;
  final Map<String, dynamic> types = {}; // 扁平化(含嵌套)
  final Map<String, Map<String, int>> enums = {}; // label -> value
  _Module(this.id, this.raw);
}

class ParseResult {
  final Node root;
  final String? error;
  ParseResult(this.root, this.error);
}

/// 同步模块加载器:输入 import 路径(如 `network/pcap`),返回 .ksy 文本。
typedef ModuleLoader = String? Function(String path);

class Interpreter {
  final DataSource source;
  final ModuleLoader? loader;
  final Map<String, _Module> modules = {};
  final Map<String, dynamic> rootSchema;
  late Node rootNode;
  String? rootMid;
  int _nodeCount = 0;

  /// 小文件/测试:直接给字节。
  Interpreter(Map<dynamic, dynamic> schema, Uint8List data,
      {ModuleLoader? loader, int? maxNodes, int lazyChunk = 20})
      : this.withSource(schema, MemorySource(data),
            loader: loader, maxNodes: maxNodes, lazyChunk: lazyChunk);

  /// 大文件:FileSource 按窗口随机读,无需整体入内存。
  Interpreter.withSource(Map<dynamic, dynamic> schema, this.source,
      {this.loader, int? maxNodes, int lazyChunk = 20})
      : rootSchema = _plain(schema) {
    if (maxNodes != null) _maxNodes = maxNodes;
    _lazyChunk = lazyChunk;
    // 注册根模块(gallery 的主体类型/枚举大多在文件顶层)
    _loadModule(rootSchema, null);
  }

  int _maxNodes = maxNodes;
  int _lazyChunk = 20; // 惰性数组首批解析个数

  // ------------------------------------------------------------------
  // YAML 归一化(YamlMap -> 普通 Map/List)
  // ------------------------------------------------------------------
  static dynamic _plain(dynamic v) {
    if (v is YamlMap) {
      return {
        for (final e in v.entries) e.key.toString(): _plain(e.value),
      };
    }
    if (v is YamlList) return v.map(_plain).toList();
    return v;
  }

  static Map<String, dynamic> _asMap(dynamic v) =>
      v is Map ? v.cast<String, dynamic>() : <String, dynamic>{};

  // ------------------------------------------------------------------
  // 模块与 import
  // ------------------------------------------------------------------
  void _loadModule(Map<String, dynamic> schema, String? mid0) {
    final meta = _asMap(schema['meta']);
    final mid = mid0 ?? (meta['id']?.toString() ?? 'root');
    if (modules.containsKey(mid)) return;
    final m = _Module(mid, schema);
    modules[mid] = m;
    rootMid ??= mid;

    void walkTypes(Map<String, dynamic> tdefs, String prefix) {
      tdefs.forEach((name, td) {
        if (td is! Map) return;
        m.types[prefix + name] = td;
        walkTypes(_asMap(td['types']), '$prefix$name.');
        _asMap(td['enums']).forEach((ename, emap) {
          m.enums.putIfAbsent(ename, () => _normEnum(emap));
        });
      });
    }

    walkTypes(_asMap(schema['types']), '');
    _asMap(schema['enums']).forEach((ename, emap) {
      m.enums.putIfAbsent(ename, () => _normEnum(emap));
    });

    final imports = meta['imports'];
    if (imports is List) {
      for (final imp in imports) {
        _import(imp.toString());
      }
    }
  }

  Map<String, int> _normEnum(dynamic emap) {
    final out = <String, int>{};
    if (emap is! Map) return out;
    emap.forEach((val, lab) {
      if (lab is Map) lab = lab['id'];
      final iv = val is int ? val : int.tryParse(val.toString());
      if (iv != null && lab != null) out[lab.toString()] = iv;
    });
    return out;
  }

  void _import(String path) {
    final p = path.replaceFirst(RegExp(r'^/+'), '');
    final modId = p.contains('/') ? p.split('/').last : p;
    if (modules.containsKey(modId)) return;
    final text = loader?.call(p);
    if (text == null) {
      throw KsyError('导入的格式库文件不存在: $path');
    }
    try {
      final sch = _plain(loadYaml(text));
      _loadModule(_asMap(sch), modId);
    } catch (e) {
      if (e is KsyError) rethrow;
      throw KsyError('导入 $path 解析 YAML 失败: $e');
    }
  }

  Map<String, int>? _enumLookup(String name, String? moduleId) {
    final mids = <String?>[moduleId, rootMid, ...modules.keys];
    final seen = <String>{};
    for (final m in mids) {
      if (m == null || !seen.add(m)) continue;
      final e = modules[m]!.enums[name];
      if (e != null) return e;
    }
    return null;
  }

  int enumLiteralInt(String scope, String label, String? moduleId) {
    final m = _enumLookup(scope, moduleId);
    if (m != null && m.containsKey(label)) return m[label]!;
    throw KsyError('未找到枚举 $scope::$label');
  }

  // ------------------------------------------------------------------
  // 类型解析
  // ------------------------------------------------------------------
  Map<String, dynamic>? _rootTypeDef(String mid) {
    final raw = modules[mid]!.raw;
    return {
      'seq': raw['seq'],
      'instances': raw['instances'],
      'enums': raw['enums'],
      'params': raw['params'],
      'meta': raw['meta'] ?? <String, dynamic>{},
    };
  }

  ({Map<String, dynamic> td, String mid})? _lookupType(
      String name, String? moduleId) {
    if (name.contains('.')) {
      final parts = name.split('.');
      final mid = parts.first;
      final tname = parts.skip(1).join('.');
      var m = modules[mid];
      if (m == null && loader != null) {
        _import(mid);
        m = modules[mid];
      }
      if (m == null) return null;
      final td = m.types[tname];
      if (td != null) return (td: td, mid: mid);
      if (tname == mid) return (td: _rootTypeDef(mid)!, mid: mid);
      return null;
    }
    final mids = <String?>[moduleId, rootMid, ...modules.keys];
    final seen = <String>{};
    for (final m in mids) {
      if (m == null || !seen.add(m)) continue;
      final td = modules[m]!.types[name];
      if (td != null) return (td: td, mid: m);
    }
    // 模块 id 同名 -> 该文件根类型(gallery 常用写法)
    if (modules.containsKey(name)) {
      return (td: _rootTypeDef(name)!, mid: name);
    }
    return null;
  }

  // ------------------------------------------------------------------
  // 表达式
  // ------------------------------------------------------------------
  dynamic evalSchemaExpr(dynamic expr, NodeScope scope, String? moduleId) {
    if (expr == null) return null;
    if (expr is int || expr is double) return expr;
    if (expr is! String) throw KsyError('不支持的表达式类型: $expr');
    final src = expr.trim();
    try {
      final ast = ExprParser(src).parse();
      return evalExpr(ast, Env(this, scope.node, moduleId: moduleId));
    } on EvalError catch (e) {
      throw KsyError('表达式求值失败 `$src`: ${e.msg}');
    }
  }

  // ------------------------------------------------------------------
  // 主入口
  // ------------------------------------------------------------------
  ParseResult parse() {
    final rootTd = <String, dynamic>{
      'seq': rootSchema['seq'],
      'instances': rootSchema['instances'],
      'enums': rootSchema['enums'],
      'params': rootSchema['params'],
      'meta': rootSchema['meta'] ?? <String, dynamic>{},
    };
    final meta = _asMap(rootSchema['meta']);
    rootNode = Node(meta['id']?.toString() ?? 'root', NodeKind.struct,
        start: 0, end: source.length);
    _nodeCount = 1;
    String? err;
    final scope = NodeScope(this, rootNode);
    try {
      _parseFields(rootTd, rootMid, scope, 0, source.length, rootNode, null, null);
      _parseInstances(rootTd, rootMid, scope, rootNode, null);
    } on KsyError catch (e) {
      err = e.msg;
    } catch (e) {
      err = '内部错误 ${e.runtimeType}: $e';
    }
    return ParseResult(rootNode, err);
  }

  // ------------------------------------------------------------------
  // seq 解析
  // ------------------------------------------------------------------
  void _parseFields(Map<String, dynamic> td, String? tdModule,
      NodeScope parentScope, int start, int end, Node owner,
      Node? ownerNode, String? inheritedEndian) {
    final meta = _asMap(td['meta']);
    final endian =
        _resolveEndian(meta['endian'], parentScope, tdModule) ?? inheritedEndian;
    final scope = NodeScope(this, owner);
    owner.parentRef = ownerNode;
    owner.typedef = td;
    owner.tdModule = tdModule;
    var pos = start;
    var curBit = pos * 8;

    final seq = td['seq'];
    if (seq is! List) {
      if (owner.end == null || pos > (owner.end ?? -1)) owner.end = pos;
      return;
    }
    for (final spec0 in seq) {
      if (spec0 is! Map) continue;
      final spec = Map<String, dynamic>.from(spec0);
      final fid = spec['id']?.toString();
      if (fid == null || fid.isEmpty) continue;
      final ifExpr = spec['if'];
      final repeat = spec['repeat'];
      var repN = 0;
      if (repeat == 'expr') {
        repN = _evalInt(spec['repeat-expr'], scope, tdModule, 'repeat-expr $fid');
      }

      // ---- 非数组字段 ----
      if (repeat == null) {
        if (ifExpr != null) {
          final ok = _evalBool(ifExpr, scope, tdModule, 'if $fid');
          if (!ok) {
            owner.children.add(Node(fid, NodeKind.skip, start: pos, end: pos));
            continue;
          }
        }
        final mBit = _bitType(spec['type']);
        if (mBit > 0) {
          final startByte = curBit ~/ 8;
          final val = _readBits(curBit, mBit, end);
          curBit += mBit;
          pos = (curBit + 7) ~/ 8;
          final n = Node(fid, NodeKind.scalar,
              start: startByte,
              end: pos,
              value: val,
              typeLabel: spec['type'].toString(),
              doc: spec['doc'] is String ? spec['doc'] as String : null);
          owner.children.add(n);
          continue;
        }
        pos = (curBit + 7) ~/ 8; // 位域组结束 -> 字节对齐
        final (node, newPos) =
            _parseOne(spec, fid, pos, end, endian, scope, owner, tdModule);
        owner.children.add(node);
        pos = newPos;
        curBit = pos * 8;
        continue;
      }

      // ---- 数组字段 ----
      if (_bitType(spec['type']) > 0) {
        throw KsyError('字段 $fid: 暂不支持数组中的 bit 级类型');
      }
      final arr = Node(fid, NodeKind.array, start: pos, end: pos);
      arr.parentRef = ownerNode;
      final t = spec['type'];
      arr.typeLabel = t is String ? '$t[]' : '[]';
      owner.children.add(arr);

      // 单个元素的解析(eager 与惰性共用)。
      // 返回 false = 数组到此结束(eos/计数完成/until 满足/if 不满足/零长卡死)。
      bool parseOneElement() {
        if (repeat == 'expr') {
          if (arr.children.length >= repN) return false;
        } else {
          if (pos >= end) return false;
        }
        if (pos > end) {
          throw KsyError('字段 $fid: 数据越界 (offset $pos > $end)');
        }
        final pre = pos;
        Node node;
        try {
          if (ifExpr != null &&
              !_evalBool(ifExpr, scope, tdModule, 'if $fid')) {
            return false; // 条件不满足:数组结束(条件不随推进变化,防死循环)
          }
          final idx = arr.children.length;
          (node, pos) = _parseOne(
              spec, '$fid[$idx]', pos, end, endian, scope, owner, tdModule);
        } on KsyError catch (e) {
          throw KsyError('$fid[${arr.children.length}]: ${e.msg}');
        }
        arr.children.add(node);
        arr.end = pos;
        if (repeat == 'until') {
          final lastVal = scopeValue(node);
          final us = Env(this, scope.node,
              lastItem: lastVal, moduleId: tdModule);
          final cond = _evalWith(spec['repeat-until'] ?? 'true', us, tdModule,
              'repeat-until $fid');
          if (_truthy(cond)) return false;
        }
        if (pos == pre) return false; // 零长度防死循环
        return true;
      }

      final lazy = repeat == 'eos' ||
          repeat == 'until' ||
          (repeat == 'expr' && repN > _lazyChunk);
      if (lazy) {
        // 惰性数组:首批解析 _lazyChunk 个,其余经 lazyLoader 按需续载。
        // 上下文(endian/end/scope/spec)由闭包捕获。
        arr.isLazy = true;
        arr.lazyLoader = (int n) {
          var parsed = 0;
          while (parsed < n && !arr.arrayExhausted) {
            try {
              if (!parseOneElement()) {
                arr.arrayExhausted = true;
                break;
              }
            } on KsyError catch (e) {
              arr.arrayExhausted = true;
              arr.error = '${fid}[${arr.children.length}]: ${e.msg}';
              break;
            }
            parsed++;
          }
          if (repeat == 'expr' && arr.children.length >= repN) {
            arr.arrayExhausted = true;
          }
          if (repeat == 'eos' && pos >= end) arr.arrayExhausted = true;
          return parsed;
        };
        final initial =
            repeat == 'expr' ? (repN < _lazyChunk ? repN : _lazyChunk) : _lazyChunk;
        arr.lazyLoader!(initial);
      } else {
        while (parseOneElement()) {}
        arr.arrayExhausted = true;
      }
    }

    if (owner.end == null || pos > (owner.end ?? -1)) owner.end = pos;
  }

  // ------------------------------------------------------------------
  // 单字段解析
  // ------------------------------------------------------------------
  (Node, int) _parseOne(Map<String, dynamic> spec, String fid, int pos,
      int end, String? defaultEndian, NodeScope outerScope, Node owner,
      String? module0) {
    _nodeCount++;
    if (_nodeCount > maxNodes) {
      throw KsyError('解析节点数超过上限 ($maxNodes),已中止。'
          '文件可能过大或格式与数据不匹配。');
    }
    var module = module0;
    final tspec = spec['type'];
    final sizeSpec = spec['size'];
    final sizeEos = spec['size-eos'];
    final doc = spec['doc'] is String ? spec['doc'] as String : null;

    // 类型归类
    String? base;
    String? forced;
    ({Map<String, dynamic> td, String mid})? resolved;
    List<String>? callArgs;
    if (tspec is String) {
      var s = tspec.trim();
      final call = RegExp(r'^([A-Za-z_]\w*)\s*\((.*)\)$', dotAll: true)
          .firstMatch(s);
      if (call != null) {
        s = call.group(1)!;
        callArgs = _splitCallArgs(call.group(2)!);
      }
      final r = _splitIntType(s);
      base = r.$1;
      forced = r.$2;
      if (!_primitives.contains(base)) {
        final found = _lookupType(s, module);
        if (found == null) throw KsyError('未知类型 `$tspec`');
        resolved = found;
        base = s;
        forced = null;
      }
    } else if (tspec is Map && tspec['switch-on'] != null) {
      final on = evalSchemaExpr(tspec['switch-on'], outerScope, module);
      String? chosen;
      final cases = tspec['cases'];
      if (cases is Map) {
        cases.forEach((key, tname) {
          if (chosen != null) return;
          try {
            if (_resolveCaseKey(key.toString(), module) == on) chosen = tname.toString();
          } on KsyError catch (_) {}
        });
      }
      chosen ??= tspec['default']?.toString();
      final c = chosen; // 闭包内赋值会禁用提升,取局部拷贝
      if (c == null) {
        base = 'bytes';
      } else {
        final r = _splitIntType(c);
        if (_primitives.contains(r.$1)) {
          base = r.$1;
          forced = r.$2;
        } else {
          final found = _lookupType(c, module);
          if (found == null) throw KsyError('未知类型 `$c`');
          resolved = found;
          base = c;
        }
      }
    } else {
      base = null;
    }

    // contents 期望值(仅 contents -> 定长)
    final expected = _expectedContents(spec);

    // 元素边界
    var fEnd = end;
    if (sizeEos == true) {
      fEnd = end;
    } else if (sizeSpec != null) {
      final n = _evalInt(sizeSpec, outerScope, module, 'size $fid');
      if (n < 0) throw KsyError('size 为负数 ($n)');
      fEnd = pos + n;
      if (fEnd > end) {
        throw KsyError(
            '需要的字节数超过剩余数据(需要 $n,仅剩 ${end - pos})');
      }
    } else if (expected != null) {
      fEnd = pos + expected.length;
    }

    // ---- 原始字节 ----
    if (base == 'bytes' || (base == null && (sizeSpec != null || expected != null))) {
      if (pos > fEnd) throw KsyError('边界错误');
      final total = fEnd - pos;
      const bigCap = 16 << 20; // >16MB 的字节块仅驻留头部 64KB
      final keep = total > bigCap ? 65536 : total;
      var raw = source.slice(pos, pos + keep);
      final truncated = keep < total;
      _checkContents(spec, raw, fid, truncated ? null : expected);
      String tl;
      if (truncated) {
        tl = 'bytes(截断,共 $total B)'; // 超大块跳过 process,防内存放大
      } else {
        final processed = _applyProcess(spec, raw, fid);
        raw = processed;
        tl = identical(raw, processed) ? 'bytes' : 'bytes (zlib)';
      }
      return (
        Node(fid, NodeKind.bytes,
            start: pos, end: fEnd, value: raw, typeLabel: tl, doc: doc),
        fEnd
      );
    }
    if (base == null) {
      throw KsyError('缺少 type 且没有 size/contents');
    }

    // ---- 字符串 ----
    if (base == 'str' || base == 'strz') {
      final enc = spec['encoding']?.toString() ?? 'UTF-8';
      if (base == 'strz' || spec['terminator'] != null) {
        final term =
            (spec['terminator'] is num) ? (spec['terminator'] as num).toInt() : 0;
        int idx = -1;
        final searchLimit =
            (fEnd - pos) > (16 << 20) ? pos + (16 << 20) : fEnd;
        for (var i = pos; i < searchLimit && i < source.length; i++) {
          if (source.u8(i) == (term & 0xFF)) {
            idx = i;
            break;
          }
        }
        if (idx < 0) {
          throw KsyError('未找到字符串终止符 $term(搜索窗口 16MB)');
        }
        final consume = spec['consume'] is bool ? spec['consume'] as bool : true;
        final stop = consume ? idx + 1 : idx;
        final decEnd = (idx - pos) > (1 << 20) ? pos + (1 << 20) : idx;
        final v = _decode(source.slice(pos, decEnd), enc);
        final tl = 'str($enc)${(idx - pos) > (1 << 20) ? '(截断)' : ''}';
        return (
          Node(fid, NodeKind.string,
              start: pos,
              end: stop,
              value: v,
              typeLabel: tl,
              doc: doc),
          stop
        );
      }
      final decEnd =
          (fEnd - pos) > (1 << 20) ? pos + (1 << 20) : fEnd;
      final v = _decode(source.slice(pos, decEnd), enc);
      return (
        Node(fid, NodeKind.string,
            start: pos, end: fEnd,
            value: v,
            typeLabel: 'str($enc)${(fEnd - pos) > (1 << 20) ? '(截断)' : ''}',
            doc: doc),
        fEnd
      );
    }

    // ---- 整数 / 浮点 ----
    final intInfo = _intTypes[base];
    if (intInfo != null) {
      final byteLen = intInfo.$1;
      final signedOrF = intInfo.$2;
      final fEnd2 = pos + byteLen;
      if (fEnd2 > end) {
        throw KsyError('数据不足(读 $base 需要 $byteLen 字节,'
            '仅剩 ${end - pos}) @offset $pos');
      }
      final chunk = source.slice(pos, fEnd2);
      final endian = forced ?? defaultEndian ?? 'be';
      final order =
          endian == 'le' ? Endian.little : Endian.big;
      final bd = ByteData.sublistView(chunk);
      dynamic v;
      if (signedOrF == 'f') {
        v = byteLen == 4 ? bd.getFloat32(0, order) : bd.getFloat64(0, order);
      } else if (signedOrF == true) {
        v = byteLen == 1
            ? bd.getInt8(0)
            : byteLen == 2
                ? bd.getInt16(0, order)
                : byteLen == 4
                    ? bd.getInt32(0, order)
                    : bd.getInt64(0, order);
      } else {
        v = byteLen == 1
            ? bd.getUint8(0)
            : byteLen == 2
                ? bd.getUint16(0, order)
                : byteLen == 4
                    ? bd.getUint32(0, order)
                    : bd.getUint64(0, order); // >2^63 回绕为负(已知限制)
      }
      final node = Node(fid, NodeKind.scalar,
          start: pos,
          end: fEnd2,
          value: v,
          typeLabel: base + (forced ?? ''),
          doc: doc);
      _applyEnum(spec, node, module);
      _checkValid(spec, node, fid);
      return (node, fEnd2);
    }

    // ---- 用户自定义类型 ----
    final found = resolved;
    if (found == null) throw KsyError('未支持的类型 `$base`');
    final td = found.td;
    final tdModule = found.mid;
    final child = Node(fid, NodeKind.struct,
        start: pos,
        end: (sizeSpec != null || sizeEos == true) ? fEnd : null,
        typeLabel: (_asMap(td['meta'])['id']?.toString() ?? base!),
        doc: doc);
    child.parentRef = owner;
    final paramIds = _paramIds(td);
    if (paramIds.isNotEmpty || callArgs != null) {
      final vals = (callArgs ?? [])
          .map((a) => evalSchemaExpr(a, outerScope, module))
          .toList();
      if (callArgs == null || vals.length != paramIds.length) {
        throw KsyError('类型 `$base` 需要 ${paramIds.length} 个参数,'
            '收到 ${callArgs == null ? 0 : vals.length} 个');
      }
      child.params = Map.fromIterables(paramIds, vals);
    }
    final innerScope = NodeScope(this, child);
    final subEnd = (sizeSpec != null || sizeEos == true) ? fEnd : end;
    _parseFields(td, tdModule, outerScope, pos, subEnd, child, owner,
        forced ?? defaultEndian);
    _parseInstances(td, tdModule, innerScope, child, owner);
    var newPos = child.end != null ? child.end! : pos;
    if (newPos < pos) newPos = pos;
    if (sizeSpec != null || sizeEos == true) newPos = fEnd;
    child.end = newPos > (child.end ?? newPos) ? newPos : (child.end ?? newPos);
    return (child, newPos);
  }

  // ------------------------------------------------------------------
  // instances
  // ------------------------------------------------------------------
  void _parseInstances(Map<String, dynamic> td, String? tdModule,
      NodeScope outerScope, Node owner, Node? ownerNode) {
    final insts = td['instances'];
    if (insts is! Map) return;
    insts.forEach((iid0, spec0) {
      final iid = iid0.toString();
      if (spec0 is! Map) return;
      final spec = Map<String, dynamic>.from(spec0);
      if (spec['value'] != null) {
        Node n;
        try {
          final v =
              evalSchemaExpr(spec['value'], outerScope, tdModule);
          final tl = v is List<int> ? 'bytes' : 'calc';
          n = Node(iid, NodeKind.value,
              value: v,
              typeLabel: tl,
              isInstance: true,
              doc: spec['doc'] is String ? spec['doc'] as String : null);
        } on KsyError catch (e) {
          n = Node(iid, NodeKind.value, error: e.msg, isInstance: true);
        }
        owner.children.add(n);
        return;
      }
      var pos = 0;
      if (spec['pos'] != null) {
        pos = _evalInt(spec['pos'], outerScope, tdModule, 'pos $iid');
      }
      if (pos > source.length) {
        owner.children.add(Node(iid, NodeKind.value,
            error: 'pos $pos 超出文件', isInstance: true));
        return;
      }
      var fEnd = source.length;
      if (spec['size'] != null) {
        fEnd = pos + _evalInt(spec['size'], outerScope, tdModule, 'size $iid');
      }
      final pseudo = Map<String, dynamic>.from(spec);
      pseudo['id'] = iid;
      try {
        final (node, _) = _parseOne(
            pseudo, iid, pos, fEnd, null, outerScope, owner, tdModule);
        node.isInstance = true;
        if (node.kind == NodeKind.struct && node.typeLabel.isNotEmpty) {
          node.typeLabel += ' (instance)';
        }
        owner.children.add(node);
      } on KsyError catch (e) {
        owner.children.add(Node(iid, NodeKind.value,
            error: '实例解析失败: ${e.msg}', isInstance: true));
      }
    });
  }

  // ------------------------------------------------------------------
  // 杂项
  // ------------------------------------------------------------------
  static const _primitives = {
    'u1', 'u2', 'u4', 'u8', 's1', 's2', 's4', 's8', 'f4', 'f8',
    'bytes', 'str', 'strz',
  };

  /// 名称 -> (字节数, 有符号/浮点)
  static const _intTypes = {
    'u1': (1, false), 'u2': (2, false), 'u4': (4, false), 'u8': (8, false),
    's1': (1, true), 's2': (2, true), 's4': (4, true), 's8': (8, true),
    'f4': (4, 'f'), 'f8': (8, 'f'),
  };


  (String, String?) _splitIntType(String t) {
    for (final suf in ['le', 'be']) {
      if (t.endsWith(suf) && _intTypes.containsKey(t.substring(0, t.length - 2))) {
        return (t.substring(0, t.length - 2), suf);
      }
    }
    return (t, null);
  }

  int _bitType(dynamic t) {
    if (t is! String) return 0;
    final m = RegExp(r'^b(\d+)$').firstMatch(t);
    if (m == null) return 0;
    final n = int.parse(m.group(1)!);
    if (n < 1 || n > 64) throw KsyError('不支持的位宽 b$n');
    return n;
  }

  int _readBits(int curBit, int n, int end) {
    var val = 0;
    var need = n;
    var bit = curBit;
    final limit = end < source.length ? end : source.length;
    while (need > 0) {
      final byteI = bit ~/ 8;
      if (byteI >= limit) throw KsyError('位数据不足 @byte $byteI');
      final off = bit % 8;
      final avail = 8 - off;
      final take = need < avail ? need : avail;
      final b = source.u8(byteI);
      val = (val << take) | ((b >> (avail - take)) & ((1 << take) - 1));
      bit += take;
      need -= take;
    }
    return val;
  }

  Uint8List? _expectedContents(Map spec) {
    final want = spec['contents'];
    if (want == null) return null;
    if (want is String) return latin1.encode(want);
    if (want is List) {
      return Uint8List.fromList(
          want.map((x) => (x is int ? x : int.parse(x.toString())) & 0xFF).toList());
    }
    return null;
  }

  void _checkContents(Map spec, Uint8List raw, String fid, Uint8List? expected) {
    if (expected == null) return;
    if (raw.length < expected.length) {
      throw KsyError('字段 $fid: 数据短于 contents 期望长度');
    }
    for (var i = 0; i < expected.length; i++) {
      if (raw[i] != expected[i]) {
        final got =
            raw.take(expected.length).map((e) => e.toRadixString(16).padLeft(2, '0')).join(' ');
        final want =
            expected.map((e) => e.toRadixString(16).padLeft(2, '0')).join(' ');
        throw KsyError('字段 $fid: 内容不匹配,期望 $want,实际 $got');
      }
    }
  }

  Uint8List _applyProcess(Map spec, Uint8List raw, String fid) {
    final proc = spec['process'];
    final isZlib =
        proc == 'zlib' || (proc is Map && (proc['zlib'] == true || proc['zlib'] is Map));
    if (!isZlib) return raw;
    try {
      final out = ZLibCodec().decoder.convert(raw);
      return Uint8List.fromList(out);
    } catch (e) {
      throw KsyError('zlib 解压失败: $e');
    }
  }

  void _applyEnum(Map spec, Node node, String? moduleId) {
    final ename = spec['enum']?.toString();
    if (ename == null || node.kind != NodeKind.scalar || node.value is! int) return;
    final m = _enumLookup(ename, moduleId);
    String? label;
    if (m != null) {
      m.forEach((lab, val) {
        if (label == null && val == node.value) label = lab;
      });
    }
    node.enumLabel = label ?? '未知枚举(${node.value})';
  }

  void _checkValid(Map spec, Node node, String fid) {
    final valid = spec['valid'];
    if (valid is Map && valid['eq'] != null && node.value != valid['eq']) {
      throw KsyError('字段 $fid: 校验失败 valid.eq=${valid['eq']},'
          '实际 ${node.value} @offset ${node.start}');
    }
  }

  String? _resolveEndian(dynamic endianSpec, NodeScope scope, String? moduleId) {
    if (endianSpec == null) return null;
    if (endianSpec is String) return endianSpec;
    if (endianSpec is Map && endianSpec['switch-on'] != null) {
      final on = evalSchemaExpr(endianSpec['switch-on'], scope, moduleId);
      final cases = endianSpec['cases'];
      if (cases is Map) {
        for (final e in cases.entries) {
          try {
            if (_resolveCaseKey(e.key.toString(), moduleId) == on) {
              return e.value.toString();
            }
          } on KsyError catch (_) {}
        }
      }
      final def = endianSpec['default'];
      return def?.toString();
    }
    return null;
  }

  dynamic _resolveCaseKey(String key, String? moduleId) {
    final s = key;
    if (s.contains('::')) {
      final parts = s.split('::');
      return enumLiteralInt(parts[0], parts[1], moduleId);
    }
    final iv = int.tryParse(s) ??
        (s.toLowerCase().startsWith('0x')
            ? int.tryParse(s.substring(2), radix: 16)
            : null);
    if (iv != null) return iv;
    if (s.length >= 2 && (s.startsWith("'") && s.endsWith("'") ||
        (s.startsWith('"') && s.endsWith('"')))) {
      return s.substring(1, s.length - 1);
    }
    return s;
  }

  int _evalInt(dynamic expr, NodeScope scope, String? moduleId, String what) {
    final v = evalSchemaExpr(expr, scope, moduleId);
    if (v is int) return v;
    if (v is double) return v.truncate();
    throw KsyError('$what: 期待整数,得到 $v');
  }

  bool _evalBool(dynamic expr, NodeScope scope, String? moduleId, String what) {
    final v = evalSchemaExpr(expr, scope, moduleId);
    return _truthy(v);
  }

  dynamic _evalWith(dynamic expr, Env env, String? moduleId, String what) {
    if (expr is! String) throw KsyError('$what: 表达式必须是字符串');
    try {
      final ast = ExprParser(expr.trim()).parse();
      return evalExpr(ast, env);
    } on EvalError catch (e) {
      throw KsyError('$what: ${e.msg}');
    }
  }

  String _decode(Uint8List b, String enc) {
    try {
      final e = Encoding.getByName(enc);
      if (e != null) {
        if (e.name == 'utf-8' || e.name == 'utf8') {
          return utf8.decode(b, allowMalformed: true);
        }
        return e.decode(b);
      }
    } catch (_) {}
    return utf8.decode(b, allowMalformed: true);
  }

  List<String> _paramIds(Map<String, dynamic> td) {
    var params = td['params'];
    params ??= _asMap(td['meta'])['params'];
    if (params is! List) return const [];
    return params
        .whereType<Map>()
        .map((p) => p['id']?.toString())
        .whereType<String>()
        .toList();
  }

  List<String> _splitCallArgs(String s) {
    final out = <String>[];
    var depth = 0;
    String? quote;
    final cur = StringBuffer();
    for (var i = 0; i < s.length; i++) {
      final ch = s[i];
      if (quote != null) {
        cur.write(ch);
        if (ch == quote) quote = null;
        continue;
      }
      if (ch == '"' || ch == "'") {
        quote = ch;
        cur.write(ch);
        continue;
      }
      if ('([{'.contains(ch)) depth++;
      if (')]}'.contains(ch)) depth--;
      if (ch == ',' && depth == 0) {
        final t = cur.toString().trim();
        if (t.isNotEmpty) out.add(t);
        cur.clear();
      } else {
        cur.write(ch);
      }
    }
    final tail = cur.toString().trim();
    if (tail.isNotEmpty) out.add(tail);
    return out;
  }

  // ------------------------------------------------------------------
  // 惰性数组续载(UI 按需调用)
  // ------------------------------------------------------------------
  int loadMoreArrayElements(Node arr, int n) {
    final loader = arr.lazyLoader;
    if (loader == null || arr.arrayExhausted) return 0;
    try {
      return loader(n);
    } on KsyError catch (e) {
      arr.arrayExhausted = true;
      arr.error = e.msg;
      return 0;
    }
  }

  // ------------------------------------------------------------------
  // 值视图
  // ------------------------------------------------------------------
  dynamic scopeValue(Node node) {
    switch (node.kind) {
      case NodeKind.struct:
        return NodeScope(this, node);
      case NodeKind.array:
        return node.children.map(scopeValue).toList();
      case NodeKind.skip:
        return null;
      default:
        return node.value;
    }
  }
}

bool _truthy(dynamic v) {
  if (v is bool) return v;
  if (v is num) return v != 0;
  if (v == null) return false;
  return true;
}
