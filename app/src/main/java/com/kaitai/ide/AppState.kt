/// 应用状态中心:数据源(内存/文件)、格式注册表、自定义库、最近文件、
/// 主题、搜索、解析结果。所有字段为 Compose 可观察状态。
package com.kaitai.ide

import android.content.Context
import android.os.Build
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.kaitai.ide.engine.DataSource
import com.kaitai.ide.engine.FileSource
import com.kaitai.ide.engine.Interpreter
import com.kaitai.ide.engine.KsyError
import com.kaitai.ide.engine.MemorySource
import com.kaitai.ide.engine.Node
import com.kaitai.ide.engine.loadKsyMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.min

class FormatEntry(val path: String, val size: Long)
class RecentEntry(val path: String, val name: String, val size: Long)

class AppState(private val context: Context) {
    // 定义页
    var ksyText by mutableStateOf("")
    var dataName by mutableStateOf("")
    var source by mutableStateOf<DataSource?>(null)
    var sourceLen by mutableStateOf(0L)
    var sourceKind by mutableStateOf("")
    var sourcePath: String? = null
    var root by mutableStateOf<Node?>(null)
    var parseError by mutableStateOf<String?>(null)
    var selected by mutableStateOf<Node?>(null)
    var ksyDirty by mutableStateOf(false)
    var ksyOriginKind by mutableStateOf<String?>(null)
    var ksyOriginName by mutableStateOf<String?>(null)

    // 文件页
    var formats by mutableStateOf<List<FormatEntry>>(emptyList())
    var customFormats by mutableStateOf<List<FormatEntry>>(emptyList())
    var recentFiles by mutableStateOf<List<RecentEntry>>(emptyList())
    var storageDenied by mutableStateOf(false)

    // 解析页
    var searching by mutableStateOf(false)
    var searchHits by mutableStateOf<List<Long>>(emptyList())
    var splitRatio by mutableStateOf(0.55f)
    var treeQuery by mutableStateOf("")

    // 通用
    var tab by mutableStateOf(0)
    var suggestOn by mutableStateOf(true)
    var themeId by mutableStateOf("github-dark")
    var parsing by mutableStateOf(false)

    // 后台计算:解析/搜索在 Dispatchers.Default 执行,状态回主线程提交;
    // 换数据或重复触发会取消旧任务,旧结果不覆盖新状态。
    private val computeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var parseJob: Job? = null
    private var searchJob: Job? = null
    private var parseGen = 0L
    private var searchGen = 0L

    private fun invalidateCompute() {
        parseGen++
        searchGen++
        parseJob?.cancel()
        searchJob?.cancel()
    }

    val theme: ThemeSpec get() = themeById(themeId)

    val schemaId: String? get() {
        val i = ksyText.indexOf("meta:")
        if (i < 0) return null
        val end = if (ksyText.length < i + 600) ksyText.length else i + 600
        val chunk = ksyText.substring(i, end)
        return Regex("^\\s+id:\\s*([A-Za-z0-9_.\\-]+)", RegexOption.MULTILINE)
            .find(chunk)?.groupValues?.get(1)
    }

    @JvmName("setTabPersisted")
    fun setTab(i: Int) {
        tab = i
        prefs.edit().putInt("tab", i).apply()
    }

    fun themeDim(): Color = theme.dim
    fun themeBar(): Color = theme.bar
    var itp: Interpreter? = null
    private val assetFormats = mutableMapOf<String, String>()

    private val prefs = context.getSharedPreferences("kaitai", Context.MODE_PRIVATE)

    val customDir: File get() = File(Environment.getExternalStorageDirectory(), "KaitaiIDE")
    private val legacyCustomDir: File get() = File(context.filesDir, "custom")

    companion object {
        const val maxPersistData = 8 * 1024 * 1024
        const val maxHexBytes = 64L * 1024 * 1024
        const val fileBackedThreshold = 50L * 1024 * 1024
        const val bigFieldCap = 16L * 1024 * 1024
    }

    fun init() {
        ksyText = try {
            context.assets.open("samples/demo_custom.ksy").bufferedReader().use { it.readText() }
        } catch (_: Exception) { "" }
        prefs.getString("ksy_text", null)?.let { if (it.isNotEmpty()) ksyText = it }
        tab = prefs.getInt("tab", 0).coerceIn(0, 2)
        splitRatio = prefs.getFloat("split_ratio", 0.55f).coerceIn(0.12f, 0.88f)
        suggestOn = prefs.getBoolean("autosuggest", true)
        themeId = prefs.getString("theme_id", null) ?: themeId
        prefs.getString("data_name", null)?.let { dn ->
            val f = File(context.filesDir, "last_data.bin")
            if (f.exists() && f.length() in 1..maxPersistData) {
                loadDataBytes(f.readBytes(), dn)
            }
        }
        prefs.getString("recent_files", null)?.let { raw ->
            try {
                val arr = JSONArray(raw)
                recentFiles = (0 until arr.length()).map {
                    val o = arr.getJSONObject(it)
                    RecentEntry(o.getString("path"), o.getString("name"), o.getLong("size"))
                }
            } catch (_: Exception) {}
        }
        loadFormats()
        rescanCustom()
    }

    // ---------------- 格式库(bundle) ----------------
    fun loadFormats() {
        try {
            val raw = context.assets.open("formats_bundle.json").bufferedReader().use { it.readText() }
            val j = JSONObject(raw)
            val files = j.getJSONObject("files")
            synchronized(assetFormats) { assetFormats.clear() }
            val out = mutableListOf<FormatEntry>()
            for (key in files.keys()) {
                val text = files.getString(key)
                synchronized(assetFormats) { assetFormats[key] = text }
                out.add(FormatEntry(key, text.length.toLong()))
            }
            formats = out.sortedBy { it.path }
        } catch (_: Exception) {}
    }

    fun loadFormatAsset(rel: String) {
        val text = synchronized(assetFormats) { assetFormats[rel] } ?: run {
            parseError = "内置格式库中未找到 $rel"
            return
        }
        ksyText = text
        ksyOriginKind = "official"
        ksyOriginName = rel
        ksyDirty = false
        prefs.edit().putString("ksy_text", ksyText).apply()
    }

    // ---------------- 数据 ----------------
    fun setData(name: String, bytes: ByteArray) {
        invalidateCompute()
        data = bytes
        source = MemorySource(bytes)
        sourceLen = bytes.size.toLong()
        sourceKind = "内存"
        dataName = name
        root = null
        parseError = null
        selected = null
        searchHits = emptyList()
        detectFormat()
        persistData()
    }

    fun loadDataFile(path: String, name: String, size: Long) {
        invalidateCompute()
        try {
            if (size > fileBackedThreshold) {
                source?.close()
                source = FileSource(path)
                sourceKind = "文件"
                data = null
            } else {
                val b = File(path).readBytes()
                data = b
                source = MemorySource(b)
                sourceKind = "内存"
            }
            sourcePath = path
            sourceLen = size
            dataName = name
            root = null
            parseError = null
            selected = null
            searchHits = emptyList()
            detectFormat()
            addRecent(path, name, size)
        } catch (e: Exception) {
            parseError = "文件加载失败: $e"
        }
    }

    private fun loadDataBytes(bytes: ByteArray, name: String) {
        data = bytes
        source = MemorySource(bytes)
        sourceLen = bytes.size.toLong()
        sourceKind = "内存"
        dataName = name
    }

    var data by mutableStateOf<ByteArray?>(null)   // 必须是 State,否则定义页数据信息不刷新

    private fun persistData() {
        prefs.edit().putString("data_name", dataName).apply()
        val f = File(context.filesDir, "last_data.bin")
        try {
            if (data != null && data!!.size <= maxPersistData) f.writeBytes(data!!)
            else if (f.exists()) f.delete()
        } catch (_: Exception) {}
    }

    private fun addRecent(path: String, name: String, size: Long) {
        val list = recentFiles.toMutableList()
        list.removeAll { it.path == path }
        list.add(0, RecentEntry(path, name, size))
        if (list.size > 8) list.removeLast()
        recentFiles = list
        prefs.edit().putString("recent_files", JSONArray().apply {
            for (e in list) put(JSONObject().apply {
                put("path", e.path); put("name", e.name); put("size", e.size)
            })
        }.toString()).apply()
    }

    fun loadRecent(idx: Int) {
        if (idx < 0 || idx >= recentFiles.size) return
        val e = recentFiles[idx]
        val f = File(e.path)
        if (!f.exists()) {
            val l = recentFiles.toMutableList()
            l.removeAt(idx)
            recentFiles = l
            prefs.edit().putString("recent_files", JSONArray().apply {
                for (r in l) put(JSONObject().apply {
                    put("path", r.path); put("name", r.name); put("size", r.size)
                })
            }.toString()).apply()
            parseError = "文件已不存在:${e.name}"
            return
        }
        loadDataFile(e.path, e.name, e.size)
    }

    // ---------------- 魔数识别 ----------------
    private val magics = listOf(
        listOf(0xd4, 0xc3, 0xb2, 0xa1, "PCAP(小端)", "network/pcap.ksy"),
        listOf(0xa1, 0xb2, 0xc3, 0xd4, "PCAP(大端)", "network/pcap.ksy"),
        listOf(0x4d, 0x3c, 0xb2, 0xa1, "PCAP(纳秒)", "network/pcap.ksy"),
        listOf(0xa1, 0xb2, 0x3c, 0x4d, "PCAP(纳秒)", "network/pcap.ksy"),
        listOf(0x50, 0x4b, 0x03, 0x04, "ZIP", "archive/zip.ksy"),
        listOf(0x89, 0x50, 0x4e, 0x47, "PNG", "image/png.ksy"),
        listOf(0x1f, 0x8b, "GZIP", "archive/gzip.ksy"),
        listOf(0x7f, 0x45, 0x4c, 0x46, "ELF", "executable/elf.ksy"),
        listOf(0x4d, 0x5a, "PE/EXE", "executable/microsoft_pe.ksy"),
        listOf(0xff, 0xd8, 0xff, "JPEG", "image/jpeg.ksy"),
        listOf(0x47, 0x49, 0x46, 0x38, "GIF", "image/gif.ksy"),
        listOf(0x42, 0x4d, "BMP", "image/bmp.ksy"),
        listOf(0xca, 0xfe, 0xba, 0xbe, "Java class", "executable/java_class.ksy"),
        listOf(0x53, 0x51, 0x4c, 0x69, 0x74, 0x65, "SQLite", "database/sqlite3.ksy"),
    )

    var detectedLabel by mutableStateOf<String?>(null)
    var detectedAsset by mutableStateOf<String?>(null)

    fun detectFormat() {
        detectedLabel = null
        detectedAsset = null
        val s = source ?: return
        if (s.length <= 0) return
        outer@ for (m in magics) {
            val sigLen = m.size - 2
            if (s.length < sigLen) continue
            for (i in 0 until sigLen) {
                if (s.u8(i.toLong()) != (m[i] as Int)) continue@outer
            }
            detectedLabel = m[sigLen] as String
            detectedAsset = m[sigLen + 1] as String
            return
        }
    }

    // ---------------- 解析(后台) ----------------
    /// 解析在 Dispatchers.Default 执行,完成后回主线程提交状态;
    /// 期间再次解析/换数据会取消旧任务,旧结果不覆盖新状态。
    fun parseAsync(onDone: (Boolean) -> Unit = {}) {
        val s = source ?: run {
            root = null
            parseError = "尚未加载数据文件:请先在右上 📂 选择文件"
            onDone(false)
            return
        }
        parseJob?.cancel()
        val gen = ++parseGen
        parsing = true
        val text = ksyText
        val maybe = detectedLabel
        parseJob = computeScope.launch {
            var newRoot: Node? = null
            var err: String? = null
            var itpRef: Interpreter? = null
            try {
                val itp = Interpreter(loadKsyMap(text), s,
                    loader = { p -> synchronized(assetFormats) { assetFormats["$p.ksy"] } })
                val r = itp.parse()
                newRoot = r.root
                err = if (r.error == null) null
                    else "[schema: ${r.root.id}] ${r.error}" +
                        (maybe?.let { "｜数据疑似 $it" } ?: "")
                itpRef = itp
            } catch (e: Exception) {
                err = e.message ?: e.toString()
            }
            withContext(Dispatchers.Main) {
                if (gen != parseGen) return@withContext
                itp2 = itpRef
                root = newRoot
                parseError = err
                parsing = false
            }
            withContext(Dispatchers.Main) { onDone(err == null) }
        }
    }

    /// 兼容入口:等价 parseAsync()。
    fun parse() = parseAsync()

    var itp2: Interpreter? = null // 保留解释器实例供惰性数组续载
    var treeRev by mutableStateOf(0) // 树内容变更计数:续载等原地修改后驱动 UI 重组

    fun loadMoreArray(arr: Node): Int {
        val it = itp2 ?: return 0
        if (!arr.isLazy || arr.arrayExhausted) return 0
        val before = arr.children.size
        it.loadMoreArrayElements(arr, 50)
        val added = arr.children.size - before
        if (added > 0) treeRev++
        return added
    }

    // ---------------- Hex/文本搜索(后台) ----------------
    /// 在数据源中搜索字节序列(已转为 0-255 的 Int 列表),命中写入 searchHits;
    /// 计算在 Dispatchers.Default,换数据/新搜索会取消旧任务。
    fun searchAsync(pattern: List<Int>, onDone: (Int) -> Unit = {}) {
        val s = source ?: return
        searchJob?.cancel()
        val gen = ++searchGen
        searching = true
        searchJob = computeScope.launch {
            val hits = mutableListOf<Long>()
            try {
                if (pattern.isNotEmpty()) {
                    val pat = ByteArray(pattern.size) { (pattern[it] and 0xFF).toByte() }
                    val cap = minOf(s.length, maxHexBytes)
                    val chunk = 1L shl 20
                    var pos = 0L
                    var overlap = 0L
                    while (pos < cap && hits.size < 500) {
                        val start = pos - overlap
                        val buf = s.slice(start, minOf(cap, pos + chunk))
                        var i = 0
                        while (i + pat.size <= buf.size && hits.size < 500) {
                            var j = 0
                            while (j < pat.size && buf[i + j] == pat[j]) j++
                            if (j == pat.size) {
                                val abs = start + i
                                if (abs >= 0 && abs < cap) hits.add(abs)
                            }
                            i++
                        }
                        overlap = (pat.size - 1).toLong()
                        pos += chunk
                    }
                }
            } catch (_: Exception) {
                // 源被关闭/替换:放弃本轮
            }
            withContext(Dispatchers.Main) {
                if (gen != searchGen) return@withContext
                searchHits = hits
                searching = false
            }
            withContext(Dispatchers.Main) { onDone(hits.size) }
        }
    }

    // ---------------- 错误定位 ----------------
    fun errorLine(): Pair<Int, String>? {
        val err = parseError ?: return null
        val m = Regex("字段\\s+([A-Za-z_]\\w*)|([A-Za-z_]\\w*)\\[\\d+\\]").find(err)
        val fid = m?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }
            ?: m?.groupValues?.get(2)?.takeIf { it.isNotEmpty() } ?: return null
        val lines = ksyText.split('\n')
        for (i in lines.indices) {
            val l = lines[i]
            if (Regex("- id:\\s*$fid\\b").containsMatchIn(l) ||
                Regex("^\\s{0,4}$fid:").containsMatchIn(l)) {
                return Pair(i + 1, l.trim())
            }
        }
        return null
    }

    // ---------------- 选择 ----------------
    fun select(n: Node?) { selected = n; }

    fun nodeAt(off: Long): Node? {
        val r = root ?: return null
        var best: Node? = null
        var bestSize = Long.MAX_VALUE
        val stack = ArrayDeque<Node>()
        stack.addLast(r)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (n.start != null && n.end != null && n.start!! <= off && off < n.end!!) {
                val bs = n.end!! - n.start!!
                if (bs <= bestSize) { best = n; bestSize = bs }
            }
            for (c in n.children) stack.addLast(c)
        }
        return best
    }

    // ---------------- 资产 .ksy 加载(官方/示例) ----------------
    fun loadKsyFromAsset(assetPath: String) {
        val text = try {
            context.assets.open(assetPath).bufferedReader().use { it.readText() }
        } catch (_: Exception) { return }
        ksyText = text
        ksyOriginKind = "official"
        ksyOriginName = assetPath
        ksyDirty = false
        prefs.edit().putString("ksy_text", text).apply()
    }

    fun applyDetectedSchema(): Boolean {
        val asset = detectedAsset ?: return false
        val text = synchronized(assetFormats) { assetFormats[asset] } ?: return false
        ksyText = text
        ksyOriginKind = "official"
        ksyOriginName = asset
        ksyDirty = false
        prefs.edit().putString("ksy_text", text).apply()
        parseAsync()
        return true
    }

    // ---------------- 导出 ----------------
    fun exportJson(): String? {
        val r = root ?: return null
        return toJsonString(mapOf(
            "file" to dataName, "size" to sourceLen,
            "parse_error" to parseError, "tree" to r.toJson(),
        ))
    }

    // ---------------- 主题/开关 ----------------
    fun setTheme(id: String) {
        themeId = id
        prefs.edit().putString("theme_id", id).apply()
    }

    fun toggleSuggest() {
        suggestOn = !suggestOn
        prefs.edit().putBoolean("autosuggest", suggestOn).apply()
    }

    @JvmName("setSplitRatioPersisted")
    fun setSplitRatio(v: Float) {
        splitRatio = v
        prefs.edit().putFloat("split_ratio", v).apply()
    }

    @JvmName("setKsyTextPersisted")
    fun setKsyText(v: String) {
        if (v == ksyText) return
        ksyText = v
        ksyDirty = true
        prefs.edit().putString("ksy_text", v).apply()
    }

    fun setExternalKsy(text: String, name: String) {
        ksyText = text
        ksyOriginKind = "external"
        ksyOriginName = name
        ksyDirty = false
        prefs.edit().putString("ksy_text", text).apply()
    }

    // ---------------- 自定义 .ksy(/sdcard/KaitaiIDE) ----------------
    fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun rescanCustom() {
        storageDenied = !hasStorageAccess()
        if (storageDenied) { customFormats = emptyList(); return }
        try {
            if (!customDir.exists()) customDir.mkdirs()
            val out = customDir.listFiles()
                ?.filter { it.name.endsWith(".ksy") || it.name.endsWith(".yaml") || it.name.endsWith(".yml") }
                ?.map { FormatEntry(it.name, it.length()) }
                ?.sortedBy { it.path } ?: emptyList()
            customFormats = out
        } catch (_: Exception) {}
    }

    fun addCustomKsy(name: String, bytes: ByteArray) {
        if (!hasStorageAccess()) return
        customDir.mkdirs()
        val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        File(customDir, safe).writeBytes(bytes)
        rescanCustom()
    }

    fun deleteCustom(name: String) {
        if (!hasStorageAccess()) return
        try { File(customDir, name).delete() } catch (_: Exception) {}
        rescanCustom()
    }

    fun loadCustom(name: String) {
        if (!hasStorageAccess()) return
        try {
            ksyText = File(customDir, name).readText()
            ksyOriginKind = "custom"
            ksyOriginName = name
            ksyDirty = false
            prefs.edit().putString("ksy_text", ksyText).apply()
        } catch (_: Exception) {}
    }

    fun saveToCustom(name0: String): String? {
        if (!hasStorageAccess()) return "需要「所有文件」权限(文件页 → 点击授权)"
        var safe = name0.trim()
        if (safe.isEmpty()) return "名称为空"
        safe = safe.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (!safe.endsWith(".ksy")) safe += ".ksy"
        return try {
            customDir.mkdirs()
            File(customDir, safe).writeText(ksyText)
            ksyOriginKind = "custom"
            ksyOriginName = safe
            ksyDirty = false
            prefs.edit().putString("ksy_text", ksyText).apply()
            rescanCustom()
            null
        } catch (e: Exception) {
            "写入失败: $e"
        }
    }
}

// 极简 JSON 序列化(避免依赖 org.json,单元测试可用)
fun toJsonString(v: Any?): String {
    val sb = StringBuilder()
    writeJson(sb, v)
    return sb.toString()
}

private fun writeJson(sb: StringBuilder, v: Any?) {
    when (v) {
        null -> sb.append("null")
        is String -> {
            sb.append('"')
            for (c in v) {
                when (c) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
                }
            }
            sb.append('"')
        }
        is Map<*, *> -> {
            sb.append('{')
            var first = true
            for ((k, x) in v) {
                if (!first) sb.append(',')
                first = false
                writeJson(sb, k.toString())
                sb.append(':')
                writeJson(sb, x)
            }
            sb.append('}')
        }
        is Iterable<*> -> {
            sb.append('[')
            var first = true
            for (x in v) {
                if (!first) sb.append(',')
                first = false
                writeJson(sb, x)
            }
            sb.append(']')
        }
        is Float -> sb.append(if (v.isNaN() || v.isInfinite()) "null" else v.toString())
        is Number -> sb.append(v.toString())
        is Boolean -> sb.append(v)
        else -> writeJson(sb, v.toString())
    }
}
