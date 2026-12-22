package com.taocrypt.micmask

import micmask.core.Resample3
import micmask.core.SolaPitchShifter
import java.io.File

/**
 * MeanVC2 实时引擎（feat/meanvc2 P1）。由 [LiveRvc] 在音色是声纹音色（shell 收到 [MeanVc2Stream.SHELL_EMB]）时代管：
 * load / start / stop / release 都从 LiveRvc 转过来，InjectorService 不用分两套。
 *
 * 流程：io.pull（48 kHz，非阻塞）→ 3 倍抽取到 16 kHz → [MeanVc2Stream.process]（每 120 ms 一个 DiT 步，0/1/2 步突发）
 * → 3 倍内插回 48 kHz → io.push。开播预缓冲 [PRIME_MS]（经 onConfig 交给注入服务）。
 *
 * P1 断流修复（12-13 vivo 8 Gen3 真机：会话开头 2 s 内与「静音 10 s 暂停后再开口」各有输出缓冲见底的断流，平稳段 0 断流）：
 *  - 开播量 200 → [PRIME_MS]=300 ms：输出是 0/1/2 块（120 ms）突发的，开头几步还有冷启动尖峰，200 ms 垫不住；
 *    注入服务对 MeanVC2 把预缓冲下限也定在 300 ms（不再随 20 s 无断流往下收），平稳后缓冲的谷底照常由「输出缓冲收回」在静音段回落到 150 ms，延迟不跟着涨。
 *  - 加载时预热一次（喂 0.5 s 静音后 reset）：会话第一步不再带 ORT 首次运行的分配开销。
 *  - 静音后再开口：以前 reset 后要攒约 350–400 ms 输入才出第一段，而暂停期间缓冲里只剩静音段收回后的约 150 ms → 必断。
 *    现在暂停期间保留最近 [PREROLL_MS] 输入，开口时 reset 后先把这段（静音）补喂进去，模型立刻接上节拍，补喂产出的那段静音输出照常推入
 *    （内容压成 0）；另外开口瞬间若输出缓冲低于 [PRIME_MS] 先补静音到 [PRIME_MS]，盖住补喂这一次的计算时间，不在 resume 时把缓冲放空。
 *
 * 静音门限：低于门限仍照常推理（保持 ASR/DiT 缓存与节拍连续，输出乘 0）；连续静音超过 [IDLE_RESET_MS] 才停推理、
 * 按输入长度推静音，再开口时 reset 流式状态（多一次约 250 ms 首出延迟，由播放端的积压裁剪吸收）。
 * 音高偏移（P3）：MeanVC2 已把音高映射到目标声纹的音域，「音高偏移」只对 48 kHz 输出整体移调（[SolaPitchShifter]，0 半音完全旁路）。
 * 音色热切换（P3）：[swap] 把新声纹交给推理线程 setTarget（跑 gtm 并重置流式状态）。防断流：推理线程保留最近 [SWAP_HIST_MS] 的
 * 16 kHz 输入，重置后先补喂，再从新输出开头丢掉与旧流已出部分重叠的样本，开头 [SWAP_FADE_MS] 淡入。
 */
class MeanVc2Live(private val threads: Int) {
    companion object {
        const val SR48 = 48000
        /** 每次最多拉 20 ms（与测速一致） */
        const val PULL = 960
        const val IDLE_RESET_MS = 10_000
        const val BLOCK_MS = 120
        /** 开播预缓冲（输出缓冲攒到这么多才开播；也是 MeanVC2 预缓冲自适应的下限） */
        const val PRIME_MS = 300
        /** 静音暂停期间保留的输入长度，再开口 reset 后先补喂（≥ 首出所需的约 350–400 ms 输入） */
        const val PREROLL_MS = 480
        /** 热切换声纹时补喂的 16 kHz 输入长度 */
        const val SWAP_HIST_MS = 640
        /** 热切换后新输出开头淡入 */
        const val SWAP_FADE_MS = 5

        fun readEmb(f: File): FloatArray {
            val v = f.readText().trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.map { it.toFloat() }.toFloatArray()
            require(v.size == 256) { "声纹文件应为 256 个数，实际 ${v.size}" }
            return v
        }
    }

    private var stream: MeanVc2Stream? = null
    private var embKey: String? = null
    @Volatile private var running = false
    private var th: Thread? = null

    // 状态（给 perf / 日志）
    @Volatile var steps = 0L; private set
    @Volatile var gatedMs = 0L; private set
    private val wStep = ArrayDeque<Long>()
    @Volatile private var over = 0L

    val loaded get() = stream != null

    // ---------------------------------------------------------------- 高频补全（BweSr，默认关）
    /** 实时用的高频补全模型文件（LiveRvc.mv2Load 按 shell 收到的 mv2_sr_* 设置；App 只要下载过就送，开关 / 引擎由 [bweMode] 管） */
    @Volatile var bweFiles: Pair<File?, File?> = null to null
    /**
     * 高频补全的开关 / 引擎（App 经 TX_LIVE_TUNE 实时下发，变声中改了下一块就切）：0 关、1 自动、2 LavaSR、3 NovaSR；
     * -1 = 旧版 App 没下发（旧版只在开关开时送模型文件，所以按「自动」处理）。精度不在这里：shell 只有已拷贝的那一份 LavaSR，精度改动下次开始变声生效。
     */
    @Volatile var bweMode: Int = -1
    @Volatile private var bwe: BweSr.Models? = null
    /** 会话开始时关着、变声中才打开：后台加载模型，加载好由推理线程接上 */
    @Volatile private var bweOpening = false
    /** 本次会话高频补全的额外延迟（ms，关时 0；样本域延迟 + 调用内等待 p50，降级后跟着变），计入 perf 的 lag */
    @Volatile private var bweDelayMs = 0L
    private var bweKey: String? = null
    private fun fileKey(f: File?) = f?.let { it.absolutePath + ":" + it.length() + ":" + it.lastModified() } ?: "-"
    /** 按 [bweFiles] 打开 / 关闭高频补全模型（不在推理中调用）。关着时不加载（省内存），变声中打开再由 [openBweAsync] 后台加载 */
    private fun syncBwe() {
        val (lava, nova) = bweFiles
        val key = fileKey(lava) + "|" + fileKey(nova)
        if (key != bweKey) { runCatching { bwe?.close() }; bwe = null; bweKey = key }
        if (bwe != null || (lava == null && nova == null) || bweMode == 0) return
        bwe = runCatching { BweSr.open(lava, nova) }.onFailure { L.e("MeanVC2 实时：高频补全模型加载失败，按普通重采样", it) }.getOrNull()?.takeIf { it.any }
    }
    private fun openBweAsync() {
        val (lava, nova) = bweFiles
        if (bwe != null || bweOpening) return
        if (lava == null && nova == null) { L.w("MeanVC2 实时：高频补全打开了，但这次开始变声时没收到模型文件（没下载？），下次开始变声生效"); return }
        bweOpening = true
        Thread({
            try {
                bwe = runCatching { BweSr.open(lava, nova) }.onFailure { L.e("MeanVC2 实时：高频补全模型加载失败，按普通重采样", it) }.getOrNull()?.takeIf { it.any }
                L.i("MeanVC2 实时：变声中打开高频补全，模型已在后台加载（${bwe?.desc ?: "失败"}）")
            } finally { bweOpening = false }
        }, "bwe-open").apply { isDaemon = true; start() }
    }
    private fun choiceOf(m: Int) = when (m) { 0 -> BweChoice.OFF; 2 -> BweChoice.LAVASR; 3 -> BweChoice.NOVASR; else -> BweChoice.AUTO }
    private fun newStream(m: BweSr.Models, c: BweChoice): BweStream {
        val sr = BweSr.stream(m, c) { msg -> L.w("MeanVC2 实时：$msg") }
        val geo = BweSr.geos(m)[sr.level]
        L.i("MeanVC2 实时：高频补全${if (c == BweChoice.OFF) "关（模型已加载，变声中可直接打开）" else "开"}（${m.desc}）选择 ${c.name}，级别 ${sr.level.name}，跟着来块分块（${geo?.ms ?: "-"}），额外延迟 ${sr.delayMs}ms + 等待（上限 p95+${BweSr.WAIT_PAD_MS.toInt()}ms，${BweSr.WAIT_MIN_MS.toInt()}–${BweSr.WAIT_MAX_MS.toInt()}ms）")
        return sr
    }

    /** 等推理线程换上的新声纹（热切换） */
    private class Swap(val emb: FloatArray, val key: String, val name: String) { val done = java.util.concurrent.CountDownLatch(1); @Volatile var err: Throwable? = null }
    @Volatile private var pendingSwap: Swap? = null

    private fun keyOf(emb: File) = emb.length().toString() + ":" + emb.lastModified() + ":" + emb.readText().hashCode()

    /**
     * 变声中热切换声纹音色（P3）：交给推理线程在两次 process 之间 setTarget，等生效再返回（最多 5 s）。
     * 声纹没变直接返回；没在运行就当场换。失败抛异常（调用方退回冷启动）。
     */
    fun swap(emb: File) {
        val s = checkNotNull(stream) { "MeanVC2 未加载" }
        val key = keyOf(emb)
        if (key == embKey) { L.i("MeanVC2 实时：热切换声纹与当前相同，跳过"); return }
        val v = readEmb(emb)
        if (!running) { s.setTarget(v); embKey = key; L.i("MeanVC2 实时：未在运行，直接换声纹（${emb.name}）"); return }
        val sw = Swap(v, key, emb.name)
        pendingSwap = sw
        if (!sw.done.await(5, java.util.concurrent.TimeUnit.SECONDS)) { pendingSwap = null; throw IllegalStateException("推理线程 5 s 内没换上新声纹") }
        sw.err?.let { throw it }
    }

    /** [file] 图名 → 文件；[emb] 声纹文件。模型已在就只换声纹 */
    fun load(file: (String) -> File?, emb: File, onLog: (String) -> Unit) {
        check(!running) { "推理运行中不能重载" }
        val key = keyOf(emb)
        val fresh = stream == null
        val s = stream ?: run {
            onLog("加载 MeanVC2 …")
            MeanVc2Stream.load(file, threads).also { L.i("MeanVC2 实时：模型已加载 ${it.loadMs}ms 线程 $threads") }
        }
        stream = s
        if (key != embKey) {
            s.setTarget(readEmb(emb)); embKey = key
            L.i("MeanVC2 实时：目标声纹已设置（${emb.name}）")
        }
        syncBwe()
        if (fresh) {
            // 预热：ORT 第一次跑各图会分配内存、选内核（真机会话开头见过单步 884 ms），放到加载阶段做掉
            val t0 = System.nanoTime()
            runCatching { s.process(FloatArray(MeanVc2Stream.SR / 2)) }.onFailure { L.w("MeanVC2 实时：预热失败（${it.message}），不影响使用") }
            s.reset()
            L.i("MeanVC2 实时：预热 500 ms 静音用时 ${(System.nanoTime() - t0) / 1_000_000}ms")
        }
    }

    fun start(io: LiveRvc.Io, gateDb: () -> Float, semis: () -> Float) {
        val s = checkNotNull(stream) { "MeanVC2 未加载" }
        if (running) return
        s.reset(); steps = 0; gatedMs = 0; over = 0; synchronized(wStep) { wStep.clear() }
        running = true
        th = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            try { loop(s, io, gateDb, semis) }
            catch (_: InterruptedException) {}
            catch (t: Throwable) { L.e("MeanVC2 实时：推理线程异常", t); running = false }
        }, "mv2-live").apply { start() }
        L.i("MeanVC2 实时：开始（每 ${PULL * 1000 / SR48}ms 拉取，块 ${BLOCK_MS}ms，开播预缓冲 ${PRIME_MS}ms，静音后补喂 ${PREROLL_MS}ms，线程 $threads，音高偏移 ${semis()} 半音（${SolaPitchShifter.ALGO}）")
    }

    private fun loop(s: MeanVc2Stream, io: LiveRvc.Io, gateDb: () -> Float, semis: () -> Float) {
        val down = Resample3.Down(); val up = Resample3.Up()
        // 高频补全：模型在时用 BweStream 代替 up.process（跟着来块分块，延迟 = 几何延迟 + 调用内等待；后台线程跑模型，超时依次降级、延迟跟着降）。
        // 关着开始也建流（选择 OFF，走普通重采样、延迟 0），变声中打开就在流里切过去
        val m0 = bwe
        val sr = if (m0 != null) newStream(m0, choiceOf(bweMode)) else null
        if (sr == null && bweMode != 0 && (bweFiles.first != null || bweFiles.second != null)) L.w("MeanVC2 实时：高频补全模型没能加载，按普通重采样")
        val box = arrayOf(sr)
        try { loopBody(s, io, gateDb, semis, down, up, box) } finally { bweDelayMs = 0; box[0]?.let { L.i("MeanVC2 实时：${it.stats()}（结束）"); it.close() } }
    }

    private fun loopBody(s: MeanVc2Stream, io: LiveRvc.Io, gateDb: () -> Float, semis: () -> Float, down: Resample3.Down, up: Resample3.Up, box: Array<BweStream?>) {
        var sr = box[0]
        var lastMode = bweMode
        /** 变声中才接上 BweStream 时，旧的 up 与新流交叉淡化的剩余样本数（48 kHz） */
        var handoff = 0
        // 音高偏移：48 kHz 输出整体移调（0 半音旁路）
        val ps = SolaPitchShifter(SR48)
        var lastSemis = Float.NaN
        // 热切换用：最近 SWAP_HIST_MS 的 16 kHz 输入环，以及自上次重置起已喂 / 已出的 16 kHz 样本数
        val histN = MeanVc2Stream.SR * SWAP_HIST_MS / 1000
        val hist16 = FloatArray(histN); var hW = 0; var hFill = 0
        var fed16 = 0L; var out16 = 0L
        /** 热切换后从新输出开头丢掉的 48 kHz 样本数；丢完后淡入 */
        var dropLeft = 0; var fadeLeft = 0
        val fadeN = SR48 * SWAP_FADE_MS / 1000
        var quietMs = 0L
        var idle = false
        var statT = System.nanoTime(); var nCalls = 0; var maxMs = 0L
        // 静音暂停期间的输入环（48 kHz），再开口时补喂
        val preN = SR48 * PREROLL_MS / 1000
        val pre = FloatArray(preN); var preW = 0; var preFill = 0
        /** 补喂产出的输出（静音段转换结果）压成 0 的剩余样本数（48 kHz） */
        var muteLeft = 0
        while (running) {
            val raw = io.pull(PULL)
            if (raw.isEmpty()) { Thread.sleep(5); continue }
            val x = FloatArray(raw.size) { raw[it] / 32768f }
            val sv = semis()
            if (sv != lastSemis) {
                ps.setSemis(sv); lastSemis = sv
                val (a, b) = ps.delayRangeMs()
                L.i("MeanVC2 实时：音高偏移 ${"%.1f".format(sv)} 半音（${SolaPitchShifter.ALGO}${if (b > 0f) "，附加延迟 ${"%.1f".format(a)}–${"%.1f".format(b)}ms" else "，旁路"}）")
            }
            var swapHist: FloatArray? = null
            pendingSwap?.let { sw ->
                pendingSwap = null
                val t0 = System.nanoTime()
                try {
                    s.setTarget(sw.emb); embKey = sw.key
                    if (!idle) {
                        swapHist = FloatArray(hFill) { hist16[(hW - hFill + it + histN) % histN] }
                        val lag = fed16 - out16
                        dropLeft = ((hFill - lag).coerceAtLeast(0L) * 3).toInt(); fadeLeft = fadeN
                        L.i("MeanVC2 实时：热切换声纹（${sw.name}）gtm+重置 ${(System.nanoTime() - t0) / 1_000_000}ms，补喂 ${hFill * 1000 / MeanVc2Stream.SR}ms，旧流在途 ${lag * 1000 / MeanVc2Stream.SR}ms，新输出开头丢 ${dropLeft * 1000 / SR48}ms")
                    } else L.i("MeanVC2 实时：热切换声纹（${sw.name}），当前静音暂停中，再开口时直接用新声纹")
                    fed16 = 0; out16 = 0; hFill = 0
                } catch (t: Throwable) { sw.err = t; L.e("MeanVC2 实时：热切换声纹失败", t) }
                finally { sw.done.countDown() }
            }
            var peak = 0f; var e = 0.0
            for (v in x) { val a = kotlin.math.abs(v); if (a > peak) peak = a; e += v * v }
            val db = if (e <= 0) -120f else (10 * kotlin.math.log10(e / x.size)).toFloat()
            val gate = gateDb()
            val quiet = gate > -80f && db < gate
            val ms = raw.size * 1000L / SR48
            quietMs = if (quiet) quietMs + ms else 0
            if (quiet) gatedMs += ms
            // 高频补全的开关 / 引擎变了（TX_LIVE_TUNE）：交给流在下一块切；会话开始时关着、模型没加载的，先后台加载
            val md = bweMode
            if (md != lastMode) {
                L.i("MeanVC2 实时：高频补全设置 → ${when (md) { 0 -> "关"; 2 -> "LavaSR"; 3 -> "NovaSR"; else -> "自动" }}（${if (sr != null) "下一块切换" else if (md == 0) "本来就是普通重采样" else "先加载模型"}）")
                lastMode = md
                if (sr != null) sr.select(choiceOf(md)) else if (md != 0) openBweAsync()
            }
            if (sr == null && md != 0) bwe?.let { m ->
                // 模型后台加载好了：先按 OFF 建流（延迟 0，与 up 那一路对齐），再选目标，关 → 开的对齐由流自己做；接上的 10 ms 与 up 交叉淡化
                sr = newStream(m, BweChoice.OFF).also { it.select(choiceOf(md)); box[0] = it }
                handoff = BweStream.XF_SMOOTH
            }
            var feed = x
            if (idle && !quiet) {
                idle = false; s.reset(); down.reset(); up.reset(); ps.reset(); sr?.reset(); handoff = 0
                fed16 = 0; out16 = 0; hFill = 0; dropLeft = 0; fadeLeft = 0
                // 开口瞬间输出缓冲（暂停期间一直按输入长度推静音，静音段收回后约 150 ms）不足开播量 → 先补静音到开播量，
                // 盖住下面补喂这一次的计算（约 3–4 步），不让 resume 时缓冲见底
                val q = (io as? LiveRvc.BufferedIo)?.firstSpeechOutputSamples()
                val padN = if (q == null) 0 else (SR48 * PRIME_MS / 1000 - q).coerceAtLeast(0)
                if (padN > 0) io.push(ShortArray(padN))
                // 补喂暂停期间最后 PREROLL_MS 的输入（静音），模型 reset 后立刻有足够上下文，出声与输入对齐、不再空等首出
                val hist = FloatArray(preFill) { pre[(preW - preFill + it + preN) % preN] }
                feed = hist + x
                // 补喂段对应开口之前的静音；留最后 60 ms 不压，免得门限判开口稍晚时切掉字头
                muteLeft = (hist.size - SR48 * 60 / 1000).coerceAtLeast(0)
                L.i("MeanVC2 实时：静音后再开口，重置流式状态；补喂 ${hist.size * 1000 / SR48}ms，输出缓冲 ${if (q == null) "?" else (q * 1000 / SR48).toString()}ms，补静音 ${padN * 1000 / SR48}ms（开播量 ${PRIME_MS}ms）")
                preFill = 0
            }
            if (!idle && quietMs >= IDLE_RESET_MS) { idle = true; preFill = 0; L.i("MeanVC2 实时：静音 ${IDLE_RESET_MS / 1000}s，暂停推理") }
            if (idle) {
                for (v in x) { pre[preW] = v; preW = (preW + 1) % preN }
                preFill = minOf(preN, preFill + x.size)
                io.push(ShortArray(raw.size)); continue
            }
            val t0 = System.nanoTime()
            val x16 = down.process(feed)
            val in16 = swapHist?.let { it + x16 } ?: x16
            val y16 = s.process(in16)
            fed16 += in16.size; out16 += y16.size
            for (v in x16) { hist16[hW] = v; hW = (hW + 1) % histN }
            hFill = minOf(histN, hFill + x16.size)
            val dt = (System.nanoTime() - t0) / 1_000_000
            if (y16.isEmpty()) continue
            val n = maxOf(1, (y16.size + 160) / 1920)
            steps += n; nCalls++; if (dt > maxMs) maxMs = dt
            if (dt > BLOCK_MS * n) over++
            synchronized(wStep) { wStep.addLast(dt); while (wStep.size > 30) wStep.removeFirst() }
            var y: FloatArray
            val sr = sr
            if (sr == null) {
                y = up.process(y16)
                if (dropLeft > 0) { val d = minOf(dropLeft, y.size); dropLeft -= d; y = y.copyOfRange(d, y.size) }
                if (dropLeft == 0 && fadeLeft > 0) {
                    var k = 0
                    while (k < y.size && fadeLeft > 0) { y[k] *= (fadeN - fadeLeft + 0.5f) / fadeN; fadeLeft--; k++ }
                }
            } else {
                // 高频补全：热切换的丢弃 / 淡入在 16 kHz 侧做（dropLeft、fadeN 都是 3 的倍数），再交给 BweStream
                var z = y16
                if (dropLeft > 0) { val d = minOf(dropLeft / 3, z.size); dropLeft -= d * 3; z = z.copyOfRange(d, z.size) }
                if (dropLeft == 0 && fadeLeft > 0) {
                    val fn = maxOf(1, fadeN / 3); var k = 0
                    while (k < z.size && fadeLeft > 0) { val left = (fadeLeft + 2) / 3; z[k] *= (fn - left + 0.5f) / fn; fadeLeft = maxOf(0, fadeLeft - 3); k++ }
                }
                // 门限静音 > 300 ms 时这批输出会被压成 0（见下面 mute）：延迟变大的切换在这时对齐，重放的那段听不到
                y = if (z.isEmpty()) z else sr.process(z, realignOk = quietMs > 300)
                if (handoff > 0 && y.isNotEmpty()) {
                    val a = up.process(z); var k = 0
                    while (k < y.size && handoff > 0) { val w = 1f - (handoff - 0.5f) / BweStream.XF_SMOOTH; y[k] = w * y[k] + (1 - w) * a[k]; handoff--; k++ }
                }
                bweDelayMs = sr.delayMs + sr.waitP50()
            }
            y = ps.process(y)
            if (y.isEmpty()) continue
            val mute = quietMs > 300   // 门限下多于 300 ms 才压静，避免切掉字尾
            val m0 = minOf(muteLeft, y.size); muteLeft -= m0   // 补喂段的输出（静音段转换结果）压成 0
            io.push(ShortArray(y.size) { if (mute || it < m0) 0 else (y[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() })
            val now = System.nanoTime()
            if (now - statT > 5_000_000_000L) {
                L.m("MeanVC2 实时/5s 步数=$steps 调用=$nCalls 最长=${maxMs}ms 超预算累计=$over 门限静音累计=${gatedMs}ms 输入=${"%.0f".format(db)}dB" +
                    (if (kotlin.math.abs(lastSemis) >= SolaPitchShifter.EPS) " 移调${"%.1f".format(lastSemis)}半音 平均附加延迟${"%.1f".format(ps.takeMeanDelayMs())}ms" else "") +
                    (sr?.let { " | " + it.stats() } ?: ""))
                statT = now; nCalls = 0; maxMs = 0
            }
        }
    }

    /**
     * 录播转换（离线）：整段 48 kHz 一次喂完，不走门限 / 静音暂停 / 开播预缓冲，末尾补 1 s 静音把在途块冲出来。
     * 流式输出与输入按样本对齐（热切换的丢弃逻辑同样以此为前提），所以直接截到输入长度。
     * [bwe] 非 null（高频补全开）：MeanVC2 的 16 kHz 输出先攒齐，整段交给 [BweSr.process]（LavaSR，出错退 NovaSR / 普通重采样）出 48 kHz，再移调。
     */
    fun offline(pcm48: ShortArray, semis: Float, progress: (Float) -> Unit, bwe: BweSr.OfflineFiles? = null): ShortArray {
        val s = checkNotNull(stream) { "MeanVC2 未加载" }
        check(!running) { "推理运行中不能录播转换" }
        if (bwe != null) return offlineBwe(s, pcm48, semis, progress, bwe)
        s.reset()
        val down = Resample3.Down(); val up = Resample3.Up()
        val ps = SolaPitchShifter(SR48).also { it.setSemis(semis) }
        val total = pcm48.size + SR48
        val out = FloatArray(total + SR48)
        var w = 0; var pos = 0
        val t0 = System.nanoTime()
        while (pos < total) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val n = minOf(SR48 / 10, total - pos)
            val x = FloatArray(n) { i -> val j = pos + i; if (j < pcm48.size) pcm48[j] / 32768f else 0f }
            pos += n
            val y16 = s.process(down.process(x))
            if (y16.isNotEmpty()) {
                val y = ps.process(up.process(y16))
                val k = minOf(y.size, out.size - w)
                System.arraycopy(y, 0, out, w, k); w += k
            }
            progress(pos.toFloat() / total)
        }
        s.reset()
        L.i("MeanVC2 录播转换：输入 ${pcm48.size * 1000L / SR48}ms，输出 ${w * 1000L / SR48}ms，用时 ${(System.nanoTime() - t0) / 1_000_000}ms，音高偏移 $semis 半音")
        return ShortArray(pcm48.size) { i -> if (i < w) (out[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort() else 0 }
    }

    private fun offlineBwe(s: MeanVc2Stream, pcm48: ShortArray, semis: Float, progress: (Float) -> Unit, files: BweSr.OfflineFiles): ShortArray {
        s.reset()
        val down = Resample3.Down()
        val total = pcm48.size + SR48
        val y16 = FloatArray(total / 3 + MeanVc2Stream.SR)
        var w = 0; var pos = 0
        val t0 = System.nanoTime()
        while (pos < total) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val n = minOf(SR48 / 10, total - pos)
            val x = FloatArray(n) { i -> val j = pos + i; if (j < pcm48.size) pcm48[j] / 32768f else 0f }
            pos += n
            val y = s.process(down.process(x))
            val k = minOf(y.size, y16.size - w); System.arraycopy(y, 0, y16, w, k); w += k
            progress(0.7f * pos / total)
        }
        s.reset()
        val t1 = System.nanoTime()
        val y48 = BweSr.open(files.lava, files.nova).use { m ->
            L.i("MeanVC2 录播转换：高频补全 ${m.desc}")
            BweSr.process(y16.copyOf(w), m) { p -> progress(0.7f + 0.3f * p) }
        }
        val t2 = System.nanoTime()
        val ps = SolaPitchShifter(SR48).also { it.setSemis(semis) }
        val out = FloatArray(y48.size + SR48); var ow = 0; var i = 0
        while (i < y48.size) {
            val c = ps.process(y48.copyOfRange(i, minOf(i + SR48 / 10, y48.size)))
            val k = minOf(c.size, out.size - ow); System.arraycopy(c, 0, out, ow, k); ow += k; i += SR48 / 10
        }
        L.i("MeanVC2 录播转换（高频补全）：输入 ${pcm48.size * 1000L / SR48}ms，MeanVC2 ${(t1 - t0) / 1_000_000}ms，高频补全 ${(t2 - t1) / 1_000_000}ms（48 kHz 输出 ${y48.size * 1000L / SR48}ms），音高偏移 $semis 半音")
        return ShortArray(pcm48.size) { j -> if (j < ow) (out[j].coerceIn(-1f, 1f) * 32767f).toInt().toShort() else 0 }
    }

    fun stop() {
        if (!running) return
        running = false
        th?.interrupt()
        runCatching { th?.join(2000) }
        th = null
        L.i("MeanVC2 实时：停止，共 $steps 步，超预算 $over，门限静音 ${gatedMs}ms")
    }

    fun release() { stop(); runCatching { stream?.close() }; stream = null; embKey = null; runCatching { bwe?.close() }; bwe = null; bweKey = null }

    fun perf(): String {
        val l = synchronized(wStep) { wStep.toList().sorted() }
        if (l.isEmpty()) return "blk:$BLOCK_MS;n:0;gated:0;drop:0"
        val p50 = l[(l.size - 1) / 2]; val p95 = l[((l.size - 1) * 0.95).toInt()]
        return "blk:$BLOCK_MS;feat:0;syn:$p50;lag:${p50 + bweDelayMs};fp95:0;sp95:$p95;lp95:${p95 + bweDelayMs};work:$p50;over:$over;n:$steps;drop:0;gated:0"
    }
}
