/// .ksy 编辑页:等宽编辑器 + 数据信息(右上)+ 识别建议(右上)。
import 'package:flutter/material.dart';

import '../app_state.dart';
import '../ksy_highlighter.dart';

class EditorPage extends StatefulWidget {
  final AppState state;
  final Future<bool> Function() onApplyDetected;
  const EditorPage({super.key, required this.state, required this.onApplyDetected});

  @override
  State<EditorPage> createState() => _EditorPageState();
}

class _EditorPageState extends State<EditorPage> {
  late final KsyHighlighter _ctrl;
  late final AppState _state;

  @override
  void initState() {
    super.initState();
    _state = widget.state;
    _ctrl = KsyHighlighter(text: _state.ksyText);
    _ctrl.selection = TextSelection.collapsed(offset: _ctrl.text.length);
    _state.addListener(_syncFromState);
  }

  void _syncFromState() {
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
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final detected = _state.detectedLabel;
    final detectedAsset = _state.detectedAsset;
    final schemaId = _state.schemaId;
    // 识别到的格式 id(取文件名,如 network/pcap.ksy -> pcap)与当前 schema 对比
    final detectedId =
        detectedAsset?.split('/').last.replaceAll(RegExp(r'\.ksy$'), '');
    final mismatch = detected != null && detectedId != null &&
        (schemaId == null || detectedId != schemaId);

    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(10, 8, 10, 0),
        child: Row(children: [
          Expanded(
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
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
      Expanded(
        child: Padding(
          padding: const EdgeInsets.all(10),
          child: TextField(
            controller: _ctrl,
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
    ]);
  }
}
