/// Kaitai IDE Mobile — Kotlin/Compose 主界面。
/// 三页:文件 / 定义 / 解析(上半树、下半 Hex,分割条可拖)。
package com.kaitai.ide

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AddCircle
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaitai.ide.engine.Node
import com.kaitai.ide.ui.EditorPage
import com.kaitai.ide.ui.ParsePage
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.max

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val state = AppState(applicationContext)
        state.init()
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
        androidx.compose.material3.Surface(
            color = t.bg, modifier = Modifier.fillMaxSize(),
        ) { Shell(state) }
    }
}

private fun toast(ctx: android.content.Context, msg: String) {
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
}

private fun queryDisplayName(ctx: android.content.Context, uri: Uri): String? {
    var name: String? = null
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
    }
    return name ?: uri.lastPathSegment?.substringAfterLast('/')
}

@Composable
private fun screenWidthDp(): Int = LocalConfiguration.current.screenWidthDp

@Composable
private fun SectionHeader(
    title: String, subtitle: String, expanded: Boolean, onToggle: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color,
    indent: Boolean = false, small: Boolean = false, dim: Color = Color(0xFF8a94a6),
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (indent) Modifier.padding(start = 16.dp) else Modifier)
            .clickable { onToggle() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.height(if (small) 18.dp else 22.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title, fontSize = if (small) 13.5.sp else 14.5.sp, fontWeight = FontWeight.Bold)
            if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 11.sp,
                color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
            null, tint = dim, modifier = Modifier.height(if (small) 16.dp else 18.dp),
        )
    }
}

private fun rowTile(
    title: String, subtitle: String, dim: Color,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
): @Composable () -> Unit = {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }
            .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            if (subtitle.isNotEmpty()) Text(subtitle, fontSize = 10.5.sp,
                color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Shell(state: AppState) {
    val ctx = LocalContext.current
    val compact = screenWidthDp() < 900
    var showThemePicker by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }

    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val name = queryDisplayName(ctx, uri) ?: "未命名"
            val lower = name.lowercase()
            if (lower.endsWith(".ksy") || lower.endsWith(".yaml") || lower.endsWith(".yml")) {
                val text = ctx.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
                state.setExternalKsy(text, name)
                toast(ctx, "已载入 .ksy:$name,点 ▶ 解析")
            } else {
                val tmp = File(ctx.cacheDir, "picked_data.bin")
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { output -> output.write(input.readBytes()) }
                }
                state.loadDataFile(tmp.absolutePath, name, tmp.length())
                toast(ctx, "已加载 $name(${tmp.length()} 字节)")
            }
        } catch (e: Exception) {
            toast(ctx, "打开文件失败:$e")
        }
    }

    val addKsyLauncher = rememberLauncherForActivityResult(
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

    fun parse() {
        if (state.source == null) { toast(ctx, "尚未加载数据:先 📂 打开文件"); return }
        toast(ctx, "解析中…")
        if (compact) state.setTab(2)
        state.parseAsync { ok ->
            if (ok) toast(ctx, "解析完成 ✔")
            else toast(ctx, "解析失败:${state.parseError ?: "未知错误"}")
        }
    }

    if (showSaveDialog) {
        SaveNameDialog(
            initial = if (state.ksyOriginKind == "custom")
                (state.ksyOriginName ?: "untitled.ksy")
            else "${state.schemaId ?: "untitled"}.ksy",
            onDismiss = { showSaveDialog = false },
            onConfirm = { name ->
                showSaveDialog = false
                val err = state.saveToCustom(name)
                toast(ctx, err?.let { "保存失败:$it" } ?: "已保存:$name(文件页·自定义格式库)")
            },
        )
    }

    if (showThemePicker) {
        ThemePickerSheet(
            current = state.themeId,
            dim = state.themeDim(),
            onDismiss = { showThemePicker = false },
            onPick = { state.setTheme(it); showThemePicker = false },
        )
    }

    if (showUrlDialog) {
        UrlImportDialog(
            onDismiss = { showUrlDialog = false },
            onConfirm = { url ->
                showUrlDialog = false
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

    Scaffold(
        containerColor = state.theme.bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = state.theme.bar),
                title = {
                    Column {
                        Text("Kaitai IDE", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "数据:${state.dataName.ifEmpty { "未加载" }}" +
                                " · ksy:${state.ksyOriginName?.substringAfterLast('/')
                                ?: state.schemaId ?: "未选择"} · v$appVersion",
                            fontSize = 10.sp, color = state.theme.dim,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showThemePicker = true },
                        modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Outlined.Palette, "选择主题",
                            modifier = Modifier.height(20.dp))
                    }
                    IconButton(onClick = { showSaveDialog = true },
                        modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Outlined.Save, "保存 .ksy",
                            tint = if (state.ksyDirty) Color(0xFFFFd54F) else state.theme.dim,
                            modifier = Modifier.height(20.dp))
                    }
                    IconButton(onClick = { openLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.FolderOpen, "打开文件",
                            modifier = Modifier.height(20.dp))
                    }
                    IconButton(onClick = { parse() },
                        modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.PlayArrow, "解析",
                            modifier = Modifier.height(20.dp))
                    }
                },
            )
        },
        bottomBar = {
            if (screenWidthDp() < 900) {
                NavigationBar(containerColor = state.theme.bar) {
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
        // 注意:@Composable 调用是"立即执行"而非构造值,必须放进各分支内组合,
        // 否则三页会在 Scaffold content 全部渲染并叠压(切 tab 无效)。
        val wide = screenWidthDp() >= 900
        val onLoadedLib: () -> Unit = { if (compact) state.setTab(1) }
        val onApplyDetected: () -> Boolean = {
            val ok = state.applyDetectedSchema()
            if (ok && compact) state.setTab(2)
            ok
        }
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.width(300.dp).fillMaxHeight().background(state.theme.panel)) {
                        FilesPage(state = state, onLoaded = onLoadedLib)
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(state.theme.divider))
                    Column(Modifier.weight(3f).fillMaxHeight()) {
                        EditorPage(state = state, onApplyDetected = onApplyDetected)
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(state.theme.divider))
                    Column(Modifier.weight(4f).fillMaxHeight()) { ParsePage(state) }
                }
            } else {
                when (state.tab) {
                    0 -> FilesPage(state = state, onLoaded = onLoadedLib)
                    1 -> EditorPage(state = state, onApplyDetected = onApplyDetected)
                    else -> ParsePage(state)
                }
            }
        }
    }
}

// --------------------------------------------------------------------------
// 文件页
// --------------------------------------------------------------------------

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
    var showUrlDialog by remember { mutableStateOf(false) }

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

    fun requestStorage() {
        val activity = ctx as? android.app.Activity
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                activity?.startActivity(Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${ctx.packageName}")))
            } catch (_: Exception) {
                activity?.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            androidx.core.app.ActivityCompat.requestPermissions(
                activity ?: return,
                arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 101)
        }
    }

    fun fmtRow(path: String, size: Long, indent: Boolean): @Composable () -> Unit = {
        // 直接内联 Row(见下)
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
            Row(Modifier.fillMaxWidth().padding(12.dp, 8.dp, 12.dp, 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, "搜索", tint = t.dim,
                    modifier = Modifier.height(16.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it.trim().lowercase() },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 12.sp, color = t.hexFg),
                    modifier = Modifier.weight(1f).padding(start = 8.dp)
                        .background(t.dock, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text(
                                "搜索官方格式库(pcap / png / zip / elf …)",
                                fontSize = 11.sp, color = t.dim, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            inner()
                        }
                    },
                )
                if (searching) {
                    Icon(Icons.Outlined.HighlightOff, "清除", tint = t.dim,
                        modifier = Modifier.height(16.dp).padding(start = 6.dp)
                            .clickable { query = "" })
                }
            }
        }
        item { SectionHeader("示例文件", "自带配对 schema,点开即试", expSamples,
            { expSamples = !expSamples }, Icons.Outlined.Description, Color(0xFFe8c268), dim = t.dim) }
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
                        // bundle 注册表里的格式(如 network/pcap.ksy)不在 assets 文件系统,
                        // 须走 loadFormatAsset;samples/ 下的配对 ksy 才是真实文件。
                        if (schema.startsWith("samples/")) state.loadKsyFromAsset(schema)
                        else state.loadFormatAsset(schema)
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
        if (state.recentFiles.isNotEmpty()) {
            item { SectionHeader("最近打开 (${state.recentFiles.size})",
                "点击重新加载数据(文件需仍存在)", expRecent,
                { expRecent = !expRecent }, Icons.Outlined.History, t.accent, dim = t.dim) }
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
                            Icon(Icons.Outlined.MovieCreation, null, tint = t.accent,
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
            { expOfficial = !expOfficial }, Icons.Outlined.LibraryBooks, t.accent, dim = t.dim) }
        if (expOfficial) {
            for ((cat, list) in cats) {
                val catOpen = expCats.contains(cat)
                item { SectionHeader("$cat (${list.size})", "", catOpen,
                    { expCats = if (catOpen) expCats - cat else expCats + cat },
                    Icons.Outlined.FolderOpen, t.accent, indent = true, small = true, dim = t.dim) }
                if (catOpen) {
                    for (f in list) { item { fmtRow(f.path, f.size, true) } }
                }
            }
        }
        item { SectionHeader("自定义格式库 (${state.customFormats.size})",
            "保存于 /sdcard/KaitaiIDE(文件管理器可见)", expCustom,
            { expCustom = !expCustom }, Icons.Outlined.FolderCopy, Color(0xFF64ffda), dim = t.dim) }
        if (expCustom) {
            if (state.storageDenied) {
                item {
                    Row(Modifier.fillMaxWidth().clickable { requestStorage() }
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
                Row(Modifier.fillMaxWidth().clickable { showUrlDialog = true }
                    .padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Language, null, tint = Color(0xFF64ffda),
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

    if (showUrlDialog) {
        UrlImportDialog(
            onDismiss = { showUrlDialog = false },
            onConfirm = { url ->
                showUrlDialog = false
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
fun UrlImportDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从 URL 导入 .ksy", fontSize = 15.sp) },
        text = {
            OutlinedTextField(
                value = url, onValueChange = { url = it }, singleLine = true,
                label = { Text("URL") },
                placeholder = { Text("https://raw.githubusercontent.com/.../xx.ksy", fontSize = 11.sp) },
            )
        },
        confirmButton = { FilledTonalButton(onClick = { onConfirm(url.trim()) }) { Text("导入") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun SaveNameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存到自定义格式库", fontSize = 15.sp) },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                label = { Text("文件名") },
                placeholder = { Text("my_format.ksy", fontSize = 12.sp) },
            )
        },
        confirmButton = { FilledTonalButton(onClick = { onConfirm(name.trim()) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemePickerSheet(current: String, dim: Color, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text("选择主题", fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(16.dp, 4.dp))
            for (t in themes) {
                ListItem(
                    modifier = Modifier.clickable { onPick(t.id) },
                    headlineContent = { Text(t.name, fontSize = 14.sp) },
                    leadingContent = {
                        Icon(
                            if (t.id == current) Icons.Filled.CheckCircle
                            else Icons.Outlined.Circle,
                            null,
                            tint = if (t.id == current) t.accent else dim,
                            modifier = Modifier.height(20.dp),
                        )
                    },
                )
            }
        }
    }
}
