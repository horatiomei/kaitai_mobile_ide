package com.kaitai.ide.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kaitai.ide.engine.DataSource
import com.kaitai.ide.engine.FileSource
import com.kaitai.ide.engine.Interpreter
import com.kaitai.ide.engine.KsyError
import com.kaitai.ide.engine.MemorySource
import com.kaitai.ide.engine.Node
import com.kaitai.ide.engine.loadKsy
import org.json.JSONArray
import java.io.File
import java.lang.Thread
import kotlin.math.min

class FormatEntry(val path: String, val size: Long)

data class RecentFile(val path: String, val name: String, val size: Long)

/**
 * 状态中心:数据源(内存/文件)、格式注册表、自定义库(/sdcard/KaitaiIDE)、
 * 解析结果、选中节点、持久化(SharedPreferences)。
 */
class AppState(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("kaitai_ide", Context.MODE_PRIVATE)

    /** 由 MainActivity 注入:跳转系统"所有文件"授权页。 */
    var requestStorageHook: ((AppState) -> Unit)? = null

    var ksyText by mutableStateOf("")
    var data by mutableStateOf<ByteArray?>(null) // 小文件驻留内存(兼持久化)
    var source by mutableStateOf<DataSource?>(null)
    var sourceLen by mutableStateOf(0L)
    var sourceKind by mutableStateOf("")
    var sourcePath by mutableStateOf<String?>(null)
    var dataName by mutableStateOf("")
    var root by mutableStateOf<Node?>(null)
    var parseError by mutableStateOf<String?>(null)
    var selected by mutableStateOf<Node?>(null)
    var formats by mutableStateOf(listOf<FormatEntry>())
    var formatsLoaded by mutableStateOf(false)
    var customFormats by mutableStateOf(listOf<FormatEntry>())
    var tab by mutableStateOf(0)
    var splitRatio by mutableStateOf(0.55f)
    var ksyOriginKind by mutableStateOf<String?>(null)
    var ksyOriginName by mutableStateOf<String?>(null)
    var ksyDirty by mutableStateOf(false)
    var suggestOn by mutableStateOf(true)
    var themeId by mutableStateOf("github-dark")
    var recentFiles by mutableStateOf(listOf<RecentFile>())
    var searchHits by mutableStateOf(listOf<Int>())
    var searching by mutableStateOf(false)
    var storageDenied by mutableStateOf(false)
    var detectedLabel by mutableStateOf<String?>(null)
    var detectedAsset by mutableStateOf<String?>(null)
    var pendingJumpLine by mutableStateOf<Int?>(null)
    var parsing by mutableStateOf(false)
    var parseElapsed by mutableStateOf(0L)

    val theme: ThemeSpec get() = themeById(themeId)
    var itp: Interpreter? = null

    private val assetCache = mutableMapOf<String, String>()
    private val migrated = mutableStateOf(false)

    companion object {
        const val MAX_PERSIST_DATA = 8 * 1024 * 1024
        const val MAX_HEX_BYTES = 64L * 1024 * 1024
        const val FILE_BACKED_THRESHOLD = 50L * 1024 * 1024
        val customRoot: File =
            File(Environment.getExternalStorageDirectory(), "KaitaiIDE")
    }

    // ---------------- 初始化 ----------------
    fun init() {
        try {
            ksyText = appContext.assets.open("samples/demo_custom.ksy")
                .bufferedReader().use { it.readText() }
        } catch (_: Exception) {}
        prefs.getString("ksy_text")?.takeIf { it.isNotEmpty() }?.let { ksyText = it }
        tab = (prefs.getInt("tab", 0)).coerceIn(0, 2)
        splitRatio = prefs.getFloat("split_ratio", 0.55f).coerceIn(0.12f, 0.88f)
        suggestOn = prefs.getBoolean("autosuggest", true)
        themeId = prefs.getString("theme_id", null) ?: themeId
        prefs.getString("data_name", null)?.takeIf { it.isNotEmpty() }?.let { dn ->
            try {
                val f = File(appContext.filesDir, "last_data.bin")
                if (f.exists() && f.length() in 1..MAX_PERSIST_DATA) {
                    setData(dn, f.readBytes())
                }
            } catch (_: Exception) {}
        }
        try {
            prefs.getString("recent_files", null)?.let { raw ->
                val arr = JSONArray(raw)
                recentFiles = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    RecentFile(o.getString("path"), o.getString("name"), o.getLong("size"))
                }
            }
        } catch (_: Exception) {}
        loadFormats()
        rescanCustom()
    }

    // ---------------- 格式库(bundle) ----------------
    fun loadFormats() {
        try {
            val raw = appContext.assets.open("formats_bundle.json")
                .bufferedReader().use { it.readText() }
            val j = org.json.JSONObject(raw)
            val files = j.getJSONObject("files")
            assetCache.clear()
            val keys = files.keys()
            val out = mutableListOf<FormatEntry>()
            while (keys.hasNext()) {
                val k = keys.next()
                val text = files.getString(k)
                assetCache[k] = text
                out.add(FormatEntry(k, text.toByteArray().size.toLong()))
            }
            formats = out.sortedBy { it.path }
            formatsLoaded = true
        } catch (_: Exception) {
            formatsLoaded = true
        }
    }

    fun loadFormatAsset(rel: String) {
        val text = assetCache[rel]
        if (text == null) {
            parseError = "内置格式库中未找到 $rel"
            return
        }
        ksyText = text
        ksyOriginKind = "official"
        ksyOriginName = rel
        ksyDirty = false
        prefs.edit().putString("ksy_text", ksyText).apply()
    }

    // ---------------- 自定义 .ksy 目录(/sdcard) ----------------
    fun hasStoragePermission(): Boolean = Environment.isExternalStorageManager()

    /** 确保权限;首次授权成功后把私有目录旧 .ksy 迁移到 /sdcard/KaitaiIDE。 */
    fun ensureStoragePermission(): Boolean {
        if (hasStoragePermission()) {
            storageDenied = false
            migrateIfNeeded()
            return true
        }
        storageDenied = true
        requestStorageHook?.invoke(this)
        return false
    }

    private fun migrateIfNeeded() {
        if (migrated.value) return
        migrated.value = true
        try {
            val legacy = File(appContext.filesDir, "custom")
            if (legacy.exists()) {
                customDir.mkdirs()
                legacy.listFiles()?.forEach { f ->
                    val dst = File(customDir, f.name)
                    if (!dst.exists()) f.copyTo(dst, overwrite = false)
                }
            }
        } catch (_: Exception) {}
    }

    fun rescanCustom() {
        if (!hasStoragePermission()) {
            storageDenied = true
            customFormats = emptyList()
            return
        }
        storageDenied = false
        try {
            customDir.mkdirs()
            customFormats = (customDir.listFiles() ?: emptyArray())
                .filter {
                    it.isFile && (it.name.endsWith(".ksy") ||
                        it.name.endsWith(".yaml") || it.name.endsWith(".yml"))
                }
                .map { FormatEntry(it.name, it.length()) }
                .sortedBy { it.path }
        } catch (_: Exception) {}
    }

    fun addCustomKsy(name: String, bytes: ByteArray) {
        if (!ensureStoragePermission()) return
        val safe = sanitize(name)
        customDir.mkdirs()
        File(customDir, safe).writeBytes(bytes)
        rescanCustom()
    }

    fun deleteCustom(name: String) {
        if (!ensureStoragePermission()) return
        try {
            File(customDir, name).delete()
        } catch (_: Exception) {}
        rescanCustom()
    }

    fun loadCustom(name: String) {
        if (!ensureStoragePermission()) return
        try {
            ksyText = File(customDir, name).readText()
            ksyOriginKind = "custom"
            ksyOriginName = name
            ksyDirty = false
            prefs.edit().putString("ksy_text", ksyText).apply()
        } catch (_: Exception) {}
    }

    private fun sanitize(name: String) =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_")

    // ---------------- 数据 ----------------
    fun setData(name: String, b: ByteArray) {
        data = b
        source = MemorySource(b)
        sourceLen = b.size.toLong()
        sourceKind = "内存"
        dataName = name
        root = null
        parseError = null
        selected = null
        detectFormat()
        persistData()
    }

    /** 大文件入口:>50MB 不进内存,走 FileSource 窗口读。 */
    fun loadDataFile(path: String, name: String, size: Long) {
        try {
            if (size > FILE_BACKED_THRESHOLD) {
                itp?.let { interpreter -> interpreter.source.close() }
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

    private fun persistData() {
        prefs.edit().putString("data_name", dataName).apply()
        try {
            val f = File(appContext.filesDir, "last_data.bin")
            if (data != null && data!!.size <= MAX_PERSIST_DATA) {
                f.writeBytes(data!!)
            } else if (f.exists()) {
                f.delete()
            }
        } catch (_: Exception) {}
    }

    // ---------------- 最近文件 ----------------
    private fun addRecent(path: String, name: String, size: Long) {
        val list = recentFiles.toMutableList()
        list.removeAll { it.path == path }
        list.add(0, RecentFile(path, name, size))
        if (list.size > 8) list.removeLast()
        recentFiles = list
        try {
            val arr = JSONArray()
            list.forEach { arr.put(org.json.JSONObject().apply {
                put("path", it.path); put("name", it.name); put("size", it.size)
            }) }
            prefs.edit().putString("recent_files", arr.toString()).apply()
        } catch (_: Exception) {}
    }

    fun loadRecent(idx: Int) {
        if (idx < 0 || idx >= recentFiles.size) return
        val e = recentFiles[idx]
        val f = File(e.path)
        if (!f.exists()) {
            val list = recentFiles.toMutableList()
            list.removeAt(idx)
            recentFiles = list
            parseError = "文件已不存在:${e.name}"
            return
        }
        loadDataFile(e.path, e.name, e.size)
    }

    // ---------------- Hex 搜索(后台分块) ----------------
    fun searchAll(pattern: ByteArray, onDone: (Int) -> Unit) {
        val s = source
        if (s == null || pattern.isEmpty) return
        searching = true
        searchHits = emptyList()
        Thread {
            val len = minOf(s.length, MAX_HEX_BYTES * 4)
            val win = 1L shl 20
            var pos = 0L
            var found = 0
            while (pos < len && found < 300) {
                val end = minOf(len, pos + win + pattern.size)
                val chunk = s.slice(pos, end)
                var i = 0
                while (true) {
                    val hit = indexOfBytes(chunk, pattern, i)
                    if (hit < 0 || found >= 300) break
                    searchHits = searchHits + (pos + hit).toInt()
                    found++
                    i = hit + 1
                }
                pos += win
                try {
                    Thread.sleep(1)
                } catch (_: Exception) {}
            }
            searching = false
            onDone(found)
        }.start()
    }

    private fun indexOfBytes(hay: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty || hay.size < needle.size) return -1
        val first = needle[0].toInt() and 0xFF
        var i = from
        while (i <= hay.size - needle.size) {
            if ((hay[i].toInt() and 0xFF) == first) {
                var ok = true
                for (j in 1 until needle.size) {
                    if (hay[i + j] != needle[j]) {
                        ok = false
                        break
                    }
                }
                if (ok) return i
            }
            i++
        }
        return -1
    }

    // ---------------- 示例 ----------------
    fun loadSample(file: String, schemaAsset: String?) {
        try {
            val b = appContext.assets.open("samples/$file").use { it.readBytes() }
            setData(file, b)
        } catch (_: Exception) {}
        schemaAsset?.let { sa ->
            try {
                ksyText = appContext.assets.open(sa).bufferedReader().use { it.readText() }
                ksyOriginKind = "sample"
                ksyOriginName = sa.split('/').last()
                ksyDirty = false
                prefs.edit().putString("ksy_text", ksyText).apply()
            } catch (_: Exception) {}
            detectFormat()
        }
    }

    // ---------------- 魔数识别 ----------------
    private val magics = listOf(
        Magic(listOf(0xd4, 0xc3, 0xb2, 0xa1), "PCAP(小端)", "network/pcap.ksy"),
        Magic(listOf(0xa1, 0xb2, 0xc3, 0xd4), "PCAP(大端)", "network/pcap.ksy"),
        Magic(listOf(0x4d, 0x3c, 0xb2, 0xa1), "PCAP(纳秒)", "network/pcap.ksy"),
        Magic(listOf(0xa1, 0xb2, 0x3c, 0x4d), "PCAP(纳秒)", "network/pcap.ksy"),
        Magic(listOf(0x50, 0x4b, 0x03, 0x04), "ZIP", "archive/zip.ksy"),
        Magic(listOf(0x89, 0x50, 0x4e, 0x47), "PNG", "image/png.ksy"),
        Magic(listOf(0x1f, 0x8b), "GZIP", "archive/gzip.ksy"),
        Magic(listOf(0x7f, 0x45, 0x4c, 0x46), "ELF", "executable/elf.ksy"),
        Magic(listOf(0x4d, 0x5a), "PE/EXE", "executable/microsoft_pe.ksy"),
        Magic(listOf(0xff, 0xd8, 0xff), "JPEG", "image/jpeg.ksy"),
        Magic(listOf(0x47, 0x49, 0x46, 0x38), "GIF", "image/gif.ksy"),
        Magic(listOf(0x42, 0x4d), "BMP", "image/bmp.ksy"),
        Magic(listOf(0xca, 0xfe, 0xba, 0xbe), "Java class", "executable/java_class.ksy"),
        Magic(listOf(0x53, 0x51, 0x4c, 0x69, 0x74, 0x65), "SQLite", "database/sqlite3.ksy"),
    )

    data class Magic(val sig: List<Int>, val label: String, val asset: String)

    fun detectFormat() {
        detectedLabel = null
        detectedAsset = null
        val s = source ?: return
        if (s.length == 0L) return
        for (m in magics) {
            if (s.length < m.sig.size) continue
            var ok = true
            for (i in m.sig.indices) {
                if (s.u8(i.toLong()) != m.sig[i]) {
                    ok = false
                    break
                }
            }
            if (ok) {
                detectedLabel = m.label
                detectedAsset = m.asset
                return
            }
        }
    }

    // ---------------- 解析 ----------------
    fun parse() {
        val s = source
        if (s == null) {
            root = null
            parseError = "尚未加载数据文件:请先在右上 📂 选择文件"
            return
        }
        try {
            val schema = loadKsy(ksyText)
            val interpreter = Interpreter.withSource(
                schema, s,
                loader = { p -> assetCache["$p.ksy"] },
            )
            itp = interpreter
            val r = interpreter.parse()
            root = r.root
            parseError = r.error?.let {
                val hint = detectedLabel?.let { dl -> "｜数据疑似 $dl" } ?: ""
                "[schema: ${r.root.id}] $it$hint"
            }
        } catch (e: Exception) {
            root = null
            parseError = e.toString()
        }
    }

    /** 惰性数组续载,返回本次新解析的元素数。 */
    fun loadMoreArray(arr: Node): Int {
        val interpreter = itp ?: return 0
        if (!arr.isLazy || arr.arrayExhausted) return 0
        val before = arr.children.size
        interpreter.loadMoreArrayElements(arr, 50)
        return arr.children.size - before
    }

    // ---------------- 元信息与定位 ----------------
    /** 当前 .ksy 的 meta.id。 */
    val schemaId: String?
        get() {
            val i = ksyText.indexOf("meta:")
            if (i < 0) return null
            val end = min(ksyText.length, i + 600)
            val chunk = ksyText.substring(i, end)
            return Regex("^\\s+id:\\s*([A-Za-z0-9_.\\-]+)", RegexOption.MULTILINE)
                .find(chunk)?.groupValues?.get(1)
        }

    /** 从 types: 块提取自定义类型名(自动补全用)。 */
    fun schemaTypeNames(): List<String> {
        val idx = ksyText.indexOf("types:")
        if (idx < 0) return emptyList()
        val lines = ksyText.substring(idx).split('\n')
        val out = mutableListOf<String>()
        for (i in 1 until lines.size) {
            val l = lines[i]
            if (l.isBlank()) continue
            val indent = l.length - l.trimStart().length
            if (indent <= 1) break
            Regex("^ {2}([A-Za-z_]\\w*):").find(l)?.let { out.add(it.groupValues[1]) }
        }
        return out
    }

    /** 从解析错误提取字段 id 并定位 .ksy 行(1-based)。 */
    fun errorLine(): Pair<Int, String>? {
        val err = parseError ?: return null
        val m = Regex("字段\\s+([A-Za-z_]\\w*)|([A-Za-z_]\\w*)\\[\\d+\\]").find(err) ?: return null
        val fid = m.groupValues[1].ifEmpty { m.groupValues[2] }
        if (fid.isEmpty()) return null
        val lines = ksyText.split('\n')
        for (i in lines.indices) {
            val l = lines[i]
            if (Regex("- id:\\s*$fid\\b").containsMatchIn(l) ||
                Regex("^\\s{0,4}$fid:").containsMatchIn(l)
            ) {
                return (i + 1) to l.trim()
            }
        }
        return null
    }

    // ---------------- 选择 / 导出 / 定位 ----------------
    fun select(n: Node?) {
        selected = n
    }

    fun nodeAt(off: Long): Node? {
        val r = root ?: return null
        var best: Node? = null
        val stack = ArrayDeque<Node>()
        stack.addLast(r)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (n.start != null && n.end != null && n.start!! <= off && off < n.end!!) {
                val bs = n.end!! - n.start!!
                val bsBest = best?.let { it.end!! - it.start!! } ?: Long.MAX_VALUE
                if (bs <= bsBest) best = n
            }
            n.children.forEach { stack.addLast(it) }
        }
        return best
    }

    fun exportJson(): String? {
        val r = root ?: return null
        return r.toJson().toString().let { prettyJson(it) }
    }

    /** 从解析错误提取字段 id 并定位 .ksy 行(1-based)。 */
    fun errorLine(): Pair<Int, String>? {
        val err = parseError ?: return null
        val m = Regex("字段\\s+([A-Za-z_]\\w*)|([A-Za-z_]\\w*)\\[\\d+\\]").find(err) ?: return null
        val fid = m.groupValues[1].ifEmpty { m.groupValues[2] }
        if (fid.isEmpty()) return null
        val lines = ksyText.split('\n')
        for (i in lines.indices) {
            val l = lines[i]
            if (Regex("- id:\\s*$fid\\b").containsMatchIn(l) ||
                Regex("^\\s{0,4}$fid:").containsMatchIn(l)
            ) {
                return (i + 1) to l.trim()
            }
        }
        return null
    }

    fun setKsyText(v: String) {
        if (v == ksyText) return
        ksyText = v
        ksyDirty = true
        prefs.edit().putString("ksy_text", ksyText).apply()
    }

    fun setExternalKsy(text: String, name: String) {
        ksyText = text
        ksyOriginKind = "external"
        ksyOriginName = name
        ksyDirty = false
        prefs.edit().putString("ksy_text", ksyText).apply()
    }

    /** 保存当前 .ksy 到 /sdcard/KaitaiIDE。成功返回 null。 */
    fun saveToCustom(name0: String): String? {
        if (!hasStoragePermission()) {
            return "需要「所有文件」权限(文件页·自定义格式库 → 点击授权)"
        }
        var safe = sanitize(name0.trim())
        if (safe.isEmpty()) return "名称为空"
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

    fun setTab(i: Int) {
        tab = i
        prefs.edit().putInt("tab", i).apply()
    }

    fun setSplitRatio(v: Float) {
        splitRatio = v
        prefs.edit().putFloat("split_ratio", v).apply()
    }

    fun toggleSuggest() {
        suggestOn = !suggestOn
        prefs.edit().putBoolean("autosuggest", suggestOn).apply()
    }

    fun setTheme(id: String) {
        themeId = id
        prefs.edit().putString("theme_id", id).apply()
    }
}

private fun prettyJson(compact: String): String {
    // org.json.JSONObject.toString(int) 美化
    return try {
        val o = org.json.JSONTokener(compact).nextValue()
        when (o) {
            is org.json.JSONObject -> o.toString(1)
            is org.json.JSONArray -> o.toString(1)
            else -> compact
        }
    } catch (_: Exception) {
        compact
    }
}
