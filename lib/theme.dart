/// 预设主题:界面元素配色 + 语法高亮配色。
/// 仅预设、无自定义、无字体、无预览——数据驱动,包体增量可忽略。
library;

import 'package:flutter/material.dart';

/// .ksy 语法高亮配色
class KsyPalette {
  final Color comment, key, dash, type, number, string, keyword;
  const KsyPalette({
    required this.comment,
    required this.key,
    required this.dash,
    required this.type,
    required this.number,
    required this.string,
    required this.keyword,
  });
}

class ThemeSpec {
  final String id;
  final String name;
  final Brightness brightness;

  // 界面元素
  final Color bg; // 页面背景
  final Color bar; // 应用栏 / 导航栏 / 分割条手柄
  final Color panel; // 侧栏 / 面板
  final Color divider;
  final Color accent; // 主强调(种子色)
  final Color dim; // 次要文字
  final Color dock; // 候选 dock / 次级容器

  // Hex 视图
  final Color hexBg;
  final Color hexFg;
  final Color hl; // 选中区
  final Color hlStrong; // 选中区首行
  final Color hlFg; // 选中区内文字

  final KsyPalette palette;

  const ThemeSpec({
    required this.id,
    required this.name,
    required this.brightness,
    required this.bg,
    required this.bar,
    required this.panel,
    required this.divider,
    required this.accent,
    required this.dim,
    required this.dock,
    required this.hexBg,
    required this.hexFg,
    required this.hl,
    required this.hlStrong,
    required this.hlFg,
    required this.palette,
  });
}

const githubDarkPalette = KsyPalette(
  comment: Color(0xFF8b949e),
  key: Color(0xFF79c0ff),
  dash: Color(0xFFff7b72),
  type: Color(0xFFffa657),
  number: Color(0xFFa5d6ff),
  string: Color(0xFF7ee787),
  keyword: Color(0xFFd2a8ff),
);

const githubDark = ThemeSpec(
  id: 'github-dark',
  name: '深空(默认)',
  brightness: Brightness.dark,
  bg: Color(0xFF141a22),
  bar: Color(0xFF1e2530),
  panel: Color(0xFF10161d),
  divider: Color(0xFF0c1014),
  accent: Color(0xFF4f8cff),
  dim: Color(0xFF8a94a6),
  dock: Color(0xFF1b2330),
  hexBg: Color(0xFF0d1117),
  hexFg: Color(0xFFd8e0ea),
  hl: Color(0xFF2b4a77),
  hlStrong: Color(0xFF3e6cb0),
  hlFg: Colors.white,
  palette: githubDarkPalette,
);

const graphite = ThemeSpec(
  id: 'graphite',
  name: '石墨',
  brightness: Brightness.dark,
  bg: Color(0xFF141619),
  bar: Color(0xFF1d2024),
  panel: Color(0xFF101214),
  divider: Color(0xFF0b0d0f),
  accent: Color(0xFF9aa4ae),
  dim: Color(0xFF8b949e),
  dock: Color(0xFF1d2024),
  hexBg: Color(0xFF0f1113),
  hexFg: Color(0xFFc9d1d9),
  hl: Color(0xFF33383d),
  hlStrong: Color(0xFF444c55),
  hlFg: Colors.white,
  palette: KsyPalette(
    comment: Color(0xFF928374),
    key: Color(0xFF83a598),
    dash: Color(0xFFfb4934),
    type: Color(0xFFfabd2f),
    number: Color(0xFFb8bb26),
    string: Color(0xFFb8bb26),
    keyword: Color(0xFFd3869b),
  ),
);

const forest = ThemeSpec(
  id: 'forest',
  name: '森野',
  brightness: Brightness.dark,
  bg: Color(0xFF0f1512),
  bar: Color(0xFF15201a),
  panel: Color(0xFF0c110e),
  divider: Color(0xFF09100c),
  accent: Color(0xFF3fbf7f),
  dim: Color(0xFF7d9b8c),
  dock: Color(0xFF15201a),
  hexBg: Color(0xFF0b100d),
  hexFg: Color(0xFFcfe8db),
  hl: Color(0xFF1c4433),
  hlStrong: Color(0xFF2a6b50),
  hlFg: Colors.white,
  palette: KsyPalette(
    comment: Color(0xFF6e8b7d),
    key: Color(0xFF8ddb8c),
    dash: Color(0xFFff7b72),
    type: Color(0xFF56d364),
    number: Color(0xFFa5d6ff),
    string: Color(0xFFe3b341),
    keyword: Color(0xFFd2a8ff),
  ),
);

const warmNight = ThemeSpec(
  id: 'warm-night',
  name: '暖夜',
  brightness: Brightness.dark,
  bg: Color(0xFF191210),
  bar: Color(0xFF241a14),
  panel: Color(0xFF120d0a),
  divider: Color(0xFF0f0a07),
  accent: Color(0xFFffb454),
  dim: Color(0xFFa08a75),
  dock: Color(0xFF241a14),
  hexBg: Color(0xFF120d0a),
  hexFg: Color(0xFFe8d8c8),
  hl: Color(0xFF4d3a24),
  hlStrong: Color(0xFF6b4f2e),
  hlFg: Colors.white,
  palette: KsyPalette(
    comment: Color(0xFFa08a75),
    key: Color(0xFFffb454),
    dash: Color(0xFFf07171),
    type: Color(0xFF82aaff),
    number: Color(0xFFf78c6c),
    string: Color(0xFFc3e88d),
    keyword: Color(0xFFc792ea),
  ),
);

const daylight = ThemeSpec(
  id: 'daylight',
  name: '日间',
  brightness: Brightness.light,
  bg: Color(0xFFf6f8fa),
  bar: Color(0xFFeaeef2),
  panel: Color(0xFFffffff),
  divider: Color(0xFFd0d7de),
  accent: Color(0xFF0969da),
  dim: Color(0xFF57606a),
  dock: Color(0xFFeaeef2),
  hexBg: Color(0xFFffffff),
  hexFg: Color(0xFF24292f),
  hl: Color(0xFFcfe3ff),
  hlStrong: Color(0xFFa8ceff),
  hlFg: Color(0xFF1b1f24),
  palette: KsyPalette(
    comment: Color(0xFF6e7781),
    key: Color(0xFF0550ae),
    dash: Color(0xFFcf222e),
    type: Color(0xFF953800),
    number: Color(0xFF0550ae),
    string: Color(0xFF0a3069),
    keyword: Color(0xFF8250df),
  ),
);

const List<ThemeSpec> themes = [githubDark, graphite, forest, warmNight, daylight];

ThemeSpec themeById(String id) =>
    themes.firstWhere((t) => t.id == id, orElse: () => githubDark);
