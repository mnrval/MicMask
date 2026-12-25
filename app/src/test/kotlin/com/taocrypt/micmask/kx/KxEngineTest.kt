package com.taocrypt.micmask.kx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class KxEngineTest {
    companion object {
        val lib: Map<String, KxMicrocode> by lazy { KxMicrocodeLib.parse(File("src/main/assets/kxfx/microcode.txt").readText()) }
        const val ONE = 0x7fffffff
        fun f(x: Double) = KxConst.dbl(x)
        /** 单插件机架：输入接物理 KX_IN(0/1)，输出写到 KX_OUT(0/1)（再加一级 MACINTS ×1 搬运，逐位不损失） */
        fun single(mc: KxMicrocode, setup: (KxInst) -> Unit = {}): KxRefEngine {
            val i = KxInst(1, mc)
            mc.inputs.forEachIndexed { k, r -> i.conns[r.num] = KxSrc(-1, KxConst.KX_IN(k and 1)) }
            setup(i)
            val outs = mc.outputs
            val sink = KxMicrocode("sink", "sink", 0, 0, "", "", listOf(KxReg("a", 0x4000, 7, 0), KxReg("b", 0x4001, 7, 0)),
                listOf(intArrayOf(4, 0x2300, 0x2040, 0x4000, 0x2041), intArrayOf(4, 0x2301, 0x2040, 0x4001, 0x2041)))
            val s = KxInst(2, sink)
            if (outs.isNotEmpty()) { s.conns[0x4000] = KxSrc(1, outs[0].num); s.conns[0x4001] = KxSrc(1, outs.getOrElse(1) { outs[0] }.num) }
            return KxRefEngine(KxCompiler.compile(listOf(i, s), 1).image)
        }
        /** 一条指令的小程序：寄存器 0x8000..（static），结果写 0x8010 */
        fun op1(op: Int, a: Int, x: Int, y: Int, pre: List<IntArray> = emptyList()): Int {
            val regs = listOf(KxReg("a", 0x8000, 1, a), KxReg("x", 0x8001, 1, x), KxReg("y", 0x8002, 1, y), KxReg("r", 0x8010, 1, 0))
            val mc = KxMicrocode("t", "t", 0, 0, "", "", regs, pre + listOf(intArrayOf(op, 0x8010, 0x8000, 0x8001, 0x8002)))
            val c = KxCompiler.compile(listOf(KxInst(1, mc)), 1)
            val e = KxRefEngine(c.image); e.step(0, 0)
            return e.r[c.slot(0, 0x8010, false)]
        }
    }

    @Test fun macsSaturatesAndWraps() {
        val h = 0x40000000
        assertEquals(ONE, op1(KxConst.MACS, h, h, ONE + 0))                     // 0.5 + 0.5·1 → 饱和到 1
        assertEquals(0x7fffffff + 0, op1(KxConst.MACS, ONE, ONE, ONE))
        assertTrue(op1(KxConst.MACW, h, 0x60000000, ONE) < 0)                          // 环绕成负数
        assertEquals(Int.MIN_VALUE, op1(KxConst.MACS1, -h, h, ONE))
        assertEquals(h + 3, op1(KxConst.MACINTS, h, 1, 3))
        assertEquals(ONE, op1(KxConst.MACINTS, h, h, 4))
        assertEquals(6, op1(KxConst.ACC3, 1, 2, 3))
        assertEquals(ONE, op1(KxConst.ACC3, ONE, ONE, ONE))
        assertEquals(0x0f0f0f0f xor 0x00ff00ff, op1(KxConst.ANDXOR, 0x0f0f0f0f, -1, 0x00ff00ff))
        assertEquals(12344, op1(KxConst.TSTNEG, -12345, -12345, 0))    // tstneg out, in, in, 0 ≈ |in|（反码）
        assertEquals(5, op1(KxConst.LIMIT, 10, 5, 3)); assertEquals(3, op1(KxConst.LIMIT, 1, 5, 3))
        assertEquals(5, op1(KxConst.LIMIT1, 1, 5, 3)); assertEquals(3, op1(KxConst.LIMIT1, 10, 5, 3))
        // interp: a + x·(y − a)
        assertEquals(0x30000000, op1(KxConst.INTERP, 0x20000000, h, 0x40000000), 1)
    }

    private fun assertEquals(e: Int, a: Int, tol: Int) = assertTrue("expected $e got $a", abs(e.toLong() - a) <= tol)

    @Test fun accumulatorKeepsHeadroom() {
        // macs 0, 1, 0.5, 1（累加器 1.5，不饱和）→ macsn out, accum, 0.6, 1 → 0.9（dane.htm 的例子）
        val regs = listOf(KxReg("h", 0x8000, 1, 0x40000000), KxReg("s", 0x8001, 1, f(0.6)), KxReg("r", 0x8010, 1, 0))
        val code = listOf(intArrayOf(0, 0x2040, 0x204f, 0x8000, 0x204f), intArrayOf(1, 0x8010, 0x2056, 0x8001, 0x204f))
        val c = KxCompiler.compile(listOf(KxInst(1, KxMicrocode("t", "t", 0, 0, "", "", regs, code))), 1)
        val e = KxRefEngine(c.image); e.step(0, 0)
        assertEquals(0.9, e.r[c.slot(0, 0x8010, false)] / 2147483648.0, 1e-6)
    }

    @Test fun logExpRoundTrip() {
        for (res in intArrayOf(1, 7, 15, 31)) for (x in intArrayOf(1 shl 30, 123456789, 99999, 777, -555555, 0x7fffffff)) {
            val y = KxRefEngine.dspLog(x, res, 0)
            val z = KxRefEngine.dspExp(y, res, 0)
            val tol = maxOf(8L, abs(x.toLong()) shr 24)
            assertTrue("res=$res x=$x y=$y z=$z", abs(z.toLong() - x) <= tol)
        }
        // maxexp=1、sign=1 → 绝对值（dane.htm）
        assertEquals(0x30000000, KxRefEngine.dspLog(-0x30000000, 1, 1), 2)
        // maxexp=31 时 LOG(1.0) ≈ 1，LOG(0.5) ≈ 1 − 1/32
        assertEquals(1.0, KxRefEngine.dspLog(0x7fffffff, 31, 0) / 2147483648.0, 1e-6)
        assertEquals(1 - 1 / 32.0, KxRefEngine.dspLog(0x40000000, 31, 0) / 2147483648.0, 1e-6)
    }

    @Test fun skipFollowsKxUsage() {
        // ccr 来自上一条结果：负 → 0x4 成立；>0 → 0x180 成立；0 → 0x8 成立
        assertTrue(KxRefEngine.ccTest(KxRefEngine.flags(-5, false), 0x4))
        assertTrue(KxRefEngine.ccTest(KxRefEngine.flags(5, false), 0x180))
        assertTrue(!KxRefEngine.ccTest(KxRefEngine.flags(0, false), 0x180))
        assertTrue(KxRefEngine.ccTest(KxRefEngine.flags(0, false), 0x8))
        assertTrue(KxRefEngine.ccTest(0, 0x7fffffff))
        // 程序：r = 1；若 a<0 跳过下一条（r = 2）
        val regs = listOf(KxReg("a", 0x8000, 1, -1), KxReg("one", 0x8001, 1, 1), KxReg("cnt", 0x8002, 1, 1), KxReg("r", 0x8010, 1, 0))
        // cc_test 0x4（负）用常量 C_4 = 0x2044
        val code = listOf(intArrayOf(0, 0x2040, 0x8000, 0x2040, 0x2040), intArrayOf(15, 0x2057, 0x2057, 0x2044, 0x8002),
            intArrayOf(6, 0x8010, 0x8001, 0x8001, 0x2040))
        val c = KxCompiler.compile(listOf(KxInst(1, KxMicrocode("t", "t", 0, 0, "", "", regs, code))), 1)
        val e = KxRefEngine(c.image); e.step(0, 0)
        assertEquals(0, e.r[c.slot(0, 0x8010, false)])
    }

    private fun sine(freq: Double, n: Int, amp: Double = 0.25) = IntArray(n) { (amp * sin(2 * PI * freq * it / 48000) * 2147483647).toInt() }
    private fun runL(e: KxRefEngine, x: IntArray) = IntArray(x.size) { (e.step(x[it], x[it]) shr 32).toInt() }
    private fun rms(x: IntArray, from: Int) = sqrt(x.drop(from).sumOf { (it / 2147483648.0).let { v -> v * v } } / (x.size - from))

    @Test fun gainIsUnityAndDoubles() {
        val mc = lib["79b68b0b-cd7e-4856-ba97-31189a6ae8e9"]!!
        val x = sine(1000.0, 2000)
        val e1 = single(mc) { KxPlugins.gain.apply(it, intArrayOf(0x20000000)) }
        val y1 = runL(e1, x)
        for (k in x.indices) assertEquals(x[k].toLong(), y1[k].toLong(), 0)   // 插件与搬运级在同一样本内执行：零延迟、逐位一致
        val e2 = single(mc) { KxPlugins.gain.apply(it, intArrayOf(0x40000000)) }
        val y2 = runL(e2, x)
        assertEquals(2.0, rms(y2, 10) / rms(y1, 10), 1e-4)
    }
    private fun assertEquals(e: Long, a: Long, tol: Long) = assertTrue("expected $e got $a", abs(e - a) <= tol)

    @Test fun gainxZeroIsBitExactIdentity() {
        val mc = lib["e063bf42-054c-4485-b11d-68bca792aea8"]!!
        val x = sine(440.0, 1000)
        val e = single(mc) { KxPlugins.gainx.apply(it, intArrayOf(0)) }
        val y = runL(e, x)
        for (k in x.indices) assertEquals(x[k].toLong(), y[k].toLong(), 0)
    }

    @Test fun highpassMatchesBiquadReference() {
        val mc = lib["b9c879c8-e95e-4463-a470-41348f475d59"]!!
        // FREQ 参数 13000 ≈ 1 kHz（20·exp(ln(1000)/19980·v)），Q 0.7
        val p = intArrayOf(13000, 70)
        for (fr in doubleArrayOf(100.0, 300.0, 3000.0, 10000.0)) {
            val e = single(mc) { KxPlugins.eqHighpass.apply(it, p) }
            val x = sine(fr, 9600)
            val y = runL(e, x)
            // 双精度参考：RBJ 高通
            val fc = (20 * Math.exp((Math.log(1000.0) / 19980) * 13000)).toInt().toDouble()
            val w = 2 * PI * fc / 48000; val al = sin(w) / (2 * 0.7); val cs = Math.cos(w)
            val b0 = (1 + cs) / 2; val b1 = -(1 + cs); val b2 = b0; val a0 = 1 + al; val a1 = -2 * cs; val a2 = 1 - al
            var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
            val ref = DoubleArray(x.size) { val xi = x[it] / 2147483648.0; val yo = (b0 * xi + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0; x2 = x1; x1 = xi; y2 = y1; y1 = yo; yo }
            val gRef = sqrt(ref.drop(4800).sumOf { it * it } / 4800) / rms(x, 4800)
            val gDsp = rms(y, 4800) / rms(x, 4800)
            assertEquals(20 * log10(gRef), 20 * log10(gDsp), 0.1)
        }
    }

    @Test fun delayBImpulseArrivesOnTime() {
        val mc = lib["bc7d0aa0-118a-11d8-b0d0-94d55a284910"]!!
        val time = 0x10000000   // 1/8 → 4000 样本
        val e = single(mc) { i -> KxGeneric(mc.guid, mc).apply(i, intArrayOf(0, ONE, 0, time, 0x40000000)) }
        val x = IntArray(9000); x[0] = 0x40000000
        val y = runL(e, x)
        val pk = y.indices.maxByOrNull { abs(y[it].toLong()) }!!
        assertTrue("peak at $pk", abs(pk - 4000) <= 2)
    }

    @Test fun silenceInSilenceOutAndNoBlowup() {
        val guids = listOf("79b68b0b-cd7e-4856-ba97-31189a6ae8e9", "e063bf42-054c-4485-b11d-68bca792aea8", "80100004-0adf-11d6-bfbc-d4f706e10c52",
            "d7e58d27-eb7f-4cde-84fc-a4a238fc1025", "441a09a2-3d0b-11d6-a4c7-8fae6d701845", "141a09a2-3d0b-11d6-a4c7-8fae6d701847",
            "b9c879c8-e95e-4463-a470-41348f475d59", "7065d870-c198-4304-84ae-d9aecdbd857b", "4b430233-0573-4ea4-8dff-a196ad09f906",
            "80100009-0adf-11d6-bfbc-d4f706e10c52", "bc7d0aa0-118a-11d8-b0d0-94d55a284910", "99651dbe-9d73-45f1-97e4-07c1a9459839",
            "8010000f-0adf-11d6-bfbc-d4f706e10c52", "8010000d-0adf-11d6-bfbc-d4f706e10c52", "7c0403d2-aa58-41e8-b977-8deff222844e")
        for (g in guids) {
            val mc = lib[g]!!
            val d = KxPlugins.def(g, lib)!!
            val e = single(mc) { d.apply(it, IntArray(d.params.size) { k -> d.params[k].def }) }
            val y = runL(e, IntArray(48000))
            val peak = y.maxOf { abs(it.toLong()) } / 2147483648.0
            assertTrue("$g silent peak $peak", peak < 1e-3)
            // 满幅噪声输入不卡死、输出有界（整数实现天然无 NaN）
            val rnd = java.util.Random(1)
            val e2 = single(mc) { d.apply(it, IntArray(d.params.size) { k -> d.params[k].def }) }
            runL(e2, IntArray(4800) { rnd.nextInt() })
        }
    }
}
