/// .ksy 编辑页:等宽编辑器 + 解析按钮 + 数据信息。
import 'package:flutter/material.dart';

import '../app_state.dart';

class EditorPage extends StatefulWidget {
  final AppState state;
  final VoidCallback onParse;
  const EditorPage({super.key, required this.state, required this.onParse});

  @override
  State<EditorPage> createState() => _EditorPageState();
}

class _EditorPageState extends State<EditorPage> {
  late final TextEditingController _ctrl;
  late final AppState _state;

  @override
  void initState() {
    super.initState();
    _state = widget.state;
    _ctrl = TextEditingController(text: _state.ksyText);
    _ctrl.selection =
        TextSelection.collapsed(offset: _ctrl.text.length);
    _state.addListener(_syncFromState);
  }

  void _syncFromState() {
    // 外部(格式库/持久化)更新了文本时才回填,避免干扰输入
    if (_ctrl.text != _state.ksyText) {
      _ctrl.text = _state.ksyText;
      _ctrl.selection =
          TextSelection.collapsed(offset: _ctrl.text.length);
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
    final detected = _state.detectedAsset;
    final schemaId = _state.schemaId;
    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(10, 8, 10, 0),
        child: Row(children: [
          FilledButton.icon(
            onPressed: widget.onParse,
            icon: const Icon(Icons.play_arrow, size: 18),
            label: const Text('解析'),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text(
                _state.data == null
                    ? '数据:未加载'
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
          if (detected != null)
            ActionChip(
              avatar: const Icon(Icons.auto_awesome, size: 16),
              label: Text('识别为 ${_state.detectedLabel} · 切换',
                  style: const TextStyle(fontSize: 11)),
              onPressed: () async {
                await _state.applyDetectedSchema();
                if (context.mounted) {
                  ScaffoldMessenger.of(context).showSnackBar(SnackBar(
                      content: Text(
                          '已切换到 ${_state.detectedLabel} 对应的 .ksy 并重新解析',
                          style: const TextStyle(fontSize: 13)),
                      duration: const Duration(seconds: 2)));
                }
              },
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
