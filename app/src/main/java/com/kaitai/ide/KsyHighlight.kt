/// .ksy(YAML 子集)语法高亮:Compose VisualTransformation(仅着色,不改文本)。
package com.kaitai.ide

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

class KsyVisualTransformation(private val palette: KsyPalette) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val src = text.text
        if (src.length > 200_000) return TransformedText(text, OffsetMapping.Identity)
        val out = AnnotatedString.Builder()
        val lines = src.split('\n')
        lines.forEachIndexed { idx, line ->
            if (idx > 0) out.append('\n')
            appendLineSpans(out, line, palette)
        }
        return TransformedText(out.toAnnotatedString(), OffsetMapping.Identity)
    }
}

private fun pushText(out: AnnotatedString.Builder, text: String, color: Color?, italic: Boolean = false) {
    if (text.isEmpty()) return
    if (color == null && !italic) { out.append(text); return }
    out.pushStyle(SpanStyle(color = color ?: Color.Unspecified, fontStyle = if (italic) FontStyle.Italic else null))
    out.append(text)
    out.pop()
}

private val keyRe = Regex("""^(\s*(-\s+)?)([A-Za-z_][\w.\-]*)(:)(.*)$""")
private val valTokRe = Regex(
    """'[^']*'""" +
    """|"[^"]*"""" +
    """|[A-Za-z_][\w.\-]*(?:::[\w\-]+)?""" +
    """|0[xX][0-9a-fA-F]+""" +
    """|-?\d+(?:\.\d+)?""" +
    """|\s+""" +
    """|\S""")
private val typeNames = setOf(
    "u1", "u2", "u4", "u8", "s1", "s2", "s4", "s8", "f4", "f8",
    "bytes", "str", "strz", "le", "be")
private val keywordNames = setOf("true", "false", "null", "none")

private fun appendLineSpans(out: AnnotatedString.Builder, line: String, palette: KsyPalette) {
    val trim = line.trim()
    if (trim.isEmpty() || trim.startsWith('#')) {
        pushText(out, line, palette.comment, italic = true)
        return
    }
    val m = keyRe.find(line)
    if (m == null) {
        pushText(out, line, null)
        return
    }
    val indent = m.groupValues[1]
    if (indent.trimStart().startsWith('-')) {
        val dashIdx = indent.indexOf('-')
        if (dashIdx > 0) {
            pushText(out, indent.substring(0, dashIdx), null)
            pushText(out, "- ", palette.dash)
        } else pushText(out, "- ", palette.dash)
    } else pushText(out, indent, null)
    val isTop = indent.trim().isEmpty()
    out.pushStyle(SpanStyle(color = palette.key, fontWeight = if (isTop) FontWeight.Bold else FontWeight.Medium))
    out.append(m.groupValues[3])
    out.pop()
    out.append(':')
    appendValueSpans(out, m.groupValues[5] ?: "", palette)
}

private fun appendValueSpans(out: AnnotatedString.Builder, rest: String, palette: KsyPalette) {
    if (rest.isEmpty()) return
    val t = rest.trim()
    if (t.startsWith('#')) { pushText(out, rest, palette.comment, italic = true); return }
    if (t == "|" || t == ">" || t.startsWith("|") || t.startsWith(">")) {
        pushText(out, rest, palette.keyword)
        return
    }
    for (m in valTokRe.findAll(rest)) {
        val tok = m.value
        if (tok.isBlank()) { out.append(tok); continue }
        if (tok.startsWith('#')) {
            pushText(out, rest.substring(m.range.first), palette.comment, italic = true)
            break
        }
        when {
            tok.startsWith("'") || tok.startsWith("\"") -> pushText(out, tok, palette.string)
            typeNames.contains(tok.lowercase()) -> pushText(out, tok, palette.type)
            keywordNames.contains(tok.lowercase()) -> pushText(out, tok, palette.keyword)
            tok.startsWith("0x") || tok.startsWith("0X") -> pushText(out, tok, palette.number)
            tok.toLongOrNull() != null || tok.toDoubleOrNull() != null -> pushText(out, tok, palette.number)
            else -> out.append(tok)
        }
    }
}
