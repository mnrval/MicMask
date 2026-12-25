package micmask.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * GTCRN 流式语音增强（16 kHz）。模型：Xiaobin-Rong/gtcrn 的 stream/onnx_models/gtcrn.onnx（MIT，352 KB，
 * SHA-256 f648b02f…ad17）；流式接法参照 sk2andy/android-realtime-voice-isolation（MIT）的思路，代码自写。
 *
 * STFT：512 点 sqrt-Hann（周期），hop 256，每个 hop 一次推理，三个缓存张量（conv / tra / inter）跨 hop 传递。
 * 输出与输入**按样本下标对齐**：第 i 个输出就是第 i 个输入降噪后的值，只是要等到它所在的帧做完重叠相加——
 * 送进 N 个样本后，已定稿的输出是前 floor(N / 256) × 256 − 256 个，所以定稿滞后输入 256 + (N mod 256) 个样本
 * （16–32 ms）。[dry] = 混回原声的比例（与输出同下标的原声，0..1）。
 *
 * 处理中不分配内存（推理用预分配的直接缓冲 + pinned 输出，缓存双缓冲交替）。非线程安全：一条线程一个实例。
 */
class GtcrnStream(private val model: Model) : AutoCloseable {
    /** 一帧推理：[mix] / [enh] 都是 257 个频点按 (re, im) 交错；模型内部保存并推进自己的流式缓存 */
    interface Model : AutoCloseable {
        fun step(mix: FloatArray, enh: FloatArray)
        fun reset()
    }

    companion object {
        const val SR = 16_000
        const val N_FFT = 512
        const val HOP = 256
        const val BINS = N_FFT / 2 + 1
        /** 定稿滞后的下限（样本）：重叠相加要等后一半窗；再加上凑满一个 hop 的等待（0..255） */
        const val OLA_DELAY = N_FFT - HOP
        const val RESOURCE = "/micmask/gtcrn.onnx"

        fun readModel(): ByteArray = checkNotNull(GtcrnStream::class.java.getResourceAsStream(RESOURCE)) { "缺少 $RESOURCE" }
            .use { it.readBytes() }
    }

    @Volatile var dry = 0.25f
    /** 出现非有限值（NaN / Inf）被旁路的帧数 */
    var badFrames = 0L; private set
    /** 已做的帧数 */
    var frames = 0L; private set

    private val win = FloatArray(N_FFT) { sqrt(0.5 - 0.5 * cos(2 * PI * it / N_FFT)).toFloat() }
    private val cosT = DoubleArray(N_FFT / 2) { cos(-2 * PI * it / N_FFT) }
    private val sinT = DoubleArray(N_FFT / 2) { sin(-2 * PI * it / N_FFT) }
    private val rev = IntArray(N_FFT).also { r ->
        val bits = Integer.numberOfTrailingZeros(N_FFT)
        for (i in 0 until N_FFT) r[i] = Integer.reverse(i) ushr (32 - bits)
    }
    private val buf = FloatArray(N_FFT)          // 最近 512 个输入
    private var fill = 0                         // 当前 hop 已收样本数（写在 buf[256 + fill]）
    private val ola = FloatArray(N_FFT)
    private val re = DoubleArray(N_FFT)
    private val im = DoubleArray(N_FFT)
    private val mix = FloatArray(BINS * 2)
    private val enh = FloatArray(BINS * 2)

    fun reset() {
        buf.fill(0f); fill = 0; ola.fill(0f); frames = 0; model.reset()
    }

    /**
     * 送入 x[off until off+len]，把新定稿的输出写到 out[outOff..]，返回写入个数（≤ len + 255，调用方按 len + HOP 预留）。
     * 第一帧的定稿部分对应输入开始之前（全零），丢弃不输出，所以输出流与输入流同下标对齐。
     */
    fun process(x: FloatArray, off: Int, len: Int, out: FloatArray, outOff: Int): Int {
        var i = off; val end = off + len; var o = outOff
        while (i < end) {
            val m = minOf(HOP - fill, end - i)
            System.arraycopy(x, i, buf, HOP + fill, m)
            fill += m; i += m
            if (fill == HOP) {
                fill = 0
                val first = frames == 0L
                frame()
                if (!first) {
                    val d = dry; val w = 1f - d
                    for (k in 0 until HOP) out[o + k] = w * ola[k] + d * buf[k]   // buf 前半 = 与定稿输出同下标的原声
                    o += HOP
                }
                // 移位：OLA 前半已输出；输入窗滑一个 hop
                System.arraycopy(ola, HOP, ola, 0, HOP); java.util.Arrays.fill(ola, HOP, N_FFT, 0f)
                System.arraycopy(buf, HOP, buf, 0, HOP)
            }
        }
        return o - outOff
    }

    private fun frame() {
        for (k in 0 until N_FFT) { re[k] = (buf[k] * win[k]).toDouble(); im[k] = 0.0 }
        fft(false)
        for (b in 0 until BINS) { mix[2 * b] = re[b].toFloat(); mix[2 * b + 1] = im[b].toFloat() }
        model.step(mix, enh)
        frames++
        var finite = true
        for (v in enh) if (!v.isFinite()) { finite = false; break }
        if (!finite) {
            // 模型发散：清缓存，这一帧原样输出（掩码 = 1）
            badFrames++; model.reset(); System.arraycopy(mix, 0, enh, 0, mix.size)
        }
        for (b in 0 until BINS) { re[b] = enh[2 * b].toDouble(); im[b] = enh[2 * b + 1].toDouble() }
        im[0] = 0.0; im[N_FFT / 2] = 0.0
        for (b in 1 until N_FFT / 2) { re[N_FFT - b] = re[b]; im[N_FFT - b] = -im[b] }
        fft(true)
        for (k in 0 until N_FFT) ola[k] += (re[k] / N_FFT).toFloat() * win[k]
    }

    private fun fft(inv: Boolean) {
        val n = N_FFT
        for (i in 0 until n) { val j = rev[i]; if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        var len = 2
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

    override fun close() = model.close()
}

/**
 * GTCRN 的 ORT 会话（CPU，单线程，不走 NNAPI / QNN）。输入输出都是预分配的直接缓冲：mix / enh 各一个，
 * 三个缓存各两份交替（这一帧读 A 写 B，下一帧读 B 写 A），用 pinned 输出让 ORT 直接写进去。
 */
class GtcrnOrt(private val env: OrtEnvironment, model: ByteArray, options: OrtSession.SessionOptions? = null) : GtcrnStream.Model {
    private val ownOpts = options == null
    private val opts = options ?: OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1); setInterOpNumThreads(1)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val session: OrtSession = env.createSession(model, opts)

    private class T(env: OrtEnvironment, shape: LongArray) : AutoCloseable {
        val n = shape.fold(1L) { a, b -> a * b }.toInt()
        val buf: FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val t: OnnxTensor = OnnxTensor.createTensor(env, buf, shape)
        fun zero() { for (i in 0 until n) buf.put(i, 0f) }
        override fun close() = t.close()
    }
    private val sMix = longArrayOf(1, 257, 1, 2)
    private val sConv = longArrayOf(2, 1, 16, 16, 33)
    private val sTra = longArrayOf(2, 3, 1, 1, 16)
    private val sInter = longArrayOf(2, 1, 33, 16)
    private val mixT = T(env, sMix)
    private val enhT = T(env, sMix)
    private val conv = arrayOf(T(env, sConv), T(env, sConv))
    private val tra = arrayOf(T(env, sTra), T(env, sTra))
    private val inter = arrayOf(T(env, sInter), T(env, sInter))
    private val ins = Array(2) { p -> mapOf("mix" to mixT.t, "conv_cache" to conv[p].t, "tra_cache" to tra[p].t, "inter_cache" to inter[p].t) }
    private val outs = Array(2) { p -> val q = 1 - p
        mapOf("enh" to enhT.t, "conv_cache_out" to conv[q].t, "tra_cache_out" to tra[q].t, "inter_cache_out" to inter[q].t) }
    private var cur = 0

    init { reset() }

    override fun step(mix: FloatArray, enh: FloatArray) {
        val mb = mixT.buf; for (i in mix.indices) mb.put(i, mix[i])
        // pinned 输出归调用方所有，Result 关闭时不会释放它们
        session.run(ins[cur], outs[cur]).close()
        cur = 1 - cur
        val eb = enhT.buf; for (i in enh.indices) enh[i] = eb.get(i)
    }

    override fun reset() {
        for (p in 0..1) { conv[p].zero(); tra[p].zero(); inter[p].zero() }
        cur = 0
    }

    override fun close() {
        runCatching { session.close() }
        listOf(mixT, enhT, *conv, *tra, *inter).forEach { runCatching { it.close() } }
        if (ownOpts) runCatching { opts.close() }
    }
}
