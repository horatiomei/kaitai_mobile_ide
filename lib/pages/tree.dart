/// 解析页·树区:懒加载树、树搜索、节点长按菜单、JSON 导出。
import 'dart:convert';
import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart' show Clipboard, ClipboardData;

import '../app_state.dart';
import '../engine/ksy_engine.dart' show node_to_dict;
import '../engine/node.dart';

class TreePage extends StatefulWidget {
  final AppState state;
  const TreePage({super.key, required this.state});

  @override
  State<TreePage> createState() => _TreePageState();
}

class _TreePageState extends State<TreePage> {
  bool _searchOpen = false;
  String _query = '';

  AppState get state => widget.state;

  @override
  Widget build(BuildContext context) {
    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(6, 6, 6, 0),
        child: _statusBar(context),
      ),
      if (_searchOpen)
        Padding(
          padding: const EdgeInsets.fromLTRB(10, 4, 10, 4),
          child: TextField(
            autofocus: true,
            onChanged: (v) => setState(() => _query = v.trim().toLowerCase()),
            decoration: InputDecoration(
              isDense: true,
              hintText: '按字段名 / 值 / 枚举过滤解析树',
              prefixIcon: const Icon(Icons.filter_list, size: 18),
              contentPadding:
                  const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
              border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(8)),
            ),
            style: const TextStyle(fontSize: 12.5),
          ),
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
          tooltip: '过滤解析树',
          onPressed: () => setState(() => _searchOpen = !_searchOpen),
          icon: Icon(
              _searchOpen ? Icons.filter_list_alt : Icons.filter_list,
              size: 20)),
      PopupMenuButton<String>(
        tooltip: '导出 JSON',
        icon: const Icon(Icons.ios_share, size: 20),
        onSelected: _exportJson,
        itemBuilder: (_) => const [
          PopupMenuItem(value: 'copy', height: 40, child: Text('复制 JSON 到剪贴板')),
          PopupMenuItem(value: 'file', height: 40, child: Text('保存 JSON 文件…')),
        ],
      ),
      Expanded(
          child: Text(text,
              style: TextStyle(fontSize: 12, color: c),
              overflow: TextOverflow.ellipsis)),
    ]);
  }

  Future<void> _exportJson(String how) async {
    final payload = state.exportJson();
    if (payload == null) {
      _toast(context, '还没有解析结果');
      return;
    }
    if (how == 'copy') {
      await Clipboard.setData(ClipboardData(text: payload));
      if (context.mounted) _toast(context, '已复制 JSON(${payload.length} 字符)');
      return;
    }
    try {
      final bytes = utf8.encode(payload);
      final res = await FilePicker.platform.saveFile(
        fileName: 'parse_${state.dataName}.json',
        type: FileType.custom,
        allowedExtensions: const ['json'],
        bytes: bytes,
      );
      if (res == null) return;
      // 某些平台只回路径不落盘,兜底补写
      final f = File(res);
      if (!await f.exists() || await f.length() == 0) {
        await f.writeAsBytes(bytes);
      }
      if (context.mounted) _toast(context, '已保存:$res');
    } catch (e) {
      if (context.mounted) _toast(context, '保存失败:$e');
    }
  }

  // ---------------- 树列表(可过滤) ----------------
  Widget _treeList(BuildContext context) {
    final root = state.root;
    if (root == null) {
      return ListView(children: [
        if (state.parseError != null)
          Padding(
            padding: const EdgeInsets.all(16),
            child: Text('⚠ ${state.parseError}',
                style: const TextStyle(color: Colors.redAccent, fontSize: 13)),
          )
        else
          const Padding(
            padding: EdgeInsets.all(16),
            child: Text('暂无解析结果',
                style: TextStyle(color: Colors.grey, fontSize: 13)),
          ),
      ]);
    }
    if (_query.isEmpty) {
      return ListView(
          children: [for (final c in root.children) NodeTile(state: state, node: c)]);
    }
    var budget = 20000;
    final truncated = <bool>[false];
    final filtered = _filterNodes(root, _query, budget, truncated);
    return ListView(children: [
      if (truncated[0])
        const Padding(
          padding: EdgeInsets.all(8),
          child: Text('节点过多,过滤仅覆盖前 2 万个节点',
              style: TextStyle(color: Colors.grey, fontSize: 11)),
        ),
      if (filtered.isEmpty)
        const Padding(
          padding: EdgeInsets.all(16),
          child: Text('无匹配节点',
              style: TextStyle(color: Colors.grey, fontSize: 13)),
        ),
      for (final ft in filtered)
        NodeTile(state: state, node: ft.node, forcedKids: ft.kids),
    ]);
  }

  static int _count(Node n) {
    var c = 1;
    for (final k in n.children) {
      c += _count(k);
    }
    return c;
  }

  bool _hit(Node n) {
    final q = _query;
    if (n.id.toLowerCase().contains(q)) return true;
    if (n.typeLabel.toLowerCase().contains(q)) return true;
    if (n.enumLabel != null &&
        n.enumLabel!.toLowerCase().contains(q)) {
      return true;
    }
    if (n.displayValue().toLowerCase().contains(q)) return true;
    return false;
  }

  /// 返回命中的(节点, 过滤后子节点)列表;祖先节点即使不命中也保留。
  List<_FilteredNode> _filterNodes(Node n, String q, int budget, List<bool> truncated) {
    if (budget <= 0) {
      truncated[0] = true;
      return const [];
    }
    budget--;
    final kids = <_FilteredNode>[];
    for (final c in n.children) {
      if (budget <= 0) {
        truncated[0] = true;
        break;
      }
      final sub = _filterNodes(c, q, budget, truncated);
      budget -= _countFiltered(sub);
      if (sub.isNotEmpty || _hit(c)) {
        kids.add(_FilteredNode(c, sub));
      }
    }
    if (kids.isNotEmpty || _hit(n)) return [_FilteredNode(n, kids)];
    return const [];
  }

  static int _countFiltered(List<_FilteredNode> l) {
    var c = 0;
    for (final f in l) {
      c += 1 + _countFiltered(f.kids);
    }
    return c;
  }

  void _toast(BuildContext context, String msg) {
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(msg, style: const TextStyle(fontSize: 13)),
        duration: const Duration(seconds: 2)));
  }
}

class _FilteredNode {
  final Node node;
  final List<_FilteredNode> kids;
  const _FilteredNode(this.node, this.kids);
}

// ---------------- 节点瓦片 ----------------

class NodeTile extends StatelessWidget {
  final AppState state;
  final Node node;
  final List<_FilteredNode>? forcedKids; // 树过滤时的可见子集
  const NodeTile(
      {super.key, required this.state, required this.node, this.forcedKids});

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
      final kids = <Widget>[
        if (forcedKids != null)
          for (final k in forcedKids)
            NodeTile(state: state, node: k.node, forcedKids: k.kids)
        else
          for (final c in n.children) NodeTile(state: state, node: c),
      ];
      if (n.isLazy && !n.arrayExhausted && forcedKids == null) {
        kids.add(ListTile(
          dense: true,
          leading: const Icon(Icons.download_for_offline_outlined,
              size: 18, color: Colors.blueAccent),
          title: Text('加载更多(已解析 ${n.children.length})',
              style:
                  const TextStyle(fontSize: 12, color: Colors.blueAccent)),
          onTap: () => state.loadMoreArray(n),
        ));
      }
      return GestureDetector(
        onLongPress: () => _nodeMenu(context, n),
        child: Theme(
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
                style:
                    TextStyle(fontSize: 10.5, color: Colors.grey.shade500)),
            onExpansionChanged: (_) => state.select(n),
            children: kids,
          ),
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
      onLongPress: () => _nodeMenu(context, n),
    );
  }

  // ---------------- 长按菜单 ----------------
  void _nodeMenu(BuildContext context, Node n) {
    showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => SafeArea(
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          Padding(
            padding: const EdgeInsets.all(12),
            child: Text(n.id,
                style: const TextStyle(
                    fontSize: 14,
                    fontWeight: FontWeight.bold,
                    fontFamily: 'monospace')),
          ),
          ListTile(
            dense: true,
            leading: const Icon(Icons.copy_all, size: 18),
            title: const Text('复制值', style: TextStyle(fontSize: 13)),
            onTap: () {
              Navigator.pop(ctx);
              Clipboard.setData(ClipboardData(text: n.displayValue(maxLen: 4096)));
            },
          ),
          ListTile(
            dense: true,
            leading: const Icon(Icons.data_object, size: 18),
            title: const Text('复制十六进制', style: TextStyle(fontSize: 13)),
            onTap: () {
              Navigator.pop(ctx);
              Clipboard.setData(ClipboardData(text: _hexOf(n)));
            },
          ),
          ListTile(
            dense: true,
            leading: const Icon(Icons.account_tree, size: 18),
            title: const Text('复制子树 JSON', style: TextStyle(fontSize: 13)),
            onTap: () {
              Navigator.pop(ctx);
              Clipboard.setData(
                  ClipboardData(text: const JsonEncoder.withIndent('  ').convert(node_to_dict(n))));
            },
          ),
          ListTile(
            dense: true,
            leading: const Icon(Icons.grid_on, size: 18),
            title: const Text('在 Hex 中查看', style: TextStyle(fontSize: 13)),
            onTap: () {
              Navigator.pop(ctx);
              state.select(n);
              if (MediaQuery.of(context).size.width < 900) {
                state.setTab(2);
              }
            },
          ),
        ]),
      ),
    );
  }

  String _hexOf(Node n) {
    final v = n.value;
    if (v is List<int>) {
      return v.map((e) => e.toRadixString(16).padLeft(2, '0')).join(' ');
    }
    if (v is int && v >= 0) return v.toRadixString(16);
    return displayToString(n);
  }

  String displayToString(Node n) => n.displayValue(maxLen: 4096);
}
