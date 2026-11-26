/// 二进制数据源抽象:小文件走内存,大文件走 RandomAccessFile 窗口缓存,
/// 使 1GB 级文件无需整体载入内存即可被引擎与 Hex 视图随机访问。
library;

import 'dart:io';
import 'dart:math' as math;
import 'dart:typed_data';

abstract class DataSource {
  int get length;
  int u8(int i);

  /// 返回 [start, end) 的字节;实现方决定视图或拷贝,调用方不得修改。
  Uint8List slice(int start, int end);

  /// 释放底层资源(内存源为空操作)。
  void close() {}
}

/// 内存数据源(小文件/测试)。
class MemorySource implements DataSource {
  final Uint8List data;
  MemorySource(this.data);

  @override
  int get length => data.length;

  @override
  int u8(int i) => data[i];

  @override
  Uint8List slice(int start, int end) =>
      Uint8List.sublistView(data, start, end);

  @override
  void close() {}
}

/// 文件数据源:按 256KB 窗口缓存随机读,顺序切片直读文件。
class FileSource implements DataSource {
  final RandomAccessFile _raf;
  @override
  final int length;
  final String path;

  static const int windowSize = 1 << 18; // 256KB
  final Map<int, Uint8List> _windows = {};
  static const int maxWindows = 8;

  FileSource._(this._raf, this.length, this.path);

  factory FileSource.open(String path) {
    final raf = File(path).openSync();
    final len = raf.lengthSync();
    return FileSource._(raf, len, path);
  }

  Uint8List _window(int idx) {
    final w = _windows[idx];
    if (w != null) return w;
    final start = idx * windowSize;
    final take = (start + windowSize <= length) ? windowSize : length - start;
    _raf.setPositionSync(start);
    final buf = Uint8List(take);
    final n = _raf.readIntoSync(buf, 0, take);
    final win = Uint8List.sublistView(buf, 0, n);
    if (_windows.length >= maxWindows) {
      _windows.remove(_windows.keys.first);
    }
    _windows[idx] = win;
    return win;
  }

  @override
  int u8(int i) {
    if (i < 0 || i >= length) {
      throw RangeError('数据源越界: $i / $length');
    }
    return _window(i ~/ windowSize)[i % windowSize];
  }

  @override
  Uint8List slice(int start, int end) {
    if (start < 0) start = 0;
    if (end > length) end = length;
    if (end <= start) return Uint8List(0);
    final out = Uint8List(end - start);
    var filled = 0;
    while (filled < out.length) {
      final abs = start + filled;
      final win = _window(abs ~/ windowSize);
      final off = abs % windowSize;
      final take = math.min(win.length - off, out.length - filled);
      out.setRange(filled, filled + take, win, off);
      filled += take;
    }
    return out;
  }

  void close() {
    try {
      _raf.closeSync();
    } catch (_) {}
  }
}
