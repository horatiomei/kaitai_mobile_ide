/// 二进制数据源抽象:小文件走内存,大文件走 mmap 只读内存映射(分段支持 >2GB)。
package com.kaitai.ide.engine

import java.io.RandomAccessFile
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

interface DataSource {
    val length: Long
    fun u8(i: Long): Int

    /// 返回 [start, end) 的字节;实现方决定视图或拷贝,调用方不得修改。
    fun slice(start: Long, end: Long): ByteArray

    fun close() {}
}

class MemorySource(val data: ByteArray) : DataSource {
    override val length: Long get() = data.size.toLong()
    override fun u8(i: Long): Int = data[i.toInt()].toInt() and 0xFF
    override fun slice(start: Long, end: Long): ByteArray {
        val s = start.toInt().coerceIn(0, data.size)
        val e = end.toInt().coerceIn(0, data.size)
        return data.copyOfRange(s, e)
    }
}

/// 只读内存映射文件源:数据页由 OS 页缓存管理,不占 JVM 堆、GC 不扫描,
/// 读路径无系统调用与窗口拷贝;只读访问天然线程安全(旧 RandomAccessFile
/// 方案的共享 seek 在并发读下有竞态,此处顺带消除)。>2GB 文件自动按段映射
/// (每段 1GB,LRU 缓存 4 段)。已知边界:解析期间删除/替换底层文件未定义。
class FileSource(path: String) : DataSource {
    private val ch = RandomAccessFile(path, "r").channel
    override val length: Long = ch.size()

    private val segments = LinkedHashMap<Long, MappedByteBuffer>()
    private val segSize = 1L shl 30 // 1GB/段(ByteBuffer 索引上限内)

    private fun segment(idx: Long): MappedByteBuffer {
        synchronized(segments) {
            segments[idx]?.let { return it }
            val pos = idx * segSize
            val m = ch.map(FileChannel.MapMode.READ_ONLY, pos, minOf(segSize, length - pos))
            if (segments.size >= 4) segments.remove(segments.keys.first())
            segments[idx] = m
            return m
        }
    }

    override fun u8(i: Long): Int {
        if (i < 0 || i >= length) throw IndexOutOfBoundsException("数据源越界: $i / $length")
        return segment(i / segSize).get((i % segSize).toInt()).toInt() and 0xFF
    }

    override fun slice(start: Long, end: Long): ByteArray {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(0, length)
        if (e <= s) return ByteArray(0)
        val out = ByteArray((e - s).toInt())
        var filled = 0L
        while (filled < out.size) {
            val abs = s + filled
            val seg = segment(abs / segSize).duplicate()
            seg.position((abs % segSize).toInt())
            val take = minOf(out.size - filled.toInt(), seg.remaining())
            seg.get(out, filled.toInt(), take)
            filled += take
        }
        return out
    }

    override fun close() {
        try { ch.close() } catch (_: Exception) {}
    }
}
