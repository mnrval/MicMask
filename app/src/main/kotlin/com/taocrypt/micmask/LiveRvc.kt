package com.taocrypt.micmask

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import com.taocrypt.micmask.inject.OverrunGuard
import micmask.core.Fcpe
import micmask.core.FcpeMel
import com.taocrypt.micmask.OrtLoad.closeOwned
import micmask.core.BenchmarkSpeech
import micmask.core.CaptureWindow
import micmask.core.CpuPolicy
import micmask.core.Mel
import micmask.core.Resampler
import micmask.core.Rmvpe
import com.taocrypt.micmask.inject.MicInjector
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * 流式 RVC（48k 流式模型）。
 *
 * 每 0.3 s 一步：取最近 1.0 s 真麦 → HuBERT + RMVPE → 流式 net_g（只合成最后 0.35 s）
 * → 与上一块尾部 50 ms 交叉淡化 → 推回 shell 注入。
 * 两段流水线（特征线程 / 合成线程）并行，吞吐取两者较慢者。
 *
 * 模型：标准名 micmask_stream_d8.onnx（各音色文件为 <音色>_stream_d8.onnx），输入 phone[1,100,768] pitch[1,100] pitchf[1,100]，输出 [1,1,16800]@48k。
 */
class LiveRvc(private val open0: (String) -> Any?) {
    /** 相位锁定（重载生效）：合成器换成 PhaseLock 改写版 */
    @Volatile var phaseLock = false
    /** 响度跟随 0..1（RVC rms_mix_rate 取 1-x）：输出音量包络向原声靠 */
    @Volatile var rmsFollow = 0f
    /** 共振峰偏移（半音，-6..6）：音高不变，只移音色的共振峰 */
    @Volatile var formant = 0f
    /** 共振峰算法：[FORMANT_PSOLA]（默认，post() 里按基音同步重叠相加，只处理有声帧）/ [FORMANT_ENV]（实验：真包络 warp，
     *  见 core FormantEnvShifter；含清辅音，更耗 CPU，多 30 ms 算法延迟）。即时生效 */
    @Volatile var formantAlgo = FORMANT_PSOLA
    /** 包络算法的流式移相器：在 emit() 里对交叉淡化后的连续输出流处理（合成线程） */
    private val fenv = micmask.core.FormantEnvShifter(SR)
    private var fenvBuf = FloatArray(0)
    /** 包络算法当前带来的额外延迟（ms，旁路 = 0），perf() 报给 App 计入「延迟约」 */
    @Volatile private var fenvLatMs = 0
    private var fenvLogged = false
    /** AI 输入降噪 GTCRN 的超时自动旁路（采集线程计时，见 [OverrunGuard]）；输入降噪从关到开、或算法切回 AI 降噪时清零恢复 */
    val gtGuard = OverrunGuard.gtcrn()
    /** 输入/输出降噪；即时生效。输入降噪算法见 [denoiseAlgo]，输出降噪是 TorchGate 式谱门限（alpha.7） */
    @Volatile var denoiseIn = false
        set(v) { if (v && !field) gtGuard.rearm(); field = v }
    /** 输入降噪算法：[DN_GTCRN]（默认，2.1.4-alpha.15：GTCRN 在采集线程流式降噪，见 [LiveInputDenoise]）/ [DN_LIGHT]（轻量：TorchGate 谱门限，特征线程） */
    @Volatile var denoiseAlgo = DN_GTCRN
        set(v) { if (v == DN_GTCRN && field != DN_GTCRN) gtGuard.rearm(); field = v }
    /** GTCRN 混回原声的比例 0..1（默认 [DN_DRY_DEFAULT]）：保住擦音、少点「水声」 */
    @Volatile var denoiseDry = DN_DRY_DEFAULT
    /** GTCRN 模型加载 / 推理失败过：本引擎改用轻量算法 */
    @Volatile private var gtFailed = false
    private val gtIn = LiveInputDenoise { micmask.core.GtcrnOrt(env, micmask.core.GtcrnStream.readModel()) }
    private var gtNs = 0L
    @Volatile var denoiseOut = false
    private val tgIn = TorchGate(SR)
    private val tgOut = TorchGate(SR)
    /** 降噪后的输入窗口（只在特征线程里读写），与 history 同长同对齐 */
    private val dnHist = FloatArray(WIN48)
    /** [denoiseWindow] 的输入段 / 输出段（特征线程复用） */
    private var dnSeg = FloatArray(0)
    private var dnSegOut = FloatArray(0)
    /** 共振峰 PSOLA 的工作缓冲（合成线程复用，只增不减） */
    private var psSrc = FloatArray(0)
    private var psAcc = FloatArray(0)
    private var psWs = FloatArray(0)
    /** [emit] 留给下一块交叉淡化的尾巴（合成线程复用） */
    private var tailBuf = FloatArray(0)
    private var dnFresh = true
    /** 上次提交以来 history 前进的样本数（采集线程写，提交时带走） */
    private var sinceSub = 0
    @Volatile private var ph0Now = 0f
    private fun open(n: String): Any? {
        val f = open0(n)
        if (!phaseLock || f !is File || n == ModelStore.HUBERT || n == ModelStore.RMVPE || n == ModelStore.FCPE) return f
        // 只改写合成器 ONNX：检索索引（*_stream_index.bin）等非 .onnx 文件原样返回（以前每次启动都报 wire 6 并重读整文件）
        if (!f.name.endsWith(".onnx", ignoreCase = true)) return f
        return PhaseLock.prepare(f) ?: f
    }

    /** 音频进出：shell 进程里直接读写环形缓冲 */
    interface Io { fun pull(max: Int): ShortArray; fun push(pcm: ShortArray) }
    interface BufferedIo : Io {
        fun queuedInputSamples(): Int
        fun overwrittenInputSamples(): Long
        fun silencePaceCredit(blockSamples: Int): Int = 0
        fun firstSpeechOutputSamples(): Int? = null
        /** 输入排队上限（[RvcInputCap]）：保留积压最前面 keepHead 个，丢掉其后 drop 个，接缝淡出/淡入 fade 个；返回实际丢掉的样本数 */
        fun dropQueuedInput(keepHead: Int, drop: Int, fade: Int): Int = 0
        /** 输入积压处理（[RvcBacklog]，alpha.31）：保留积压最前面 keepHead 个，在其后压缩低于 thresholdDb 的句间静音，最多 want 个；返回实际去掉的样本数 */
        fun compressQueuedSilence(keepHead: Int, want: Int, thresholdDb: Float, fade: Int): Int = 0
    }
    @Volatile var io: Io? = null
    /**
     * 每块完成回调（第 6 轮，传音推理节点打点用；默认 null 不影响本机变声）：[inEnd] = 这块输入在「已拉取样本」计数里的终点，
     * [len] = 块长（样本），[tAvailNs]/[tStartNs]/[tEndNs] = 块凑齐 / 开始推理 / 输出推送完（System.nanoTime），[gated] = 静音块（没推理）。在合成线程回调
     */
    @Volatile var blockTrace: ((inEnd: Long, len: Int, tAvailNs: Long, tStartNs: Long, tEndNs: Long, gated: Boolean) -> Unit)? = null
    private var pulledTotal = 0L

    // 档位由选中的合成器决定：标准 LEN=35（每步 0.3 s）/ 省电 LEN=55（每步 0.5 s，延迟 +0.2 s，算力约省 40%）
    @Volatile var LEN = 35; private set
    /** after-211：手动档位但本音色没有该档块长的合成器（实测 OnePlus 选「高级 0.25s」却只有 b50，延迟 1.4 s）→ 界面状态行提示；空 = 无提示 */
    @Volatile var tierNote = ""; private set
    private fun updateTierNote() {
        val blk = (LEN - XF_FR) * 10
        tierNote = when {
            (tier == 1 || tier == 3) && blk > 300 -> "此音色缺标准档（0.3 s）模型，已按 0.5 s 块长运行，延迟偏高；可重新下载该音色"
            tier == 2 && blk <= 300 -> "此音色缺省电档（0.5 s）模型，已按标准档运行"
            else -> ""
        }
        if (tierNote.isNotEmpty()) L.w("live $tierNote")
    }
    /** 高级 0.25s：仍用标准档合成器，每步只前进 25 帧，丢掉输出最前面 CUT 帧（输出与窗口末端对齐，丢的是最旧的部分） */
    @Volatile var CUT = 0; private set
    /** 每块实际用到的输出帧数 = 块长 + 交叉淡化 */
    val OUT get() = LEN - CUT
    val BLOCK get() = OUT - XF_FR
    val BLOCK_S get() = BLOCK * UPP
    val XF get() = XF_FR * UPP
    /** 档位定下后通知 shell（预缓冲要跟着块长变） */
    var onConfig: ((blockMs: Int) -> Unit)? = null
    /** 最近一次测速的摘要（给 UI 显示） */
    @Volatile var benchSummary: String = ""; private set

    /** 测速结果缓存（按模型文件大小做键），下次启动直接用，不再逐个测 */
    var pickCache: File? = null
    private var loadComplete = false
    /** 上次特征模型测速（HuBERT+RMVPE+抽取），换音色时沿用 */
    @Volatile private var benchFeatMs = 0L

    /** 首句缓冲保护（PR #9，实验开关 ai_first_speech_guard，默认关；只在骁龙由 InjectorService 置 true） */
    @Volatile internal var protectFirstSpeech = false
    @Volatile private var firstSpeechBenchMs = 0L
    @Volatile private var awaitingSpeechAfterQuiet = true
    internal val firstSpeechReserveMs: Int get() =
        if (protectFirstSpeech && awaitingSpeechAfterQuiet && (firstSpeechBenchMs > 0 || lastLagMs > 0))
            (maxOf(firstSpeechBenchMs, lastLagMs) + 70L).coerceAtMost(BLOCK * 10L).toInt()
        else 0

    fun stats(): String = "特征 ${lastFeatMs}ms / 合成 ${lastSynMs}ms（预算 ${BLOCK * 10}ms）· 丢块 $dropped"


    companion object {
        /** mtknpu8 静音保温：静音开始后这么久内照常推理（输出静音），超过才真正跳过推理省电 */
        const val KEEP_WARM_MS = 10_000
        /** alpha.8：NPU HuBERT / 音高连续推理出错这么多次才本次改用 CPU（偶发一次只这一块走 CPU） */
        const val NPU_FAIL_MAX = 3
        const val VOC_STALL_MS = 1000L
        const val VOC_STALL_WINDOW_MS = 30_000L
        const val VOC_STALL_MAX = 2
        const val VOC_PARK_MS = 30_000L
        const val VOC_PARK_MAX_MS = 240_000L
        private val v1Checks = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        /** 热切换时等新音色 NPU 声码器准备好的上限（rt-overload）：已有 QNN 缓存时约 1 s，首次编译 5–9 s，日志见过 36 s；
         *  界面等热切换出声的超时是 60 s，留出加载合成器与试跑的时间，取 20 s。超时就先 ORT 出声，准备好再换上（原逻辑） */
        const val HOT_PREBUILD_WAIT_MS = 20_000L
        /** 2.1.4-alpha.2：perf() 里 wn/wdrop 统计的放行次数窗口 */
        const val W_ADM = 30
        const val FEAT_THREADS = 3
        const val SYN_THREADS = 4
        /** setVocoder 位域：低 2 位声码器、4 = HuBERT NPU、8 = 音高 FCPE（alpha.27）、16 = NEON 合并计算（PR #3 原为 8，合并时让给 FCPE） */
        const val FCPE_FLAG = 8
        /** 延迟高反馈 12-21：声码器设为 NPU 但 NPU 声码器不可用时，档位说明末尾的标记（延迟自检据此不把「换手机」排第一） */
        const val NPU_VOC_FAIL_NOTE = NpuVocFallback.NOTE
        /** 共振峰算法（formantAlgo）：0 = PSOLA（默认），1 = 真包络 warp（实验） */
        const val FORMANT_PSOLA = 0
        const val FORMANT_ENV = 1
        const val DN_GTCRN = 0
        const val DN_LIGHT = 1
        const val DN_DRY_DEFAULT = 0.25f
        fun denoiseLabel(algo: Int, dry: Float) = if (algo == DN_LIGHT) "轻量（谱门限）" else "GTCRN（保留原声 ${Math.round(dry * 100)}%）"
        fun formantAlgoLabel(a: Int) = if (a == FORMANT_ENV) "包络（实验）" else "PSOLA"
        /** MeanVC2 高频补全下发值（TX_LIVE_TUNE）的日志名 */
        fun bweModeLabel(m: Int) = when (m) { 0 -> "关"; 1 -> "自动"; 2 -> "LavaSR"; 3 -> "NovaSR"; else -> "未下发（旧版 App）" }
        const val FUSED_NEON_FLAG = 16
        val NETG_FILES = ModelStore.LIVE_NETG_ALL
        const val SR = 48000
        const val T = 100                 // 流式窗口帧数（10 ms/帧）

        const val UPP = SR / 100          // 480
        const val XF_FR = 5               // 交叉淡化帧数（50 ms），LEN = BLOCK + XF_FR
        const val WIN48 = (T * UPP) + 960 // 1.02 s @48k（让 HuBERT 正好出 50 帧）
        const val GATE_DB = -60f
        /** 手动门限上限：再高就会把正常音量的说话也当成静音（2604FRK1EC 设 -30 后 206 块静音 205） */
        const val GATE_MAX = -40f
        /** 门限拖尾：出现人声后至少再推理这么多块，避免句尾半块人声半块静音被整块吞掉（2410DPN6CC） */
        const val GATE_HOLD = 2
        /** 相位锁定模型多一个输入 ph0[1,1,1]；没有就原样。调用方负责 run 完关闭（这里的小张量随 GC 释放） */
        /** 每个线程一个直接内存张量（推理在合成线程里串行），改 buffer 即改值，不每块新建。
         *  按线程分开（2.1.1-alpha.10）：热切换音色时后台测速与合成线程同时跑，共用一个会互相改掉 ph0 */
        private val phLocal = ThreadLocal<Pair<FloatBuffer, OnnxTensor>>()
        fun withPh0(env: OrtEnvironment, s: OrtSession, m: Map<String, OnnxTensor>, ph: Float): Map<String, OnnxTensor> {
            if (PhaseLock.INPUT !in s.inputNames) return m
            val p = phLocal.get() ?: run {
                val b = java.nio.ByteBuffer.allocateDirect(4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
                (b to OnnxTensor.createTensor(env, b, longArrayOf(1, 1, 1))).also { phLocal.set(it) }
            }
            p.first.put(0, ph)
            return m + (PhaseLock.INPUT to p.second)
        }

        fun modelPresent(ctx: Context) = ModelStore.voices(ctx).isNotEmpty()
    }

    private val env = OrtEnvironment.getEnvironment()
    private var hubert: OrtSession? = null
    /** 音高会话：RMVPE（默认）或 FCPE（2.1.1-alpha.27，可选）；[kind] 0=RMVPE 1=FCPE。会话和种类放一起，热切换时一次换掉 */
    private class F0(val s: OrtSession, val kind: Int) { val name get() = if (kind == 1) "FCPE" else "RMVPE" }
    @Volatile private var f0: F0? = null
    /** 想用的音高算法（setVocoder 的第 4 位，值 8 = FCPE）；上次按它加载过的（FCPE 缺失 / 失败退回 RMVPE 时不反复重试） */
    @Volatile var f0Want = 0; private set
    @Volatile private var f0Tried = -1
    /** 上次测速里音高那一段的耗时（热切换算法时据此更新特征合计） */
    @Volatile private var f0Ms = 0L
    private val f0Tag get() = if (f0?.kind == 1) " f0=FCPE" else ""
    private var netG: OrtSession? = null
    /** 拆分声码器通路（ORT 前半图 + NEON fp16 或 NPU 跑 dec），owner = 它所属的整图会话 */
    private class VocPath(val owner: OrtSession, val pre: OrtSession, val split: NeonVocoder.Split, val desc: String, val kind: String,
                          val dec: (FloatArray, Int, FloatArray, FloatArray?) -> FloatArray, private val closeDec: () -> Unit,
                          val decoderPool: NeonVocoder.Dec? = null) : java.io.Closeable {
        override fun close() { runCatching { closeDec() }; runCatching { pre.closeOwned() } }
    }
    @Volatile private var voc: VocPath? = null
    /** alpha.8（ph-1645）：目标录音数（InjectorService 看门狗每 200 ms 报；-1 = 不知道）与最近一次开麦时刻，积压处理用 */
    @Volatile private var targetRec = -1
    @Volatile private var targetOpenNs = 0L
    fun noteTargetRec(rc: Int) { if (rc > 0 && targetRec == 0) targetOpenNs = System.nanoTime(); targetRec = rc }
    /** alpha.8：NPU 声码器单块卡顿（≥ [VOC_STALL_MS]）。[VOC_STALL_WINDOW_MS] 内 [VOC_STALL_MAX] 次 → 暂停 NPU（parkedVoc），改 ORT 整图，
     *  退避时间到了在下一块换回；再卡就退避加倍（30 s → 最多 240 s） */
    @Volatile private var parkedVoc: VocPath? = null
    private var parkUntilNs = 0L
    private var parkBackoffMs = VOC_PARK_MS
    private val vocStalls = ArrayDeque<Long>()
    @Volatile private var lastPreMs = 0L
    @Volatile private var lastDecMs = 0L
    private val stPre = ArrayList<Long>(); private val stDec = ArrayList<Long>()
    /** 内容特征维度：v2=768（hubert 第 12 层 feat），v1=256（第 9 层 + final_proj，hubert_dyn8.onnx 新版的 feat9 输出） */
    @Volatile private var emb = 768

    /** 按合成器的 ONNX 元数据（转换器写入 key=micmask 的 JSON）判断特征维度；旧模型没有元数据时看 phone 输入的形状 */
    private fun embOf(s: OrtSession): Int {
        for (k in listOf("micmask", "metadata")) runCatching {   // metadata = w-okada 导出的元数据
            val j = s.metadata.customMetadata[k]
            if (!j.isNullOrBlank()) { val e = org.json.JSONObject(j).optInt("embChannels", 0); if (e == 256 || e == 768) return e }
        }
        runCatching {
            val d = ((s.inputInfo["phone"]?.info ?: s.inputInfo["feats"]?.info) as? TensorInfo)?.shape?.getOrNull(2)?.toInt() ?: 0
            if (d == 256 || d == 768) return d
        }
        return 768
    }
    // ---- 兼容模式：w-okada 导出的整段模型（feats/p_len/pitch/pitchf/sid → 模型采样率整段波形）
    /** 每块取最后 compatFrames 帧、重采样到 48k；手动标准档 35 帧，其余 55 帧（整段推理慢，留余量） */
    private val compatFrames get() = if (tier == 1 || tier == 3) 35 else 55
    private class Compat(val sr: Int, val hop: Int, val up: Int, val dn: Int, val h: FloatArray) {
        /** 多相 FIR 重采样 sr→48k（与 convert_rvc.py 同一设计：UP*24 抽头 Kaiser-sinc） */
        fun to48k(x: FloatArray): FloatArray {
            if (up == dn) return x
            val taps = h.size; val off = (taps - 1) / 2
            val n = (x.size.toLong() * up / dn).toInt(); val y = FloatArray(n)
            for (m in 0 until n) {
                val pos = m.toLong() * dn + off
                var k = maxOf(0L, Math.floorDiv(pos - taps + 1 + up - 1, up.toLong())).toInt()
                val k1 = minOf((x.size - 1).toLong(), Math.floorDiv(pos, up.toLong())).toInt()
                var acc = 0f
                while (k <= k1) { acc += x[k] * h[(pos - k.toLong() * up).toInt()]; k++ }
                y[m] = acc
            }
            return y
        }
    }
    private val compatInfo = java.util.WeakHashMap<OrtSession, Compat?>()
    private fun compatOf(s: OrtSession): Compat? = synchronized(compatInfo) {
        if (compatInfo.containsKey(s)) return compatInfo[s]
        val c = if ("feats" in s.inputInfo && "p_len" in s.inputInfo) {
            val m = runCatching { org.json.JSONObject(s.metadata.customMetadata["metadata"] ?: "{}") }.getOrNull()
            val sr = m?.optInt("samplingRate", 40000)?.takeIf { it > 0 } ?: 40000
            var g = 48000; var b = sr; while (b != 0) { val t = g % b; g = b; b = t }
            val up = 48000 / g; val dn = sr / g
            val taps = up * 24; val fc = 0.5 / maxOf(up, dn) * 0.92
            fun i0(x: Double): Double { var a = 1.0; var t = 1.0; for (k in 1..40) { t *= (x / (2 * k)) * (x / (2 * k)); a += t }; return a }
            val h = FloatArray(taps) { j ->
                val n = j - (taps - 1) / 2.0
                val sinc = if (n == 0.0) 1.0 else kotlin.math.sin(PI * 2 * fc * n) / (PI * 2 * fc * n)
                val r = 2.0 * j / (taps - 1) - 1
                (2 * fc * sinc * i0(8.0 * sqrt(maxOf(0.0, 1 - r * r))) / i0(8.0) * up).toFloat()
            }
            L.i("live 兼容模式模型：${sr}Hz → 48k（${up}/${dn}），每块取 $compatFrames 帧")
            Compat(sr, sr / 100, up, dn, h)
        } else null
        compatInfo[s] = c
        c
    }

    private fun featOut() = if (emb == 256) "feat9" else "feat"
    /** v1 音色要新版 hubert（带 feat9 输出），旧文件没有就报错让用户更新基础模型 */
    private fun checkHubert() {
        val h = hubert ?: return
        if (emb == 256 && "feat9" !in h.outputNames)
            throw IllegalStateException("该音色是 RVC v1 模型，需要新版基础模型（hubert）。请在「模型」页重新下载该音色（会自动更新基础模型）")
    }

    @Volatile var semis: Float = 0f

    // ---- 高级（实时变声页「高级」可调）
    /** 0=自动（测速选）1=标准 2=省电 3=高级 0.25s（标准档模型每 0.25 s 推一次，只手动选） */
    @Volatile var tier = 0
    /** mtknpu8 静音保温开关（高级设置，默认开）与连续静音块计数（只在 featExec 线程里读写） */
    @Volatile var keepWarm = true
    /** mtknpu8：本次是自动档按 NPU 余量自己选的 0.25s（[RvcAutoCut]） */
    @Volatile private var autoCut = false
    private var quietRun = 0

    /** 静音门限 dBFS：块响度低于它跳过推理 */
    @Volatile var gateDb = GATE_DB
    /** 声纹门限（可选，默认关）：叠加在静音门限之后，不像本人的块按静音处理。模型由 open0 按名取（shell 侧 TX_LIVE_MODELS 送来） */
    val spk = SpeakerGate { open0(SpeakerEmbedder.MODEL) as? File }
    /** 开关 / 阈值 / 录入的声纹嵌入；即时生效 */
    fun voiceprint(on: Boolean, thr: Float, emb: FloatArray?) = spk.configure(on, thr, emb)
    /** 声纹聚焦（Alkove，可选，默认关；只在 shell 进程由 InjectorService 设置）：pumpLoop 里 io.pull 之后、其它处理之前 */
    @Volatile var focus: AlkoveFocus? = null
    @Volatile var featThreads = FEAT_THREADS
    @Volatile var synThreads = SYN_THREADS
    /** 无设备实测配置时沿用系统调度的线程预算；手动线程配置照用。 */
    @Volatile private var effF = FEAT_THREADS
    @Volatile private var effS = SYN_THREADS
    /** true = 特征与合成串行（下一块的特征等上一块合成完再开始），吞吐看两段之和 */
    @Volatile var serial = false; private set
    /** 无测速配置时「推理绑大核」选的大核（空 = 不绑，系统调度）；引擎首次 configure 时定，之后同一引擎不变 */
    @Volatile private var pinCores: List<Int> = emptyList()
    /** effThreads 定下的基础串行（绑大核且默认线程超过「大核数 + 1」时为 true，alpha.27 行为）；运行时恢复调度时回到它 */
    @Volatile private var baseSerial = false
    /** 本引擎的默认绑核决定（键 = 当时的 pinBig） */
    private var pinPlan: Pair<Boolean, RvcDefaultPin.Plan>? = null
    /**
     * alpha.31 调度方式（[RvcSched]）：true = PR #3 调度（天玑默认），false = 27 版调度（骁龙等默认，c29129b 行为）。
     * 由注入服务在建引擎时按设置「调度方式」与平台定；同一引擎不变（改设置会重建引擎）
     */
    @Volatile var schedPr3 = CpuPin.mediaTek
    /** 输入积压处理（[RvcBacklog]）：关 / 1.5 块 / 3 块（静音优先）。即时生效 */
    @Volatile var backlogMode = RvcBacklog.OFF
    /** NPU 声码器校验灰区（15–20 dB）退 NEON fp16（rt-overload [RvcNpuGrey]）：关 = alpha.27 行为（不进灰区判断）。下次加载 / 热切换生效 */
    @Volatile var npuGreyNeon = true
    private val adaptiveCpu get() = schedPr3 || profile != null
    @Volatile private var lastInputOverloadNs = 0L
    private var scheduleTrial = RvcScheduleTrial()
    private var backendTrial: RvcScheduleTrial? = RvcScheduleTrial()
    @Volatile private var useResidentOrt = false
    private val affinity = CpuPin()
    @Volatile private var profile: RvcProfile? = null
    @Volatile private var measuredStartRejected = false
    private var quick: RvcQuick? = null
    var onProfileFailure: ((String) -> Unit)? = null
    private val health = RvcProfileHealth()

    private fun resetRuntimeSchedule() {
        lastInputOverloadNs = 0L
        scheduleTrial = RvcScheduleTrial()
        backendTrial = RvcScheduleTrial()
        useResidentOrt = false
        voc?.decoderPool?.separateTrial = false
        serial = profile?.serial ?: baseSerial
    }

    private fun expireRuntimeTrial(blockMs: Int) {
        val now = System.nanoTime() / 1_000_000L
        if (backendTrial?.expire(now, blockMs) != null) {
            useResidentOrt = false; backendTrial = null; bindHintPools()
            voc?.decoderPool?.separateTrial = false
            L.i("RVC_BACKEND_TRIAL action=RESTORE active=NEON fused=${voc?.decoderPool?.fusedLayout} reason=insufficient-contiguous-blocks")
        }
        if (scheduleTrial.expire(now, blockMs) != null) {
            serial = false
            L.i("RVC_SCHEDULE action=RESTORE_PARALLEL reason=insufficient-contiguous-blocks")
        }
    }

    private fun observeRuntimeSchedule(id: Long, finishedNs: Long, blockMs: Int, serialBlock: Boolean) {
        if (!adaptiveCpu || !running || profile != null || offlineMode || replay != null || shifting ||
            blockMs != BLOCK * 10) return
        val source = io as? BufferedIo ?: return
        if (!noB50Logged && (blockMs == 300 || tierTrial.testing)) {
            val lost = source.overwrittenInputSamples() + capDroppedSamples
            val decision = synchronized(trouble) {
                if (!running || shifting) return
                tierTrial.observe(id, finishedNs, blockMs, lost)?.also {
                    if (!it.keep && !RvcTierOverload.hold(it.reason, trialEvidence)) { noB50Logged = true; shifting = true }
                }
            }
            if (decision != null) {
                val after = decision.after
                val evidence = trialEvidence
                trialEvidence = null
                // after-211：试用期间连续说话不够（证据不足），但原档在试用前已持续超预算 → 不撤回，保留大块长
                val hold = !decision.keep && RvcTierOverload.hold(decision.reason, evidence)
                val action = if (decision.keep || hold) "KEEP" else "REQUEST_RESTORE"
                val reason = if (hold) "${RvcTierOverload.REASON} trialReason=${decision.reason}" else decision.reason
                L.i("RVC_TIER_TRIAL action=$action reason=$reason " +
                    "standardAudioMsPerSecond=${decision.before.audioMsPerSecond} trialAudioMsPerSecond=${after?.audioMsPerSecond} " +
                    "standardLostMsPerSecond=${decision.before.lostMsPerSecond} trialLostMsPerSecond=${after?.lostMsPerSecond}" +
                    (evidence?.let { " ${it.line()}" } ?: ""))
                if (hold && evidence != null) L.w("live 大块长试用期间连续说话不够（证据不足），但原档 ${evidence.blockMs}ms 试用前已持续超预算" +
                    "（最近 ${evidence.samples} 块推理中 ${evidence.overBudget} 块超预算，关键路径中位 ${evidence.workP50}ms，近 60 s 断流/丢块 ${evidence.troubles} 次）→ 保留大块长，不切回原档")
                if (decision.keep || hold) { discardStandard(); rememberKept() } else changeTier("大块长未改善持续产出", restore = true)
            }
            if (tierTrial.testing || decision != null) return
        }
        if (!atLastRvcTier(tier, blockMs, noB50Logged)) return
        val signal = lastInputOverloadNs
        val pressure = signal != 0L && finishedNs - signal in 0L..6_000_000L * blockMs
        val backend = backendTrial
        val decoder = voc?.decoderPool
        val layoutTrial = decoder?.takeIf { vocoder == 2 && it.canTrySeparate }
        if (backend != null && (vocoder == 0 || layoutTrial != null) && voc?.kind == "NEON" && !serial && !serialBlock && !scheduleTrial.testing) {
            val synthPressure = pressure && lastSynMs > blockMs && lastSynMs >= lastFeatMs
            val inTrial = layoutTrial?.separateTrial ?: useResidentOrt
            val result = backend.observe(id, finishedNs / 1_000_000L, blockMs, inTrial,
                source.overwrittenInputSamples() + capDroppedSamples, synthPressure)
            if (result != null) {
                val candidate = result.action != RvcScheduleTrial.Action.RESTORE
                if (layoutTrial != null) layoutTrial.separateTrial = candidate else {
                    useResidentOrt = candidate
                    bindHintPools()
                }
                if (!candidate) backendTrial = null
                L.i("RVC_BACKEND_TRIAL action=${result.action} active=${if (useResidentOrt) "ORT" else "NEON"} " +
                    "candidate=${if (layoutTrial != null) "NEON_SEPARATE" else "ORT"} fused=${!useResidentOrt && decoder?.fusedLayout == true} " +
                    "baselineIntervalMs=${result.baselineMs} candidateIntervalMs=${result.observedMs} reason=${result.reason}")
            }
            if (synthPressure || inTrial || result != null) return
        }
        if (effF <= 1 || effS <= 1) return
        val result = scheduleTrial.observe(id, finishedNs / 1_000_000L, blockMs, serialBlock,
            source.overwrittenInputSamples() + capDroppedSamples, pressure) ?: return
        serial = result.action != RvcScheduleTrial.Action.RESTORE
        val action = when (result.action) {
            RvcScheduleTrial.Action.TRY -> "TRY_SERIAL"
            RvcScheduleTrial.Action.KEEP -> "KEEP_SERIAL"
            RvcScheduleTrial.Action.RESTORE -> "RESTORE_PARALLEL"
        }
        val measured = result.observedMs.takeIf { it > 0 }?.toString() ?: "unmeasured"
        L.i("RVC_SCHEDULE action=$action reason=${result.reason} block=$id blockMs=$blockMs threads=$effF/$effS " +
            "parallelIntervalMs=${result.baselineMs} serialIntervalMs=$measured sessionOnly=true")
    }

    private fun sessionOptions(threads: Int, feature: Boolean = false) = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        setIntraOpNumThreads(threads)
        setInterOpNumThreads(1)
        // Each graph owns a pool. Leave spinning within Run enabled, but release idle workers after it returns.
        if (adaptiveCpu) addConfigEntry("session.force_spinning_stop", "1")
        affinity.ortWorkers(feature, threads)?.let { addConfigEntry("session.intra_op_thread_affinities", it) }
    }

    fun configureTrial(config: RvcProfile) {
        check(!running && netG == null && hubert == null && f0 == null) { "配置改变需要新建推理引擎" }
        require(config.model in NETG_FILES && config.backend in setOf("ORT", "NEON"))
        require(config.blockMs in setOf(250, 300, 500) && config.featThreads >= 1 && config.synThreads >= 1)
        profile = config
        // Compatibility models use the selected block size when cropping their full-length output.
        tier = when (config.blockMs) { 250 -> 3; 300 -> 1; else -> 2 }
        setVocoder((if (config.backend == "NEON") 2 else 1) or (if (fusedNeon) FUSED_NEON_FLAG else 0) or (if (f0Want == 1) FCPE_FLAG else 0))
    }

    fun quickTrial(): RvcQuick {
        check(profile != null && affinity.verified()) { "未核实实际线程亲和性：${affinity.report()}" }
        return checkNotNull(quick) { "候选尚未加载" }
    }

    /** Pure reads on the mixer thread. Pool affinity and the cached device/model identity were checked at load. */
    internal fun measuredStartupHoldMs(blockMs: Int): Int {
        val p = profile ?: return 0
        if (!running || measuredStartRejected || !adaptiveCpu || p.blockMs != blockMs || blockMs != BLOCK * 10 ||
            p.model != curName || p.backend != (voc?.kind ?: "ORT") || p.featThreads != effF ||
            p.synThreads != effS || p.serial != serial) return 0
        return p.startupHoldMs ?: 0
    }

    internal fun rejectMeasuredStart() { measuredStartRejected = true }

    private fun effThreads() {
        baseSerial = false
        profile?.let { effF = it.featThreads; effS = it.synThreads; serial = it.serial; return }
        effF = featThreads; effS = synThreads; serial = false
        if (pinCores.isNotEmpty()) {
            val n = pinCores.size
            val t = RvcDefaultPin.threads(featThreads, synThreads, FEAT_THREADS, SYN_THREADS, n)
            effF = t.feat; effS = t.syn; serial = t.serial; baseSerial = t.serial
            L.i(when {
                t.serial -> "线程 $featThreads/$synThreads 超过大核数 $n → 串行推理，特征/合成各用 $n 线程（绑大核，避免抢核）"
                t.feat != featThreads || t.syn != synThreads -> "线程：手动设置 $featThreads/$synThreads 超过大核数 $n（两段并行合计 ${featThreads + synThreads} 线程会抢核），降为 $effF/$effS 并行（绑大核）"
                else -> "线程：$featThreads/$synThreads 并行（绑大核，大核 $n 个）"
            })
            return
        }
        val topology = CpuPin.topology()
        val cores = topology.allowed.size.takeIf { it > 0 } ?: Runtime.getRuntime().availableProcessors()
        if (featThreads != FEAT_THREADS || synThreads != SYN_THREADS) {
            L.i("线程：手动设置 $featThreads/$synThreads，照用（不自适应）")
            if (featThreads + synThreads > cores) L.w("手动并行线程 $featThreads/$synThreads 合计超过可用 CPU $cores，建议用同段人声流水线测速比较线程组合")
            return
        }
        val n = CpuPin.bigCores(topology).size
        // 未绑大核：大核可区分时以「大核 + 1」为两段合计上限；全是性能核 / 不可区分时以核心数为上限
        val budget = if (n in 2 until cores) n + 1 else cores
        val (f, sy) = when {
            budget >= 7 -> FEAT_THREADS to SYN_THREADS
            budget == 6 -> 3 to 3
            budget == 5 -> 2 to 3
            budget == 4 -> 2 to 2
            budget == 3 -> 1 to 2
            else -> 1 to 1
        }
        effF = f; effS = sy
        L.i("线程自适应：默认 $featThreads/$synThreads，核心 $cores（大核 ${if (n in 2 until cores) "$n 个" else "不可区分"}），未绑大核 → 特征/合成 $f/$sy 并行" +
            if (f != featThreads || sy != synThreads) "（两段合计 ≤ ${budget}，避免挤到小核）" else "（不变）")
    }
    /** ADPF（PerformanceHint）：shell 侧由 InjectorService 设 Context 提供者；没设或系统不支持就不用 */
    @Volatile var hintCtx: (() -> Context?)? = null
    private val hint = PerfHint { hintCtx?.invoke() }
    private data class HintPools(val ort: List<Int> = emptyList(), val split: List<Int> = emptyList())
    private var hintPools = HintPools()
    private fun tracksHintPools() = hintCtx != null && android.os.Build.VERSION.SDK_INT >= 31
    // Resolve the active and fallback graphs before handing either one to the synthesis executor.
    private fun snapshotHintPools(graph: OrtSession, split: VocPath?, feature: OrtSession? = hubert): HintPools {
        if (!tracksHintPools()) return HintPools()
        return HintPools(affinity.helperTids(feature, f0?.s, graph),
            if (split == null) emptyList() else affinity.helperTids(feature, f0?.s, split.pre, split.decoderPool))
    }
    private fun activeHintHelpers() = if (voc == null || useResidentOrt) hintPools.ort else hintPools.split
    private fun bindHintPools(pools: HintPools = hintPools) {
        hintPools = pools
        hint.update(affinity.stageTids, activeHintHelpers(), RvcAdpf.targetNs(BLOCK * 10, adpfTight))
    }
    /** 声纹门限判为他人时的输出增益（渐变），只在合成线程读写 */
    private var outGain = 1f
    private val attenGain = Math.pow(10.0, SpeakerGate.ATTEN_DB / 20.0).toFloat()
    /** 把 y 的增益从上一块的 [outGain] 渐变到 [g]（前 100 ms 线性），合成线程里调用 */
    private fun applyGain(y: FloatArray, g: Float) {
        val g0 = outGain
        if (g0 == 1f && g == 1f) return
        val ramp = minOf(y.size, SR / 10)
        for (i in y.indices) y[i] *= if (i < ramp) g0 + (g - g0) * (i + 1) / ramp else g
        outGain = g
    }
    /** 检索混合比例（RVC index_rate）；0 = 不用。音色带 <音色>_stream_index.bin 才生效 */
    @Volatile var indexRate = 0.3f
    /** 无声段保护（RVC protect，2.1.1-alpha.27）：检索开启时，清音帧（f0=0）按此比例保留检索后特征、其余用原特征；0.5 = 关闭。即时生效 */
    @Volatile var protect = 0.33f
    @Volatile private var index: micmask.core.FaissIvfIndex? = null
    private fun loadIndex(dim: Int) = (open(ModelStore.LIVE_INDEX) as? File)?.let { file ->
        runCatching { micmask.core.FaissIvfIndex.load(file, dim) }
            .onFailure { L.w("live 检索索引已跳过：${it.message}") }.getOrNull()
    }
    @Volatile private var hubNpuNote = ""
    /** 推理绑大核（ai_pin，默认开）：无测速配置的非天玑机型按 alpha.27 绑大核；测速时允许比较较快核心 / 分阶段绑核 */
    @Volatile var pinBig = true
    /** 声码器：0=自动（本机实测选最快：ORT 整图 / NEON fp16 / NPU）1=ORT 整图 2=NEON fp16（支持就用）3=骁龙 NPU（可用就用） */
    @Volatile var vocoder = 0; private set
    /** 返回 true = 变了，要重新加载 */
    /** HuBERT 也尝试上 NPU（setVocoder 的第 3 位，值 4） */
    @Volatile var hubWant = false; private set
    /** 最近一次测速选出的配置「声码器;HuBERT 是否 NPU」，性能测试据此自动采用 */
    @Volatile var benchCfg = ""
    /** 本次加载里有拆分声码器通路试跑/准备出错（区别于「测了但不更快」） */
    @Volatile var vocTrialFailed = false
    @Volatile private var fusedNeon = false
    fun setVocoder(v: Int): Boolean {
        val backend = v and 3
        val hubNpu = v and 4 != 0
        val fused = rvcCanUseNeon(backend) && (v and FUSED_NEON_FLAG) != 0
        val changed = backend != vocoder || hubNpu != hubWant || fused != fusedNeon
        vocoder = backend; hubWant = hubNpu; fusedNeon = fused
        // 第 4 位（值 8 = FCPE_FLAG）= 音高用 FCPE。只换音高会话（后台加载、在特征线程上换），不重载 HuBERT / 合成器
        setPitch(v and FCPE_FLAG != 0)
        return changed
    }
    /** 音高算法（alpha.27）：与声码器/测速配置无关，变声中热切换 */
    fun setPitch(fcpe: Boolean) {
        val fk = if (fcpe) 1 else 0
        // a16fix：引擎正在 release 时只记下想要的算法，不再起热切换（新引擎按 f0Want 加载）
        if (fk != f0Want) { f0Want = fk; if (f0 != null && !retiring) swapF0Async() }
    }
    /**
     * a16fix（ph-2017 20:14:26 推理加载卡住 30 s）：release 开始时置位。之后音高热切换不再起；已经在路上的热切换
     * 在特征线程上看到它就只关掉自己建的会话。以前 release 与热切换的特征线程任务并发：release 关 f0 会话时特征线程
     * 可能正用它测速（或两边各关一次），live-feat 卡在原生调用里，featExec.awaitTermination 永远等不到（推断，见 work/a16fix/NOTES.md）。
     */
    @Volatile private var retiring = false
    /** 正在后台建音高会话的热切换线程（release / load 前先等它们结束，见 [quiesceF0Swap]；连切几次可能不止一个） */
    private val f0Swaps = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    /** live-feat 工作线程（release 等它退出超时时记状态 / 栈顶） */
    @Volatile private var featThread: Thread? = null

    /** 等在路上的音高热切换做完（建会话的线程 join + 特征线程上它投的任务跑完）；返回等待毫秒。不能在 live-feat 上调 */
    private fun quiesceF0Swap(): Long {
        if (f0Swaps.isEmpty()) return 0L
        val t0 = System.nanoTime()
        for (th in f0Swaps) { awaitNativeWork { th.join() }; f0Swaps.remove(th) }
        if (!featExec.isShutdown) runCatching { featExec.measure {} }
        return (System.nanoTime() - t0) / 1_000_000
    }
    /** 取 QNN 库目录（只在注入进程里设置；返回 null = 不用 NPU） */
    @Volatile var qnnDirProvider: (() -> File?)? = null
    /** 应用调参；返回 true 表示要重新加载模型才生效（档位/线程变了） */
    /** 只改静音门限（有测速配置时用：档位 / 线程归配置管，门限即时生效） */
    fun setGate(gate: Float) { gateDb = gate.coerceIn(-80f, GATE_MAX) }
    fun tune(t: Int, gate: Float, fth: Int, sth: Int): Boolean {
        gateDb = gate.coerceIn(-80f, GATE_MAX)
        val nt = t.coerceIn(0, 3); val nf = fth.coerceIn(1, 8); val ns = sth.coerceIn(1, 8)
        val changed = nt != tier || nf != featThreads || ns != synThreads
        tier = nt; featThreads = nf; synThreads = ns
        return changed
    }
    @Volatile private var running = false
    private var pump: Thread? = null
    private val featExec = Executors.newSingleThreadExecutor { r -> Thread({
        boost(); affinity.featureWorker { r.run() }
    }, "live-feat").also { featThread = it } }
    private val synExec = Executors.newSingleThreadExecutor { r -> Thread({ boost(); affinity.synthWorker { r.run() } }, "live-syn") }
    private fun <T> java.util.concurrent.ExecutorService.measure(work: () -> T): T {
        val task = submit(java.util.concurrent.Callable(work))
        return awaitNativeWork { task.get() }
    }
    private fun boost() { runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }.onFailure { runCatching { android.os.Process.setThreadPriority(-10) } } }
    private val blockOrder = RvcBlockOrder()

    @Volatile var lastFeatMs = 0L; private set
    @Volatile var lastSynMs = 0L; private set
    @Volatile var dropped = 0L; private set
    /** 输入排队上限丢掉的块数 / 样本数（本次运行累计，[RvcInputCap]）；样本数也算进各试跑的「丢失」 */
    @Volatile private var capDrops = 0L
    @Volatile private var capDroppedSamples = 0L
    /** alpha.31 积压处理：压缩掉的句间静音样本数（本次运行累计；不算丢块）与本窗口毫秒；说话段丢弃仍记在 capDrops / capDroppedSamples */
    @Volatile private var silenceTrimmedSamples = 0L
    private var stSilMs = 0L
    /** 27 版调度：在途已满丢掉的块（alpha.27「丢块」，说话段也会丢；静音块被丢不计） */
    @Volatile private var admitDrops = 0L
    /** 本次 start() 的时刻（输入上限的开局宽限用；startT 会在换档 / 热切换时重置，这个不会） */
    @Volatile private var runStartNs = 0L
    /** 每 20 块汇总：块凑齐时的录音积压（ms）、拉取等在途名额的时间（ms）、本窗口里上限丢弃的块数与毫秒、含输入排队的延迟 */
    private val stQueue = ArrayList<Long>(); private val stWait = ArrayList<Long>(); private val stLagIn = ArrayList<Long>()
    private var stCapDrops = 0L; private var stCapMs = 0L
    /** ADPF 目标：true = 块长 × 60%（默认，[RvcAdpf]），false = 整块（alpha.27/28 行为）。高级里的开关，即时生效 */
    @Volatile var adpfTight = true
    /** 最近一块从就绪到输出队列写入的时间，静音块按它延后送出 */
    @Volatile private var lastLagMs = 0L
    /** 最近一块从收齐输入到写入输出队列的毫秒数，传音推理节点上报用。 */
    val lagMs: Long get() = lastLagMs
    private var blkSeq = 0L
    private var gated = 0L
    /** 拖尾剩余块数（只在 featExec 单线程里读写） */
    private val speechGate = RvcSpeechGate(SR / 200, GATE_HOLD)
    private val stFeat = ArrayList<Long>(); private val stSyn = ArrayList<Long>(); private val stLag = ArrayList<Long>()
    private var pulls = 0; private var pullSamples = 0L; private var pullGapMax = 0L; private var lastPullT = 0L; private var pumpStatT = 0L

    private fun pct(a: List<Long>, p: Double): Long = RvcReplayClock.percentile(a, p)

    // 状态行用的滚动窗口（最近 30 块），和日志汇总（每 20 块清空）分开
    private val wWork = ArrayDeque<Long>()
    private val wFeat = ArrayDeque<Long>(); private val wSyn = ArrayDeque<Long>(); private val wLag = ArrayDeque<Long>()
    private var nBlocks = 0L; private var nOver = 0L
    @Volatile private var lastOverWarn = 0L
    /** 给 UI 状态行：blk 块长 / feat syn lag 中位 / fp95 sp95 lp95 / over 超预算块 / n 推理块 / drop 丢块 / gated 静音块（键:值;） */
    @Synchronized fun perf(): String {
        mv2?.takeIf { it.loaded }?.let { return it.perf() }
        if (wLag.isEmpty()) return "blk:${BLOCK * 10};n:0;gated:$gated;drop:$dropped"
        return "blk:${BLOCK * 10};feat:${pct(wFeat.toList(), .5)};syn:${pct(wSyn.toList(), .5)};lag:${pct(wLag.toList(), .5)};" +
            "fp95:${pct(wFeat.toList(), .95)};sp95:${pct(wSyn.toList(), .95)};lp95:${pct(wLag.toList(), .95)};work:${pct(wWork.toList(), .5)};over:$nOver;n:$nBlocks;drop:$dropped;gated:$gated" +
            // 2.1.4-alpha.2：27 版调度最近 30 次放行中处理 / 在途满丢弃的块数（App 据此修正实时率：丢块说明已饱和）
            ";wn:${wAdm.count { !it }};wdrop:${wAdm.count { it }}" +
            // 共振峰「包络（实验）」的算法延迟（旁路时 0，不报）
            (if (fenvLatMs > 0) ";fmLat:$fenvLatMs" else "")
    }
    /** 2.1.4-alpha.2：27 版调度最近 [W_ADM] 次放行结果（false = 处理，true = 在途满丢弃）；PR #3 调度只有 false */
    private val wAdm = ArrayDeque<Boolean>()
    private fun noteAdmit(drop: Boolean) { wAdm.addLast(drop); while (wAdm.size > W_ADM) wAdm.removeFirst() }

    // ---- 2.1.4-alpha.2（快手隔字吞 F1）：目标录音窗口小结，由注入服务在目标开麦 / 停录时调用
    private val twFeat = ArrayList<Long>(); private val twSyn = ArrayList<Long>()
    private var twOn = false; private var twDrop0 = 0L; private var twGated0 = 0L; private var twN = 0L
    /** 27 版调度（true）还是 PR #3 调度 / 有测速配置（false） */
    val sched27: Boolean get() = !adaptiveCpu
    @Synchronized fun targetWindowBegin() { twFeat.clear(); twSyn.clear(); twOn = true; twDrop0 = dropped; twGated0 = gated; twN = 0 }
    /** [推理块, 丢块, 静音块, 特征 p50, 合成 p50, 块长 ms]；没开窗口为 null */
    @Synchronized fun targetWindowEnd(): LongArray? {
        if (!twOn) return null
        twOn = false
        return longArrayOf(twN, (dropped - twDrop0).coerceAtLeast(0), (gated - twGated0).coerceAtLeast(0),
            if (twFeat.isEmpty()) -1 else pct(twFeat, .5), if (twSyn.isEmpty()) -1 else pct(twSyn, .5), BLOCK * 10L)
    }
    /** 27 版调度（alpha.27 phone15）：偶发尖峰多容 1 块在途的次数 */
    @Volatile private var spikeTolerated = 0L
    /** 27 版调度：稳态余量（最近 ≥8 块特征 / 合成中位数都 ≤ 块长 75%，alpha.27 steadyHeadroom 原样） */
    @Synchronized private fun steadyHeadroom(): Boolean =
        Rvc27Admit.headroom(pct(wFeat.toList(), .5), pct(wSyn.toList(), .5), wLag.size, BLOCK * 10)
    @Synchronized private fun record(feat: Long, syn: Long, lag: Long, blockMs: Int, work: Long, lagIn: Long = lag) {
        wWork.addLast(work); wFeat.addLast(feat); wSyn.addLast(syn); wLag.addLast(lag)
        while (wLag.size > 30) { wWork.removeFirst(); wFeat.removeFirst(); wSyn.removeFirst(); wLag.removeFirst() }
        noteAdmit(false)
        if (twOn) { twN++; if (twFeat.size < 4000) { twFeat.add(feat); twSyn.add(syn) } }
        nBlocks++; if (work > blockMs) nOver++
        if (replay == null) tierOverload.block(System.nanoTime() / 1_000_000L, blockMs, work)
        stFeat.add(feat); stSyn.add(syn); stLag.add(lag); stLagIn.add(lagIn)
        if (stLag.size >= 20) {
            L.i("live 汇总(20块) 特征 p50=${pct(stFeat, .5)} p95=${pct(stFeat, .95)} max=${stFeat.max()}ms | 合成 p50=${pct(stSyn, .5)} p95=${pct(stSyn, .95)} max=${stSyn.max()}ms | " +
                "就绪到推送 p50=${pct(stLag, .5)} p95=${pct(stLag, .95)}ms | 预算 ${BLOCK * 10}ms | 丢块累计 $dropped 静音块累计 $gated" +
                (if (spk.active) " 声纹压低累计 ${spk.blocked}" else "") +
                (if (stDec.isNotEmpty()) " | 声码器 ${voc?.kind ?: "?"} 前半图 p50=${pct(stPre, .5)} 声码器 p50=${pct(stDec, .5)} p95=${pct(stDec, .95)} max=${stDec.max()}ms" else " | 声码器 ORT 整图") +
                // rt-overload：实际后端、输入排队与上限丢弃、含输入排队的延迟、大核频率、ADPF 目标
                " | 后端 ${rvcBackendLabel(voc?.kind, useResidentOrt, curName)}" +
                (if (stQueue.isNotEmpty()) " | 输入排队 p50=${pct(stQueue, .5)} p95=${pct(stQueue, .95)} max=${stQueue.max()}ms 等名额 max=${stWait.max()}ms" else "") +
                // alpha.31：积压处理分开记「静音压缩」与「说话段丢弃」；27 版调度另记在途满丢块
                " 积压处理 ${RvcBacklog.label(backlogMode)}：静音压缩 ${stSilMs}ms（累计 ${silenceTrimmedSamples * 1000 / SR}ms）说话段丢弃 ${stCapDrops} 块/${stCapMs}ms" +
                "（累计 $capDrops 块/${capDroppedSamples * 1000 / SR}ms，说话段丢弃样本 $capDroppedSamples，上限 ${if (backlogMode == RvcBacklog.OFF) "无" else "${RvcBacklog.limitSamples(backlogMode, BLOCK_S) * 1000 / SR}ms"}）" +
                (if (!adaptiveCpu) " 在途满丢块累计 $admitDrops" else "") +
                " | 含输入排队 p50=${pct(stLagIn, .5)} p95=${pct(stLagIn, .95)}ms" +
                " | 大核MHz(当前/上限) ${CpuFreq.bigLine()} | ADPF 目标 ${RvcAdpf.targetNs(BLOCK * 10, adpfTight) / 1_000_000}ms（${RvcAdpf.label(adpfTight)}）" +
                fenvSummary())
            stFeat.clear(); stSyn.clear(); stLag.clear(); stPre.clear(); stDec.clear(); stQueue.clear(); stWait.clear(); stLagIn.clear(); stCapDrops = 0; stCapMs = 0; stSilMs = 0
        }
    }

    private val history = CaptureWindow(WIN48)
    private var fresh = 0
    private var prevTail: FloatArray? = null
    private val decimator = LiveDecimator()
    private val streamMel = Mel.Sliding()
    private val streamFcpe = FcpeMel.Sliding()
    private var lastFcpeEnd = 0L
    private val fadeIn = FloatArray(XF_FR * UPP) { i -> (0.5 - 0.5 * cos(PI * (i + 0.5) / (XF_FR * UPP))).toFloat() }

    /** 选择缓存键：模型文件 + 系统指纹 + ORT 版本 + CPU 拓扑 + 设置。v4 起不含 versionCode（升级 App 不再重测；改选择口径时手动改 v 号） */
    private fun pickKey() = (NETG_FILES + listOf(ModelStore.HUBERT, ModelStore.RMVPE, ModelStore.LIVE_INDEX)).joinToString(",") { n ->
        "$n:" + ((open(n) as? File)?.let { "${it.absolutePath}/${it.length()}@${it.lastModified()}" } ?: "-")
    } + "|v4/${android.os.Build.FINGERPRINT}/${env.version}/${CpuPin.topology().key}" +
        "|t$tier f$effF s$effS serial=$serial voc=$vocoder fused=$fusedNeon hub=$hubWant pl=$phaseLock" + (if (f0Want == 1) "|fcpe" else "")

    private fun pickRows() = pickCache?.takeIf { it.isFile && it.length() <= 256 * 1024 }
        ?.readLines()?.chunked(4).orEmpty().filter { it.size == 4 }

    private fun cachedPick(key: String): RvcGraphScreen? = runCatching {
        val row = pickRows().firstOrNull { it[0] == key } ?: return@runCatching null
        val frames = row[3].toInt()
        RvcGraphScreen.fromCache(row[1], row[2], (frames - XF_FR) * 10)?.takeIf {
            it.name in NETG_FILES && frames in (XF_FR + 1)..T && open(it.name) != null
        }
    }.getOrNull()

    private fun openV1Head(): OrtSession? {
        val source = open(ModelStore.HUBERT) as? File ?: return null
        val key = "$effF/${profile?.placement ?: CpuPolicy.SYSTEM}/${affinity.ortWorkers(true, effF)}"
        val checked = v1Checks[key]
        if (checked == false) return null
        var session: OrtSession? = null
        try {
            val head = RvcHubertV1.model(source) ?: return null
            val sample = BenchmarkSpeech.read48k()
            val offset = (sample.size - WIN48) / 2
            val input = FloatArray(WIN48 / 3) { i ->
                val j = offset + 3 * i
                (sample[j].toInt() + sample[j + 1] + sample[j + 2]) / (3f * 32768)
            }
            val reference = if (checked == true) null else {
                val resident = hubert?.takeIf { !hubertNpu && "feat" in it.outputNames && "feat9" in it.outputNames }
                val full = resident ?: affinity.featurePool(effF) { OrtLoad.create(env, source) { sessionOptions(effF, true) } }
                try { runHubert(input, s = full, dimension = 256).first } finally { if (resident == null) full.closeOwned() }
            }
            val candidate = affinity.featurePool(effF) { OrtLoad.create(env, head.absolutePath) { sessionOptions(effF, true) } }
            session = candidate
            val phone = runHubert(input, s = candidate, dimension = 256).first
            check(phone.size == T * 256 && phone.all(Float::isFinite)) { "HuBERT v1 试跑失败" }
            if (reference != null) {
                val match = reference.contentEquals(phone)
                v1Checks[key] = match
                check(match) { "同一段人声与完整 HuBERT 输出不一致" }
            }
            L.i("RVC_HUBERT head=feat9 weights=verified speech=${if (reference == null) "cached" else "matched"} threads=$effF")
            return candidate
        } catch (e: Throwable) {
            session?.closeOwned()
            if (e is InterruptedException || e is java.util.concurrent.CancellationException ||
                (e !is Exception && e !is OutOfMemoryError && e !is LinkageError)) throw e
            L.w("RVC_HUBERT fallback=full reason=" + e.message)
            return null
        }
    }

    // ---------------------------------------------------------------- MeanVC2（feat/meanvc2 P1）
    /** 声纹音色（shell 收到 mv2_voice.emb）时由 [MeanVc2Live] 代管推理；RVC 音色时为 null */
    private var mv2: MeanVc2Live? = null
    /** 录播转换（App 进程）用的高频补全文件；null = 关。由调用方（MainViewModel）按设置填 */
    @Volatile var bweOffline: BweSr.OfflineFiles? = null
    /** 当前送来的是声纹音色 */
    val mv2Voice: Boolean get() = open0(MeanVc2Stream.SHELL_EMB) is File
    val mv2Active: Boolean get() = mv2?.loaded == true

    /**
     * MeanVC2 高频补全开关 / 引擎（InjectorService 从 TX_LIVE_TUNE 读到后设置）：0 关 1 自动 2 LavaSR 3 NovaSR，-1 = 旧版 App 没传。
     * 变声中设置即转给 [MeanVc2Live.bweMode]，推理线程下一块切换。
     */
    @Volatile var bweMode: Int = -1
        set(v) { field = v; mv2?.bweMode = v }

    private fun mv2Load(onLog: (String) -> Unit) {
        // RVC 合成器先关掉省内存（HuBERT / 音高留着，切回 RVC 音色时只重载合成器）
        if (netG != null || voc != null || parkedVoc != null) {
            // 合并 alpha.8：卡顿退避中暂停的 NPU 声码器（parkedVoc）一并关掉
            runCatching { voc?.close() }; voc = null; runCatching { parkedVoc?.close() }; parkedVoc = null; runCatching { netG?.closeOwned() }; netG = null
            curName = null; loadComplete = false; index = null
            L.i("live 切到 MeanVC2 声纹音色：关闭 RVC 合成器")
        }
        val m = mv2 ?: MeanVc2Live(2).also { mv2 = it }
        // 高频补全（默认关）：App 下载过就送 mv2_sr_*（收到哪个就能用哪个），开关 / 引擎看 bweMode
        m.bweFiles = (open0(BweSr.SHELL_LAVA) as? File) to (open0(BweSr.SHELL_NOVA) as? File)
        m.bweMode = bweMode
        m.load({ g -> MeanVc2Stream.SHELL[g]?.let { open0(it) as? File } }, open0(MeanVc2Stream.SHELL_EMB) as File, onLog)
        // 注入服务的预缓冲 = 回调值 + 80 ms → 开播量 MeanVc2Live.PRIME_MS（P1 断流修复：200 → 300 ms）
        onConfig?.invoke(MeanVc2Live.PRIME_MS - 80)
    }

    private fun mv2Drop() { mv2?.let { it.release(); mv2 = null; L.i("live 切回 RVC 音色：释放 MeanVC2") } }

    /** force=true：忽略缓存重新测速（「性能测试」按钮） */
    fun load(onLog: (String) -> Unit, force: Boolean = false) {
        val loadStart = System.nanoTime()
        if (!running && pump != null) awaitStoppedWork()
        if (mv2Voice) { check(!running) { "推理运行中不能重载" }; mv2Load(onLog); return }
        mv2Drop()
        // after-211：按会话降档记录沿用了大块长、而记录已清掉（停止变声后重新开始）→ 重新加载回测速选的档位
        if (netG != null && loadComplete && !force && !temporaryTier && !(resumedTier && sessionTier == null)) {
            if (CpuPin.qualcomm) L.i("RVC_STARTUP path=resident-reuse loadMs=${(System.nanoTime() - loadStart) / 1_000_000}")
            return
        }
        check(!running) { "推理运行中不能重载" }
        if (netG != null || temporaryTier || force) {
            runCatching { voc?.close() }; voc = null
            runCatching { netG?.closeOwned() }; netG = null
            temporaryTier = false
        }
        resumedTier = false
        loadComplete = false
        val fixed = profile
        check(pinBig || fixed == null || fixed.placement == CpuPolicy.SYSTEM) { "已关闭绑核" }
        if (hubert == null && f0 == null) {
            // 无测速配置、非天玑、开关开：恢复 alpha.27 的「推理绑大核」（RvcDefaultPin）；有测速配置时以配置的核心分配为准
            // 同一引擎只定一次（加载中途失败后重试时 CpuPin 已启动，策略不能变）
            val pin = pinPlan?.takeIf { fixed == null && it.first == pinBig }?.second
                ?: RvcDefaultPin.plan(schedPr3, fixed != null, pinBig, android.os.Process.myUid() == 2000,
                    NeonVocoder.available()) { CpuPin.legacyBigCores(affinity.layout) }.also { if (fixed == null) pinPlan = pinBig to it }
            pinCores = emptyList()
            if (pin.pinned && affinity.configure(CpuPolicy.FAST, cores = pin.cores)) {
                pinCores = pin.cores
                L.i("绑大核（无测速配置）：特征/合成线程及其辅助线程 → cpu ${pin.cores.joinToString(",")}")
            } else if (pin.pinned) {
                pinPlan = pinBig to RvcDefaultPin.Plan(emptyList(), "设置亲和性不可用")
                L.w("绑大核（无测速配置）：设置亲和性不可用，改用系统调度：${affinity.report()}")
                check(affinity.configure(CpuPolicy.SYSTEM, inspectSystem = tracksHintPools())) { "调度策略不可用：${affinity.report()}" }
            } else {
                if (fixed == null && !schedPr3) L.i("绑大核：跳过（${pin.reason}），系统调度")
                check(affinity.configure(fixed?.placement ?: CpuPolicy.SYSTEM, inspectSystem = fixed != null || tracksHintPools())) { "调度策略不可用：${affinity.report()}" }
            }
            // Start both inference executors from this unrestricted control thread, before creating any pool.
            featExec.submit {}.get(); synExec.submit {}.get()
        }
        quick = null
        effThreads()
        fun need(n: String): Any = open(n) ?: throw IllegalStateException("缺模型 $n，请先导入")
        fun load(label: String, n: String): OrtSession {
            onLog("加载 $label …")
            val f = need(n); val t = System.nanoTime()
            val feature = n == ModelStore.HUBERT || n == ModelStore.RMVPE || n == ModelStore.FCPE
            val th = if (feature) effF else effS
            val create = { when (f) {
                is File -> OrtLoad.create(env, f) { sessionOptions(th, feature) }
                else -> OrtLoad.create(env, f.toString()) { sessionOptions(th, feature) }
            } }
            val sess = try {
                if (feature) affinity.featurePool(th, create) else affinity.synthPool(th, create)
            } catch (e: Exception) {
                if (f !is File || !OrtLoad.corrupt(e)) throw e
                val quarantined = f.renameTo(File(f.path + ".bad"))
                L.w("live 模型文件损坏：${f.name}，隔离为 .bad=$quarantined")
                throw IllegalStateException(OrtLoad.corruptMsg(n), e)
            }
            val mb = when (f) { is File -> f.length(); else -> 0L } shr 20
            L.i("live 加载 $n ${mb}MB 用时 ${(System.nanoTime() - t) / 1_000_000}ms 输入=${sess.inputInfo.map { (k, v) -> k + (v.info as? TensorInfo)?.shape?.contentToString() }}")
            return sess
        }
        L.i("live 配置：T=$T LEN=$LEN BLOCK=${BLOCK * 10}ms XF=${XF * 1000 / SR}ms WIN=${WIN48 * 1000 / SR}ms featThreads=$effF synThreads=$effS gate=${gateDb}dB tier=$tier ortStopIdleSpin=$adaptiveCpu")
        if (fixed != null) {
            netG = load("指定合成器", fixed.model)
        }
        fun phFor(s: OrtSession) = java.util.Random(11).let { r -> FloatArray(T * embOf(s)) { r.nextFloat() - 0.5f } }
        val pi = LongArray(T) { 120 }; val pf = FloatArray(T) { 300f }
        val key = if (fixed == null) pickKey() else ""
        var resident: String? = fixed?.model
        val cached = if (force || fixed != null) null else cachedPick(key)?.takeIf { pick ->
            try {
                netG = load("流式合成器", pick.name)
                val samples = synExec.measure { runNetG(phFor(netG!!), pi, pf).size }
                check(samples == (pick.blockMs / 10 + XF_FR) * UPP) { "缓存块长 ${pick.blockMs} ms，实际输出 $samples 个采样" }
                resident = pick.name
                true
            } catch (e: Throwable) {
                runCatching { netG?.closeOwned() }; netG = null
                if (e is java.util.concurrent.CancellationException || e is InterruptedException || (e !is Exception && e !is LinkageError)) throw e
                L.w("live 缓存合成器试跑失败，重新筛选：${pick.name} ${e.message}")
                false
            }
        }
        var measuredDim: Int? = null
        var featMs = 0L
        fun prepareFeatures(dim: Int) {
            if (measuredDim == dim) return
            measuredDim = dim
            val previousDim = emb
            emb = dim
            val v1 = dim == 256 && !hubWant
            // Switch feature weights only after previous work has drained. Cross-version voices reload at a block boundary.
            val current = hubert
            if (current != null && ((current.outputNames == setOf("feat9") && !v1) ||
                    (v1 && previousDim != dim) || (hubertNpu && previousDim != dim))) {
                current.closeOwned()
                hubert = null; hubertNpu = false; benchFeatMs = 0L
            }
            var reusedFeatures = hubert != null && previousDim == dim
            if (hubert == null && v1) hubert = openV1Head()
            if (hubert == null || (dim == 256 && "feat9" !in hubert!!.outputNames)) {
                hubert?.closeOwned(); hubert = null; reusedFeatures = false
                hubert = load("HuBERT", ModelStore.HUBERT)
            }
            checkHubert()
            // 音高算法变了（且这个选择还没试过）：只换音高会话，特征重新测速（alpha.27）
            // a16fix：加载线程和音高热切换都会换 f0，先等在路上的热切换做完
            quiesceF0Swap().let { if (it > 0) L.i("live 加载：先等音高热切换做完 ${it}ms") }
            if (f0 != null && f0Tried != f0Want) { L.i("live 音高算法 → ${if (f0Want == 1) "FCPE" else "RMVPE"}，重新加载音高模型"); runCatching { f0?.s?.closeOwned() }; f0 = null; benchFeatMs = 0 }
            val featWarm = reusedFeatures && f0 != null && benchFeatMs > 0 && !force
            if (f0 == null) { f0Tried = f0Want; f0 = openF0(f0Want) { l, n -> load(l, n) } }
            onLog("预热特征模型 …")
            // 预热 + 测速特征模型（换音色时特征模型没动，沿用上次结果，省半秒多）
            if (featWarm) {
                featMs = benchFeatMs
                // 沿用测速也要跑一遍：长时间没推理（尤其进游戏后），mmap 的权重页可能被回收、大核降频，
                // 首块会慢好几倍（实测 hubert 219 + rmvpe 362ms，丢 1 块、吞掉首句约半秒）。这里先把它跑热
                val w = featExec.measure { warmFeat(2) }
                L.i("live 特征模型已在内存，沿用测速 ${featMs}ms（预热 $w）")
            }
            else runCatching { featExec.measure {
                val r = java.util.Random(7)
                val z = FloatArray(16320) { (r.nextFloat() - 0.5f) * 0.1f }
                runHubert(z); runF0(z)
                var th = 0L; var tr = 0L
                // The saved graph already passed a real output check. Its selection needs no new feature average.
                val runs = if (cached != null && !hubWant) 1 else 3
                repeat(runs) {
                    val a = System.nanoTime(); runHubert(z); val b = System.nanoTime(); runF0(z); val c = System.nanoTime()
                    th += b - a; tr += c - b
                }
                val t = System.nanoTime(); decimator.process(FloatArray(WIN48)); val td = System.nanoTime() - t
                val divisor = runs * 1_000_000L
                featMs = th / divisor + tr / divisor + td / 1_000_000
                benchFeatMs = featMs
                hubMs = th / divisor; f0Ms = tr / divisor
                lastFeatT = System.nanoTime()
                L.i("live 测速 hubert=${th / divisor}ms rmvpe=${tr / divisor}ms$f0Tag 抽取=${td / 1_000_000}ms 特征合计≈${featMs}ms repeats=$runs")
            } }.onFailure { L.e("live 特征预热失败", it); if (fixed != null) throw it }
        }
        // 流式合成器：有几个版本就都测一遍，用最快的
        // 每个候选：测合成耗时 + 读出它的块长；选「特征和合成都在块长 80% 以内」里延迟最低的，都不行就选最从容的
        fun bench(vp: VocPath, phone: FloatArray, frames: Int, runs: Int = 3, screened: Long? = null): Long? = try {
            synExec.measure {
                fun infer(times: LongArray?) {
                    val y = runSplit(vp, phone, pi, pf, rec = false, ms = times)
                    check(y.size == frames * UPP) { "${vp.kind} 输出长度与整图不一致" }
                }
                infer(null)
                screened ?: run {
                    val times = LongArray(2)
                    repeat(runs) { infer(times) }
                    val ms = ((times[0] + times[1]) / runs).coerceAtLeast(1)
                    L.i("live 声码器测速：${vp.kind} 前半图 ${times[0] / runs}ms + 声码器 ${times[1] / runs}ms = ${ms}ms（${vp.desc}）")
                    ms
                }
            }
        } catch (t: Throwable) {
            if (t is java.util.concurrent.CancellationException || t is InterruptedException || (t !is Exception && t !is LinkageError)) throw t
            vocTrialFailed = true; L.e("live 声码器 ${vp.kind} 试跑失败", t); null
        }
        var chosen: RvcGraphScreen? = fixed?.let { RvcGraphScreen(it.model, -1, it.blockMs) } ?: cached
        if (chosen != null) {
            if (fixed == null) L.i("live 用首次测速结果：${chosen!!.name}（整图 ${chosen!!.ortMs}ms/块，块长 ${chosen!!.blockMs}ms）")
        } else {
            val cands = ArrayList<RvcGraphScreen>()
            var badFile = false
            val files = NETG_FILES.filter { open(it) != null }
            val joint = adaptiveCpu && tier == 0 && vocoder in listOf(0, 2) && files.size > 1 && NeonVocoder.fp16Supported()
            val screenedHops = mutableSetOf<Int>()
            for (n in files) {
                netG?.closeOwned(); netG = null; resident = null
                val s = try { load("测速 $n", n) } catch (t: Throwable) {
                    if (t is java.util.concurrent.CancellationException || t is InterruptedException) throw t
                    L.e("live 加载 $n 失败", t)
                    // 文件在但读不出来（protobuf 解析失败、格式不对）：多半是音色文件损坏或导入了不支持的文件
                    if (t is ai.onnxruntime.OrtException) badFile = true
                    continue
                }
                netG = s
                val ph = phFor(s)
                runCatching { synExec.measure {
                    val len = runNetG(ph, pi, pf).size / UPP
                    val t = System.nanoTime(); repeat(3) { runNetG(ph, pi, pf) }
                    RvcGraphScreen(n, ((System.nanoTime() - t) / 3_000_000).coerceAtLeast(1L), (len - XF_FR) * 10)
                } }.onSuccess { c ->
                    resident = n
                    if (measuredDim == null) prepareFeatures(embOf(s))
                    // Screen one viable NEON path per native graph duration before selecting the graph.
                    val neon = if (joint && c.blockMs in listOf(300, 500) && c.blockMs !in screenedHops) {
                        onLog("验证 $n NEON …")
                        try {
                            buildVoc(open(n), s)?.use { bench(it, ph, c.blockMs / 10 + XF_FR, runs = 2) }
                        } catch (t: Throwable) {
                            if (t is java.util.concurrent.CancellationException || t is InterruptedException || (t !is Exception && t !is LinkageError)) throw t
                            L.e("live NEON 初筛失败 $n", t); null
                        }
                    } else null
                    if (neon != null) screenedHops += c.blockMs
                    cands += c.copy(neonMs = neon)
                    L.i("live 测速 $n ORT=${c.ortMs}ms NEON=${neon ?: "-"}ms 块长 ${c.blockMs}ms")
                }.onFailure {
                    s.closeOwned(); netG = null
                    if (it is java.util.concurrent.CancellationException || it is InterruptedException) throw it
                    L.e("live 测速 $n 失败", it)
                }
            }
            // 手动档位：只在对应块长里选，没有就退回全部
            val pool = when (tier) {
                1, 3 -> cands.filter { it.blockMs <= 300 }   // blockMs 是毫秒（alpha33 起误写成帧数，标准档永远落空）
                2 -> cands.filter { it.blockMs > 300 }
                else -> cands
            }.ifEmpty { if (tier != 0) L.w("live 本音色没有${if (tier == 2) "省电" else "标准"}档模型，改为自动"); cands }
            chosen = RvcGraphScreen.choose(pool, featMs, serial, tier == 0, vocoder == 2)
                ?: throw IllegalStateException(if (badFile) "音色文件损坏或格式不对，请删除该音色后重新下载或导入" else "缺流式合成器模型，请导入实时变声模型包")
        }
        // after-211：本次变声会话已降档成功（改参数重载 / 重新加载），自动档直接用降后的块长，不再从原档起再试一次
        val session = sessionTier
        val resume = session != null && session.applies(chosen?.name, tier, fixed != null, force, open(session.to) != null)
        if (resume && session != null) {
            L.i("RVC_TIER_RESUME from=${session.from} to=${session.to} toMs=${session.toBlockMs} reason=session-downshift-kept" +
                "（本次变声会话已降档成功，重载后直接沿用 ${session.toBlockMs}ms，不再从 ${chosen?.blockMs}ms 起；停止变声后清除）")
            chosen = RvcGraphScreen(session.to, -1, session.toBlockMs)
        }
        resumedTier = resume
        val pick = chosen!!
        val sameSession = resident == pick.name
        if (!sameSession) {
            netG?.closeOwned(); netG = null
            netG = load("流式合成器", pick.name)
        }
        curName = pick.name
        prepareFeatures(embOf(netG!!))
        index = null   // round7 N2：先放掉旧索引（约 30 MB）再读新的，避免两份同时在堆里
        index = loadIndex(emb)
        index?.let { L.i("live 检索索引：${it.ntotal} 条 × ${it.d} 维，${it.nlist} 簇，比例 $indexRate") }
        L.i("live 特征维度 $emb（${if (emb == 256) "RVC v1" else "RVC v2"}）${if (compatOf(netG!!) != null) " 兼容模式" else ""}")
        hubNpuNote = ""
        // mtknpu5：首次要在手机上生成并编译 NPU 版 HuBERT / 音高（9400+ 实测约 12.5 s、9500 约 36 s），期间不出声，状态栏给个提示
        if (hubWant) onLog("准备 NPU 特征模型（首次约 10–40 秒）…")
        if (!hubWant && mtkHub != null) { runCatching { mtkHub?.close() }; mtkHub = null }
        if (!hubWant) dropParkedNpu()
        // mtknpu8：天玑上音高的首次编译与 HuBERT 的首次编译并行（各自写各自的缓存；已有缓存时 precompile 直接返回）
        val rmPre = if (hubWant && !hubertNpu && f0?.kind == 0 && MtkVocoder.supported && mtkRm == null)
            (open(ModelStore.RMVPE) as? File)?.let { rf -> Thread({
                runCatching {
                    val mels = mtkHubSamples().map { Rmvpe.padMel(Mel.logMel(it)) }
                    MtkRmvpe.precompile(rf, mels[0].second)
                }.onFailure { L.w("天玑 NPU 音高预编译出错（${it.message}），稍后按原流程再试") }
            }, "live-rmvpe-pre").also { it.start() } } else null
        if (hubWant && !hubertNpu) runCatching { featMs = tryNpuHubert(featMs) }.onFailure { L.e("live NPU HuBERT 失败，留在 CPU", it) }
        rmPre?.let { th -> runCatching { th.join(90_000) }; if (th.isAlive) L.w("天玑 NPU 音高预编译 90 s 还没完，先按原流程继续") }
        // alpha.7：天玑上「HuBERT / 音高用 NPU」同时把 RMVPE 的卷积部分放上 NPU（GRU 留 CPU）
        if (!hubWant && mtkRm != null) { runCatching { mtkRm?.close() }; mtkRm = null }
        // mtknpu5：骁龙也一样（同一开关），卷积段走 QNN HTP，GRU 尾段留 CPU
        if (hubWant && f0?.kind == 0 && (MtkVocoder.supported || qnnDirProvider != null))
            runCatching { featMs = tryMtkRmvpe(featMs) }.onFailure { L.e("live NPU 音高失败，留在 CPU", it) }
        LEN = if (sameSession && fixed == null) pick.blockMs / 10 + XF_FR
              else synExec.measure { runNetG(phFor(netG!!), pi, pf).size / UPP }
        CUT = if (tier == 3 && LEN == 35) 5 else 0
        updateTierNote()
        if (fixed != null && fixed.blockMs != BLOCK * 10) throw RvcBlockMismatch(BLOCK * 10)
        if (tier == 3 && CUT == 0) L.w("live 高级 0.25s 需要标准档（0.3 s）合成器，当前块长 ${(LEN - XF_FR) * 10}ms，按原块长运行")
        // 声码器：ORT 前半图 + 原生 NEON fp16 / 骁龙 NPU 跑 dec（失败或不划算就留在 ORT 整图）
        onLog("验证声码器 …")
        var synMs = pick.ortMs
        var vocNote = ""
        voc?.close(); voc = null
        val ph0 = phFor(netG!!)
        val screenedOrt = fixed == null && cached == null && pick.ortMs > 0 && pick.blockMs == (LEN - XF_FR) * 10
        val ortMs = when {
            screenedOrt -> pick.ortMs
            (fixed == null && vocoder == 1 && !resume) || fixed?.backend == "NEON" -> -1L
            else -> runCatching { synExec.measure {
                fun infer() = compatOf(netG!!)?.let { runCompat(netG!!, it, ph0, pi, pf) } ?: runOrt(netG!!, ph0, pi, pf)
                if (fixed != null) infer()  // Calibration retains its own warm-up and three timed trials.
                val t = System.nanoTime(); repeat(3) { infer() }; (System.nanoTime() - t) / 3_000_000
            } }.onFailure { if (fixed != null) throw it }.getOrDefault(-1L)
        }
        if (fixed != null || ortMs > 0) synMs = ortMs
        val cands = ArrayList<Pair<VocPath, Long>>()
        vocTrialFailed = false
        if (vocoder == 0 || vocoder == 2) runCatching { buildVoc(open(pick.name), netG!!) }.onFailure { L.e("live NEON 声码器准备失败", it) }.getOrNull()
            ?.let { vp -> bench(vp, ph0, LEN, screened = pick.neonMs)?.let { cands += vp to it } ?: vp.close() }
        if (vocoder == 0 || vocoder == 3) runCatching { buildNpu(open(pick.name), netG!!, ph0, pi, pf) }.onFailure { vocTrialFailed = true; npuFail.set("error"); L.e("live NPU 声码器准备失败", it) }.getOrNull()
            ?.let { vp -> bench(vp, ph0, LEN)?.let { cands += vp to it } ?: vp.close().also { npuFail.set("bench") } }
        if (ortMs >= 0) L.i("live 声码器测速：ORT 整图 ${ortMs}ms")
        // rt-overload：NPU 校验 SNR 落在灰区（15–20 dB）没通过 → 先试 NEON fp16（测得跟得上就用），跟不上才 ORT int8 整图
        val grey = if (fixed == null && (vocoder == 0 || vocoder == 3) && cands.none { it.first.kind == "NPU" })
            npuGrey.get()?.takeIf { RvcNpuGrey.grey(it) } else null
        var greyPick: VocPath? = null
        if (grey != null) {
            var neon = cands.firstOrNull { it.first.kind == "NEON" }
            if (neon == null) runCatching { buildVoc(open(pick.name), netG!!) }.onFailure { L.e("live NEON 声码器准备失败（NPU 灰区退路）", it) }.getOrNull()
                ?.let { vp -> bench(vp, ph0, LEN)?.let { ms -> neon = vp to ms; cands += vp to ms } ?: vp.close() }
            val choice = RvcNpuGrey.choose(grey, neon?.second, featMs, BLOCK * 10, serial)
            L.w("RVC_NPU_GREY snr=${"%.1f".format(grey)} neonMs=${neon?.second ?: "-"} featMs=$featMs blockMs=${BLOCK * 10} serial=$serial choice=$choice" +
                "（NPU 声码器校验在 ${RvcNpuGrey.LOW_DB.toInt()}–${RvcNpuGrey.HIGH_DB.toInt()} dB 灰区未通过：${if (choice == RvcNpuGrey.Choice.NEON) "改用 NEON fp16" else "NEON 跟不上，按原逻辑，音质可能下降"}）")
            if (choice == RvcNpuGrey.Choice.NEON) greyPick = neon?.first
        }
        // 延迟高反馈 12-21：设置是 NPU 但天玑 NPU 声码器本身用不了（试跑失败、建模型失败等，不是校验不过）→ 先试 NEON，
        // NEON 没建成或不比 ORT 整图快才用 ORT（以前设成 NPU 不建 NEON 候选，直接落 ORT）
        val failReason = if (fixed == null && grey == null && cands.none { it.first.kind == "NPU" } && npuVocFailed()) npuFail.get() else null
        vocFailMark = if (failReason != null) NPU_VOC_FAIL_NOTE else ""
        if (failReason != null) {
            var neon = cands.firstOrNull { it.first.kind == "NEON" }
            if (neon == null) runCatching { buildVoc(open(pick.name), netG!!) }.onFailure { L.e("live NEON 声码器准备失败（NPU 声码器不可用的退路）", it) }.getOrNull()
                ?.let { vp -> bench(vp, ph0, LEN)?.let { ms -> neon = vp to ms; cands += vp to ms } ?: vp.close() }
            val choice = NpuVocFallback.choose(neon?.second, ortMs)
            L.w("RVC_NPU_FALLBACK reason=$failReason neonMs=${neon?.second ?: "-"} ortMs=$ortMs blockMs=${BLOCK * 10} choice=$choice" +
                "（NPU 声码器不可用：先试 NEON，${if (choice == NpuVocFallback.Choice.NEON) "改用 NEON fp16" else "NEON 没建成或不比 ORT 整图快，用 ORT 整图"}）")
            if (choice == NpuVocFallback.Choice.NEON) greyPick = neon?.first
        }
        val forced = cands.firstOrNull { it.first === greyPick } ?: cands.firstOrNull { (vocoder == 2 && it.first.kind == "NEON") || (vocoder == 3 && it.first.kind == "NPU") }
        val best = forced ?: cands.minByOrNull { it.second }?.takeIf { ortMs < 0 || it.second * 100 < ortMs * 95 }
        for ((vp, _) in cands) if (vp !== best?.first) vp.close()
        if (best != null) {
            voc = best.first; synMs = best.second; vocNote = if (best.first.kind == "NPU") " · NPU 声码器" else " · NEON 声码器"
            if (grey != null) vocNote += greyNote(grey, best.first.kind)
            L.i("live 声码器：用 ${best.first.kind}${if (failReason != null && best.first === greyPick) "（NPU 声码器不可用的退路）" else if (greyPick != null && best.first === greyPick) "（NPU 灰区退路）" else if (forced != null) "（设置指定）" else "（${best.second}ms，ORT 整图 ${ortMs}ms）"}")
        } else if (vocoder != 1) {
            if (grey != null) vocNote = " · ORT 整图" + greyNote(grey, "ORT")
            L.i("live 声码器：用 ORT 整图（${ortMs}ms）${if (cands.isNotEmpty()) "，拆分通路不更快" else ""}")
        }
        // 会话降档沿用的不是测速选档，不写选档缓存（下次开始仍按测速结果）
        if (fixed == null && !resume) runCatching {
            val f = pickCache ?: return@runCatching
            val old = pickRows().filter { it[0] != key }
            val ms = ortMs.takeIf { it > 0 } ?: pick.ortMs
            writeAtomic(f.absoluteFile) { tmp ->
                val timing = "$ms|${best?.first?.kind ?: "ORT"}"
                tmp.writeText((listOf(listOf(key, pick.name, timing, "$LEN")) + old).take(16).flatten().joinToString("\n"))
            }
        }.onFailure { L.w("live 选档缓存未保存：${it.message}") }
        // mtknpu8：自动档 + 特征（HuBERT/音高）和声码器都在 NPU 上、余量够 → 直接用高级 0.25s（标准档合成器每步少走 5 帧）。
        // 跟不上时原有逻辑（UNCROP）自动退回标准 0.3s；本次运行有效，下次开始重新判断
        autoCut = false
        val npuFeat = mtkHub != null || hubertNpu
        if (tier == 0 && fixed == null && !resume && LEN == 35 && CUT == 0 && compatOf(netG!!) == null && npuFeat && voc?.kind == "NPU" &&
            RvcAutoCut.fits(featMs, synMs, serial)) {
            CUT = 5; autoCut = true
            L.i("live 自动档：特征 ${featMs}ms + 合成 ${synMs}ms 都在 NPU 上且余量足，改用高级 0.25s（跟不上会自动退回 0.3s）")
        }
        firstSpeechBenchMs = if (featMs > 0 && synMs > 0) featMs + synMs else 0L
        val tier = if (BLOCK <= 25) "高级" else if (BLOCK <= 30) "标准" else "省电"
        benchSummary = (if (compatOf(netG!!) != null) "兼容模式·" else "") + "${tier}档：每步 ${BLOCK * 10}ms · 特征 ${featMs}ms · 合成 ${synMs}ms · 初筛估算负载 ${"%.0f".format((if (serial) synMs + featMs else maxOf(synMs, featMs)) * 100.0 / (BLOCK * 10))}%${if (serial) " · 串行" else ""}${if (f0?.kind == 1) " · 音高 FCPE" else ""}$vocNote$vocFailMark" +
            (if (hubNpuNote.isEmpty()) "" else " · $hubNpuNote") + (if (resume) " · 沿用本次降档" else "")
        L.i("live 选用 ${pick.name} → $benchSummary")
        // phone15：第三段 fail = 有拆分通路（NPU/NEON）不是「更慢」而是「试跑出错」（如 QNN 6031/6033，NPU 被占用或上下文没释放）。
        // 性能测试据此不把「ORT 整图」钉死成用户设置（11-28 21:42 就是这样被钉成 ORT，之后一直没用上 NPU 声码器）
        benchCfg = "${best?.first?.kind ?: "ORT"};${if (hubertNpu) 1 else 0}" + if (best == null && vocTrialFailed) ";fail" else ""
        if ((if (serial) synMs + featMs else maxOf(synMs, featMs)) > BLOCK * 10) L.w("live 本机最快的档位也超预算，会断音")
        if (fixed != null) {
            check(fixed.model == curName && fixed.blockMs == BLOCK * 10 && fixed.backend == (voc?.kind ?: "ORT")) {
                "候选不可用：${fixed.model}/${fixed.blockMs}/${fixed.backend}，实际 $curName/${BLOCK * 10}/${voc?.kind ?: "ORT"}"
            }
            check(affinity.verified()) { "亲和性未核实：${affinity.report()}" }
            check(featMs > 0 && synMs >= 0)
            quick = RvcQuick(featMs, synMs.coerceAtLeast(1))
        }
        L.i("RVC_CONFIG model=$curName backend=${voc?.kind ?: "ORT"} blockMs=${BLOCK * 10} featThreads=$effF synThreads=$effS serial=$serial fusedNeon=${voc?.decoderPool?.fusedLayout ?: false} affinity=${affinity.report()}")
        onConfig?.invoke(BLOCK * 10)
        loadComplete = true
        if (CpuPin.qualcomm || fixed == null) {
            val path = if (!CpuPin.qualcomm) "" else when {
                fixed != null -> "path=profile "
                cached != null -> "path=pick-cache "
                else -> "path=screen "
            }
            L.i("RVC_STARTUP ${path}pickCache=${cached != null} resident=$sameSession reusedOrtTrial=$screenedOrt loadMs=${(System.nanoTime() - loadStart) / 1_000_000}")
        }
        onLog("模型就绪")
    }

    // ---- 自动降档：10 s 内丢块/断流 ≥3 次 → 热切到省电档（只本次运行，不写测速缓存）
    private val trouble = RvcPressureWindow()
    @Volatile private var shifting = false
    @Volatile private var shiftWorker: Thread? = null
    @Volatile private var startT = 0L
    @Volatile private var noB50Logged = false
    @Volatile private var temporaryTier = false
    private class TierGraph(val session: OrtSession, val split: VocPath?, val name: String, val frames: Int, val hints: HintPools) {
        fun close() { runCatching { split?.close() }; runCatching { session.closeOwned() } }
    }
    private data class StandardGraph(val name: String, val frames: Int)
    @Volatile private var originalStandard: StandardGraph? = null
    // Only the synthesis executor transfers the retained graph. Native teardown runs off the audio path.
    private var heldStandard: TierGraph? = null
    private var tierCleanup = java.util.concurrent.CompletableFuture.completedFuture<Void>(null)
    private fun discardStandard() {
        val old = heldStandard ?: return
        heldStandard = null
        tierCleanup = tierCleanup.thenRunAsync { old.close() }
    }
    private val tierTrial = RvcTierTrial(SR)
    /** after-211：原档超预算 / 断流统计（[RvcTierOverload]），试用开始时拍快照 [trialEvidence] */
    private val tierOverload = RvcTierOverload()
    @Volatile private var trialEvidence: RvcTierOverload.Snapshot? = null
    /** after-211：本次变声会话已降档成功的记录（注入服务跨引擎重建保存，停止变声时清掉）；加载时自动档据此直接用降后的块长 */
    @Volatile internal var sessionTier: RvcSessionTier? = null
    /** 降档保留（试用 KEEP 或证据不足但原档持续超预算）时回调，交给注入服务记下 */
    internal var onTierKept: ((RvcSessionTier) -> Unit)? = null
    /** 当前合成器是按 [sessionTier] 直接沿用的降后块长 */
    @Volatile private var resumedTier = false
    private fun rememberKept() {
        val from = originalStandard?.name ?: return
        val to = curName ?: return
        val st = RvcSessionTier(from, to, BLOCK * 10)
        sessionTier = st
        runCatching { onTierKept?.invoke(st) }.onFailure { L.e("live 降档记录回调失败", it) }
    }
    private class TierBoundary(val samples: Int) {
        val captureReady = java.util.concurrent.CompletableFuture<Void>()
    }
    @Volatile private var tierBoundary: TierBoundary? = null
    private var offlineMode = false

    /** 丢块或 shell 输出断流时调用 */
    fun noteTrouble(src: String) {
        if (running && ("断流" in src || "丢块" in src)) tierOverload.trouble(System.nanoTime() / 1_000_000L)
        considerRecovery(src, sustained = false)
    }

    @Volatile private var largerHeldLogNs = 0L
    private fun considerRecovery(src: String, sustained: Boolean, inputOverload: Boolean = false) {
        if (!running || shifting || replay != null || offlineMode) return
        val protectStandard = inputOverload && adaptiveCpu
        val next = nextRvcTier(tier, CUT > 0, BLOCK * 10, protectStandard)
        if (profile == null && (next == RvcTierStep.NONE || noB50Logged)) return
        val now = System.nanoTime()
        // Capture debt can trigger a wider graph from auto or from an uncropped 250 ms tier as well.
        // Compare against actual 300 ms completions at this voice before paying to load another graph.
        val compareWide = profile == null && adaptiveCpu && io is BufferedIo &&
            next == RvcTierStep.LARGER_MODEL && BLOCK * 10 == 300
        val before = if (compareWide) {
            val rate = tierTrial.reference(now) ?: return
            // 2.1.4-alpha.1：天玑只在持续过载时才试更长块（一阵卡顿造成的几次断流不算），每 10 s 最多记一条
            if (CpuPin.mediaTek && !tierOverload.canTryLarger(now / 1_000_000L, BLOCK * 10, inputOverload)) {
                if (now - largerHeldLogNs >= 10_000_000_000L) {
                    largerHeldLogNs = now
                    L.i("live 换长块暂缓：未持续过载（$src）${tierOverload.snapshot(now / 1_000_000L, BLOCK * 10).line()}")
                }
                return
            }
            rate
        } else null
        synchronized(trouble) {
            // A multi-block measurement of growing capture debt already excludes a one-off cold-start stall.
            if (!running || shifting || (!protectStandard && now - startT < 5_000_000_000L)) return
            if (!sustained && !trouble.repeated(now)) return
            trouble.clear()
            if (profile == null) shifting = true
        }
        val reason = if (sustained) src else "10 秒内累计至少三次丢块或输出断流（最近：$src）"
        when {
            profile != null -> profileFault(reason)
            next == RvcTierStep.UNCROP -> upBlock(reason)
            else -> changeTier(reason, before)
        }
    }

    /** 高级 0.25s 跟不上：在合成线程里把 CUT 清零，回到标准 0.3s（本次运行有效） */
    private fun upBlock(src: String) {
        L.w("live 高级 0.25s：$src → 退回标准 0.3s")
        synExec.execute {
            try {
                if (!running) return@execute
                CUT = 0
                resetRuntimeSchedule()
                benchSummary = "标准档(高级跟不上自动退回)：每步 ${BLOCK * 10}ms$vocFailMark"
                L.i("live 已退回标准档，每步 ${BLOCK * 10}ms（本次运行有效）")
                health.reset(); startT = System.nanoTime()
                onConfig?.invoke(BLOCK * 10)
            } finally { shifting = false }
        }
    }

    /** 当前在用的合成器（标准名） */
    @Volatile private var curName: String? = null

    /** prepareLargerGraph 返回 null 的原因（日志用；rt-overload 前一律写成「没有可用的更大块长」，与「保留 NPU 声码器」混在一起） */
    @Volatile private var largerMiss = ""

    private fun prepareLargerGraph(): TierGraph? {
        largerMiss = "没有块长更大的合成器"
        var best: OrtSession? = null
        var prepared: VocPath? = null
        try {
            fun opts() = sessionOptions(effS)
            val ph = FloatArray(T * emb)
            val pi = LongArray(T) { 120 }; val pf = FloatArray(T) { 300f }
            var bestName = ""; var bestFile: Any? = null; var bestLen = Int.MAX_VALUE
            for (n in NETG_FILES) {
                if (!running) return null
                if (n == curName || n.endsWith("_compat.onnx")) continue
                val f = open(n) ?: continue
                val sess = runCatching {
                    affinity.synthPool(effS) {
                        if (f is File) OrtLoad.create(env, f, ::opts) else OrtLoad.create(env, f.toString(), ::opts)
                    }
                }.onFailure { L.e("live 加载 $n 失败", it) }.getOrNull() ?: continue
                val len = runCatching {
                    check(embOf(sess) == emb)
                    val compatible = compatOf(sess)
                    (if (compatible == null) runOrt(sess, ph, pi, pf) else runCompat(sess, compatible, ph, pi, pf)).size / UPP
                }.onFailure { L.e("live 降档候选 $n 后台试跑失败", it) }.getOrDefault(-1)
                if (len > LEN && len < bestLen) {
                    best?.closeOwned()
                    best = sess; bestLen = len; bestName = n; bestFile = f
                } else sess.closeOwned()
            }
            val newSynth = best ?: return null
            if (running && voc != null) {
                // rt-overload：当前是 NPU 声码器时，先给更大块长的合成器准备 NPU 声码器（QNN 图按块长固定形状，换档要另一张图，
                // 首次约 5–9 s 编译，之后读缓存）。以前这里只准备 NEON，再拿 NEON 与正在用的 NPU 比 → 永远「保留 NPU」，
                // 日志却写成「本音色没有可用的更大块长」（小米 14 日志 7 次），b50 + NPU（负载 27–31%）从没被当成候选
                if (voc?.kind == "NPU" && (vocoder == 0 || vocoder == 3)) {
                    prepared = runCatching { buildNpu(bestFile, newSynth, ph, pi, pf) }
                        .onFailure { L.e("live 换档：更大块长的 NPU 声码器准备失败", it) }.getOrNull()
                    if (prepared == null) L.w("live 换档：块长 ${(bestLen - XF_FR) * 10}ms 的 NPU 声码器不可用，改试 NEON")
                    else L.i("live 换档：块长 ${(bestLen - XF_FR) * 10}ms 的 NPU 声码器已就绪（旧档一直出声）")
                }
                if (prepared == null) prepared = runCatching { buildVoc(bestFile, newSynth) }
                    .onFailure { L.e("live 换档后声码器准备失败，用 ORT 整图", it) }.getOrNull()
                prepared?.let { v ->
                    if (runCatching { check(runSplit(v, ph, pi, pf, rec = false).size == bestLen * UPP) }.isFailure) {
                        v.close(); prepared = null
                        L.w("live 降档后声码器试跑失败，用已验证的 ORT 整图")
                    }
                }
            }
            // A larger graph cannot retain the QNN vocoder. Verify the replacement has headroom
            // before giving up the working accelerator. CPU-only graph changes use the live tier trial.
            if (voc?.kind == "NPU") {
                val nextBlockMs = (bestLen - XF_FR) * 10
                val currentBlockMs = BLOCK * 10
                val currentSynMs = lastSynMs
                val split = prepared
                val compatible = compatOf(newSynth)
                fun infer() = when {
                    split != null -> runSplit(split, ph, pi, pf, rec = false)
                    compatible != null -> runCompat(newSynth, compatible, ph, pi, pf)
                    else -> runOrt(newSynth, ph, pi, pf)
                }
                infer()
                val start = System.nanoTime()
                repeat(2) { infer() }
                val ms = (System.nanoTime() - start) / 2_000_000.0
                // alpha.8：特征跟不上（如 NPU HuBERT 回落 CPU、限频）时换长块能少跑特征，只要候选合成有余量就换，
                // 不再只比合成耗时（12-13 小米 MT6991：特征 300–1100ms/300ms 块时因合成 109 vs 228ms 保留了 NPU，积压到秒级）
                val featOver = lastFeatMs >= currentBlockMs * 0.8
                if (currentSynMs <= 0 || ms > nextBlockMs * 0.6 || (!featOver && ms * currentBlockMs >= currentSynMs * nextBlockMs.toDouble())) {
                    L.w("live 保留 NPU 声码器：当前 ${currentSynMs}ms/${currentBlockMs}ms，候选（${split?.kind ?: "ORT 整图"}）${"%.0f".format(ms)}ms/${nextBlockMs}ms")
                    largerMiss = "块长 ${nextBlockMs}ms 的候选（${split?.kind ?: "ORT 整图"}）不比当前 NPU 划算"
                    return null
                }
                L.i("live 换档候选：块长 ${nextBlockMs}ms ${split?.kind ?: "ORT 整图"} 合成 ${"%.0f".format(ms)}ms（负载 ${"%.0f".format(ms * 100 / nextBlockMs)}%），当前 ${currentSynMs}ms/${currentBlockMs}ms" +
                    if (featOver) "；特征 ${lastFeatMs}ms 跟不上，换长块" else "")
            }
            return TierGraph(newSynth, prepared, bestName, bestLen, snapshotHintPools(newSynth, prepared)).also {
                best = null; prepared = null
            }
        } finally { runCatching { prepared?.close() }; runCatching { best?.closeOwned() } }
    }

    private fun changeTier(src: String, before: RvcTierTrial.Rate? = null, restore: Boolean = false) {
        L.w("live $src → " + if (restore) "切回已保留的原档" else "查找块长更大的档位")
        val boundary = if (restore) TierBoundary((checkNotNull(originalStandard).frames - XF_FR) * UPP) else null
        val worker = Thread({
            val started = System.nanoTime()
            var prepared: TierGraph? = null
            var retired: TierGraph? = null
            try {
                fun commit() {
                    if (!running) return
                    val next = checkNotNull(if (restore) heldStandard else prepared)
                    val old = TierGraph(checkNotNull(netG), voc, checkNotNull(curName), LEN, hintPools)
                    if (before != null) {
                        check(heldStandard == null)
                        heldStandard = old; originalStandard = StandardGraph(old.name, old.frames)
                        tierTrial.begin(before)
                        val evidence = tierOverload.snapshot(System.nanoTime() / 1_000_000L, BLOCK * 10)
                        trialEvidence = evidence
                        L.i("RVC_TIER_TRIAL action=TRY tier=$tier fromMs=${BLOCK * 10} toMs=${(next.frames - XF_FR) * 10} standardAudioMsPerSecond=${before.audioMsPerSecond} ${evidence.line()}")
                    } else retired = old
                    netG = next.session; voc = next.split; LEN = next.frames; curName = next.name
                    if (restore) heldStandard = null else prepared = null
                    temporaryTier = !restore
                    bindHintPools(next.hints)
                    resetRuntimeSchedule()
                    benchSummary = (if (restore) "标准档(已恢复)" else "省电档(自动)") + "：每步 ${BLOCK * 10}ms" +
                        (voc?.let { " · ${it.kind} 声码器" } ?: "") + vocFailMark
                    if (restore) L.i("RVC_TIER_TRIAL action=RESTORED model=$curName blockMs=${BLOCK * 10} backend=${voc?.kind ?: "ORT"} source=resident requestToCommitMs=${(System.nanoTime() - started) / 1_000_000}")
                    else L.i("live 已自动降档到 $curName，每步 ${BLOCK * 10}ms（本次运行有效，下次开始仍按测速结果）")
                    runCatching { onConfig?.invoke(BLOCK * 10) }.onFailure { L.e("live 降档通知失败", it) }
                }
                if (boundary != null) {
                    // All old features enqueue their synthesis before this marker. New features can run while old synthesis finishes.
                    val committed = boundary.captureReady.thenRunAsync({}, featExec).thenRunAsync(::commit, synExec)
                    synchronized(trouble) {
                        if (running) tierBoundary = boundary else boundary.captureReady.complete(null)
                    }
                    committed.join()
                } else {
                    prepared = prepareLargerGraph()
                    if (prepared == null) {
                        if (running) { noB50Logged = true; L.w("live 更大块长不可用（$largerMiss），本次保留当前档位") }
                        return@Thread
                    }
                    synExec.measure { commit() }
                }
            } catch (t: Throwable) { L.e("live 自动降档失败", t) }
            finally {
                if (boundary != null) tierBoundary = null
                retired?.close(); prepared?.close()
                runCatching { phLocal.get()?.second?.close() }; phLocal.remove()
                shifting = false
            }
        }, "live-downshift")
        synchronized(trouble) {
            if (!running) { shifting = false; return }
            shiftWorker = worker
            worker.start()
        }
    }

    fun start() {
        if (running) return
        if (pump != null) awaitStoppedWork()
        mv2?.takeIf { it.loaded }?.let { m ->
            val o = checkNotNull(io) { "没有音频接口" }
            running = true; startT = System.nanoTime()
            m.start(o, { gateDb }, { semis })
            return
        }
        if (temporaryTier) load({})
        originalStandard = null; tierTrial.reset(); trialEvidence = null; tierOverload.clear()
        // A prepared graph may have waited idle before this start. Verify its workers on the control thread.
        netG?.let { hintPools = snapshotHintPools(it, voc) }
        resetRuntimeSchedule()
        running = true
        health.reset(); noB50Logged = false; speechGate.reset(); phAcc = 0f; lastLagMs = 0
        awaitingSpeechAfterQuiet = true
        startT = System.nanoTime(); synchronized(trouble) { trouble.clear() }
        // 上次运行高级 0.25s 跟不上退回了标准：重新开始时恢复
        if ((tier == 3 || autoCut) && LEN == 35 && CUT == 0 && netG != null) { CUT = 5; L.i("live 高级 0.25s：恢复每步 ${BLOCK * 10}ms"); onConfig?.invoke(BLOCK * 10) }
        lastFcpeEnd = 0L; streamFcpe.reset()
        history.clear(); gtIn.reset(); fresh = 0; sinceSub = 0; pulledTotal = 0; dnFresh = true; tgIn.reset(); tgOut.reset(); prevTail = null; fenv.reset(); fenvLatMs = 0; synchronized(stFenv) { stFenv.clear() }; dropped = 0; gated = 0; blkSeq = 0; synchronized(this) { wWork.clear(); wFeat.clear(); wSyn.clear(); wLag.clear(); stFeat.clear(); stSyn.clear(); stLag.clear(); stPre.clear(); stDec.clear(); nBlocks = 0; nOver = 0
            stQueue.clear(); stWait.clear(); stLagIn.clear(); stCapDrops = 0; stCapMs = 0; capDrops = 0; capDroppedSamples = 0
            stSilMs = 0; silenceTrimmedSamples = 0; admitDrops = 0; wAdm.clear(); twDrop0 = 0; twGated0 = 0 }
        runStartNs = System.nanoTime()
        // alpha.31：一行记下本次实际生效的调度（反馈日志一眼看清走的是哪条路径）
        L.i("RVC_SCHED 调度方式=${RvcSched.pathLabel(adaptiveCpu)}${if (profile != null && !schedPr3) "（有测速配置）" else ""} 积压处理=${RvcBacklog.label(backlogMode)} " +
            "ADPF=${RvcAdpf.label(adpfTight)} 绑核=${if (pinCores.isNotEmpty()) "大核 cpu${pinCores.joinToString(",")}" else if (profile != null) "测速配置 ${profile?.placement}" else "系统调度"} " +
            "NPU退NEON=${if (npuGreyNeon) "开" else "关"} 块长=${BLOCK * 10}ms 线程=$effF/$effS${if (serial) " 串行" else ""} " +
            "平台=${if (CpuPin.mediaTek) "天玑" else "非天玑"} 在途上限=${if (adaptiveCpu) "3（排队等名额）" else "2–3（满则丢块，alpha.27）"}")
        spk.reset(); focus?.reset()
        synExec.execute { outGain = 1f; hint.start(affinity.stageTids, activeHintHelpers(), RvcAdpf.targetNs(BLOCK * 10, adpfTight), RvcAdpf.label(adpfTight)) }
        // 断音反馈 12-22：上次会话 NPU HuBERT / 音高慢返回退避过 → 这次再试一次（排在热身前面，热身就用 NPU）
        featExec.execute { runCatching { retryParkedNpu() }.onFailure { L.e("live NPU 慢返回重试失败", it) } }
        // 停了一阵再开始（没重新 load）：首块到来前在特征线程上先跑一遍热身，与首块录音并行
        if (hubert != null && f0 != null && System.nanoTime() - lastFeatT > 10_000_000_000L) featExec.execute {
            if (running) runCatching { L.i("live 开始前预热特征模型（闲置 ${(System.nanoTime() - lastFeatT) / 1_000_000_000}s）：${warmFeat(1)}") }
        }
        L.i("live 开始，semis=$semis inputBackpressure=${if (io is BufferedIo) "source-fifo" else "caller-paced"}" +
            if (spk.active) "，声纹门限 放行阈值=${"%.2f".format(spk.threshold)} 拦截阈值=${"%.2f".format(spk.blockThreshold)}" else "")
        pump = Thread({
            try { boost(); pumpLoop() }
            catch (_: InterruptedException) { /* stop interrupts an idle reader */ }
            catch (e: Exception) { L.e("live 音频泵", e); profileFault("音频泵失败：${e.message}"); running = false }
            finally { synchronized(trouble) { tierBoundary?.captureReady?.complete(null) } }
        }, "live-pump").apply { start() }
    }

    private data class ReplaySample(
        val lag: Long, val feat: Long, val syn: Long, val inputWait: Long, val synthWait: Long,
        val resample: Long, val hubertAndIndex: Long, val rmvpe: Long, val emit: Long, val pre: Long, val dec: Long
    )
    private val replaySamples = ArrayList<ReplaySample>()
    @Volatile private var replay: RvcReplayClock? = null
    @Volatile private var replayError: String? = null

    private fun profileFault(reason: String) {
        if (profile == null) return
        measuredStartRejected = true
        if (replay != null) { replayError = reason; return }
        if (running && health.firstFailure()) {
            L.w("RVC_PROFILE_FALLBACK reason=$reason")
            onProfileFailure?.invoke(reason)
        }
    }

    /** Replay precisely the same speech through the live pump, bounded in-flight stages and overlap/add. */
    fun replayTrial(cancelled: () -> Boolean = { false }): RvcReplay =
        replaySpeech(BenchmarkSpeech.read48k(), 2, "bench-speech-6sx2", cancelled = cancelled)

    internal fun replaySpeech(speech: ShortArray, repetitions: Int, label: String,
                              produced: ((ShortArray) -> Unit)? = null, mixed: ((ShortArray) -> Unit)? = null,
                              cancelled: () -> Boolean = { false }): RvcReplay {
        val cfg = checkNotNull(profile)
        check(!running && quickTrial().featMs > 0)
        // An asynchronous focus filter retains input. Feed a bounded tail to flush the final speech block.
        val clock = RvcReplayClock(speech, BLOCK_S, if (focus?.enabled == true) SR else 0, repetitions, mixed,
            startupHoldMs = if (adaptiveCpu && !measuredStartRejected) cfg.startupHoldMs ?: 0 else 0)
        val old = io
        check(!cancelled()) { "测速已取消" }
        io = object : BufferedIo {
            override fun pull(max: Int) = clock.pull(max)
            override fun push(pcm: ShortArray) { clock.push(pcm); produced?.invoke(pcm) }
            override fun queuedInputSamples() = clock.queuedInputSamples()
            override fun overwrittenInputSamples() = clock.inputLostSamples
            override fun silencePaceCredit(blockSamples: Int) = clock.silencePaceCredit(blockSamples)
        }
        replaySamples.clear(); replayError = null; replay = clock
        try {
            start()
            val deadline = clock.readyNs(clock.blocks.toLong()) + 10_000_000_000L
            while (clock.writes < clock.blocks || blockOrder.pending != 0) {
                check(!cancelled() && running) { "测速已取消" }
                clock.queuedInputSamples()
                check(clock.inputLostSamples == 0L) { "重放输入环覆写 ${clock.inputLostSamples} 个采样" }
                replayError?.let { error(it) }
                check(System.nanoTime() < deadline) { "重放尾部排空超时" }
                Thread.sleep(10)
            }
            stop(); awaitStoppedWork()
            replayError?.let { error(it) }
            check(affinity.verified() && cfg.backend == (voc?.kind ?: "ORT")) { "重放的实际后端或调度发生变化" }
            val minInferences = if (mixed != null) 1 else 4
            check(clock.writes == clock.blocks && clock.signal && replaySamples.size >= minInferences) { "人声重放没有足够的有效推理输出" }
            fun p(f: (ReplaySample) -> Long, quantile: Double = .95) = RvcReplayClock.percentile(replaySamples.map(f), quantile)
            val elapsed = clock.elapsedMs().coerceAtLeast(1)
            val lost = dropped.toInt() + ((clock.clippedFrames + BLOCK_S - 1) / BLOCK_S).toInt()
            val actual = clock.blocks - lost
            val detail = "speech=$label model=${cfg.model} backend=${cfg.backend} blockMs=${cfg.blockMs} featThreads=$effF synThreads=$effS serial=$serial" +
                " fusedNeon=${voc?.decoderPool?.fusedLayout ?: false}" +
                " placement=${cfg.placement} inferred=${replaySamples.size} gated=$gated primeMs=${cfg.blockMs + 80} clippedSamples=${clock.clippedFrames}" +
                " startupPadSamples=${clock.startupPadSamples} rebufferPadSamples=${clock.rebufferPadSamples} playoutReadSamples=${clock.readSamples}" +
                " featP50Ms=${p({it.feat}, .5)} featP95Ms=${p({it.feat})} synP50Ms=${p({it.syn}, .5)} synP95Ms=${p({it.syn})}" +
                " inputWaitP95Ms=${p({it.inputWait})} synthWaitP95Ms=${p({it.synthWait})} resampleP95Ms=${p({it.resample})}" +
                " hubertIndexP95Ms=${p({it.hubertAndIndex})} rmvpeP95Ms=${p({it.rmvpe})} emitP95Ms=${p({it.emit})}" +
                " preP95Ms=${p({it.pre})} decP95Ms=${p({it.dec})} affinity=${affinity.report()}"
            val result = RvcReplay(clock.blocks, actual.coerceAtLeast(0), elapsed, p({it.lag}, .5), p({it.lag}),
                clock.queueP95Ms(), lost, clock.underruns, detail, outputSpanMs = clock.outputSpanMs(),
                pendingAtMixerP95Ms = clock.pendingAtMixerP95Ms())
            val startup = if (adaptiveCpu && result.continuous(cfg.blockMs) && replaySamples.size >= clock.blocks / 2)
                clock.compareStartup() else null
            if (startup != null) L.i("RVC_PRIME_REPLAY model=${cfg.model} blockMs=${cfg.blockMs} backend=${cfg.backend} " +
                "validationBlocks=${startup.validationBlocks} holdMs=${startup.holdMs} legacyStartMs=${startup.legacy.startMs} " +
                "trialStartMs=${startup.trial.startMs} legacyUnderruns=${startup.legacy.underruns} trialUnderruns=${startup.trial.underruns} " +
                "trialLowWaterMs=${startup.trial.lowWaterTicks * 10} passed=${startup.passed}")
            L.i("RVC_REPLAY blocks=${clock.blocks} outputBlocks=$actual elapsedMs=$elapsed lagP50Ms=${result.lagP50Ms} lagP95Ms=${result.lagP95Ms}" +
                " outputSpanMs=${result.outputSpanMs} queueP95Ms=${result.queueP95Ms} pendingAtMixerP95Ms=${result.pendingAtMixerP95Ms} drops=$lost underruns=${clock.underruns} $detail")
            return if (startup == null) result else result.copy(startupExperiment = startup.report(),
                acceptedStartupHoldMs = startup.holdMs.takeIf { startup.passed })
        } finally {
            stop(); if (pump != null) awaitStoppedWork()
            if (mixed != null) L.i("RVC_LISTEN residualSamples=${clock.finishListening()}")
            io = old; replay = null
        }
    }

    /**
     * 离线转换整段（录播模式用）：按块喂入、等上一块处理完再喂下一块，不丢块。
     * [pcm48] 48 kHz mono；返回同采样率结果。需先 [load]。阻塞调用。
     */
    fun offline(pcm48: ShortArray, progress: (Float) -> Unit): ShortArray {
        // 声纹音色（MeanVC2）：引擎不同，走 MeanVc2Live 的离线路径（以前直接落到 RVC 分支，报「缺流式合成器模型」）
        mv2?.takeIf { it.loaded && mv2Voice }?.let { m -> check(!running) { "推理运行中不能录播转换" }; return m.offline(pcm48, semis, progress, bweOffline) }
        val tail = SR                                     // 末尾补 1 s 静音，把流水线里的块冲出来
        val total = pcm48.size + tail
        val out = java.io.ByteArrayOutputStream(total * 2)
        var pos = 0
        val inputConsumed = java.util.concurrent.CountDownLatch(1)
        val old = io
        offlineMode = true
        io = object : Io {
            override fun pull(max: Int): ShortArray {
                if (pos >= total) { inputConsumed.countDown(); return ShortArray(0) }
                while (blockOrder.pending > 0 && running) Thread.sleep(3)
                val n = minOf(BLOCK_S, total - pos)
                val a = ShortArray(n) { i -> val j = pos + i; if (j < pcm48.size) pcm48[j] else 0 }
                pos += n; progress(pos.toFloat() / total)
                return a
            }
            override fun push(pcm: ShortArray) {
                synchronized(out) { for (v in pcm) { out.write(v.toInt() and 0xff); out.write((v.toInt() shr 8) and 0xff) } }
            }
        }
        try {
            start()
            while (!inputConsumed.await(100, java.util.concurrent.TimeUnit.MILLISECONDS))
                check(running && pump?.isAlive == true) { "录播输入中断" }
            // The pump has requested more input after submitting every complete source block.
            featExec.submit {}.get()
            synExec.submit {}.get()
        } finally { stop(); awaitStoppedWork(); offlineMode = false; io = old }
        val b = synchronized(out) { out.toByteArray() }
        val y = ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() }
        // 流式有约一块的延迟：去掉开头的延迟段，长度对齐输入
        val lead = minOf(maxOf(0, y.size - pcm48.size), XF)
        return y.copyOfRange(minOf(lead, y.size), minOf(y.size, lead + pcm48.size))
    }

    /** 推理流水线是否在跑（热切换音色要求在跑） */
    val isRunning get() = running

    /**
     * 变声中热切换音色（2.1.1-alpha.10）。以前换音色要先停推理再重载，停的这段输出缓冲被读空（断流、爆音），
     * 新音色首次用 NPU 还要等编译 4–9 s 才出声。现在：
     * 1. 旧合成器照常出声，本线程加载新合成器（测速缓存命中照用；没命中沿用当前文件名/块长，不在变声中整套测速）并试跑一次；
     * 2. 在块边界原子换上：特征线程先切特征维度/检索索引，再在合成线程里换合成器，前后块的顺序不乱；
     *    新音色首块与旧音色尾巴照常走 50 ms 交叉淡化。先用 ORT 整图出声，[onLive] 回调；
     * 3. 后台按设置准备 NEON / NPU 声码器（含首次编译），好了再在合成线程换上；[stale] 为 true（又切换了 / 停了）就放弃。
     * 返回 null = 已换上；"" = 被新的切换取代，什么都不用做；其他 = 不能热切换的原因，调用方退回「停下重载」。
     */
    fun hotSwap(onLog: (String) -> Unit, onLive: () -> Unit, stale: () -> Boolean): String? {
        // P3：声纹 → 声纹 只换目标声纹（推理线程里 setTarget，补喂防断流）；RVC ↔ 声纹 引擎不同，走冷启动
        val m = mv2
        if (m != null || mv2Voice) {
            if (m == null || !m.loaded) return "RVC → MeanVC2 声纹音色需要换引擎，停下重载"
            val f = open0(MeanVc2Stream.SHELL_EMB) as? File ?: return "MeanVC2 声纹 → RVC 音色需要换引擎，停下重载"
            if (!running) return "推理没在运行"
            if (stale()) return ""
            onLog("切换声纹音色 …")
            val t0 = System.nanoTime()
            m.swap(f)
            L.i("live 热切换：声纹音色已换上，用时 ${(System.nanoTime() - t0) / 1_000_000}ms")
            onLive()
            return null
        }
        if (!running || netG == null || hubert == null || f0 == null) return "推理没在运行"
        val deadline = System.nanoTime() + 8_000_000_000L
        while (true) {
            if (stale() || !running) return ""
            val reserved = synchronized(trouble) { if (shifting) false else { shifting = true; true } }
            if (reserved) break
            if (System.nanoTime() >= deadline) return "等待自动换档超时"
            Thread.sleep(50)
        }
        try { return hotSwap0(onLog, onLive, stale) } finally { shifting = false }
    }

    private fun hotSwap0(onLog: (String) -> Unit, onLive: () -> Unit, stale: () -> Boolean): String? {
        val t0 = System.nanoTime()
        fun ms(t: Long) = (System.nanoTime() - t) / 1_000_000
        fun opts() = sessionOptions(effS)
        val key = pickKey()
        val previousVoiceStandard = originalStandard
        // 有测速配置时（sidefx 修正）：沿用当前配置的合成器槽位、块长、线程与后端，不查按音色的选择缓存
        val fixed = profile
        val savedPick = if (fixed != null) null else cachedPick(key)
        var name = fixed?.model?.takeIf { open(it) != null } ?: savedPick?.name
        if (fixed != null && name == null) return "测速配置的合成器 ${fixed.model} 新音色没有"
        val cached = savedPick != null
        if (name == null) name = (previousVoiceStandard?.name ?: curName)?.takeIf { open(it) != null }
            ?: NETG_FILES.firstOrNull { !it.endsWith("_compat.onnx") && open(it) != null } ?: NETG_FILES.firstOrNull { open(it) != null }
        val pick = name ?: return "缺流式合成器模型"
        onLog("加载合成器 …")
        val f = open(pick) ?: return "缺模型 $pick"
        val tl = System.nanoTime()
        val ns = try { affinity.synthPool(effS) { if (f is File) OrtLoad.create(env, f, ::opts) else OrtLoad.create(env, f.toString(), ::opts) } }
                 catch (t: Throwable) { L.e("live 热切换：加载 $pick 失败", t); return "加载 $pick 失败" }
        var owned = false   // ns 交给流水线后由流水线负责关闭
        var newHub: OrtSession? = null
        var newMtkHub: MtkHubert.Hub? = null
        var oldHub: OrtSession? = null
        try {
            L.i("live 热切换：加载 $pick ${((f as? File)?.length() ?: 0L) shr 20}MB 用时 ${ms(tl)}ms（${if (fixed != null) "沿用当前测速配置 ${fixed.label()}" else if (cached) "测速缓存" else "无测速缓存，沿用当前块长对应文件"}）")
            val ne = embOf(ns)
            val wanted = if (ne == 256) "feat9" else "feat"
            if (ne != emb && ne == 256 && !hubWant) newHub = openV1Head()
            // mtknpu7：换音色跨 v1/v2 时，新维度的 NPU HuBERT 已生成过就当场换上（缓存加载 < 1 s）；没生成过先用 CPU，
            // 下次开始变声时再生成（以前热切换一跨维度就一直留在 CPU，直到重启变声，12-13 8 Gen3 实测特征 45 → 120 ms）
            var newHubNpu = false
            if (ne != emb && hubWant) {
                val hf = open(ModelStore.HUBERT) as? File
                if (hf != null && MtkVocoder.supported) {
                    if (MtkHubert.ready(hf, ne)) newMtkHub = runCatching { MtkHubert.open(hf, ne, mtkHubSamples()) { error("热切换不做校验") } }
                        .onFailure { L.e("live 热切换：天玑 NPU HuBERT 换维度失败，用 CPU", it) }.getOrNull()
                    L.i("live 热切换：特征维度 $emb → $ne，天玑 NPU HuBERT ${if (newMtkHub != null) "已换上（${newMtkHub?.desc}）" else "这一维度还没编译过，先用 CPU，下次开始变声时编译"}")
                } else if (hf != null) {
                    val dir = runCatching { qnnDirProvider?.invoke() }.getOrNull()
                    if (dir != null && QnnHubStatic.ready(hf, ne) && QnnVocoder.init(dir)) {
                        newHub = runCatching { QnnHubStatic.open(env, dir, hf, ne, mtkHubSamples()) { error("热切换不做校验") }?.session }
                            .onFailure { L.e("live 热切换：骁龙 NPU HuBERT 换维度失败，用 CPU", it) }.getOrNull()
                        newHubNpu = newHub != null
                    }
                    L.i("live 热切换：特征维度 $emb → $ne，骁龙 NPU HuBERT ${if (newHubNpu) "已换上（缓存）" else "这一维度还没生成过，先用 CPU，下次开始变声时生成"}")
                }
            }
            if (newHub == null && ne != emb && (hubertNpu || wanted !in hubert!!.outputNames)) {
                val source = open(ModelStore.HUBERT) ?: return "缺 HuBERT 基础模型"
                newHub = affinity.featurePool(effF) {
                    if (source is File) OrtLoad.create(env, source) { sessionOptions(effF, true) }
                    else OrtLoad.create(env, source.toString()) { sessionOptions(effF, true) }
                }
                if (wanted !in newHub.outputNames) return "基础模型缺 $wanted 输出"
                val test = runHubert(FloatArray(WIN48 / 3), s = newHub, dimension = ne).first
                if (test.size != T * ne || !test.all(Float::isFinite)) return "备用 HuBERT 试跑失败"
            }
            if (ne == 256 && wanted !in (newHub ?: hubert!!).outputNames) return "RVC v1 音色需要新版基础模型"
            val ph = FloatArray(T * ne) { (Math.random().toFloat() - 0.5f) }
            val pi = LongArray(T) { 120 }; val pf = FloatArray(T) { 300f }
            val cp = compatOf(ns)
            // 试跑：拿块长，顺便把权重页跑热（第一块不会因冷启动慢）
            val tr = System.nanoTime()
            val nl = runCatching { (if (cp != null) runCompat(ns, cp, ph, pi, pf) else runOrt(ns, ph, pi, pf)).size / UPP }
                .onFailure { L.e("live 热切换：试跑 $pick 失败", it) }.getOrDefault(-1)
            val ortMs1 = ms(tr)
            if (nl <= XF_FR) return "试跑新合成器失败"
            if (previousVoiceStandard != null && nl != previousVoiceStandard.frames) return "新音色需要按手动标准档重载"
            if (fixed != null && nl != LEN) return "新音色块长与测速配置不同"
            val ix = loadIndex(ne)
            if (stale()) { L.i("live 热切换：已被新的切换取代，不换 $pick"); return "" }
            // The live capture clock keeps advancing while shadow benchmarks compete with actual speech.
            val liveBackend = if (adaptiveCpu) RvcGraphScreen.liveBackend(vocoder, savedPick, (nl - XF_FR) * 10) else null
            val wantVoc = vocoder != 1 && liveBackend != "ORT" && cp == null && f is File
            fun bench(vp: VocPath): Long? = runCatching {
                val runs = if (liveBackend == null) 3 else 1
                if (liveBackend == null) runSplit(vp, ph, pi, pf, rec = false)
                val m = LongArray(2)
                repeat(runs) { runSplit(vp, ph, pi, pf, rec = false, ms = m) }
                L.i("live 声码器试跑：${vp.kind} 前半图 ${m[0] / runs}ms + 声码器 ${m[1] / runs}ms，次数=$runs")
                (m[0] + m[1]) / runs
            }.onFailure { L.e("live 声码器 ${vp.kind} 试跑失败", it) }.getOrNull()
            // rt-overload：设置为 NPU（或天玑缓存选中 NPU）时，先在后台给新音色准备 NPU 声码器，准备期间旧音色照常出声，
            // 好了再把合成器和 NPU 声码器一起换上，不再先切 ORT int8 整图出声（以前 1–36 s 的发糙过渡）。
            // 最多等 HOT_PREBUILD_WAIT_MS（界面切换超时 60 s）；超时就按原来的先 ORT 出声，准备好了再换上。NPU 灰区退 NEON 也在这里做
            val npuFirst = wantVoc && (vocoder == 3 || (vocoder == 0 && liveBackend == "NPU"))
            val prep = if (npuFirst) java.util.concurrent.CompletableFuture<HotVoc>().also { fut ->
                Thread({
                    // mtknpu8：后台准备（QNN 首次编译可达 17 s）降到后台优先级，别和旧音色的推理抢大核（12-09 切「柔柔」合成 511ms 丢块）
                    runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                    fut.complete(runCatching { prepareHotNpu(f, ns, ph, pi, pf, nl, ::bench) }
                        .onFailure { L.e("live 热切换：后台准备 NPU 声码器出错", it) }.getOrDefault(HotVoc(null, 0, null)))
                }, "live-hot-voc").start()
            } else null
            var early: HotVoc? = null
            if (prep != null) {
                onLog("准备新音色的 NPU 声码器 …")
                val tp = System.nanoTime()
                val until = tp + HOT_PREBUILD_WAIT_MS * 1_000_000L
                while (!prep.isDone && !stale() && System.nanoTime() < until) runCatching { prep.get(200, java.util.concurrent.TimeUnit.MILLISECONDS) }
                if (stale()) {
                    prep.thenAccept { it.vp?.close() }
                    L.i("live 热切换：准备 NPU 声码器时被新的切换/停止取代，不换 $pick"); return ""
                }
                if (prep.isDone) {
                    val got = prep.get()
                    early = got
                    val gv = got.vp
                    if (gv == null) L.i("live 热切换：新音色 NPU 声码器不可用（${ms(tp)}ms），按原逻辑先用 ORT 整图")
                    else L.i("live 热切换：新音色 ${gv.kind} 声码器已在后台准备好（${ms(tp)}ms，期间旧音色一直出声）")
                } else L.w("live 热切换：NPU 声码器 ${HOT_PREBUILD_WAIT_MS}ms 内没准备好，先用 ORT 整图出声，准备好再换上")
            }
            val earlyVoc = early?.vp
            // 换上：特征线程先切维度/索引（之后的块按新维度抽特征），再排到合成线程（排在之前各块的合成之后）
            val st = java.util.concurrent.atomic.AtomicInteger(0)   // 0 等待 1 已换 2 调用方已放弃等待
            val done = java.util.concurrent.CountDownLatch(1)
            var oldS: OrtSession? = null; var oldV: VocPath? = null
            val ortHints = snapshotHintPools(ns, earlyVoc, newHub ?: hubert)
            featExec.execute {
                if (newHub != null) { oldHub = hubert; hubert = newHub; hubertNpu = newHubNpu; benchFeatMs = 0 }
                if (newMtkHub != null) {
                    // 断音反馈 12-22：本次运行已因慢返回不用 NPU HuBERT 时，新维度的也不换上
                    if (hubSlow.off) { val om = mtkHub; mtkHub = null; runCatching { om?.close() }; runCatching { newMtkHub.close() } }
                    else { val om = mtkHub; mtkHub = newMtkHub; hubNpuFails.set(0); runCatching { om?.close() } }
                    dropParkedNpu(rm = false)
                }
                if (ne != emb && hubWant) hubNpuNote = if (newHubNpu || newMtkHub != null) "HuBERT NPU（${if (ne == 256) "v1" else "v2"}）" else "HuBERT NPU：新维度先用 CPU"
                emb = ne; index = ix
                synExec.execute {
                    val os = netG; val ov = voc
                    netG = ns; voc = earlyVoc; curName = pick; noB50Logged = false
                    if (previousVoiceStandard != null) temporaryTier = false
                    resumedTier = false; trialEvidence = null
                    discardStandard(); originalStandard = null; tierTrial.reset()
                    resetRuntimeSchedule()
                    val blk0 = BLOCK
                    LEN = nl; CUT = if ((tier == 3 || autoCut) && nl == 35) 5 else 0
                    updateTierNote()
                    bindHintPools(ortHints)
                    health.reset(); startT = System.nanoTime(); synchronized(trouble) { trouble.clear() }
                    if (BLOCK != blk0) onConfig?.invoke(BLOCK * 10)
                    if (st.compareAndSet(0, 1)) { oldS = os; oldV = ov } else {
                        runCatching { ov?.close() }; runCatching { os?.closeOwned() }; runCatching { oldHub?.closeOwned() }
                    }
                    done.countDown()
                }
            }
            owned = true
            if (!done.await(10, java.util.concurrent.TimeUnit.SECONDS) && st.compareAndSet(0, 2)) {
                L.w("live 热切换：流水线 10 s 没轮到换合成器（会在轮到时换上）")
                return null
            }
            awaitNativeWork { done.await() }
            runCatching { oldV?.close() }; runCatching { oldS?.closeOwned() }; runCatching { oldHub?.closeOwned() }
            if (index != null) L.i("live 检索索引：${ix?.ntotal} 条 × ${ix?.d} 维，${ix?.nlist} 簇，比例 $indexRate")
            L.i("live 特征维度 $emb（${if (emb == 256) "RVC v1" else "RVC v2"}）${if (cp != null) " 兼容模式" else ""}")
            if (adaptiveCpu) L.i("RVC_HOT_BACKEND requested=$vocoder cached=${savedPick?.preparedBackend} selected=${if (wantVoc) liveBackend else "ORT"}")
            if (earlyVoc != null) {
                val e = checkNotNull(early)
                val note = (if (earlyVoc.kind == "NPU") " · NPU 声码器" else " · NEON 声码器") + (e.grey?.let { greyNote(it, earlyVoc.kind) } ?: "")
                benchSummary = hotSummary(e.ms, false, note)
                benchCfg = "${earlyVoc.kind};${if (hubertNpu) 1 else 0}"
                L.i("live 热切换：已换上 $pick + ${earlyVoc.kind} 声码器（块长 ${BLOCK * 10}ms，没有 ORT 过渡），从开始切换到出声 ${ms(t0)}ms，旧音色一直出声到换上为止")
                onLive()
                return null
            }
            benchSummary = hotSummary(ortMs1, cp != null, early?.grey?.let { greyNote(it, "ORT") } ?: "") + if (wantVoc && early == null) " · 声码器准备中" else ""
            benchCfg = "ORT;${if (hubertNpu) 1 else 0}"
            L.i("live 热切换：已换上 $pick（ORT 整图出声，块长 ${BLOCK * 10}ms），从开始切换到出声 ${ms(t0)}ms，旧音色一直出声到换上为止")
            onLive()
            if (!wantVoc) return null
            // 已在后台准备过（npuFirst）且结果是「不可用」：原逻辑就是留在 ORT 整图，不再重试一遍。
            // 例外：因 Java 堆不够（新旧音色并存）失败的，旧音色此时已释放，重试一次（12-13 iQOO Neo9 Pro 热切换杂音）
            val oomRetry = early?.oom == true && !stale()
            if (early != null && !oomRetry) return null
            if (oomRetry) {
                System.gc()
                L.i("live 热切换：旧音色已释放（${NeonVocoder.heapLine()}），重试新音色的 NPU 声码器，期间 ORT 整图出声")
                onLog("重试 NPU 声码器 …")
            }
            // ---- 阶段 2：后台准备 NEON / NPU 声码器（与推理并行，测速偏慢但两边同样偏慢）
            val tv = System.nanoTime()
            val ortMs = if (liveBackend == null && vocoder == 0 && !stale()) runCatching {
                runOrt(ns, ph, pi, pf); val t = System.nanoTime(); repeat(3) { runOrt(ns, ph, pi, pf) }; (System.nanoTime() - t) / 3_000_000
            }.getOrDefault(-1L) else ortMs1
            val cands = ArrayList<Pair<VocPath, Long>>()
            var grey: Double? = null
            var greyPick: VocPath? = null
            if (prep != null && !oomRetry) {
                // 超时没等到的后台准备：等它做完再按原来的方式换上（期间 ORT 整图出声）
                val r = awaitNativeWork { prep.get() }
                r.vp?.let { vp -> cands += vp to r.ms; if (r.grey != null) greyPick = vp }
                grey = r.grey
            } else {
                if ((vocoder == 0 || vocoder == 2) && (liveBackend == null || liveBackend == "NEON") && !stale()) runCatching { buildVoc(f, ns) }.onFailure { L.e("live NEON 声码器准备失败", it) }.getOrNull()
                    ?.let { vp -> bench(vp)?.let { cands += vp to it } ?: vp.close() }
                npuFail.set(null); vocFailMark = ""
                if ((vocoder == 0 || vocoder == 3) && (liveBackend == null || liveBackend == "NPU") && !stale()) runCatching { buildNpu(f, ns, ph, pi, pf) }.onFailure { npuFail.set("error"); L.e("live NPU 声码器准备失败", it) }.getOrNull()
                    ?.let { vp -> bench(vp)?.let { cands += vp to it } ?: vp.close() }
                // 延迟高反馈 12-21：设置是 NPU、天玑 NPU 声码器本身不可用 → 先试 NEON（同 load）
                if (cands.none { it.first.kind == "NPU" } && npuVocFailed() && !stale()) {
                    var neon = cands.firstOrNull { it.first.kind == "NEON" }
                    if (neon == null) runCatching { buildVoc(f, ns) }.onFailure { L.e("live NEON 声码器准备失败（NPU 声码器不可用的退路）", it) }.getOrNull()
                        ?.let { vp -> bench(vp)?.let { ms -> neon = vp to ms; cands += vp to ms } ?: vp.close() }
                    val choice = NpuVocFallback.choose(neon?.second, ortMs)
                    L.w("RVC_NPU_FALLBACK reason=${npuFail.get()} neonMs=${neon?.second ?: "-"} ortMs=$ortMs blockMs=${(nl - XF_FR) * 10} choice=$choice（热切换）")
                    vocFailMark = NPU_VOC_FAIL_NOTE
                    if (choice == NpuVocFallback.Choice.NEON) greyPick = neon?.first
                }
                // 自动：NPU 灰区没通过且 NEON 跟得上 → 用 NEON（rt-overload）
                if (vocoder == 0 && cands.none { it.first.kind == "NPU" }) npuGrey.get()?.takeIf { RvcNpuGrey.grey(it) }?.let { snr ->
                    grey = snr
                    val neon = cands.firstOrNull { it.first.kind == "NEON" }
                    val choice = RvcNpuGrey.choose(snr, neon?.second, lastFeatMs.takeIf { it > 0 } ?: benchFeatMs, (nl - XF_FR) * 10, serial)
                    L.w("RVC_NPU_GREY snr=${"%.1f".format(snr)} neonMs=${neon?.second ?: "-"} blockMs=${(nl - XF_FR) * 10} choice=$choice（热切换）")
                    if (choice == RvcNpuGrey.Choice.NEON) greyPick = neon?.first
                }
            }
            val forced = cands.firstOrNull { it.first === greyPick } ?: cands.firstOrNull { it.first.kind == liveBackend || (vocoder == 2 && it.first.kind == "NEON") || (vocoder == 3 && it.first.kind == "NPU") }
            val best = forced ?: cands.minByOrNull { it.second }?.takeIf { ortMs < 0 || it.second * 100 < ortMs * 95 }
            for ((vp, _) in cands) if (vp !== best?.first) vp.close()
            if (best == null || stale()) {
                best?.first?.close()
                benchSummary = hotSummary(ortMs, false, grey?.let { greyNote(it, "ORT") } ?: "")
                L.i(if (stale()) "live 热切换：声码器准备被新的切换/停止取代，留在 ORT 整图" else "live 声码器：用 ORT 整图（${ortMs}ms）${if (cands.isNotEmpty()) "，拆分通路不更快" else ""}")
                return null
            }
            val ok = java.util.concurrent.CountDownLatch(1)
            val put = AtomicInteger(0) // 0 pending, 1 owned by synth, 2 abandoned by caller
            val splitHints = snapshotHintPools(ns, best.first)
            synExec.execute {
                if (netG === ns && running && !stale() && put.compareAndSet(0, 1)) {
                    voc = best.first; startT = System.nanoTime(); synchronized(trouble) { trouble.clear() }
                    bindHintPools(splitHints)
                }
                ok.countDown()
            }
            runCatching { ok.await(5, java.util.concurrent.TimeUnit.SECONDS) }
            if (put.compareAndSet(0, 2)) { best.first.close(); benchSummary = hotSummary(ortMs, false, ""); L.i("live 热切换：新声码器已作废"); return null }
            val note = (if (best.first.kind == "NPU") " · NPU 声码器" else " · NEON 声码器") + (grey?.let { greyNote(it, best.first.kind) } ?: "")
            benchSummary = hotSummary(best.second, false, note)
            benchCfg = "${best.first.kind};${if (hubertNpu) 1 else 0}"
            L.i("live 热切换：声码器换成 ${best.first.kind}${if (liveBackend != null && vocoder == 0) "（复用准备结果）" else if (forced != null) "（设置指定）" else "（${best.second}ms，ORT 整图 ${ortMs}ms）"}，后台准备用时 ${ms(tv)}ms（期间 ORT 整图出声）")
            return null
        } finally { if (!owned) { runCatching { newHub?.closeOwned() }; runCatching { newMtkHub?.close() }; runCatching { ns.closeOwned() } } }
    }

    /** 热切换后台准备的声码器（rt-overload）：[vp] = null 表示不可用；[grey] = NPU 灰区退到 NEON / ORT 时的校验 SNR */
    private class HotVoc(val vp: VocPath?, val ms: Long, val grey: Double?, val oom: Boolean = false)

    /**
     * 热切换前在后台（live-hot-voc 线程）给新音色准备 NPU 声码器并试跑；NPU 校验落在灰区时改试 NEON fp16，跟得上才用。
     * 旧音色在这期间照常推理（两个 QNN 会话同时存在，真机未验证）。
     */
    private fun prepareHotNpu(f: Any?, ns: OrtSession, ph: FloatArray, pi: LongArray, pf: FloatArray, frames: Int,
                              bench: (VocPath) -> Long?): HotVoc {
        val blockMs = (frames - XF_FR) * 10
        NeonVocoder.lastOom = false
        var oom = false
        npuFail.set(null); vocFailMark = ""
        val npu = runCatching { buildNpu(f, ns, ph, pi, pf) }.onFailure {
            if (it !is OutOfMemoryError) npuFail.set("error")
            if (it is OutOfMemoryError) oom = true
            L.e("live NPU 声码器准备失败${if (it is OutOfMemoryError) "（内存不足：${NeonVocoder.heapLine()}，旧音色释放后重试）" else ""}", it)
        }.getOrNull()
        if (NeonVocoder.lastOom) oom = true
        if (npu == null && oom) return HotVoc(null, 0, null, oom = true)
        if (npu != null) {
            val ms = bench(npu) ?: run { npu.close(); return HotVoc(null, 0, null) }
            return HotVoc(npu, ms, null)
        }
        // 延迟高反馈 12-21：天玑 NPU 声码器本身不可用 → 先试 NEON；这里没有 ORT 测速，按灰区同一口径（跟得上块长才用）
        if (npuVocFailed()) {
            val neon = runCatching { buildVoc(f, ns) }.onFailure { L.e("live NEON 声码器准备失败（NPU 声码器不可用的退路）", it) }.getOrNull()
            val neonMs = neon?.let(bench)
            val ok = RvcNpuGrey.keepsUp(neonMs, lastFeatMs.takeIf { it > 0 } ?: benchFeatMs, blockMs, serial)
            L.w("RVC_NPU_FALLBACK reason=${npuFail.get()} neonMs=${neonMs ?: "-"} blockMs=$blockMs serial=$serial choice=${if (ok) "NEON" else "ORT"}（热切换，后台准备）")
            vocFailMark = NPU_VOC_FAIL_NOTE
            if (ok && neon != null && neonMs != null) return HotVoc(neon, neonMs, null)
            neon?.close()
            return HotVoc(null, 0, null)
        }
        val snr = npuGrey.get()?.takeIf { RvcNpuGrey.grey(it) } ?: return HotVoc(null, 0, null)
        val neon = runCatching { buildVoc(f, ns) }.onFailure { L.e("live NEON 声码器准备失败（NPU 灰区退路）", it) }.getOrNull()
        val neonMs = neon?.let(bench)
        val choice = RvcNpuGrey.choose(snr, neonMs, lastFeatMs.takeIf { it > 0 } ?: benchFeatMs, blockMs, serial)
        L.w("RVC_NPU_GREY snr=${"%.1f".format(snr)} neonMs=${neonMs ?: "-"} blockMs=$blockMs serial=$serial choice=$choice（热切换，后台准备）")
        if (choice == RvcNpuGrey.Choice.NEON && neon != null && neonMs != null) return HotVoc(neon, neonMs, snr)
        neon?.close()
        return HotVoc(null, 0, snr)
    }

    /** 与 [load] 末尾同格式的测速摘要（热切换用；特征耗时沿用上次测速） */
    private fun hotSummary(synMs: Long, compat: Boolean, vocNote: String): String {
        val featMs = benchFeatMs
        val tn = if (BLOCK <= 25) "高级" else if (BLOCK <= 30) "标准" else "省电"
        return (if (compat) "兼容模式·" else "") + "${tn}档：每步 ${BLOCK * 10}ms · 特征 ${featMs}ms · 合成 ${synMs}ms · 初筛估算负载 ${"%.0f".format((if (serial) synMs + featMs else maxOf(synMs, featMs)) * 100.0 / (BLOCK * 10))}%${if (serial) " · 串行" else ""}${if (f0?.kind == 1) " · 音高 FCPE" else ""}$vocNote$vocFailMark"
    }

    fun stop() {
        mv2?.let { m -> if (m.loaded) { m.stop(); running = false; return } }
        if (running) L.i("live 停止：共 $blkSeq 块，丢 $dropped，静音 $gated" + if (spk.blocked > 0) "，声纹压低 ${spk.blocked}" else "")
        synchronized(trouble) {
            if (running) {
                running = false
                tierBoundary?.captureReady?.complete(null)
                synExec.execute { hint.close(); discardStandard(); originalStandard = null; tierTrial.reset() }
            }
        }
        pump?.interrupt()
    }

    private fun awaitStoppedWork() {
        awaitNativeWork { pump?.join() }
        awaitNativeWork { shiftWorker?.join() }
        // Features enqueue synth work; drain in producer order before swapping I/O or freeing native handles.
        featExec.measure {}
        synExec.measure { discardStandard(); tierCleanup }.join()
        pump = null; shiftWorker = null
    }

    /**
     * 换音色：只关合成器会话，HuBERT/RMVPE 留着（下次 [load] 只加载新合成器，切音色快、内存峰值低）。
     * 正在跑就先停，等在途块结束再关。
     */
    fun dropSynth() {
        stop()
        // A first voice selection can mark a brand-new engine dirty before its affinity policy is configured.
        if (pump == null && shiftWorker == null && netG == null && voc == null && parkedVoc == null) return
        awaitStoppedWork()
        runCatching { voc?.close() }; voc = null; runCatching { parkedVoc?.close() }; parkedVoc = null; runCatching { netG?.closeOwned() }; netG = null
        curName = null; noB50Logged = false; temporaryTier = false; resumedTier = false; index = null
        L.i("live 换音色：保留特征模型，只重载合成器")
    }

    fun release() {
        mv2Drop()
        if (featExec.isShutdown) {
            check(affinity.verifyReleased()) { "释放后线程亲和性核验失败：${affinity.report()}" }
            return
        }
        retiring = true
        val t0 = System.nanoTime()
        fun ms(a: Long) = (System.nanoTime() - a) / 1_000_000
        stop()
        // a16fix：先让在路上的音高热切换收尾，再过特征 / 合成线程栅栏，之后才关会话（关会话时没有线程在用它们）
        val swapMs = quiesceF0Swap()
        val t1 = System.nanoTime()
        awaitStoppedWork()
        val stopMs = ms(t1)
        val t2 = System.nanoTime()
        runCatching { gtIn.close() }
        synExec.measure { hint.close(); phLocal.get()?.second?.close(); phLocal.remove() }
        spk.close()
        runCatching { hubert?.closeOwned() }; runCatching { f0?.s?.closeOwned() }; runCatching { voc?.close() }
        runCatching { parkedVoc?.close() }; parkedVoc = null
        runCatching { netG?.closeOwned() }
        hubert = null; f0 = null; voc = null; netG = null; hubertNpu = false
        runCatching { mtkHub?.close() }; mtkHub = null
        runCatching { mtkRm?.close() }; mtkRm = null
        dropParkedNpu(); hubSlow.reset(); rmSlow.reset()
        index = null
        val closeMs = ms(t2)
        val t3 = System.nanoTime()
        featExec.shutdown(); synExec.shutdown()
        awaitExecutorExit(featExec, "live-feat") { featThread }
        awaitExecutorExit(synExec, "live-syn") { null }
        L.i("live 释放完成：共 ${ms(t0)}ms（等音高热切换 ${swapMs}ms · 停流 ${stopMs}ms · 关会话 ${closeMs}ms · 线程退出 ${ms(t3)}ms）")
        check(affinity.verifyReleased()) { "释放后线程亲和性核验失败：${affinity.report()}" }
    }

    /**
     * 等执行器线程退出。超过 [ReleaseWait.WARN_MS] 只记一行（线程状态 + 栈顶），然后继续等：
     * 只记一次，持锁线程的日志算「有进展」，多记会让注入进程的卡死监控永远不触发。
     */
    private fun awaitExecutorExit(ex: java.util.concurrent.ExecutorService, name: String, worker: () -> Thread?) {
        val warned = awaitNativeWork { ex.awaitTermination(ReleaseWait.WARN_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
        if (warned) return
        val th = worker()
        L.w("live 释放：$name 线程 ${ReleaseWait.WARN_MS / 1000} s 还没退出（${th?.state ?: "?"}）" +
            (th?.let { " 栈顶 " + ReleaseWait.top(it.stackTrace.map { f -> "${f.className.substringAfterLast('.')}.${f.methodName}" }) } ?: ""))
        awaitNativeWork { ex.awaitTermination(Long.MAX_VALUE, java.util.concurrent.TimeUnit.NANOSECONDS) }
    }

    /** Release the optional retrieval index under heap pressure; the current block retains its own reference. */
    fun trimMemory(): String {
        val ix = index ?: return ""
        index = null
        L.w("live 内存吃紧：释放检索索引（${ix.ntotal} 条 × ${ix.d} 维），本次跳过检索")
        return "检索索引 ${ix.ntotal}×${ix.d}"
    }

    private fun pumpLoop() {
        val inputPace = RvcInputPace(SR)
        var previousOverwrite = (io as? BufferedIo)?.overwrittenInputSamples() ?: 0
        fun nextStep(): Int {
            val boundary = tierBoundary ?: return BLOCK_S
            if (!boundary.captureReady.isDone) {
                L.i("RVC_TIER_TRIAL action=CAPTURE_SWITCH toMs=${boundary.samples * 1000 / SR}")
                boundary.captureReady.complete(null)
            }
            return boundary.samples
        }
        var collecting = BLOCK_S
        while (running) {
            val tp = System.nanoTime()
            if (fresh == 0) collecting = nextStep()
            val raw = io?.pull(collecting - fresh) ?: ShortArray(0)
            val pullMs = (System.nanoTime() - tp) / 1_000_000
            if (lastPullT != 0L && raw.isNotEmpty()) pullGapMax = maxOf(pullGapMax, (tp - lastPullT) / 1_000_000)
            if (raw.isNotEmpty()) { lastPullT = tp; pulls++; pullSamples += raw.size }
            // 声纹聚焦（Alkove）：AEC 已在 shell 录音线程做完（micRing 里就是 AEC 后的声音）；这里在历史窗 / 输入降噪 /
            // 声纹门限 / RVC 之前处理。输出只含已就绪样本（开头少约一跳），出错由 AlkoveFocus 自己旁路成原始 PCM
            // 2.1.1-alpha.6：聚焦在独立线程处理，这里只入队、取已处理好的样本，不再同步等待；关掉时把它队列里剩下的送完
            val fc = focus
            val got = if (fc != null && raw.isNotEmpty() && (fc.enabled || fc.pending())) fc.process(raw) else raw
            if (pullMs > 30) L.w("live 拉取慢：${pullMs}ms")
            if (tp - pumpStatT > 5_000_000_000L) {
                if (pumpStatT != 0L) L.m("live 拉取/5s 次数=$pulls 样本=${pullSamples * 1000 / SR}ms 最大间隔=${pullGapMax}ms 在途=${blockOrder.pending}" +
                    if (gtIn.active || gtNs > 0) " GTCRN 采集线程耗时=${gtNs / 1_000_000}ms/5s 帧=${gtIn.frames} 非有限=${gtIn.badFrames}" else "")
                pumpStatT = tp; pulls = 0; pullSamples = 0; pullGapMax = 0; gtNs = 0
            }
            if (raw.isEmpty()) { try { Thread.sleep(15) } catch (_: InterruptedException) { return }; continue }
            if (got.isEmpty()) continue   // 聚焦：样本还在处理线程 / Alkove 的 16 ms 跳里
            if (spk.active) spk.feed(got)
            val voiceEnd = spk.mark()
            var pos = 0
            while (pos < got.size && running) {
                val measured = replay
                if (measured != null && blkSeq >= measured.blocks) break
                if (fresh == 0) collecting = nextStep()
                val step = collecting
                val take = minOf(step - fresh, got.size - pos)
                history.append(got, pos, take)
                // 输入降噪 GTCRN：与历史窗同步喂（关着时只记样本数），在这条采集线程上逐 hop 推理
                // 超时自动旁路：连续超预算 → 本次改用轻量算法（与加载 / 推理失败同一条退路），声音不断
                if (gtGuard.rearmIfAsked()) L.i("输入降噪 GTCRN：超时旁路已清零，重新启用")
                val useGt = denoiseIn && denoiseAlgo == DN_GTCRN && !gtFailed && !gtGuard.bypassed
                if (useGt || gtIn.active) {
                    val tg0 = System.nanoTime()
                    try { gtIn.append(got, pos, take, useGt, denoiseDry) }
                    catch (e: Throwable) { gtFailed = true; runCatching { gtIn.close() }; L.e("输入降噪 GTCRN 失败，本次改用轻量算法", e) }
                    val el = System.nanoTime() - tg0
                    gtNs += el
                    if (useGt && gtGuard.feed(el, take * 1_000_000_000L / SR)) L.w("输入降噪 GTCRN 超时，自动旁路（本次改用轻量算法）：${gtGuard.describeTrip()}")
                } else gtIn.append(got, pos, take, false, 0f)
                pos += take; fresh += take; sinceSub += take; pulledTotal += take
                if (fresh < step) break
                fresh = 0
                val id = ++blkSeq
                val readyNs = replay?.readyNs(id) ?: System.nanoTime()
                // 27 版调度（alpha.27 c29129b 原样）：在途满了就丢这一块、补一块静音，不排队等名额
                val legacyAdmit = !adaptiveCpu && replay == null && !offlineMode
                val block = if (!legacyAdmit) blockOrder.acquire(step) else {
                    val cap = Rvc27Admit.cap(System.nanoTime() - startT, steadyHeadroom())
                    if (cap == 3 && blockOrder.pending == 2 && System.nanoTime() - startT >= 2_000_000_000L) {
                        spikeTolerated++
                        if (spikeTolerated % 20 == 1L) L.i("live 块#$id 尖峰容忍：在途 2 块但稳态有余量，多排 1 块不丢（累计 $spikeTolerated 次）")
                    }
                    blockOrder.tryAcquire(step, cap) ?: run {
                        synchronized(this) { dropped++; admitDrops++; noteAdmit(true) }
                        L.w("live 块#$id 丢弃：处理跟不上（在途 ${blockOrder.pending}），按顺序补静音 ${step * 1000 / SR}ms（淡出/淡入）")
                        // after-212a3：以前在这里直接 push 整块全零——在途的 2–3 块还没送出，静音会插到它们前面（顺序错位），
                        // 两头都是硬切，用户听到的「电音」。改为跟在在途块后面按顺序送出，并走 emit()：前一块尾巴淡出、下一块头淡入（XF）
                        runCatching { featExec.execute { runCatching { synExec.execute { try { if (running) emit(FloatArray(step + XF)) } catch (e: Exception) { L.e("丢块补静音失败", e) } } } } }
                        noteTrouble("丢块")
                        null
                    }
                }
                if (block == null) continue
                val buffered = io as? BufferedIo
                val queued0 = buffered?.queuedInputSamples() ?: 0
                val overwrite = buffered?.overwrittenInputSamples() ?: 0L
                val blockMs = step * 1000 / SR
                if (block.waitNs > 0) {
                    L.m("RVC_BACKPRESSURE block=$id waitMs=${block.waitNs / 1_000_000} inputQueuedSamples=$queued0 blockMs=$blockMs")
                }
                if (overwrite > previousOverwrite) {
                    L.w("RVC_CAPTURE_OVERRUN block=$id lostSamples=${overwrite - previousOverwrite} totalSamples=$overwrite")
                }
                previousOverwrite = overwrite
                // 输入积压处理（alpha.31，RvcBacklog；取代 alpha.30 固定的 1.5 块丢最旧）：积压超过上限时
                // ① 先压缩积压里的句间静音（低于静音门限的长停顿），追平到 1 块；② 仍超上限才丢说话段（最旧整块，淡入淡出），单独计数。
                // 测速回放 / 离线 / 档位切换的边界块不处理（回放要量的就是真实积压；边界块的块长与采集不一致）
                var capDrop = 0
                var silCut = 0
                val mode = backlogMode
                if (buffered != null && replay == null && !offlineMode && step == BLOCK_S && mode != RvcBacklog.OFF) {
                    val since = (System.nanoTime() - runStartNs) / 1_000_000
                    val fade = SR * RvcBacklog.FADE_MS / 1000
                    val silWant = RvcBacklog.silenceWant(mode, queued0, step, since)
                    if (silWant > 0) {
                        silCut = buffered.compressQueuedSilence(fade, silWant, gateDb, fade)
                        if (silCut > 0) {
                            synchronized(this) { silenceTrimmedSamples += silCut; stSilMs += silCut * 1000L / SR }
                            L.i("RVC_BACKLOG_SILENCE block=$id trimmedMs=${silCut * 1000 / SR} queuedMs=${queued0 * 1000 / SR} limitMs=${RvcBacklog.limitSamples(mode, step) * 1000 / SR} " +
                                "gateDb=${gateDb} totalMs=${silenceTrimmedSamples * 1000 / SR}（积压超过上限，先压缩句间静音）")
                        }
                    }
                    val left = (queued0 - silCut).coerceAtLeast(0)
                    val hold = RvcBacklog.hold(targetRec, if (targetOpenNs == 0L) Long.MAX_VALUE else (System.nanoTime() - targetOpenNs) / 1_000_000)
                    val want = RvcBacklog.speechDrop(mode, left, step, SR, since, hold)
                    if (want > 0) {
                        capDrop = buffered.dropQueuedInput(fade, want, fade)
                        if (capDrop > 0) {
                            val blocks = (capDrop + step - 1) / step
                            synchronized(this) { dropped += blocks; capDrops += blocks; capDroppedSamples += capDrop; stCapDrops += blocks; stCapMs += capDrop * 1000L / SR }
                            L.w("RVC_INPUT_CAP block=$id droppedMs=${capDrop * 1000 / SR} queuedMs=${queued0 * 1000 / SR} afterSilenceMs=${left * 1000 / SR} " +
                                "limitMs=${RvcBacklog.limitSamples(mode, step) * 1000 / SR} mode=${RvcBacklog.label(mode)} fadeMs=${RvcBacklog.FADE_MS} inFlight=${blockOrder.pending} " +
                                "totalDrops=$capDrops totalDroppedMs=${capDroppedSamples * 1000 / SR} speechDroppedSamples=$capDroppedSamples targetRec=$targetRec hold=$hold" +
                                "（压缩静音后积压仍超过上限，丢掉最旧 ${capDrop * 1000 / SR}ms 说话段）")
                            // 无测速配置时与 alpha.26 的「丢块」一样计入 10 s 内三次的降负判断（considerRecovery → 换更大块长）。
                            // 有测速配置（天玑）时不计：配置的停用仍按它原来的健康判断，不因这里新增的丢块提前停用
                            if (profile == null) noteTrouble("输入积压超上限丢块")
                        }
                    }
                }
                val queued = queued0 - silCut
                val qMs = (queued - capDrop).coerceAtLeast(0) * 1000L / SR
                synchronized(this) { stQueue.add(queued0 * 1000L / SR); stWait.add(block.waitNs / 1_000_000) }
                if (buffered != null && replay == null && !offlineMode && step == BLOCK_S) {
                    val now = System.nanoTime()
                    // 丢掉的录音和被覆盖的一样算「丢失」：否则上限把积压压住后，持续过载就不再触发降档
                    // 压缩掉的静音也算「丢失」：持续过载时仍要能触发降档
                    if (inputPace.slowing(step, queued - capDrop, overwrite + capDroppedSamples + silenceTrimmedSamples, now)) {
                        lastInputOverloadNs = now
                        L.m("RVC_INPUT_PRESSURE block=$id blockMs=$blockMs admittedMs=${3 * blockMs} " +
                            "elapsedMs=${inputPace.elapsedMs} queuedMs=${queued * 1000 / SR} " +
                            "growthMs=${inputPace.growthSamples * 1000 / SR}")
                        considerRecovery("采集积压持续增长：接收 ${3 * blockMs}ms 音频用时 ${inputPace.elapsedMs}ms",
                            sustained = true, inputOverload = true)
                    }
                }
                val win = history.snapshot()
                val dnSnap = if (gtIn.active) gtIn.snapshot() else null
                val adv = sinceSub; sinceSub = 0
                submit(block, win, id, readyNs, adv, voiceEnd - (got.size - pos), pulledTotal, qMs, dnSnap)
            }
        }
    }

    /** 按采集实际推进量更新输入降噪历史。 */
    private fun denoiseWindow(win48: FloatArray, adv: Int): FloatArray {
        tgIn.appendWindow(win48, dnHist, adv, dnFresh)
        dnFresh = false
        return dnHist
    }

    /** 跳过推理的块（静音门限 / 声纹门限）：送一块静音，按最近一块真实推理的延迟送出 */
    private fun emitSilence(block: RvcBlockOrder.Block, tAvail: Long, inEnd: Long = -1L, tStart: Long = tAvail,
                            gateQuiet: Boolean = false) {
        // 静音块也要按真实推理的延迟送出：否则静音→说话时输出时间轴突然往后跳一个推理延迟（~360ms），
        // shell 侧先断流再积压，积压被裁掉就是「说到一半被吞」（alpha103 真机日志）
        synExec.execute {
            try {
                if (protectFirstSpeech && gateQuiet) awaitingSpeechAfterQuiet = true
                val cold = protectFirstSpeech && gateQuiet && lastLagMs == 0L
                val target = if (cold) firstSpeechBenchMs else lastLagMs
                val elapsedMs = (System.nanoTime() - tAvail) / 1_000_000
                val credit = if (adaptiveCpu && target > elapsedMs)
                    (io as? BufferedIo)?.silencePaceCredit(block.samples) ?: 0 else 0
                val plannedMs = minOf(target - elapsedMs, block.samples * 2000L / SR) - credit * 1000L / SR
                val outputSamples = if (cold && plannedMs > 0) (io as? BufferedIo)?.firstSpeechOutputSamples() else null
                val waitMs = rvcSilenceWaitMs(plannedMs, outputSamples, SR)
                if (running && waitMs > 0) Thread.sleep(waitMs)
                if (credit > 0 && L.enabled) L.m("RVC_SILENCE_PACE creditSamples=$credit waitMs=${waitMs.coerceAtLeast(0L)}")
                outGain = 1f
                emit(FloatArray(block.samples + XF))
                expireRuntimeTrial(block.samples * 1000 / SR)
                if (inEnd >= 0) blockTrace?.let { cb -> runCatching { cb(inEnd, block.samples, tAvail, tStart, System.nanoTime(), true) } }
                health.overBudget(false)
            } catch (_: InterruptedException) {
            } finally { blockOrder.finish() }
        }
    }

    private fun inferGap(id: Long, stage: String, blockMs: Int) {
        if (!running) return
        synchronized(this) { dropped++ }
        L.w("live 块#$id 丢弃：$stage 失败，补静音 ${blockMs}ms")
        noteTrouble("$stage 失败")
    }

    /** [vpEnd] = 该块在声纹门限缓冲里的结束位置（SpeakerGate.mark） */
    private fun submit(block: RvcBlockOrder.Block, win48raw: FloatArray, id: Long, tAvail: Long, adv: Int, vpEnd: Long, inEnd: Long, inQueueMs: Long = 0L,
                       dnSnap: LiveInputDenoise.Snap? = null) {
        val blockMs = block.samples * 1000 / SR
        val sh = semis
        featExec.execute {
            var snapLeft = dnSnap
            try {
                val serialBlock = serial
                val t0 = System.nanoTime()
                val waitFeat = (t0 - tAvail) / 1_000_000
                val trace = L.enabled
                // GTCRN：降噪段已在采集线程做好（dnSnap），抽取后覆盖到 16 kHz 窗口上；轻量（或 GTCRN 失败）走原来的 TorchGate
                val cleanInput = denoiseIn && dnSnap == null && (denoiseAlgo == DN_LIGHT || gtFailed || gtGuard.bypassed)
                // 门限用原声判断（降噪会把轻声也压低）；推理用降噪后的窗口。关掉再打开时从头重学噪声谱
                val win48 = if (cleanInput) runCatching { denoiseWindow(win48raw, adv) }.getOrElse { L.e("输入降噪失败", it); denoiseIn = false; win48raw }
                            else { if (!dnFresh) { dnFresh = true; tgIn.reset() }; win48raw }
                val inputDenoiseUs = if (trace && cleanInput) (System.nanoTime() - t0) / 1000 else 0L
                val threshold = gateDb
                val decision = speechGate.inspect(win48raw, block.samples, threshold)
                val db = speechGate.peakDb
                val zeroTail = decision == RvcSpeechGate.Decision.TAIL && hasZeroTail(win48raw, block.samples, XF)
                val quiet = decision == RvcSpeechGate.Decision.QUIET || zeroTail
                if (quiet) quietRun++ else quietRun = 0
                // mtknpu8 静音保温：静音开头一段（KEEP_WARM_MS 内）照常推理但输出静音，大核 / NPU 不降频，
                // 开口第一块不再冷启动（MT6991 实测：静音后第一块 hubert 150 / rmvpe 85 / 前半 130 ms，平时 45 / 20 / 25，14 次断流里 9 次是这个）
                val warm = quiet && keepWarm && quietRun * blockMs <= KEEP_WARM_MS && !spk.active
                if (quiet && !warm) {
                    gated++
                    if (L.enabled) L.m("live 块#$id 静音（${"%.0f".format(db)}dB < $threshold）跳过推理 gate=QUIET blockMs=$blockMs zeroTail=$zeroTail")
                    emitSilence(block, tAvail, inEnd, t0, gateQuiet = true)
                    return@execute
                }
                if (warm) { gated++; if (protectFirstSpeech) awaitingSpeechAfterQuiet = true }
                // 声纹门限：静音门限放行的块，与 HuBERT/RMVPE 并行算声纹（约每 2 块算一次），合成前取结果
                if (spk.active) spk.begin(vpEnd, decision != RvcSpeechGate.Decision.TAIL, threshold)
                val beforeResample = if (trace) System.nanoTime() else 0L
                val a16 = decimator.process(win48, adv)
                val dnTag = if (!trace) "" else if (dnSnap != null) "gtcrn(${dnSnap.from}..${dnSnap.to}/${LiveInputDenoise.WIN16})" else if (cleanInput) "light" else "off"
                snapLeft?.let { gtIn.overlay(a16, it); snapLeft = null }
                val tH = System.nanoTime()
                val pr = protect
                val keepRaw = index != null && indexRate > 0.01f && pr < 0.5f
                val hub = runHubert(a16, index, indexRate, keepRaw = keepRaw, liveBlockMs = BLOCK * 10)
                val phone = hub.phone; val idxMs = hub.indexMs
                val tR = System.nanoTime()
                val f0All = runF0(a16, if (adv % 3 == 0) adv / 3 else 0, inEnd, liveBlockMs = BLOCK * 10)
                check(f0All.isNotEmpty() && f0All.all { it.isFinite() && it >= 0f }) { "基频输出无效" }
                val tE = System.nanoTime()
                lastFeatT = tE
                val f0 = FloatArray(T) { i -> f0All[minOf(i + 1, f0All.size - 1)] }
                // phone 第 i 帧与 f0[i]（= f0All[i+1]）对应；清音帧按 protect 混回未检索的原特征（与文件变声 RvcPipeline 同口径）
                val nProt = hub.raw?.let { micmask.core.Protect.applyFlat(phone, it, emb, T, f0, pr) } ?: -1
                val (pitch, pitchf) = Rmvpe.f0ToPitch(f0, sh)
                lastFeatMs = (System.nanoTime() - t0) / 1_000_000
                val featMs = lastFeatMs
                val tQ = System.nanoTime()
                val voiced = if (trace) f0.count { it > 0f } else 0
                // 2.1.1-alpha.6：判为他人不再整块静音，照常合成后压低 SpeakerGate.ATTEN_DB（渐变）；ATTEN_DB ≤ -60 时退回旧行为
                val vpLow = spk.active && !spk.pass(vpEnd)
                if (vpLow && SpeakerGate.ATTEN_DB <= -60f) {
                    if (spk.blocked % 10 == 1L) L.m("live 块#$id 声纹不符（放行阈值 ${"%.2f".format(spk.threshold)}），跳过合成、输出静音")
                    emitSilence(block, tAvail, inEnd, t0)
                    return@execute
                }
                if (vpLow && spk.blocked % 10 == 1L) L.m("live 块#$id 声纹不符（放行阈值 ${"%.2f".format(spk.threshold)} / 拦截 ${"%.2f".format(spk.blockThreshold)}），压低 ${SpeakerGate.ATTEN_DB.toInt()}dB")
                // 串行：等这块合成完，featExec 才接下一块，两段不同时抢大核
                val done = if (serialBlock) java.util.concurrent.CountDownLatch(1) else null
                synExec.execute {
                    try {
                        val t1 = System.nanoTime()
                        val usedVoc = !useResidentOrt && voc?.owner === netG
                        val pl = phaseLock; if (pl) ph0Now = phAcc
                        val y = fitRvcOutput(runNetG(phone, pitch, pitchf), block.samples + XF)
                        val afterModel = if (trace) System.nanoTime() else 0L
                        if (pl) { var a = phAcc.toDouble(); val o = T - y.size / UPP; for (j in 0 until block.samples / UPP) { val r = pitchf[o + j] / 100.0 + 0.5; a += r - Math.floor(r) - 0.5 }; phAcc = (a - Math.floor(a)).toFloat() }
                        post(y, win48raw, pitchf)
                        val cleanOutput = denoiseOut
                        val beforeDenoise = if (trace && cleanOutput) System.nanoTime() else 0L
                        if (cleanOutput) runCatching { tgOut.process(y, output = y) }.onFailure { L.e("输出降噪失败", it); denoiseOut = false }
                        val outputDenoiseUs = if (trace && cleanOutput) (System.nanoTime() - beforeDenoise) / 1000 else 0L
                        applyGain(y, if (vpLow) attenGain else 1f)
                        if (warm) java.util.Arrays.fill(y, 0f)
                        val t2 = System.nanoTime()
                        lastSynMs = (t2 - t1) / 1_000_000
                        val emitted = emit(y)
                        val t3 = System.nanoTime()
                        blockTrace?.let { cb -> runCatching { cb(inEnd, block.samples, tAvail, t0, t3, warm) } }
                        val lag = (t3 - tAvail) / 1_000_000
                        if (trace) {
                            val tailLevels = if (decision == RvcSpeechGate.Decision.TAIL && emitted != null)
                                " " + tailPcmLevels(win48raw, emitted, XF) else ""
                            val vocTag = if (usedVoc && voc != null) "(前半${lastPreMs}+${voc?.kind}声码器${lastDecMs})" else ""
                            var pk = 0f; for (v in y) pk = maxOf(pk, kotlin.math.abs(v))
                            L.m("live 块#$id in=${"%.0f".format(db)}dB 等待=${waitFeat}ms 重采样=${(tH - t0) / 1_000_000} hubert=${(tR - tH) / 1_000_000}${if (idxMs > 0) "(检索 $idxMs)" else ""} rmvpe=${(tE - tR) / 1_000_000}$f0Tag 特征=${featMs}${if (nProt >= 0) " 保护=$nProt" else ""} " +
                                "排队=${(t1 - tQ) / 1_000_000} 合成=$lastSynMs$vocTag 推送=${(t3 - t2) / 1_000_000} 就绪到推送=${lag}ms 浊音帧=$voiced/$T 峰值=${"%.2f".format(pk)} 在途=${blockOrder.pending} blockMs=$blockMs gate=${if (warm) "WARM" else decision} " +
                                "inputDenoise=$dnTag inputDenoiseUs=$inputDenoiseUs decimateUs=${(tH - beforeResample) / 1000} synthModelUs=${(afterModel - t1) / 1000} synthTailUs=${(t2 - afterModel) / 1000} outputDenoiseUs=$outputDenoiseUs$tailLevels")
                        }
                        // 特征与合成分线程流水，吞吐只看较慢的一段是否超过块长；端到端只是延迟，超过 2 倍块长才提示。5 s 内最多一条
                        val slow = if (serialBlock) featMs + lastSynMs else maxOf(featMs, lastSynMs)
                        val nowW = System.currentTimeMillis()
                        if (!warm && (slow > blockMs || lag > blockMs * 2) && nowW - lastOverWarn > 5000) {
                            lastOverWarn = nowW
                            if (slow > blockMs) L.w("live 块#$id 吞吐超预算：${if (serialBlock) "特征+合成" else if (featMs >= lastSynMs) "特征" else "合成"} ${slow}ms > 块长 ${blockMs}ms，会积压/断音")
                            else L.w("live 块#$id 延迟偏高：就绪到推送 ${lag}ms（块长 ${blockMs}ms）")
                        }
                        lastLagMs = lag
                        if (protectFirstSpeech && emitted != null && decision == RvcSpeechGate.Decision.ACTIVE) awaitingSpeechAfterQuiet = false
                        if (!warm) record(featMs, lastSynMs, lag, blockMs, slow, lag + inQueueMs)
                        if (warm) { /* 保温块不计入统计 / 降档判断 */ } else if (replay != null) {
                            replaySamples += ReplaySample(lag, featMs, lastSynMs, waitFeat, (t1 - tQ) / 1_000_000,
                                (tH - t0) / 1_000_000, (tR - tH) / 1_000_000, (tE - tR) / 1_000_000,
                                (t3 - t2) / 1_000_000, if (usedVoc) lastPreMs else 0, if (usedVoc) lastDecMs else 0)
                        } else if (blockMs == BLOCK * 10 && t3 - startT >= 5_000_000_000L && health.overBudget(slow > blockMs)) {
                            considerRecovery("暖机后连续五块超预算", sustained = true)
                        }
                        // ADPF：关键路径（串行看两段之和，并行看较慢一段），目标默认 = 块长 × 60%（RvcAdpf；开关关掉 = 整块）
                        hint.report(slow * 1_000_000L, RvcAdpf.targetNs(blockMs, adpfTight), affinity.stageTids, activeHintHelpers())
                        if (decision == RvcSpeechGate.Decision.TAIL || warm) expireRuntimeTrial(blockMs)
                        else observeRuntimeSchedule(id, t3, blockMs, serialBlock)
                    } catch (t: Throwable) {
                        L.e("live netg", t)
                        inferGap(id, "合成", blockMs)
                        profileFault("合成失败：${t.message}")
                        if (running) emit(FloatArray(block.samples + XF))
                    } finally { blockOrder.finish(); done?.countDown() }
                }
                done?.let { runCatching { it.await() } }
            } catch (t: Throwable) {
                L.e("live feat", t)
                inferGap(id, "特征", blockMs)
                profileFault("特征失败：${t.message}")
                emitSilence(block, tAvail)
            } finally { gtIn.recycle(snapLeft) }
        }
    }

    @Volatile private var phAcc = 0f

    /**
     * 合成后处理：共振峰偏移（按 f0 的基音同步重叠相加，PSOLA）→ 响度跟随。y 与 win48 末端对齐。
     * 共振峰选「包络（实验）」时这里不做 PSOLA，改在 [emit] 里对交叉淡化后的连续输出流做真包络 warp：
     * y 的头 XF 与上一块尾巴重叠，有状态的流式 STFT 只能接在不重叠的连续流上（仍是变声后位置，在响度跟随 / 输出降噪之后）
     */
    private fun post(y: FloatArray, win48: FloatArray, pitchf: FloatArray) {
        val fm = formant; val rf = rmsFollow
        val n = y.size; val fr = n / UPP; val o = T - fr
        if (formantAlgo != FORMANT_ENV && kotlin.math.abs(fm) >= 0.05f && o >= 0) {
            val r = Math.pow(2.0, fm / 12.0)
            if (psSrc.size < n) { psSrc = FloatArray(n); psAcc = FloatArray(n); psWs = FloatArray(n) }
            val src = psSrc; val acc = psAcc; val ws = psWs
            System.arraycopy(y, 0, src, 0, n); java.util.Arrays.fill(acc, 0, n, 0f); java.util.Arrays.fill(ws, 0, n, 0f)
            var m = 0.0
            while (m < n) {
                val f = pitchf[o + minOf(fr - 1, (m / UPP).toInt())]
                if (f !in 50f..(SR / 2f)) { m += UPP / 2; continue }
                val p = SR / f; val c = m.toInt(); val h = (p / r).toInt().coerceAtLeast(2)
                for (k in -h..h) {
                    val t = c + k; if (t < 0 || t >= n) continue
                    val sp = c + k * r; val i0 = Math.floor(sp).toInt(); val fr2 = (sp - i0).toFloat()
                    val a = if (i0 in 0 until n) src[i0] else 0f; val b = if (i0 + 1 in 0 until n) src[i0 + 1] else 0f
                    val w = (0.5 + 0.5 * cos(PI * k / (h + 1))).toFloat()
                    acc[t] += (a + (b - a) * fr2) * w; ws[t] += w
                }
                m += p
            }
            for (i in 0 until n) {
                val f = pitchf[o + minOf(fr - 1, i / UPP)]
                if (f >= 50f && ws[i] > 0.3f) y[i] = acc[i] / ws[i]
            }
        }
        if (rf > 0.01f && win48.size >= n) {
            val off = win48.size - n
            fun env(x: FloatArray, base: Int, len: Int): FloatArray = FloatArray(fr + 1) { j ->
                val c = j * UPP; val a = maxOf(0, c - 2 * UPP); val b = minOf(len, c + 2 * UPP)
                var e = 0.0; for (i in a until b) { val v = x[base + i]; e += v * v }
                sqrt(e / maxOf(1, b - a)).toFloat()
            }
            val e1 = env(win48, off, n); val e2 = env(y, 0, n)
            for (i in 0 until n) {
                val j = i / UPP; val t = (i % UPP).toFloat() / UPP; val jn = minOf(fr, j + 1)
                val r1 = e1[j] + (e1[jn] - e1[j]) * t; val r2 = e2[j] + (e2[jn] - e2[j]) * t
                y[i] *= Math.pow((r1 / maxOf(r2, 1e-3f)).toDouble(), rf.toDouble()).toFloat().coerceAtMost(8f)
            }
        }
    }

    /** Input includes the overlap. Its emitted duration belongs to the captured block. */
    private fun emit(y: FloatArray): ShortArray? {
        if (!running) return null
        val samples = y.size - XF
        val out = ShortArray(samples)
        val tail = prevTail
        val env = formantAlgo == FORMANT_ENV
        if (env || fenv.active) {
            // 共振峰「包络（实验）」：交叉淡化后的连续流 → 流式真包络 warp（切回 PSOLA / 0 时移相器自己找安静点退回旁路）
            if (fenvBuf.size < samples) fenvBuf = FloatArray(samples)
            val b = fenvBuf
            for (i in 0 until samples) {
                var v = y[i]
                if (i < XF) { val p = tail?.get(i) ?: 0f; v = p * (1f - fadeIn[i]) + v * fadeIn[i] }
                b[i] = v
            }
            fenv.setSemitones(if (env) formant else 0f)
            val t0 = System.nanoTime()
            fenv.process(b, 0, samples)
            val us = (System.nanoTime() - t0) / 1000
            fenvLatMs = if (fenv.active) Math.round(fenv.latencyMs) else 0
            if (fenv.active) {
                synchronized(stFenv) { stFenv.add(us) }
                if (!fenvLogged) { fenvLogged = true; L.i("live 共振峰算法=包络（实验）启用：${"%+.1f".format(formant)} 半音，n_fft ${fenv.nFft} / 帧移 ${fenv.hop} / lifter ${fenv.lifter} / 真包络 ${fenv.iters} 轮，算法延迟 ${fenvLatMs}ms，首块 ${us / 1000.0}ms") }
            } else fenvLogged = false
            for (i in 0 until samples) out[i] = (b[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        } else for (i in out.indices) {
            var v = y[i]
            if (i < XF) {
                val p = tail?.get(i) ?: 0f
                v = p * (1f - fadeIn[i]) + v * fadeIn[i]
            }
            out[i] = (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
        // 尾巴复用同一个缓冲：本块开头已把上一块的尾巴读完（上面的交叉淡化），这里再覆盖
        val tl = y.size - samples
        if (tailBuf.size != tl) tailBuf = FloatArray(tl)
        System.arraycopy(y, samples, tailBuf, 0, tl)
        prevTail = tailBuf
        io?.push(out)
        return out
    }

    /** 包络算法每块耗时（µs），20 块汇总时清空 */
    private val stFenv = ArrayList<Long>()
    private fun fenvSummary(): String = synchronized(stFenv) {
        if (stFenv.isEmpty()) "" else {
            val s = " | 共振峰 包络（实验）${"%+.1f".format(formant)} 半音 每块 p50=${"%.1f".format(RvcReplayClock.percentile(stFenv, .5) / 1000.0)} max=${"%.1f".format(stFenv.max() / 1000.0)}ms 延迟 +${fenvLatMs}ms（${stFenv.size} 块）"
            stFenv.clear(); s
        }
    }
    @Volatile private var hubertNpu = false
    private var hubMs = 0L
    /** 最近一次特征模型推理（含测速 / 预热）的时间 */
    @Volatile private var lastFeatT = 0L

    /**
     * 特征模型预热：弱噪声跑 hubert + rmvpe（不输出），最多 [maxRuns] 次；
     * 第一次明显比测速慢（>1.5 倍）才跑第二次。返回各次耗时说明。
     */
    private fun warmFeat(maxRuns: Int): String {
        val z = java.util.Random(7).let { r -> FloatArray(16320) { (r.nextFloat() - 0.5f) * 0.01f } }
        val parts = ArrayList<String>()
        try {
            for (k in 0 until maxRuns) {
                val a = System.nanoTime(); runHubert(z); val b = System.nanoTime(); runF0(z); val c = System.nanoTime()
                val h = (b - a) / 1_000_000; val r = (c - b) / 1_000_000
                parts += "hubert=${h} ${if (f0?.kind == 1) "fcpe" else "rmvpe"}=${r}ms"
                lastFeatT = c
                if (benchFeatMs > 0 && h + r <= benchFeatMs * 3 / 2) break
            }
        } catch (t: Throwable) { L.e("live 特征预热失败", t); parts += "失败" }
        return parts.joinToString("，")
    }

    /** 骁龙 NPU 跑 HuBERT：成功就替换 CPU 会话，返回新的特征耗时 */
    private fun tryNpuHubert(featMs: Long): Long {
        if (MtkVocoder.supported) return tryMtkHubert(featMs)
        val dir = runCatching { qnnDirProvider?.invoke() }.getOrNull() ?: return featMs
        val f = open(ModelStore.HUBERT) as? File ?: return featMs
        if (!QnnVocoder.init(dir)) return featMs
        val cpu = hubert ?: return featMs
        val t = System.nanoTime()
        // alpha.7 第六版：先试静态图（QnnHubStatic，同音高做法）；它不可用时才走第一版改写（多数机型第一版已被判定不支持）
        val want = featOut()
        if (want !in cpu.outputNames) { L.w("live 骁龙 NPU HuBERT：当前 CPU HuBERT 没有 $want 输出，跳过"); return featMs }
        val samples = mtkHubSamples()
        var stDesc = ""
        val st = runCatching { QnnHubStatic.open(env, dir, f, emb, samples) { x -> ortHubertFlat(cpu, x, want).first } }
            .onFailure { L.e("骁龙 NPU HuBERT 静态图失败", it) }.getOrNull()
        val s = st?.also { stDesc = it.desc }?.session
            ?: QnnHubert.open(env, dir, f, 16320, cpu, want) ?: run { hubNpuNote = if (QnnHubert.knownBad(f) != null) "HuBERT NPU：本机不支持" else "HuBERT NPU：本机不可用"; return featMs }
        val z = samples.first()
        var ms = 0L
        // phone15：试跑出错（如 QNN 6033）时必须关掉这个 QNN 会话再抛出。以前直接抛出、会话泄漏，HTP 资源不释放，
        // 紧接着 NPU 声码器试跑就报 6031（11-28 21:42 性能测试），于是性能测试把声码器钉成了 ORT 整图
        try {
            QnnHubert.run(env, s, z, featOut())
            repeat(3) { val a = System.nanoTime(); QnnHubert.run(env, s, z, featOut()); ms += System.nanoTime() - a }
        } catch (e: Throwable) {
            runCatching { s.close() }
            if (st == null) QnnHubert.markBad(f, "试跑出错：${e.message ?: e.javaClass.simpleName}")
            hubNpuNote = "HuBERT NPU：本机不支持"; throw e
        }
        ms /= 3_000_000
        L.i("live ${if (st != null) "骁龙 NPU HuBERT（静态图）" else "NPU HuBERT"} 就绪：${ms}ms（CPU ${hubMs}ms），用时 ${(System.nanoTime() - t) / 1_000_000}ms${if (stDesc.isNotEmpty()) "；$stDesc" else ""}")
        // 用户明确选了 NPU：不明显变慢就用（同天玑；实时变声里 CPU HuBERT 和合成抢核）
        if (hubMs > 0 && ms >= hubMs * 2) { L.w("live NPU HuBERT 比 CPU 慢一倍以上，不用"); s.close(); hubNpuNote = "HuBERT NPU：比 CPU 慢，未用"; return featMs }
        hubert = s; hubertNpu = true; runCatching { cpu.closeOwned() }
        hubNpuNote = "HuBERT 骁龙 NPU ${ms}ms"
        val nf = if (hubMs > 0) featMs - hubMs + ms else featMs
        benchFeatMs = nf; hubMs = ms
        return nf
    }

    /** 天玑 NPU HuBERT（alpha.7 测试中）；CPU 会话 hubert 仍保留（出错时直接改用，也给 v1/v2 切换用） */
    @Volatile private var mtkHub: MtkHubert.Hub? = null
    /** alpha.8：NPU HuBERT / 音高连续推理出错次数（成功清零；到 [NPU_FAIL_MAX] 才整场回落 CPU） */
    private val hubNpuFails = java.util.concurrent.atomic.AtomicInteger()
    private val rmNpuFails = java.util.concurrent.atomic.AtomicInteger()
    /** 断音反馈 12-22（MT6991 NPU HuBERT 偶发一块约 3 s）：慢返回退避，见 [NpuSlowGuard]。只在特征线程上读写；
     *  退避时 NPU 对象暂存在 parked*（本次会话走 CPU），下次 [start] 时换回再试一次 */
    private val hubSlow = NpuSlowGuard()
    private val rmSlow = NpuSlowGuard()
    @Volatile private var parkedMtkHub: MtkHubert.Hub? = null
    @Volatile private var parkedMtkRm: NpuRmvpe? = null

    /** live 块里 NPU HuBERT / 音高的单次耗时：慢返回计数，到阈值就本次会话改 CPU（[hub] = true 为 HuBERT） */
    private fun noteNpuSlow(hub: Boolean, obj: Any, ms: Long, blockMs: Int) {
        val g = if (hub) hubSlow else rmSlow
        val v = g.note(ms, blockMs, System.nanoTime() / 1_000_000)
        if (v == NpuSlowGuard.Verdict.OK) return
        val what = if (hub) "HuBERT" else "音高"
        L.w("live NPU $what 慢返回：这块 ${ms}ms（预算 ${blockMs}ms，≥${NpuSlowGuard.slowMs(blockMs)}ms 算慢；${NpuSlowGuard.WINDOW_MS / 1000}s 内第 ${g.lastCount} 次，" +
            "累计超出 ${g.lastExcessMs}ms，阈值 ${NpuSlowGuard.SLOW_MAX} 次或 ${NpuSlowGuard.excessMs(blockMs)}ms）；${npuFailCtx()}")
        if (v == NpuSlowGuard.Verdict.SLOW) return
        val park = v == NpuSlowGuard.Verdict.PARK
        if (hub) {
            val mh = obj as MtkHubert.Hub
            if (mtkHub !== mh) return
            mtkHub = null
            if (park) { runCatching { parkedMtkHub?.close() }; parkedMtkHub = mh } else runCatching { mh.close() }
            hubNpuNote = if (park) "HuBERT NPU：慢返回，本次用 CPU" else "HuBERT NPU：多次慢返回，已改用 CPU"
        } else {
            val rm = obj as NpuRmvpe
            if (mtkRm !== rm) return
            mtkRm = null
            if (park) { runCatching { parkedMtkRm?.close() }; parkedMtkRm = rm } else runCatching { rm.close() }
            noteRm(if (park) "音高 NPU：慢返回，本次用 CPU" else "音高 NPU：多次慢返回，已改用 CPU")
        }
        L.w(if (park) "live NPU $what 慢返回退避：本次变声改用 CPU，下次开始变声再试一次 NPU（第 ${g.trips} 次退避）"
            else "live NPU $what 重试后又慢返回：本次运行不再用 NPU，改用 CPU（重启变声服务后再试）")
    }

    /** 开始变声（特征线程上）：上次会话慢返回退避过的 NPU 换回来再试一次 */
    private fun retryParkedNpu() {
        if (hubSlow.sessionStart()) parkedMtkHub?.let { h ->
            parkedMtkHub = null
            if (mtkHub == null && h.dim == emb) { mtkHub = h; hubNpuFails.set(0); L.i("live NPU HuBERT：上次慢返回退避，这次开始变声再试一次 NPU（再慢就本次运行改用 CPU）") }
            else runCatching { h.close() }
        }
        if (rmSlow.sessionStart()) parkedMtkRm?.let { r ->
            parkedMtkRm = null
            if (mtkRm == null && f0?.kind == 0) { mtkRm = r; rmNpuFails.set(0); L.i("live NPU 音高：上次慢返回退避，这次开始变声再试一次 NPU（再慢就本次运行改用 CPU）") }
            else runCatching { r.close() }
        }
    }

    /** 关掉暂存的 NPU 对象（换维度 / 关开关 / 释放） */
    private fun dropParkedNpu(hub: Boolean = true, rm: Boolean = true) {
        if (hub) { parkedMtkHub?.let { runCatching { it.close() } }; parkedMtkHub = null; hubSlow.drop() }
        if (rm) { parkedMtkRm?.let { runCatching { it.close() } }; parkedMtkRm = null; rmSlow.drop() }
    }
    /** NPU 出错时的现场：块长、最近特征/合成耗时、大核频率（前台 App 见同时段「后台诊断」行；查是否被别的 App 抢 NPU / 限频） */
    private fun npuFailCtx(): String = runCatching {
        "块长 ${BLOCK * 10}ms 最近特征 ${lastFeatMs}ms 合成 ${lastSynMs}ms · 大核MHz ${CpuFreq.bigLine()}"
    }.getOrElse { "现场读取失败：${it.javaClass.simpleName}" }

    /** 校验用：测速人声里取 3 段 1.02 s，降到 16 kHz（与 v1 头校验同法）；读不到就用弱噪声 */
    private fun mtkHubSamples(): List<FloatArray> {
        val s = runCatching { BenchmarkSpeech.read48k() }.getOrNull()
        val n48 = MtkHubert.N_IN * 3
        if (s == null || s.size < n48) return listOf(java.util.Random(7).let { r -> FloatArray(MtkHubert.N_IN) { (r.nextFloat() - 0.5f) * 0.1f } })
        return listOf(1, 2, 3).map { q ->
            val off = (s.size - n48) * q / 4
            FloatArray(MtkHubert.N_IN) { i -> val j = off + 3 * i; (s[j].toInt() + s[j + 1] + s[j + 2]) / (3f * 32768) }
        }
    }

    /** 天玑 NPU 跑 HuBERT：成功就在 runHubert 里替代 CPU 会话，返回新的特征耗时 */
    private fun tryMtkHubert(featMs: Long): Long {
        val dim = emb
        if (mtkHub?.dim == dim) return featMs
        // 断音反馈 12-22：本次会话慢返回退避中 / 本次运行已不用 NPU → 留在 CPU（改参数重载不把它换回来）
        if (hubSlow.off) { hubNpuNote = "HuBERT NPU：多次慢返回，本次运行用 CPU"; return featMs }
        if (mtkHub == null && parkedMtkHub?.dim == dim) { hubNpuNote = "HuBERT NPU：慢返回，本次用 CPU"; return featMs }
        dropParkedNpu(rm = false)
        runCatching { mtkHub?.close() }; mtkHub = null
        val f = open(ModelStore.HUBERT) as? File ?: return featMs
        val cpu = hubert ?: return featMs
        val want = if (dim == 256) "feat9" else "feat"
        if (want !in cpu.outputNames) { L.w("live 天玑 NPU HuBERT：当前 CPU HuBERT 没有 $want 输出，跳过"); return featMs }
        val t = System.nanoTime()
        val samples = mtkHubSamples()
        val h = MtkHubert.open(f, dim, samples) { x -> ortHubertFlat(cpu, x, want).first }
            ?: run { hubNpuNote = "HuBERT NPU：本机不可用"; return featMs }
        var ms = 0L
        try {
            val x = samples.first(); h.run(x)
            repeat(3) { val a = System.nanoTime(); h.run(x); ms += System.nanoTime() - a }
        } catch (e: Throwable) { runCatching { h.close() }; hubNpuNote = "HuBERT NPU：试跑出错"; throw e }
        ms /= 3_000_000
        L.i("live 天玑 NPU HuBERT 就绪：${ms}ms（CPU ${hubMs}ms），用时 ${(System.nanoTime() - t) / 1_000_000}ms；${h.desc}")
        // 用户明确选了 NPU：不明显变慢就用（实时变声里 CPU HuBERT 和合成抢核，实测比单独测速慢 1.5–2.5 倍）
        if (hubMs > 0 && ms >= hubMs * 2) { L.w("live 天玑 NPU HuBERT 比 CPU 慢一倍以上，不用"); h.close(); hubNpuNote = "HuBERT NPU：比 CPU 慢，未用"; return featMs }
        mtkHub = h; hubNpuFails.set(0); hubNpuNote = "HuBERT 天玑 NPU ${ms}ms"
        val nf = if (hubMs > 0) featMs - hubMs + ms else featMs
        benchFeatMs = nf; hubMs = ms
        return nf
    }

    /** 天玑 NPU RMVPE（alpha.7 测试中）：卷积段在 NPU，GRU 尾段是单独的小 ORT 会话；CPU 的 RMVPE 会话 f0 仍保留 */
    @Volatile private var mtkRm: NpuRmvpe? = null
    @Volatile private var mtkRmWarnT = -1

    private fun noteRm(s: String) { hubNpuNote = listOf(hubNpuNote, s).filter { it.isNotEmpty() }.joinToString(" · ") }

    /** ORT 跑完整 RMVPE：padMel 之后的 [mel][帧] → salience [t·360] */
    private fun ortRmvpeFlat(s: OrtSession, flat: FloatArray, total: Int): FloatArray {
        OnnxTensor.createTensor(env, RvcFeatureInput.fill(flat), longArrayOf(1, 128, total.toLong())).use { tin ->
            s.run(mapOf(s.inputNames.first() to tin)).use { res -> return (res.get(0) as OnnxTensor).floatBuffer.takeCopiedFloats() }
        }
    }

    /** 天玑 NPU 跑 RMVPE 卷积段：成功就在 runRmvpe 里替代 CPU 会话（帧数相同时），返回新的特征耗时 */
    private fun tryMtkRmvpe(featMs: Long): Long {
        val cpu = f0?.takeIf { it.kind == 0 }?.s ?: return featMs
        val samples = mtkHubSamples()
        val mels = samples.map { Rmvpe.padMel(Mel.logMel(it)) }
        val frames = Mel.logMel(samples[0])[0].size
        val t = mels[0].second
        // 复用上次的 NPU 音高（重启变声 / 换音色）：日志摘要里照样写上
        if (mtkRm?.t == t) { noteRm("音高${if (MtkVocoder.supported) "天玑" else "骁龙"} NPU（沿用）"); return featMs }
        if (rmSlow.off) { noteRm("音高 NPU：多次慢返回，本次运行用 CPU"); return featMs }
        if (mtkRm == null && parkedMtkRm?.t == t) { noteRm("音高 NPU：慢返回，本次用 CPU"); return featMs }
        dropParkedNpu(hub = false)
        runCatching { mtkRm?.close() }; mtkRm = null
        val f = open(ModelStore.RMVPE) as? File ?: return featMs
        val t0 = System.nanoTime()
        val refF: (FloatArray) -> FloatArray = { flat -> ortRmvpeFlat(cpu, flat, t) }
        val mkTail: (File) -> OrtSession = { tf -> affinity.featurePool(effF) { OrtLoad.create(env, tf.absolutePath) { sessionOptions(effF, true) } } }
        val closeTail: (OrtSession) -> Unit = { s -> s.closeOwned() }
        val who = if (MtkVocoder.supported) "天玑" else "骁龙"
        val rm: NpuRmvpe = (if (MtkVocoder.supported) MtkRmvpe.open(f, t, env, mels.map { it.first }, frames, refF, mkTail, closeTail)
            else {
                val dir = runCatching { qnnDirProvider?.invoke() }.getOrNull()
                if (dir == null || !QnnVocoder.init(dir)) { noteRm("音高 NPU：还没有 NPU 组件"); return featMs }
                QnnRmvpe.open(env, dir, f, t, mels.map { it.first }, frames, refF, mkTail, closeTail)
            }) ?: run { noteRm("音高 NPU：本机不可用"); return featMs }
        mtkRm = rm; rmNpuFails.set(0)
        var ms = 0L
        try {
            val x = samples[0]; runF0(x)
            repeat(3) { val a = System.nanoTime(); runF0(x); ms += System.nanoTime() - a }
        } catch (e: Throwable) { mtkRm = null; runCatching { rm.close() }; noteRm("音高 NPU：试跑出错"); throw e }
        if (mtkRm !== rm) { noteRm("音高 NPU：试跑出错"); return featMs }
        ms /= 3_000_000
        L.i("live ${who} NPU 音高（RMVPE）就绪：${ms}ms（含 mel；CPU ${f0Ms}ms），用时 ${(System.nanoTime() - t0) / 1_000_000}ms；${rm.desc}")
        if (f0Ms > 0 && ms >= f0Ms * 2) { L.w("live ${who} NPU 音高比 CPU 慢一倍以上，不用"); mtkRm = null; rm.close(); noteRm("音高 NPU：比 CPU 慢，未用"); return featMs }
        noteRm("音高${who} NPU ${ms}ms")
        val nf = if (f0Ms > 0) featMs - f0Ms + ms else featMs
        benchFeatMs = nf; f0Ms = ms
        return nf
    }

    /** HuBERT 结果：[phone] 已按流式窗口对齐（可能混了检索）；[raw] 仅在 keepRaw 且用了检索时给出同布局的未检索特征（无声段保护用） */
    private class HubertOut(val phone: FloatArray, val indexMs: Long, val raw: FloatArray?) { val first get() = phone }

    private fun runHubert(x: FloatArray, ix: micmask.core.FaissIvfIndex? = null, rate: Float = 0f,
                          s: OrtSession = hubert!!, dimension: Int = emb, keepRaw: Boolean = false, liveBlockMs: Int = 0): HubertOut {
        // alpha.7：天玑 NPU HuBERT（只在「HuBERT 用 NPU」打开且编译、校验都过时有）
        // alpha.8：单次出错只这一块走 CPU，下一块照常试 NPU；连续 NPU_FAIL_MAX 次出错才关掉、本次改用 CPU
        //（12-13 小米 MT6991：切到 QQ 限频时偶发一次 invoke 失败，整场回落 CPU 后跟不上，1748 ms/丢块 35）
        val mh = mtkHub
        val hubT0 = System.nanoTime()
        val npuFlat = if (mh != null && s === hubert && mh.dim == dimension && x.size == mh.n) runCatching { mh.run(x) }
            .onSuccess { hubNpuFails.set(0); if (liveBlockMs > 0) noteNpuSlow(true, mh, (System.nanoTime() - hubT0) / 1_000_000, liveBlockMs) }
            .onFailure { e ->
                val n = hubNpuFails.incrementAndGet()
                if (n >= NPU_FAIL_MAX) {
                    L.e("live 天玑 NPU HuBERT 连续 $n 次推理出错，改用 CPU（本次运行）", e)
                    if (mtkHub === mh) mtkHub = null
                    runCatching { mh.close() }; hubNpuNote = "HuBERT NPU：连续出错，已改用 CPU"
                } else if (n == 1) L.e("live 天玑 NPU HuBERT 推理出错（第 $n 次），这块用 CPU，下块重试 NPU；${npuFailCtx()}", e)
                else L.w("live 天玑 NPU HuBERT 推理出错（连续第 $n 次，${e.javaClass.simpleName}: ${e.message}），这块用 CPU")
            }.getOrNull() else null
        val flat: FloatArray; val d: Int
        if (npuFlat != null) { flat = npuFlat; d = dimension }
        else {
            val want = (if (dimension == 256) "feat9" else "feat").takeIf { it in s.outputNames } ?: s.outputNames.first()
            val r = ortHubertFlat(s, x, want); flat = r.first; d = r.second
        }
        val t = flat.size / d
        require(flat.size.toLong() == t.toLong() * d) { "HuBERT 输出形状异常" }
        var indexMs = 0L
        val mixed = if (ix != null && rate > 0.01f) {
            val rows = Array(t) { i -> flat.copyOfRange(i * d, (i + 1) * d) }
            val started = System.nanoTime()
            ix.mix(rows, rate).also { indexMs = (System.nanoTime() - started) / 1_000_000 }
        } else null
        val raw = if (keepRaw && mixed != null) packHubertPhone(flat, d, T, dimension) else null
        return HubertOut(packHubertPhone(flat, d, T, dimension, mixed), indexMs, raw)
    }

    /** ORT 跑 HuBERT，返回 [T·D] 展平输出和 D */
    private fun ortHubertFlat(s: OrtSession, x: FloatArray, want: String): Pair<FloatArray, Int> {
        val name = s.inputNames.first()
        OnnxTensor.createTensor(env, RvcFeatureInput.fill(x), longArrayOf(1, x.size.toLong())).use { tin ->
            s.run(mapOf(name to tin), setOf(want)).use { res ->
                val o = res.get(0) as OnnxTensor
                val sh = (o.info as TensorInfo).shape
                val t = sh[1].toInt(); val d = sh[2].toInt()
                val flat = o.floatBuffer.takeCopiedFloats()
                require(flat.size.toLong() == t.toLong() * d) { "HuBERT 输出形状异常" }
                return flat to d
            }
        }
    }

    /** 音高：按当前音高会话走 RMVPE 或 FCPE，输出同为 100 帧/秒的 f0（Hz，0 = 清音），1.02 s 窗口 103 帧 */
    private fun runF0(x16: FloatArray, advance: Int = 0, captureEnd: Long? = null, liveBlockMs: Int = 0): FloatArray {
        val p = f0!!
        return if (p.kind == 1) runFcpe(p.s, x16, captureEnd) else runRmvpe(p.s, x16, advance, liveBlockMs)
    }

    /** 加载音高会话：要 FCPE 但文件缺失或加载失败时退回 RMVPE 并记警告 */
    private fun openF0(want: Int, mk: (String, String) -> OrtSession): F0 {
        if (want == 1) {
            val r = runCatching {
                if (open(ModelStore.FCPE) == null) throw IllegalStateException("没有 ${ModelStore.FCPE}（未下载，或下载后还没重新开始变声）")
                mk("FCPE", ModelStore.FCPE)
            }
            r.getOrNull()?.let { return F0(it, 1) }
            L.w("live FCPE 不可用（${r.exceptionOrNull()?.message ?: r.exceptionOrNull()?.javaClass?.simpleName}），用 RMVPE")
        }
        return F0(mk("RMVPE", ModelStore.RMVPE), 0)
    }

    /** 变声中切换音高算法：后台线程建新会话，再到特征线程上换掉旧的并测速（不停流、不重载 HuBERT / 合成器） */
    private fun swapF0Async() {
        val want = f0Want
        Thread({
            val t0 = System.nanoTime()
            var made: F0? = null
            try {
                val th = effF
                // PR #3 合并：音高会话也按特征池的 CPU 亲和性创建（与 load() 里的特征模型一致），关闭用 closeOwned 释放会话选项
                val nf = openF0(want) { _, n ->
                    val f = open(n) ?: throw IllegalStateException("缺模型 $n")
                    affinity.featurePool(th) {
                        when (f) { is File -> OrtLoad.create(env, f) { sessionOptions(th, true) }; else -> OrtLoad.create(env, f.toString()) { sessionOptions(th, true) } }
                    }
                }
                made = nf
                if (want != f0Want || retiring) { runCatching { nf.s.closeOwned() }; return@Thread }   // 又切回去了 / 引擎在释放
                try {
                    featExec.execute {
                        // a16fix：retiring 在 release 的特征线程栅栏之前置位，所以栅栏之后才跑到这里的任务一定看得到它
                        if (retiring || hubert == null || want != f0Want) {
                            runCatching { nf.s.closeOwned() }
                            if (retiring) L.i("live 音高算法热切换取消：引擎正在释放（新引擎按 ${if (want == 1) "FCPE" else "RMVPE"} 加载）")
                            return@execute
                        }
                        val old = f0
                        f0 = nf; f0Tried = want
                        runCatching { old?.s?.closeOwned() }
                        runCatching {
                            val z = java.util.Random(7).let { r -> FloatArray(16320) { (r.nextFloat() - 0.5f) * 0.01f } }
                            runF0(z); var t = 0L
                            repeat(3) { val a = System.nanoTime(); runF0(z); t += System.nanoTime() - a }
                            val ms = t / 3_000_000
                            if (benchFeatMs > 0) benchFeatMs = (benchFeatMs - f0Ms + ms).coerceAtLeast(1)
                            f0Ms = ms
                            L.i("live 音高算法热切换 → ${nf.name}：用时 ${(System.nanoTime() - t0) / 1_000_000}ms，音高 ${ms}ms，特征合计≈${benchFeatMs}ms")
                        }.onFailure { L.e("live 音高算法热切换后测速失败", it) }
                        }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    runCatching { nf.s.closeOwned() }   // 引擎已释放：新会话没人用
                    L.i("live 音高算法热切换取消：引擎已释放（新引擎按 ${if (want == 1) "FCPE" else "RMVPE"} 加载）")
                }
            } catch (t: Throwable) {
                made?.let { m -> if (f0 !== m) runCatching { m.s.closeOwned() } }
                L.e("live 音高算法热切换失败（保留 ${f0?.name}）", t)
            }
        }, "live-f0swap").apply { isDaemon = true; f0Swaps.add(this); start() }
    }

    /** FCPE：Slaney log-mel [1,T,128] → salience [1,T,360] → local_argmax（阈值 0.006） */
    private fun runFcpe(s: OrtSession, x16: FloatArray, captureEnd: Long?): FloatArray {
        val mel = if (captureEnd != null && BLOCK == 30 && CpuPin.qualcomm) {
            val delta = captureEnd - lastFcpeEnd
            val shift = if (lastFcpeEnd > 0 && delta in 1 until WIN48.toLong() && delta % 3L == 0L)
                (delta / 3L).toInt() else 0
            lastFcpeEnd = captureEnd
            streamFcpe.borrowLogMel(x16, shift)
        } else {
            if (captureEnd != null) lastFcpeEnd = 0L
            FcpeMel.logMel(x16)
        }
        val t = FcpeMel.frames(x16.size)
        OnnxTensor.createTensor(env, RvcFeatureInput.fill(mel), longArrayOf(1, t.toLong(), FcpeMel.N_MELS.toLong())).use { tin ->
            s.run(mapOf(s.inputInfo.keys.first() to tin)).use { res ->
                val o = res.get(0) as OnnxTensor
                val sh = (o.info as TensorInfo).shape
                val tt = sh[1].toInt(); val d = sh[2].toInt()
                val all = FloatArray(tt * d); o.floatBuffer.get(all)
                return Fcpe.decode(all, tt)
            }
        }
    }

    private fun runRmvpe(s: OrtSession, x16: FloatArray, advance: Int = 0, liveBlockMs: Int = 0): FloatArray {
        val mel = if (advance > 0) streamMel.logMel(x16, advance) else Mel.logMel(x16)
        val nMels = mel.size
        val frames = mel[0].size
        val (flat, total) = Rmvpe.padMel(mel)
        // alpha.7：天玑 NPU 音高（帧数与图一致时）；出错就关掉，本次及以后改用 CPU 会话
        val rm = mtkRm
        if (rm != null) {
            if (rm.t == total) {
                // alpha.8：同 HuBERT，连续 NPU_FAIL_MAX 次出错才关掉
                val rmT0 = System.nanoTime()
                val r = runCatching { rm.run(flat) }.onSuccess { rmNpuFails.set(0); if (liveBlockMs > 0) noteNpuSlow(false, rm, (System.nanoTime() - rmT0) / 1_000_000, liveBlockMs) }.onFailure { e ->
                    val n = rmNpuFails.incrementAndGet()
                    if (n >= NPU_FAIL_MAX) {
                        L.e("live NPU 音高连续 $n 次推理出错，改用 CPU（本次运行）", e)
                        if (mtkRm === rm) mtkRm = null
                        runCatching { rm.close() }; noteRm("音高 NPU：连续出错，已改用 CPU")
                    } else if (n == 1) L.e("live NPU 音高推理出错（第 $n 次），这块用 CPU，下块重试 NPU；${npuFailCtx()}", e)
                    else L.w("live NPU 音高推理出错（连续第 $n 次，${e.javaClass.simpleName}: ${e.message}），这块用 CPU")
                }.getOrNull()
                if (r != null) return Rmvpe.decode(r, frames, 360)
            } else if (mtkRmWarnT != total) { mtkRmWarnT = total; L.w("live 天玑 NPU 音高：本次 ${total} 帧与图（${rm.t} 帧）不同，这段用 CPU") }
        }
        val name = s.inputNames.first()
        OnnxTensor.createTensor(env, RvcFeatureInput.fill(flat), longArrayOf(1, nMels.toLong(), total.toLong())).use { tin ->
            s.run(mapOf(name to tin)).use { res ->
                val o = res.get(0) as OnnxTensor
                val d = (o.info as TensorInfo).shape[2].toInt()
                val all = o.floatBuffer.takeCopiedFloats()
                require(all.size.toLong() >= total.toLong() * d) { "RMVPE 输出长度不足" }
                return Rmvpe.decode(all, frames, d)
            }
        }
    }

    private fun runNetG(phone: FloatArray, pitch: LongArray, pitchf: FloatArray): FloatArray {
        val s = netG!!
        compatOf(s)?.let { return runCompat(s, it, phone, pitch, pitchf).also { y -> check(RvcReplayClock.validWave(y)) { "兼容合成输出无效" } } }
        parkedVoc?.let { pv ->
            if (voc != null || pv.owner !== s) {
                // 卡顿暂停期间换了音色 / 已有别的声码器：暂停的那个不再用
                parkedVoc = null; runCatching { pv.close() }
            } else if (System.nanoTime() >= parkUntilNs) {
                parkedVoc = null; voc = pv; bindHintPools()
                L.i("live 声码器：卡顿退避结束，换回 ${pv.kind} 再试（下次再卡退避 ${parkBackoffMs / 1000}s）")
            }
        }
        val v = voc
        if (v != null && v.owner === s) {
            if (useResidentOrt) {
                try { return runOrt(s, phone, pitch, pitchf) } catch (e: Exception) {
                    useResidentOrt = false; backendTrial = null
                    bindHintPools()
                    L.w("RVC_BACKEND_TRIAL action=RESTORE active=NEON reason=ort-error ${e.message}")
                }
            }
            val layoutTrial = v.decoderPool?.takeIf { it.separateTrial }
            try {
                val wave = runSplit(v, phone, pitch, pitchf)
                if (v.kind == "NPU" && lastDecMs >= VOC_STALL_MS) noteVocStall(v)
                if (layoutTrial != null && !layoutTrial.separateTrial) {
                    backendTrial = null
                    L.w("RVC_BACKEND_TRIAL action=RESTORE active=NEON fused=${layoutTrial.fusedLayout} reason=layout-error")
                }
                return wave
            } catch (t: Throwable) {
                // 原生通路出错：本次运行退回 ORT 整图，不影响出声
                L.e("live 声码器 ${v.kind} 运行出错，退回 ORT 整图", t)
                if (voc === v) {
                    voc = null
                    bindHintPools()
                    runCatching { v.close() }
                }
                profileFault("${v.kind} 运行失败，回退 ORT")
            }
        }
        return runOrt(s, phone, pitch, pitchf)
    }

    /** alpha.8（ph-1645 小米 MT6991：天玑 NPU 声码器平时 47 ms，偶发单块 2.4–2.8 s，积压超限丢说话段）。不是出错，npuretry 管不到 */
    private fun noteVocStall(v: VocPath) { synchronized(vocStalls) {
        val now = System.nanoTime()
        while (vocStalls.isNotEmpty() && now - vocStalls.first() > VOC_STALL_WINDOW_MS * 1_000_000) vocStalls.removeFirst()
        vocStalls.addLast(now)
        L.w("live NPU 声码器卡顿：这块 ${lastDecMs}ms（${VOC_STALL_WINDOW_MS / 1000}s 内第 ${vocStalls.size} 次）；${npuFailCtx()}")
        if (vocStalls.size < VOC_STALL_MAX || voc !== v) return
        vocStalls.clear()
        voc = null; parkedVoc = v
        parkUntilNs = now + parkBackoffMs * 1_000_000
        L.w("live NPU 声码器 ${VOC_STALL_WINDOW_MS / 1000}s 内卡顿 $VOC_STALL_MAX 次：暂停 ${parkBackoffMs / 1000}s，改 ORT 整图，到时在下一块换回")
        parkBackoffMs = minOf(parkBackoffMs * 2, VOC_PARK_MAX_MS)
        bindHintPools()
    } }

    private fun runOrt(s: OrtSession, phone: FloatArray, pitch: LongArray, pitchf: FloatArray): FloatArray {
        withStreamResult(s, phone, pitch, pitchf) { res ->
            val y = (res.get(0) as OnnxTensor).floatBuffer.takeCopiedFloats()
            check(RvcReplayClock.validWave(y)) { "ORT 合成输出长度或数值异常" }
            return y
        }
    }

    private data class PreOut(val z: FloatArray, val zl: Int, val har: FloatArray, val cond: FloatArray?)

    private fun preRun(v: VocPath, phone: FloatArray, pitch: LongArray, pitchf: FloatArray): PreOut {
        withStreamResult(v.pre, phone, pitch, pitchf) { res ->
            fun get(n: String): OnnxTensor = res.get(n).orElseThrow { IllegalStateException("前半图缺输出 $n") } as OnnxTensor
            val zt = get(v.split.z); val zl = (zt.info as TensorInfo).shape[2].toInt()
            return PreOut(zt.floatBuffer.takeCopiedFloats(), zl, get(v.split.har).floatBuffer.takeCopiedFloats(),
                v.split.cond?.let { get(it).floatBuffer.takeCopiedFloats() })
        }
    }

    private inline fun <R> withStreamResult(s: OrtSession, phone: FloatArray, pitch: LongArray,
            pitchf: FloatArray, read: (OrtSession.Result) -> R): R {
        val buf = RvcSynthInputs.fill(phone, pitch, pitchf)
        val frames = longArrayOf(1, T.toLong())
        OnnxTensor.createTensor(env, buf.phone, longArrayOf(1, T.toLong(), (phone.size / T).toLong())).use { a ->
            OnnxTensor.createTensor(env, buf.pitch, frames).use { b ->
                OnnxTensor.createTensor(env, buf.pitchf, frames).use { c ->
                    return s.run(withPh0(env, s, mapOf("phone" to a, "pitch" to b, "pitchf" to c), ph0Now)).use(read)
                }
            }
        }
    }

    /** ORT 前半图（z / har / cond）→ NEON / NPU 声码器 → 48k 波形 */
    /** [rec]=false：测速用（热切换时与推理并行跑），不改 lastPreMs/lastDecMs、不计入统计；耗时写进 [ms]（前半图, 声码器） */
    private fun runSplit(v: VocPath, phone: FloatArray, pitch: LongArray, pitchf: FloatArray, rec: Boolean = true, ms: LongArray? = null): FloatArray {
        val t0 = System.nanoTime()
        val p = preRun(v, phone, pitch, pitchf)
        val t1 = System.nanoTime()
        val y = v.dec(p.z, p.zl, p.har, p.cond)
        val expected = if (rec && v.owner === netG && !shifting) LEN * UPP else null
        check(RvcReplayClock.validWave(y, expected)) { "${v.kind} 合成输出长度或数值异常" }
        val t2 = System.nanoTime()
        ms?.let { it[0] += (t1 - t0) / 1_000_000; it[1] += (t2 - t1) / 1_000_000 }
        if (!rec) return y
        lastPreMs = (t1 - t0) / 1_000_000; lastDecMs = (t2 - t1) / 1_000_000
        if (running) synchronized(this) { stPre.add(lastPreMs); stDec.add(lastDecMs) }
        return y
    }

    /** 拆分（首次会处理模型）+ 前半图会话；不支持返回 null */
    private fun splitFor(f: Any?, owner: OrtSession, fullWave: Boolean = false): Pair<NeonVocoder.Split, OrtSession>? {
        if (f !is File) return null
        if (compatOf(owner) != null) return null
        if (!NeonVocoder.available()) { L.w("live 声码器：原生库不可用（${NeonVocoder.loadError}）"); return null }
        val sp = NeonVocoder.prepare(env, f, effS, fullWave) ?: return null
        val pre = affinity.synthPool(effS) { OrtLoad.create(env, sp.pre) {
            sessionOptions(effS).apply {
                // 前半图跑完马上轮到声码器，ORT 线程别空转抢核
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
        } }
        return sp to pre
    }

    /** 本线程最近一次 [buildNpu] 因校验 SNR 不够被拒时的 SNR（灰区退路用，rt-overload） */
    private val npuGrey = ThreadLocal<Double?>()
    /** 延迟高反馈 12-21：本线程上次准备天玑 NPU 声码器为什么没成（MtkVocoder.lastFail，"error" = 准备时抛异常）；null = 成功 / 没试 */
    private val npuFail = ThreadLocal<String?>()
    /** 档位说明末尾的「NPU 声码器不可用」标记：设为 NPU 却退到了 NEON / ORT 时非空，换上 NPU 声码器时清掉（降档等改写说明时也带上） */
    @Volatile private var vocFailMark = ""

    /** 天玑 + 声码器设为 NPU、NPU 声码器本身不可用（不是 SNR 校验不过）：改走 NEON 优先（[NpuVocFallback]） */
    private fun npuVocFailed(): Boolean = vocoder == 3 && MtkVocoder.supported && NpuVocFallback.failed(npuFail.get())

    /** 摘要里的灰区提示。界面按「NPU 校验」识别并显示一行说明（V2App） */
    private fun greyNote(snr: Double, kind: String) =
        "（NPU 校验 ${"%.1f".format(snr)} dB 未过" + (if (kind == "NEON") "，已改用 NEON fp16）" else "，音质可能下降）")

    /** NEON fp16 声码器通路 */
    private fun buildVoc(f: Any?, owner: OrtSession): VocPath? {
        if (f !is File) return null
        if (!NeonVocoder.fp16Supported()) { L.w("live 声码器：CPU 不支持 ARMv8.2 fp16（asimdhp），不用 NEON"); return null }
        val t = System.nanoTime()
        val (sp, pre) = splitFor(f, owner) ?: return null
        val dec = try { affinity.synthPool(effS) { NeonVocoder.open(sp.blob, effS, true, fusedNeon) } } catch (e: Throwable) { pre.closeOwned(); throw e }
        L.i("live NEON 声码器就绪 ${f.name}：${dec.desc}，请求合并计算=$fusedNeon，用时 ${(System.nanoTime() - t) / 1_000_000}ms")
        return VocPath(owner, pre, sp, dec.desc, "NEON", { z, zl, h, c -> dec.run(z, zl, h, c) }, { dec.close() }, dec)
    }

    /** 骁龙 NPU 声码器通路：QNN 库在注入进程里才有（qnnDir） */
    private fun buildNpu(f: Any?, owner: OrtSession, ph: FloatArray, pi: LongArray, pf: FloatArray): VocPath? {
        npuGrey.set(null); npuFail.set(null)
        if (MtkVocoder.supported) return buildMtk(f, owner, ph, pi, pf)
        val dir = runCatching { qnnDirProvider?.invoke() }.onFailure { L.e("live NPU：取 QNN 组件失败", it) }.getOrNull() ?: run { if (vocoder == 3) L.w("live NPU 声码器：没有 QNN 组件（在 AI 页「高级」里下载）或本机不支持"); return null }
        if (f !is File) return null
        if (!QnnVocoder.init(dir)) return null
        val t = System.nanoTime()
        val (sp, pre) = splitFor(f, owner) ?: return null
        try {
            // 前半图跑一次：拿 z 的帧数（NPU 图要固定形状）；首次校验用固定种子的 3 组输入（同一音色每次判定结果一致）
            val probe = VocPath(owner, pre, sp, "", "probe", { _, _, _, _ -> FloatArray(0) }, {})
            val zl = preRun(probe, ph, pi, pf).zl
            val samples = checkInputs(ph.size).map { (cp, cpi, cpf) ->
                val o = preRun(probe, cp, cpi, cpf)
                check(o.zl == zl) { "前半图 z 帧数不一致 ${o.zl} != $zl" }
                Triple(o.z, o.har, o.cond)
            }
            var ref: NeonVocoder.Dec? = null
            val dec = try {
                QnnVocoder.open(env, dir, sp, zl, samples) { a, b, c, d ->
                    (ref ?: NeonVocoder.open(sp.blob, effS, false).also { ref = it }).run(a, b, c, d)
                }
            } finally { runCatching { ref?.close() } }
            // alpha.31：「NPU 过载退 NEON」关时不记灰区 SNR → 下游按 alpha.27 逻辑（不进灰区判断）
            if (dec == null) { npuGrey.set(if (npuGreyNeon) QnnVocoder.lastRejectSnr() else null); pre.closeOwned(); return null }
            L.i("live NPU 声码器就绪 ${f.name}：${dec.desc}，用时 ${(System.nanoTime() - t) / 1_000_000}ms")
            return VocPath(owner, pre, sp, dec.desc, "NPU", { a, b, c, d -> dec.run(a, b, c, d) }, { dec.close() })
        } catch (e: Throwable) { pre.closeOwned(); throw e }
    }

    @Volatile private var mtkAutoNoted = false

    /** 天玑 NPU 声码器通路（LiteRT，2.1.4-alpha.7 测试中）：只在声码器设为 NPU 时用，自动模式不试 */
    private fun buildMtk(f: Any?, owner: OrtSession, ph: FloatArray, pi: LongArray, pf: FloatArray): VocPath? {
        if (vocoder != 3) {
            if (!mtkAutoNoted) { mtkAutoNoted = true; L.i("live 天玑 NPU 声码器：测试阶段只在「声码器」设为 NPU 时使用，自动模式不试") }
            return null
        }
        if (f !is File) return null
        val t = System.nanoTime()
        val (sp, pre) = splitFor(f, owner, fullWave = true) ?: return null
        try {
            val probe = VocPath(owner, pre, sp, "", "probe", { _, _, _, _ -> FloatArray(0) }, {})
            val zl = preRun(probe, ph, pi, pf).zl
            val samples = checkInputs(ph.size).map { (cp, cpi, cpf) ->
                val o = preRun(probe, cp, cpi, cpf)
                check(o.zl == zl) { "前半图 z 帧数不一致 ${o.zl} != $zl" }
                Triple(o.z, o.har, o.cond)
            }
            var ref: NeonVocoder.Dec? = null
            val dec = try {
                MtkVocoder.open(sp, zl, samples) { a, b, c, d ->
                    (ref ?: NeonVocoder.open(sp.blob, effS, false).also { ref = it }).run(a, b, c, d)
                }
            } finally { runCatching { ref?.close() } }
            if (dec == null) { npuGrey.set(if (npuGreyNeon) MtkVocoder.lastRejectSnr() else null); npuFail.set(MtkVocoder.lastFail()); pre.closeOwned(); return null }
            L.i("live 天玑 NPU 声码器就绪 ${f.name}：${dec.desc}，用时 ${(System.nanoTime() - t) / 1_000_000}ms")
            return VocPath(owner, pre, sp, dec.desc, "NPU", { a, b, c, d -> dec.run(a, b, c, d) }, { dec.close() })
        } catch (e: Throwable) { pre.closeOwned(); throw e }
    }

    /** NPU 声码器校验输入：固定种子（与音色无关），3 组不同音高（约 110 / 220 / 330 Hz），可复现 */
    private fun checkInputs(n: Int): List<Triple<FloatArray, LongArray, FloatArray>> =
        listOf(110f, 220f, 330f).mapIndexed { k, hz ->
            val r = java.util.Random(0x4D4D4E50L + k)
            val coarse = (1127.0 * kotlin.math.ln(1 + hz / 700.0)).let { m ->
                val lo = 1127.0 * kotlin.math.ln(1 + 50 / 700.0); val hi = 1127.0 * kotlin.math.ln(1 + 1100 / 700.0)
                ((m - lo) * 254 / (hi - lo) + 1).toLong().coerceIn(1, 255)
            }
            Triple(FloatArray(n) { r.nextFloat() - 0.5f }, LongArray(T) { coarse }, FloatArray(T) { hz })
        }

    private fun runCompat(s: OrtSession, c: Compat, phone: FloatArray, pitch: LongArray, pitchf: FloatArray): FloatArray {
        val d = (phone.size / T).toLong(); val n = T.toLong()
        val buf = RvcSynthInputs.fill(phone, pitch, pitchf)
        val ins = LinkedHashMap<String, OnnxTensor>()
        try {
            ins["feats"] = OnnxTensor.createTensor(env, buf.phone, longArrayOf(1, n, d))
            ins["p_len"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(n)), longArrayOf(1))
            ins["pitch"] = OnnxTensor.createTensor(env, buf.pitch, longArrayOf(1, n))
            ins["pitchf"] = OnnxTensor.createTensor(env, buf.pitchf, longArrayOf(1, n))
            if ("sid" in s.inputNames) ins["sid"] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0)), longArrayOf(1))
            s.run(ins).use { res ->
                val y = (res.get(0) as OnnxTensor).floatBuffer.takeCopiedFloats()
                val lc = compatFrames
                val seg = y.copyOfRange(maxOf(0, y.size - (lc + 4) * c.hop), y.size)   // 多取 4 帧给滤波器
                val r = c.to48k(seg)
                val want = lc * UPP
                return if (r.size >= want) r.copyOfRange(r.size - want, r.size) else FloatArray(want - r.size) + r
            }
        } finally { ins.values.forEach { runCatching { it.close() } } }
    }

    @Suppress("unused") private fun rms(x: FloatArray) = sqrt(x.sumOf { (it * it).toDouble() } / x.size)
}

/** Quiet PCM is ready. Leave one mixer tick before the remaining audio runs out. */
internal fun rvcSilenceWaitMs(plannedMs: Long, outputSamples: Int?, sampleRate: Int): Long {
    if (plannedMs <= 0 || outputSamples == null) return plannedMs
    return minOf(plannedMs, (outputSamples * 1000L / sampleRate - 10L).coerceAtLeast(0))
}
