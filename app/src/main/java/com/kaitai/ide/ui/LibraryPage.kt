package com.kaitai.ide.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaitai.ide.engine.loadKsy
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** 文件页:示例文件 + 最近打开 + 官方格式库 + 自定义格式库(同级折叠)。 */
@Composable
fun LibraryPage(
    state: AppState,
    onLoaded: () -> Unit,
    onAddFromPicker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    Column(modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp)) {
            Text("文件", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "选择数据与解析定义(格式库来自 kaitai_struct_formats)",
                fontSize = 11.sp,
                color = state.theme.dim,
            )
        }
        Padding12 {
            TextField(
                value = query,
                onValueChange = { query = it; searchOpen = true },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp),
                placeholder = { Text("搜索官方格式库(pcap / png / zip / elf …)", fontSize = 12.sp) },
                shape = RoundedCornerShape(8.dp),
            )
        }
        val searching = query.trim().length >= 1
        val q = query.trim().lowercase()
        val matched = state.formats.filter { q.isEmpty() || it.path.lowercase().contains(q) }

        LazyColumn(Modifier.fillMaxSize()) {
            if (searching) {
                item { SectionHeader("搜索结果(${matched.size})") }
                if (matched.isEmpty()) {
                    item { Hint("无匹配格式") }
                }
                items(matched.size) { i -> FormatRow(state, matched[i], onLoaded) }
            } else {
                item { SamplesTile(state, onLoaded) }
                if (state.recentFiles.isNotEmpty()) {
                    item { RecentTile(state, onLoaded) }
                }
                item { OfficialTile(state, onLoaded) }
                item { CustomTile(state, onLoaded, onAddFromPicker) }
            }
        }
    }
}

@Composable
private fun Padding12(content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { content() }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, Modifier.padding(16.dp), fontSize = 13.sp, color = Color(0xFF8A94A6))
}

// ---------------- 可折叠区块(ExpansionTile 等价物) ----------------

@Composable
private fun ExpandTile(
    state: AppState,
    leading: @Composable () -> Unit,
    title: String,
    subtitle: String,
    initiallyExpanded: Boolean = false,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, fontSize = 11.sp, color = state.theme.dim)
            }
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = state.theme.accent,
            )
        }
        if (expanded) {
            Column(Modifier.padding(start = 8.dp)) { content() }
        }
        HorizontalDivider(color = state.theme.divider, thickness = 0.5.dp)
    }
}

// ---------------- 示例文件 ----------------

private data class Sample(val file: String, val schemaAsset: String?)

private val samples = listOf(
    Sample("sample_raw.pcap", "formats/network/pcap.ksy"),
    Sample("sample_eth.pcap", "formats/network/pcap.ksy"),
    Sample("demo_custom.bin", "samples/demo_custom.ksy"),
)

@Composable
private fun SamplesTile(state: AppState, onLoaded: () -> Unit) {
    ExpandTile(
        state = state,
        leading = { Icon(Icons.Filled.FolderSpecial, null, tint = Color(0xFFE8C268), modifier = Modifier.size(22.dp)) },
        title = "示例文件",
        subtitle = "自带配对 schema,点开即试",
        initiallyExpanded = true,
    ) {
        for (sm in samples) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        state.loadSample(sm.file, sm.schemaAsset)
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    sm.file,
                    Modifier.weight(1f),
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    sm.schemaAsset?.split('/')?.last()?.let { "配对:$it" } ?: "示例数据",
                    fontSize = 11.sp,
                    color = state.theme.dim,
                )
            }
        }
    }
}

// ---------------- 最近打开 ----------------

@Composable
private fun RecentTile(state: AppState, onLoaded: () -> Unit) {
    ExpandTile(
        state = state,
        leading = { Icon(Icons.Filled.History, null, tint = state.theme.accent, modifier = Modifier.size(22.dp)) },
        title = "最近打开 (${state.recentFiles.size})",
        subtitle = "点击重新加载数据(文件需仍存在)",
    ) {
        state.recentFiles.forEachIndexed { idx, e ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        state.loadRecent(idx)
                        if (state.source != null) onLoaded()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    Text(
                        "${e.size} B · ${e.path}",
                        fontSize = 10.5.sp,
                        color = state.theme.dim,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ---------------- 官方格式库 ----------------

@Composable
private fun OfficialTile(state: AppState, onLoaded: () -> Unit) {
    var openCat by remember { mutableStateOf<String?>(null) }
    val cats = state.formats.groupBy { it.path.split('/').first() }.toSortedMap()

    ExpandTile(
        state = state,
        leading = { Icon(Icons.Outlined.LibraryBooks, null, tint = state.theme.accent, modifier = Modifier.size(22.dp)) },
        title = "官方格式库 (${state.formats.size})",
        subtitle = "按类别折叠,点类别再点格式",
    ) {
        for (cat in cats.keys) {
            val list = cats[cat]!!
            val catOpen = openCat == cat
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { openCat = if (catOpen) null else cat }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$cat (${list.size})",
                    Modifier.weight(1f),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                Icon(
                    if (catOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    null, tint = state.theme.accent, modifier = Modifier.size(18.dp),
                )
            }
            if (catOpen) {
                for (f in list) FormatRow(state, f, onLoaded)
            }
        }
    }
}

@Composable
private fun FormatRow(state: AppState, f: FormatEntry, onLoaded: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable {
                state.loadFormatAsset(f.path)
                onLoaded()
            }
            .padding(start = 24.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            f.path,
            Modifier.weight(1f),
            fontSize = 12.5.sp,
            fontFamily = FontFamily.Monospace,
            color = state.theme.accent,
        )
        Text("${f.size / 1024}K", fontSize = 10.sp, color = state.theme.dim)
    }
}

// ---------------- 自定义格式库 ----------------

@Composable
private fun CustomTile(state: AppState, onLoaded: () -> Unit, onAddFromPicker: () -> Unit) {
    ExpandTile(
        state = state,
        leading = { Icon(Icons.Outlined.FolderCopy, null, tint = Color(0xFF64FFDA), modifier = Modifier.size(22.dp)) },
        title = "自定义格式库 (${state.customFormats.size})",
        subtitle = "保存于 /sdcard/KaitaiIDE(文件管理器可见);➕ 添加 / 🌐 URL 导入",
    ) {
        if (state.storageDenied) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { state.ensureStoragePermission() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.WarningAmber, null,
                    tint = Color(0xFFFFB74D), modifier = Modifier.size(20.dp),
                )
                Column(Modifier.padding(start = 10.dp)) {
                    Text("需要「所有文件」权限", fontSize = 13.sp)
                    Text(
                        "点击授权;自定义 .ksy 将保存到 /sdcard/KaitaiIDE",
                        fontSize = 11.sp, color = state.theme.dim,
                    )
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onAddFromPicker() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.AddCircleOutline, null,
                tint = Color(0xFF64FFDA), modifier = Modifier.size(20.dp),
            )
            Text("从手机添加 .ksy / .yaml", Modifier.padding(start = 10.dp), fontSize = 13.sp)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { state.pendingUrlImport = true }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Public, null,
                tint = Color(0xFF64FFDA), modifier = Modifier.size(20.dp),
            )
            Text("从 URL 导入 .ksy", Modifier.padding(start = 10.dp), fontSize = 13.sp)
        }
        for (f in state.customFormats) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        state.loadCustom(f.path)
                        onLoaded()
                    }
                    .padding(start = 24.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(f.path, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
                }
                Text("${f.size / 1024}K", fontSize = 10.sp, color = state.theme.dim)
                IconButton(onClick = { state.deleteCustom(f.path) }) {
                    Icon(Icons.Outlined.Delete, null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
