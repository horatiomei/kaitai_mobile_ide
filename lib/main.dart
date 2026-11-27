/// Kaitai IDE Mobile — 纯 Flutter 实现。
/// 窄屏:底部 NavigationBar + IndexedStack;宽屏(≥900dp):三栏同屏。
import 'dart:convert';
import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';

import 'app_state.dart';
import 'pages/editor.dart';
import 'pages/library.dart';
import 'pages/parse_page.dart';
import 'version.dart';

void main() {
  runApp(const KaitaiIdeApp());
}

class KaitaiIdeApp extends StatelessWidget {
  const KaitaiIdeApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Kaitai IDE Mobile',
      debugShowCheckedModeBanner: false,
      themeMode: ThemeMode.dark,
      theme: ThemeData(
        useMaterial3: true,
        colorScheme: ColorScheme.fromSeed(
            seedColor: Colors.blue, brightness: Brightness.light),
      ),
      darkTheme: ThemeData(
        useMaterial3: true,
        colorScheme: ColorScheme.fromSeed(
            seedColor: Colors.blue, brightness: Brightness.dark),
        scaffoldBackgroundColor: const Color(0xFF141a22),
        appBarTheme: const AppBarTheme(backgroundColor: Color(0xFF1e2530)),
        navigationBarTheme:
            const NavigationBarThemeData(backgroundColor: Color(0xFF1e2530)),
      ),
      home: const Shell(),
    );
  }
}

class Shell extends StatefulWidget {
  const Shell({super.key});

  @override
  State<Shell> createState() => _ShellState();
}

class _ShellState extends State<Shell> {
  final AppState _state = AppState();

  @override
  void initState() {
    super.initState();
    _state.addListener(() => mounted ? setState(() {}) : null);
    _state.init();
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

  void _toast(String msg) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(msg, style: const TextStyle(fontSize: 13)),
        duration: const Duration(seconds: 2)));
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

  @override
  Widget build(BuildContext context) {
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
                      fontSize: 10.5, color: Colors.grey.shade500)),
            ),
          ),
        ),
        actions: [
          IconButton(
              tooltip: _state.suggestOn ? '关闭自动补全' : '开启自动补全',
              onPressed: _state.toggleSuggest,
              icon: Icon(_state.suggestOn
                  ? Icons.tips_and_updates
                  : Icons.tips_and_updates_outlined)),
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
                  child: ColoredBox(
                      color: const Color(0xFF10161d), child: library)),
              const VerticalDivider(width: 1, color: Color(0xFF0c1014)),
              Expanded(flex: 3, child: editor),
              const VerticalDivider(width: 1, color: Color(0xFF0c1014)),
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
}
