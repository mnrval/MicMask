package com.taocrypt.micmask

import kotlin.math.log10

internal fun vocoderSamples(frames: Int, perFrame: Int): Int {
    require(frames > 0 && perFrame > 0)
    return Math.multiplyExact(frames, perFrame)
}

/**
 * 校验声码器整段波形（只用于初始化校验，实时逐块路径不走这里）：
 * 长度不短于 [expected]，多出的余量不超过 [slack]（一帧的样本数）就截掉；全部是有限值。
 * 偏短（截断会被补零掩盖）或多太多（帧数 / 每帧样本对不上）时抛 IllegalArgumentException，消息写明原因。
 */
internal fun fitVocoderWave(wave: FloatArray, expected: Int, slack: Int, what: String = "波形"): FloatArray {
    require(expected > 0 && slack >= 0)
    require(wave.size >= expected) { "${what}长度 ${wave.size} 比期望 $expected 短 ${expected - wave.size} 个样本" }
    require(wave.size - expected <= slack) {
        "${what}长度 ${wave.size} 比期望 $expected 多 ${wave.size - expected} 个样本，超过一帧（$slack）"
    }
    for (i in wave.indices) require(wave[i].isFinite()) { "${what}第 $i 个样本不是有限值（${wave[i]}）" }
    return if (wave.size == expected) wave else wave.copyOf(expected)
}

/** Full-wave energy for initialization checks, before applying the backend's SNR threshold. */
internal class VocoderWaveEnergy {
    private var signal = 0.0
    private var error = 0.0
    /** 截掉过余量的次数与最大余量（样本），调用方写进日志 */
    var trimmed = 0; private set
    var maxExcess = 0; private set

    fun add(reference: FloatArray, candidate: FloatArray, expected: Int, slack: Int): Double {
        val r = fitVocoderWave(reference, expected, slack, "参考波形")
        val c = fitVocoderWave(candidate, expected, slack, "待测波形")
        for (excess in intArrayOf(reference.size - expected, candidate.size - expected)) if (excess > 0) {
            trimmed++; maxExcess = maxOf(maxExcess, excess)
        }
        var referenceEnergy = 0.0
        var errorEnergy = 0.0
        for (i in 0 until expected) {
            referenceEnergy += r[i].toDouble() * r[i]
            val delta = (r[i] - c[i]).toDouble()
            errorEnergy += delta * delta
        }
        val sampleSnr = ratio(referenceEnergy, errorEnergy)
        signal += referenceEnergy
        error += errorEnergy
        return sampleSnr
    }

    fun snr(): Double = ratio(signal, error)

    /** 有截掉余量时的一句说明；没有返回 "" */
    fun trimNote(): String = if (trimmed == 0) "" else "$trimmed 段波形带余量，最多 $maxExcess 个样本，已截掉"

    private fun ratio(signal: Double, error: Double): Double {
        require(signal.isFinite() && signal > 0.0) { "参考波形能量无效（$signal）" }
        require(error.isFinite()) { "误差能量无效（$error）" }
        return 10 * log10(signal / maxOf(error, 1e-30))
    }
}
