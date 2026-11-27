/// 定义页:.ksy 编辑器(语法高亮 + 候选 dock)+ 数据信息 + 错误行跳转。
package com.kaitai.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.ActionChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaitai.ide.AppState
import com.kaitai.ide.KsyPalette
import com.kaitai.ide.KsyVisualTransformation
import com.kaitai.ide.KsyVisualTransformation

/ 定义页:.ksy 编辑器(语法高亮 + 候选 dock)+ 数据信息 + 错误行跳转。
package com.kaitai.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.ActionChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaitai.ide.AppState
import com.kaitai.ide.KsyPalette
import com.kaitai.ide.KsyVisualTransformation
import com.kaitai.ide.KsyVisualTransformation


@Composable
fun EditorPage(state: AppState, onApplyDetected: () -> Boolean) {
    val t = state.theme
    val ctx = LocalContext.current
    var tf by remember { mutableStateOf(TextFieldValue(state.ksyText)) }
    val focusRequester = remember { FocusRequester() }
    var programmatic by remember { mutableStateOf(false) }

    // 外部更新(格式库/保存/示例)时回填
    LaunchedEffect(state.ksyText) {
        if (!programmatic && tf.text != state.ksyText) {
            tf = TextFieldValue(state.ksyText)
        }
    }

    fun jumpToLine(line1: Int) {
        val lines = tf.text.split('\n')
        var off = 0
        var li = 0
        while (li < line1 - 1 && li < lines.size) { off += lines[li].length + 1; li++ }
        programmatic = true
        tf = TextFieldValue(tf.text, selection = androidx.compose.ui.text.TextRange(off))
        programmatic = false
        focusRequester.requestFocus()
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp, 8.dp, 10.dp, 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (state.data == null) "数据:未加载(右上 📂 或文件页示例)"
                    else "数据:${state.dataName}(${state.data!!.size} 字节)",
                    fontSize = 12.sp, color = t.dim, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("schema:${state.schemaId ?: "未知"}",
                    fontSize = 11.sp, color = t.dim, fontFamily = FontFamily.Monospace,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val detected = state.detectedLabel
            val detectedId = state.detectedAsset
                ?.substringAfterLast('/')?.removeSuffix(".ksy")
            if (detected != null && detectedId != null &&
                (state.schemaId == null || detectedId != state.schemaId)) {
                ActionChip(
                    onClick = {
                        val ok = state.applyDetectedSchema()
                        android.widget.Toast.makeText(
                            ctx,
                            if (ok) "已载入匹配的 .ksy 并解析" else "载入失败(资产缺失)",
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    },
                    label = { Text("载入 $detected 格式", fontSize = 11.sp) },
                    leadingIcon = { Icon(Icons.Outlined.TravelExplore, null,
                        modifier = Modifier.height(14.dp)) },
                )
            }
        }
        // 错误行跳转
        if (state.parseError != null) {
            val el = state.errorLine()
            if (el != null) {
                Row(Modifier.padding(10.dp, 4.dp, 10.dp, 0.dp)) {
                    Text(
                        "↧ 第 ${el.first} 行  ${el.second}",
                        fontSize = 11.sp, color = Color(0xFFffa657),
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { jumpToLine(el.first) },
                    )
                }
            }
        }
        Box(Modifier.weight(1f).padding(10.dp, 8.dp, 10.dp, 6.dp)) {
            TextField(
                value = tf,
                onValueChange = {
                    programmatic = true
                    tf = it
                    state.setKsyText(it.text)
                    programmatic = false
                },
                textStyle = TextStyle(
                    fontSize = 12.5.sp, fontFamily = FontFamily.Monospace,
                    color = t.hexFg, lineHeight = 17.sp),
                modifier = Modifier.fillMaxSize().focusRequester(focusRequester),
                visualTransformation = KsyVisualTransformation(t.palette),
                decorationBox = { inner -> Box(Modifier.fillMaxSize()) { inner() } },
            )
        }
        // 候选 dock(≥2 字符触发;IME 组合中不弹)
        val suggestions = remember(tf, state.suggestOn, state.ksyText) {
            if (!state.suggestOn) emptyList() else computeSuggestions(tf, state.ksyText)
        }
        if (suggestions.isNotEmpty) {
            Row(
                Modifier.fillMaxWidth().height(44.dp).background(t.dock)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (o in suggestions) {
                    Box(
                        Modifier.padding(4.dp, 8.dp)
                            .background(t.panel, RoundedCornerShape(16.dp))
                            .clickable {
                                val sel = tf.selection
                                var start = sel.min
                                while (start > 0 &&
                                    Regex("[\\w.\\-]").containsMatchIn(
                                        tf.text.substring(start - 1, start))) start--
                                val newText = tf.text.replaceRange(
                                    start, sel.max.coerceAtLeast(start), o)
                                programmatic = true
                                tf = TextFieldValue(
                                    newText,
                                    selection = androidx.compose.ui.text.TextRange(
                                        start + o.length))
                                state.setKsyText(newText)
                                programmatic = false
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(o, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace,
                            color = t.accent)
                    }
                }
            }
        }
    }
}

private fun computeSuggestions(tf: TextFieldValue, schemaText: String): List<String> {
    if (tf.composition != null) return emptyList() // IME 组合中不弹
    val sel = tf.selection.min
    val text = tf.text
    if (sel < 0 || sel > text.length) return emptyList()
    var start = sel
    while (start > 0 && text[start - 1].isWordChar()) start--
    val frag = text.substring(start, sel)
    if (frag.length < 2 || frag.length > 24) return emptyList()
    val fl = frag.lowercase()
    val out = mutableListOf<String>()
    for (o in dict + schemaTypeNames(schemaText)) {
        val ol = o.lowercase()
        if (ol.startsWith(fl) && ol != fl) { out.add(o); if (out.size >= 6) break }
    }
    return out
}

private fun Char.isWordChar(): Boolean = isLetterOrDigit() || this == '_' || this == '.' || this == '-'

private val dict = listOf(
    "meta:", "seq:", "types:", "instances:", "enums:", "params:",
    "id: ", "type: ", "size: ", "size-eos: ", "contents: ", "encoding: ",
    "repeat: ", "repeat-expr: ", "repeat-until: ", "if: ", "enum: ",
    "valid: ", "process: ", "doc: ", "endian: ", "imports: ", "title: ",
    "value: ", "pos: ",
    "u1", "u2", "u4", "u8", "s1", "s2", "s4", "s8", "f4", "f8",
    "u2le", "u4le", "u8le", "u2be", "u4be", "u8be",
    "s2le", "s4le", "s8le", "s2be", "s4be", "s8be",
    "bytes", "str", "strz",
    "eos", "expr", "until", "le", "be", "zlib", "utf-8", "ascii",
)

private fun schemaTypeNames(text: String): List<String> {
    val idx = text.indexOf("types:")
    if (idx < 0) return emptyList()
    val lines = text.substring(idx).split('\n')
    val out = mutableListOf<String>()
    for (i in 1 until lines.size) {
        val l = lines[i]
        if (l.isBlank()) continue
        val indent = l.length - l.trimStart().length
        if (indent <= 1) break
        Regex("^\\s{2}([A-Za-z_]\\w*):").find(l)?.let { out.add(it.groupValues[1]) }
    }
    return out
}

