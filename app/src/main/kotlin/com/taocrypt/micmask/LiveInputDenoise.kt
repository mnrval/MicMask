package com.taocrypt.micmask

import micmask.core.GtcrnStream
import java.util.concurrent.ArrayBlockingQueue

/**
 * AI 变声「输入降噪」的 GTCRN 路径（2.1.4-alpha.15 起默认）。
 *
 * 在采集线程（live-pump，不绑大核、不进 RVC 特征 / 合成线程）上：48 kHz 新样本 → 与 [LiveDecimator] 同一个 Kaiser 核的
 * 流式 3:1 抽取 → [GtcrnStream] 逐 hop（16 ms）降噪并混回原声 → 按 16 kHz 绝对下标存进环形缓冲。
 * 每块提交时按窗口位置取一份（[snapshot]），特征线程把它盖到 LiveDecimator 抽出的 16 kHz 窗口上（[overlay]），
 * 然后照常送 HuBERT / RMVPE。静音门限、响度跟随、共振峰仍读 48 kHz 原声。
 *
 * 延迟：窗口末尾还没定稿的那一段（重叠相加 256 + 凑满 hop 的 0–255 + 抽取核右半 16 个 16 kHz 样本，约 17–33 ms）
 * 不等它，直接保留原声，交界处 [XF16] 个样本线性交叉淡化，所以 RVC 链路不多等、算法额外延迟 = 0。
 *
 * 线程：[append] / [snapshot] / [reset] 只在采集线程调；[overlay] 在特征线程调，用完把快照还回池子（不分配内存）。
 */
internal class LiveInputDenoise(private val newModel: () -> GtcrnStream.Model) : AutoCloseable {
    companion object {
        const val WIN16 = LiveRvc.WIN48 / 3
        /** 降噪段与原声段交界的交叉淡化长度（16 kHz 样本，2 ms） */
        const val XF16 = 32
        private const val RING = 1 shl 15            // > WIN16 + 一块，够快照用
        private const val R48 = 256                  // 48 kHz 小环（抽取核 97 个点）
        private const val HALF = 48
        /** 窗口末尾保留原声的最短长度（ms，16 kHz 下的 256 + 16 个样本）；实际再加 0–16 ms 凑 hop */
        const val RAW_TAIL_MIN_MS = (GtcrnStream.OLA_DELAY + HALF / 3) * 1000 / GtcrnStream.SR
    }

    class Snap { val buf = FloatArray(WIN16); var from = 0; var to = 0 }

    private val kernel = LiveDecimator.kernel()
    private var stream: GtcrnStream? = null
    private val x48 = FloatArray(R48)
    private var n48 = 0L            // 自 reset 起追加的 48 kHz 样本数（与 CaptureWindow 同步）
    private var start48 = -1L       // 本段降噪起点（3 的倍数）；-1 = 没在降噪
    private var next16 = 0L         // 下一个要抽取的 16 kHz 下标
    private var first16 = 0L        // 本段降噪第一个 16 kHz 下标
    private var end16 = 0L          // 已定稿的降噪样本终点（不含）
    private val dec = FloatArray(256)
    private var decN = 0
    private val out = FloatArray(dec.size + GtcrnStream.HOP)
    private val ring = FloatArray(RING)
    private val pool = ArrayBlockingQueue<Snap>(8)

    /** 本段已做的 GTCRN 帧数 / 被旁路的非有限帧数（日志用） */
    val frames get() = stream?.frames ?: 0L
    val badFrames get() = stream?.badFrames ?: 0L
    val active get() = start48 >= 0

    fun reset() { n48 = 0; start48 = -1; decN = 0 }

    /**
     * 与 history.append 同步调用。[on] = 这一刻是否启用 GTCRN；从关到开时从下一个 3 的倍数样本起重新开始（缓存清零），
     * 窗口里在那之前的部分在 [snapshot] 里标为无效，保留原声。
     */
    fun append(pcm: ShortArray, off: Int, n: Int, on: Boolean, dry: Float) {
        if (!on) {
            start48 = -1; decN = 0
            for (i in 0 until n) { x48[(n48 and (R48 - 1).toLong()).toInt()] = pcm[off + i] / 32768f; n48++ }
            return
        }
        val s = stream ?: newModel().let { GtcrnStream(it) }.also { stream = it }
        s.dry = dry
        for (i in 0 until n) {
            val a = n48
            if (start48 < 0) {
                start48 = (a + 2) / 3 * 3
                next16 = start48 / 3; first16 = next16; end16 = first16; decN = 0
                s.reset()
            }
            x48[(a and (R48 - 1).toLong()).toInt()] = pcm[off + i] / 32768f
            n48 = a + 1
            // 输出 j 以 48 kHz 第 3j 个样本为中心，要等到 3j + 48 到齐
            while (3 * next16 + HALF < n48) {
                val c = 3 * next16
                var acc = 0f
                for (t in 0..2 * HALF) {
                    val p = c + t - HALF
                    if (p >= start48) acc += x48[(p and (R48 - 1).toLong()).toInt()] * kernel[t]
                }
                dec[decN++] = acc; next16++
                if (decN == dec.size) flush(s)
            }
        }
        if (decN > 0) flush(s)
    }

    private fun flush(s: GtcrnStream) {
        val m = s.process(dec, 0, decN, out, 0)
        decN = 0
        for (k in 0 until m) ring[((end16 + k) and (RING - 1).toLong()).toInt()] = out[k]
        end16 += m
    }

    /**
     * 当前窗口（最后 WIN48 个 48 kHz 样本）对应的降噪段；没在降噪时返回 null。
     * pumpLoop 总在块边界提交（块长 14400 / 24000、WIN48 都是 3 的倍数），窗口起点与本段抽取的 3:1 相位一致，逐样本对齐；
     * 若相位不一致（只会差 1/3–2/3 个 16 kHz 样本，≤ 42 µs），取最近的样本。
     */
    fun snapshot(): Snap? {
        if (start48 < 0) return null
        val snap = pool.poll() ?: Snap()
        val base = Math.floorDiv(n48 - LiveRvc.WIN48 + 1, 3L)   // 窗口第 i 个 16 kHz 样本 ≈ 绝对下标 base + i
        val lo = maxOf(first16, end16 - RING + 1)
        snap.from = (lo - base).coerceIn(0L, WIN16.toLong()).toInt()
        snap.to = (end16 - base).coerceIn(snap.from.toLong(), WIN16.toLong()).toInt()
        for (i in snap.from until snap.to) snap.buf[i] = ring[((base + i) and (RING - 1).toLong()).toInt()]
        return snap
    }

    /** 特征线程：把降噪段盖到抽取好的 16 kHz 窗口上，交界处交叉淡化，然后把快照还回池子 */
    fun overlay(a16: FloatArray, snap: Snap) {
        try {
            val from = snap.from; val to = minOf(snap.to, a16.size)
            if (to - from <= 2 * XF16) return
            val b = snap.buf
            for (i in from until to) {
                val w = when {
                    from > 0 && i < from + XF16 -> (i - from + 0.5f) / XF16
                    i >= to - XF16 -> (to - i - 0.5f) / XF16
                    else -> 1f
                }
                a16[i] = if (w >= 1f) b[i] else w * b[i] + (1f - w) * a16[i]
            }
        } finally { pool.offer(snap) }
    }

    /** 快照没用上（块被丢弃 / 门限跳过）时还回池子 */
    fun recycle(snap: Snap?) { if (snap != null) pool.offer(snap) }

    override fun close() { runCatching { stream?.close() }; stream = null }
}
