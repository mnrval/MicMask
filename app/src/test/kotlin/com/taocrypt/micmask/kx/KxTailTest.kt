package com.taocrypt.micmask.kx

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

/**
 * 「旁路了 Reverb R 还有混响」：旁路命令语义 + 尾巴来源标记（自造机架，不依赖用户包）。
 * 机架：话筒 → Reverb R → Delay B（回声，默认反馈 ≈ 0.66）→ 搬运到前置输出。
 */
class KxTailTest {
    private val lib = KxEngineTest.lib
    private val RV = "80100009-0adf-11d6-bfbc-d4f706e10c52"
    private val DL = "bc7d0aa0-118a-11d8-b0d0-94d55a284910"

    private fun slot(pgm: Int, guid: String, conns: Map<Int, KxSrc>): KxSlot {
        val def = KxPlugins.def(guid, lib)!!; val mc = def.microcode(lib)!!
        return KxSlot(pgm, guid, "inst$pgm", def, mc, IntArray(def.params.size) { def.params[it].def }, 0, KxRack.OK, "", conns)
    }
    private fun rack(): KxRack {
        val sink = KxMicrocode("sink", "sink", 0, 0, "", "", listOf(KxReg("a", 0x4000, 7, 0), KxReg("b", 0x4001, 7, 0)),
            listOf(intArrayOf(4, 0x2300, 0x2040, 0x4000, 0x2041), intArrayOf(4, 0x2301, 0x2040, 0x4001, 0x2041)))
        val rv = slot(1, RV, mapOf(0x4000 to KxSrc(-1, KxConst.KX_IN(0)), 0x4001 to KxSrc(-1, KxConst.KX_IN(1))))
        val dl = slot(2, DL, mapOf(0x4000 to KxSrc(1, 0x8000), 0x4001 to KxSrc(1, 0x8001)))
        val sk = KxSlot(3, "sink", "sink", null, sink, IntArray(0), 0, KxRack.OK, "", mapOf(0x4000 to KxSrc(2, 0x8000), 0x4001 to KxSrc(2, 0x8001)))
        return KxRack("t", listOf(rv, dl, sk), outSel = 1)
    }
    /** 0.1 s 处 10 ms 噪声脉冲，跑 3 s */
    private fun run(img: IntArray, cmds: IntArray = IntArray(0)): FloatArray {
        val e = KxRefEngine(img); e.push(cmds)
        val rnd = java.util.Random(7); val n = 48000 * 3
        val buf = FloatArray(n) { i -> if (i in 4800 until 5280) ((rnd.nextDouble() - 0.5) * 0.5).toFloat() else 0f }
        var o = 0; while (o < n) { val m = minOf(480, n - o); val b = buf.copyOfRange(o, o + m); e.process(b, m); b.copyInto(buf, o); o += m }
        return buf
    }
    private fun db(b: FloatArray, from: Int, to: Int): Double { var s = 0.0; for (i in from until to) s += b[i].toDouble() * b[i]; return 10 * log10(s / (to - from) + 1e-30) }

    @Test fun tailKindByPluginType() {
        val r = rack()
        assertEquals(KxUi.TAIL_REVERB, KxUi.tailKind(r.slot(1)!!))
        assertEquals(KxUi.TAIL_ECHO, KxUi.tailKind(r.slot(2)!!))
        assertEquals(KxUi.TAIL_NONE, KxUi.tailKind(r.slot(3)!!))
        // 短延迟线（镶边，780 样本）不算回声；实例名不参与判断
        val fl = slot(4, "99651dbe-9d73-45f1-97e4-07c1a9459839", emptyMap())
        assertEquals(KxUi.TAIL_NONE, KxUi.tailKind(fl))
    }

    @Test fun reverbBypassIsOneModeCommandAndBitExact() {
        val r = rack(); val live = KxLive(r)
        val cmd = live.setMode(1, 1)
        assertArrayEquals(intArrayOf(KxEngineCmd.MODE, live.compiled.progIndex(1), 1, 0), cmd)
        assertEquals(0, live.setMode(1, 1).size)   // 重复旁路不再下发
        val full = rack().also { it.slot(1)!!.mode = 1 }.compile()
        assertArrayEquals(run(full.image), run(live.compiled.image, cmd), 0f)
    }

    @Test fun echoTailSurvivesReverbBypassUntilDelayBypassed() {
        val win = 48000 / 5 to 48000 * 3   // 0.2 s 起（脉冲结束 90 ms 后）
        val peak = db(run(rack().compile().image), 4800, 5280 + 480)
        val all = run(rack().compile().image)
        val l1 = KxLive(rack()); val revOff = run(l1.compiled.image, l1.setMode(1, 1))
        val l2 = KxLive(rack()); val both = run(l2.compiled.image, l2.setMode(1, 1) + l2.setMode(2, 1))
        val l3 = KxLive(rack()); val dlOff = run(l3.compiled.image, l3.setMode(2, 1))
        assertTrue("全开有尾巴", db(all, win.first, win.second) > peak - 40)
        // 只旁路混响：回声的重复尾巴还在（这就是用户听到的「旁路了还有混响」）
        assertTrue("旁路混响后回声仍在 ${db(revOff, win.first, win.second)} vs $peak", db(revOff, win.first, win.second) > peak - 40)
        // 只旁路回声：混响尾巴还在
        assertTrue("旁路回声后混响仍在", db(dlOff, win.first, win.second) > peak - 60)
        // 两个都旁路：直通，脉冲结束后完全静音
        assertTrue("都旁路后无尾巴", both.copyOfRange(5280 + 2, both.size).all { it == 0f })
    }
}
