package com.taocrypt.micmask

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 高频补全（BWE）的纯 DSP 部分，不依赖 Android / ORT，JVM 单测直接测（BweDspTest）。
 *
 * LavaSR v2 前后处理，照上游 vocos-matcha + LavaSR enhancer_v2/config.yaml：
 *  - 梅尔：torchaudio MelSpectrogram(sample_rate=44100（上游如此，作用在 48 kHz 波形上）, n_fft=2048, hop=512, win=2048 周期 hann,
 *    80 mel, fmin 0, fmax 8000, slaney 刻度 + slaney 归一, power=1, center=False)，两边各反射填充 768，ln(max(x, 1e-5))。
 *    输出布局与模型输入 [1,80,T] 一致：mel[c*T + t]，T = 输入长度 / 512（输入长度须为 512 的倍数）。
 *  - 模型输出 real / imag（导出时已把 exp、上限 1e3、cos / sin 放进图里，见 sr-models/UPLOAD.md），宿主直接当复数谱。
 *  - ISTFT：vocos「same」填充：逐帧 irfft(2048)、乘 hann、重叠相加、两端各裁 768，除以窗平方包络；输出长度 T*512。
 */
object BweDsp {
    const val SR = 48000
    const val N_FFT = 2048
    const val HOP = 512
    const val N_MELS = 80
    const val N_BINS = N_FFT / 2 + 1
    /** (win - hop) / 2：梅尔两边反射填充量，也是 ISTFT 两端裁掉的量 */
    const val PAD = (N_FFT - HOP) / 2
    /** 梅尔滤波器按这个采样率构造（上游 config.yaml 写的 44100），作用在 48 kHz 上 */
    const val MEL_FB_SR = 44100
    const val F_MIN = 0.0
    const val F_MAX = 8000.0
    const val LOG_FLOOR = 1e-5f

    /** 周期 hann（torch.hann_window 默认 periodic=True） */
    val WINDOW: FloatArray = FloatArray(N_FFT) { (0.5 - 0.5 * cos(2 * PI * it / N_FFT)).toFloat() }

    private val fft = Fft(N_FFT)

    // ---------------------------------------------------------------- 梅尔滤波器（torchaudio.functional.melscale_fbanks，slaney）
    private fun hzToMel(f: Double): Double {
        val fSp = 200.0 / 3; val minLogHz = 1000.0; val minLogMel = minLogHz / fSp; val logStep = ln(6.4) / 27.0
        return if (f >= minLogHz) minLogMel + ln(f / minLogHz) / logStep else f / fSp
    }
    private fun melToHz(m: Double): Double {
        val fSp = 200.0 / 3; val minLogHz = 1000.0; val minLogMel = minLogHz / fSp; val logStep = ln(6.4) / 27.0
        return if (m >= minLogMel) minLogHz * exp(logStep * (m - minLogMel)) else fSp * m
    }

    /** 每个 mel 的非零区间 [lo, hi) 与权重（稀疏存，算得快） */
    class MelBand(val lo: Int, val w: FloatArray)

    val MEL_FB: Array<MelBand> = run {
        // all_freqs = linspace(0, sample_rate // 2, n_freqs)
        val nyq = (MEL_FB_SR / 2).toDouble()
        val freqs = DoubleArray(N_BINS) { nyq * it / (N_BINS - 1) }
        val mMin = hzToMel(F_MIN); val mMax = hzToMel(F_MAX)
        val fPts = DoubleArray(N_MELS + 2) { melToHz(mMin + (mMax - mMin) * it / (N_MELS + 1)) }
        Array(N_MELS) { m ->
            val row = DoubleArray(N_BINS) { b ->
                val down = (freqs[b] - fPts[m]) / (fPts[m + 1] - fPts[m])
                val up = (fPts[m + 2] - freqs[b]) / (fPts[m + 2] - fPts[m + 1])
                max(0.0, min(down, up)) * (2.0 / (fPts[m + 2] - fPts[m]))   // slaney 归一（面积相等）
            }
            var lo = row.indexOfFirst { it > 0 }; var hi = row.indexOfLast { it > 0 } + 1
            if (lo < 0) { lo = 0; hi = 0 }
            MelBand(lo, FloatArray(hi - lo) { row[lo + it].toFloat() })
        }
    }

    /** 反射填充（torch reflect：不重复边界样本） */
    fun reflectPad(x: FloatArray, p: Int): FloatArray {
        require(x.size > p) { "反射填充要求长度 > $p，实际 ${x.size}" }
        val out = FloatArray(x.size + 2 * p)
        System.arraycopy(x, 0, out, p, x.size)
        for (i in 0 until p) { out[p - 1 - i] = x[i + 1]; out[p + x.size + i] = x[x.size - 2 - i] }
        return out
    }

    /** 帧数（center=False、两边各填 768）：(L + 1536 - 2048) / 512 + 1 = L / 512 */
    fun frames(len: Int) = (len + 2 * PAD - N_FFT) / HOP + 1

    /**
     * 「same」STFT：反射填充 768 后按 hop 512 分帧、乘 hann、rfft。返回 re / im，布局 [bin*T + t]（同模型输出 [1,1025,T]）。
     * 梅尔与 STFT→ISTFT 往返单测共用。
     */
    fun stft(x48: FloatArray): Triple<FloatArray, FloatArray, Int> {
        val xp = reflectPad(x48, PAD)
        val t = frames(x48.size)
        val re = FloatArray(N_BINS * t); val im = FloatArray(N_BINS * t)
        val br = DoubleArray(N_FFT); val bi = DoubleArray(N_FFT)
        for (f in 0 until t) {
            val o = f * HOP
            for (i in 0 until N_FFT) { br[i] = (xp[o + i] * WINDOW[i]).toDouble(); bi[i] = 0.0 }
            fft.transform(br, bi, false)
            for (b in 0 until N_BINS) { re[b * t + f] = br[b].toFloat(); im[b * t + f] = bi[b].toFloat() }
        }
        return Triple(re, im, t)
    }

    /** 对数梅尔 [80*T]（布局 c*T + t），T = x48.size / 512 */
    fun mel(x48: FloatArray): FloatArray {
        val xp = reflectPad(x48, PAD)
        val t = frames(x48.size)
        val out = FloatArray(N_MELS * t)
        val br = DoubleArray(N_FFT); val bi = DoubleArray(N_FFT); val mag = FloatArray(N_BINS)
        for (f in 0 until t) {
            val o = f * HOP
            for (i in 0 until N_FFT) { br[i] = (xp[o + i] * WINDOW[i]).toDouble(); bi[i] = 0.0 }
            fft.transform(br, bi, false)
            for (b in 0 until N_BINS) mag[b] = sqrt(br[b] * br[b] + bi[b] * bi[b]).toFloat()
            for (m in 0 until N_MELS) {
                val band = MEL_FB[m]; var acc = 0f
                for (k in band.w.indices) acc += band.w[k] * mag[band.lo + k]
                out[m * t + f] = ln(max(acc, LOG_FLOOR))
            }
        }
        return out
    }

    /** vocos ISTFT（same 填充）。[re]/[im] 布局 [bin*T + t]；返回 T*512 个样本 */
    fun istft(re: FloatArray, im: FloatArray, t: Int): FloatArray {
        require(re.size == N_BINS * t && im.size == N_BINS * t) { "谱尺寸应为 1025×$t" }
        val full = (t - 1) * HOP + N_FFT
        val y = DoubleArray(full); val env = DoubleArray(full)
        val br = DoubleArray(N_FFT); val bi = DoubleArray(N_FFT)
        for (f in 0 until t) {
            // 埃尔米特补全后逆变换（torch.fft.irfft：DC 与 Nyquist 的虚部忽略）
            for (b in 0 until N_BINS) { br[b] = re[b * t + f].toDouble(); bi[b] = im[b * t + f].toDouble() }
            bi[0] = 0.0; bi[N_BINS - 1] = 0.0
            for (b in 1 until N_FFT / 2) { br[N_FFT - b] = br[b]; bi[N_FFT - b] = -bi[b] }
            fft.transform(br, bi, true)
            val o = f * HOP
            for (i in 0 until N_FFT) { val w = WINDOW[i].toDouble(); y[o + i] += br[i] / N_FFT * w; env[o + i] += w * w }
        }
        val n = full - 2 * PAD
        return FloatArray(n) { i -> val e = env[PAD + i]; if (e > 1e-11) (y[PAD + i] / e).toFloat() else 0f }
    }
}

/** 基 2 复数 FFT（原地，double）。[inverse] 不做 1/n 归一 */
class Fft(val n: Int) {
    private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { sin(2 * PI * it / n) }
    private val rev = IntArray(n)
    init {
        require(n > 1 && n and (n - 1) == 0) { "FFT 长度须为 2 的幂" }
        var bits = 0; while ((1 shl bits) < n) bits++
        for (i in 0 until n) { var r = 0; var v = i; repeat(bits) { r = (r shl 1) or (v and 1); v = v shr 1 }; rev[i] = r }
    }
    fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        for (i in 0 until n) { val j = rev[i]; if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        val sgn = if (inverse) 1.0 else -1.0
        var size = 2
        while (size <= n) {
            val half = size / 2; val step = n / size
            var s = 0
            while (s < n) {
                var k = 0
                for (j in s until s + half) {
                    val wr = cosT[k]; val wi = sgn * sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                s += size
            }
            size *= 2
        }
    }
}

/**
 * 4 阶 Linkwitz-Riley 分频（两个 Q=1/√2 的二阶 Butterworth 级联，RBJ 双线性），流式、跨调用保留状态。
 * 低通与高通同相，两路相加是全通（幅度平坦），所以低频取原输出、高频取补全输出时不用另做相位补偿。
 */
class LinkwitzRiley4(fs: Int = BweDsp.SR, fc: Double = 8000.0) {
    private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        var z1 = 0.0; var z2 = 0.0
        fun step(x: Double): Double { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
        fun reset() { z1 = 0.0; z2 = 0.0 }
    }
    private fun bq(lp: Boolean, fs: Int, fc: Double): Biquad {
        val w = 2 * PI * fc / fs; val cw = cos(w); val al = sin(w) / (2 * (1 / sqrt(2.0)))
        val a0 = 1 + al
        return if (lp) Biquad((1 - cw) / 2 / a0, (1 - cw) / a0, (1 - cw) / 2 / a0, -2 * cw / a0, (1 - al) / a0)
        else Biquad((1 + cw) / 2 / a0, -(1 + cw) / a0, (1 + cw) / 2 / a0, -2 * cw / a0, (1 - al) / a0)
    }
    private val lp = arrayOf(bq(true, fs, fc), bq(true, fs, fc))
    private val hp = arrayOf(bq(false, fs, fc), bq(false, fs, fc))

    fun low(x: Float): Float = lp[1].step(lp[0].step(x.toDouble())).toFloat()
    fun high(x: Float): Float = hp[1].step(hp[0].step(x.toDouble())).toFloat()
    /** 低频取 [low]、高频取 [high]，逐样本相加（两路须已对齐） */
    fun merge(low: FloatArray, high: FloatArray): FloatArray {
        require(low.size == high.size)
        return FloatArray(low.size) { low(low[it]) + high(high[it]) }
    }
    fun reset() { lp.forEach { it.reset() }; hp.forEach { it.reset() } }
}

/**
 * 分块拼接：每块交来 len + xfade 个样本（覆盖 [a, a+len+xfade)，len 每块可以不同），前 xfade 个与上一块留下的尾巴
 * 线性交叉淡化（两块内容高度相关，线性增益和为 1 不鼓包），输出 len 个；尾巴留给下一块。上一块缺失时直接用本块。
 */
class OverlapJoin(val xfade: Int) {
    private var tail: FloatArray? = null
    fun add(seg: FloatArray): FloatArray {
        require(seg.size > xfade) { "块长应大于淡化长度 $xfade，实际 ${seg.size}" }
        val n = seg.size - xfade
        val out = seg.copyOf(n)
        tail?.let { t -> for (i in 0 until minOf(xfade, n)) { val w = (i + 0.5f) / xfade; out[i] = t[i] * (1 - w) + seg[i] * w } }
        tail = seg.copyOfRange(n, seg.size)
        return out
    }
    /**
     * 本块缺失（没算完 / 出错）：交出上一块留下的尾巴（覆盖本块开头 xfade 个样本），调用方拿它把高频在 xfade 内淡出，
     * 不在块边界硬切。没有尾巴返回 null。之后不再有尾巴（下一块不做交叉淡化，由增益渐变接上）。
     */
    fun miss(): FloatArray? { val t = tail; tail = null; return t }
    /** 下一块与上一块不连续时调用，不做交叉淡化 */
    fun drop() { tail = null }
}

/**
 * 降级状态机：级别按 [levels] 顺序（如 LavaSR → NovaSR → 普通重采样），连续 [n] 块耗时超过块长（或出错）降一级，
 * 降到最后一级不再变；只降不升（一次会话内不来回跳）。返回降级后的新级别，没降返回 null。
 */
class BweGuard<T>(private val levels: List<T>, private val n: Int = 3) {
    init { require(levels.isNotEmpty() && n >= 1) }
    private var idx = 0
    private var slow = 0
    val level: T get() = levels[idx]
    val last: Boolean get() = idx == levels.size - 1
    /** 一块用了 [ms]，预算 [budgetMs]（块长） */
    fun onBlock(ms: Double, budgetMs: Double): T? {
        if (last) return null
        slow = if (ms > budgetMs) slow + 1 else 0
        return if (slow >= n) down() else null
    }
    /** 出错立即降级 */
    fun onError(): T? = if (last) null else down()
    private fun down(): T { idx++; slow = 0; return levels[idx] }
    fun reset() { idx = 0; slow = 0 }
}

/**
 * 离线整段的固定分块几何（48 kHz 样本）。块 [s, s+block) 的模型窗口是 [s-ctx, s+block+xfade+ctx)，
 * 结果取 [ctx, ctx+block+xfade) 交给 [OverlapJoin]。block、xfade、ctx 都是 1536（= 512 的帧长 × 3 倍采样率）的倍数，
 * 这样 48 kHz 窗口与 16 kHz（NovaSR 输入）窗口、梅尔帧都对得齐。实时用 [BweGeo]（跟着来块动态分块）。
 */
class BweBlocks(val block: Int, val ctx: Int, val xfade: Int) {
    init { require(block % 1536 == 0 && ctx % 1536 == 0 && xfade % 1536 == 0 && block >= xfade) { "块长 / 上下文 / 淡化须为 1536 的倍数" } }
    val window get() = block + xfade + 2 * ctx
    fun winStart(k: Long) = k * block - ctx
    /** 窗口结果里要的那段 */
    fun keep(win: FloatArray) = win.copyOfRange(ctx, ctx + block + xfade)

    /** 离线整段：x 之外按 0；[model] 输入 48 kHz 窗口返回同长 48 kHz（只用其高频）。返回长度 = x.size */
    fun runAll(x: FloatArray, model: (start: Long, win: FloatArray) -> FloatArray, progress: (Float) -> Unit = {}): FloatArray {
        val out = FloatArray(x.size)
        val join = OverlapJoin(xfade)
        val nb = ((x.size + block - 1) / block).toLong()
        for (k in 0 until nb) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val s0 = winStart(k)
            val win = FloatArray(window) { i -> val j = s0 + i; if (j in 0 until x.size) x[j.toInt()] else 0f }
            val seg = join.add(keep(model(s0, win)))
            val o = (k * block).toInt()
            System.arraycopy(seg, 0, out, o, minOf(block, out.size - o))
            progress((k + 1).toFloat() / nb)
        }
        return out
    }
}

/**
 * 实时分块几何（48 kHz 样本，一个级别一份）。实时不用固定块长：每次 [BweStream.process] 来一批（MeanVC2 每 120 ms 一批），
 * 就把「已到齐、扣掉右侧 [right] 后、按 [grid] 取整」的部分作为一块 [a, b)，模型窗口 [a-ctxL, b+xf+ctxR)，
 * 结果取 [ctxL, ctxL+(b-a)+xf) 交给 [OverlapJoin]。块长不进延迟，延迟只有 [lag] = 右侧延伸 + 取整（再加墙钟上等这块算完的时间）。
 *  - LavaSR：grid 512（梅尔帧移）。所有窗口必须落在同一帧网格上：沙箱实测窗口错开非 512 整数倍时，与整段结果的高频几乎不相关
 *    （fp16 LSD 3.4 dB、SNR −3 dB），所以 ctxL 与 xf+ctxR 都要 512 的倍数。
 *  - NovaSR：grid 3（16 kHz 对齐），波形卷积、感受野很小，不需要帧网格。
 */
class BweGeo(val grid: Int, val ctxL: Int, val ctxR: Int, val xf: Int) {
    init {
        require(grid >= 1 && ctxL >= 0 && ctxR >= 0 && xf > 0) { "参数须为非负、淡化 > 0" }
        require(ctxL % grid == 0 && (xf + ctxR) % grid == 0) { "左上下文与 淡化+右上下文 须为 $grid 的倍数" }
    }
    /** 块右边还要等的输入：淡化 + 右上下文 */
    val right get() = xf + ctxR
    /** 输出比输入晚的样本数：右侧延伸 + 网格取整最多差的 grid-1 */
    val lag get() = right + grid - 1
    /** 输入到 [end] 时，块可以切到哪（grid 的倍数） */
    fun cut(end: Long) = Math.floorDiv(end - right, grid.toLong()) * grid
    /** 窗口里要的那段 */
    fun keep(win: FloatArray, len: Int) = win.copyOfRange(ctxL, ctxL + len + xf)
    val ms get() = "左 ${ctxL * 1000 / BweDsp.SR}ms / 右 ${ctxR * 1000 / BweDsp.SR}ms / 淡化 ${xf * 1000 / BweDsp.SR}ms"
}
