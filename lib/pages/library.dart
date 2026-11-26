/// 文件页:示例文件 + 官方格式库(同级折叠),搜索时平铺命中项。
import 'package:flutter/material.dart';

import '../app_state.dart';

class LibraryPage extends StatefulWidget {
  final AppState state;
  final VoidCallback? onLoaded;
  const LibraryPage({super.key, required this.state, this.onLoaded});

  @override
  State<LibraryPage> createState() => _LibraryPageState();
}

class _LibraryPageState extends State<LibraryPage> {
  String _filter = '';

  @override
  Widget build(BuildContext context) {
    final s = widget.state;
    final searching = _filter.isNotEmpty;
    final matched = s.formats
        .where((f) => _filter.isEmpty || f.path.toLowerCase().contains(_filter))
        .toList();

    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(12, 10, 12, 4),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          const Text('文件',
              style: TextStyle(fontSize: 16, fontWeight: FontWeight.bold)),
          Text('选择数据与解析定义(格式库来自 kaitai_struct_formats)',
              style: TextStyle(fontSize: 11, color: Colors.grey.shade500)),
        ]),
      ),
      Padding(
        padding: const EdgeInsets.fromLTRB(12, 4, 12, 4),
        child: TextField(
          onChanged: (v) => setState(() => _filter = v.trim().toLowerCase()),
          decoration: InputDecoration(
            hintText: '搜索官方格式库(pcap / png / zip / elf …)',
            prefixIcon: const Icon(Icons.search, size: 20),
            isDense: true,
            border: OutlineInputBorder(borderRadius: BorderRadius.circular(8)),
          ),
        ),
      ),
      Expanded(
        child: ListView(children: searching
            ? [
                _sectionHeader('搜索结果(${matched.length})'),
                if (matched.isEmpty)
                  const Padding(
                    padding: EdgeInsets.all(16),
                    child: Text('无匹配格式',
                        style: TextStyle(color: Colors.grey, fontSize: 13)),
                  ),
                for (final f in matched) _formatTile(context, f),
              ]
            : [
                _samplesTile(context),
                _officialTile(context),
              ]),
      ),
    ]);
  }

  Widget _sectionHeader(String text) => Padding(
        padding: const EdgeInsets.fromLTRB(12, 10, 12, 4),
        child: Text(text,
            style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
      );

  ThemeData _noDivider(BuildContext context) =>
      Theme.of(context).copyWith(dividerColor: Colors.transparent);

  // ---------------- 示例文件 ----------------
  Widget _samplesTile(BuildContext context) {
    final s = widget.state;
    // 示例 -> 自动配对的 .ksy(内存注册表 key)
    const samples = <String, String?>{
      'sample_raw.pcap': 'network/pcap.ksy',
      'sample_eth.pcap': 'network/pcap.ksy',
      'demo_custom.bin': 'samples/demo_custom.ksy',
    };
    return Theme(
      data: _noDivider(context),
      child: ExpansionTile(
        maintainState: true,
        initiallyExpanded: true,
        iconColor: Colors.blueAccent,
        collapsedIconColor: Colors.blueAccent,
        leading: const Icon(Icons.folder_special,
            color: Color(0xFFe8c268), size: 22),
        title: const Text('示例文件',
            style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.bold)),
        subtitle: Text('自带配对 schema,点开即试',
            style: TextStyle(fontSize: 11, color: Colors.grey.shade500)),
        children: [
          for (final e in samples.entries)
            ListTile(
              dense: true,
              leading: const Icon(Icons.description_outlined,
                  color: Color(0xFFe8c268), size: 18),
              title: Text(e.key,
                  style: const TextStyle(
                      fontSize: 13, fontFamily: 'monospace')),
              subtitle: Text(
                  e.value == null
                      ? '示例数据'
                      : '配对:${e.value!.split('/').last}',
                  style: TextStyle(fontSize: 11, color: Colors.grey.shade500)),
              onTap: () async {
                final loaded =
                    await s.loadSampleAsset(e.key, schemaAsset: e.value);
                if (context.mounted) {
                  final pair =
                      e.value == null ? '' : ' + ${e.value!.split('/').last}';
                  _toast(context, loaded == null
                      ? '⚠ 已加载数据,但配对 schema 加载失败$pair'
                      : '已加载 ${e.key}$pair,点 ▶ 解析');
                }
                widget.onLoaded?.call();
              },
            ),
        ],
      ),
    );
  }

  // ---------------- 官方格式库 ----------------
  Widget _officialTile(BuildContext context) {
    final s = widget.state;
    final cats = <String, List<FormatEntry>>{};
    for (final f in s.formats) {
      cats.putIfAbsent(f.path.split('/').first, () => []).add(f);
    }
    return Theme(
      data: _noDivider(context),
      child: ExpansionTile(
        maintainState: true,
        iconColor: Colors.blueAccent,
        collapsedIconColor: Colors.blueAccent,
        leading: const Icon(Icons.library_books_outlined,
            color: Colors.blueAccent, size: 22),
        title: Text('官方格式库 (${s.formats.length})',
            style: const TextStyle(fontSize: 14.5, fontWeight: FontWeight.bold)),
        subtitle: Text('按类别折叠,点类别再点格式',
            style: TextStyle(fontSize: 11, color: Colors.grey.shade500)),
        children: [
          for (final cat in cats.keys.toList()..sort())
            Theme(
              data: _noDivider(context),
              child: ExpansionTile(
                maintainState: true,
                iconColor: Colors.blueAccent,
                collapsedIconColor: Colors.blueAccent,
                title: Text('$cat (${cats[cat]!.length})',
                    style: const TextStyle(fontSize: 13.5)),
                children: [
                  for (final f in cats[cat]!) _formatTile(context, f),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _formatTile(BuildContext context, FormatEntry f) => ListTile(
        dense: true,
        leading: const Icon(Icons.insert_drive_file_outlined,
            color: Colors.blueAccent, size: 18),
        title: Text(f.path,
            style:
                const TextStyle(fontSize: 12.5, fontFamily: 'monospace')),
        trailing: Text('${f.size ~/ 1024}K',
            style: TextStyle(fontSize: 10, color: Colors.grey.shade500)),
        onTap: () async {
          await widget.state.loadFormatAsset(f.path);
          if (context.mounted) {
            _toast(context, '已加载 ${f.path},到「定义」页 ▶ 解析');
          }
          widget.onLoaded?.call();
        },
      );

  void _toast(BuildContext context, String msg) {
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(msg, style: const TextStyle(fontSize: 13)),
          duration: const Duration(seconds: 2)),
    );
  }
}
