package com.taocrypt.micmask.inject

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow

/**
 * test17：调音台「说话闪避」——说话时自动压低伴奏（侧链 ducking），在注入进程 [ConsoleMix.mix] 里按块调用。
 *
 * 侧链 = 本块处理后人声的峰值（已乘人声通道推子 / 静音：人声静音时不闪避）。判据是简单的电平 VAD：
 * 峰值超过 [thresholdDb] 算在说话，并保持 [holdMs]（字与字之间的短停顿不让伴奏忽高忽低）。
 * 目标增益：说话 = [depthDb]（负 dB），否则 0 dB；实际增益按一阶平滑走向目标，压低时用 [attackMs]、恢复时用 [releaseMs]。
 * 每块返回「块末增益」，调用方在块内从上一块的增益线性过渡到它（不咔哒）。
 * 纯 Kotlin、不分配，JVM 单测直接跑（DuckerTest）。
 */
class Ducker(private val sr: Int = 48000) {
    companion object {
        /** 压低量范围（dB）与默认 */
        const val DEPTH_MIN = -30f
        const val DEPTH_MAX = -3f
        const val DEPTH_DEFAULT = -12f
        fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
    }

    var thresholdDb = -38f
    var holdMs = 180
    var attackMs = 20f
    var releaseMs = 400f

    /** 当前（上一块末）增益，线性 0..1 */
    var gain = 1f; private set
    private var holdLeft = 0

    /** 本块是否判为说话（含保持期） */
    var speaking = false; private set

    fun reset() { gain = 1f; holdLeft = 0; speaking = false }

    /**
     * 一块：[peak] = 本块侧链峰值（线性），[n] = 样本数，[on] = 开关，[depthDb] = 压低量（[DEPTH_MIN]..[DEPTH_MAX]）。
     * 返回块末增益。关闭时也平滑回到 1（开关时不跳变）。
     */
    fun step(peak: Float, n: Int, on: Boolean, depthDb: Float): Float {
        val lvl = if (peak <= 1e-9f) -200f else 20f * log10(peak)
        if (on && lvl > thresholdDb) holdLeft = holdMs * sr / 1000
        else if (holdLeft > 0) holdLeft -= n
        speaking = on && holdLeft > 0
        val target = if (speaking) dbToLin(depthDb.coerceIn(DEPTH_MIN, DEPTH_MAX)) else 1f
        val tau = (if (target < gain) attackMs else releaseMs).coerceAtLeast(0.1f) / 1000f
        val k = exp(-n / (tau * sr))
        var g = target + (gain - target) * k
        if (kotlin.math.abs(g - target) < 1e-4f) g = target
        gain = g
        return g
    }
}
