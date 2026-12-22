package com.taocrypt.micmask

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.taocrypt.micmask.OrtLoad.closeOwned
import java.io.File

/**
 * MeanVC2「高频补全」（BWE，16 kHz → 48 kHz 补出 8 kHz 以上）：设置项、模型文件、会话。默认关。
 *
 * 引擎：LavaSR v2（Vocos 主干，非因果，感受野约 ±27 帧 ≈ ±288 ms；fp16 / int8 两档）与 NovaSR（很小，16 kHz 波形进 48 kHz 出）。
 * 二者都是 Yatharth Sharma 的作品，Apache-2.0；ONNX 由 MicMask 转换（见 NOTICE.md）。
 *  - 离线（录播转换、提取后试听）：[BweOffline] 整段（长音频按 ≈10 s 分块）处理，输出 48 kHz。
 *  - 实时：[BweStream] 代替 MeanVc2Live.loop() 里的 Resample3.Up；跟着 MeanVC2 每 120 ms 一批动态分块，
 *    额外延迟 = 右侧延伸（淡化 + 右上下文）+ 取整（样本域，固定）+ 调用内等这块算完（墙钟，≈ 每块耗时，上限按 p95 自适应）。
 *    默认（沙箱实测选定，见 [LAVA_INT8] / [LAVA_FP16] / [NOVA]）：LavaSR int8 106 ms + 等待（沙箱约 10 ms），fp16 170 ms + 约 32 ms，
 *    NovaSR 5 ms + 约 14 ms（以前固定块 832 ms）；
 *    连续 [DEGRADE_N] 块超过等待上限 [WAIT_MAX_MS] 依次降到 NovaSR、普通重采样，降级时延迟跟着降（一次交叉淡化，丢掉多余缓冲）。
 *
 * 精度「自动」：实时用 int8（沙箱单线程 RTF 0.016），离线用 fp16（高频段相对 fp32 SNR 15.5 dB，int8 只有 5.2 dB）。
 * 模型放在 MeanVc2Store 目录的 sr/ 下，从模型仓库 meanvc2/hashes.json 的 sets（[SET_FP16] / [SET_INT8] / [SET_NOVA]）下载、校验。
 * 交给 shell（实时）时用 [SHELL_LAVA] / [SHELL_NOVA] 两个名字：下载过就送（LavaSR 只送实时精度那一份），开关 / 引擎经 TX_LIVE_TUNE 的 [liveMode]
 * 实时下发（变声中改了下一块就切）；精度要换文件，下次开始变声生效。
 */
object BweSr {
    enum class Engine { AUTO, LAVASR, NOVASR }
    enum class Prec { AUTO, FP16, INT8 }

    // ---------------------------------------------------------------- 实时分块（48 kHz 样本）
    /**
     * 2026-12-20 沙箱扫描选定（3 段语音，跟着 120 ms 来块动态分块；8 kHz 以上；见提交说明）：
     *  - 判据「LSD 增量 ≤ 0.5 dB」。fp16：相对 fp16 整段结果的 LSD；int8 自己是动态量化，换窗口就有约 3.5 dB 的底噪，
     *    相对 int8 整段的 LSD 到不了 0.5，改用「到 fp32 整段的 LSD 比 int8 整段多出的量」。
     *  - 右上下文：int8 86 ms（增量 +0.20 dB；65 ms 时 +0.53），fp16 150 ms（LSD 0.44 dB；129 ms 时 0.73）。
     *  - 左上下文只影响计算量：int8 128 ms 与 320 ms 一样（+0.19 / +0.20），fp16 256 ms 与 320 ms 一样（0.44 / 0.44）。
     *  - 淡化 10 ms；ctxL 与 淡化+右上下文 必须是 512 的倍数（帧网格）。
     */
    val LAVA_INT8 = BweGeo(512, ctxL = 512 * 12, ctxR = 4608 - 480, xf = 480)
    val LAVA_FP16 = BweGeo(512, ctxL = 512 * 24, ctxR = 7680 - 480, xf = 480)
    /** NovaSR：输出某点只依赖它之前约 8–62 个 48 kHz 样本的输入（实测），不需要右上下文；块间结果一致到 1e-4，淡化 5 ms */
    val NOVA = BweGeo(3, ctxL = 960, ctxR = 0, xf = 240)
    /**
     * 调用内等这块算完的上限：最近 30 块耗时 p95 + 15 ms，夹在 10..50 ms（50 ms 留给 MeanVC2 一步 120 ms 里其余的计算）。
     * 只是超时线，正常等待 = 实际耗时；沙箱实测 pad 8 ms 时 fp16 有 2% 块偶发超时断流，15 ms 时 0。
     */
    const val WAIT_PAD_MS = 15.0
    const val WAIT_MIN_MS = 10.0
    const val WAIT_MAX_MS = 50.0
    /** 连续这么多块耗时超过 [WAIT_MAX_MS] 就降一级 */
    const val DEGRADE_N = 3
    /**
     * 实时额外延迟估计（ms）= 样本域延迟 + 典型等待（沙箱 ARM 单线程实测每批耗时 p50：int8 10、fp16 32、NovaSR 14 ms；手机未测），
     * 给设置页文案；按引擎 / 精度。
     */
    fun rtDelayMs(e: Engine = Engine.AUTO, p: Prec = Prec.AUTO): Int = when {
        e == Engine.NOVASR -> NOVA.lag * 1000 / BweDsp.SR + 14
        p == Prec.FP16 -> LAVA_FP16.lag * 1000 / BweDsp.SR + 32
        else -> LAVA_INT8.lag * 1000 / BweDsp.SR + 10
    }
    /** 默认设置（自动 / 自动 = LavaSR int8）下的估计，设置页文案用 */
    val RT_DELAY_MS get() = rtDelayMs()

    // ---------------------------------------------------------------- 文件
    const val SET_FP16 = "sr_lavasr_fp16"
    const val SET_INT8 = "sr_lavasr_int8"
    const val SET_NOVA = "sr_novasr"
    /** 仓库 path（也是本地 MeanVc2Store.dir 下的相对路径） */
    val PATHS = mapOf(SET_FP16 to "sr/lavasr_v2.fp16.onnx", SET_INT8 to "sr/lavasr_v2.int8.onnx", SET_NOVA to "sr/novasr.onnx")
    /** 仓库元数据取不到时弹窗里的估计大小（字节，2026-12-20 导出实测） */
    val EST_BYTES = mapOf(SET_FP16 to 28_011_439L, SET_INT8 to 15_104_345L, SET_NOVA to 176_384L)
    /** 交给 shell 的名字（实时）：LavaSR 只送实时精度那一份 */
    const val SHELL_LAVA = "mv2_sr_lavasr.onnx"
    const val SHELL_NOVA = "mv2_sr_novasr.onnx"
    const val SHELL_PREFIX = "mv2_sr_"

    // ---------------------------------------------------------------- 设置（App 进程，prefs "micmask"）
    private const val K_ON = "bwe_on"; private const val K_ENG = "bwe_engine"; private const val K_PREC = "bwe_prec"
    fun on(ctx: Context) = Prefs.main(ctx).getBoolean(K_ON, false)
    fun engine(ctx: Context) = Engine.entries.getOrElse(Prefs.main(ctx).getInt(K_ENG, 0)) { Engine.AUTO }
    fun prec(ctx: Context) = Prec.entries.getOrElse(Prefs.main(ctx).getInt(K_PREC, 0)) { Prec.AUTO }
    fun setOn(ctx: Context, v: Boolean) { Prefs.main(ctx).edit().putBoolean(K_ON, v).apply(); L.i("UI 高频补全 → ${if (v) "开" else "关"}（${engine(ctx)} / ${prec(ctx)}）") }
    fun setEngine(ctx: Context, v: Engine) { Prefs.main(ctx).edit().putInt(K_ENG, v.ordinal).apply(); L.i("UI 高频补全引擎 → $v") }
    fun setPrec(ctx: Context, v: Prec) { Prefs.main(ctx).edit().putInt(K_PREC, v.ordinal).apply(); L.i("UI 高频补全 LavaSR 精度 → $v") }

    fun liveSet(p: Prec) = if (p == Prec.FP16) SET_FP16 else SET_INT8
    fun offlineSet(p: Prec) = if (p == Prec.INT8) SET_INT8 else SET_FP16
    /** 这套设置要下载的集合（实时 + 离线） */
    fun neededSets(e: Engine, p: Prec): List<String> {
        val lava = if (e == Engine.NOVASR) emptyList() else listOf(liveSet(p), offlineSet(p)).distinct()
        val nova = if (e == Engine.LAVASR) emptyList() else listOf(SET_NOVA)
        return lava + nova
    }
    fun missingSets(ctx: Context) = neededSets(engine(ctx), prec(ctx)).filterNot { MeanVc2Store.srReady(ctx, it) }

    /**
     * 实时要交给 shell 的名字：下载过的都送（不看开关和引擎），这样变声中打开 / 换引擎不用重启变声。
     * shell 侧关着时不加载会话（MeanVc2Live.syncBwe），只占拷贝的磁盘。
     */
    fun liveNames(ctx: Context): List<String> =
        listOfNotNull(SHELL_LAVA.takeIf { MeanVc2Store.srReady(ctx, liveSet(prec(ctx))) }, SHELL_NOVA.takeIf { MeanVc2Store.srReady(ctx, SET_NOVA) })
    /** 下发给 shell 的开关 / 引擎（TX_LIVE_TUNE 末尾）：0 关、1 自动、2 LavaSR、3 NovaSR，对应 MeanVc2Live.bweMode */
    fun liveMode(ctx: Context): Int = if (!on(ctx)) 0 else 1 + engine(ctx).ordinal
    /** shell 名 → 本地文件（ModelStore.locate 用；App 进程内的引擎也经它取） */
    fun locateShell(ctx: Context, name: String): File? = if (name !in liveNames(ctx)) null else when (name) {
        SHELL_LAVA -> MeanVc2Store.srFile(ctx, liveSet(prec(ctx)))
        SHELL_NOVA -> MeanVc2Store.srFile(ctx, SET_NOVA)
        else -> null
    }

    /** 离线用的文件（开关关时 null）：LavaSR 按离线精度，引擎「自动」时 LavaSR 不在就用 NovaSR */
    class OfflineFiles(val lava: File?, val nova: File?) { override fun toString() = "LavaSR=${lava?.name ?: "-"} NovaSR=${nova?.name ?: "-"}" }
    fun offlineFiles(ctx: Context): OfflineFiles? {
        if (!on(ctx)) return null
        val e = engine(ctx)
        return OfflineFiles(if (e != Engine.NOVASR) MeanVc2Store.srFile(ctx, offlineSet(prec(ctx))) else null,
            if (e != Engine.LAVASR) MeanVc2Store.srFile(ctx, SET_NOVA) else null).takeIf { it.lava != null || it.nova != null }
    }

    // ---------------------------------------------------------------- 会话
    /**
     * 打开的模型。LavaSR / NovaSR 都单线程跑（实时在独立的 bwe-sr 线程，不和 MeanVC2 抢线程数）。
     * fp16 版用 BASIC 优化：桌面 ORT 1.29 在 ALL 下会把 fp16 子图融合成 BiasGelu(fp16)，CPU 没有这个内核，建会话直接失败（沙箱实测）。
     */
    class Models(val lava: BweModel?, val nova: BweModel?, private val sessions: List<OrtSession>, val desc: String, val lavaFp16: Boolean = false) : AutoCloseable {
        val any get() = lava != null || nova != null
        fun map(): Map<BweLevel, BweModel> = buildMap { lava?.let { put(BweLevel.LAVASR, it) }; nova?.let { put(BweLevel.NOVASR, it) } }
        /** 离线首选：LavaSR，没有就 NovaSR */
        fun best(): BweModel? = lava ?: nova
        override fun close() { sessions.forEach { runCatching { it.closeOwned() } } }
    }

    fun open(lava: File?, nova: File?): Models {
        val env = OrtEnvironment.getEnvironment()
        val ss = ArrayList<OrtSession>()
        fun mk(f: File): OrtSession = OrtLoad.create(env, f) {
            OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1); setInterOpNumThreads(1)
                setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                setOptimizationLevel(if (f.name.contains("fp16")) OrtSession.SessionOptions.OptLevel.BASIC_OPT else OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
        }.also { ss += it }
        val t0 = System.nanoTime()
        var lm: BweModel? = null; var nm: BweModel? = null
        val errs = ArrayList<String>()
        lava?.takeIf { it.isFile }?.let { f -> runCatching { lm = LavaModel(env, mk(f)) }.onFailure { errs += "LavaSR：${it.message}"; L.e("高频补全：LavaSR 加载失败（${f.name}）", it) } }
        nova?.takeIf { it.isFile }?.let { f -> runCatching { nm = NovaModel(env, mk(f)) }.onFailure { errs += "NovaSR：${it.message}"; L.e("高频补全：NovaSR 加载失败（${f.name}）", it) } }
        val desc = "LavaSR=${if (lm != null) lava!!.name else "-"} NovaSR=${if (nm != null) nova!!.name else "-"}"
        L.i("高频补全：加载 $desc 用时 ${(System.nanoTime() - t0) / 1_000_000}ms" + if (errs.isEmpty()) "" else "（${errs.joinToString("；")}）")
        return Models(lm, nm, ss, desc, lavaFp16 = lava?.name?.contains("fp16") == true)
    }

    /** 实时几何：LavaSR 按精度，NovaSR 固定 */
    fun geos(m: Models) = mapOf(BweLevel.LAVASR to (if (m.lavaFp16) LAVA_FP16 else LAVA_INT8), BweLevel.NOVASR to NOVA)
    /** 实时流（48 kHz 输出，额外延迟见 [BweStream.delay] + 调用内等待） */
    fun stream(m: Models, choice: BweChoice = BweChoice.AUTO, log: (String) -> Unit) = BweStream(m.map(), geos(m), DEGRADE_N,
        waitPad = WAIT_PAD_MS, waitMin = WAIT_MIN_MS, waitMax = WAIT_MAX_MS, choice = choice, log = log)

    /** 整段（16 kHz → 48 kHz）；[m] 为 null 或没模型时普通重采样。LavaSR 出错时退到 NovaSR，再退到普通重采样 */
    fun process(pcm16k: FloatArray, m: Models?, progress: (Float) -> Unit = {}): FloatArray {
        val order = listOfNotNull(m?.lava, m?.nova)
        for (model in order) {
            val r = runCatching { BweOffline.process(pcm16k, model, progress) }
            r.getOrNull()?.let { return it }
            val e = r.exceptionOrNull()
            if (e is InterruptedException) throw e
            L.e("高频补全（整段）：${if (model === m?.lava) "LavaSR" else "NovaSR"} 失败，降一级", e)
        }
        return BweOffline.process(pcm16k, null, progress)
    }
}
