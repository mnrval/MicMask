package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** 「导入模型」认高频补全模型：文件名识别（大小写、路径前缀、重复下载后缀）与内置校验表（对得上 BweSr 的集合与路径） */
class Mv2ImportSrTest {
    @Test fun identifySrNames() {
        assertEquals("lavasr_v2.fp16.onnx", Mv2Import.identifySr("lavasr_v2.fp16.onnx")?.name)
        assertEquals("lavasr_v2.int8.onnx", Mv2Import.identifySr("LavaSR_V2.INT8.ONNX")?.name)
        assertEquals("novasr.onnx", Mv2Import.identifySr("NovaSR.onnx")?.name)
        // 路径前缀忽略（zip 里的 meanvc2/sr/…、SAF 的 primary:Download/…、Windows 反斜杠）
        assertEquals("novasr.onnx", Mv2Import.identifySr("meanvc2/sr/novasr.onnx")?.name)
        assertEquals("lavasr_v2.int8.onnx", Mv2Import.identifySr("primary:Download/lavasr_v2.int8.onnx")?.name)
        assertEquals("lavasr_v2.fp16.onnx", Mv2Import.identifySr("C:\\models\\lavasr_v2.fp16.onnx")?.name)
        // 浏览器 / 网盘重复下载的改名
        assertEquals("lavasr_v2.fp16.onnx", Mv2Import.identifySr("lavasr_v2.fp16 (1).onnx")?.name)
        assertEquals("novasr.onnx", Mv2Import.identifySr("novasr（2）.onnx")?.name)
        // 不是高频补全模型
        assertNull(Mv2Import.identifySr("lavasr_v2.onnx"))
        assertNull(Mv2Import.identifySr("novasr.onnx.zip"))
        assertNull(Mv2Import.identifySr("fcpe_q8.onnx"))
        assertNull(Mv2Import.identifySr("asr.int8.onnx"))
        // 两张表互不认对方的文件
        assertNull(Mv2Import.identify("novasr.onnx"))
        assertNull(Mv2Import.identify("lavasr_v2.int8.onnx"))
        assertTrue(Mv2Import.SR.none { it in Mv2Import.ALL })
    }

    @Test fun srTableMatchesBweSr() {
        assertEquals(3, Mv2Import.SR.size)
        val bySet = Mv2Import.SR.associateBy { it.srSet }
        assertEquals(setOf(BweSr.SET_FP16, BweSr.SET_INT8, BweSr.SET_NOVA), bySet.keys)
        for ((set, path) in BweSr.PATHS) {
            val sp = bySet.getValue(set)
            assertEquals(path, sp.path)
            assertEquals(path.substringAfterLast('/'), sp.name)
            assertEquals(BweSr.EST_BYTES.getValue(set), sp.size)   // 仓库 hashes.json 的 size 与导出实测估计一致
            assertTrue(sp.sha256.matches(Regex("[0-9a-f]{64}")))
            assertFalse(sp.speaker)
        }
        assertEquals("NovaSR", bySet.getValue(BweSr.SET_NOVA).label)
        assertEquals(setOf("LavaSR v2 fp16", "LavaSR v2 int8", "NovaSR"), Mv2Import.SR.map { it.label }.toSet())
    }

    @Test fun srVerify() {
        val nova = Mv2Import.identifySr("novasr.onnx")!!
        // 大小对、内容不对 → sha；大小不对 → size；完全一致 → 通过
        val fake = ByteArray(nova.size.toInt()) { (it % 7).toByte() }
        val (n, sha) = Mv2Import.copyHash(ByteArrayInputStream(fake), ByteArrayOutputStream())
        assertEquals(nova.size, n)
        assertEquals("sha", Mv2Import.mismatch(nova, n, sha))
        assertEquals("size", Mv2Import.mismatch(nova, n - 1, sha))
        assertNull(Mv2Import.mismatch(nova, nova.size, nova.sha256.uppercase()))
    }
}
