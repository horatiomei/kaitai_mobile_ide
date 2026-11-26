/// 格式库页:示例文件 + 192 个官方 .ksy 分类浏览与搜索。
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
    final items = s.formats
        .where((f) => _filter.isEmpty || f.path.toLowerCase().contains(_filter))
        .toList();

    final cats = <String, List<FormatEntry>>{};
    for (final f in items) {
      final cat = f.path.split('/').first;
      cats.putIfAbsent(cat, () => []).add(f);
    }

    return Column(children: [
      Padding(
        padding: const EdgeInsets.fromLTRB(12, 10, 12, 4),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          const Text('内置格式库',
              style: TextStyle(fontSize: 16, fontWeight: FontWeight.bold)),
          Text('来自 kaitai_struct_formats(共 ${s.formats.length} 个)',
              style: TextStyle(fontSize: 11, color: Colors.grey.shade500)),
        ]),
      ),
      Padding(
        padding: const EdgeInsets.fromLTRB(12, 4, 12, 4),
        child: TextField(
          onChanged: (v) => setState(() => _filter = v.trim().toLowerCase()),
          decoration: InputDecoration(
            hintText: '搜索格式库(pcap / png / zip / elf …)',
            prefixIcon: const Icon(Icons.search, size: 20),
            isDense: true,
            border: OutlineInputBorder(borderRadius: BorderRadius.circular(8)),
          ),
        ),
      ),
      Expanded(
        child: ListView(children: [
          _sampleSection(context),
          for (final cat in cats.keys.toList()..sort())
            Theme(
              data: Theme.of(context)
                  .copyWith(dividerColor: Colors.transparent),
              child: ExpansionTile(
                maintainState: true,
                iconColor: Colors.blueAccent,
                collapsedIconColor: Colors.blueAccent,
                title: Text('$cat (${cats[cat]!.length})',
                    style: const TextStyle(
                        fontSize: 14, fontWeight: FontWeight.bold)),
                children: [
                  for (final f in cats[cat]!)
                    ListTile(
                      dense: true,
                      leading: const Icon(Icons.insert_drive_file_outlined,
                          color: Colors.blueAccent, size: 18),
                      title: Text(f.path,
                          style: const TextStyle(
                              fontSize: 12.5, fontFamily: 'monospace')),
                      trailing: Text('${f.size ~/ 1024}K',
                          style: TextStyle(
                              fontSize: 10, color: Colors.grey.shade500)),
                      onTap: () async {
                        await s.loadFormatAsset(f.path);
                        _toast(context, '已加载 ${f.path},到「定义」页 ▶ 解析');
                        widget.onLoaded?.call();
                      },
                    ),
                ],
              ),
            ),
        ]),
      ),
    ]);
  }

  Widget _sampleSection(BuildContext context) {
    final s = widget.state;
    // 示例 -> 自动配对的 .ksy(内存注册表 key)
    const samples = <String, String?>{
      'sample_raw.pcap': 'network/pcap.ksy',
      'sample_eth.pcap': 'network/pcap.ksy',
      'demo_custom.bin': 'samples/demo_custom.ksy',
    };
    return Theme(
      data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
      child: ExpansionTile(
        maintainState: true,
        initiallyExpanded: true,
        iconColor: Colors.blueAccent,
        collapsedIconColor: Colors.blueAccent,
        title: const Text('示例文件',
            style: TextStyle(fontSize: 14, fontWeight: FontWeight.bold)),
        children: [
          for (final e in samples.entries)
            ListTile(
              dense: true,
              leading: const Icon(Icons.folder_special,
                  color: Color(0xFFe8c268), size: 20),
              title: Text(e.key,
                  style: const TextStyle(
                      fontSize: 13, fontFamily: 'monospace')),
              subtitle: Text(
                  e.value == null
                      ? '示例文件'
                      : '示例 + ${e.value!.split('/').last}(自动配对)',
                  style:
                      TextStyle(fontSize: 11, color: Colors.grey.shade500)),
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

  void _toast(BuildContext context, String msg) {
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(msg, style: const TextStyle(fontSize: 13)),
          duration: const Duration(seconds: 2)),
    );
  }
}
