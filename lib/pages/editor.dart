/// .ksy 编辑页:语法高亮 + 自动补全 + 保存(标题栏 💾)。
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../app_state.dart';
import '../ksy_highlighter.dart';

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
    _ctrl = KsyHighlighter(text: _state.ksyText);
    _ctrl.selection = TextSelection.collapsed(offset: _ctrl.text.length);
    _focus = FocusNode();
    _state.addListener(_syncFromState);
  }

  void _syncFromState() {
    if (_programmatic) return;
    // 外部(格式库/持久化)更新了文本时才回填,避免干扰输入
    if (_ctrl.text != _state.ksyText) {
      _ctrl.text = _state.ksyText;
      _ctrl.selection = TextSelection.collapsed(offset: _ctrl.text.length);
    }
  }

  @override
  void dispose() {
    _state.removeListener(_syncFromState);
    _ctrl.dispose();
    _focus.dispose();
    super.dispose();
  }

  // ---------------- 自动补全 ----------------
  Iterable<String> _options(TextEditingValue v) {
    final sel = v.selection.baseOffset;
    if (!v.selection.isValid || sel < 0 || sel > v.text.length) {
      return const Iterable.empty();
    }
    var start = sel;
    while (start > 0 &&
        RegExp(r'[\w.\-]').hasMatch(v.text.substring(start - 1, start))) {
      start--;
    }
    if (sel == start) return const Iterable.empty();
    _fragStart = start;
    final frag = v.text.substring(start, sel).toLowerCase();
    if (frag.isEmpty) return const Iterable.empty();
    final out = <String>[];
    for (final o in [..._dict, ..._schemaTypeNames()]) {
      final ol = o.toLowerCase();
      if (ol.startsWith(frag) && ol != frag) {
        out.add(o);
        if (out.length >= 8) break;
      }
    }
    return out;
  }

  List<String> _schemaTypeNames() {
    final t = _state.ksyText;
    final idx = t.indexOf('types:');
    if (idx < 0) return const [];
    // types: 块 = 从该行起到下一个缩进 ≤1 的非空行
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
                    style:
                        TextStyle(fontSize: 12, color: Colors.grey.shade500),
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
      Expanded(
        child: Padding(
          padding: const EdgeInsets.all(10),
          child: RawAutocomplete<String>(
            textEditingController: _ctrl,
            focusNode: _focus,
            optionsBuilder: _options,
            onSelected: _applySuggestion,
            optionsViewBuilder: (context, onSelected, options) => Align(
              alignment: Alignment.topLeft,
              child: Material(
                elevation: 6,
                borderRadius: BorderRadius.circular(8),
                child: ConstrainedBox(
                  constraints: const BoxConstraints(maxHeight: 220),
                  child: ListView(
                    padding: EdgeInsets.zero,
                    shrinkWrap: true,
                    children: [
                      for (final o in options)
                        ListTile(
                          dense: true,
                          visualDensity: VisualDensity.compact,
                          title: Text(o,
                              style: const TextStyle(
                                  fontSize: 12.5, fontFamily: 'monospace')),
                          onTap: () => onSelected(o),
                        ),
                    ],
                  ),
                ),
              ),
            ),
            fieldViewBuilder: (context, ctrl, focus, onSubmitted) => TextField(
              controller: _ctrl,
              focusNode: _focus,
              maxLines: null,
              expands: true,
              textAlignVertical: TextAlignVertical.top,
              style: const TextStyle(
                  fontSize: 12.5, fontFamily: 'monospace', height: 1.35),
              decoration: InputDecoration(
                border: OutlineInputBorder(
                    borderRadius: BorderRadius.circular(8)),
                contentPadding: const EdgeInsets.all(10),
              ),
              onChanged: _state.setKsyText,
            ),
          ),
        ),
      ),
    ]);
  }
}
