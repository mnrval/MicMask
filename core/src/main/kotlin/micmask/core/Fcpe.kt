package micmask.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * FCPE（torchfcpe 0.0.4 自带 fcpe_c_v001，MIT，© 2023 CN_ChiTu）的 log-mel 前端。
 * 与现有 [Mel]（RMVPE 用）不同的地方（逐项对齐 torchfcpe.mel_extractor.MelModule，keyshift=0）：
 *  - Slaney 梅尔刻度（librosa 默认 htk=False）+ slaney 面积归一化，fmin=0、fmax=8000
 *  - 不居中：左右各反射填充 432 = (1024-160)/2；只有右填充 ≥ 信号长度时改补零
 *  - 幅度 sqrt(re²+im²+1e-9)，log(clamp(1e-5))
 *  - 帧数 1+(N+864-1024)/160，再按 N/160+1 截断或补最后一帧（与 RMVPE 同为 100 帧/秒，1.02 s 窗口 103 帧）
 *  - 输出按 [T][128] 时间在前展平，不补到 32 的倍数
 */
object FcpeMel {
    const val SR = 16000
    const val N_FFT = 1024
    const val HOP = 160
    const val N_MELS = 128
    private const val BINS = N_FFT / 2 + 1
    private const val PAD_LEFT = (N_FFT - HOP) / 2
    private const val CLAMP = 1e-5

    fun frames(n: Int) = n / HOP + 1

    private class Sparse(val start: IntArray, val weights: Array<DoubleArray>)

    private val hann: DoubleArray by lazy { DoubleArray(N_FFT) { 0.5 - 0.5 * cos(2.0 * PI * it / N_FFT) } }

    // librosa.hz_to_mel / mel_to_hz（htk=False，Slaney）
    private const val F_SP = 200.0 / 3
    private const val MIN_LOG_HZ = 1000.0
    private const val MIN_LOG_MEL = MIN_LOG_HZ / F_SP
    private val LOGSTEP = ln(6.4) / 27.0
    private fun hzToMel(f: Double) = if (f >= MIN_LOG_HZ) MIN_LOG_MEL + ln(f / MIN_LOG_HZ) / LOGSTEP else f / F_SP
    private fun melToHz(m: Double) = if (m >= MIN_LOG_MEL) MIN_LOG_HZ * kotlin.math.exp(LOGSTEP * (m - MIN_LOG_MEL)) else F_SP * m

    private val fb: Sparse by lazy {
        val fftFreqs = DoubleArray(BINS) { it * (SR / 2.0) / (BINS - 1) }
        val nb = N_MELS + 2
        val lo = hzToMel(0.0); val hi = hzToMel(8000.0)
        val melF = DoubleArray(nb) { melToHz(lo + (hi - lo) * it / (nb - 1)) }
        val fdiff = DoubleArray(nb - 1) { melF[it + 1] - melF[it] }
        val start = IntArray(N_MELS); val w = Array(N_MELS) { DoubleArray(0) }
        for (m in 0 until N_MELS) {
            var first = -1; var last = -1
            val v = DoubleArray(BINS) { k ->
                val l = -(melF[m] - fftFreqs[k]) / fdiff[m]
                val u = (melF[m + 2] - fftFreqs[k]) / fdiff[m + 1]
                max(0.0, min(l, u))
            }
            for (k in 0 until BINS) if (v[k] > 0.0) { if (first < 0) first = k; last = k }
            if (first < 0) continue
            val en = 2.0 / (melF[m + 2] - melF[m])
            start[m] = first
            w[m] = DoubleArray(last - first + 1) { v[first + it] * en }
        }
        Sparse(start, w)
    }

    /** torch F.pad(mode="reflect")：边界样本不重复 */
    private fun reflect(i: Int, n: Int): Int {
        var k = i
        while (k < 0 || k >= n) { if (k < 0) k = -k; if (k >= n) k = 2 * (n - 1) - k }
        return k
    }

    /** 16 kHz 单声道 → log-mel，按 [T][128] 展平（T = [frames]） */
    fun logMel(x: FloatArray): FloatArray = calculate(x, null, IntRange.EMPTY, 0)

    /** Owned by one feature worker. The returned spectrum must be treated as read-only. */
    class Sliding {
        private var input = FloatArray(0)
        private var spectrum: FloatArray? = null
        private var scratch: Scratch? = null

        fun reset() { spectrum = null; input = FloatArray(0) }

        /** The caller must finish reading before borrowing again on the same worker. */
        fun borrowLogMel(x: FloatArray, advance: Int): FloatArray {
            val size = frames(x.size) * N_MELS
            val work = scratch?.takeIf { it.out.size == size } ?: Scratch(size).also { scratch = it }
            return update(x, advance, work)
        }

        private fun update(x: FloatArray, advance: Int, work: Scratch): FloatArray {
            // FCPE is asymmetric: each FFT reads [center - 432, center + 591].
            // Verify the decimated PCM itself, including after gating or denoise changes.
            val shared = matchingInteriorFrames(input, x, advance, HOP, PAD_LEFT, N_FFT - PAD_LEFT - 1)
            val next = calculate(x, spectrum, shared, advance / HOP, work)
            if (input.size != x.size) input = FloatArray(x.size)
            x.copyInto(input)
            spectrum = next
            return next
        }
    }

    private class Scratch(size: Int) {
        val out = FloatArray(size)
        val re = DoubleArray(N_FFT)
        val im = DoubleArray(N_FFT)
    }

    private fun calculate(x: FloatArray, previous: FloatArray?, shared: IntRange, shift: Int,
                          work: Scratch? = null): FloatArray {
        val n = x.size
        require(n > 1) { "音频太短" }
        val pl = PAD_LEFT
        val pr = max((N_FFT - HOP + 1) / 2, N_FFT - n - pl)
        val refl = pr < n
        val len = n + pl + pr
        val nf = 1 + (len - N_FFT) / HOP
        val t = frames(n)
        val out = work?.out ?: FloatArray(t * N_MELS)
        if (previous != null && !shared.isEmpty()) {
            previous.copyInto(out, shared.first * N_MELS, (shared.first + shift) * N_MELS,
                (shared.last + shift + 1) * N_MELS)
        }
        val re = work?.re ?: DoubleArray(N_FFT)
        val im = work?.im ?: DoubleArray(N_FFT)
        val window = hann
        val f = fb
        for (fr in 0 until min(nf, t)) {
            if (fr in shared) continue
            val base = fr * HOP - pl
            for (i in 0 until N_FFT) {
                val j = base + i
                val s = if (j in 0 until n) x[j].toDouble() else if (refl) x[reflect(j, n)].toDouble() else 0.0
                re[i] = s * window[i]; im[i] = 0.0
            }
            Fft.fft(re, im)
            // Adjacent filters share bins. Cache each magnitude in the consumed FFT row.
            if (work != null) for (b in 0 until BINS)
                re[b] = sqrt(re[b] * re[b] + im[b] * im[b] + 1e-9)
            val o = fr * N_MELS
            for (m in 0 until N_MELS) {
                val row = f.weights[m]
                if (row.isEmpty()) { out[o + m] = ln(CLAMP).toFloat(); continue }
                val s0 = f.start[m]
                var acc = 0.0
                if (work != null) {
                    for (k in row.indices) acc += row[k] * re[s0 + k]
                } else {
                    for (k in row.indices) { val b = s0 + k; acc += row[k] * sqrt(re[b] * re[b] + im[b] * im[b] + 1e-9) }
                }
                out[o + m] = ln(max(acc, CLAMP)).toFloat()
            }
        }
        // 帧数不足：补最后一帧
        for (fr in nf until t) System.arraycopy(out, (nf - 1) * N_MELS, out, fr * N_MELS, N_MELS)
        return out
    }
}

/** FCPE salience [T][360] → f0（Hz，0 = 清音）；local_argmax 解码，与 RVC 实时 / torchfcpe infer(decoder_mode="local_argmax", threshold=0.006) 一致 */
object Fcpe {
    const val N_CLASS = 360
    /** RVC WebUI / Applio 实时的取值。阈值很宽松，气声也可能判浊；真机试听后再决定要不要调高 */
    const val THRESH = 0.006f

    /** cent 表：linspace(1200·log2(32.70/10), 1200·log2(1975.5/10), 360) */
    private val cents: DoubleArray by lazy {
        val a = 1200.0 * ln(32.70 / 10) / ln(2.0); val b = 1200.0 * ln(1975.5 / 10) / ln(2.0)
        DoubleArray(N_CLASS) { a + (b - a) * it / (N_CLASS - 1) }
    }

    /** [sal] 按 [T][360] 展平；argmax ±4 格（越界钳到 0 / 359，不补零）加权平均音分；max ≤ [thr] 判清音 */
    fun decode(sal: FloatArray, t: Int, thr: Float = THRESH): FloatArray {
        val c = cents
        val f0 = FloatArray(t)
        for (f in 0 until t) {
            val o = f * N_CLASS
            var best = 0; var bv = sal[o]
            for (i in 1 until N_CLASS) if (sal[o + i] > bv) { bv = sal[o + i]; best = i }
            if (bv <= thr) { f0[f] = 0f; continue }
            var ps = 0.0; var ws = 0.0
            for (d in -4..4) {
                val i = (best + d).coerceIn(0, N_CLASS - 1)
                val s = sal[o + i].toDouble()
                ps += s * c[i]; ws += s
            }
            if (ws == 0.0 || ps.isNaN()) { f0[f] = 0f; continue }
            f0[f] = (10.0 * 2.0.pow(ps / ws / 1200.0)).toFloat()
        }
        return f0
    }
}
