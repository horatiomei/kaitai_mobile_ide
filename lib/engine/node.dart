/// 解析树节点与 JSON 导出。
library;

enum NodeKind { scalar, bytes, string, struct, array, value, skip }

class Node {
  String id;
  NodeKind kind;
  int? start;
  int? end;
  dynamic value; // int/double/String/Uint8List/List<Node值>
  final List<Node> children = [];
  String typeLabel;
  String? enumLabel;
  String? error;
  String? doc;
  bool isInstance;

  // 解释器内部挂载
  Node? parentRef;
  Map<String, dynamic>? typedef; // 所属类型的定义(供 value 实例即时求值)
  String? tdModule;
  Map<String, dynamic>? params; // 参数化类型实参

  // 惰性数组
  bool isLazy = false;
  bool arrayExhausted = false;
  int Function(int n)? lazyLoader; // 续载 n 个元素,返回实际解析数

  Node(this.id, this.kind,
      {this.start, this.end, this.value, this.typeLabel = '',
      this.error, this.doc, this.isInstance = false});

  int? size() => (start == null || end == null) ? null : end! - start!;

  String displayValue({int maxLen = 64}) {
    if (error != null) return '错误: $error';
    switch (kind) {
      case NodeKind.scalar:
        final v = value;
        if (v is double) return _fmtDouble(v);
        if (v is int) {
          var s = v.toString();
          if (v.abs() > 0xFF) s += ' (0x${_toUnsignedHex(v)})';
          return s;
        }
        return v.toString();
      case NodeKind.bytes:
        final b = value as List<int>? ?? const <int>[];
        final shown = b.take(12).map((e) => e.toRadixString(16).padLeft(2, '0')).join(' ');
        return '${b.length} 字节 $shown${b.length > 12 ? '…' : ''}';
      case NodeKind.string:
        final s = value is String ? value as String : '';
        final shown = s.length > maxLen ? s.substring(0, maxLen) : s;
        return "'$shown'${s.length > maxLen ? '…' : ''}";
      case NodeKind.array:
        final more = (isLazy && !arrayExhausted) ? '(可继续加载)' : '';
        return '${children.length} 个元素$more';
      case NodeKind.value:
        final v = value;
        if (v is List<int>) return '${v.length} 字节';
        final s = v.toString();
        return s.length > maxLen ? s.substring(0, maxLen) + '…' : s;
      case NodeKind.skip:
        return '(条件不满足,已跳过)';
      case NodeKind.struct:
        return '';
    }
  }

  static String _fmtDouble(double v) {
    if (v.isNaN || v.isInfinite) return v.toString();
    var s = v.toStringAsFixed(6);
    s = s.replaceFirst(RegExp(r'0+$'), '').replaceFirst(RegExp(r'\.$'), '');
    return s;
  }

  static String _toUnsignedHex(int v) {
    if (v >= 0) return v.toRadixString(16);
    return BigInt.from(v).toUnsigned(64).toRadixString(16);
  }

  Map<String, dynamic> toJson() {
    final d = <String, dynamic>{'id': id, 'type': typeLabel};
    if (start != null) {
      d['start'] = start;
      if (end != null) d['size'] = end! - start!;
    }
    if (kind == NodeKind.array) d['value'] = '[${children.length} items]';
    if (kind == NodeKind.struct || kind == NodeKind.array) {
      d['children'] = children.map((c) => c.toJson()).toList();
    } else {
      final v = value;
      if (v is List<int>) {
        d['value'] = v.map((e) => e.toRadixString(16).padLeft(2, '0')).join();
      } else if (v is double) {
        d['value'] = _fmtDouble(v);
      } else {
        d['value'] = v;
      }
      if (enumLabel != null) d['enum'] = enumLabel;
    }
    if (error != null) d['error'] = error;
    return d;
  }
}
