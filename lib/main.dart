/// Kaitai IDE Mobile — 纯 Flutter 实现。
/// 窄屏:底部 NavigationBar + IndexedStack;宽屏(≥900dp)三栏同屏。
/// 主题:预设主题切换(标题栏 🎨),界面元素 + 语法高亮联动。
import 'dart:convert';
import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import 'app_state.dart';
import 'pages/editor.dart';
import 'pages/library.dart';
import 'pages/parse_page.dart';
import 'theme.dart';
import 'version.dart';

void main() {
  runApp(const KaitaiIdeApp());
}

class KaitaiIdeApp extends StatefulWidget {
  const KaitaiIdeApp({super.key});

  @override
  State<KaitaiIdeApp> createState() => _KaitaiIdeAppState();
}

class _KaitaiIdeAppState extends State<KaitaiIdeApp> {
  final AppState _state = AppState();

  @override
  void initState() {
    super.initState();
    _state.addListener(() => mounted ? setState(() {}) : null);
    _state.init();
  }

  @override
  Widget build(BuildContext context) {
    final t = _state.theme;
    final dark = t.brightness == Brightness.dark;
    return MaterialApp(
      title: 'Kaitai IDE Mobile',
      debugShowCheckedModeBanner: false,
      themeMode: dark ? ThemeMode.dark : ThemeMode.light,
      theme: _materialTheme(t, Brightness.light),
      darkTheme: _materialTheme(t, Brightness.dark),
      home: Shell(state: _state),
    );
  }

  ThemeData _materialTheme(ThemeSpec t, Brightness b) {
    return ThemeData(
      useMaterial3: true,
      colorScheme: ColorScheme.fromSeed(seedColor: t.accent, brightness: b),
      scaffoldBackgroundColor: t.bg,
      appBarTheme: AppBarTheme(
        backgroundColor: t.bar,
        foregroundColor: b == Brightness.dark ? Colors.white : Colors.black,
      ),
      navigationBarTheme: NavigationBarThemeData(backgroundColor: t.bar),
    );
  }
}

class Shell extends StatefulWidget {
  final AppState state;
  const Shell({super.key, required this.state});

  @override
  State<Shell> createState() => _ShellState();
}

class _ShellState extends State<Shell> {
  late final AppState _state = widget.state;

  @override
  void initState() {
    super.initState();
    _state.addListener(() => mounted ? setState(() {}) : null);
  }

  Future<void> _openFile() async {
    try {
      final res = await FilePicker.platform.pickFiles(withData: false);
      final f = res?.files.single;
      if (f == null) return;
      final name = f.name;
      final path = f.path;
      if (path == null) {
        _toast('未能获取文件路径');
        return;
      }
      final lower = name.toLowerCase();
      if (lower.endsWith('.ksy') ||
          lower.endsWith('.yaml') ||
          lower.endsWith('.yml')) {
        _state.setExternalKsy(await File(path).readAsString(), name);
        _toast('已载入 .ksy:$name,点 ▶ 解析');
        return;
      }
      _toast('加载中:$name(${f.size} 字节)…');
      await _state.loadDataFile(path, name, f.size);
      if (_state.source == null) {
        _toast(_state.parseError ?? '加载失败');
        return;
      }
      _toast('解析中…');
      await Future<void>.delayed(const Duration(milliseconds: 60));
      _state.parse();
      if (MediaQuery.of(context).size.width < 900) _state.setTab(2);
      _toast(_state.parseError == null
          ? '解析完成 ✔(${_state.sourceLen} 字节,${_state.sourceKind})'
          : '解析失败:${_state.parseError}');
    } catch (e) {
      _toast('打开文件失败:$e');
    }
  }

  Future<void> _saveKsy() async {
    if (!_state.ksyDirty) {
      _toast('无未保存改动');
      return;
    }
    final defaultName = _state.ksyOriginKind == 'custom'
        ? (_state.ksyOriginName ?? 'untitled.ksy')
        : '${_state.schemaId ?? 'untitled'}.ksy';
    final ctrl = TextEditingController(text: defaultName);
    final name = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('保存到自定义格式库'),
        content: TextField(
          controller: ctrl,
          autofocus: true,
          decoration: const InputDecoration(
              labelText: '文件名', hintText: 'my_format.ksy'),
        ),
        actions: [
          TextButton(
              onPressed: () => Navigator.pop(ctx),
              child: const Text('取消')),
          FilledButton(
              onPressed: () => Navigator.pop(ctx, ctrl.text.trim()),
              child: const Text('保存')),
        ],
      ),
    );
    if (name == null || name.isEmpty) return;
    final err = await _state.saveToCustom(name);
    _toast(err == null ? '已保存:$name(文件页·自定义格式库)' : '保存失败:$err');
  }

  void _toggleSuggest() {
    _state.toggleSuggest();
    _toast(_state.suggestOn
        ? '自动补全已开启:定义页输入 ≥2 个字符试试'
        : '自动补全已关闭');
  }

  Future<void> _parse() async {
    if (_state.source == null) {
      _toast('尚未加载数据:先 📂 打开文件');
      return;
    }
    _toast('解析中…');
    await Future<void>.delayed(const Duration(milliseconds: 60));
    _state.parse();
    if (MediaQuery.of(context).size.width < 900) {
      _state.setTab(2);
    }
    if (_state.parseError != null) {
      _toast('解析失败:${_state.parseError}');
    } else {
      _toast('解析完成 ✔');
    }
  }

  Future<bool> _applyDetected() async {
    final ok = await _state.applyDetectedSchema();
    if (ok && MediaQuery.of(context).size.width < 900) {
      _state.setTab(2); // 切换后直接看解析结果
    }
    return ok;
  }

  Future<void> _pickTheme() async {
    final current = _state.themeId;
    await showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => SafeArea(
        child: ListView(shrinkWrap: true, children: [
          const Padding(
            padding: EdgeInsets.all(12),
            child: Text('选择主题',
                style: TextStyle(fontSize: 14, fontWeight: FontWeight.bold)),
          ),
          for (final t in themes)
            ListTile(
              leading: Icon(
                t.id == current ? Icons.check_circle : Icons.circle_outlined,
                color: t.id == current
                    ? t.accent
                    : (Theme.of(ctx).brightness == Brightness.dark
                        ? Colors.grey.shade600
                        : Colors.grey.shade400),
                size: 20,
              ),
              title: Text(t.name, style: const TextStyle(fontSize: 14)),
              onTap: () {
                _state.setTheme(t.id);
                Navigator.pop(ctx);
              },
            ),
        ]),
      ),
    );
  }

  void _toast(String msg) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(msg, style: const TextStyle(fontSize: 13)),
        duration: const Duration(seconds: 2)));
  }

  @override
  Widget build(BuildContext context) {
    final t = _state.theme;
    final library = LibraryPage(
        state: _state,
        onLoaded: () {
          if (MediaQuery.of(context).size.width < 900) {
            _state.setTab(1);
          }
        });
    final editor = EditorPage(state: _state, onApplyDetected: _applyDetected);
    final parse = ParsePage(state: _state);

    final wide = MediaQuery.of(context).size.width >= 900;

    return Scaffold(
      appBar: AppBar(
        title: const Text('Kaitai IDE Mobile',
            style: TextStyle(fontSize: 16, fontWeight: FontWeight.bold)),
        bottom: PreferredSize(
          preferredSize: const Size.fromHeight(18),
          child: Padding(
            padding: const EdgeInsets.only(left: 16, bottom: 2),
            child: Align(
              alignment: Alignment.centerLeft,
              child: Text('v$appVersion (${appBuild})',
                  style: TextStyle(
                      fontSize: 10.5,
                      color: b2dim(t))),
            ),
          ),
        ),
        actions: [
          IconButton(
              tooltip: '选择主题',
              onPressed: _pickTheme,
              icon: const Icon(Icons.palette_outlined)),
          IconButton(
              tooltip: _state.suggestOn ? '关闭自动补全' : '开启自动补全',
              onPressed: _toggleSuggest,
              icon: Icon(
                  _state.suggestOn
                      ? Icons.tips_and_updates
                      : Icons.highlight_off,
                  color: _state.suggestOn
                      ? Colors.amberAccent
                      : Colors.grey)))
          IconButton(
              tooltip: _state.ksyDirty ? '保存 .ksy(有未保存改动)' : '保存 .ksy',
              onPressed: _saveKsy,
              icon: Icon(Icons.save_outlined,
                  color: _state.ksyDirty ? Colors.amberAccent : null)),
          IconButton(
              tooltip: '打开文件',
              onPressed: _openFile,
              icon: const Icon(Icons.folder_open)),
          IconButton(
              tooltip: '解析',
              onPressed: _parse,
              icon: const Icon(Icons.play_arrow)),
        ],
      ),
      body: wide
          ? Row(children: [
              SizedBox(
                  width: 300,
                  child: ColoredBox(color: t.panel, child: library)),
              VerticalDivider(width: 1, color: t.divider),
              Expanded(flex: 3, child: editor),
              VerticalDivider(width: 1, color: t.divider),
              Expanded(flex: 4, child: parse),
            ])
          : IndexedStack(
              index: _state.tab,
              children: [library, editor, parse],
            ),
      bottomNavigationBar: wide
          ? null
          : NavigationBar(
              selectedIndex: _state.tab,
              onDestinationSelected: _state.setTab,
              destinations: const [
                NavigationDestination(
                    icon: Icon(Icons.folder_open_outlined),
                    selectedIcon: Icon(Icons.folder_open),
                    label: '文件'),
                NavigationDestination(
                    icon: Icon(Icons.edit_note_outlined),
                    selectedIcon: Icon(Icons.edit_note),
                    label: '定义'),
                NavigationDestination(
                    icon: Icon(Icons.account_tree_outlined),
                    selectedIcon: Icon(Icons.account_tree),
                    label: '解析'),
              ],
            ),
    );
  }

  Color b2dim(ThemeSpec t) => t.dim;
}
