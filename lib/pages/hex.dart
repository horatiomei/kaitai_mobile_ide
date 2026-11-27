/// Hex 视图:字节级高亮(逐字节 TextSpan)、跳转、点击反查节点、随树选择滚动。
import 'dart:convert' show utf8;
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
  final TextEditingController _searchCtrl = TextEditingController();
  bool _searchOpen = false;
  String _searchMode = 'hex'; // hex | text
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
    _searchCtrl.dispose();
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
    final s = widget.state;
    if (s.source == null) return 0;
    final capped = s.sourceLen > AppState.maxHexBytes
        ? AppState.maxHexBytes
        : s.sourceLen;
    return (capped + 15) ~/ 16;
  }

  @override
  Widget build(BuildContext context) {
    final s = widget.state;
    final has = s.source != null;
    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(10, 6, 10, 6),
        child: Row(children: [
          Expanded(
            child: Text(
              !has
                  ? '未加载数据'
                  : '${s.dataName} · ${s.sourceLen} B(${s.sourceKind})'
                      '${s.sourceLen > AppState.maxHexBytes ? '(Hex 截断至 64MB,可用跳转)' : ''}'
                      ' · 选中:${s.selected?.id ?? '无'}',
              style: TextStyle(fontSize: 11.5, color: Colors.grey.shade500),
              overflow: TextOverflow.ellipsis,
            ),
          ),
          IconButton(
            visualDensity: VisualDensity.compact,
            tooltip: '搜索(HEX/文本)',
            onPressed: () => setState(() => _searchOpen = !_searchOpen),
            icon: const Icon(Icons.search, size: 20)),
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
      if (_searchOpen)
        Padding(
          padding: const EdgeInsets.fromLTRB(10, 0, 10, 6),
          child: Row(children: [
            SizedBox(
              width: 150,
              child: TextField(
                controller: _searchCtrl,
                onSubmitted: (_) => _doSearch(),
                decoration: InputDecoration(
                  isDense: true,
                  hintText: _searchMode == 'hex'
                      ? 'HEX 如 d4c3b2a1'
                      : '文本内容',
                  contentPadding: const EdgeInsets.symmetric(
                      horizontal: 10, vertical: 6),
                  border: OutlineInputBorder(
                      borderRadius: BorderRadius.circular(8)),
                ),
                style: const TextStyle(fontSize: 12),
              ),
            ),
            const SizedBox(width: 8),
            ChoiceChip(
              label: const Text('HEX', style: TextStyle(fontSize: 11)),
              selected: _searchMode == 'hex',
              onSelected: (_) => setState(() => _searchMode = 'hex'),
              visualDensity: VisualDensity.compact,
            ),
            const SizedBox(width: 4),
            ChoiceChip(
              label: const Text('文本', style: TextStyle(fontSize: 11)),
              selected: _searchMode == 'text',
              onSelected: (_) => setState(() => _searchMode = 'text'),
              visualDensity: VisualDensity.compact,
            ),
            const SizedBox(width: 8),
            FilledButton.tonal(
              onPressed: _doSearch,
              style: FilledButton.styleFrom(
                  padding: const EdgeInsets.symmetric(horizontal: 14),
                  visualDensity: VisualDensity.compact),
              child: const Text('搜索', style: TextStyle(fontSize: 12)),
            ),
          ]),
        ),
      if (_searchOpen && (s.searching || s.searchHits.isNotEmpty))
        Container(
          height: 36,
          color: s.theme.dock,
          child: Row(children: [
            Padding(
              padding: const EdgeInsets.only(left: 10, right: 6),
              child: Text(
                  s.searching
                      ? '搜索中… 命中 ${s.searchHits.length}'
                      : '命中 ${s.searchHits.length}${s.searchHits.length >= 300 ? '(已达上限)' : ''}',
                  style: TextStyle(fontSize: 11, color: s.theme.dim)),
            ),
            Expanded(
              child: ListView(
                scrollDirection: Axis.horizontal,
                padding: const EdgeInsets.symmetric(horizontal: 4),
                children: [
                  for (final off in s.searchHits.take(50))
                    Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 3),
                      child: ActionChip(
                        visualDensity: VisualDensity.compact,
                        label: Text('0x${off.toRadixString(16)}',
                            style: const TextStyle(
                                fontSize: 10.5, fontFamily: 'monospace')),
                        onPressed: () => _gotoOffset(off),
                      ),
                    ),
                ],
              ),
            ),
          ]),
        ),
      Expanded(
        child: Container(
          color: s.theme.hexBg,
          child: !has
              ? const Center(
                  child: Text('未加载数据',
                      style: TextStyle(color: Colors.grey)))
              : ListView.builder(
                  controller: _ctrl,
                  itemExtent: _rowH,
                  itemCount: _rowCount,
                  itemBuilder: (context, row) => _hexRow(row),
                ),
        ),
      ),
    ]);
  }

  Widget _hexRow(int row) {
    final s = widget.state;
    final src = s.source!;
    final off = row * 16;
    final end = math.min(s.sourceLen, off + 16);
    final chunk = src.slice(off, end); // 内存源为视图;文件源为窗口读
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
      if (i < end) {
        hex = chunk[i - off].toRadixString(16).padLeft(2, '0');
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
              ? s.theme.hlFg
              : (i < end ? s.theme.hexFg : Colors.transparent),
          backgroundColor: inRange
              ? (first ? s.theme.hlStrong : s.theme.hl)
              : null,
        ),
      ));
    }
    final ascii = StringBuffer();
    for (var i = off; i < end; i++) {
      final b = chunk[i - off];
      ascii.write(b >= 32 && b < 127 ? String.fromCharCode(b) : '.');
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

  void _gotoOffset(int off) {
    final s = widget.state;
    if (s.source == null) return;
    final row = off ~/ 16;
    if (_ctrl.hasClients) {
      _ctrl.animateTo(math.max(0.0, row * _rowH - 80),
          duration: const Duration(milliseconds: 180),
          curve: Curves.easeOut);
    }
    s.select(s.nodeAt(off) ?? s.selected);
  }

  Future<void> _doSearch() async {
    final s = widget.state;
    if (s.source == null) return;
    final q = _searchCtrl.text.trim();
    if (q.isEmpty) return;
    List<int> pattern;
    if (_searchMode == 'hex') {
      final hx = q.replaceAll(' ', '').replaceAll('0x', '').replaceAll('0X', '');
      if (hx.length.isOdd || hx.isEmpty) {
        if (context.mounted) {
          ScaffoldMessenger.of(context).showSnackBar(const SnackBar(
              content: Text('HEX 需要偶数位'), duration: Duration(seconds: 2)));
        }
        return;
      }
      pattern = [
        for (var i = 0; i < hx.length; i += 2)
          int.parse(hx.substring(i, i + 2), radix: 16)
      ];
    } else {
      pattern = utf8.encode(q);
    }
    if (pattern.length > 64) {
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(const SnackBar(
            content: Text('搜索串过长(≤64 字节)'),
            duration: Duration(seconds: 2)));
      }
      return;
    }
    final n = await s.searchAll(pattern);
    if (context.mounted && n == 0) {
      ScaffoldMessenger.of(context).showSnackBar(const SnackBar(
          content: Text('未找到匹配'), duration: Duration(seconds: 2)));
    }
  }

  void _doJump() {
    final s = widget.state;
    final raw = _jump.text.trim().toLowerCase();
    if (raw.isEmpty || s.source == null) return;
    int? off;
    if (raw.startsWith('0x')) {
      off = int.tryParse(raw.substring(2), radix: 16);
    } else {
      off = int.tryParse(raw, radix: 16) ?? int.tryParse(raw);
    }
    if (off == null || off >= s.sourceLen) {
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

