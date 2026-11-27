/// 解析树节点与 JSON 导出。
package com.kaitai.ide.engine

enum class NodeKind { SCALAR, BYTES, STR, STRUCT, ARRAY, VALUE, SKIP }

class Node(
    id: String,
    val kind: NodeKind,
    var start: Long? = null,
    var end: Long? = null,
    var value: Any? = null,
    var typeLabel: String = "",
    var error: String? = null,
    var doc: String? = null,
    var isInstance: Boolean = false,
) {
    var id: String = id
    val children = mutableListOf<Node>()
    var enumLabel: String? = null

    // 解释器内部挂载
    var parentRef: Node? = null
    var typedef: Map<String, Any?>? = null // 所属类型的定义(供 value 实例即时求值)
    var tdModule: String? = null
    var params: Map<String, Any?>? = null

    // 惰性数组
    var isLazy = false
    var arrayExhausted = false
    var lazyLoader: ((Int) -> Int)? = null

    fun size(): Long? =
        if (start == null || end == null) null else end!! - start!!

    fun displayValue(maxLen: Int = 64): String {
        if (error != null) return "错误: $error"
        return when (kind) {
            NodeKind.SCALAR -> {
                val v = value
                when (v) {
                    is Double -> fmtDouble(v)
                    is Long -> {
                        var s = v.toString()
                        if (kotlin.math.abs(v) > 0xFF) s += " (0x${java.lang.Long.toHexString(v)})"
                        s
                    }
                    is Int -> {
                        var s = v.toString()
                        if (kotlin.math.abs(v) > 0xFF) s += " (0x${v.toString(16)})"
                        s
                    }
                    else -> v.toString()
                }
            }
            NodeKind.BYTES -> {
                val b = value as? ByteArray ?: ByteArray(0)
                val shown = b.take(12).joinToString(" ") { it.toString(16).padStart(2, '0') }
                "${b.size} 字节 $shown${if (b.size > 12) "…" else ""}"
            }
            NodeKind.STR -> {
                val sv = value as? String ?: ""
                val shown = if (sv.length > maxLen) sv.substring(0, maxLen) else sv
                "'$shown'${if (sv.length > maxLen) "…" else ""}"
            }
            NodeKind.ARRAY -> "${children.size} 个元素${if (isLazy && !arrayExhausted) "(可继续加载)" else ""}"
            NodeKind.VALUE -> {
                val v = value
                if (v is ByteArray) "${v.size} 字节" else {
                    val sv = v.toString()
                    if (sv.length > maxLen) sv.substring(0, maxLen) + "…" else sv
                }
            }
            NodeKind.SKIP -> "(条件不满足,已跳过)"
            NodeKind.STRUCT -> ""
        }
    }

    fun toJson(): Map<String, Any?> {
        val d = LinkedHashMap<String, Any?>()
        d["id"] = id
        d["type"] = typeLabel
        if (start != null) {
            d["start"] = start
            if (end != null) d["size"] = end!! - start!!
        }
        if (kind == NodeKind.ARRAY) d["value"] = "[${children.size} items]"
        if (kind == NodeKind.STRUCT || kind == NodeKind.ARRAY) {
            d["children"] = children.map { it.toJson() }
        } else {
            val v = value
            d["value"] = when (v) {
                is ByteArray -> v.joinToString("") { it.toString(16).padStart(2, '0') }
                is Double -> fmtDouble(v)
                else -> v
            }
            if (enumLabel != null) d["enum"] = enumLabel
        }
        if (error != null) d["error"] = error
        return d
    }

    companion object {
        fun fmtDouble(v: Double): String {
            if (v.isNaN() || v.isInfinite()) return v.toString()
            var s = String.format("%.6f", v).trimEnd('0').trimEnd('.')
            if (s.endsWith(".")) s = s.dropLast(1)
            return s
        }
    }
}
