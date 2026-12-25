package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** test17：说话闪避增益计算（Ducker）与调音台里只压伴奏、默认关时逐样本不变 */
class DuckerTest {
    private val sr = 48000
    private val hop = sr / 100   // 10 ms 一块

    @Test fun offStaysUnity() {
        val d = Ducker(sr)
        repeat(100) { assertEquals(1f, d.step(0.8f, hop, false, -12f), 0f) }
        assertFalse(d.speaking)
    }

    @Test fun speakingDucksToDepthWithAttack() {
        val d = Ducker(sr)
        val target = Ducker.dbToLin(-12f)
        // 第一块就开始下降，但不会一步到底（有启动平滑）
        val g1 = d.step(0.3f, hop, true, -12f)
        assertTrue("第一块开始压低：$g1", g1 < 1f)
        assertTrue("启动平滑：第一块不直接到目标", g1 > target + 0.05f)
        assertTrue(d.speaking)
        // 20 ms 启动常数：200 ms 后应基本到目标
        repeat(19) { d.step(0.3f, hop, true, -12f) }
        assertEquals(target, d.gain, 1e-3f)
        // 增益单调不升
        var last = d.gain
        repeat(10) { val g = d.step(0.3f, hop, true, -12f); assertTrue(g <= last + 1e-6f); last = g }
    }

    @Test fun holdThenSlowRelease() {
        val d = Ducker(sr)
        repeat(40) { d.step(0.3f, hop, true, -12f) }
        val ducked = d.gain
        // 停顿 100 ms（< 保持 180 ms）：仍在压低
        repeat(10) { d.step(0f, hop, true, -12f) }
        assertEquals(ducked, d.gain, 1e-3f)
        assertTrue(d.speaking)
        // 保持期过后开始恢复，释放（400 ms）比启动慢：恢复 100 ms 后仍明显低于 1
        repeat(10) { d.step(0f, hop, true, -12f) }
        assertFalse(d.speaking)
        repeat(10) { d.step(0f, hop, true, -12f) }
        assertTrue("释放平滑：${d.gain}", d.gain < 0.75f && d.gain > ducked)
        // 再过 4 s 回到 1
        repeat(400) { d.step(0f, hop, true, -12f) }
        assertEquals(1f, d.gain, 1e-3f)
    }

    @Test fun belowThresholdNoDuck() {
        val d = Ducker(sr)
        val quiet = Ducker.dbToLin(-50f)   // 低于 -38 dBFS 判据（底噪）
        repeat(50) { d.step(quiet, hop, true, -12f) }
        assertEquals(1f, d.gain, 0f)
    }

    @Test fun depthClampedAndSwitchOffRecoversSmoothly() {
        val d = Ducker(sr)
        repeat(100) { d.step(0.5f, hop, true, -80f) }
        assertEquals(Ducker.dbToLin(Ducker.DEPTH_MIN), d.gain, 1e-3f)
        // 关掉开关：平滑回 1，不跳变
        val g = d.step(0.5f, hop, false, -80f)
        assertTrue(g < 0.5f)
        repeat(300) { d.step(0.5f, hop, false, -80f) }
        assertEquals(1f, d.gain, 1e-3f)
    }

    @Test fun consoleDucksOnlyAccompaniment() {
        val c = ConsoleMix(sr)
        val p = ConsoleMix.defaults()
        assertEquals(0f, p[ConsoleMix.P_DUCK], 0f)
        assertEquals(Ducker.DEPTH_DEFAULT, p[ConsoleMix.P_DUCK_DB], 0f)
        p[ConsoleMix.P_DUCK] = 1f; p[ConsoleMix.P_DUCK_DB] = -12f
        c.set(p)
        val mon = FloatArray(hop); val sfx = FloatArray(hop)
        val acc = FloatArray(hop) { 0.2f }
        var buf = FloatArray(hop)
        // 人声 0.3 持续说话 + 伴奏 0.2（导入文件，耳返也混）
        repeat(60) { buf = FloatArray(hop) { 0.3f }; c.accPrepare(acc, true, false, hop); c.mix(buf, sfx, false, mon, hop) }
        val g = Ducker.dbToLin(-12f)
        assertEquals(g, c.duckGain, 1e-3f)
        // 发送 = 人声（不压）+ 伴奏 × 闪避增益；耳返同样
        assertEquals(0.3f + 0.2f * g, buf[hop - 1], 2e-3f)
        assertEquals(0.3f + 0.2f * g, mon[hop - 1], 2e-3f)
    }

    @Test fun consoleDuckOffBitExact() {
        // 默认关：带伴奏时与未加闪避前逐样本相同（闪避增益恒 1，不进乘法分支）
        val a = ConsoleMix(sr); val b = ConsoleMix(sr)
        val pb = ConsoleMix.defaults(); pb[ConsoleMix.P_DUCK_DB] = -30f; b.set(pb)   // 只改压低量、不开：也不该有影响
        val monA = FloatArray(hop); val monB = FloatArray(hop); val sfx = FloatArray(hop)
        for (k in 0 until 30) {
            val v = FloatArray(hop) { i -> 0.5f * kotlin.math.sin((k * hop + i) * 0.05f) }
            val acc = FloatArray(hop) { i -> 0.25f * kotlin.math.sin((k * hop + i) * 0.013f) }
            val ba = v.copyOf(); val bb = v.copyOf()
            a.accPrepare(acc, true, false, hop); a.mix(ba, sfx, false, monA, hop)
            b.accPrepare(acc, true, false, hop); b.mix(bb, sfx, false, monB, hop)
            assertArrayEquals(ba, bb, 0f); assertArrayEquals(monA, monB, 0f)
        }
        assertTrue(abs(b.duckGain - 1f) < 1e-9f)
    }
}
