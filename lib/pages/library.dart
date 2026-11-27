/// 文件页:示例文件 + 最近打开 + 官方格式库 + 自定义格式库(同级折叠)。
import 'dart:convert';
import 'dart:io';

import 'dart:convert';
import 'dart:io';

import 'package:file_picker/file_picker.dart';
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
                if (s.recentFiles.isNotEmpty) _recentTile(context),
                _officialTile(context),
                _customTile(context),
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

  // ---------------- 自定义格式库 ----------------
  Widget _customTile(BuildContext context) {
    final s = widget.state;
    return Theme(
      data: _noDivider(context),
      child: ExpansionTile(
        maintainState: true,
        iconColor: Colors.blueAccent,
        collapsedIconColor: Colors.blueAccent,
        leading: const Icon(Icons.folder_copy_outlined,
            color: Colors.tealAccent, size: 22),
        title: Text('自定义格式库 (${s.customFormats.length})',
            style:
                const TextStyle(fontSize: 14.5, fontWeight: FontWeight.bold)),
        subtitle: Text('保存于 /sdcard/KaitaiIDE(文件管理器可见);点 ➕ 添加 .ksy',
            style: TextStyle(fontSize: 11, color: Colors.grey.shade500)),
        children: [
          if (s.storageDenied)
            ListTile(
              dense: true,
              leading: const Icon(Icons.warning_amber_rounded,
                  color: Colors.orange, size: 20),
              title: const Text('需要「所有文件」权限',
                  style: TextStyle(fontSize: 13)),
              subtitle: Text('点击授权;自定义 .ksy 将保存到 /sdcard/KaitaiIDE',
                  style: TextStyle(fontSize: 11, color: Colors.grey.shade500)),
              onTap: () async {
                final ok = await s.ensureStoragePermission();
                if (context.mounted) {
                  _toast(context, ok
                      ? '已授权 ✓ 旧文件已迁移'
                      : '仍未授权:系统设置 → 应用 → 权限 → 文件');
                }
              },
            ),
          ListTile(
            dense: true,
            leading: const Icon(Icons.public, color: Colors.tealAccent, size: 20),
            title: const Text('从 URL 导入 .ksy',
                style: TextStyle(fontSize: 13)),
            onTap: () => _importFromUrl(context, s),
          ),
          ListTile(
            dense: true,
            leading: const Icon(Icons.add_circle_outline,
                color: Colors.tealAccent, size: 20),
            title: const Text('从手机添加 .ksy / .yaml',
                style: TextStyle(fontSize: 13)),
            onTap: () async {
              try {
                final res = await FilePicker.platform.pickFiles(
                    allowMultiple: true, withData: true, type: FileType.any);
                if (res == null) return;
                var added = 0;
                for (final f in res.files) {
                  final n = f.name.toLowerCase();
                  if (f.bytes == null ||
                      !(n.endsWith('.ksy') ||
                          n.endsWith('.yaml') ||
                          n.endsWith('.yml'))) {
                    continue;
                  }
                  await s.addCustomKsy(f.name, f.bytes!);
                  added++;
                }
                if (context.mounted) {
                  _toast(context, added == 0 ? '未选择 .ksy 文件' : '已添加 $added 个');
                }
              } catch (e) {
                if (context.mounted) _toast(context, '添加失败: $e');
              }
            },
          ),
          for (final f in s.customFormats)
            ListTile(
              dense: true,
              leading: const Icon(Icons.insert_drive_file_outlined,
                  color: Colors.tealAccent, size: 18),
              title: Text(f.path,
                  style: const TextStyle(
                      fontSize: 12.5, fontFamily: 'monospace')),
              trailing: Row(mainAxisSize: MainAxisSize.min, children: [
                Text('${f.size ~/ 1024}K',
                    style: TextStyle(fontSize: 10, color: Colors.grey.shade500)),
                IconButton(
                  visualDensity: VisualDensity.compact,
                  icon: const Icon(Icons.delete_outline, size: 18),
                  onPressed: () async {
                    await s.deleteCustom(f.path);
                    if (context.mounted) _toast(context, '已删除 ${f.path}');
                  },
                ),
              ]),
              onTap: () async {
                await s.loadCustom(f.path);
                if (context.mounted) {
                  _toast(context, '已加载 ${f.path},到「定义」页 ▶ 解析');
                }
                widget.onLoaded?.call();
              },
            ),
        ],
      ),
    );
  }

  Future<void> _importFromUrl(BuildContext context, AppState s) async {
    final ctrl = TextEditingController();
    final url = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('从 URL 导入 .ksy'),
        content: TextField(
          controller: ctrl,
          autofocus: true,
          decoration: const InputDecoration(
            hintText: 'https://raw.githubusercontent.com/.../xx.ksy',
            labelText: 'URL(需指向 .ksy / .yaml 文件)',
          ),
        ),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx), child: const Text('取消')),
          FilledButton(
              onPressed: () => Navigator.pop(ctx, ctrl.text.trim()),
              child: const Text('导入')),
        ],
      ),
    );
    if (url == null || url.isEmpty) return;
    try {
      final name = url.split('?').first.split('/').last;
      final lower = name.toLowerCase();
      if (!(lower.endsWith('.ksy') ||
          lower.endsWith('.yaml') ||
          lower.endsWith('.yml'))) {
        if (context.mounted) _toast(context, 'URL 需指向 .ksy / .yaml 文件');
        return;
      }
      final text = await _httpGetText(url);
      await s.addCustomKsy(name, utf8.encode(text));
      if (context.mounted) _toast(context, '已导入 $name(${text.length} 字符)');
    } catch (e) {
      if (context.mounted) _toast(context, '导入失败:$e');
    }
  }

  Future<String> _httpGetText(String url) async {
    final client = HttpClient();
    client.connectionTimeout = const Duration(seconds: 15);
    try {
      final req = await client.getUrl(Uri.parse(url));
      final resp = await req.close();
      if (resp.statusCode != 200) {
        throw 'HTTP ${resp.statusCode}';
      }
      return await resp.transform(utf8.decoder).join();
    } finally {
      client.close();
    }
  }

  Widget _recentTile(BuildContext context) {
    final s = widget.state;
    return Theme(
      data: _noDivider(context),
      child: ExpansionTile(
        maintainState: true,
        iconColor: Colors.blueAccent,
        collapsedIconColor: Colors.blueAccent,
        leading:
            const Icon(Icons.history, color: Colors.blueAccent, size: 22),
        title: Text('最近打开 (${s.recentFiles.length})',
            style:
                const TextStyle(fontSize: 14.5, fontWeight: FontWeight.bold)),
        subtitle: Text('点击重新加载数据(文件需仍存在)',
            style: TextStyle(fontSize: 11, color: Colors.grey.shade500)),
        children: [
          for (var i = 0; i < s.recentFiles.length; i++)
            ListTile(
              dense: true,
              leading: const Icon(Icons.movie_creation_outlined,
                  color: Colors.blueAccent, size: 18),
              title: Text(s.recentFiles[i]['name'] as String,
                  style: const TextStyle(
                      fontSize: 13, fontFamily: 'monospace')),
              subtitle: Text(
                  '${s.recentFiles[i]['size']} B · ${(s.recentFiles[i]['path'] as String)}',
                  style:
                      TextStyle(fontSize: 10.5, color: Colors.grey.shade500),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis),
              onTap: () async {
                await s.loadRecent(i);
                if (context.mounted && s.source != null) {
                  _toast(context,
                      '已加载 ${s.dataName},点 ▶ 解析');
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
