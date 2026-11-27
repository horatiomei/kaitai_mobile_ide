/// .ksy 编辑页:语法高亮 + 底部候选 dock 的自动补全 + 保存(标题栏 💾)。
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../app_state.dart';
import '../ksy_highlighter.dart';
import '../theme.dart';

class EditorPage extends StatefulWidget {
  final AppState state;
  final Future<bool> Function() onApplyDetected;
  const EditorPage(
      {super.key, required this.state, required this.onApplyDetected});

  @override
  State<EditorPage> createState() => _EditorPageState();
}

class _EditorPageState extends State<EditorPage> {
  late final KsyHighlighter _ctrl;
  late final FocusNode _focus;
  late final AppState _state;
  int _fragStart = 0;
  bool _programmatic = false;
  List<String> _suggestions = const [];
  bool _suggestOn = true;

  /// 补全词典:常用键(带 ": ")、类型、取值
  static const List<String> _dict = [
    'meta:', 'seq:', 'types:', 'instances:', 'enums:', 'params:',
    'id: ', 'type: ', 'size: ', 'size-eos: ', 'contents: ', 'encoding: ',
    'repeat: ', 'repeat-expr: ', 'repeat-until: ', 'if: ', 'enum: ',
    'valid: ', 'process: ', 'doc: ', 'endian: ', 'imports: ', 'title: ',
    'value: ', 'pos: ',
    'u1', 'u2', 'u4', 'u8', 's1', 's2', 's4', 's8', 'f4', 'f8',
    'u2le', 'u4le', 'u8le', 'u2be', 'u4be', 'u8be',
    's2le', 's4le', 's8le', 's2be', 's4be', 's8be',
    'bytes', 'str', 'strz',
    'eos', 'expr', 'until', 'le', 'be', 'zlib', 'utf-8', 'ascii',
  ];

  @override
  void initState() {
    super.initState();
    _state = widget.state;
    _ctrl = KsyHighlighter(text: _state.ksyText, palette: _state.theme.palette);
    _ctrl.selection = TextSelection.collapsed(offset: _ctrl.text.length);
    _focus = FocusNode();
    _suggestOn = _state.suggestOn;
    _state.addListener(_syncFromState);
    _ctrl.addListener(_recomputeSuggestions);
    _recomputeSuggestions();
  }

  void _syncFromState() {
    if (_programmatic) return;
    if (_ctrl.palette != _state.theme.palette) {
      _ctrl.palette = _state.theme.palette; // 主题切换即时生效
    }
    // 外部(格式库/持久化)更新了文本时才回填,避免干扰输入
    if (_ctrl.text != _state.ksyText) {
      _ctrl.text = _state.ksyText;
      _ctrl.selection = TextSelection.collapsed(offset: _ctrl.text.length);
      _recomputeSuggestions();
    }
    if (_state.suggestOn != _suggestOn) {
      _suggestOn = _state.suggestOn;
      _recomputeSuggestions();
    }
  }

  @override
  void dispose() {
    _state.removeListener(_syncFromState);
    _ctrl.removeListener(_recomputeSuggestions);
    _ctrl.dispose();
    _focus.dispose();
    super.dispose();
  }

  // ---------------- 自动补全(底部 dock) ----------------
  void _recomputeSuggestions() {
    if (!_suggestOn) {
      if (_suggestions.isNotEmpty) setState(() => _suggestions = const []);
      return;
    }
    final v = _ctrl.value;
    final text = v.text;
    // 输入法组合中不弹(防拼音期闪烁)
    if (v.composing.isValid) {
      if (_suggestions.isNotEmpty) setState(() => _suggestions = const []);
      return;
    }
    final sel = v.selection.baseOffset;
    if (sel < 0 || sel > text.length) {
      if (_suggestions.isNotEmpty) setState(() => _suggestions = const []);
      return;
    }
    var start = sel;
    while (start > 0 &&
        _isWordChar(text.substring(start - 1, start))) {
      start--;
    }
    _fragStart = start;
    final frag = text.substring(start, sel);
    List<String> next = const [];
    // 触发条件:词片段 >= 2 字符
    if (frag.length >= 2 && frag.length <= 24) {
      final fl = frag.toLowerCase();
      next = [];
      for (final o in [..._dict, ..._schemaTypeNames()]) {
        final ol = o.toLowerCase();
        if (ol.startsWith(fl) && ol != fl) {
          next.add(o);
          if (next.length >= 6) break;
        }
      }
    }
    final old = _suggestions;
    var same = old.length == next.length;
    if (same) {
      for (var i = 0; i < old.length; i++) {
        if (old[i] != next[i]) {
          same = false;
          break;
        }
      }
    }
    if (!same) {
      setState(() => _suggestions = next);
    }
  }

  static bool _isWordChar(String c) =>
      RegExp(r'[\w.\-]').hasMatch(c) && c != ':';

  List<String> _schemaTypeNames() {
    final t = _ctrl.text;
    final idx = t.indexOf('types:');
    if (idx < 0) return const [];
    final lines = t.substring(idx).split('\n');
    final out = <String>[];
    for (var i = 1; i < lines.length; i++) {
      final l = lines[i];
      if (l.trim().isEmpty) continue;
      final indent = l.length - l.trimLeft().length;
      if (indent <= 1) break;
      final m = RegExp(r'^\s{2}([A-Za-z_]\w*):').firstMatch(l);
      if (m != null) out.add(m.group(1)!);
    }
    return out;
  }

  void _applySuggestion(String opt) {
    final sel = _ctrl.selection.baseOffset;
    final text = _ctrl.text;
    final start = _fragStart.clamp(0, text.length);
    final end = sel.clamp(start, text.length);
    final newText = text.replaceRange(start, end, opt);
    _programmatic = true;
    _ctrl.value = TextEditingValue(
      text: newText,
      selection: TextSelection.collapsed(offset: start + opt.length),
    );
    _state.setKsyText(newText);
    _programmatic = false;
    _recomputeSuggestions();
  }

  void _jumpToLine(int line1) {
    final lines = _ctrl.text.split('\n');
    var off = 0;
    for (var i = 0; i < line1 - 1 && i < lines.length; i++) {
      off += lines[i].length + 1;
    }
    _programmatic = true;
    _ctrl.value = TextEditingValue(
      text: _ctrl.text,
      selection: TextSelection.collapsed(offset: off),
    );
    _programmatic = false;
    _focus.requestFocus();
  }

  @override
  Widget build(BuildContext context) {
    final detected = _state.detectedLabel;
    final detectedAsset = _state.detectedAsset;
    final schemaId = _state.schemaId;
    final detectedId =
        detectedAsset?.split('/').last.replaceAll(RegExp(r'\.ksy$'), '');
    final mismatch = detected != null &&
        detectedId != null &&
        (schemaId == null || detectedId != schemaId);

    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(10, 8, 10, 0),
        child: Row(children: [
          Expanded(
            child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    _state.data == null
                        ? '数据:未加载(右上 📂 或首页示例)'
                        : '数据:${_state.dataName}(${_state.data!.length} 字节)',
                    style: TextStyle(fontSize: 12, color: Colors.grey.shade500),
                    overflow: TextOverflow.ellipsis,
                  ),
                  Text('schema:${schemaId ?? '未知'}',
                      style: TextStyle(
                          fontSize: 11,
                          color: Colors.grey.shade600,
                          fontFamily: 'monospace'),
                      overflow: TextOverflow.ellipsis),
                ]),
          ),
          if (detected != null && mismatch)
            Padding(
              padding: const EdgeInsets.only(left: 8),
              child: ActionChip(
                avatar: const Icon(Icons.swap_horiz, size: 16),
                label: Text('载入 $detected 格式',
                    style: const TextStyle(fontSize: 11)),
                tooltip: '当前 schema(${schemaId ?? '未知'})与数据不符,'
                    '点击载入 $detected 对应的 .ksy 并解析',
                onPressed: () async {
                  final ok = await widget.onApplyDetected();
                  if (context.mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
                        content: Text(
                            ok ? '已载入匹配的 .ksy 并解析' : '载入失败(资产缺失)',
                            style: const TextStyle(fontSize: 13)),
                        duration: const Duration(seconds: 2)));
                  }
                },
              ),
            ),
        ]),
      ),
      if (_state.parseError != null)
        Builder(builder: (context) {
          final el = _state.errorLine();
          if (el == null) return const SizedBox.shrink();
          return Padding(
            padding: const EdgeInsets.fromLTRB(10, 4, 10, 0),
            child: Align(
              alignment: Alignment.centerLeft,
              child: ActionChip(
                avatar: const Icon(Icons.travel_explore, size: 14),
                label: Text('跳到第 ${el.$1} 行  ${el.$2}',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                        fontSize: 11, fontFamily: 'monospace')),
                onPressed: () => _jumpToLine(el.$1),
              ),
            ),
          );
        }),
      Expanded(
        child: Padding(
          padding: const EdgeInsets.all(10),
          child: TextField(
            controller: _ctrl,
            focusNode: _focus,
            maxLines: null,
            expands: true,
            textAlignVertical: TextAlignVertical.top,
            style: const TextStyle(
                fontSize: 12.5, fontFamily: 'monospace', height: 1.35),
            decoration: InputDecoration(
              border:
                  OutlineInputBorder(borderRadius: BorderRadius.circular(8)),
              contentPadding: const EdgeInsets.all(10),
            ),
            onChanged: _state.setKsyText,
          ),
        ),
      ),
      // 候选 dock:固定在编辑区底部(键盘上方),横向 chips
      if (_suggestions.isNotEmpty)
        Container(
          height: 46,
          color: _state.theme.dock,
          child: Row(children: [
            Padding(
              padding: const EdgeInsets.only(left: 10, right: 4),
              child: Icon(Icons.auto_awesome,
                  size: 14, color: Colors.grey.shade600),
            ),
            Expanded(
              child: ListView(
                scrollDirection: Axis.horizontal,
                padding: const EdgeInsets.symmetric(horizontal: 4),
                children: [
                  for (final o in _suggestions)
                    Padding(
                      padding: const EdgeInsets.symmetric(
                          horizontal: 4, vertical: 8),
                      child: ActionChip(
                        visualDensity: VisualDensity.compact,
                        label: Text(o,
                            style: const TextStyle(
                                fontSize: 11.5, fontFamily: 'monospace')),
                        onPressed: () => _applySuggestion(o),
                      ),
                    ),
                ],
              ),
            ),
          ]),
        ),
    ]);
  }
}
