package com.kaitai.ide

import com.kaitai.ide.engine.Interpreter
import com.kaitai.ide.engine.Node
import com.kaitai.ide.engine.NodeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/// 引擎回归测试(Dart 版 8 项断言的 Kotlin 移植)。
/// 说明:格式库源在仓库根 /formats(测试直接读文件),样本在 app/src/main/assets/samples。
class EngineTest {
    private val fmtDir = File("../formats")
    private val smpDir = File("src/main/assets/samples")

    private fun makeItp(schemaPath: String, data: ByteArray): Interpreter {
        val schema = com.kaitai.ide.engine.loadKsyMap(File(schemaPath).readText())
        return Interpreter.fromBytes(schema, data, loader = { p ->
            File(fmtDir, "$p.ksy").takeIf { it.exists() }?.readText()
        })
    }

    private fun parseFile(schemaPath: String, dataPath: String) =
        makeItp(schemaPath, File(dataPath).readBytes()).parse()

    private fun child(n: Node, fid: String): Node =
        n.children.firstOrNull { it.id == fid } ?: throw AssertionError("$fid 不存在")

    @Test
    fun demoCustom() {
        val r = parseFile("$smpDir/demo_custom.ksy", "$smpDir/demo_custom.bin")
        assertNull(r.error, r.error)
        assertEquals(listOf(0xAB, 0xCD), (child(r.root, "magic").value as ByteArray).map { it.toInt() and 0xFF })
        assertEquals(1L, child(r.root, "version").value)
        assertEquals("data", child(r.root, "msg_type").enumLabel)
        assertEquals(42L, child(r.root, "seq_num").value)
        val rd = child(r.root, "readings")
        assertEquals(2, rd.children.size)
        assertEquals(25.5, (rd.children[0].children[1].value as Double), 1e-6)
        assertEquals(-13.25, (rd.children[1].children[1].value as Double), 1e-6)
    }

    @Test
    fun pcapRaw() {
        val r = parseFile("$fmtDir/network/pcap.ksy", "$smpDir/sample_raw.pcap")
        assertNull(r.error, r.error)
        assertEquals("le_microseconds", child(r.root, "magic_number").enumLabel)
        val hdr = child(r.root, "hdr")
        assertEquals(2L, child(hdr, "version_major").value)
        assertEquals("raw", child(hdr, "network").enumLabel)
        val pkts = child(r.root, "packets")
        assertEquals(1, pkts.children.size)
        assertEquals(44L, child(pkts.children[0], "incl_len").value)
        val body = child(pkts.children[0], "body")
        assertEquals(NodeKind.BYTES, body.kind)
        assertEquals(44L, body.size())
    }

    @Test
    fun pcapEth() {
        val r = parseFile("$fmtDir/network/pcap.ksy", "$smpDir/sample_eth.pcap")
        assertNull(r.error, r.error)
        val pk = child(r.root, "packets").children[0]
        val body = child(pk, "body")
        assertEquals("ethernet_frame", body.typeLabel)
        assertTrue("44 字节 IP 载荷", body.children.any { it.size() == 44L })
    }

    @Test
    fun udpDatagram() {
        val seg = File("$smpDir/sample_raw.pcap").readBytes().toList().subList(60, 84).toByteArray()
        val r = makeItp("$fmtDir/network/udp_datagram.ksy", seg).parse()
        assertNull(r.error, r.error)
        assertEquals(8888L, child(r.root, "src_port").value)
        assertEquals(9999L, child(r.root, "dst_port").value)
        assertEquals(24L, child(r.root, "length").value)
        assertEquals(16L, child(r.root, "body").size())
    }

    @Test
    fun truncatedKeepsPartialTree() {
        val raw = File("$smpDir/demo_custom.bin").readBytes().copyOfRange(0, 6)
        val r = makeItp("$smpDir/demo_custom.ksy", raw).parse()
        assertNotNull(r.error)
        assertNotNull(child(r.root, "magic"))
    }

    @Test
    fun toJsonExport() {
        val r = parseFile("$smpDir/demo_custom.ksy", "$smpDir/demo_custom.bin")
        val d = child(r.root, "readings").toJson()
        assertEquals("[2 items]", d["value"])
        assertEquals(2, (d["children"] as List<*>).size)
    }

    @Test
    fun lazyArrayEos() {
        val data = ByteArray(30) { it.toByte() }
        val schema = com.kaitai.ide.engine.loadKsyMap(
            "meta:\n  id: t\n  endian: le\nseq:\n  - id: recs\n    type: rec\n    repeat: eos\n" +
            "types:\n  rec:\n    seq:\n      - id: v\n        type: u1")
        val itp = Interpreter.fromBytes(schema, data, lazyChunk = 5)
        val r = itp.parse()
        assertNull(r.error, r.error)
        val recs = child(r.root, "recs")
        assertTrue(recs.isLazy)
        assertEquals(5, recs.children.size)
        assertEquals(false, recs.arrayExhausted)
        assertEquals(10, itp.loadMoreArrayElements(recs, 10))
        assertEquals(15, recs.children.size)
        assertEquals(14L, recs.children[14].children[0].value)
        itp.loadMoreArrayElements(recs, 100)
        assertEquals(30, recs.children.size)
        assertEquals(true, recs.arrayExhausted)
    }

    @Test
    fun lazyArrayExpr() {
        val data = File("$smpDir/demo_custom.bin").readBytes()
        val schema = com.kaitai.ide.engine.loadKsyMap(File("$smpDir/demo_custom.ksy").readText())
        val itp = Interpreter.fromBytes(schema, data, lazyChunk = 1)
        val r = itp.parse()
        val rd = child(r.root, "readings")
        assertTrue(rd.isLazy)
        assertEquals(1, rd.children.size)
        itp.loadMoreArrayElements(rd, 10)
        assertEquals(2, rd.children.size)
        assertEquals(true, rd.arrayExhausted)
    }
}
