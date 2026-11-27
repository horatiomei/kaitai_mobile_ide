/// .ksy(YAML 子集)语法高亮。
/// 通过重写 TextEditingController.buildTextSpan 实现,
/// 选择/光标/输入法行为不受影响;超大文本自动降级为纯文本。
/// 配色由 KsyPalette 驱动(随主题切换,见 lib/theme.dart)。
library;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'theme.dart';

class KsyHighlighter extends TextEditingController {
  KsyHighlighter({String? text, this.palette = githubDark.palette})
      : super(text: text);

  KsyPalette palette;

  static const int _plainLimit = 200000;

  static const Set<String> _types = {
    'u1', 'u2', 'u4', 'u8', 's1', 's2', 's4', 's8', 'f4', 'f8',
    'bytes', 'str', 'strz', 'le', 'be',
  };

  static const Set<String> _keywords = {'true', 'false', 'null', 'none'};

  static final RegExp _keyRe =
      RegExp(r'^(\s*(-\s+)?)([A-Za-z_][\w.\-]*)(:)(.*)$');

  static final RegExp _valTokRe = RegExp(
      r"'[^']*'"
      r'|"[^"]*"'
      r'|[A-Za-z_][\w.\-]*(?:::[\w\-]+)?'
      r'|0[xX][0-9a-fA-F]+'
      r'|-?\d+(?:\.\d+)?'
      r'|\s+'
      r'|\S');

  @override
  TextSpan buildTextSpan({
    required BuildContext context,
    TextStyle? style,
    required bool withComposing,
  }) {
    // 输入法组合中(如拼音预编辑)退回纯文本,保证 IME 体验
    if (withComposing && value.composing.isValid) {
      return super.buildTextSpan(
          context: context, style: style, withComposing: withComposing);
    }
    final text = this.text;
    if (text.length > _plainLimit) {
      return super.buildTextSpan(
          context: context, style: style, withComposing: withComposing);
    }
    final children = <TextSpan>[];
    final lines = text.split('\n');
    for (var i = 0; i < lines.length; i++) {
      if (i > 0) children.add(const TextSpan(text: '\n'));
      children.addAll(_lineSpans(lines[i]));
    }
    return TextSpan(style: style, children: children);
  }

  List<TextSpan> _lineSpans(String line) {
    final trim = line.trim();
    if (trim.isEmpty || trim.startsWith('#')) {
      return [
        TextSpan(text: line, style: TextStyle(color: palette.comment))
      ];
    }
    final m = _keyRe.firstMatch(line);
    if (m == null) {
      // 文档块正文等:整行普通
      return [TextSpan(text: line)];
    }
    final out = <TextSpan>[];
    final indent = m.group(1)!; // 含可能的 "- "
    if (indent.trim().startsWith('-')) {
      final dashIdx = indent.indexOf('-');
      if (dashIdx > 0) {
        out.add(TextSpan(text: indent.substring(0, dashIdx)));
        out.add(TextSpan(
            text: '- ', style: TextStyle(color: palette.dash)));
      } else {
        out.add(TextSpan(
            text: '- ', style: TextStyle(color: palette.dash)));
      }
    } else {
      out.add(TextSpan(text: indent));
    }
    final isTop = indent.trim().isEmpty;
    out.add(TextSpan(
        text: m.group(3),
        style: TextStyle(
            color: palette.key,
            fontWeight: isTop ? FontWeight.w700 : FontWeight.w500)));
    out.add(const TextSpan(text: ':'));
    out.addAll(_valueSpans(m.group(5) ?? ''));
    return out;
  }

  List<TextSpan> _valueSpans(String rest) {
    if (rest.isEmpty) return [const TextSpan(text: '')];
    final t = rest.trim();
    if (t.startsWith('#')) {
      return [TextSpan(text: rest, style: TextStyle(color: palette.comment))];
    }
    if (t == '|' || t == '>' || t.startsWith('|') || t.startsWith('>')) {
      return [
        TextSpan(text: rest, style: TextStyle(color: palette.keyword))
      ];
    }
    final out = <TextSpan>[];
    for (final m in _valTokRe.allMatches(rest)) {
      final tok = m.group(0)!;
      if (tok.trim().isEmpty) {
        out.add(TextSpan(text: tok));
        continue;
      }
      if (tok.startsWith('#')) {
        out.add(TextSpan(
            text: rest.substring(m.start),
            style: TextStyle(color: palette.comment)));
        break;
      }
      if (tok.startsWith("'") || tok.startsWith('"')) {
        out.add(TextSpan(text: tok, style: TextStyle(color: palette.string)));
      } else if (_types.contains(tok.toLowerCase())) {
        out.add(TextSpan(text: tok, style: TextStyle(color: palette.type)));
      } else if (_keywords.contains(tok.toLowerCase())) {
        out.add(
            TextSpan(text: tok, style: TextStyle(color: palette.keyword)));
      } else if (tok.startsWith('0x') || tok.startsWith('0X')) {
        out.add(TextSpan(text: tok, style: TextStyle(color: palette.number)));
      } else if (int.tryParse(tok) != null || double.tryParse(tok) != null) {
        out.add(TextSpan(text: tok, style: TextStyle(color: palette.number)));
      } else if (tok.startsWith(RegExp(r'[0-9]'))) {
        out.add(TextSpan(text: tok, style: TextStyle(color: palette.number)));
      } else {
        out.add(TextSpan(text: tok));
      }
    }
    return out;
  }
}
