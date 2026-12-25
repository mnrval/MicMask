package com.taocrypt.micmask.inject

/**
 * RNNoise v0.1.1（Xiph，BSD-3-Clause，源码与许可见 app/src/main/cpp/rnnoise/）的 JNI 封装。
 * 48 kHz 单声道，每帧 480 样本（10 ms），算法本身输出比输入晚一帧（10 ms）。
 * 原生库加载失败（极少数机型 / 进程）时 [available] = false，调用方跳过降噪。
 */
class RnNoise {
    companion object {
        const val FRAME = 480
        val available: Boolean by lazy { runCatching { System.loadLibrary("micmask_vocoder"); nCreate().also { if (it != 0L) nDestroy(it) } != 0L }.getOrDefault(false) }
        @JvmStatic private external fun nCreate(): Long
        @JvmStatic private external fun nDestroy(h: Long)
        @JvmStatic private external fun nProcess(h: Long, buf: FloatArray): Float
    }

    private var h = if (available) nCreate() else 0L
    val ok get() = h != 0L

    /** 原地处理一帧 480 个 float（-1..1），返回语音概率 0..1 */
    fun process(frame: FloatArray): Float = if (h != 0L) nProcess(h, frame) else 1f

    fun release() { if (h != 0L) { nDestroy(h); h = 0L } }
}
