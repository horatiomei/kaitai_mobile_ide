/// Kaitai IDE Mobile — Kotlin/Compose 主界面。
/// 三页:文件 / 定义 / 解析(上半树、下半 Hex,分割条可拖)。
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.kaitai.ide

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TipsAndUpdates
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaitai.ide.ui.EditorPage
import com.kaitai.ide.ui.ParsePage
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val state = AppState(applicationContext)
        setContent { KaitaiIdeApp(state) }
    }
}

@Composable
fun KaitaiIdeApp(state: AppState) {
    val t = state.theme
    MaterialTheme(
        colorScheme = if (t.dark) darkColorScheme(
            primary = t.accent, background = t.bg, surface = t.panel,
        ) else lightColorScheme(
            primary = t.accent, background = t.bg, surface = t.panel,
        ),
    ) {
        Scaffold(
            containerColor = t.bg,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = t.bar),
                    title = {
                        Column {
                            Text("Kaitai IDE Mobile", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("v$appVersion ($appBuild)", fontSize = 10.sp, color = t.dim)
                        }
                    },
                    actions = {
                        IconButton(onClick = { state.showThemePicker = true }) {
                            Icon(Icons.Outlined.Palette, "选择主题")
                        }
                        IconButton(onClick = { state.toggleSuggest() }) {
                            Icon(
                                if (state.suggestOn) Icons.Filled.TipsAndUpdates
                                else Icons.Outlined.HighlightOff,
                                "自动补全",
                                tint = if (state.suggestOn) Color(0xFFFFd54F) else t.dim,
                            )
                        }
                        IconButton(onClick = { state.showSaveDialog = true }) {
                            Icon(Icons.Outlined.Save, "保存 .ksy",
                                tint = if (state.ksyDirty) Color(0xFFFFd54F) else t.dim)
                        }
                        IconButton(onClick = {
                            val activity = ctxOf()
                            pickData.launch(arrayOf("*/*"))
                        }) {
                            Icon(Icons.Filled.FolderOpen, "打开文件")
                        }
                        IconButton(onClick = { state.requestParse() }) {
                            Icon(Icons.Filled.PlayArrow, "解析")
                        }
                    },
                )
            },
            bottomBar = {
                if (screenWidthDp() < 900) {
                    NavigationBar(containerColor = t.bar) {
                        val items = listOf(
                            Triple("文件", Icons.Outlined.FolderOpen, Icons.Filled.FolderOpen),
                            Triple("定义", Icons.Outlined.EditNote, Icons.Filled.EditNote),
                            Triple("解析", Icons.Outlined.AccountTree, Icons.Filled.AccountTree),
                        )
                        items.forEachIndexed { i, (label, un, sel) ->
                            NavigationBarItem(
                                selected = state.tab == i,
                                onClick = { state.setTab(i) },
                                icon = { Icon(if (state.tab == i) sel else un, label) },
                                label = { Text(label, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            val library = FilesPage(state = state, onLoaded = { state.gotoDefine() })
            val editor = EditorPage(state = state, onApplyDetected = { state.applyDetectedAndGo() })
            val parse = ParsePage(state = state)
            val wide = screenWidthDp() >= 900
            Box(Modifier.padding(padding).fillMaxSize()) {
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.width(300.dp).fillMaxHeight().background(t.panel)) { library }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(t.divider))
                        Column(Modifier.weight(3f).fillMaxHeight()) { editor }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(t.divider))
                        Column(Modifier.weight(4f).fillMaxHeight()) { parse }
                    }
                } else {
                    when (state.tab) {
                        0 -> library
                        1 -> editor
                        else -> parse
                    }
                }
            }
        }
    }
}

// ---------- 交互逻辑(集中在 AppState,UI 只调方法) ----------

private fun ctxOf(): android.content.Context =
    throw IllegalStateException("占位:不应被调用")

// ---------- 文件页 ----------

@Composable
fun FilesPage(state: AppState, onLoaded: () -> Unit) {
    val ctx = LocalContext.current
    val t = state.theme
    var query by remember { mutableStateOf("") }
    var expSamples by remember { mutableStateOf(true) }
    var expRecent by remember { mutableStateOf(false) }
    var expOfficial by remember { mutableStateOf(false) }
    var expCustom by remember { mutableStateOf(true) }
    var expCats by remember { mutableStateOf(setOf<String>()) }
    var showUrl by remember { mutableStateOf(false) }

    val addLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        var added = 0
        for (uri in uris) {
            val name = queryDisplayName(ctx, uri) ?: continue
            val lower = name.lowercase()
            if (!(lower.endsWith(".ksy") || lower.endsWith(".yaml") || lower.endsWith(".yml"))) continue
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
            state.addCustomKsy(name, bytes)
            added++
        }
        toast(ctx, if (added == 0) "未选择 .ksy 文件" else "已添加 $added 个")
    }

    fun fmtRow(path: String, size: Long, indent: Boolean): @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth()
            .then(if (indent) Modifier.padding(start = 16.dp) else Modifier)
            .clickable {
                state.loadFormatAsset(path)
                toast(ctx, "已加载 $path,到「定义」页 ▶ 解析")
                onLoaded()
            }.padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.InsertDriveFile, null, tint = t.accent,
                modifier = Modifier.height(18.dp))
            Text(path, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.weight(1f).padding(start = 10.dp))
            Text("${size / 1024}K", fontSize = 10.sp, color = t.dim)
        }
    }

    val searching = query.isNotEmpty()
    val matched = state.formats.filter { query.isEmpty() || it.path.lowercase().contains(query) }
    val cats = linkedMapOf<String, MutableList<FormatEntry>>()
    for (f in matched) cats.getOrPut(f.path.substringBefore('/')) { mutableListOf() }.add(f)

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(12.dp, 10.dp, 12.dp, 4.dp)) {
                Text("文件", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("选择数据与解析定义(格式库来自 kaitai_struct_formats)",
                    fontSize = 11.sp, color = t.dim)
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it.trim().lowercase() },
                singleLine = true,
                placeholder = { Text("搜索官方格式库(pcap / png / zip / elf …)", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Filled.Search, null, modifier = Modifier.height(20.dp)) },
                textStyle = TextStyle(fontSize = 12.5.sp),
                modifier = Modifier.fillMaxWidth().padding(12.dp, 4.dp, 12.dp, 4.dp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = t.accent, cursorColor = t.accent),
            )
        }
        item { SectionHeader("示例文件", "自带配对 schema,点开即试", expSamples,
            { expSamples = !expSamples }, Icons.Outlined.Description, Color(0xFFe8c268)) }
        if (expSamples) {
            val samples = mapOf(
                "sample_raw.pcap" to "network/pcap.ksy",
                "sample_eth.pcap" to "network/pcap.ksy",
                "demo_custom.bin" to "samples/demo_custom.ksy",
            )
            for ((name, schema) in samples) {
                item {
                    Row(Modifier.fillMaxWidth().clickable {
                        val bytes = ctx.assets.open("samples/$name").use { it.readBytes() }
                        state.setData(name, bytes)
                        state.loadKsyFromAsset(schema)
                        toast(ctx, "已加载 $name + ${schema.substringAfterLast('/')},点 ▶ 解析")
                        onLoaded()
                    }.padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Description, null, tint = Color(0xFFe8c268),
                            modifier = Modifier.height(18.dp))
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(name, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                            Text("配对:${schema.substringAfterLast('/')}",
                                fontSize = 10.5.sp, color = t.dim)
                        }
                    }
                }
            }
        }
        if (state.recentFiles.isNotEmpty) {
            item { SectionHeader("最近打开 (${state.recentFiles.size})",
                "点击重新加载数据(文件需仍存在)", expRecent,
                { expRecent = !expRecent }, Icons.Outlined.History, t.accent) }
            if (expRecent) {
                for (r in state.recentFiles) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable {
                            state.loadRecent(state.recentFiles.indexOfFirst { it.path == r.path })
                            if (state.source != null) {
                                toast(ctx, "已加载 ${state.dataName},点 ▶ 解析")
                                onLoaded()
                            }
                        }.padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.History, null, tint = t.accent,
                                modifier = Modifier.height(18.dp))
                            Column(Modifier.padding(start = 10.dp)) {
                                Text(r.name, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                                Text("${r.size} B · ${r.path}", fontSize = 10.5.sp,
                                    color = t.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        item { SectionHeader("官方格式库 (${state.formats.size})",
            "按类别折叠,点类别再点格式", expOfficial,
            { expOfficial = !expOfficial }, Icons.Outlined.LibraryBooks, t.accent) }
        if (expOfficial) {
            for ((cat, list) in cats) {
                val catOpen = expCats.contains(cat)
                item { SectionHeader("$cat (${list.size})", "", catOpen,
                    { expCats = if (catOpen) expCats - cat else expCats + cat },
                    Icons.Outlined.Folder, t.accent, indent = true, small = true) }
                if (catOpen) { for (f in list) { item { fmtRow(f.path, f.size, true) } } }
            }
        }
        item { SectionHeader("自定义格式库 (${state.customFormats.size})",
            "保存于 /sdcard/KaitaiIDE(文件管理器可见)", expCustom,
            { expCustom = !expCustom }, Icons.Outlined.FolderCopy, Color(0xFF64ffda)) }
        if (expCustom) {
            if (state.storageDenied) {
                item {
                    Row(Modifier.fillMaxWidth().clickable { state.requestStorageAccess() }
                        .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.WarningAmber, null, tint = Color(0xFFffb74d),
                            modifier = Modifier.height(20.dp))
                        Column(Modifier.padding(start = 10.dp)) {
                            Text("需要「所有文件」权限", fontSize = 13.sp)
                            Text("点击授权;自定义 .ksy 将保存到 /sdcard/KaitaiIDE",
                                fontSize = 10.5.sp, color = t.dim)
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().clickable { addLauncher.launch(arrayOf("*/*")) }
                    .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.AddCircle, null, tint = Color(0xFF64ffda),
                        modifier = Modifier.height(20.dp))
                    Text("从手机添加 .ksy / .yaml", fontSize = 13.sp,
                        modifier = Modifier.padding(start = 10.dp))
                }
            }
            item {
                Row(Modifier.fillMaxWidth().clickable { showUrl = true }
                    .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Public, null, tint = Color(0xFF64ffda),
                        modifier = Modifier.height(20.dp))
                    Text("从 URL 导入 .ksy", fontSize = 13.sp,
                        modifier = Modifier.padding(start = 10.dp))
                }
            }
            for (f in state.customFormats) {
                item {
                    Row(Modifier.fillMaxWidth().clickable {
                        state.loadCustom(f.path)
                        toast(ctx, "已加载 ${f.path},到「定义」页 ▶ 解析")
                        onLoaded()
                    }.padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.InsertDriveFile, null, tint = Color(0xFF64ffda),
                            modifier = Modifier.height(18.dp))
                        Text(f.path, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f).padding(start = 10.dp))
                        Text("${f.size / 1024}K", fontSize = 10.sp, color = t.dim)
                        IconButton(onClick = {
                            state.deleteCustom(f.path)
                            toast(ctx, "已删除 ${f.path}")
                        }) { Icon(Icons.Outlined.Delete, null, modifier = Modifier.height(18.dp)) }
                    }
                }
            }
        }
    }

    if (showUrl) {
        UrlImportDialog(
            onDismiss = { showUrl = false },
            onConfirm = { url ->
                showUrl = false
                if (url.isEmpty()) return@UrlImportDialog
                Thread {
                    try {
                        val name = url.substringBefore('?').substringAfterLast('/')
                        val lower = name.lowercase()
                        if (!(lower.endsWith(".ksy") || lower.endsWith(".yaml") || lower.endsWith(".yml"))) {
                            toast(ctx, "URL 需指向 .ksy / .yaml 文件")
                            return@Thread
                        }
                        val conn = URL(url).openConnection() as HttpURLConnection
                        conn.connectTimeout = 15000
                        conn.instanceFollowRedirects = true
                        if (conn.responseCode != 200) {
                            toast(ctx, "导入失败: HTTP ${conn.responseCode}")
                            return@Thread
                        }
                        val text = conn.inputStream.bufferedReader().use { it.readText() }
                        state.addCustomKsy(name, text.toByteArray())
                        toast(ctx, "已导入 $name(${text.length} 字符)")
                    } catch (e: Exception) {
                        toast(ctx, "导入失败:$e")
                    }
                }.start()
            },
        )
    }
}

@Composable
private fun screenWidthDp(): Int = LocalConfiguration.current.screenWidthDp
