package com.kaitai.ide.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/** .ksy(YAML 子集)语法高亮 → AnnotatedString(颜色级变换,不影响光标)。 */
fun highlightKsy(text: String, p: KsyPalette): AnnotatedString = buildAnnotatedString {
    val types = setOf(
        "u1", "u2", "u4", "u8", "s1", "s2", "s4", "s8", "f4", "f8",
        "bytes", "str", "strz", "le", "be",
    )
    val keywords = setOf("true", "false", "null", "none")
    val keyRe = Regex("^(\\s*(-\\s+)?)([A-Za-z_][\\w.\\-]*)(:)(.*)$")
    val valTokRe = Regex(
        "'[^']*'" +
            "|\"[^\"]*\"" +
            "|[A-Za-z_][\\w.\\-]*(?:::[\\w\\-]+)?" +
            "|0[xX][0-9a-fA-F]+" +
            "|-?\\d+(?:\\.\\d+)?" +
            "|\\s+" +
            "|\\S"
    )

    val lines = text.split('\n')
    lines.forEachIndexed { i, line ->
        if (i > 0) append('\n')
        val trim = line.trim()
        if (trim.isEmpty() || trim.startsWith("#")) {
            withStyle(SpanStyle(color = p.comment, fontStyle = FontStyle.Italic)) { append(line) }
            return@forEachIndexed
        }
        val m = keyRe.find(line)
        if (m == null) {
            append(line) // 文档块正文等
            return@forEachIndexed
        }
        val indent = m.groupValues[1]
        if (indent.trim().startsWith("-")) {
            val dashIdx = indent.indexOf('-')
            if (dashIdx > 0) append(indent.substring(0, dashIdx))
            withStyle(SpanStyle(color = p.dash)) { append("- ") }
        } else {
            append(indent)
        }
        val isTop = indent.trim().isEmpty()
        withStyle(SpanStyle(
            color = p.key,
            fontWeight = if (isTop) FontWeight.Bold else FontWeight.Medium,
        )) { append(m.groupValues[3]) }
        append(":")
        // 值部分:逐 token 着色
        val rest = m.groupValues[5] ?: ""
        if (rest.trim().startsWith("#")) {
            withStyle(SpanStyle(color = p.comment)) { append(rest) }
            return@forEachIndexed
        }
        if (rest.trim().startsWith("|") || rest.trim().startsWith(">")) {
            withStyle(SpanStyle(color = p.keyword)) { append(rest) }
            return@forEachIndexed
        }
        var commentStart = -1
        for (vm in valTokRe.findAll(rest)) {
            val tok = vm.value
            if (tok.trim().isEmpty()) {
                append(tok)
                continue
            }
            if (tok.startsWith("#")) {
                commentStart = vm.range.first
                break
            }
            when {
                tok.startsWith("'") || tok.startsWith("\"") ->
                    withStyle(SpanStyle(color = p.string)) { append(tok) }
                types.contains(tok.lowercase()) ->
                    withStyle(SpanStyle(color = p.type)) { append(tok) }
                keywords.contains(tok.lowercase()) ->
                    withStyle(SpanStyle(color = p.keyword)) { append(tok) }
                tok.startsWith("0x") || tok.startsWith("0X") ->
                    withStyle(SpanStyle(color = p.number)) { append(tok) }
                tok.toLongOrNull() != null || tok.toDoubleOrNull() != null ->
                    withStyle(SpanStyle(color = p.number)) { append(tok) }
                tok.first().isDigit() ->
                    withStyle(SpanStyle(color = p.number)) { append(tok) }
                else -> append(tok)
            }
        }
        if (commentStart >= 0) {
            withStyle(SpanStyle(color = p.comment)) { append(rest.substring(commentStart)) }
        }
    }
}
