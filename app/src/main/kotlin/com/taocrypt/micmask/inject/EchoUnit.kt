package com.taocrypt.micmask.inject

import com.taocrypt.micmask.ConsoleEcho
import kotlin.math.abs

/**
 * test20：调音台「回荡」的独立回声单元（注入线程）。不再借 FxChain 的回声参数，自己一条延迟线：
 *   d = 延迟线读出；out = x + wet · d；延迟线写入 = inGain · x + fb · d。
 * 湿声 / 反馈 / 延迟（120–250 ms）都由「回荡程度」按 [ConsoleEcho] 的曲线映射。
 *
 * 开 / 关不是硬切：
 *  - 关 = 只把送进延迟线的输入（inGain）在 [FADE_S] 内淡到 0，已经在延迟线里的回声继续按反馈输出，
 *    直到连续一个延迟周期读出峰值都低于 [TAIL_LIN]（-60 dBFS）或关掉已满 [TAIL_MAX_S]，再在 [FADE_S] 内把湿声淡出、清空延迟线、真正旁路。
 *  - 尾音没放完时再打开：inGain 重新淡入，尾音与新回声直接叠加（不清线，无缝衔接）。
 *  - 程度变化：湿声 / 反馈块内线性过渡；延迟变化时旧读点 → 新读点块内交叉淡化（同 ConsoleMix 伴奏延迟线），不咔哒。
 * 音频线程不分配、不加锁；参数由调用方（[EchoRack.set]，同一音频线程）每块给。
 */
class EchoUnit(private val sr: Int, maxBlock: Int) {
    companion object {
        /** -60 dBFS */
        const val TAIL_LIN = 0.001f
        const val TAIL_MAX_S = 3f
        const val FADE_S = 0.02f
    }

    private val len = (sr * ConsoleEcho.MS_MAX / 1000f).toInt() + maxBlock + 4
    private val dl = FloatArray(len)
    private var w = 0
    private var curD = 0
    private var curWet = 0f
    private var curFb = 0f
    private var inG = 0f
    private var outG = 1f
    private val fadeStep = 1f / (FADE_S * sr)

    /** 目标：开着（往延迟线送输入） */
    var enabled = false
    /** 回荡程度 0..1 */
    var amt = ConsoleEcho.DEFAULT
    /** 在处理（开着，或关了但尾音没放完）；false = 完全旁路，延迟线全 0 */
    var live = false; private set
    private var ending = false
    private var offS = 0
    private var quietS = 0
    /** 最近一块延迟线读出的峰值（诊断 / 测试） */
    var lastTail = 0f; private set

    fun reset() { java.util.Arrays.fill(dl, 0f); w = 0; live = false; ending = false; inG = 0f; outG = 1f; offS = 0; quietS = 0; lastTail = 0f }

    /** [x] 就地处理 [n] 个样本 */
    fun process(x: FloatArray, n: Int) {
        if (n <= 0) return
        if (!live) {
            if (!enabled) return
            live = true; ending = false; inG = 0f; outG = 1f; offS = 0; quietS = 0
            curD = delayS(); curWet = ConsoleEcho.wet(amt); curFb = ConsoleEcho.fb(amt)
        }
        if (enabled) { offS = 0; quietS = 0; ending = false }
        val tIn = if (enabled) 1f else 0f
        val tOut = if (ending) 0f else 1f
        val d0 = curD; val d1 = delayS()
        val wet0 = curWet; val wet1 = ConsoleEcho.wet(amt)
        val fb0 = curFb; val fb1 = ConsoleEcho.fb(amt)
        var r0 = w - d0; if (r0 < 0) r0 += len
        var r1 = w - d1; if (r1 < 0) r1 += len
        val inv = 1f / n
        var pk = 0f
        var g = inG; var og = outG
        var wi = w
        for (i in 0 until n) {
            val a = (i + 1) * inv
            val d = if (d0 == d1) dl[r0] else dl[r0] * (1f - a) + dl[r1] * a
            if (g < tIn) { g += fadeStep; if (g > tIn) g = tIn } else if (g > tIn) { g -= fadeStep; if (g < tIn) g = tIn }
            if (og < tOut) { og += fadeStep; if (og > tOut) og = tOut } else if (og > tOut) { og -= fadeStep; if (og < tOut) og = tOut }
            val wet = wet0 + (wet1 - wet0) * a
            val fb = fb0 + (fb1 - fb0) * a
            val xi = x[i]
            dl[wi] = g * xi + fb * d
            val y = xi + wet * og * d
            x[i] = ConsoleMix.soft(y)
            val ad = abs(d); if (ad > pk) pk = ad
            wi++; if (wi == len) wi = 0
            r0++; if (r0 == len) r0 = 0
            r1++; if (r1 == len) r1 = 0
        }
        w = wi; inG = g; outG = og
        curD = d1; curWet = wet1; curFb = fb1
        lastTail = pk
        if (!enabled && g == 0f) {
            offS += n
            if (pk < TAIL_LIN) quietS += n else quietS = 0
            // 连续一个延迟周期都安静（避开两次重复之间的空档）或关掉超过 3 s → 淡出湿声后旁路
            if (!ending && (quietS >= curD + n || offS >= (TAIL_MAX_S * sr).toInt())) ending = true
            if (ending && og == 0f) { java.util.Arrays.fill(dl, 0f); live = false; ending = false; outG = 1f; lastTail = 0f }
        }
    }

    private fun delayS(): Int = (ConsoleEcho.ms(amt) * sr / 1000f).toInt().coerceIn(1, len - 2)
}

/**
 * test20：回荡单元的四个可插位置（注入进程 chainAndMix 里）：
 *  [POS_FX] 声卡效果链（FxChain）之后、kX 之前；[POS_KX] kX 之后；[POS_JDSP] JamesDSP 之后（人声最后一层、混音之前，默认）；
 *  [POS_BUS] 混音之后（整个发送总线，含伴奏与音效；耳返总线另由「耳返也加回荡」决定）。
 * 每个位置一个 [EchoUnit]（混音后发送 / 耳返各一个），换位置 = 旧位置的单元关（尾音放完自己旁路）、新位置的单元开（输入淡入），
 * 所以切换时不爆音、旧尾巴自然放完。
 */
class EchoRack(sr: Int, maxBlock: Int) {
    companion object {
        const val POS_FX = 0; const val POS_KX = 1; const val POS_JDSP = 2; const val POS_BUS = 3
        const val POS_DEFAULT = POS_JDSP
        fun pos(raw: Float): Int = if (raw.isNaN()) POS_DEFAULT else Math.round(raw).coerceIn(POS_FX, POS_BUS)
    }
    /** 0..2 = 人声各位置，3 = 混音后发送，4 = 混音后耳返 */
    val units = Array(5) { EchoUnit(sr, maxBlock) }

    fun set(on: Boolean, amt: Float, pos: Int, mon: Boolean) {
        val a = ConsoleEcho.amt(amt)
        for (i in 0 until 5) {
            val u = units[i]
            u.amt = a
            u.enabled = on && when (i) { 4 -> pos == POS_BUS && mon; else -> pos == i }
        }
    }

    /** 人声位置 [pos]（0..2）就地处理 */
    fun stage(pos: Int, buf: FloatArray, n: Int) { if (pos in 0..2) units[pos].process(buf, n) }
    /** 混音后：发送总线与耳返总线 */
    fun bus(send: FloatArray, mon: FloatArray, n: Int) { units[3].process(send, n); units[4].process(mon, n) }
    fun reset() { for (u in units) u.reset() }
}
