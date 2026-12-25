package com.taocrypt.micmask.inject

import com.taocrypt.micmask.ConsoleEcho
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** test20：独立回荡单元：关闭后尾音继续并单调衰减到阈值再归零 / 旁路；再打开无缝；换位置无大幅跳变 */
class EchoUnitTest {
    private val sr = 48000
    private val blk = 480

    private fun noise(seed: Int, n: Int, amp: Float): FloatArray { var s = seed; return FloatArray(n) { s = s * 1103515245 + 12345; ((s ushr 8) % 2001 - 1000) / 1000f * amp } }

    @Test fun offTailDecaysThenBypass() {
        val u = EchoUnit(sr, blk)
        u.amt = 0.5f; u.enabled = true
        val src = noise(7, sr / 2, 0.5f)   // 0.5 s 人声
        val b = FloatArray(blk)
        var p = 0
        while (p < src.size) { System.arraycopy(src, p, b, 0, blk); u.process(b, blk); p += blk }
        u.enabled = false
        // 之后输入全 0，输出 = 纯尾音
        val out = ArrayList<Float>()
        var blocks = 0
        while (u.live && blocks < 10 * sr / blk) { java.util.Arrays.fill(b, 0f); u.process(b, blk); b.forEach { out += it }; blocks++ }
        assertFalse("尾音最长约 3 s 后旁路", u.live)
        assertTrue("最长约 3 s（+ 淡出）", out.size <= ((EchoUnit.TAIL_MAX_S + 0.1f) * sr).toInt())
        // 关掉后仍有输出
        var head = 0f; for (i in 0 until sr / 4) head = maxOf(head, abs(out[i]))
        assertTrue("关闭后马上还有回声尾巴：$head", head > 0.05f)
        // 按一个延迟周期取包络（跳过输入淡出的前 20 ms + 一个周期），应单调不增
        val d = (ConsoleEcho.ms(0.5f) * sr / 1000f).toInt()
        val start = (EchoUnit.FADE_S * sr).toInt() + d
        val env = ArrayList<Float>()
        var s = start
        while (s + d <= out.size) { var m = 0f; for (i in s until s + d) m = maxOf(m, abs(out[i])); env += m; s += d }
        assertTrue(env.size >= 5)
        for (i in 1 until env.size) assertTrue("包络第 $i 段 ${env[i]} > ${env[i - 1]}", env[i] <= env[i - 1] * 1.0001f + 1e-7f)
        // 结束前的尾音已在 -60 dBFS 附近或 3 s 上限；旁路后输出严格为 0
        for (k in 0 until 20) { java.util.Arrays.fill(b, 0f); u.process(b, blk); for (v in b) assertEquals(0f, v, 0f) }
        // 输入非零但关着：原样直通
        val x = noise(3, blk, 0.3f); val y = x.copyOf(); u.process(y, blk)
        for (i in 0 until blk) assertEquals(x[i], y[i], 0f)
    }

    @Test fun tailEndsByThresholdWhenQuiet() {
        val u = EchoUnit(sr, blk)
        u.amt = 0f; u.enabled = true    // 反馈最小 0.1：很快衰减到 -60 dBFS，应早于 3 s 结束
        val b = FloatArray(blk)
        for (k in 0 until 20) { val x = noise(k + 1, blk, 0.5f); System.arraycopy(x, 0, b, 0, blk); u.process(b, blk) }
        u.enabled = false
        var blocks = 0
        while (u.live && blocks < 1000) { java.util.Arrays.fill(b, 0f); u.process(b, blk); blocks++ }
        assertTrue("阈值触发应早于 3 s：${blocks * blk / sr.toFloat()} s", blocks * blk < (1.5f * sr).toInt())
    }

    @Test fun reEnableDuringTailIsSeamless() {
        val u = EchoUnit(sr, blk)
        u.amt = 0.6f; u.enabled = true
        val total = sr * 2
        var maxJump = 0f; var prev = 0f; var ph = 0.0
        val b = FloatArray(blk)
        var t = 0
        while (t < total) {
            if (t == sr / 2) u.enabled = false
            if (t == sr / 2 + sr / 5) { assertTrue("关了 200 ms 尾音还在", u.live); u.enabled = true }
            for (i in 0 until blk) { b[i] = (0.4 * sin(ph)).toFloat(); ph += 2 * PI * 300 / sr }
            u.process(b, blk)
            for (v in b) { if (t > 0) maxJump = maxOf(maxJump, abs(v - prev)); prev = v }
            t += blk
        }
        assertTrue(u.live)
        assertTrue("相邻样本跳变 $maxJump", maxJump < 0.2f)
    }

    /** 模拟 chainAndMix：人声位置 0..2 之间是直通处理，混音后发送 / 耳返；正弦持续输入中途换位置 */
    @Test fun positionSwitchNoBigJump() {
        val r = EchoRack(sr, blk)
        val cm = ConsoleMix(sr)
        cm.set(ConsoleMix.defaults().also { it[ConsoleMix.P_ECHO_ON] = 1f; it[ConsoleMix.P_ECHO_POS] = EchoRack.POS_FX.toFloat() })
        val buf = FloatArray(blk); val sfx = FloatArray(blk); val mon = FloatArray(blk)
        var ph = 0.0
        var prevS = 0f; var prevM = 0f
        val jumpsS = ArrayList<Float>(); val jumpsM = ArrayList<Float>()
        val switchAt = listOf(sr / 2 to EchoRack.POS_KX, sr to EchoRack.POS_BUS, sr * 3 / 2 to EchoRack.POS_JDSP, sr * 2 to EchoRack.POS_FX)
        var t = 0
        var tailsSeen = false
        while (t < sr * 3) {
            switchAt.firstOrNull { it.first == t }?.let { (_, p) -> cm.set(ConsoleMix.defaults().also { it[ConsoleMix.P_ECHO_ON] = 1f; it[ConsoleMix.P_ECHO_POS] = p.toFloat() }) }
            for (i in 0 until blk) { buf[i] = (0.35 * sin(ph)).toFloat(); ph += 2 * PI * 220 / sr }
            cm.accPrepare(null, false, false, blk)
            cm.echoStage(EchoRack.POS_FX, buf, blk)
            cm.echoStage(EchoRack.POS_KX, buf, blk)
            cm.echoStage(EchoRack.POS_JDSP, buf, blk)
            cm.mix(buf, sfx, false, mon, blk)
            if (t == sr / 2 + 4800) tailsSeen = cm.echo.units[EchoRack.POS_FX].live && cm.echo.units[EchoRack.POS_KX].live
            for (i in 0 until blk) {
                if (t + i > 0) { jumpsS += abs(buf[i] - prevS); jumpsM += abs(mon[i] - prevM) }
                prevS = buf[i]; prevM = mon[i]
            }
            t += blk
        }
        assertTrue("换位置后旧位置尾音仍在放、新位置已开", tailsSeen)
        // 稳态（无切换）参考：第一个切换点之前
        val ref = jumpsS.subList(sr / 4, sr / 2 - 1).maxOrNull()!!
        val all = jumpsS.maxOrNull()!!
        assertTrue("发送最大跳变 $all vs 稳态 $ref", all < ref * 2.5f + 0.02f)
        assertTrue("耳返最大跳变 ${jumpsM.maxOrNull()}", jumpsM.maxOrNull()!! < ref * 2.5f + 0.02f)
        assertTrue(r.units.none { it.live })   // 未用的 rack 什么都不做
    }

    @Test fun busMonSwitch() {
        val cm = ConsoleMix(sr)
        cm.set(ConsoleMix.defaults().also { it[ConsoleMix.P_ECHO_ON] = 1f; it[ConsoleMix.P_ECHO_POS] = 3f; it[ConsoleMix.P_ECHO_MON] = 0f })
        val buf = FloatArray(blk); val sfx = FloatArray(blk); val mon = FloatArray(blk)
        for (k in 0 until 60) {
            val x = noise(k + 11, blk, 0.3f); System.arraycopy(x, 0, buf, 0, blk)
            cm.accPrepare(null, false, false, blk)
            cm.mix(buf, sfx, false, mon, blk)
            // 耳返不加：耳返 = 原人声；发送带回声
            for (i in 0 until blk) assertEquals(x[i], mon[i], 0f)
        }
        assertTrue(cm.echo.units[3].live); assertFalse(cm.echo.units[4].live)
        assertFalse(cm.echo.units[EchoRack.POS_JDSP].live)
    }

    @Test fun defaultsUntouched() {
        // 回荡默认关：调音台输出与不带回荡逐样本相同
        val cm = ConsoleMix(sr)
        val buf = FloatArray(blk); val sfx = FloatArray(blk); val mon = FloatArray(blk)
        for (k in 0 until 10) {
            val x = noise(k + 5, blk, 0.4f); System.arraycopy(x, 0, buf, 0, blk)
            cm.accPrepare(null, false, false, blk)
            for (p in 0..2) cm.echoStage(p, buf, blk)
            cm.mix(buf, sfx, false, mon, blk)
            for (i in 0 until blk) { assertEquals(x[i], buf[i], 0f); assertEquals(x[i], mon[i], 0f) }
        }
        assertTrue(cm.echo.units.none { it.live })
    }
}
