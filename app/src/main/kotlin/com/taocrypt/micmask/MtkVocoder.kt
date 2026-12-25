package com.taocrypt.micmask

import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.flatbuffers.FlatBufferBuilder
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 天玑 NPU（MediaTek NeuroPilot，经 LiteRT CompiledModel + litert-npu-runtime-mediatek）声码器。2.1.4-alpha.7 起，测试中。
 *
 * 与骁龙 NPU 声码器（QnnVocoder）同一思路：用拆分产物里的 MMVOC16 权重在手机上直接写出 dec 图，NPU 以 fp16 执行，
 * 48k 重采样尾巴留在 CPU（perftest 实测带尾巴的图在天玑 NPU 上算错，2.6 dB）。区别：
 *  - 图直接写成 .tflite（手写 FlatBuffer），布局 NWC：z [1,1,T,C]，h<i> [1,1,L_i,s_i]（就是 har 原序，不用在 CPU 做多相重排），
 *    输出 y [1,1,T·upp,1]；只有 CONV_2D / TRANSPOSE_CONV / LEAKY_RELU / ADD / MUL / TANH，没有 TRANSPOSE、RESHAPE、SLICE。
 *    沙箱原型（onnx2tf 的同一模型 395 个算子 → 本写法 204 个）与 ORT CPU 对比 115.8 dB（丁真 40k）/ 110.6 dB（默认音色 48k）。
 *  - 不用下载组件：LiteRT 与联发科 dispatch / 编译插件随 App（Google Maven，Apache-2.0）；NeuronAdapter 用手机系统自带的。
 *  - 首次为某音色 + 块长在设备上编译（perftest 实测约 4 秒），编译缓存放 <拆分目录>/<stem>.mtk<T>_<版本>.cache/，之后约 0.1 秒加载。
 *  - 首次与 fp32 原生声码器比对（固定样本 + 滞回，阈值同 QnnVocoder），不通过就记结论不再试。
 * 只在「声码器」设为 NPU 时使用（自动模式不试，测试阶段不改天玑默认行为）。
 */
object MtkVocoder {
    /** 进缓存文件名：图写法或 LiteRT 版本变了就重建 */
    const val VERSION = "g1-lrt242"
    private const val RULE = 1

    private val verdicts = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /**
     * mtknpu8：天玑 NPU 进程内「读写闸」。推理（声码器 / HuBERT / 音高）拿读锁，可并行；从缓存加载新模型拿写锁，
     * 期间不开始新的推理。MT6991 实测（12-12 23:34）：热切换时新音色在后台加载 NPU 声码器，与旧音色正在跑的 NPU 推理撞在一起，
     * 旧音色那一块卡了 3002 ms、新模型准备也拖到 3443 ms（同一机器不撞时约 0.6 s），旧音色断流 + 积压 2.3 s。
     * 首次编译（缓存为空）不拿写锁：编译要 4–16 s，拿锁会让旧音色整段停住；写锁最多等 [GATE_WAIT_MS]，等不到就不等。
     */
    @PublishedApi internal val gate = java.util.concurrent.locks.ReentrantReadWriteLock(true)
    private const val GATE_WAIT_MS = 1500L
    internal inline fun <T> infer(block: () -> T): T { val l = gate.readLock(); l.lock(); try { return block() } finally { l.unlock() } }
    /** 从缓存加载时拿写锁；返回是否拿到（拿到要 [unloadGate]） */
    internal fun loadGate(fresh: Boolean, what: String): Boolean {
        if (fresh) return false
        val ok = runCatching { gate.writeLock().tryLock(GATE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!ok) L.w("$what：等 NPU 推理空档超过 ${GATE_WAIT_MS}ms，不等了直接加载")
        return ok
    }
    internal fun unloadGate(held: Boolean) { if (held && gate.isWriteLockedByCurrentThread) gate.writeLock().unlock() }
    private val rejectSnr = ThreadLocal<Double?>()
    fun lastRejectSnr(): Double? = rejectSnr.get()
    /** 延迟高反馈 12-21：上次 [open] 为什么没给出 NPU 声码器（null = 成功或本机不支持）：
     *  trial 试跑失败 / build 建模型失败 / env 环境失败 / buffer 缓冲失败 / write 写图失败 / lib 找不到库 /
     *  verdict 之前的结论不可用（非 SNR）/ crash 崩溃保护 / snr 校验不过（[NpuVocFallback.SNR]） */
    private val failWhy = ThreadLocal<String?>()
    fun lastFail(): String? = failWhy.get()
    /** 结论文件里记的 App 版本（试跑失败的结论跨版本作废，见 [NpuTrialVerdict]） */
    private val appVer: Long get() = BuildConfig.VERSION_CODE.toLong()

    /** 天玑 + Android 12 及以上 + LiteRT 认为本机可用；结果缓存 */
    val supported: Boolean by lazy {
        if (!CpuPin.mediaTek || android.os.Build.VERSION.SDK_INT < 31) return@lazy false
        val ok = runCatching { com.google.ai.edge.litert.NpuCompatibilityChecker.Mediatek.isDeviceSupported() }
            .onFailure { L.w("天玑 NPU：LiteRT 兼容检查出错（${it.javaClass.simpleName}: ${it.message}），按可用处理，失败会自动改用 CPU") }
            .getOrDefault(true)
        if (!ok) L.i("天玑 NPU：LiteRT 判定本机（${soc()}）不在支持列表，按可用尝试，失败会自动改用 CPU")
        true
    }

    internal fun soc(): String = if (android.os.Build.VERSION.SDK_INT >= 31) "${android.os.Build.SOC_MANUFACTURER} ${android.os.Build.SOC_MODEL}" else android.os.Build.HARDWARE

    /** App 的 native 库目录（LiteRT 在这里找联发科编译插件 / dispatch 库）；shell 进程里也能用 classLoader 找到 */
    fun libDir(): String? = runCatching {
        (MtkVocoder::class.java.classLoader as? dalvik.system.BaseDexClassLoader)?.findLibrary("LiteRtDispatch_MediaTek")?.let { File(it).parent }
    }.getOrNull()

    // ------------------------------------------------------------ TFLite 写出（手写 FlatBuffer，schema v3）

    private const val ADD = 0; private const val CONV_2D = 3; private const val MUL = 18; private const val TANH = 28
    private const val TRANSPOSE_CONV = 67; private const val LEAKY_RELU = 98
    private const val OPT_CONV = 1; private const val OPT_ADD = 11; private const val OPT_MUL = 21; private const val OPT_TCONV = 49; private const val OPT_LRELU = 75

    internal class Tn(val name: String, val shape: IntArray, val type: Byte = 0, val bytes: Int = 0, val fill: ((ByteBuffer) -> Unit)? = null)
    internal class Op(val code: Int, val ins: IntArray, val outs: IntArray, val optType: Int, val opt: ((FlatBufferBuilder) -> Int)?)

    internal class G {
        val ts = ArrayList<Tn>(); val ops = ArrayList<Op>(); val ins = ArrayList<Int>()
        var n = 0
        fun add(t: Tn): Int { ts += t; return ts.size - 1 }
        fun act(p: String, shape: IntArray) = add(Tn("${p}_${n++}", shape))
        fun input(name: String, shape: IntArray) = add(Tn(name, shape)).also { ins += it }
        fun floats(p: String, shape: IntArray, count: Int, fill: (ByteBuffer) -> Unit) = add(Tn("${p}_${n++}", shape, 0, count * 4, fill))
        fun len(x: Int) = ts[x].shape[2]
        fun ch(x: Int) = ts[x].shape[3]

        /** CONV_2D（1D 卷积，SAME，stride 1）：w 按 [co][1][k][ci] 填 */
        fun conv(x: Int, co: Int, ci: Int, k: Int, dil: Int, bias: FloatArray?, p: String, wFill: (ByteBuffer) -> Unit): Int {
            val w = floats("${p}_w", intArrayOf(co, 1, k, ci), co * k * ci, wFill)
            val b = floats("${p}_b", intArrayOf(co), co) { bb -> for (i in 0 until co) bb.putFloat(bias?.get(i) ?: 0f) }
            val y = act(p, intArrayOf(1, 1, len(x), co))
            ops += Op(CONV_2D, intArrayOf(x, w, b), intArrayOf(y), OPT_CONV) { fb ->
                fb.startTable(7); fb.addInt(1, 1, 0); fb.addInt(2, 1, 0); fb.addInt(4, dil, 1); fb.endTable()
            }
            return y
        }

        /** 普通 Conv（ONNX 布局 [co][ci][k]）；只接受 SAME 等价的对称填充 */
        fun conv(x: Int, c: QnnVocoder.Conv, p: String): Int {
            val co = c.dims[0].toInt(); val ci = c.dims[1].toInt(); val k = c.k
            require(c.stride == 1 && (k - 1) * c.dil % 2 == 0 && c.pad == (k - 1) * c.dil / 2) { "$p：卷积填充 ${c.pad}（k=$k d=${c.dil}）不是 SAME" }
            require(ci == ch(x)) { "$p：输入通道 ${ch(x)} ≠ $ci" }
            return conv(x, co, ci, k, c.dil, c.b, p) { bb -> for (o in 0 until co) for (kk in 0 until k) for (i in 0 until ci) bb.putFloat(c.w[(o * ci + i) * k + kk]) }
        }

        /** ConvTranspose（ONNX 布局 [ci][co][k]）→ TRANSPOSE_CONV SAME（要求 k - stride = 2·pad，输出 = 输入 × stride） */
        fun tconv(x: Int, c: QnnVocoder.Conv, p: String): Int {
            val ci = c.dims[0].toInt(); val co = c.dims[1].toInt(); val k = c.k; val s = c.stride
            require(k - s == 2 * c.pad) { "$p：反卷积 k=$k stride=$s pad=${c.pad} 不是 SAME" }
            require(ci == ch(x)) { "$p：输入通道 ${ch(x)} ≠ $ci" }
            val l = len(x) * s
            val shp = add(Tn("${p}_shape_${n++}", intArrayOf(4), 2, 16) { bb -> bb.putInt(1); bb.putInt(1); bb.putInt(l); bb.putInt(co) })
            val w = floats("${p}_w", intArrayOf(co, 1, k, ci), co * k * ci) { bb -> for (o in 0 until co) for (kk in 0 until k) for (i in 0 until ci) bb.putFloat(c.w[(i * co + o) * k + kk]) }
            val b = floats("${p}_b", intArrayOf(co), co) { bb -> for (i in 0 until co) bb.putFloat(c.b?.get(i) ?: 0f) }
            val y = act(p, intArrayOf(1, 1, l, co))
            ops += Op(TRANSPOSE_CONV, intArrayOf(shp, w, x, b), intArrayOf(y), OPT_TCONV) { fb ->
                fb.startTable(5); fb.addInt(1, s, 0); fb.addInt(2, 1, 0); fb.endTable()
            }
            return y
        }

        fun lrelu(x: Int, a: Float): Int {
            val y = act("lrelu", ts[x].shape)
            ops += Op(LEAKY_RELU, intArrayOf(x), intArrayOf(y), OPT_LRELU) { fb -> fb.startTable(1); fb.addFloat(0, a, 0.0); fb.endTable() }
            return y
        }
        fun addT(a: Int, b: Int): Int {
            val y = act("add", ts[a].shape)
            ops += Op(ADD, intArrayOf(a, b), intArrayOf(y), OPT_ADD) { fb -> fb.startTable(2); fb.endTable() }
            return y
        }
        fun mulC(a: Int, c: Float): Int {
            val k = floats("mulc", IntArray(0), 1) { it.putFloat(c) }
            val y = act("mul", ts[a].shape)
            ops += Op(MUL, intArrayOf(a, k), intArrayOf(y), OPT_MUL) { fb -> fb.startTable(1); fb.endTable() }
            return y
        }
        fun tanh(a: Int): Int {
            val y = act("tanh", ts[a].shape)
            ops += Op(TANH, intArrayOf(a), intArrayOf(y), 0, null)
            return y
        }
    }

    /** 写 dec 图（不含 48k 尾巴）；返回 算子数 */
    fun writeTflite(sp: QnnVocoder.Spec, t: Int, hasCond: Boolean, out: File): Int {
        val g = G()
        val z = g.input("z", intArrayOf(1, 1, t, sp.cin))
        var x = g.conv(z, sp.pre, "pre")
        if (hasCond) x = g.addT(x, g.input("cond", intArrayOf(1, 1, 1, sp.c0)))
        var len = t
        for ((i, st) in sp.stages.withIndex()) {
            len *= st.rate
            val co = st.up.dims[1].toInt()
            val u = g.tconv(g.lrelu(x, 0.1f), st.up, "up$i")
            require(g.len(u) == len) { "up$i 输出长度 ${g.len(u)} ≠ $len" }
            val s = st.noiseS; val nk = st.noise.k; val nw = st.noise.w
            val h = g.input("h$i", intArrayOf(1, 1, len, s))
            // 谐波源 noise_conv（单输入通道、kernel=2s、stride=s）的多相改写：W'[c][p][j] = W[c][(j-1)s+p+s/2]，这里按 [c][1][j][p] 填
            val nc = g.conv(h, co, s, 3, 1, st.noise.b, "noise$i") { bb ->
                for (c in 0 until co) for (j in 0 until 3) for (p in 0 until s) {
                    val kk = (j - 1) * s + p + s / 2
                    bb.putFloat(if (kk in 0 until nk) nw[c * nk + kk] else 0f)
                }
            }
            val xn = g.addT(u, nc)
            val a1 = g.lrelu(xn, 0.1f)
            var xs = -1
            for ((j, convs) in st.res.withIndex()) {
                var r = xn
                if (sp.rb1) {
                    var m = 0
                    while (m + 1 < convs.size) {
                        val a = if (m == 0) a1 else g.lrelu(r, 0.1f)
                        val c1 = g.conv(a, convs[m], "r${i}_${j}_$m")
                        val c2 = g.conv(g.lrelu(c1, 0.1f), convs[m + 1], "r${i}_${j}_${m + 1}")
                        r = g.addT(c2, r); m += 2
                    }
                } else for ((m, c) in convs.withIndex()) {
                    val a = if (m == 0) a1 else g.lrelu(r, 0.1f)
                    r = g.addT(g.conv(a, c, "r${i}_${j}_$m"), r)
                }
                xs = if (xs < 0) r else g.addT(xs, r)
            }
            x = if (sp.nk == 1) xs else g.mulC(xs, 1f / sp.nk)
        }
        val y = g.tanh(g.conv(g.lrelu(x, 0.01f), sp.post, "post"))
        require(g.len(y) == t * sp.upp) { "输出长度 ${g.len(y)} ≠ ${t * sp.upp}" }
        write(g, y, out)
        return g.ops.size
    }

    /**
     * 写 .tflite。图大（HuBERT 约 380 MB）时 FlatBuffer 不放 Java 堆：建在临时文件的内存映射上（shell 进程堆上限常只有 256–512 MB），
     * 写完再拷到目标文件。
     */
    internal fun write(g: G, y: Int, out: File, graphName: String = "micmask_dec") {
        val total = g.ts.sumOf { it.bytes.toLong() + 64 } + g.ts.size * 256L + g.ops.size * 256L + (8L shl 20)
        require(total < Int.MAX_VALUE) { "图太大 ${total shr 20} MB" }
        val scratch = File(out.path + ".build")
        var scratchCh: java.nio.channels.FileChannel? = null
        val big = total > (64L shl 20)
        val b = FlatBufferBuilder(total.toInt(), object : FlatBufferBuilder.ByteBufferFactory() {
            override fun newByteBuffer(capacity: Int): ByteBuffer {
                if (!big) return ByteBuffer.allocateDirect(capacity).order(ByteOrder.LITTLE_ENDIAN)
                scratchCh?.close(); scratch.delete()
                val ch = java.io.RandomAccessFile(scratch, "rw").channel; scratchCh = ch
                return ch.map(java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, capacity.toLong()).order(ByteOrder.LITTLE_ENDIAN)
            }
        })
        try { writeInto(b, g, y, out, graphName) } finally { runCatching { scratchCh?.close() }; scratch.delete() }
    }

    private fun writeInto(b: FlatBufferBuilder, g: G, y: Int, out: File, graphName: String) {
        fun ints(xs: IntArray): Int { b.startVector(4, xs.size, 4); for (i in xs.indices.reversed()) b.addInt(xs[i]); return b.endVector() }
        fun offs(xs: List<Int>): Int { b.startVector(4, xs.size, 4); for (i in xs.indices.reversed()) b.addOffset(xs[i]); return b.endVector() }
        // buffers：0 号为空（规范要求）
        val bufs = ArrayList<Int>()
        b.startTable(3); bufs += b.endTable()
        val tbuf = IntArray(g.ts.size)
        for ((i, t) in g.ts.withIndex()) {
            val f = t.fill ?: continue
            val v = b.createUnintializedVector(1, t.bytes, 16).order(ByteOrder.LITTLE_ENDIAN)
            f(v); check(v.position() == t.bytes) { "${t.name} 写入 ${v.position()} ≠ ${t.bytes} 字节" }
            val vo = b.endVector()
            b.startTable(3); b.addOffset(0, vo, 0); bufs += b.endTable(); tbuf[i] = bufs.size - 1
        }
        val toffs = g.ts.mapIndexed { i, t ->
            val nm = b.createString(if (i == y) "y" else t.name); val sh = ints(t.shape)
            b.startTable(11); b.addOffset(0, sh, 0); b.addByte(1, t.type, 0); b.addInt(2, tbuf[i], 0); b.addOffset(3, nm, 0); b.endTable()
        }
        val codes = g.ops.map { it.code }.distinct().sorted(); val cidx = codes.withIndex().associate { it.value to it.index }
        val coffs = codes.map { c ->
            b.startTable(4); b.addByte(0, minOf(c, 127).toByte(), 0); b.addInt(2, if (c == TRANSPOSE_CONV) 3 else 1, 1); b.addInt(3, c, 0); b.endTable()
        }
        val ooffs = g.ops.map { op ->
            val opt = op.opt?.invoke(b); val iv = ints(op.ins); val ov = ints(op.outs)
            b.startTable(12); b.addInt(0, cidx.getValue(op.code), 0); b.addOffset(1, iv, 0); b.addOffset(2, ov, 0)
            if (opt != null) { b.addByte(3, op.optType.toByte(), 0); b.addOffset(4, opt, 0) }
            b.endTable()
        }
        val tv = offs(toffs); val iv = ints(g.ins.toIntArray()); val ov = ints(intArrayOf(y)); val opv = offs(ooffs); val sn = b.createString(graphName)
        b.startTable(6); b.addOffset(0, tv, 0); b.addOffset(1, iv, 0); b.addOffset(2, ov, 0); b.addOffset(3, opv, 0); b.addOffset(4, sn, 0)
        val sg = b.endTable()
        fun tmap(i: Int): Int { val nm = b.createString(if (i == y) "y" else g.ts[i].name); b.startTable(2); b.addOffset(0, nm, 0); b.addInt(1, i, 0); return b.endTable() }
        val si = offs(g.ins.map { tmap(it) }); val so = offs(listOf(tmap(y))); val sk = b.createString("serving_default")
        b.startTable(5); b.addOffset(0, si, 0); b.addOffset(1, so, 0); b.addOffset(2, sk, 0); b.addInt(4, 0, 0)
        val sig = b.endTable()
        val sigv = offs(listOf(sig)); val cv = offs(coffs); val sgv = offs(listOf(sg)); val bv = offs(bufs); val desc = b.createString("MicMask $graphName $VERSION")
        b.startTable(10); b.addInt(0, 3, 0); b.addOffset(1, cv, 0); b.addOffset(2, sgv, 0); b.addOffset(3, desc, 0); b.addOffset(4, bv, 0); b.addOffset(7, sigv, 0)
        val model = b.endTable()
        b.finish(model, "TFL3")
        val data = b.dataBuffer()
        val tmp = File(out.path + ".tmp")
        FileOutputStream(tmp).channel.use { ch -> while (data.hasRemaining()) ch.write(data) }
        out.delete(); require(tmp.renameTo(out)) { "写 ${out.name} 失败" }
    }

    // ------------------------------------------------------------ 运行

    /** 只覆盖 getCacheDir 的 Context：Environment.create(context, …, enableCompilerCache=true) 只用它取缓存目录（perftest 同法） */
    private class CacheCtx(private val dir: File) : android.content.ContextWrapper(null) {
        override fun getCacheDir(): File = dir
    }

    class Dec internal constructor(
        private val env: Environment, private val m: CompiledModel, private val sp: QnnVocoder.Spec, val t: Int, private val hasCond: Boolean,
        var desc: String,
    ) : java.io.Closeable {
        private val ins = m.createInputBuffers()
        private val outs = m.createOutputBuffers()
        private val zt = FloatArray(sp.cin * t)
        private val hl = IntArray(sp.stages.size).also { var l = t; for ((i, st) in sp.stages.withIndex()) { l *= st.rate; it[i] = l * st.noiseS } }
        private val zeroCond = FloatArray(sp.c0)

        init { require(ins.size == 1 + (if (hasCond) 1 else 0) + sp.stages.size) { "LiteRT 输入个数 ${ins.size} 不对" } }

        /** 与 NeonVocoder.Dec.run 同样的接口：z[C*T] har[T*upp] cond[c0]? → 48k 波形 [T*480] */
        @Synchronized fun run(z: FloatArray, tt: Int, har: FloatArray, cond: FloatArray?): FloatArray =
            render(z, tt, har, cond, checkRaw = false)

        @Synchronized internal fun checkWave(z: FloatArray, har: FloatArray, cond: FloatArray?): FloatArray =
            render(z, t, har, cond, checkRaw = true)

        private fun render(z: FloatArray, tt: Int, har: FloatArray, cond: FloatArray?, checkRaw: Boolean): FloatArray {
            require(tt == t) { "块长 $tt 与 NPU 图 $t 不符" }
            val c = sp.cin
            for (ci in 0 until c) { val base = ci * t; for (k in 0 until t) zt[k * c + ci] = z[base + k] }
            var k = 0
            ins[k++].writeFloat(zt)
            if (hasCond) ins[k++].writeFloat(cond ?: zeroCond)
            for (i in sp.stages.indices) ins[k++].writeFloat(if (har.size == hl[i]) har else har.copyOf(hl[i]))
            infer { m.run(ins, outs) }
            val raw = outs[0].readFloat()
            // 只校验：偏短（tail48 会补零掩盖截断）、多出一帧以上、出现非有限值时抛出；余量交给 tail48 照旧处理
            if (checkRaw) fitVocoderWave(raw, vocoderSamples(t, sp.upp), sp.upp, "NPU 原始输出")
            return QnnVocoder.tail48(sp, t, raw)
        }

        override fun close() {
            ins.forEach { runCatching { it.close() } }; outs.forEach { runCatching { it.close() } }
            runCatching { m.close() }; runCatching { env.close() }
        }
    }

    /**
     * 为拆分产物准备天玑 NPU 声码器。t = 前半图 z 的帧数（块长相关）。
     * 文件：<拆分目录>/<stem>.mtk<T>_<VERSION>.tflite / .cache/（编译缓存）/ .json（校验结论，不通过就不再试）。
     */
    fun open(split: NeonVocoder.Split, t: Int, samples: List<Triple<FloatArray, FloatArray, FloatArray?>>?,
             ref: ((FloatArray, Int, FloatArray, FloatArray?) -> FloatArray)?): Dec? {
        rejectSnr.set(null); failWhy.set(null)
        if (!supported) return null
        val stem = split.blob.name.removeSuffix(".mmvoc")
        val base = File(split.blob.parentFile, "$stem.mtk${t}_$VERSION")
        if (!crashEnter(base, File(base.path + ".json"), "天玑 NPU 声码器")) { failWhy.set("crash"); return null }
        try { return openBody(split, t, samples, ref) } finally { crashExit(base) }
    }

    // ------------------------------------------------------------ 崩溃保护
    // alpha.7 真机（OPPO PKM110 / MT6897）：联发科 Neuron 编译器在 NeuronCompilation_finish 里段错误，整个注入进程崩溃，
    // 结论还没写就死了，于是每次重启都再编译一次、再崩（21:25–21:27 连崩 4 次）。现在编译 / 试跑 / 校验前先写「进行中」标记，
    // 正常结束（成功或 Java 层失败）删掉；下次打开时标记还在 = 上次在这一步进程死了。连续 2 次就判本机不可用，并在同目录记一个
    // 本机崩溃文件，之后这个目录里的天玑 NPU（声码器 / HuBERT）都不再试，避免换个块长又崩一轮。
    private const val CRASH_LIMIT = 2
    private fun crashFile(dir: File) = File(dir, ".mtk_npu_crash_$VERSION.json")
    /** 本目录之前因进程崩溃判定过天玑 NPU 不可用：返回原因 */
    internal fun crashedHere(dir: File): String? = crashFile(dir).takeIf { it.isFile }?.let { f ->
        runCatching { org.json.JSONObject(f.readText()).optString("why") }.getOrDefault("?")
    }
    /** 返回 false = 不要再试（已判定崩溃） */
    internal fun crashEnter(base: File, meta: File, what: String): Boolean {
        val dir = base.parentFile ?: return true
        crashedHere(dir)?.let { L.w("$what：本机之前在天玑 NPU 编译 / 试跑时进程崩溃（$it），不再尝试，用 CPU；删除 ${crashFile(dir).name} 可重试"); return false }
        val mark = File(base.path + ".running")
        // 标记内容「次数 pid」（mtknpu5 起带 pid，App 据上次退出原因按 pid 清除，见 clearStaleMarks）
        val n = if (mark.isFile) runCatching { mark.readText().trim().split(' ')[0].toInt() }.getOrDefault(1) else 0
        if (n >= CRASH_LIMIT) {
            val why = "连续 $n 次在编译 / 试跑 ${base.name} 时进程退出（多半是联发科 Neuron 编译器崩溃）· ${soc()}"
            L.w("$what：$why；判定本机不可用，之后用 CPU（删除 ${meta.name} 和 ${crashFile(dir).name} 可重试）")
            runCatching { meta.writeText(org.json.JSONObject().put("ok", false).put("why", why).put("crash", true).put("soc", soc()).toString()) }
            runCatching { crashFile(dir).writeText(org.json.JSONObject().put("why", why).put("soc", soc()).put("ver", VERSION).toString()) }
            mark.delete(); return false
        }
        if (n > 0) L.w("$what：上次编译 / 试跑 ${base.name} 时进程退出（第 $n 次），再试一次；连续 $CRASH_LIMIT 次就不再试")
        runCatching { mark.writeText("${n + 1} ${android.os.Process.myPid()}") }
        synchronized(active) { active.add(base.path) }
        return true
    }
    internal fun crashExit(base: File) { File(base.path + ".running").delete(); synchronized(active) { active.remove(base.path) } }

    // mtknpu5：用户退出 / 划掉后台 / 停止变声导致的进程结束不算崩溃。正在编译的标记记在 active 里，
    // 主动退出（注入进程自清理 guardExit、App 进程正常结束）前调 [clearRunningMarks] 删掉；只有原生崩溃（SIGSEGV 等）才会把标记留下。
    private val active = HashSet<String>()
    /** 主动退出前调用：删掉本进程正在编译 / 试跑的「进行中」标记，返回删了几个 */
    fun clearRunningMarks(why: String): Int {
        val xs = synchronized(active) { active.toList().also { active.clear() } }
        for (p in xs) File("$p.running").delete()
        if (xs.isNotEmpty()) L.i("天玑 / 骁龙 NPU：主动退出（$why），清除 ${xs.size} 个编译进行中标记，不计为崩溃")
        return xs.size
    }
    /**
     * App 启动时：上次结束的 App 进程不是崩溃（用户结束 / 划掉后台 / 系统回收等）时，删掉那个 pid 写下的「进行中」标记。
     * 按 pid 匹配，注入进程（shell）留下的标记不受影响（它自己的主动退出在 guardExit 里清）。
     */
    fun clearStaleMarks(dirs: List<File>, pids: Set<Int>, why: String): Int {
        if (pids.isEmpty()) return 0
        var c = 0
        for (dir in dirs) if (dir.isDirectory) dir.walkTopDown().maxDepth(3)
            .filter { it.isFile && it.name.endsWith(".running") && (".mtk" in it.name || ".qnnrmv" in it.name) }
            .forEach { f -> val pid = runCatching { f.readText().trim().split(' ').getOrNull(1)?.toInt() }.getOrNull(); if (pid != null && pid in pids) { f.delete(); c++ } }
        if (c > 0) L.i("天玑 / 骁龙 NPU：上次 App 进程是$why，清除 $c 个编译进行中标记（不计为崩溃）")
        return c
    }

    /** 先写 <名>.tmp 再改名：中途被杀只会留下 .tmp，下次重写 */
    internal fun atomicWrite(out: File, write: (File) -> Unit) {
        val tmp = File(out.path + ".tmp"); tmp.delete()
        try { write(tmp) } catch (e: Throwable) { tmp.delete(); throw e }
        out.delete(); require(tmp.renameTo(out)) { "写 ${out.name} 失败" }
    }

    /**
     * 编译缓存完整性：编译 / 试跑成功后才在缓存旁写 <缓存>.ok。打开前缓存非空却没有 .ok = 上次编译到一半进程没了，
     * 整个缓存删掉重编（以前会直接拿半截缓存去加载）。缓存为空时顺手删掉旧 .ok。
     */
    internal fun cacheGuard(cache: File, what: String) {
        val ok = File(cache.path + ".ok")
        val has = !cache.listFiles().isNullOrEmpty()
        if (has && !ok.isFile) { L.w("$what：编译缓存不完整（上次编译中途退出），删掉重编"); cache.deleteRecursively() }
        if (!has) ok.delete()
    }
    internal fun cacheOk(cache: File) { runCatching { File(cache.path + ".ok").writeText(System.currentTimeMillis().toString()) } }

    /** LiteRtException 的状态码（字段是私有的，反射读；读不到为 null） */
    private fun liteRtStatus(t: Throwable): String? = if (t !is com.google.ai.edge.litert.LiteRtException) null else
        runCatching { t.javaClass.getDeclaredField("status").apply { isAccessible = true }.get(t)?.toString() }.getOrNull()

    /** 各输入 / 输出：我们写图时的形状（NWC）、LiteRT 报的张量类型、缓冲要求（字节）。试跑失败时写进日志 */
    private fun shapeLine(m: CompiledModel, sp: QnnVocoder.Spec, t: Int, hasCond: Boolean): String {
        val want = ArrayList<Pair<String, IntArray>>()
        want += "z" to intArrayOf(1, 1, t, sp.cin)
        if (hasCond) want += "cond" to intArrayOf(1, 1, 1, sp.c0)
        var l = t
        for ((i, st) in sp.stages.withIndex()) { l *= st.rate; want += "h$i" to intArrayOf(1, 1, l, st.noiseS) }
        fun one(n: String, shape: IntArray, input: Boolean): String {
            val ty = runCatching { (if (input) m.getInputTensorType(n) else m.getOutputTensorType(n)).toString() }.getOrElse { "?(${it.javaClass.simpleName})" }
            val req = runCatching { (if (input) m.getInputBufferRequirements(n) else m.getOutputBufferRequirements(n)).bufferSize }.getOrNull()
            return "$n 期望 ${shape.joinToString("×")}（${shape.fold(4L) { a, b -> a * b }} B）LiteRT $ty 缓冲 ${req ?: "?"} B"
        }
        return "张量：" + (want.map { (n, sh) -> one(n, sh, true) } + one("y", intArrayOf(1, 1, t * sp.upp, 1), false)).joinToString("；")
    }

    /** 本进程 logcat 里最近的 LiteRT / 联发科运行时原生报错（最多 12 行，等 2 s；读不到就写原因） */
    internal fun nativeLogTail(max: Int = 12): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-t", "400", "--pid=${android.os.Process.myPid()}", "-v", "brief").redirectErrorStream(true).start()
        val lines = java.util.Collections.synchronizedList(ArrayList<String>())
        val rd = Thread({ runCatching { p.inputStream.bufferedReader().forEachLine { lines.add(it) } } }, "litert-logcat").apply { isDaemon = true; start() }
        if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) p.destroy()
        rd.join(500)
        val got = LiteRtDiag.pick(synchronized(lines) { lines.toList() }, L.TAG, max)
        if (got.isEmpty()) "（logcat ${lines.size} 行里没有 LiteRT / 联发科相关行）" else got.joinToString(" | ")
    }.getOrElse { "读不到（${it.javaClass.simpleName}: ${it.message}）" }

    private fun openBody(split: NeonVocoder.Split, t: Int, samples: List<Triple<FloatArray, FloatArray, FloatArray?>>?,
             ref: ((FloatArray, Int, FloatArray, FloatArray?) -> FloatArray)?): Dec? {
        if (!supported) return null
        val lib = libDir() ?: run { L.w("天玑 NPU 声码器：找不到 LiteRT 联发科库（libLiteRtDispatch_MediaTek.so）"); failWhy.set("lib"); return null }
        val stem = split.blob.name.removeSuffix(".mmvoc")
        val base = File(split.blob.parentFile, "$stem.mtk${t}_$VERSION")
        val tfl = File(base.path + ".tflite"); val meta = File(base.path + ".json"); val cache = File(base.path + ".cache")
        val mj0 = if (meta.isFile) runCatching { org.json.JSONObject(meta.readText()) }.getOrNull() else null
        // 延迟高反馈 12-21：「试跑失败」不再永久有效。结论里记的 App versionCode 和现在不同（旧结论没记也算）就删掉结论再试一次；
        // 本次运行里已经判过（verdicts）的不重试
        val retryTrial = mj0 != null && verdicts[base.path] != false && NpuTrialVerdict.retry(
            if (mj0.has("ok")) mj0.optBoolean("ok", true) else null, mj0.optString("why").takeIf { it.isNotEmpty() },
            mj0.optString("kind").takeIf { it.isNotEmpty() }, mj0.optBoolean("crash", false), mj0.optLong("appVer", -1L), appVer)
        if (retryTrial) {  // retryTrial 为真时 mj0 一定非空
            L.i("天玑 NPU 声码器：之前判定不可用（${mj0.optString("why")}，App 版本 ${mj0.optLong("appVer", -1L).takeIf { it >= 0 } ?: "未记录"}），" +
                "现在是 $appVer，删掉结论再试一次（再失败就记下本版本，不再重试）")
            meta.delete()
        }
        val mj = if (retryTrial) null else mj0
        val prevOk: Boolean? = mj?.optBoolean("ok", true)
        val prevSnr: Double? = mj?.optDouble("snr")?.takeIf { !it.isNaN() }
        if (verdicts[base.path] == false || prevOk == false) {
            L.w("天玑 NPU 声码器：之前判定不可用（${mj?.optString("why") ?: "本次运行已判定"}）；删除 ${meta.name} 可重试" +
                if (mj != null && NpuTrialVerdict.isTrialFail(mj.optString("why"), mj.optString("kind"))) "，或升级 App 后自动重试一次" else "")
            rejectSnr.set(prevSnr); failWhy.set(if (prevSnr != null) NpuVocFallback.SNR else "verdict"); return null
        }
        val soc = soc()
        val hasCond = split.cond != null
        var writeMs = 0L
        // 运行只要结构；权重只在写 tflite 时读（热切换省 Java 堆）
        var sp = QnnVocoder.parse(split.blob, weights = !tfl.isFile || tfl.length() == 0L)
        if (!tfl.isFile || tfl.length() == 0L) {
            val t0 = System.nanoTime()
            try {
                val nOps = writeTflite(sp, t, hasCond, tfl)
                writeMs = (System.nanoTime() - t0) / 1_000_000
                L.i("天玑 NPU 声码器：已写出 ${tfl.name}（${tfl.length() shr 10} KB，$nOps 个算子，${writeMs}ms；stages=${sp.stages.joinToString { "×${it.rate}/s${it.noiseS}" }}，nk=${sp.nk}，cond=$hasCond）")
            } catch (e: Throwable) {
                tfl.delete()
                L.e("天玑 NPU 声码器：写图失败", e)
                meta.writeText(org.json.JSONObject().put("ok", false).put("why", "写图失败：${e.message?.take(160)}").toString())
                failWhy.set("write"); return null
            }
            cache.deleteRecursively()
            sp = QnnVocoder.parse(split.blob, weights = false)   // 写完就丢掉权重，Dec 只留结构
        }
        cacheGuard(cache, "天玑 NPU 声码器")
        cache.mkdirs()
        val fresh = cache.listFiles().isNullOrEmpty()
        runCatching { android.system.Os.setenv("TMPDIR", File(cache.parentFile, ".npu_tmp").apply { mkdirs() }.absolutePath, true) }
        val t1 = System.nanoTime()
        val held = loadGate(fresh, "天玑 NPU 声码器")
        val opts = mapOf(Environment.Option.DispatchLibraryDir to lib, Environment.Option.CompilerPluginLibraryDir to lib)
        val env = try { Environment.create(CacheCtx(cache), opts, true) } catch (e: Throwable) { unloadGate(held); L.e("天玑 NPU 声码器：LiteRT 环境创建失败（libDir=$lib）；${LiteRtDiag.chain(e, status = ::liteRtStatus)}", e); failWhy.set("env"); return null }
        val acc = runCatching { env.getAvailableAccelerators().toString() }.getOrDefault("?")
        val m = try { CompiledModel.create(tfl.path, CompiledModel.Options(Accelerator.NPU), env) } catch (e: Throwable) { unloadGate(held);
            L.e("天玑 NPU 声码器：建模型失败（$soc，加速器 $acc），删缓存下次重试；${LiteRtDiag.chain(e, status = ::liteRtStatus)}；原生日志：${nativeLogTail()}", e)
            runCatching { env.close() }; cache.deleteRecursively(); failWhy.set("build"); return null
        }
        unloadGate(held)
        val loadMs = (System.nanoTime() - t1) / 1_000_000
        val cacheKb = cache.walkTopDown().filter { it.isFile }.sumOf { it.length() } shr 10
        val dec = try { Dec(env, m, sp, t, hasCond, "") } catch (e: Throwable) {
            L.e("天玑 NPU 声码器：建输入输出缓冲失败；${LiteRtDiag.chain(e, status = ::liteRtStatus)}；${shapeLine(m, sp, t, hasCond)}", e)
            runCatching { m.close() }; runCatching { env.close() }; failWhy.set("buffer"); return null
        }
        // 稳态单块耗时（3 次取中位）：明显偏慢多半是部分算子回落 CPU，写进日志方便看
        var lastErr = ""
        val runMs = samples?.firstOrNull()?.let { (z, har, cond) ->
            runCatching {
                dec.run(z, t, har, cond)
                List(3) { val a = System.nanoTime(); dec.run(z, t, har, cond); (System.nanoTime() - a) / 1e6 }.sorted()[1]
            }.onFailure {
                // 延迟高反馈 12-21：以前只有 Java 层一句「Failed to invoke the compiled model」。补上异常链（含 LiteRT 状态码）、
                // 各输入输出的期望形状 / LiteRT 报的张量类型 / 缓冲要求，以及本进程 logcat 里 LiteRT、联发科运行时的原生报错
                L.e("天玑 NPU 声码器：试跑失败（$soc，加速器 $acc）；${LiteRtDiag.chain(it, status = ::liteRtStatus)}；${shapeLine(m, sp, t, hasCond)}；原生日志：${nativeLogTail()}", it)
                lastErr = LiteRtDiag.chain(it, max = 2, status = ::liteRtStatus)
            }.getOrNull() ?: run { dec.close(); cache.deleteRecursively()
                meta.writeText(org.json.JSONObject().put("ok", false).put("why", "试跑失败").put("kind", NpuTrialVerdict.KIND_TRIAL).put("soc", soc)
                    .put("ver", VERSION).put("appVer", appVer).put("appName", BuildConfig.VERSION_NAME).put("err", lastErr.take(300)).toString())
                failWhy.set("trial"); return null }
        }
        dec.desc = "天玑 NPU（LiteRT ${VERSION.substringAfter('-')}）fp16 · $soc · T=$t · " +
            (if (fresh) "首次编译 ${loadMs}ms" else "从缓存加载 ${loadMs}ms") + " · 缓存 ${cacheKb} KB" +
            (runMs?.let { " · 单块 %.1fms".format(it) } ?: "") + (if (writeMs > 0) " · 写图 ${writeMs}ms" else "")
        L.i("天玑 NPU 声码器：${dec.desc}；加速器 $acc；libDir=$lib")
        if (!samples.isNullOrEmpty() && ref != null && !meta.isFile && verdicts[base.path] == null) {
            val each = ArrayList<String>()
            val snr = runCatching {
                val energy = VocoderWaveEnergy()
                val expected = vocoderSamples(t, sp.perFrame)
                for ((z, har, cond) in samples) {
                    val reference = ref(z, t, har, cond)
                    val candidate = dec.checkWave(z, har, cond)
                    each += "%.1f".format(energy.add(reference, candidate, expected, sp.perFrame))
                }
                energy.trimNote().takeIf { it.isNotEmpty() }?.let { L.i("天玑 NPU 声码器校验：$it") }
                energy.snr()
            }.onFailure { L.e("天玑 NPU 声码器校验出错", it) }.getOrNull()
            if (snr == null || snr.isNaN()) { dec.close(); failWhy.set("check"); return null }
            val ok = QnnVocoder.verdict(snr, prevOk)
            val why = "与 fp32 原生声码器 SNR ${"%.1f".format(snr)} dB（${samples.size} 组固定样本 ${each.joinToString("/")}）"
            L.i("天玑 NPU 声码器校验：$why → ${if (ok) "通过" else "不通过"}")
            meta.writeText(org.json.JSONObject().put("ok", ok).put("why", why).put("snr", snr).put("rule", RULE).put("soc", soc)
                .put("ver", VERSION).put("runMs", runMs ?: -1.0).toString())
            verdicts[base.path] = ok
            if (!ok) { dec.close(); cache.deleteRecursively(); tfl.delete(); rejectSnr.set(snr); failWhy.set(NpuVocFallback.SNR); return null }
        }
        verdicts.putIfAbsent(base.path, true)
        cacheOk(cache)
        return dec
    }
}
