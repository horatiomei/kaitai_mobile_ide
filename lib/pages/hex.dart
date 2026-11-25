/// Hex 视图:字节级高亮(逐字节 TextSpan)、跳转、点击反查节点、随树选择滚动。
import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../app_state.dart';
import '../engine/node.dart';

class HexPage extends StatefulWidget {
  final AppState state;
  const HexPage({super.key, required this.state});

  @override
  State<HexPage> createState() => _HexPageState();
}

class _HexPageState extends State<HexPage> {
  final ScrollController _ctrl = ScrollController();
  final TextEditingController _jump = TextEditingController();
  static const double _rowH = 20;

  @override
  void initState() {
    super.initState();
    widget.state.addListener(_onStateChange);
  }

  @override
  void dispose() {
    widget.state.removeListener(_onStateChange);
    _ctrl.dispose();
    _jump.dispose();
    super.dispose();
  }

  void _onStateChange() {
    final sel = widget.state.selected;
    if (sel != null && sel.start != null && _ctrl.hasClients) {
      final row = sel.start! ~/ 16;
      final target = math.max(0.0, row * _rowH - 80);
      if ((_ctrl.offset - target).abs() > _rowH) {
        _ctrl.animateTo(target,
            duration: const Duration(milliseconds: 180),
            curve: Curves.easeOut);
      }
    }
    if (mounted) setState(() {});
  }

  int get _rowCount {
    final d = widget.state.data;
    if (d == null) return 0;
    final capped =
        d.length > AppState.maxHexBytes ? AppState.maxHexBytes : d.length;
    return (capped + 15) ~/ 16;
  }

  @override
  Widget build(BuildContext context) {
    final s = widget.state;
    final d = s.data;
    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(10, 6, 10, 6),
        child: Row(children: [
          Expanded(
            child: Text(
              d == null
                  ? '未加载数据'
                  : '${s.dataName} · ${d.length} B'
                      '${d.length > AppState.maxHexBytes ? '(已截断至 4MB)' : ''}'
                      ' · 选中:${s.selected?.id ?? '无'}',
              style: TextStyle(fontSize: 11.5, color: Colors.grey.shade500),
              overflow: TextOverflow.ellipsis,
            ),
          ),
          SizedBox(
            width: 170,
            child: TextField(
              controller: _jump,
              onSubmitted: (_) => _doJump(),
              decoration: InputDecoration(
                hintText: '跳转 offset(如 0x2a)',
                isDense: true,
                contentPadding:
                    const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                border: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(8)),
              ),
              style: const TextStyle(fontSize: 12),
            ),
          ),
        ]),
      ),
      Expanded(
        child: Container(
          color: const Color(0xFF0d1117),
          child: d == null
              ? const Center(
                  child: Text('未加载数据',
                      style: TextStyle(color: Colors.grey)))
              : ListView.builder(
                  controller: _ctrl,
                  itemExtent: _rowH,
                  itemCount: _rowCount,
                  itemBuilder: (context, row) => _hexRow(d, row),
                ),
        ),
      ),
    ]);
  }

  Widget _hexRow(Uint8ListLike d, int row) {
    final s = widget.state;
    final off = row * 16;
    final end = math.min(d.length, off + 16);
    final sel = s.selected;
    final selStart = sel?.start;
    final selEnd = sel?.end;

    final spans = <TextSpan>[
      TextSpan(
          text: '${off.toRadixString(16).padLeft(8, '0')}  ',
          style: TextStyle(color: Colors.grey.shade600)),
    ];
    for (var i = off; i < off + 16; i++) {
      String hex;
      if (i < d.length) {
        hex = d[i].toRadixString(16).padLeft(2, '0');
      } else {
        hex = '  ';
      }
      final inRange = selStart != null &&
          selEnd != null &&
          i >= selStart &&
          i < selEnd;
      final first = inRange && i == selStart;
      spans.add(TextSpan(
        text: '$hex ',
        style: TextStyle(
          color: inRange
              ? Colors.white
              : (i < d.length ? const Color(0xFFd8e0ea) : Colors.transparent),
          backgroundColor: inRange
              ? (first
                  ? const Color(0xFF3e6cb0)
                  : const Color(0xFF2b4a77))
              : null,
        ),
      ));
    }
    final ascii = StringBuffer();
    for (var i = off; i < off + 16; i++) {
      if (i < d.length) {
        final b = d[i];
        ascii.write(b >= 32 && b < 127 ? String.fromCharCode(b) : '.');
      }
    }
    spans.add(TextSpan(
        text: ' |$ascii|', style: TextStyle(color: Colors.grey.shade500)));

    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: () {
        final n = s.nodeAt(off);
        if (n != null) {
          s.select(n);
        }
      },
      child: SizedBox(
        height: _rowH,
        child: Text.rich(TextSpan(children: spans),
            style: const TextStyle(
                fontSize: 11.5,
                fontFamily: 'monospace',
                height: 1.0),
            maxLines: 1,
            overflow: TextOverflow.clip),
      ),
    );
  }

  void _doJump() {
    final s = widget.state;
    final raw = _jump.text.trim().toLowerCase();
    if (raw.isEmpty || s.data == null) return;
    int? off;
    if (raw.startsWith('0x')) {
      off = int.tryParse(raw.substring(2), radix: 16);
    } else {
      off = int.tryParse(raw, radix: 16) ?? int.tryParse(raw);
    }
    if (off == null || off >= s.data!.length) {
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(
          content: Text('offset 超出数据范围'),
          duration: Duration(seconds: 2)));
      return;
    }
    final row = off ~/ 16;
    if (_ctrl.hasClients) {
      _ctrl.animateTo(math.max(0.0, row * _rowH - 80),
          duration: const Duration(milliseconds: 180),
          curve: Curves.easeOut);
    }
    s.select(s.nodeAt(off) ?? s.selected);
  }
}

typedef Uint8ListLike = List<int>;
