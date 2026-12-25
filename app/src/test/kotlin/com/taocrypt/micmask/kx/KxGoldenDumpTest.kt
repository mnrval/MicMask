package com.taocrypt.micmask.kx

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataOutputStream
import java.io.File

/**
 * 给原生解释器做逐位对照用：把若干单插件机架的 Image、输入与 Kotlin 参考输出写到 build/kx-golden/（tools/kx/host_check.cpp 读取比对）。
 */
class KxGoldenDumpTest {
    @Test fun dump() {
        val lib = KxEngineTest.lib
        val dir = File("build/kx-golden").apply { mkdirs() }
        val guids = listOf("79b68b0b-cd7e-4856-ba97-31189a6ae8e9", "80100004-0adf-11d6-bfbc-d4f706e10c52", "441a09a2-3d0b-11d6-a4c7-8fae6d701845",
            "141a09a2-3d0b-11d6-a4c7-8fae6d701847", "b9c879c8-e95e-4463-a470-41348f475d59", "7065d870-c198-4304-84ae-d9aecdbd857b",
            "4b430233-0573-4ea4-8dff-a196ad09f906", "80100009-0adf-11d6-bfbc-d4f706e10c52", "bc7d0aa0-118a-11d8-b0d0-94d55a284910",
            "99651dbe-9d73-45f1-97e4-07c1a9459839", "8010000f-0adf-11d6-bfbc-d4f706e10c52", "7c0403d2-aa58-41e8-b977-8deff222844e",
            "1175058b-a0df-4960-bdfb-0d4d2b3fd750", "441a09a7-3d0b-11d6-a4c7-8fae6d701845")
        val rnd = java.util.Random(7)
        val n = 24000
        val input = IntArray(n) { ((Math.sin(it * 0.031) * 0.3 + (rnd.nextDouble() - 0.5) * 0.2) * 2147483647).toInt() }
        for (g in guids) {
            val mc = lib[g]!!; val d = KxPlugins.def(g, lib)!!
            val img = KxCompiler.compile(listOf(KxInst(1, mc).also { i ->
                mc.inputs.forEachIndexed { k, r -> i.conns[r.num] = KxSrc(-1, KxConst.KX_IN(k and 1)) }
                d.apply(i, IntArray(d.params.size) { k -> d.params[k].def })
            }, KxInst(2, KxMicrocode("sink", "sink", 0, 0, "", "", listOf(KxReg("a", 0x4000, 7, 0), KxReg("b", 0x4001, 7, 0)),
                listOf(intArrayOf(4, 0x2300, 0x2040, 0x4000, 0x2041), intArrayOf(4, 0x2301, 0x2040, 0x4001, 0x2041)))).also { s ->
                val o = mc.outputs; if (o.isNotEmpty()) { s.conns[0x4000] = KxSrc(1, o[0].num); s.conns[0x4001] = KxSrc(1, o.getOrElse(1) { o[0] }.num) } }), 1).image
            val e = KxRefEngine(img)
            val out = LongArray(n) { e.step(input[it], input[it]) }
            DataOutputStream(File(dir, g.take(8) + ".bin").outputStream().buffered()).use { s ->
                s.writeInt(img.size); img.forEach { s.writeInt(it) }
                s.writeInt(n); input.forEach { s.writeInt(it) }; out.forEach { s.writeLong(it) }
            }
        }
        assertTrue(dir.listFiles()!!.size >= guids.size)
    }
}
