package com.taocrypt.micmask

internal fun rvcCanUseNeon(vocoder: Int) = vocoder == 0 || vocoder == 2

/** Both layouts use the same decoder weights. The caller serializes access to the native handle. */
internal class RvcVocoderLayout(requested: Boolean) {
    @Volatile var fused = requested; private set
    @Volatile private var verified = false
    val canCompare get() = fused && verified
    @Volatile var separateTrial = false
        set(value) { field = value && canCompare }

    fun run(infer: (Boolean) -> FloatArray, log: (String) -> Unit): FloatArray {
        if (!fused) return infer(false)
        if (separateTrial) {
            try {
                val wave = infer(false)
                check(wave.all(Float::isFinite)) { "invalid-output" }
                return wave
            } catch (e: IllegalStateException) {
                separateTrial = false
                log("FUSED separate-trial-error=${e.message}")
            }
        }
        // Loading already runs this decoder on the synthesis worker before handing it to live capture.
        val reference = if (verified) null else infer(false)
        val candidate = try { infer(true) } catch (e: IllegalStateException) {
            fused = false
            log("SEPARATE native-error=${e.message}")
            return reference ?: infer(false)
        }
        if ((reference != null && !candidate.contentEquals(reference)) || candidate.any { !it.isFinite() }) {
            fused = false
            log("SEPARATE invalid-output")
            return reference ?: infer(false)
        }
        if (reference != null) {
            verified = true
            log("FUSED matchedSamples=${candidate.size}")
        }
        return candidate
    }
}

/** Only the independent inference pump waits here. Capture and playout keep their own audio clocks. */
internal class RvcBlockOrder {
    class Block(val samples: Int, val waitNs: Long)
    private val capacity = 3
    private val slots = java.util.concurrent.Semaphore(capacity)
    val pending get() = capacity - slots.availablePermits()

    fun acquire(samples: Int): Block {
        require(samples > 0)
        if (slots.tryAcquire()) return Block(samples, 0L)
        val start = System.nanoTime()
        slots.acquire()
        return Block(samples, System.nanoTime() - start)
    }

    /** 27 版调度：在途不足 [cap] 块才放行，满了返回 null（调用方丢块补静音，不等名额） */
    fun tryAcquire(samples: Int, cap: Int): Block? {
        require(samples > 0)
        if (pending >= cap.coerceIn(1, capacity)) return null
        return if (slots.tryAcquire()) Block(samples, 0L) else null
    }

    fun finish() {
        check(pending > 0)
        slots.release()
    }
}

internal enum class RvcTierStep { NONE, UNCROP, LARGER_MODEL }

/** Applying a live tier can stop inference while its graph reloads. Keep edits local until applied. */
internal data class RvcTierEdit(val selected: Int, val applied: Int = selected) {
    fun choose(tier: Int, defer: Boolean, apply: (Int) -> Unit): RvcTierEdit {
        val next = copy(selected = tier)
        return if (defer) next else next.commit(apply)
    }
    fun commit(apply: (Int) -> Unit): RvcTierEdit {
        if (selected == applied) return this
        apply(selected)
        return copy(applied = selected)
    }
}

/** Access under the engine's recovery lock. */
internal class RvcPressureWindow {
    private val events = ArrayDeque<Long>()
    fun clear() = events.clear()
    fun repeated(now: Long): Boolean {
        events.addLast(now)
        while (now - events.first() > 10_000_000_000L) events.removeFirst()
        if (events.size < 3) return false
        clear()
        return true
    }
}

/** The pump samples the capture FIFO after each admission. A full but draining cold-start FIFO is healthy. */
internal class RvcInputPace(private val rate: Int) {
    init { require(rate > 0) }
    private var block = 0
    private var beginNs = 0L
    private var previousNs = 0L
    private var startDepth = 0
    private var startLost = 0L
    private var intervals = 0
    private var late = 0
    var elapsedMs = 0L; private set
    var growthSamples = 0L; private set

    fun slowing(step: Int, depth: Int, lost: Long, nowNs: Long): Boolean {
        if (depth < step) { block = 0; return false }
        var pressured = false
        if (step == block) {
            val hopNs = step * 1_000_000_000L / rate
            if (nowNs - previousNs > hopNs) late++
            intervals++
            if (intervals == 3) {
                val elapsed = nowNs - beginNs
                elapsedMs = elapsed / 1_000_000L
                growthSamples = (depth - startDepth).toLong() + (lost - startLost)
                // Allow one capture tick of jitter. A single scheduling stall followed by recovery is not sustained.
                pressured = late >= 2 && elapsed > 3 * hopNs + 10_000_000L && growthSamples >= rate / 100
            }
        }
        if (step != block || intervals == 3) {
            block = step
            beginNs = nowNs
            startDepth = depth
            startLost = lost
            intervals = 0
            late = 0
        }
        previousNs = nowNs
        return pressured
    }
}

internal fun nextRvcTier(tier: Int, cropped: Boolean, blockMs: Int, protectStandard: Boolean = false): RvcTierStep = when {
    tier != 0 && tier != 3 && !(tier == 1 && protectStandard) -> RvcTierStep.NONE
    cropped -> RvcTierStep.UNCROP
    blockMs < 500 -> RvcTierStep.LARGER_MODEL
    else -> RvcTierStep.NONE
}

internal fun atLastRvcTier(tier: Int, blockMs: Int, noLargerModel: Boolean) =
    tier == 2 || blockMs >= 500 || noLargerModel

/** Compare completed speech at different hops. A discontinuity breaks the timing window. */
internal class RvcTierTrial(private val sampleRate: Int) {
    data class Rate(val audioMsPerSecond: Long, val lostMsPerSecond: Long, val endNs: Long)
    data class Decision(val keep: Boolean, val before: Rate, val after: Rate?, val reason: String)
    private data class Completion(val id: Long, val ns: Long, val lost: Long)
    private val window = ArrayDeque<Completion>(4)
    @Volatile private var standard: Rate? = null
    private var baseline: Rate? = null
    private var candidateStart = 0L
    private var windows = 0
    val testing get() = baseline != null

    fun reference(nowNs: Long) = standard?.takeIf { nowNs - it.endNs in 0..1_800_000_000L && it.audioMsPerSecond < 1000 }

    fun reset() {
        standard = null
        baseline = null
        candidateStart = 0L
        windows = 0
        window.clear()
    }

    fun begin(before: Rate) { reset(); baseline = before }

    fun observe(id: Long, nowNs: Long, hopMs: Int, lost: Long): Decision? {
        val before = baseline
        if ((before == null) != (hopMs == 300)) return null
        val previous = window.lastOrNull()
        if (previous != null && (id != previous.id + 1 || nowNs <= previous.ns || lost < previous.lost)) {
            window.clear()
            standard = null
        }
        if (window.size == 4) window.removeFirst()
        window.addLast(Completion(id, nowNs, lost))
        if (before != null && candidateStart == 0L) candidateStart = nowNs
        if (window.size < 4) {
            if (before != null && nowNs - candidateStart > 14_000_000L * hopMs) {
                reset()
                return Decision(false, before, null, "insufficient-contiguous-speech")
            }
            return null
        }
        val first = window.first()
        val elapsed = nowNs - first.ns
        val measured = Rate(3L * hopMs * 1_000_000_000L / elapsed,
            ((lost - first.lost).toDouble() * 1e12 / sampleRate / elapsed).toLong(), nowNs)
        if (before == null) { standard = measured; return null }
        val slowerIntervals = window.zipWithNext().count { (a, b) ->
            hopMs * 1_000_000_000L / (b.ns - a.ns) < before.audioMsPerSecond * 95 / 100
        }
        val slower = slowerIntervals >= 2 && measured.audioMsPerSecond < before.audioMsPerSecond * 95 / 100
        val faster = measured.audioMsPerSecond > before.audioMsPerSecond * 105 / 100
        val lossIncreased = measured.lostMsPerSecond > before.lostMsPerSecond
        windows++
        if (!slower && !(faster && !lossIncreased) && windows < 2) {
            window.clear(); window.addLast(Completion(id, nowNs, lost))
            return null
        }
        val keep = faster && !lossIncreased
        val reason = when { keep -> "faster"; slower -> "slower"; lossIncreased -> "capture-loss-increased"; else -> "no-clear-gain" }
        reset()
        return Decision(keep, before, measured, reason)
    }
}

/** A model/tier may change while this capture block is in flight. Both windows end at the same sample. */
internal fun fitRvcOutput(wave: FloatArray, needed: Int): FloatArray = when {
    wave.size == needed -> wave
    wave.size > needed -> wave.copyOfRange(wave.size - needed, wave.size)
    else -> FloatArray(needed).also { wave.copyInto(it, needed - wave.size) }
}

/**
 * 输入排队上限（rt-overload，2026-12-03）：PR #3 把「在途满就丢块补静音」换成了 [RvcBlockOrder] 背压 + 录音 FIFO 排队，
 * 热限频时排队一路涨到 1.5–3 s，最后录音环（3 s）被覆盖、随机吞掉约 300 ms 原声（RVC_CAPTURE_OVERRUN）。
 * 这里在每块凑齐、拿到在途名额之后看还没取走的录音积压：超过 [MAX_QUEUE_PERMILLE]‰ 块长就从积压最前面（最旧）
 * 整块丢掉，接缝两边各 [FADE_MS] ms 淡出 / 淡入，绝不等到录音环被覆盖。
 *
 * 上限取 1.5 块（300 ms 块 = 450 ms，500 ms 块 = 750 ms）的理由：
 *  - 流水线正常时拉取几乎不等，块凑齐时积压只有一次录音回调（10–20 ms）；在途 3 块的背压偶尔让拉取多等一块，积压 ≤ 1 块属正常；
 *  - 1 块就丢会把单次尖峰（GC、抢核，日志里合成偶发 466 ms）也变成断句；2 块以上用户已能明显听出「慢半拍」；
 *  - 1.5 块 + 在途最多约 2 块 ≈ 1.1–1.4 s 的最坏延迟，低于 alpha.28/29 实测 p95 1.5–1.8 s，且远离 3 s 录音环。
 * 开始后 [GRACE_MS] ms 内不丢（冷启动首块常慢，与 alpha.26 的「开始 2 s 内多容 1 块」一致）。
 * 每次丢整块：一次把延迟拉回上限以内，又不会一点点地反复切小段（每次都是一处接缝）。
 */
internal object RvcInputCap {
    const val MAX_QUEUE_PERMILLE = 1500
    const val FADE_MS = 10
    const val GRACE_MS = 2000L

    fun limitSamples(block: Int) = (block.toLong() * MAX_QUEUE_PERMILLE / 1000).toInt()

    /** 返回要丢的样本数（整块的倍数），0 = 不丢。[queued] = 录音 FIFO 里还没取走的样本 */
    fun drop(queued: Int, block: Int, rate: Int, sinceStartMs: Long): Int {
        if (block <= 0 || rate <= 0 || sinceStartMs < GRACE_MS) return 0
        val limit = limitSamples(block)
        if (queued <= limit) return 0
        val fade = rate * FADE_MS / 1000
        var k = ((queued - limit + block - 1) / block).coerceAtLeast(1)
        // 接缝前要留 fade 个样本做淡出、之后至少 fade 个做淡入
        while (k > 0 && queued - k.toLong() * block < 2L * fade) k--
        return k * block
    }
}

/**
 * NPU 声码器校验灰区（rt-overload）：QnnVocoder 的 SNR 落在 [LOW_DB, HIGH_DB) 且判为不可用时，
 * 不再直接退到 ORT int8 整图（主机实测 QDQ dec 与 fp32 只有 0.2–13.5 dB），先试 NEON fp16（与 fp32 约 51–55 dB）：
 * 加载时测得的 NEON 合成耗时在预算内才用，否则仍是 ORT。低于 [LOW_DB] 维持原逻辑（自动按测速、指定 NPU 落 ORT）。
 */
internal object RvcNpuGrey {
    const val LOW_DB = 15.0
    const val HIGH_DB = 20.0
    /** 并行：合成 ≤ 块长 × 75%；串行：特征 + 合成 ≤ 块长 × 90%。加载时测速偏乐观（冷机、独占），所以留 25% 余量 */
    const val NEON_PARALLEL_PERMILLE = 750
    const val NEON_SERIAL_PERMILLE = 900

    enum class Choice { NOT_GREY, NEON, ORT }

    fun grey(snr: Double?) = snr != null && !snr.isNaN() && snr >= LOW_DB && snr < HIGH_DB

    fun keepsUp(neonMs: Long?, featMs: Long, blockMs: Int, serial: Boolean): Boolean {
        if (neonMs == null || neonMs <= 0 || blockMs <= 0) return false
        return if (serial) (featMs + neonMs) * 1000 <= blockMs.toLong() * NEON_SERIAL_PERMILLE
               else neonMs * 1000 <= blockMs.toLong() * NEON_PARALLEL_PERMILLE
    }

    fun choose(snr: Double?, neonMs: Long?, featMs: Long, blockMs: Int, serial: Boolean): Choice = when {
        !grey(snr) -> Choice.NOT_GREY
        keepsUp(neonMs, featMs, blockMs, serial) -> Choice.NEON
        else -> Choice.ORT
    }
}

/**
 * ADPF（PerformanceHint）目标（rt-overload）：alpha.27/PR #3 把目标设成整块（300 ms），而实际关键路径只有约 190 ms，
 * 系统看到「还有 1/3 余量」可能主动降频，热限频时余量先被吃掉。默认改成块长 × [TIGHT_PERMILLE]‰：
 * 实测特征耗时 p95/p50 ≈ 1.7（170/294 ms），p50 落在 60% 块长时 p95 才刚好在块长内，所以用 60%（审查报告建议的 0.6）。
 * 没有真机 A/B，做成可回退：高级里的开关关掉 = 旧行为（目标 = 整块）。
 */
internal object RvcAdpf {
    const val TIGHT_PERMILLE = 600
    fun targetNs(blockMs: Int, tight: Boolean): Long =
        if (blockMs <= 0) 0L else blockMs * 1_000_000L * (if (tight) TIGHT_PERMILLE else 1000) / 1000
    fun label(tight: Boolean) = if (tight) "块长×${TIGHT_PERMILLE / 10}%" else "整块"
}

/** 每 20 块汇总里的「声码器实际后端」（rt-overload）：NPU / NEON fp16 / ORT int8 整图（qdq）/ ORT 整图（fp32、d8、兼容） */
internal fun rvcBackendLabel(vocKind: String?, residentOrt: Boolean, graph: String?): String = when {
    vocKind == "NPU" && !residentOrt -> "NPU"
    vocKind == "NEON" && !residentOrt -> "NEON fp16"
    graph != null && graph.endsWith("_qdq.onnx") -> "ORT int8 整图"
    else -> "ORT 整图"
}

/**
 * 调度方式（alpha.31）：自动 = 天玑走 PR #3 调度（系统调度 + 联合测速配置 + 积压/起播处理 + 过载保护），
 * 其余机型（骁龙等）走 alpha.27 调度（c29129b：绑大核、按在途块数丢块、不读 PR #3 测速配置、注入侧不做 PR #3 的输入裁剪/起播缓冲）。
 * 诊断用：「AI → 高级 → 实验功能」里可强制 27 版 / PR #3。下面几项的默认值都跟着「实际生效的调度方式」走。
 */
object RvcSched {
    const val AUTO = 0
    const val A27 = 1
    const val PR3 = 2
    private const val MAGIC = 0x5A31

    fun usePr3(mode: Int, mediaTek: Boolean): Boolean = when (mode) { A27 -> false; PR3 -> true; else -> mediaTek }
    fun label(mode: Int): String = when (mode) { A27 -> "27 版调度"; PR3 -> "PR #3 调度"; else -> "自动" }
    fun pathLabel(pr3: Boolean): String = if (pr3) "PR #3 调度" else "27 版调度"
    /** 输入积压处理默认：PR #3 路径 3 块（静音优先），27 版路径关（alpha.27 不丢积压） */
    fun defaultBacklog(pr3: Boolean): Int = if (pr3) RvcBacklog.CAP_3 else RvcBacklog.OFF
    /** ADPF 收紧目标默认：PR #3 路径开（块长 60%），27 版路径关（整块，alpha.27 行为） */
    fun defaultAdpfTight(pr3: Boolean): Boolean = pr3
    /** NPU 校验灰区退 NEON 默认：PR #3 路径开，27 版路径关（alpha.27 没有这一步） */
    fun defaultNpuGrey(pr3: Boolean): Boolean = pr3

    /** tune Parcel 末尾的一个 int：魔数 + 调度方式 + 积压处理 + NPU 退 NEON。旧版 shell 不读，旧版 App 不传 → 全按默认 */
    fun pack(mode: Int, backlog: Int, npuGrey: Boolean): Int =
        (MAGIC shl 16) or ((if (npuGrey) 1 else 0) shl 4) or ((backlog and 3) shl 2) or (mode and 3)
    /** 返回 (调度方式, 积压处理, NPU 退 NEON)；不是本格式返回 null */
    fun unpack(v: Int): Triple<Int, Int, Boolean>? {
        if (v ushr 16 != MAGIC) return null
        val mode = v and 3; val backlog = (v shr 2) and 3
        if (mode > PR3 || !RvcBacklog.valid(backlog)) return null
        return Triple(mode, backlog, (v shr 4) and 1 != 0)
    }
}

/**
 * 输入积压处理（alpha.31，取代 alpha.30 固定的「1.5 块丢最旧」[RvcInputCap]）：
 * 录音积压超过 1.5 块（[silenceTrigger]）时 ① 先压缩积压里的句间静音（低于静音门限、连续 ≥ [MIN_RUN_MS] 的段，两头各留 [KEEP_MS]），目标追平到 1 块；
 * ② 压完仍超过上限，才丢说话段（积压里最旧的整块，接缝淡出淡入），单独计数并记日志。
 * 模式：[OFF] 不处理（alpha.27 行为）/ [CAP_1_5] 上限 1.5 块 / [CAP_3] 上限 3 块（静音优先）。开局 [GRACE_MS] 内不处理。
 */
object RvcBacklog {
    const val OFF = 0
    const val CAP_1_5 = 1
    const val CAP_3 = 2
    const val FADE_MS = 10
    const val GRACE_MS = 2000L
    const val FRAME_MS = 10
    /** 只压缩 ≥200 ms 的静音段（句间停顿）；字间的短停顿不动 */
    const val MIN_RUN_MS = 200
    /** 每段静音两头各留 60 ms：压缩后的停顿至少约 120 ms，不会把两句话粘在一起 */
    const val KEEP_MS = 60

    /** alpha.8（ph-1645）：目标 App 没在录音、或开麦后 [HOLD_AFTER_OPEN_MS] 内，说话段上限放宽到 [HOLD_LIMIT_MS]（只压静音，不丢说话），
     *  免得按语音键前说的话被当成「最旧积压」丢掉；超过这个仍丢（防止无限积压） */
    /** 断音反馈 12-22：原为 2500（输入环 3 s）。MT6991 NPU 卡约 3 s 时取数线程在等在途名额，3 s 的环直接被覆盖，
     *  放宽等于不存在。现在输入环加大到 [MIC_RING_MS]，放宽到 4 s：一次约 3 s 的卡顿后积压还在上限内，留出 2 s 给环 */
    const val HOLD_LIMIT_MS = 4000
    const val HOLD_AFTER_OPEN_MS = 2000L
    /** 注入进程录音环 micRing 的长度（原 3 s）。只多占约 288 KB；平时积压不到 1 块，只有卡顿时才用到 */
    const val MIC_RING_MS = 6000
    fun holdSamples(rate: Int): Int = rate * HOLD_LIMIT_MS / 1000

    /** 冷启动加载期间录音保留多少（alpha.8 起首次冷启动最多 1 s）。外部模式、目标 App 还没在录音（比如还没按语音键）时
     *  放宽到 [START_KEEP_HOLD_MS]：这时输出没人听，多留的延迟会被开麦裁剪 / 积压处理收回；其余情况仍最多 1 s，重载仍全丢 */
    const val START_KEEP_MS = 1000
    const val START_KEEP_HOLD_MS = 2500
    fun startKeepSamples(first: Boolean, stale: Int, external: Boolean, targetRec: Int, rate: Int): Int {
        if (!first || stale <= 0 || rate <= 0) return 0
        val ms = if (external && targetRec == 0) START_KEEP_HOLD_MS else START_KEEP_MS
        return minOf(stale, rate * ms / 1000)
    }
    /** [rec] 目标录音数（-1 = 不知道 / 不适用）；[sinceOpenMs] 距最近一次开麦（0→≥1）毫秒，没有为 Long.MAX_VALUE */
    fun hold(rec: Int, sinceOpenMs: Long): Boolean = rec == 0 || (rec > 0 && sinceOpenMs < HOLD_AFTER_OPEN_MS)

    fun valid(mode: Int) = mode in OFF..CAP_3
    fun label(mode: Int): String = when (mode) { CAP_1_5 -> "1.5 块"; CAP_3 -> "3 块（仅静音优先）"; else -> "关" }
    fun limitSamples(mode: Int, block: Int): Int = when (mode) { CAP_1_5 -> block * 3 / 2; CAP_3 -> block * 3; else -> Int.MAX_VALUE }

    /**
     * 开始压缩静音的积压：1.5 块。「3 块（仅静音优先）」在 1.5–3 块之间只压静音、不丢说话段，超过 3 块才丢说话段；
     * 「1.5 块」两者都是 1.5 块。（只在上限处才压静音的话，一句话长于上限时积压里全是说话，压不到停顿就只能丢说话段）
     */
    fun silenceTrigger(mode: Int, block: Int): Int = minOf(limitSamples(mode, block), block * 3 / 2)

    /** 要压缩掉的静音量（积压超过 [silenceTrigger] 时追平到 1 块）；0 = 不处理 */
    fun silenceWant(mode: Int, queued: Int, block: Int, sinceStartMs: Long): Int {
        if (mode == OFF || block <= 0 || sinceStartMs < GRACE_MS || queued <= silenceTrigger(mode, block)) return 0
        return queued - block
    }

    /** 静音压缩之后积压仍为 [queued]：要丢的说话段样本数（整块倍数）；不超上限或留不出淡入淡出空间返回 0 */
    fun speechDrop(mode: Int, queued: Int, block: Int, rate: Int, sinceStartMs: Long, hold: Boolean = false): Int {
        if (mode == OFF || block <= 0 || rate <= 0 || sinceStartMs < GRACE_MS) return 0
        val limit = if (hold) maxOf(limitSamples(mode, block), holdSamples(rate)) else limitSamples(mode, block)
        if (queued <= limit) return 0
        val fade = rate * FADE_MS / 1000
        var k = ((queued - limit + block - 1) / block).coerceAtLeast(1)
        while (k > 0 && queued - k.toLong() * block < 2L * fade) k--
        return k * block
    }

    /**
     * 在 pcm[keepHead, size) 里找可压缩的静音段。按 [frame] 样本一帧算均方能量（dBFS，与静音门限同口径），
     * 连续静音帧总长 ≥ [minRun] 的段去掉两头各 [keep] 之后的中间部分；最旧的段先压，总量不超过 [want]。
     * 返回升序、不重叠的 [start, end)（pcm 下标）
     */
    fun planSilence(pcm: ShortArray, keepHead: Int, want: Int, frame: Int, thresholdDb: Float, minRun: Int, keep: Int): List<IntRange> {
        require(frame > 0 && minRun >= 0 && keep >= 0 && keepHead >= 0)
        if (want <= 0 || pcm.size - keepHead < minRun) return emptyList()
        val thr = Math.pow(10.0, thresholdDb / 10.0) * 32768.0 * 32768.0
        val cuts = ArrayList<IntRange>()
        var left = want
        var pos = keepHead
        var runStart = -1
        fun close(end: Int) {
            if (runStart < 0) return
            val len = end - runStart
            if (len >= minRun && len > 2 * keep && left > 0) {
                val a = runStart + keep
                val b = minOf((end - keep).toLong(), a.toLong() + left).toInt()
                if (b > a) { cuts += a until b; left -= b - a }
            }
            runStart = -1
        }
        while (pos + frame <= pcm.size && left > 0) {
            var e = 0.0
            for (i in pos until pos + frame) { val x = pcm[i].toDouble(); e += x * x }
            if (e / frame < thr) { if (runStart < 0) runStart = pos } else close(pos)
            pos += frame
        }
        close(pos)
        return cuts
    }

    /** 去掉 [cuts]，每个接缝前 [fade] 个样本淡出、后 [fade] 个淡入（接缝在静音里，淡变只为防万一的咔声） */
    fun applyCuts(pcm: ShortArray, cuts: List<IntRange>, fade: Int): ShortArray {
        if (cuts.isEmpty()) return pcm
        val removed = cuts.sumOf { it.last - it.first + 1 }
        val out = ShortArray(pcm.size - removed)
        var src = 0; var dst = 0
        val joins = ArrayList<Int>()
        for (c in cuts) {
            val n = c.first - src
            System.arraycopy(pcm, src, out, dst, n); dst += n
            joins += dst
            src = c.last + 1
        }
        System.arraycopy(pcm, src, out, dst, pcm.size - src)
        for (j in joins) {
            for (i in 0 until fade) {
                val o = j - fade + i
                if (o >= 0) out[o] = (out[o] * (fade - i) / (fade + 1)).toShort()
                val p = j + i
                if (p < out.size) out[p] = (out[p] * (i + 1) / (fade + 1)).toShort()
            }
        }
        return out
    }
}

/**
 * alpha.27 的在途块上限（c29129b pumpLoop，「27 版调度」原样沿用）：开始后 2 s 内、或稳态有余量时容 3 块在途，否则 2 块；
 * 在途已满就丢这一块、补一块静音（不排队等名额，延迟不会越积越多）
 */
internal object Rvc27Admit {
    fun cap(sinceStartNs: Long, steadyHeadroom: Boolean): Int = if (sinceStartNs < 2_000_000_000L || steadyHeadroom) 3 else 2
    /** 稳态余量：最近窗口（≥8 块）特征 / 合成中位数都不超过块长的 75% */
    fun headroom(featP50: Long, synP50: Long, samples: Int, blockMs: Int): Boolean =
        samples >= 8 && featP50 <= blockMs * 3 / 4 && synP50 <= blockMs * 3 / 4
}

/**
 * 降档试用「证据不足」时的保留判定（after-211）。
 *
 * 背景（kadun-0000，Xiaomi 23046PNC9C 天玑 MT6896）：300 ms 档合成 p50≈340 ms、已持续超预算并断流，自动降到 500 ms 后，
 * 用户恰好没在连续说话，[RvcTierTrial] 凑不满 4 块连续完成，14 个块长后以 insufficient-contiguous-speech 撤回到 300 ms，
 * 于是一晚上停在跟不上的 300 ms 档。这里在「开始试用」那一刻给原档拍一张超预算 / 断流快照：试用因证据不足结束、
 * 而原档在试用前已经持续超预算时，不撤回，保留大块长（reason=[REASON]）。比出「更慢 / 没收益 / 断流变多」仍照常撤回。
 *
 * 判定（只看原档块长的推理块，静音跳过的块不算）：
 *  - 样本：最近 [MAX_BLOCKS] 个、且在 [MAX_AGE_MS] 内的推理块，至少 [MIN_BLOCKS] 个；
 *  - 超预算块 = 关键路径（并行取特征 / 合成较慢一段，串行取两段之和，与「吞吐超预算」同口径）> 块长；
 *  - 持续超预算：超预算块占比 ≥ [OVER_PERMILLE]‰（即关键路径中位数已超过块长）；
 *  - 或：近 [TROUBLE_WINDOW_MS] ms 内断流 / 丢块 ≥ [MIN_TROUBLES] 次，且超预算块占比 ≥ [TROUBLE_OVER_PERMILLE]‰。
 */
internal class RvcTierOverload {
    data class Snapshot(val blockMs: Int, val samples: Int, val overBudget: Int, val workP50: Long, val troubles: Int) {
        val overloaded: Boolean get() = overloaded(samples, overBudget, troubles)
        fun line() = "standardBlockMs=$blockMs standardBlocks=$samples standardOverBudget=$overBudget standardWorkP50Ms=$workP50 " +
            "standardTroubles60s=$troubles standardOverloaded=$overloaded"
    }

    companion object {
        const val MAX_BLOCKS = 30
        const val MAX_AGE_MS = 120_000L
        const val MIN_BLOCKS = 8
        const val OVER_PERMILLE = 500
        const val TROUBLE_WINDOW_MS = 60_000L
        const val MIN_TROUBLES = 3
        const val TROUBLE_OVER_PERMILLE = 250
        const val INSUFFICIENT = "insufficient-contiguous-speech"
        const val REASON = "insufficient-speech-standard-overloaded"

        fun overloaded(samples: Int, overBudget: Int, troubles: Int): Boolean =
            samples >= MIN_BLOCKS && (overBudget * 1000L >= samples.toLong() * OVER_PERMILLE ||
                (troubles >= MIN_TROUBLES && overBudget * 1000L >= samples.toLong() * TROUBLE_OVER_PERMILLE))

        /** 试用以 [reason] 结束、要求撤回时：true = 保留大块长 */
        fun hold(reason: String, before: Snapshot?): Boolean = reason == INSUFFICIENT && before?.overloaded == true
    }

    private class Done(val ms: Long, val blockMs: Int, val workMs: Long)
    private val blocks = ArrayDeque<Done>()
    private val troubles = ArrayDeque<Long>()

    @Synchronized fun clear() { blocks.clear(); troubles.clear() }

    /** 一块推理完成：[workMs] = 关键路径耗时 */
    @Synchronized fun block(nowMs: Long, blockMs: Int, workMs: Long) {
        blocks.addLast(Done(nowMs, blockMs, workMs))
        while (blocks.size > 4 * MAX_BLOCKS) blocks.removeFirst()
    }

    /** 一次断流 / 丢块 */
    @Synchronized fun trouble(nowMs: Long) {
        troubles.addLast(nowMs)
        while (troubles.size > 64) troubles.removeFirst()
    }

    /**
     * 2.1.4-alpha.1（参考 PR #5）：天玑从 300 ms 换更长块之前要求「持续过载」——采集积压在增长，或 [snapshot] 判为 overloaded。
     * 一阵前台抢占 / 冷启动卡顿引起的几次断流不再直接去加载更长块的模型（加载本身也会卡一下，换完延迟高约 200 ms）。
     */
    fun canTryLarger(nowMs: Long, blockMs: Int, captureGrowing: Boolean): Boolean =
        captureGrowing || snapshot(nowMs, blockMs).overloaded

    @Synchronized fun snapshot(nowMs: Long, blockMs: Int): Snapshot {
        val recent = blocks.filter { it.blockMs == blockMs && nowMs - it.ms in 0..MAX_AGE_MS }.takeLast(MAX_BLOCKS)
        val works = recent.map { it.workMs }.sorted()
        val p50 = if (works.isEmpty()) 0L else works[works.size / 2]
        val t = troubles.count { nowMs - it in 0..TROUBLE_WINDOW_MS }
        return Snapshot(blockMs, recent.size, recent.count { it.workMs > blockMs }, p50, t)
    }
}

/**
 * 同一次变声会话里已降档成功（试用 KEEP，或 [RvcTierOverload] 判为保留）的记录（after-211）：[from] = 原档合成器，[to] = 降档后的合成器。
 * 注入服务保存到用户停止变声（或换音色）为止；这期间改参数重载模型时，自动档本来会选 [from] 就直接换成 [to]，不再从 300 ms 起再试一次。
 */
internal data class RvcSessionTier(val from: String, val to: String, val toBlockMs: Int) {
    /** 本次加载原本选中 [chosen]（自动档、无测速配置、不是性能测试）时是否改用 [to] */
    fun applies(chosen: String?, tier: Int, fixedProfile: Boolean, force: Boolean, toAvailable: Boolean): Boolean =
        chosen == from && to != from && tier == 0 && !fixedProfile && !force && toAvailable
}

/**
 * mtknpu8：自动档什么时候直接用高级 0.25s。测速值是暖机后的单独测速（实时里还会被别的线程抢），所以留一半余量：
 * 并行（特征 / 合成分线程）看较慢一段 ≤ 块长 250 ms 的 50%；串行看两段之和 ≤ 70%。测速缺值（≤ 0）不改。
 */
internal object RvcAutoCut {
    const val BLOCK_MS = 250
    fun fits(featMs: Long, synMs: Long, serial: Boolean): Boolean {
        if (featMs <= 0 || synMs <= 0) return false
        return if (serial) featMs + synMs <= BLOCK_MS * 7 / 10 else maxOf(featMs, synMs) <= BLOCK_MS / 2
    }
}
