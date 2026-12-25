package com.taocrypt.micmask.kx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 悬浮调音台用的 kX 辅助：参数名翻译模板、滑块换算、机架增益估计（自造样本） */
class KxUiTest {
    @Test fun templateReplacesDigits() {
        assertEquals("输入 {0} 电平" to listOf("3"), KxUi.template("输入 3 电平"))
        assertEquals("输出 {0}/{1}" to listOf("13", "14"), KxUi.template("输出 13/14"))
        assertEquals("预延迟 ×{0}" to listOf("10"), KxUi.template("预延迟 ×10"))
        assertEquals("增益" to emptyList<String>(), KxUi.template("增益"))
        // 与界面 tr 的占位符替换配合：模板查不到时回落原文
        assertEquals("输入 3 电平", KxUi.label("输入 3 电平") { t, a -> var s = t; a.forEachIndexed { i, v -> s = s.replace("{$i}", v.toString()) }; s })
    }

    @Test fun posRoundTripAndLargeRanges() {
        val p = KxP("x", -600, 600, 0, "cB")
        for (v in listOf(-600, -1, 0, 250, 600)) assertEquals(v, KxUi.fromPos(p, KxUi.toPos(p, v)))
        val raw = KxP("r", 0, 0x7fffffff, 0, "lvl")
        assertEquals(0x7fffffff, KxUi.fromPos(raw, 1f)); assertEquals(0, KxUi.fromPos(raw, 0f))
        assertEquals("-60.0 dB", KxUi.value(p, -600)); assertEquals("100%", KxUi.value(raw, 0x7fffffff)); assertEquals("50.0%", KxUi.value(raw, 0x3fffffff))
    }

    private val sample = """
        [pgm_1]
        guid=79B68B0B-CD7E-4856-BA97-31189A6AE8E9
        name=a
        flag=3
        p0=0x20000000
        conn_4000=-1 0x2200
        conn_4001=-1 0x2201
        [microcode]
        mc_0=1
    """.trimIndent()

    @Test fun gainEstimateIsMonotonic() {
        val r = KxRack.fromDoc("t", KxFile.parseText(sample), KxEngineTest.lib)
        val s = r.slot(1)!!
        val base = KxUi.estimateGain(r.compile().image, 0.3)
        assertTrue(base.db.isFinite())
        if (s.params.isNotEmpty()) {
            s.params[0] = 0x7fffffff
            val up = KxUi.estimateGain(r.compile().image, 0.3)
            assertTrue("增益参数调大后估计值应升高（${base.db} → ${up.db}）", up.db >= base.db - 0.01)
        }
    }

    /** test13：参数数字输入按显示单位往返，越界钳到范围、按 step 取整 */
    @Test fun numberInputRoundTrip() {
        val cb = KxP("增益", -600, 120, 0, "cB")
        assertEquals(-12.5f, KxUi.toInput(cb, -125), 1e-4f)
        assertEquals(-125, KxUi.fromInput(cb, -12.5f))
        assertEquals(120, KxUi.fromInput(cb, 99f))
        val sp = KxUi.inputSpec(cb); assertEquals(-60f, sp.min, 1e-4f); assertEquals(12f, sp.max, 1e-4f); assertEquals("dB", sp.unit)
        val ms = KxP("延迟", 0, 1000, 0, "ms", step = 10)
        assertEquals(250, KxUi.fromInput(ms, 247f))
        val lvl = KxP("电平", 0, 0x7fffffff, 0, "lvl")
        assertEquals(0x7fffffff, KxUi.fromInput(lvl, 100f))
        assertEquals(50f, KxUi.toInput(lvl, KxUi.fromInput(lvl, 50f)), 0.01f)
        val eq = KxP("频率", 0, 32767, 0, "eqf")
        val v = KxUi.fromInput(eq, 1000f)
        assertEquals(1000f, KxUi.toInput(eq, v), 1f)
    }
}
