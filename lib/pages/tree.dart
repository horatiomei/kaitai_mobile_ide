/// 解析树页:懒加载 ExpansionTile + 叶子 ListTile,选中联动 Hex。
import 'package:flutter/material.dart';
import 'package:flutter/services.dart' show Clipboard, ClipboardData;

import '../app_state.dart';
import '../engine/node.dart';

class TreePage extends StatelessWidget {
  final AppState state;
  const TreePage({super.key, required this.state});

  @override
  Widget build(BuildContext context) {
    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(6, 6, 6, 0),
        child: _statusBar(context),
      ),
      Expanded(child: _treeList(context)),
    ]);
  }

  Widget _statusBar(BuildContext context) {
    Color c;
    String text;
    if (state.root == null && state.parseError == null) {
      c = Colors.grey.shade500;
      text = '未解析:加载数据后点 ▶ 解析';
    } else if (state.parseError != null) {
      c = Colors.redAccent;
      text = '⚠ ${state.parseError}';
    } else {
      c = Colors.greenAccent;
      text = '✔ 解析成功,共 ${_count(state.root!)} 个节点';
    }
    return Row(children: [
      IconButton(
          tooltip: '重新解析',
          onPressed: () => state.parse(),
          icon: const Icon(Icons.refresh, size: 20)),
      IconButton(
          tooltip: '导出 JSON 到剪贴板',
          onPressed: () async {
            final payload = state.exportJson();
            if (payload == null) {
              _toast(context, '还没有解析结果');
              return;
            }
            await Clipboard.setData(ClipboardData(text: payload));
            if (context.mounted) _toast(context, '已复制 JSON(${payload.length} 字符)');
          },
          icon: const Icon(Icons.code, size: 20)),
      Expanded(
          child: Text(text,
              style: TextStyle(fontSize: 12, color: c),
              overflow: TextOverflow.ellipsis)),
    ]);
  }

  Widget _treeList(BuildContext context) {
    final root = state.root;
    final tiles = <Widget>[
      if (root != null)
        for (final c in root.children) NodeTile(state: state, node: c),
      if (root == null)
        const Padding(
          padding: EdgeInsets.all(16),
          child: Text('暂无解析结果',
              style: TextStyle(color: Colors.grey, fontSize: 13)),
        ),
    ];
    return ListView(shrinkWrap: false, children: tiles);
  }

  static int _count(Node n) {
    var c = 1;
    for (final k in n.children) {
      c += _count(k);
    }
    return c;
  }

  void _toast(BuildContext context, String msg) {
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(msg, style: const TextStyle(fontSize: 13)),
        duration: const Duration(seconds: 2)));
  }
}

class NodeTile extends StatelessWidget {
  final AppState state;
  final Node node;
  const NodeTile({super.key, required this.state, required this.node});

  static const _kindIcon = {
    NodeKind.struct: Icons.account_tree_outlined,
    NodeKind.array: Icons.list,
    NodeKind.bytes: Icons.data_object,
    NodeKind.scalar: Icons.tag,
    NodeKind.string: Icons.text_fields,
    NodeKind.value: Icons.calculate,
    NodeKind.skip: Icons.remove_circle_outline,
  };

  @override
  Widget build(BuildContext context) {
    final n = node;
    final icon = _kindIcon[n.kind] ?? Icons.tag;
    final color = n.error != null
        ? Colors.redAccent
        : (n.isInstance ? Colors.blueAccent : Colors.grey.shade500);
    final sub = [
      if (n.typeLabel.isNotEmpty) n.typeLabel,
      if (n.enumLabel != null) '枚举:${n.enumLabel}',
      n.displayValue(),
      if (n.start != null) '@0x${n.start!.toRadixString(16)} +${n.size()}B',
    ].join(' · ');

    if (n.kind == NodeKind.struct || n.kind == NodeKind.array) {
      return Theme(
        data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
        child: ExpansionTile(
          maintainState: true,
          iconColor: Colors.blueAccent,
          collapsedIconColor: Colors.blueAccent,
          leading: Icon(icon, size: 16, color: color),
          title: Text(n.id,
              style: TextStyle(
                  fontSize: 13.5,
                  fontWeight: FontWeight.w600,
                  fontFamily: 'monospace',
                  color: n.error != null ? Colors.redAccent : null)),
          subtitle: Text(sub,
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(fontSize: 10.5, color: Colors.grey.shade500)),
          onExpansionChanged: (_) => state.select(n),
          children: [
            for (final c in n.children) NodeTile(state: state, node: c),
            if (n.isLazy && !n.arrayExhausted)
              ListTile(
                dense: true,
                leading: const Icon(Icons.download_for_offline_outlined,
                    size: 18, color: Colors.blueAccent),
                title: Text('加载更多(已解析 ${n.children.length})',
                    style: const TextStyle(
                        fontSize: 12, color: Colors.blueAccent)),
                onTap: () => state.loadMoreArray(n),
              ),
          ],
        ),
      );
    }
    return ListTile(
      dense: true,
      contentPadding: const EdgeInsets.only(left: 12, right: 8),
      leading: Icon(icon, size: 16, color: color),
      title: Text(n.id,
          style: TextStyle(
              fontSize: 13.5,
              fontWeight: FontWeight.w600,
              fontFamily: 'monospace',
              color: n.error != null ? Colors.redAccent : null)),
      subtitle: Text(sub,
          maxLines: 2,
          overflow: TextOverflow.ellipsis,
          style: TextStyle(fontSize: 10.5, color: Colors.grey.shade500)),
      onTap: () => state.select(n),
    );
  }
}
