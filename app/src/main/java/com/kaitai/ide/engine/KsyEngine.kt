/// 纯 Kotlin 的 Kaitai Struct (.ksy) 解释执行引擎。
/// 与 Dart 参考实现语义一致:动态端序、枚举字面量、位域、参数化类型、
/// 跨模块 imports、instances、惰性数组、contents/valid 校验、zlib。
package com.kaitai.ide.engine

import org.yaml.snakeyaml.Yaml
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

const val MAX_NODES = 120_000

class KsyError(msg: String) : Exception(msg)

// ---------------------------------------------------------------------------
// YAML 辅助
// ---------------------------------------------------------------------------

fun loadKsyMap(text: String): Map<String, Any?> {
    val v = Yaml().load<Any>(text) ?: return emptyMap()
    return asMap(v)
}

fun asMap(v: Any?): Map<String, Any?> {
    if (v !is Map<*, *>) return emptyMap()
    val out = LinkedHashMap<String, Any?>()
    for ((k, x) in v) out[k.toString()] = x
    return out
}

private fun parseNumStr(sv: String): Long? {
    val t = sv.trim()
    t.toLongOrNull()?.let { return it }
    if (t.startsWith("0x") || t.startsWith("0X")) t.substring(2).toLongOrNull(16)?.let { return it }
    t.toDoubleOrNull()?.let { return it.toLong() }
    return null
}

// ---------------------------------------------------------------------------
// 模块
// ---------------------------------------------------------------------------

class Module(val id: String, val raw: Map<String, Any?>) {
    val types = LinkedHashMap<String, Map<String, Any?>>()
    val enums = LinkedHashMap<String, Map<String, Long>>() // label -> value
}

/// 同步模块加载器:输入 import 路径(如 `network/pcap`),返回 .ksy 文本。
typealias ModuleLoader = (String) -> String?

class ParseResult(val root: Node, val error: String?)

// ---------------------------------------------------------------------------
// 解释器
// ---------------------------------------------------------------------------

class Interpreter(
    schema0: Map<String, Any?>,
    val source: DataSource,
    private val loader: ModuleLoader? = null,
    maxNodes: Int? = null,
    private val lazyChunk: Int = 20,
) {
    private val rootSchema: Map<String, Any?> = schema0
    val modules = LinkedHashMap<String, Module>()
    var rootNode: Node? = null
        private set
    private var rootMid: String? = null
    private var nodeCount = 0
    private var maxNodes: Int = maxNodes ?: MAX_NODES

    init {
        _loadModule(rootSchema, null)
    }

    companion object {
        fun fromBytes(
            schema: Map<String, Any?>, data: ByteArray,
            loader: ModuleLoader? = null, maxNodes: Int? = null, lazyChunk: Int = 20,
        ): Interpreter = Interpreter(schema, MemorySource(data), loader, maxNodes, lazyChunk)

        fun fromText(schemaText: String, source: DataSource,
                     loader: ModuleLoader? = null, lazyChunk: Int = 20): Interpreter =
            Interpreter(loadKsyMap(schemaText), source, loader, null, lazyChunk)
    }

    // ---------- 模块与 import ----------
    private fun _loadModule(schema: Map<String, Any?>, mid0: String?) {
        val meta = asMap(schema["meta"])
        val mid = mid0 ?: (meta["id"]?.toString() ?: "root")
        if (modules.containsKey(mid)) return
        val m = Module(mid, schema)
        modules[mid] = m
        if (rootMid == null) rootMid = mid

        fun walkTypes(tdefs: Map<String, Any?>, prefix: String) {
            for ((name, td0) in tdefs) {
                val td = td0 as? Map<String, Any?> ?: continue
                m.types[prefix + name] = td
                walkTypes(asMap(td["types"]), "$prefix$name.")
                asMap(td["enums"]).forEach { (ename, emap) ->
                    m.enums.putIfAbsent(ename, normEnum(emap))
                }
            }
        }
        walkTypes(asMap(schema["types"]), "")
        asMap(schema["enums"]).forEach { (ename, emap) ->
            m.enums.putIfAbsent(ename, normEnum(emap))
        }
        val imports = meta["imports"]
        if (imports is List<*>) for (imp in imports) doImport(imp.toString())
    }

    private fun normEnum(emap: Any?): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        if (emap !is Map<*, *>) return out
        for ((v, lab0) in emap) {
            var lab: Any? = lab0
            if (lab is Map<*, *>) lab = lab["id"]
            val iv = when (v) {
                is Long -> v
                is Int -> v.toLong()
                else -> parseNumStr(v.toString())
            } ?: continue
            if (lab != null) out[lab.toString()] = iv
        }
        return out
    }

    private fun doImport(path: String) {
        val p = path.trimStart('/')
        val modId = if (p.contains('/')) p.substringAfterLast('/') else p
        if (modules.containsKey(modId)) return
        val text = loader?.invoke(p)
            ?: throw KsyError("该格式需要导入 `$path`,但未提供内置格式库")
        try {
            val sch = asMap(loadKsyMap(text))
            _loadModule(sch, modId)
        } catch (e: KsyError) {
            throw e
        } catch (e: Exception) {
            throw KsyError("导入 $path 解析 YAML 失败: $e")
        }
    }

    private fun enumLookup(name: String, moduleId: String?): Map<String, Long>? {
        val mids = mutableListOf<String?>()
        mids.add(moduleId); mids.add(rootMid); mids.addAll(modules.keys)
        val seen = mutableSetOf<String>()
        for (m in mids) {
            if (m == null || !seen.add(m)) continue
            modules[m]?.enums?.get(name)?.let { return it }
        }
        return null
    }

    fun enumLiteralInt(scope: String, label: String, moduleId: String?): Long {
        val m = enumLookup(scope, moduleId)
        if (m != null && m.containsKey(label)) return m[label]!!
        throw KsyError("未找到枚举 $scope::$label")
    }

    // ---------- 类型解析 ----------
    private fun rootTypeDef(mid: String): Map<String, Any?> {
        val raw = modules[mid]!!.raw
        return mapOf(
            "seq" to raw["seq"], "instances" to raw["instances"],
            "enums" to raw["enums"], "params" to raw["params"],
            "meta" to (raw["meta"] ?: emptyMap<String, Any?>()),
        )
    }

    private data class TypeRef(val td: Map<String, Any?>, val mid: String)

    private fun lookupType(name: String, moduleId: String?): TypeRef? {
        if (name.contains('.')) {
            val mid = name.substringBefore('.')
            val tname = name.substringAfter('.')
            var m = modules[mid]
            if (m == null && loader != null) {
                doImport(mid)
                m = modules[mid]
            }
            if (m == null) return null
            m.types.get(tname)?.let { return TypeRef(it, mid) }
            if (tname == mid) return TypeRef(rootTypeDef(mid), mid)
            return null
        }
        val mids = mutableListOf<String?>()
        mids.add(moduleId); mids.add(rootMid); mids.addAll(modules.keys)
        val seen = mutableSetOf<String>()
        for (m in mids) {
            if (m == null || !seen.add(m)) continue
            modules[m]?.types?.get(name)?.let { return TypeRef(it, m) }
        }
        if (modules.containsKey(name)) return TypeRef(rootTypeDef(name), name)
        return null
    }

    // ---------- 表达式 ----------
    fun evalSchemaExpr(expr0: Any?, scope: NodeScope, moduleId: String?): Any? {
        if (expr0 == null) return null
        if (expr0 is Long || expr0 is Int || expr0 is Double) return expr0
        if (expr0 !is String) throw KsyError("不支持的表达式类型: $expr0")
        val src = expr0.trim()
        try {
            val ast = ExprParser(src).parse()
            return evalExpr(ast, Env(this, scope.node, moduleId = moduleId))
        } catch (e: EvalError) {
            throw KsyError("表达式求值失败 `$src`: ${e.message}")
        }
    }

    // ---------- 主入口 ----------
    fun parse(): ParseResult {
        val meta = asMap(rootSchema["meta"])
        val rootTd = mapOf(
            "seq" to rootSchema["seq"], "instances" to rootSchema["instances"],
            "enums" to rootSchema["enums"], "params" to rootSchema["params"],
            "meta" to (rootSchema["meta"] ?: emptyMap<String, Any?>()),
        )
        val root = Node(meta["id"]?.toString() ?: "root", NodeKind.STRUCT,
            start = 0L, end = source.length)
        rootNode = root
        nodeCount = 1
        var err: String? = null
        val scope = NodeScope(this, root)
        try {
            parseFields(rootTd, rootMid, scope, 0, source.length, root, null, null)
            parseInstances(rootTd, rootMid, scope, root, null)
        } catch (e: KsyError) {
            err = e.message
        } catch (e: StackOverflowError) {
            err = "递归过深:格式可能存在无限自引用"
        } catch (e: Exception) {
            err = "内部错误 ${e.javaClass.simpleName}: ${e.message}"
        }
        return ParseResult(root, err)
    }

    // ---------- seq 解析 ----------
    private fun parseFields(
        td: Map<String, Any?>, tdModule: String?, parentScope: NodeScope,
        start: Long, end: Long, owner: Node, ownerNode: Node?,
        inheritedEndian: String?,
    ) {
        val meta = asMap(td["meta"])
        val endian = resolveEndian(meta["endian"], parentScope, tdModule) ?: inheritedEndian
        val scope = NodeScope(this, owner)
        owner.parentRef = ownerNode
        owner.typedef = td
        owner.tdModule = tdModule
        var pos = start
        var curBit = pos * 8

        val seq = td["seq"]
        if (seq !is List<*>) {
            if (owner.end == null || pos > (owner.end ?: -1L)) owner.end = pos
            return
        }
        for (spec0 in seq) {
            val spec = asMap(spec0)
            val fid = spec["id"]?.toString() ?: continue
            val ifExpr = spec["if"]
            val repeat = spec["repeat"]
            var repN = 0L
            if (repeat == "expr") {
                repN = evalInt(spec["repeat-expr"], scope, tdModule, "repeat-expr $fid")
            }

            // ---- 非数组字段 ----
            if (repeat == null) {
                if (ifExpr != null) {
                    val ok = evalBool(ifExpr, scope, tdModule, "if $fid")
                    if (!ok) {
                        owner.children.add(Node(fid, NodeKind.SKIP, start = pos, end = pos))
                        continue
                    }
                }
                val mBit = bitType(spec["type"])
                if (mBit > 0) {
                    val startByte = curBit / 8
                    val v = readBits(curBit, mBit, end)
                    curBit += mBit
                    pos = (curBit + 7) / 8
                    owner.children.add(Node(fid, NodeKind.SCALAR,
                        start = startByte, end = pos, value = v.toLong(),
                        typeLabel = spec["type"].toString(),
                        doc = spec["doc"] as? String))
                    continue
                }
                pos = (curBit + 7) / 8 // 位域组结束 -> 字节对齐
                val (node, newPos) = parseOne(spec, fid, pos, end, endian, scope, owner, tdModule)
                owner.children.add(node)
                pos = newPos
                curBit = pos * 8
                continue
            }

            // ---- 数组字段 ----
            if (bitType(spec["type"]) > 0) {
                throw KsyError("字段 $fid: 暂不支持数组中的 bit 级类型")
            }
            val arr = Node(fid, NodeKind.ARRAY, start = pos, end = pos)
            arr.parentRef = ownerNode
            val t = spec["type"]
            arr.typeLabel = if (t is String) "$t[]" else "[]"
            owner.children.add(arr)

            // 单个元素的解析(eager 与惰性共用)。
            // 返回 false = 数组到此结束。
            fun parseOneElement(): Boolean {
                if (repeat == "expr") {
                    if (arr.children.size >= repN) return false
                } else {
                    if (pos >= end) return false
                }
                if (pos > end) {
                    throw KsyError("字段 $fid: 数据越界 (offset $pos > $end)")
                }
                val pre = pos
                val node: Node
                try {
                    if (ifExpr != null && !evalBool(ifExpr, scope, tdModule, "if $fid")) {
                        return false // 条件不满足:数组结束(防死循环)
                    }
                    val idx = arr.children.size
                    val (nd, np) = parseOne(spec, "$fid[$idx]", pos, end, endian, scope, owner, tdModule)
                    node = nd
                    pos = np
                } catch (e: KsyError) {
                    throw KsyError("$fid[${arr.children.size}]: ${e.message}")
                }
                arr.children.add(node)
                arr.end = pos
                if (repeat == "until") {
                    val lastVal = scopeValue(node)
                    val us = Env(this, scope.node, lastItem = lastVal, moduleId = tdModule)
                    val cond = evalWith(spec["repeat-until"] ?: "true", us, tdModule, "repeat-until $fid")
                    if (truthy(cond)) return false
                }
                if (pos == pre) return false // 零长度防死循环
                return true
            }

            val lazy = repeat == "eos" || repeat == "until" ||
                (repeat == "expr" && repN > lazyChunk)
            if (lazy) {
                arr.isLazy = true
                arr.lazyLoader = fun(n: Int): Int {
                    var parsed = 0
                    while (parsed < n && !arr.arrayExhausted) {
                        try {
                            if (!parseOneElement()) {
                                arr.arrayExhausted = true
                                break
                            }
                        } catch (e: KsyError) {
                            arr.arrayExhausted = true
                            arr.error = "$fid[${arr.children.size}]: ${e.message}"
                            break
                        }
                        parsed++
                    }
                    if (repeat == "expr" && arr.children.size >= repN) arr.arrayExhausted = true
                    if (repeat == "eos" && pos >= end) arr.arrayExhausted = true
                    return parsed
                }
                val initial = if (repeat == "expr") minOf(repN, lazyChunk.toLong()).toInt() else lazyChunk
                arr.lazyLoader!!(initial)
            } else {
                while (parseOneElement()) {}
                arr.arrayExhausted = true
            }
        }

        if (owner.end == null || pos > (owner.end ?: -1L)) owner.end = pos
    }

    // ---------- 单字段解析 ----------
    private fun parseOne(
        spec: Map<String, Any?>, fid: String, pos0: Long, end: Long,
        defaultEndian: String?, outerScope: NodeScope, owner: Node, module0: String?,
    ): Pair<Node, Long> {
        nodeCount++
        if (nodeCount > maxNodes) {
            throw KsyError("解析节点数超过上限 ($maxNodes),已中止。文件可能过大或格式与数据不匹配。")
        }
        var module = module0
        var pos = pos0
        val tspec = spec["type"]
        val sizeSpec = spec["size"]
        val sizeEos = spec["size-eos"]
        val doc = spec["doc"] as? String

        // 类型归类
        var base: String? = null
        var forced: String? = null
        var resolved: TypeRef? = null
        var callArgs: List<String>? = null
        when {
            tspec is String -> {
                var s = tspec.trim()
                callMatch.find(s)?.let { mc ->
                    s = mc.groupValues[1]
                    callArgs = splitCallArgs(mc.groupValues[2])
                }
                val (b, f) = splitIntType(s)
                base = b; forced = f
                if (base !in primitives) {
                    val found = lookupType(s, module)
                        ?: throw KsyError("未知类型 `$tspec`")
                    resolved = found
                    base = s
                    forced = null
                }
            }
            tspec is Map<*, *> && tspec["switch-on"] != null -> {
                val on = evalSchemaExpr(tspec["switch-on"]!!, outerScope, module)
                var chosen: String? = null
                val cases = tspec["cases"]
                if (cases is Map<*, *>) {
                    for ((key, tname) in cases) {
                        try {
                            if (resolveCaseKey(key.toString(), module) == on) {
                                chosen = tname.toString(); break
                            }
                        } catch (_: KsyError) {}
                    }
                }
                chosen = chosen ?: (tspec["default"] as? String)
                if (chosen == null) base = "bytes"
                else {
                    val (b, f) = splitIntType(chosen)
                    if (b in primitives) { base = b; forced = f }
                    else {
                        val found = lookupType(chosen, module)
                            ?: throw KsyError("未知类型 `$chosen`")
                        resolved = found
                        base = chosen; forced = null
                    }
                }
            }
            else -> base = null
        }

        val expected = expectedContents(spec)

        // 本元素边界
        var fEnd = end
        if (sizeEos == true) {
            fEnd = end
        } else if (sizeSpec != null) {
            val n = evalInt(sizeSpec, outerScope, module, "size $fid")
            if (n < 0) throw KsyError("size 为负数 ($n)")
            fEnd = pos + n
            if (fEnd > end) {
                throw KsyError("需要的字节数超过剩余数据(需要 $n,仅剩 ${end - pos})")
            }
        } else if (expected != null) {
            fEnd = pos + expected.size // 仅 contents:定长
        }

        // ---- 原始字节 ----
        if (base == "bytes" || (base == null && (sizeSpec != null || expected != null))) {
            if (pos > fEnd) throw KsyError("边界错误")
            val total = fEnd - pos
            val keep = if (total > bigFieldCap) 65536L else total
            var raw = source.slice(pos, pos + keep)
            val truncated = keep < total
            checkContents(spec, raw, fid, if (truncated) null else expected)
            var tl = "bytes"
            if (truncated) {
                tl = "bytes(截断,共 $total B)"
            } else {
                val processed = applyProcess(spec, raw, fid)
                tl = if (processed !== raw) "bytes (zlib)" else "bytes"
                raw = processed
            }
            return Pair(Node(fid, NodeKind.BYTES, start = pos, end = fEnd,
                value = raw, typeLabel = tl, doc = doc), fEnd)
        }
        if (base == null) throw KsyError("缺少 type 且没有 size/contents")

        // ---- 字符串 ----
        if (base == "str" || base == "strz") {
            val enc = (spec["encoding"] as? String) ?: "UTF-8"
            if (base == "strz" || spec["terminator"] != null) {
                val term = (spec["terminator"] as? Long)?.toInt() ?: 0
                val searchLimit =
                    if (fEnd - pos > (16 shl 20)) pos + (16 shl 20) else fEnd
                var idx = -1L
                var i = pos
                while (i < searchLimit && i < source.length) {
                    if (source.u8(i) == (term and 0xFF)) { idx = i; break }
                    i++
                }
                if (idx < 0) throw KsyError("未找到字符串终止符 $term(搜索窗口 16MB)")
                val consume = (spec["consume"] as? Boolean) ?: true
                val stop = if (consume) idx + 1 else idx
                val decEnd = if (idx - pos > (1 shl 20)) pos + (1 shl 20) else idx
                val v = decode(source.slice(pos, decEnd), enc)
                val tl = "str($enc)" + if (idx - pos > (1 shl 20)) "(截断)" else ""
                return Pair(Node(fid, NodeKind.STR, start = pos, end = stop,
                    value = v, typeLabel = tl, doc = doc), stop)
            }
            val decEnd = if (fEnd - pos > (1 shl 20)) pos + (1 shl 20) else fEnd
            val v = decode(source.slice(pos, decEnd), enc)
            val tl = "str($enc)" + if (fEnd - pos > (1 shl 20)) "(截断)" else ""
            return Pair(Node(fid, NodeKind.STR, start = pos, end = fEnd,
                value = v, typeLabel = tl, doc = doc), fEnd)
        }

        // ---- 整数 / 浮点 ----
        val intInfo = intTypes[base]
        if (intInfo != null) {
            val (byteLen, sg) = intInfo
            val fEnd2 = pos + byteLen
            if (fEnd2 > end) {
                throw KsyError("数据不足(读 $base 需要 $byteLen 字节,仅剩 ${end - pos}) @offset $pos")
            }
            val chunk = source.slice(pos, fEnd2)
            val endian = forced ?: defaultEndian ?: "be"
            val order = if (endian == "le") ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            val bd = ByteBuffer.wrap(chunk).order(order)
            val bl = byteLen.toInt()
            val v: Any = when {
                sg == "f" -> if (bl == 4) bd.getFloat(0).toDouble() else bd.getDouble(0)
                sg == true -> when (bl) {
                    1 -> bd.get(0).toLong()
                    2 -> bd.getShort(0).toLong()
                    4 -> bd.getInt(0).toLong()
                    else -> bd.getLong(0)
                }
                else -> when (bl) {
                    1 -> bd.get(0).toLong() and 0xFF
                    2 -> bd.getShort(0).toLong() and 0xFFFF
                    4 -> bd.getInt(0).toLong() and 0xFFFFFFFFL
                    else -> bd.getLong(0) // >2^63 回绕为负(已知限制)
                }
            }
            val node = Node(fid, NodeKind.SCALAR, start = pos, end = fEnd2,
                value = v, typeLabel = base + (forced ?: ""), doc = doc)
            applyEnum(spec, node, module)
            checkValid(spec, node, fid)
            return Pair(node, fEnd2)
        }

        // ---- 用户自定义类型 ----
        val found = resolved ?: throw KsyError("未支持的类型 `$base`")
        val td = found.td
        val tdModule = found.mid
        val child = Node(fid, NodeKind.STRUCT,
            start = pos,
            end = if (sizeSpec != null || sizeEos == true) fEnd else null,
            typeLabel = (asMap(td["meta"])["id"]?.toString() ?: base!!),
            doc = doc)
        child.parentRef = owner
        val paramIds = paramIds(td)
        if (paramIds.isNotEmpty() || callArgs != null) {
            val vals = (callArgs ?: emptyList()).map { a ->
                evalSchemaExpr(a, outerScope, module)
            }
            if (callArgs == null || vals.size != paramIds.size) {
                throw KsyError("类型 `$base` 需要 ${paramIds.size} 个参数,收到 ${callArgs?.size ?: 0} 个")
            }
            child.params = paramIds.zip(vals).toMap()
        }
        val innerScope = NodeScope(this, child)
        val subEnd = if (sizeSpec != null || sizeEos == true) fEnd else end
        parseFields(td, tdModule, outerScope, pos, subEnd, child, owner, forced ?: defaultEndian)
        parseInstances(td, tdModule, innerScope, child, owner)
        var newPos = child.end ?: pos
        if (newPos < pos) newPos = pos
        if (sizeSpec != null || sizeEos == true) newPos = fEnd
        child.end = maxOf(newPos, child.end ?: newPos)
        return Pair(child, newPos)
    }

    // ---------- instances ----------
    private fun parseInstances(
        td: Map<String, Any?>, tdModule: String?, outerScope: NodeScope,
        owner: Node, ownerNode: Node?,
    ) {
        val insts = td["instances"] as? Map<*, *> ?: return
        for ((iid0, spec0) in insts) {
            val iid = iid0.toString()
            val spec = asMap(spec0)
            if (spec["value"] != null) {
                val n: Node = try {
                    val v = evalSchemaExpr(spec["value"]!!, outerScope, tdModule)
                    val tl = if (v is ByteArray) "bytes" else "calc"
                    Node(iid, NodeKind.VALUE, value = v, typeLabel = tl, isInstance = true,
                        doc = spec["doc"] as? String)
                } catch (e: KsyError) {
                    Node(iid, NodeKind.VALUE, error = e.message, isInstance = true)
                }
                owner.children.add(n)
                continue
            }
            var pos = 0L
            if (spec["pos"] != null) {
                pos = evalInt(spec["pos"], outerScope, tdModule, "pos $iid")
            }
            if (pos > source.length) {
                owner.children.add(Node(iid, NodeKind.VALUE,
                    error = "pos $pos 超出文件", isInstance = true))
                continue
            }
            var fEnd = source.length
            if (spec["size"] != null) {
                fEnd = pos + evalInt(spec["size"], outerScope, tdModule, "size $iid")
            }
            val pseudo = LinkedHashMap(spec)
            pseudo["id"] = iid
            try {
                val (node, _) = parseOne(pseudo, iid, pos, fEnd, null, outerScope, owner, tdModule)
                node.isInstance = true
                if (node.kind == NodeKind.STRUCT && node.typeLabel.isNotEmpty()) {
                    node.typeLabel += " (instance)"
                }
                owner.children.add(node)
            } catch (e: KsyError) {
                owner.children.add(Node(iid, NodeKind.VALUE,
                    error = "实例解析失败: ${e.message}", isInstance = true))
            }
        }
    }

    // ---------- 惰性数组续载 ----------
    fun loadMoreArrayElements(arr: Node, n: Int): Int {
        val loader = arr.lazyLoader ?: return 0
        if (arr.arrayExhausted) return 0
        return try {
            loader(n)
        } catch (e: KsyError) {
            arr.arrayExhausted = true
            arr.error = e.message
            0
        }
    }

    // ---------- 值视图 ----------
    fun scopeValue(node: Node): Any? = when (node.kind) {
        NodeKind.STRUCT -> NodeScope(this, node)
        NodeKind.ARRAY -> node.children.map { scopeValue(it) }
        NodeKind.SKIP -> null
        else -> node.value
    }

    // ---------- 杂项 ----------
    fun decode(b: ByteArray, enc: String): String {
        return try {
            val e = charset(charsetName = enc)
            String(b, e)
        } catch (_: Exception) {
            String(b, Charsets.UTF_8)
        }
    }

    fun resolveCaseKey(key: String, moduleId: String?): Any? {
        val s = key
        if (s.contains("::")) {
            val parts = s.split("::", limit = 2)
            return enumLiteralInt(parts[0], parts[1], moduleId)
        }
        parseNumStr(s)?.let { return it }
        if (s.length >= 2 && ((s.first() == '\'' && s.last() == '\'') || (s.first() == '"' && s.last() == '"'))) {
            return s.substring(1, s.length - 1)
        }
        return s
    }

    fun resolveEndian(endianSpec: Any?, scope: NodeScope, moduleId: String?): String? {
        if (endianSpec == null) return null
        if (endianSpec is String) return endianSpec
        if (endianSpec is Map<*, *> && endianSpec["switch-on"] != null) {
            val on = evalSchemaExpr(endianSpec["switch-on"]!!, scope, moduleId)
            val cases = endianSpec["cases"]
            if (cases is Map<*, *>) {
                for ((key, value) in cases) {
                    try {
                        if (resolveCaseKey(key.toString(), moduleId) == on) {
                            return value.toString()
                        }
                    } catch (_: KsyError) {}
                }
            }
            return (endianSpec["default"] as? String)
        }
        return null
    }

    fun evalInt(expr0: Any?, scope: NodeScope, moduleId: String?, what: String): Long {
        val v = evalSchemaExpr(expr0, scope, moduleId)
        return when (v) {
            is Long -> v
            is Int -> v.toLong()
            is Double -> v.toLong()
            else -> throw KsyError("$what: 期待整数,得到 $v")
        }
    }

    fun evalBool(expr0: Any?, scope: NodeScope, moduleId: String?, what: String): Boolean {
        return truthy(evalSchemaExpr(expr0, scope, moduleId))
    }

    private fun evalWith(expr0: Any?, env: Env, moduleId: String?, what: String): Any? {
        if (expr0 !is String) throw KsyError("$what: 表达式必须是字符串")
        return try {
            val ast = ExprParser(expr0.trim()).parse()
            evalExpr(ast, env)
        } catch (e: EvalError) {
            throw KsyError("$what: ${e.message}")
        }
    }

    fun bitType(t: Any?): Int {
        if (t !is String) return 0
        val m = Regex("^b(\\d+)$").find(t) ?: return 0
        val n = m.groupValues[1].toInt()
        if (n < 1 || n > 64) throw KsyError("不支持的位宽 b$n")
        return n
    }

    private fun readBits(curBit0: Long, n: Int, end: Long): Long {
        var valAcc = 0L
        var need = n
        var bit = curBit0
        val limit = if (end < source.length) end else source.length
        while (need > 0) {
            val byteI = bit / 8
            if (byteI >= limit) throw KsyError("位数据不足 @byte $byteI")
            val off = (bit % 8).toInt()
            val avail = 8 - off
            val take = minOf(need, avail)
            val b = source.u8(byteI)
            val mask = ((1L shl take) - 1)
            val shifted = (b.toLong() shr (avail - take)) and mask
            valAcc = (valAcc shl take) or shifted
            bit += take
            need -= take
        }
        return valAcc
    }

    private fun expectedContents(spec: Map<String, Any?>): ByteArray? {
        val want = spec["contents"] ?: return null
        return when (want) {
            is String -> want.toByteArray(Charsets.ISO_8859_1)
            is List<*> -> want.map { ((it as? Number)?.toLong()?.toInt() ?: it.toString().toInt()) and 0xFF }
                .map { it.toByte() }.toByteArray()
            else -> null
        }
    }

    private fun checkContents(spec: Map<String, Any?>, raw: ByteArray, fid: String, expected: ByteArray?) {
        if (expected == null) return
        if (raw.size < expected.size) {
            throw KsyError("字段 $fid: 数据短于 contents 期望长度")
        }
        for (i in expected.indices) {
            if (raw[i] != expected[i]) {
                val want = expected.joinToString(" ") { it.toString(16).padStart(2, '0') }
                val got = raw.take(expected.size).joinToString(" ") { it.toString(16).padStart(2, '0') }
                throw KsyError("字段 $fid: 内容不匹配,期望 $want,实际 $got")
            }
        }
    }

    private fun applyProcess(spec: Map<String, Any?>, raw: ByteArray, fid: String): ByteArray {
        val proc = spec["process"]
        val isZlib = proc == "zlib" || (proc is Map<*, *> && (proc["zlib"] == true || proc["zlib"] is Map<*, *>))
        if (!isZlib) return raw
        return try {
            val inflater = Inflater()
            inflater.setInput(raw)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(65536)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && inflater.needsInput()) break
                out.write(buf, 0, n)
            }
            inflater.end()
            out.toByteArray()
        } catch (e: Exception) {
            throw KsyError("字段 $fid: zlib 解压失败: ${e.message}")
        }
    }

    private fun applyEnum(spec: Map<String, Any?>, node: Node, moduleId: String?) {
        val ename = spec["enum"]?.toString() ?: return
        if (node.kind != NodeKind.SCALAR || node.value !is Long) return
        val m = enumLookup(ename, moduleId)
        var label: String? = null
        if (m != null) {
            for ((lab, v) in m) if (v == node.value) { label = lab; break }
        }
        node.enumLabel = label ?: "未知枚举(${node.value})"
    }

    private fun checkValid(spec: Map<String, Any?>, node: Node, fid: String) {
        val valid = spec["valid"]
        val vmap = valid as? Map<String, Any?> ?: return
        val eqV = vmap["eq"] ?: return
        val eqMismatch = when {
            node.value is Long && eqV is Number ->
                (node.value as Long) != eqV.toLong()
            node.value is Number && eqV is Number ->
                (node.value as Number).toDouble() != eqV.toDouble()
            else -> node.value != eqV
        }
        if (eqMismatch) {
            throw KsyError("字段 $fid: 校验失败 valid.eq=${valid["eq"]},实际 ${node.value} @offset ${node.start}")
        }
    }

    private fun paramIds(td: Map<String, Any?>): List<String> {
        val params = (td["params"] ?: asMap(td["meta"])["params"]) as? List<*> ?: return emptyList()
        return params.filterIsInstance<Map<*, *>>()
            .mapNotNull { it["id"]?.toString() }
    }

    private val callMatch = Regex("^([A-Za-z_]\\w*)\\s*\\((.*)\\)$", RegexOption.DOT_MATCHES_ALL)

    private fun splitCallArgs(s0: String): List<String> {
        val s = s0.trim()
        if (s.isEmpty()) return emptyList()
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var depth = 0
        var quote: Char? = null
        for (ch in s) {
            if (quote != null) { cur.append(ch); if (ch == quote) quote = null; continue }
            if (ch == '\'' || ch == '"') { quote = ch; cur.append(ch); continue }
            if (ch in "([{") depth++
            if (ch in ")]}") depth--
            if (ch == ',' && depth == 0) { parts.add(cur.toString().trim()); cur.clear() }
            else cur.append(ch)
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) parts.add(tail)
        return parts
    }

    private val intTypes = mapOf(
        "u1" to Pair(1L, false), "u2" to Pair(2L, false), "u4" to Pair(4L, false), "u8" to Pair(8L, false),
        "s1" to Pair(1L, true), "s2" to Pair(2L, true), "s4" to Pair(4L, true), "s8" to Pair(8L, true),
        "f4" to Pair(4L, "f"), "f8" to Pair(8L, "f"),
    )

    private val primitives = setOf(
        "u1", "u2", "u4", "u8", "s1", "s2", "s4", "s8", "f4", "f8",
        "bytes", "str", "strz",
    )

    private fun splitIntType(t: String): Pair<String, String?> {
        for (suf in listOf("le", "be")) {
            if (t.endsWith(suf) && intTypes.containsKey(t.dropLast(2))) {
                return Pair(t.dropLast(2), suf)
            }
        }
        return Pair(t, null)
    }

    private val bigFieldCap = 16L * 1024 * 1024

}
