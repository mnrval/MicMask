package com.taocrypt.micmask

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 谱门限降噪，参考 TorchGate（MIT，RVC realtime_gui 的输入/输出降噪）的「平稳 + 噪声样本」模式：
 * STFT → 每个频点的噪声 dB 均值 + nStd（2.5，合成谐波+白噪声测试：底噪 -17 dB、人声段 SNR 17.4→12.2）倍标准差作门限 → 高于门限的保留 → 掩码按 prop 衰减
 * → 频率、时间三角核平滑 → 乘回频谱 → iSTFT。
 * 原版不给噪声样本时用「这一段自己」的均值和标准差：人声占这一段四成以上时门限会高过人声，把人声一起压掉
 * （合成谐波测试 SNR 15→3 dB）。这里改成跨调用持续跟踪的噪声谱：低于估计时快跟、高于时慢涨（约 5 s），方差同样跟踪。
 * 有音调的帧（谱平坦度 < 0.2）里高于门限的频点不参与学习，免得持续说话、唱歌被慢慢学成噪声；
 * 但某个频点能量连续约 [STEADY_SEC] 秒稳定（与自身短时均值相差不超过 [STEADY_DB]）时视为稳态音调噪声
 * （电源嗡声、风扇 / 设备啸叫），照样学习并加快上涨，所以这类噪声仍能在几秒内被压下。
 * 与原版的差别：n_fft 用 2048（原版 RVC 实时用 4×480=1920，这里取 2 的幂省去 Bluestein），hop 512；
 * 平滑核可分离，按行列两次一维卷积做。
 * 非线程安全：每条处理线程各用一个实例。
 */
class TorchGate(
    private val sr: Int = 48000,
    private val nFft: Int = 2048,
    private val prop: Float = 0.9f,
    private val nStd: Float = 2.5f,
    freqSmoothHz: Float = 100f,
    timeSmoothMs: Float = 50f,
) {
    private val hop = nFft / 4
    private val nBin = nFft / 2 + 1
    private val win = FloatArray(nFft) { (0.5 - 0.5 * cos(2 * PI * it / nFft)).toFloat() }   // 周期 Hann，同 torch.hann_window
    private val kF = tri((freqSmoothHz / (sr / (nFft / 2f))).toInt())
    private val kT = tri((timeSmoothMs / (hop * 1000f / sr)).toInt())
    private val cosT = DoubleArray(nFft / 2) { cos(-2 * PI * it / nFft) }
    private val sinT = DoubleArray(nFft / 2) { sin(-2 * PI * it / nFft) }
    /** 噪声谱：每个频点的 dB 均值与均方（持续跟踪）；null = 还没有估计 */
    private var nMean: FloatArray? = null
    private val nVar = FloatArray(nBin) { 30f }
    /** 每个频点的短时 dB 均值（约 0.2 s）与连续稳定帧数，用来认出稳态音调噪声 */
    private val steadyRef = FloatArray(nBin)
    private val steadyRun = IntArray(nBin)
    private var steadyInit = false
    private val steadyFrames = (STEADY_SEC * sr / hop).toInt()
    private val rev = IntArray(nFft / 2).also { r ->
        val bits = Integer.numberOfTrailingZeros(nFft)
        for (i in r.indices) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    /** torch: cat(linspace(0,1,n+1), linspace(1,0,n+2))[1:-1]，归一化前的一维三角核（外积再整体归一化 = 两个一维核各自归一化） */
    private fun tri(n: Int): FloatArray {
        if (n < 1) return floatArrayOf(1f)
        val a = FloatArray(n + 1) { it.toFloat() / n } + FloatArray(n + 2) { 1f - it.toFloat() / (n + 1) }
        val k = a.copyOfRange(1, a.size - 1)
        val s = k.sum(); for (i in k.indices) k[i] /= s
        return k
    }

    // The two samples half a transform apart land at adjacent bit-reversed
    // indices. Callers perform the length-2 butterfly while loading this pair.
    private fun fft(re: DoubleArray, im: DoubleArray, inv: Boolean) {
        val n = nFft
        var len = 4
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val wr = cosT[k * step]; val wi = if (inv) -sinT[k * step] else sinT[k * step]
                    val a = i + k; val b = a + half
                    val xr = re[b] * wr - im[b] * wi; val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
    }

    private inner class Workspace(val length: Int) {
        val frames = 1 + length / hop
        val padded = FloatArray(length + nFft)
        val spectrumRe = Array(frames) { FloatArray(nBin) }
        val spectrumIm = Array(frames) { FloatArray(nBin) }
        val mask = Array(frames) { FloatArray(nBin) }
        val noiseLike = BooleanArray(frames)
        val re = DoubleArray(nFft)
        val im = DoubleArray(nFft)
        val row = FloatArray(nBin)
        val output = DoubleArray(padded.size)
        // For a fixed input length every block overlaps the exact same windows.
        val windowSum = DoubleArray(padded.size).also { sum ->
            for (f in 0 until frames) for (i in win.indices) sum[f * hop + i] += (win[i] * win[i]).toDouble()
        }
    }
    private var workspace: Workspace? = null

    fun reset() { nMean = null; nVar.fill(30f); steadyRun.fill(0); steadyInit = false }

    /** 返回降噪后的新数组，长度与 x 相同。learnFrom：从这个样本位置起的帧才更新噪声谱（前面是上次已学过的上下文） */
    fun process(x: FloatArray, learnFrom: Int = 0): FloatArray = process(x, learnFrom, FloatArray(x.size))

    /** All reads of x finish before reconstruction writes output, so the live synth can filter its owned wave in place. */
    fun process(x: FloatArray, learnFrom: Int = 0, output: FloatArray): FloatArray {
        require(output.size == x.size)
        return processRange(x, 0, learnFrom, output, 0)
    }

    /** Update the denoised window in place. The FFT context is bounded by the
     * actual overlap; a skipped block can leave fewer than nFft samples or none. */
    internal fun appendWindow(x: FloatArray, history: FloatArray, advance: Int, fresh: Boolean): FloatArray {
        require(x !== history && x.size == history.size && x.size >= nFft && advance > 0)
        val count = if (fresh) x.size else minOf(advance, x.size)
        val overlap = x.size - count
        val context = minOf(nFft, overlap)
        if (overlap > 0) history.copyInto(history, 0, count, x.size)
        return processRange(x, overlap - context, if (fresh) nFft else context, history, context)
    }

    private fun processRange(x: FloatArray, start: Int, learnFrom: Int, output: FloatArray, skip: Int): FloatArray {
        val n = x.size - start
        if (n < nFft / 2 + 1) {
            if (x !== output) x.copyInto(output, start + skip, start + skip)
            return output
        }
        val pad = nFft / 2
        val work = workspace?.takeIf { it.length == n } ?: Workspace(n).also { workspace = it }
        // center=True，反射填充
        val xp = work.padded
        x.copyInto(xp, pad, start)
        for (i in 0 until pad) {
            xp[i] = x[start + pad - i]
            xp[pad + n + i] = x[x.size - 2 - i]
        }
        val nFr = work.frames
        val sRe = work.spectrumRe; val sIm = work.spectrumIm
        val mask = work.mask   // Each dB row is consumed once, then overwritten with its mask.
        val re = work.re; val im = work.im
        for (f in 0 until nFr) {
            val o = f * hop
            for (i in 0 until pad) {
                val a = (xp[o + i] * win[i]).toDouble()
                val b = (xp[o + i + pad] * win[i + pad]).toDouble()
                val j = rev[i]
                re[j] = a + b
                re[j + 1] = a - b
            }
            im.fill(0.0)
            fft(re, im, false)
            var powerSum = 0.0
            var logPowerSum = 0.0
            for (k in 0 until nBin) {
                sRe[f][k] = re[k].toFloat(); sIm[f][k] = im[k].toFloat()
                val a = sqrt(re[k] * re[k] + im[k] * im[k])
                val d = (20 * log10(a + 1.1920929e-7)).toFloat()
                mask[f][k] = d
                powerSum += a * a
                logPowerSum += mask[f][k] / 10.0
            }
            // Broadband frames can still update the estimate after silence.
            work.noiseLike[f] = powerSum > 1e-16 &&
                10.0.pow(logPowerSum / nBin) / (powerSum / nBin) >= .2
        }
        // 噪声谱：首次用本段每个频点最低的 20% 帧初始化；之后逐帧（只学新帧）低于均值快跟、高于均值慢涨
        val mean = nMean ?: run {
            val sorted = FloatArray(nFr)
            FloatArray(nBin) { k ->
                for (f in 0 until nFr) sorted[f] = mask[f][k]
                sorted.sort()
                sorted[nFr / 5]
            }.also { nMean = it }
        }
        val f0 = ((learnFrom + pad - nFft / 2) / hop).coerceIn(0, nFr)
        if (!steadyInit && f0 < nFr) { mask[minOf(maxOf(f0, pad / hop), nFr - 1)].copyInto(steadyRef); steadyRun.fill(0); steadyInit = true }
        for (f in 0 until nFr) {
            val row = mask[f]
            val interior = f * hop >= pad && f * hop + nFft <= pad + n
            for (k in 0 until nBin) {
                val d = row[k]
                val th = mean[k] + nStd * sqrt(nVar[k])
                row[k] = prop * ((if (d > th) 1f else 0f) - 1f) + 1f
                if (f < f0) continue
                // 稳定性计数：只数新帧（上下文帧已在上次数过）；窗口碰到反射填充的段首尾帧幅度失真，不计数也不清零
                if (interior) {
                    val dev = d - steadyRef[k]
                    steadyRun[k] = if (dev <= STEADY_DB && dev >= -STEADY_DB) steadyRun[k] + 1 else 0
                    steadyRef[k] += 0.05f * dev
                }
                val steady = steadyRun[k] >= steadyFrames
                if (d <= th || work.noiseLike[f] || steady) {
                    val e = d - mean[k]
                    // 帧长约 10.7 ms：下跟约 0.1 s，上涨约 5 s；已确认稳定的音调频点上涨约 0.5 s（稳定期本身就是等待）
                    val a = if (e < 0) 0.1f else if (steady && d > th) 0.02f else 0.002f
                    mean[k] += a * e
                    if (e < 12f) nVar[k] += 0.02f * (e * e - nVar[k]).coerceIn(-50f, 50f)
                }
            }
        }
        // 平滑：先沿频率，再沿时间。原版 conv2d 零填充会把段首尾和高低频边缘的掩码压低；流式按段处理时段首尾正好是块边界，改成边缘复制
        val tmp = work.row; val hf = kF.size / 2
        for (f in 0 until nFr) {
            val row = mask[f]
            tmp.fill(0f)
            for (j in kF.indices) {
                val offset = j - hf
                val first = (-offset).coerceIn(0, nBin)
                val end = (nBin - offset).coerceIn(0, nBin)
                val w = kF[j]
                for (k in 0 until first) tmp[k] += row[0] * w
                for (k in first until end) tmp[k] += row[k + offset] * w
                for (k in end until nBin) tmp[k] += row[nBin - 1] * w
            }
            tmp.copyInto(row)
        }
        // iSTFT：加窗重叠相加，除以窗平方和
        val out = work.output; out.fill(0.0)
        val wsum = work.windowSum
        val ht = kT.size / 2
        // Context spectra still contribute to smoothing. Only skip inverse
        // transforms whose entire overlap-add support precedes the new data.
        val firstFrame = maxOf(0, Math.floorDiv(pad + skip - nFft, hop) + 1)
        for (f in firstFrame until nFr) {
            tmp.fill(0f)
            for (j in kT.indices) {
                val row = mask[(f + j - ht).coerceIn(0, nFr - 1)]
                val w = kT[j]
                for (k in 0 until nBin) tmp[k] += row[k] * w
            }
            // Second member of (k, k + pad) is the conjugate of pad - k.
            // DC and Nyquist are both real. Preserve Float rounding before adding.
            val real = sRe[f]
            val imag = sIm[f]
            val dc = (real[0] * tmp[0]).toDouble()
            val nyquist = (real[pad] * tmp[pad]).toDouble()
            re[0] = dc + nyquist
            re[1] = dc - nyquist
            im[0] = 0.0
            im[1] = 0.0
            for (k in 1 until pad) {
                val other = pad - k
                val a = (real[k] * tmp[k]).toDouble()
                val b = (real[other] * tmp[other]).toDouble()
                val c = (imag[k] * tmp[k]).toDouble()
                val d = (imag[other] * tmp[other]).toDouble()
                val j = rev[k]
                re[j] = a + b
                re[j + 1] = a - b
                im[j] = c - d
                im[j + 1] = c + d
            }
            fft(re, im, true)
            val o = f * hop
            for (i in 0 until nFft) out[o + i] += re[i] / nFft * win[i]
        }
        for (i in skip until n) {
            val j = i + pad
            output[start + i] = if (wsum[j] > 1e-8) (out[j] / wsum[j]).toFloat() else 0f
        }
        return output
    }

    companion object {
        /** 频点能量稳定多久就当作稳态噪声照样学习（秒，可调） */
        const val STEADY_SEC = 5f
        /** 「稳定」：与自身约 0.2 s 短时均值相差不超过这么多 dB */
        const val STEADY_DB = 2f
    }
}
