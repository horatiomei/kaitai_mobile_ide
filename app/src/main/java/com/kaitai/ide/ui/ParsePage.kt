/// 解析页:上半解析树(懒加载/过滤/长按菜单),下半 Hex(搜索/跳转),分割条可拖。
package com.kaitai.ide.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import kotlin.math.max
import kotlin.math.min
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaitai.ide.AppState
import com.kaitai.ide.toJsonString
import com.kaitai.ide.engine.Node
import com.kaitai.ide.engine.NodeKind
import kotlinx.coroutines.launch

data class FNode(val node: Node, val kids: List<FNode>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParsePage(state: AppState) {
    var menuNode by remember { mutableStateOf<Node?>(null) }
    val density = LocalDensity.current

    Column(Modifier.fillMaxSize()) {
        TreeSection(
            state,
            Modifier.fillMaxWidth().weight(state.splitRatio),
            onMenu = { menuNode = it },
        )
        Box(
            Modifier.fillMaxWidth().height(12.dp).background(MaterialTheme.colorScheme.surfaceVariant)
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, drag ->
                        change.consume()
                        val frac = with(density) { drag.toDp().value / 500f }
                        state.setSplitRatio(
                            (state.splitRatio + frac).coerceIn(0.12f, 0.88f))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.width(44.dp).height(3.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        RoundedCornerShape(2.dp)))
        }
        HexSection(state, Modifier.fillMaxWidth().weight(1f - state.splitRatio))
    }
    if (menuNode != null) {
        ModalBottomSheet(onDismissRequest = { menuNode = null }) {
            NodeMenuContent(state, menuNode!!) { menuNode = null }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TreeSection(state: AppState, modifier: Modifier = Modifier, onMenu: (Node) -> Unit) {
    val t = state.theme
    var filterOpen by remember { mutableStateOf(false) }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(6.dp, 6.dp, 6.dp, 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("重析", fontSize = 12.sp, color = t.accent,
                modifier = Modifier.clickable { state.parseAsync() }
                    .padding(horizontal = 8.dp, vertical = 4.dp))
            Text("过滤", fontSize = 12.sp, color = t.accent,
                modifier = Modifier.clickable {
                    filterOpen = !filterOpen
                    if (!filterOpen) state.treeQuery = ""
                }.padding(horizontal = 8.dp, vertical = 4.dp))
            Text(
                when {
                    state.root == null && state.parseError == null -> "未解析:加载数据后点 ▶ 解析"
                    state.parseError != null -> "⚠ ${state.parseError}"
                    else -> "✔ 解析成功,共 ${countNodes(state.root!!)} 个节点"
                },
                fontSize = 11.5.sp,
                color = when {
                    state.root == null && state.parseError == null -> t.dim
                    state.parseError != null -> Color(0xFFFF6b6b)
                    else -> Color(0xFF39d98a)
                },
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (filterOpen) {
            Row(
                Modifier.fillMaxWidth().padding(10.dp, 4.dp, 10.dp, 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = state.treeQuery,
                    onValueChange = { state.treeQuery = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = t.hexFg),
                    modifier = Modifier.weight(1f)
                        .background(t.dock, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    decorationBox = { inner ->
                        if (state.treeQuery.isEmpty()) Text("字段名/值/枚举,子串匹配",
                            fontSize = 12.sp, color = t.dim)
                        inner()
                    },
                )
                Spacer(Modifier.width(6.dp))
                Text("×", fontSize = 14.sp, color = t.dim,
                    modifier = Modifier.clickable {
                        filterOpen = false
                        state.treeQuery = ""
                    }.padding(horizontal = 6.dp, vertical = 4.dp))
            }
        }
        val root = state.root
        LazyColumn(Modifier.fillMaxSize()) {
            if (root == null) {
                item {
                    Text(
                        if (state.parseError != null) "⚠ ${state.parseError}" else "暂无解析结果",
                        color = if (state.parseError != null) Color(0xFFFF6b6b) else t.dim,
                        fontSize = 13.sp, modifier = Modifier.padding(16.dp),
                    )
                }
            } else if (state.treeQuery.trim().isEmpty()) {
                for (c in root.children) {
                    item(key = "${c.id}@${c.start}") { NodeItem(state, c, null, onMenu) }
                }
            } else {
                val q = state.treeQuery.trim().lowercase()
                val truncated = booleanArrayOf(false)
                val filtered = filterNodes(root, q, 20000, truncated)
                if (truncated[0]) {
                    item {
                        Text("节点过多,过滤仅覆盖前 2 万个节点", fontSize = 11.sp,
                            color = t.dim, modifier = Modifier.padding(8.dp))
                    }
                }
                if (filtered.isEmpty()) {
                    item { Text("无匹配节点", fontSize = 13.sp, color = t.dim,
                        modifier = Modifier.padding(16.dp)) }
                }
                for (ft in filtered) {
                    item(key = "f${ft.node.id}@${ft.node.start}") {
                        NodeItem(state, ft.node, ft.kids, onMenu)
                    }
                }
            }
        }
    }
}

fun countNodes(n: Node): Int {
    var c = 1
    for (k in n.children) c += countNodes(k)
    return c
}

fun filterNodes(n: Node, q: String, budget0: Int, truncated: BooleanArray): List<FNode> {
    var budget = budget0
    if (budget <= 0) { truncated[0] = true; return emptyList() }
    budget--
    val kids = mutableListOf<FNode>()
    for (c in n.children) {
        if (budget <= 0) { truncated[0] = true; break }
        val sub = filterNodes(c, q, budget, truncated)
        budget -= countF(sub)
        if (sub.isNotEmpty() || hit(c, q)) kids.add(FNode(c, sub))
    }
    return if (kids.isNotEmpty() || hit(n, q)) listOf(FNode(n, kids)) else emptyList()
}

fun countF(l: List<FNode>): Int {
    var c = 0
    for (f in l) c += 1 + countF(f.kids)
    return c
}

fun hit(n: Node, q: String): Boolean {
    if (n.id.lowercase().contains(q)) return true
    if (n.typeLabel.lowercase().contains(q)) return true
    if (n.enumLabel?.lowercase()?.contains(q) == true) return true
    if (n.displayValue().lowercase().contains(q)) return true
    return false
}

// ---------------- 节点瓦片 ----------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NodeItem(
    state: AppState, node: Node,
    forcedKids: List<FNode>?, onMenu: (Node) -> Unit,
    depth: Int = 0,
) {
    val rev = state.treeRev // 订阅树变更:惰性续载原地改 children 后驱动重组
    val t = state.theme
    var expanded by remember(node.id, node.start, node.end, depth) {
        mutableStateOf(
            node.kind != NodeKind.STRUCT && node.kind != NodeKind.ARRAY || depth < 2)
    }
    val icon = when (node.kind) {
        NodeKind.STRUCT -> Icons.Filled.AccountTree
        NodeKind.ARRAY -> Icons.Outlined.List
        NodeKind.BYTES -> Icons.Outlined.DataObject
        NodeKind.SCALAR -> Icons.Outlined.Tag
        NodeKind.STR -> Icons.Outlined.TextFields
        NodeKind.VALUE -> Icons.Outlined.Calculate
        NodeKind.SKIP -> Icons.Outlined.RemoveCircleOutline
    }
    val color = if (node.error != null) Color(0xFFFF6b6b)
        else if (node.isInstance) t.accent else t.dim
    val sub = listOfNotNull(
        node.typeLabel.ifEmpty { null },
        node.enumLabel?.let { "枚举:$it" },
        node.displayValue(),
        node.start?.let { "@0x${it.toString(16)} +${node.size()}B" },
    ).joinToString(" · ")

    if (node.kind == NodeKind.STRUCT || node.kind == NodeKind.ARRAY) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(
                        onClick = {
                            expanded = !expanded
                            state.select(node)
                        },
                        onLongClick = { onMenu(node) },
                    )
                    .padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, tint = color, modifier = Modifier.height(16.dp))
                Column(Modifier.weight(1f).padding(start = 6.dp)) {
                    Text(node.id, fontSize = 13.5.sp, fontWeight = FontWeight.W600,
                        fontFamily = FontFamily.Monospace,
                        color = if (node.error != null) Color(0xFFFF6b6b) else t.hexFg)
                    Text(sub, fontSize = 10.5.sp, color = t.dim,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(
                    if (expanded) Icons.Filled.KeyboardArrowDown
                    else Icons.Filled.KeyboardArrowRight,
                    null, tint = t.dim, modifier = Modifier.height(14.dp),
                )
            }
            if (expanded) {
                Column(Modifier.padding(start = 16.dp)) {
                    val kids = forcedKids ?: node.children.map { FNode(it, emptyList()) }
                    for (k in kids) NodeItem(
                        state, k.node,
                        if (forcedKids == null) null else k.kids, // 无过滤时传 null,让子节点读 node.children
                        onMenu, depth + 1,
                    )
                    if (node.isLazy && !node.arrayExhausted && forcedKids == null) {
                        Row(
                            Modifier.fillMaxWidth().clickable { state.loadMoreArray(node) }
                                .padding(start = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.DownloadForOffline, null,
                                tint = t.accent, modifier = Modifier.height(18.dp))
                            Text("加载更多(已解析 ${node.children.size})",
                                fontSize = 12.sp, color = t.accent,
                                modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    onClick = { state.select(node) },
                    onLongClick = { onMenu(node) },
                )
                .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = color, modifier = Modifier.height(16.dp))
            Column(Modifier.padding(start = 8.dp)) {
                Text(node.id, fontSize = 13.5.sp, fontWeight = FontWeight.W600,
                    fontFamily = FontFamily.Monospace,
                    color = if (node.error != null) Color(0xFFFF6b6b) else t.hexFg)
                Text(sub, fontSize = 10.5.sp, color = t.dim,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------- 长按菜单内容 ----------------

@Composable
fun NodeMenuContent(state: AppState, n: Node, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun copy(text: String) {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("kaitai", text))
        android.widget.Toast.makeText(ctx, "已复制", android.widget.Toast.LENGTH_SHORT).show()
        onDismiss()
    }
    fun hexOf(node: Node): String = when (val v = node.value) {
        is ByteArray -> v.joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        is Long -> java.lang.Long.toHexString(v)
        is Int -> v.toString(16)
        else -> node.displayValue(maxLen = 4096)
    }
    Column(Modifier.padding(bottom = 16.dp)) {
        Text(n.id, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp))
        ListItem(
            modifier = Modifier.clickable { copy(n.displayValue(maxLen = 4096)) },
            headlineContent = { Text("复制值", fontSize = 13.sp) },
            leadingContent = { Icon(Icons.Outlined.DataObject, null,
                modifier = Modifier.height(18.dp)) },
        )
        ListItem(
            modifier = Modifier.clickable { copy(hexOf(n)) },
            headlineContent = { Text("复制十六进制", fontSize = 13.sp) },
            leadingContent = { Icon(Icons.Outlined.Tag, null,
                modifier = Modifier.height(18.dp)) },
        )
        ListItem(
            modifier = Modifier.clickable { copy(toJsonString(n.toJson())) },
            headlineContent = { Text("复制子树 JSON", fontSize = 13.sp) },
            leadingContent = { Icon(Icons.Outlined.Calculate, null,
                modifier = Modifier.height(18.dp)) },
        )
        ListItem(
            modifier = Modifier.clickable {
                state.select(n)
                onDismiss()
            },
            headlineContent = { Text("在 Hex 中查看", fontSize = 13.sp) },
            leadingContent = { Icon(Icons.Outlined.List, null,
                modifier = Modifier.height(18.dp)) },
        )
    }
}

// ---------------- Hex 区 ----------------

@Composable
fun HexSection(state: AppState, modifier: Modifier = Modifier) {
    val t = state.theme
    var searchOpen by remember { mutableStateOf(false) }
    var searchMode by remember { mutableStateOf("hex") }
    var searchQuery by remember { mutableStateOf("") }
    var jump by remember { mutableStateOf("") }
    // 选中字节(1–4 字节)的十进制/二进制换算;BE/LE 可切换
    var bigEndian by remember { mutableStateOf(true) }
    val selNode = state.selected
    val selBytes = remember(selNode?.start, selNode?.end, state.source) {
        val st = selNode?.start
        val en = selNode?.end
        if (st == null || en == null || en <= st || en - st > 4) null
        else state.source?.slice(st, en)
    }
    val decVal = selBytes?.let { b ->
        var v = 0L
        if (bigEndian) {
            for (x in b) v = (v shl 8) or (x.toLong() and 0xFF)
        } else {
            for (i in b.indices.reversed()) v = (v shl 8) or (b[i].toLong() and 0xFF)
        }
        v
    }
    val binText = selBytes?.let { b ->
        val bits = b.size * 8
        val raw = java.lang.Long.toBinaryString(decVal ?: 0L).padStart(bits, '0')
        "0b" + raw.chunked(4).joinToString(" ")
    }
    val listState = rememberLazyListState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    // Hex 滚动必须跑在组合提供的协程上下文(含 MonotonicFrameClock);
    // 此前用 MainScope().launch(裸 Dispatchers.Main 无 frame clock),
    // animateScrollToItem 抛 IllegalStateException,点搜索命中/跳转即闪退。
    fun scrollHexTo(off: Long) {
        val maxRow = (((min(state.sourceLen, AppState.maxHexBytes) + 15) / 16) - 1).toInt()
        val row = ((off / 16).toInt() - 4).coerceIn(0, max(0, maxRow))
        scope.launch { listState.animateScrollToItem(row) }
    }

    LaunchedEffect(state.selected?.start) {
        val st = state.selected?.start ?: return@LaunchedEffect
        scrollHexTo(st)
    }

    fun gotoOffset(off: Long) {
        scrollHexTo(off)
        state.select(state.nodeAt(off) ?: state.selected)
    }

    fun doSearch() {
        val q = searchQuery.trim()
        if (q.isEmpty() || state.source == null) return
        val pattern: List<Int> = if (searchMode == "hex") {
            val hx = q.replace(" ", "").replace("0x", "").replace("0X", "")
            if (hx.length % 2 != 0 || hx.isEmpty()) {
                android.widget.Toast.makeText(ctx, "HEX 需要偶数位",
                    android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            (0 until hx.length step 2).map { hx.substring(it, it + 2).toInt(16) }
        } else {
            q.toByteArray(Charsets.UTF_8).map { it.toInt() and 0xFF }
        }
        if (pattern.size > 64) {
            android.widget.Toast.makeText(ctx, "搜索串过长(≤64 字节)",
                android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        state.searchAsync(pattern) { n ->
            if (n == 0) {
                android.widget.Toast.makeText(ctx, "未找到匹配",
                    android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp, 6.dp, 10.dp, 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (state.source == null) "未加载数据"
                else "${state.dataName} · ${state.sourceLen} B(${state.sourceKind})" +
                    (if (state.sourceLen > AppState.maxHexBytes) "(Hex 截断至 64MB,可用跳转)" else "") +
                    " · 选中:${state.selected?.id ?: "无"}",
                fontSize = 11.5.sp, color = t.dim,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Filled.Search, "搜索",
                modifier = Modifier.height(20.dp).clickable { searchOpen = !searchOpen },
                tint = if (searchOpen) t.accent else t.dim,
            )
        }
        if (searchOpen) {
            Row(
                Modifier.fillMaxWidth().padding(10.dp, 0.dp, 10.dp, 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = t.hexFg),
                    modifier = Modifier.weight(1f)
                        .background(t.dock, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    decorationBox = { inner ->
                        if (searchQuery.isEmpty()) Text(
                            if (searchMode == "hex") "HEX 如 d4c3b2a1" else "文本内容",
                            fontSize = 12.sp, color = t.dim)
                        inner()
                    },
                )
                Spacer(Modifier.width(6.dp))
                FilterChip(
                    selected = searchMode == "hex",
                    onClick = { searchMode = "hex" },
                    label = { Text("HEX", fontSize = 11.sp) },
                )
                Spacer(Modifier.width(4.dp))
                FilterChip(
                    selected = searchMode == "text",
                    onClick = { searchMode = "text" },
                    label = { Text("文本", fontSize = 11.sp) },
                )
                Spacer(Modifier.width(6.dp))
                Text("搜索", fontSize = 12.sp, color = t.accent,
                    modifier = Modifier.clickable { doSearch() })
            }
        }
        if (state.searching || state.searchHits.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().height(36.dp).background(t.dock),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (state.searching) "搜索中… 命中 ${state.searchHits.size}"
                    else "命中 ${state.searchHits.size}",
                    fontSize = 11.sp, color = t.dim,
                    modifier = Modifier.padding(start = 10.dp, end = 6.dp),
                )
                LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) {
                    items(state.searchHits.take(50)) { off ->
                        AssistChip(
                            onClick = { gotoOffset(off) },
                            label = { Text("0x${off.toString(16)}",
                                fontSize = 10.5.sp, fontFamily = FontFamily.Monospace) },
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(10.dp, 0.dp, 10.dp, 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                if (decVal != null) {
                    Text("DEC $decVal", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace,
                        color = t.hexFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("BIN $binText", fontSize = 10.5.sp, fontFamily = FontFamily.Monospace,
                        color = t.hexFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text("选中 1–4 字节可换算", fontSize = 10.5.sp, color = t.dim)
                }
            }
            Text(if (bigEndian) "BE" else "LE", fontSize = 10.5.sp, color = t.accent,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.clickable { bigEndian = !bigEndian }
                    .padding(horizontal = 6.dp, vertical = 3.dp))
            Spacer(Modifier.width(8.dp))
            androidx.compose.foundation.text.BasicTextField(
                value = jump,
                onValueChange = { jump = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = t.hexFg),
                modifier = Modifier.width(132.dp)
                    .background(t.dock, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                decorationBox = { inner ->
                    if (jump.isEmpty()) Text("offset 如 0x2a",
                        fontSize = 12.sp, color = t.dim)
                    inner()
                },
            )
            Spacer(Modifier.width(6.dp))
            Text("跳转", fontSize = 12.sp, color = t.accent,
                modifier = Modifier.clickable {
                    val s0 = jump.trim().lowercase()
                    if (s0.isEmpty() || state.source == null) return@clickable
                    val off = (if (s0.startsWith("0x")) s0.drop(2).toLongOrNull(16)
                               else s0.toLongOrNull(16) ?: s0.toLongOrNull())
                    if (off == null || off >= state.sourceLen) {
                        android.widget.Toast.makeText(ctx, "offset 超出数据范围",
                            android.widget.Toast.LENGTH_SHORT).show()
                        return@clickable
                    }
                    gotoOffset(off)
                })
        }
        Box(Modifier.fillMaxSize().background(t.hexBg)) {
            val src = state.source
            if (src == null) {
                Text("未加载数据", color = t.dim, modifier = Modifier.align(Alignment.Center))
            } else {
                val capped = min(src.length, AppState.maxHexBytes)
                val rows = ((capped + 15) / 16).toInt()
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(rows) { row -> HexRow(state, row.toLong()) }
                }
            }
        }
    }
}

private const val HEX_ROW_H = 20

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HexRow(state: AppState, row: Long) {
    val s = state
    val t = s.theme
    val src = s.source ?: return
    val off = row * 16
    val end = min(s.sourceLen, off + 16)
    val chunk = src.slice(off, end)
    val sel = s.selected
    val selStart = sel?.start
    val selEnd = sel?.end

    val header = off.toString(16).padStart(8, '0') + "  "
    var ascii = ""
    for (i in off until end) {
        val b = chunk[(i - off).toInt()].toInt() and 0xFF
        ascii += if (b >= 32 && b < 127) b.toChar() else '.'
    }

    val annotated = buildAnnotatedString {
        pushStyle(androidx.compose.ui.text.SpanStyle(
            color = t.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace))
        append(header)
        pop()
        var bi = 0
        while (bi < 16) {
            val abs = off + bi
            val inRange = selStart != null && selEnd != null &&
                abs >= selStart && abs < selEnd
            val first = inRange && abs == selStart
            val seg = if (abs < end) (chunk[(abs - off).toInt()].toInt() and 0xFF)
                .toString(16).padStart(2, '0') + " " else "   "
            if (inRange) {
                pushStyle(androidx.compose.ui.text.SpanStyle(
                    color = t.hlFg,
                    background = if (first) t.hlStrong else t.hl,
                    fontSize = 11.sp, fontFamily = FontFamily.Monospace))
                append(seg)
                pop()
            } else {
                append(seg)
            }
            bi++
        }
        pushStyle(androidx.compose.ui.text.SpanStyle(
            color = t.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace))
        append(" |$ascii|")
        pop()
    }

    Row(
        Modifier.fillMaxWidth().height(20.dp)
            .combinedClickable(onClick = {
                state.select(state.nodeAt(off) ?: state.selected)
            })
            .background(t.hexBg)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(annotated, maxLines = 1, overflow = TextOverflow.Clip,
            fontFamily = FontFamily.Monospace, fontSize = 11.sp)
    }
}
