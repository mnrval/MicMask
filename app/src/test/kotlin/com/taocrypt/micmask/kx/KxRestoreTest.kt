package com.taocrypt.micmask.kx

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「恢复导入值 / 恢复插件默认值」：参数回到导入副本 / kX 源码默认值，只走差分命令，
 * 下发后的运行结果与「按目标参数整套编译」逐位一致；存档往返保留导入副本，旧存档无副本时用当前值兼作导入值。
 */
class KxRestoreTest {
    private val lib = KxEngineTest.lib
    private val RV = "80100009-0adf-11d6-bfbc-d4f706e10c52"
    private val DL = "bc7d0aa0-118a-11d8-b0d0-94d55a284910"

    /** 导入时的参数：每个插件第 0 个参数相对默认值挪一步（模拟用户包里的非默认设置） */
    private fun imported(def: KxPluginDef) = IntArray(def.params.size) { k -> val p = def.params[k]; if (k == 0) (p.def + maxOf(1, (p.max - p.min) / 4)).coerceIn(p.min, p.max) else p.def }
    private fun slot(pgm: Int, guid: String, conns: Map<Int, KxSrc>): KxSlot {
        val def = KxPlugins.def(guid, lib)!!; val mc = def.microcode(lib)!!
        return KxSlot(pgm, guid, "inst$pgm", def, mc, imported(def), 0, KxRack.OK, "", conns)
    }
    private fun rack(): KxRack {
        val sink = KxMicrocode("sink", "sink", 0, 0, "", "", listOf(KxReg("a", 0x4000, 7, 0), KxReg("b", 0x4001, 7, 0)),
            listOf(intArrayOf(4, 0x2300, 0x2040, 0x4000, 0x2041), intArrayOf(4, 0x2301, 0x2040, 0x4001, 0x2041)))
        val rv = slot(1, RV, mapOf(0x4000 to KxSrc(-1, KxConst.KX_IN(0)), 0x4001 to KxSrc(-1, KxConst.KX_IN(1))))
        val dl = slot(2, DL, mapOf(0x4000 to KxSrc(1, 0x8000), 0x4001 to KxSrc(1, 0x8001)))
        val sk = KxSlot(3, "sink", "sink", null, sink, IntArray(0), 0, KxRack.OK, "", mapOf(0x4000 to KxSrc(2, 0x8000), 0x4001 to KxSrc(2, 0x8001)))
        return KxRack("t", listOf(rv, dl, sk), outSel = 1)
    }
    private fun run(img: IntArray, cmds: IntArray = IntArray(0)): FloatArray {
        val e = KxRefEngine(img); e.push(cmds)
        val rnd = java.util.Random(3); val n = 48000
        val buf = FloatArray(n) { ((rnd.nextDouble() - 0.5) * 0.4).toFloat() }
        var o = 0; while (o < n) { val m = minOf(480, n - o); val b = buf.copyOfRange(o, o + m); e.process(b, m); b.copyInto(buf, o); o += m }
        return buf
    }
    /** 用户改动：每个可调参数挪到另一端 */
    private fun tweak(live: KxLive): IntArray {
        val out = ArrayList<Int>()
        for (s in live.rack.slots) s.paramDefs.forEachIndexed { k, p -> if (p.max > p.min) live.setParam(s.pgm, k, if (s.params[k] == p.max) p.min else p.max).forEach { out += it } }
        return out.toIntArray()
    }

    @Test fun restoreImportedMatchesImportAndCommandsAreDiff() {
        val r = rack(); val want = r.slots.map { it.params.copyOf() }
        val live = KxLive(r)
        val c1 = tweak(live)
        assertFalse(r.slot(1)!!.isImported())
        val c2 = live.restoreImported(1)
        assertArrayEquals(want[0], r.slot(1)!!.params)
        assertTrue(r.slot(1)!!.isImported()); assertFalse("只恢复了一个插件", r.slot(2)!!.isImported())
        // 差分命令只有 SETREG / PATCH，无整套重载
        assertTrue(c2.isNotEmpty() && c2.size % 4 == 0)
        for (i in c2.indices step 4) assertTrue(c2[i] == KxEngineCmd.SETREG || c2[i] == KxEngineCmd.PATCH)
        val c3 = live.restoreImported()
        r.slots.forEachIndexed { i, s -> assertArrayEquals(want[i], s.params) }
        assertEquals("已是导入值时不再下发", 0, live.restoreImported().size)
        // 运行结果与「直接按导入参数编译」逐位一致
        assertArrayEquals(run(rack().compile().image), run(live.compiled.image, c1 + c2 + c3), 0f)
    }

    @Test fun restoreDefaultsMatchesPluginDefaults() {
        val r = rack(); val live = KxLive(r)
        val c1 = tweak(live)
        val c2 = live.restoreDefaults()
        for (s in r.slots) {
            val d = s.def
            if (d == null) { assertNull(s.defaults); continue }
            assertArrayEquals(IntArray(d.params.size) { d.params[it].def }, s.params)
            assertTrue(s.isDefault())
        }
        val ref = rack().also { rr -> rr.slots.forEach { s -> s.defaults?.copyInto(s.params) } }.compile()
        assertArrayEquals(run(ref.image), run(live.compiled.image, c1 + c2), 0f)
    }

    @Test fun genericPluginDefaultIsMicrocodeInit() {
        val g = lib.entries.first { (k, _) -> KxPlugins.def(k, lib) is KxGeneric && lib[k]!!.controls.isNotEmpty() }
        val def = KxPlugins.def(g.key, lib)!!
        val s = KxSlot(9, g.key, "g", def, g.value, IntArray(def.params.size) { 123 }, 0, KxRack.OK, "", emptyMap())
        assertArrayEquals(g.value.controls.map { it.p }.toIntArray(), s.defaults)
    }

    @Test fun unavailableDefaultsAreNull() {
        val sk = KxSlot(1, "x", "x", null, KxMicrocode("x", "", 0, 0, "", "", emptyList(), emptyList()), intArrayOf(1, 2), 1, KxRack.SKIP, KxRack.SKIP_NOTE, emptyMap())
        assertNull(sk.defaults)
        val dOnly = KxDefaultsOnly("82ed3514-615a-4aac-aee0-0ddaefa024e1", "3D", KxPlugins.DEFAULTS_NOTE)
        assertNull(KxSlot(2, dOnly.guid, "d", dOnly, KxMicrocode("d", "", 0, 0, "", "", emptyList(), emptyList()), intArrayOf(5), 0, KxRack.APPROX, dOnly.note, emptyMap()).defaults)
    }

    @Test fun savedImportCopyIsKeptAndLegacyFallsBack() {
        // 存档往返（org.json 在 JVM 单测里不可用，直接走 fromJson 用的 restore）：插件参数改过，p0 = 导入副本
        val pg = listOf(KxPgm(1, RV, "rv", 3, intArrayOf(5, 6, 7), emptyMap()), KxPgm(2, DL, "dl", 3, intArrayOf(1, 2), emptyMap()))
        val orig = mapOf(1 to intArrayOf(9, 9, 9), 2 to intArrayOf(4))
        val back = KxRack.restore("t", pg, orig, false, lib)
        assertFalse(back.legacyOrig)
        val s1 = back.slot(1)!!
        assertEquals(9, s1.orig[0]); assertEquals(5, s1.params[0]); assertFalse(s1.isImported())
        // 副本比参数短：缺的位置取当前值
        val s2 = back.slot(2)!!
        assertEquals(4, s2.orig[0]); assertEquals(s2.params[1], s2.orig[1])
        // 旧存档（v1、无 p0）：当前值兼作导入值
        val lb = KxRack.restore("t", pg, emptyMap(), true, lib)
        assertTrue(lb.legacyOrig)
        lb.slots.forEach { assertTrue(it.isImported()) }
    }
}
