/// 二进制数据源抽象:小文件走内存,大文件走 RandomAccessFile 窗口缓存。
package com.kaitai.ide.engine

import java.io.RandomAccessFile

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

class FileSource(path: String) : DataSource {
    private val raf = RandomAccessFile(path, "r")
    override val length: Long = raf.length()
    private val pathStr: String = path

    private val windows = LinkedHashMap<Long, ByteArray>()
    private val windowSize = 1L shl 18 // 256KB

    private fun window(idx: Long): ByteArray {
        windows[idx]?.let { return it }
        val start = idx * windowSize
        val take = if (start + windowSize <= length) windowSize else length - start
        raf.seek(start)
        val buf = ByteArray(take.toInt())
        raf.readFully(buf)
        if (windows.size >= 8) windows.remove(windows.keys.first())
        windows[idx] = buf
        return buf
    }

    override fun u8(i: Long): Int {
        if (i < 0 || i >= length) throw IndexOutOfBoundsException("数据源越界: $i / $length")
        return window(i / windowSize)[(i % windowSize).toInt()].toInt() and 0xFF
    }

    override fun slice(start: Long, end: Long): ByteArray {
        val s = start.coerceIn(0, length)
        val e = end.coerceIn(0, length)
        if (e <= s) return ByteArray(0)
        val out = ByteArray((e - s).toInt())
        var filled = 0L
        while (filled < out.size) {
            val abs = s + filled
            val win = window(abs / windowSize)
            val off = (abs % windowSize).toInt()
            val take = minOf(win.size - off, out.size - filled.toInt())
            System.arraycopy(win, off, out, filled.toInt(), take)
            filled += take
        }
        return out
    }

    override fun close() {
        try { raf.close() } catch (_: Exception) {}
    }
}
