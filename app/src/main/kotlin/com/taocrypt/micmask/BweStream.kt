package com.taocrypt.micmask

import micmask.core.Resample3
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 高频补全的三个级别，按降级顺序 */
enum class BweLevel { LAVASR, NOVASR, PLAIN }

/**
 * 用户在界面上的选择（变声中经 TX_LIVE_TUNE 实时下发，见 [BweStream.select]）：
 * 关 = 只走普通重采样；自动 = LavaSR → NovaSR → 普通重采样按 [BweGuard] 降级；LavaSR / NovaSR = 手选，只在该引擎与普通重采样之间降级。
 */
enum class BweChoice { OFF, AUTO, LAVASR, NOVASR }

/**
 * 一个高频补全模型：输入块窗口（48 kHz 波形 [win48]、对应的 16 kHz 波形 [win16]，二者覆盖同一段时间；
 * 几何不是 3 对齐时 [win16] 为空，只给不需要它的 LavaSR），返回与 [win48] 等长、对齐的 48 kHz 波形（只取其 8 kHz 以上）。
 */
fun interface BweModel { fun run(win48: FloatArray, win16: FloatArray): FloatArray }

/**
 * 实时高频补全（纯 JVM，不依赖 Android / ORT；模型由 [models] 注入，BweSr 给的是 ORT 版，单测给假模型）。
 *
 * 用法：代替 MeanVC2Live.loop() 里的 up.process(y16)。[process] 每次返回 3 × 输入个 48 kHz 样本，比输入晚 [delay] 个样本，开头那段输出静音。
 *  - 分块跟着来块走（[BweGeo]）：MeanVC2 每 120 ms 才出一批，固定块长 + 样本域余量没用——小于一批的余量买不到计算时间，
 *    块还是在同一次调用里就要用。所以每次调用把新到齐的整帧作为一块交给后台线程，本次输出就要用它，在调用里等它算完。
 *    延迟 = 几何 [BweGeo.lag]（右侧延伸 + 取整，样本域，固定）+ 墙钟上的等待（≈ 每块耗时）。
 *  - 等待上限按实测自适应：最近 30 块耗时的 p95 + [waitPad]，夹在 [waitMin]..[waitMax]；开流时后台先各跑 3 次预热给初值。
 *    超过上限这块就按普通重采样出（断流，高频在 10 ms 内淡出，不咔哒），不拖住变声线程。
 *  - 低频：MeanVC2 输出经 Resample3.Up 到 48 kHz 的那一路，只延迟到与高频对齐（[delay]），走 LR4 低通；高频走 LR4 高通。
 *  - 降级：后台线程按 [BweGuard] 判断，连续 [degradeN] 块耗时超过 [waitMax]（或出错）降一级 LavaSR → NovaSR → 普通重采样。
 *    降级时先把高频在 10 ms 内淡出，再把输出时间轴往前跳到新级别的延迟（丢掉多出来的缓冲，跳点 10 ms 交叉淡化），
 *    所以降到 NovaSR / 普通重采样后延迟跟着降下来。
 *  - 手动切换（[select]，变声中改开关 / 引擎）：在下一次 [process] 开头生效。手选覆盖自动：按所选重建降级梯子（[BweGuard] 从梯子顶端重新开始，
 *    之前的自动降级作废）；选「自动」时恢复按状态机走。延迟变小的切换（开 → 关、LavaSR → NovaSR）立即走上面的降级路径；
 *    延迟变大的切换（关 → 开、NovaSR → LavaSR）要把输出时间轴往后挪，挪的那段会重放，所以等调用方说「这批输出反正压静音」
 *    （[process] 的 realignOk，MeanVC2Live 传门限静音 > 300 ms）再挪，最多等 [realignMaxMs]，到时没等到就直接挪（同样 10 ms 交叉淡化）。
 * [async]=false 时模型在 [process] 里同步跑（单测用）。
 */
class BweStream(
    models: Map<BweLevel, BweModel>,
    /** 各级别的几何（缺的级别不可用） */
    private val geos: Map<BweLevel, BweGeo>,
    private val degradeN: Int = 3,
    private val async: Boolean = true,
    /** 等待上限：p95 + pad，夹在 min..max（ms） */
    private val waitPad: Double = 15.0,
    private val waitMin: Double = 10.0,
    val waitMax: Double = 50.0,
    /** 开流预热用的典型块长（48 kHz 样本，MeanVC2 一批 120 ms） */
    warmBlock: Int = 5760,
    /** 开流时的选择（之后用 [select] 改） */
    choice: BweChoice = BweChoice.AUTO,
    /** 延迟变大的切换最多等多久的静音（ms） */
    private val realignMaxMs: Int = 3000,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val models = models.filter { it.key != BweLevel.PLAIN && geos.containsKey(it.key) }
    /** 当前生效的选择（[select] 在下一次 [process] 开头落地） */
    @Volatile var choice: BweChoice = choice; private set
    private val req = java.util.concurrent.atomic.AtomicReference<BweChoice?>(null)
    /** [guard] 的读写都在这把锁里（后台线程报耗时、输出线程换梯子） */
    private val lock = Any()
    private var guard = BweGuard(ladder(choice), degradeN)
    /** 梯子换一次加 1：换之前提交的块报上来的耗时不再算进新梯子 */
    private val guardGen = AtomicInteger(0)
    @Volatile var level: BweLevel = guard.level; private set
    /** 想去的级别（手动选择或自动降级给出）；与 [level] 不同时在块边界切过去 */
    @Volatile private var want: BweLevel = level
    @Volatile private var wantSrc = "用户"
    /** 当前 PLAIN 是不是因为用户关了（日志写「关」） */
    private var offNow = choice == BweChoice.OFF
    private var geo: BweGeo? = geos[level]?.takeIf { level != BweLevel.PLAIN }
    /** 额外延迟（48 kHz 样本，样本域；墙钟等待另计，见 [stats]） */
    @Volatile var delay: Int = geo?.lag ?: 0; private set
    val delayMs get() = delay * 1000 / BweDsp.SR

    private val up = Resample3.Up()
    private val lr = LinkwitzRiley4()
    private var join = OverlapJoin(geo?.xf ?: 1)
    private val in48 = Hist(); private val in16 = Hist()
    private var cut = 0L                     // 已提交到的位置（下一块的起点）
    private var outPos = -delay.toLong()     // 下一个输出样本在输入时间轴上的位置
    private var g = 0f                       // HF 增益（0 = 普通重采样，1 = 补全）
    private val gStep = 1f / XF_SMOOTH

    /** 一块：[a, b)，后台算完后 seg = 拼接前的 (b-a)+xf 个样本 */
    private class Block(val a: Long, val b: Long, val gen: Int, val t0: Long) {
        @Volatile var seg: FloatArray? = null
        val done = CountDownLatch(1)
    }
    private val queue = ArrayDeque<Block>()
    private var cur: Block? = null
    private var curHf: FloatArray? = null    // 当前块拼接后的高频（cur 覆盖的 b-a 个）
    private var fade: FloatArray? = null     // 缺块时上一块的尾巴（覆盖本块开头），拿来淡出
    private val inflight = AtomicInteger(0)
    private val gen = AtomicInteger(0)
    private val exec = if (async) Executors.newSingleThreadExecutor { r -> Thread(r, "bwe-sr").apply { isDaemon = true; priority = Thread.NORM_PRIORITY } } else null

    // 切换跳转（只在输出线程读写）
    private var pending: BweLevel? = null
    private var pendSrc = "自动"
    private var jumpLeft = 0
    private var jumpDelta = 0L
    /** 延迟变大的切换已经等了多少个 48 kHz 样本的静音 */
    private var realignWaited = 0L
    /** 输入历史至少多留这么多（以后切到延迟更大的级别时，要从更早的位置重新对齐、取模型窗口） */
    private val keepExtra: Long = geos.values.maxOfOrNull { it.lag + it.ctxL + it.grid }?.toLong() ?: 0L

    // 统计（给日志）
    @Volatile var blocks = 0L; private set
    @Volatile var misses = 0L; private set
    @Volatile var degrades = 0; private set
    private val times = ArrayDeque<Double>()     // 当前级别最近 30 块耗时
    private val waits = ArrayDeque<Double>()     // 输出线程在调用里等了多久
    @Volatile private var maxMs = 0.0
    @Volatile var waitBudgetMs = waitMax; private set

    init {
        // 预热：各模型按典型窗口跑 3 次，给等待上限初值（同时让 ORT 把内核准备好，第一块不慢）
        if (exec != null) for ((lv, m) in this.models) {
            val gg = geos[lv] ?: continue
            exec.execute {
                val w = gg.ctxL + warmBlock / gg.grid * gg.grid + gg.right
                val w48 = FloatArray(w); val w16 = if (gg.grid % 3 == 0) FloatArray(w / 3) else EMPTY
                val ts = ArrayList<Double>()
                repeat(3) { val t0 = System.nanoTime(); runCatching { m.run(w48, w16) }; ts += (System.nanoTime() - t0) / 1e6 }
                if (lv == level) { synchronized(times) { ts.drop(1).forEach { times.addLast(it) } }; updateBudget() }
                log("高频补全：预热 ${lv.name} 窗口 ${w * 1000 / BweDsp.SR}ms × 3：${ts.joinToString("/") { "%.0f".format(it) }}ms，等待上限 ${"%.0f".format(waitBudgetMs)}ms")
            }
        }
    }

    /** 降级梯子：手选只在该引擎与普通重采样之间降；没加载的引擎不在梯子里 */
    private fun ladder(c: BweChoice): List<BweLevel> = when (c) {
        BweChoice.OFF -> emptyList()
        BweChoice.AUTO -> listOf(BweLevel.LAVASR, BweLevel.NOVASR)
        BweChoice.LAVASR -> listOf(BweLevel.LAVASR)
        BweChoice.NOVASR -> listOf(BweLevel.NOVASR)
    }.filter { it in models } + BweLevel.PLAIN

    /** 某级别的样本域延迟 */
    private fun lagOf(l: BweLevel) = geos[l]?.takeIf { l != BweLevel.PLAIN && l in models }?.lag ?: 0
    private fun label(l: BweLevel, off: Boolean) = if (l == BweLevel.PLAIN && off) "关" else l.name

    /**
     * 用户改了开关 / 引擎（任意线程，非阻塞）：下一次 [process] 开头生效。
     * 手选覆盖自动降级（梯子按所选重建）；选 [BweChoice.AUTO] 恢复按状态机走。和当前一样则不动。
     */
    fun select(c: BweChoice) { req.set(c) }

    private fun applyChoice(c: BweChoice) {
        if (c == choice) return
        val old = choice
        val missing = when (c) { BweChoice.LAVASR -> BweLevel.LAVASR !in models; BweChoice.NOVASR -> BweLevel.NOVASR !in models; else -> false }
        synchronized(lock) {
            guardGen.incrementAndGet()
            guard = BweGuard(ladder(c), degradeN)
            choice = c
            want = guard.level; wantSrc = "用户"
        }
        log("高频补全：用户选择 ${old.name} → ${c.name}" + (if (missing) "（${c.name} 模型没加载，按普通重采样）" else "") +
            (if (want == level && !(level == BweLevel.PLAIN && offNow != (c == BweChoice.OFF))) "，级别不变（${level.name}）" else "，目标 ${label(want, c == BweChoice.OFF)}"))
        if (want == level) offNow = level == BweLevel.PLAIN && c == BweChoice.OFF
    }

    /** 决定要不要开始切换（输出线程）：[n] 本次输出样本数 */
    private fun decide(realignOk: Boolean, n: Int) {
        val w = want
        if (w == level) { pending = null; realignWaited = 0; return }
        if (pending == w) return
        val inc = lagOf(w) > delay
        val maxWait = realignMaxMs.toLong() * BweDsp.SR / 1000
        if (inc && !realignOk && realignWaited < maxWait) {
            if (realignWaited == 0L) log("高频补全：${label(level, offNow)} → ${label(w, choice == BweChoice.OFF)} 要把额外延迟从 $delayMs 加到 ${lagOf(w) * 1000 / BweDsp.SR}ms，等静音时再对齐（最多 ${realignMaxMs / 1000}s）")
            realignWaited += n; pending = null; return
        }
        if (inc && !realignOk) log("高频补全：${realignMaxMs / 1000}s 内没等到静音，直接对齐")
        pending = w; pendSrc = wantSrc; realignWaited = 0
    }

    /**
     * 输入 16 kHz（MeanVC2 输出），返回 3 × 输入个 48 kHz 样本。
     * [realignOk]：这批输出反正会被压成静音（调用方的门限静音），延迟变大的切换可以在这里做（见类说明）。
     */
    fun process(y16: FloatArray, realignOk: Boolean = true): FloatArray {
        req.getAndSet(null)?.let { applyChoice(it) }
        decide(realignOk, y16.size * 3)
        pending?.let { if (g == 0f) jump(it) }
        val y48 = up.process(y16)
        in48.append(y48); in16.append(y16)
        submitNew()
        decide(realignOk, 0)   // 本次提交的块可能刚触发了自动降级：本批就开始淡出（与原降级路径一致）
        val out = FloatArray(y48.size)
        val pend = pending != null
        for (i in out.indices) {
            val p = outPos + i
            var plain = in48.get(p)
            if (jumpLeft > 0) {     // 切换跳转：旧时间轴 → 新时间轴交叉淡化（延迟变小时新轴在前，变大时新轴在后）
                val w = 1f - (jumpLeft - 0.5f) / XF_SMOOTH
                plain = w * plain + (1 - w) * in48.get(p - jumpDelta); jumpLeft--
            }
            val hf = hfAt(p)
            val hpIn: Float
            if (hf != null && !hf.isNaN()) {
                val target = if (pend) 0f else 1f
                if (g < target) g = minOf(target, g + gStep) else if (g > target) g = maxOf(target, g - gStep)
                hpIn = g * hf + (1 - g) * plain
            } else {
                // 缺块：有上一块的尾巴就用它在尾巴长度内淡出；没有就是普通路（g 已是 0）
                val f = fade; val c = cur
                if (f != null && c != null && p - c.a < f.size) {
                    val j = (p - c.a).toInt(); val w = minOf(g, 1f - (j + 0.5f) / f.size).coerceAtLeast(0f)
                    hpIn = w * f[j] + (1 - w) * plain
                    if (j == f.size - 1) g = 0f
                } else { g = 0f; hpIn = plain }
            }
            out[i] = lr.low(plain) + lr.high(hpIn)
        }
        outPos += out.size
        // 留下：还要输出的部分、跳转淡化要读的旧时间轴、下一个窗口的起点，以及以后切到延迟更大的级别时要回头读的那段
        val gg = geo
        var keepFrom = minOf(outPos, outPos - (if (jumpLeft > 0) jumpDelta else 0L)) - keepExtra
        if (gg != null) keepFrom = minOf(keepFrom, cut - gg.ctxL)
        in48.trim(keepFrom); in16.trim(Math.floorDiv(keepFrom, 3L))
        return out
    }

    /** 新到齐的部分作为一块提交 */
    private fun submitNew() {
        val gg = geo ?: return
        // 切换中高频还没淡完（用户切换在调用开头才定下）：本批仍要补全，淡出才有东西可淡
        if (level == BweLevel.PLAIN || (pending != null && g == 0f)) return
        val c = gg.cut(in48.end)
        if (c <= cut) return
        val a = cut; val b = c; cut = c
        if (b <= outPos) return     // 整块已经输出过了，不算
        val my = gen.get()
        val blk = Block(a, b, my, System.nanoTime())
        queue.addLast(blk)
        // 后台积压：这块按缺块处理（入队但不算，输出时高频照常淡出）
        if (inflight.get() >= 2) { blk.done.countDown(); log("高频补全：后台还有 ${inflight.get()} 块没算完，[${a * 1000 / BweDsp.SR}ms] 这块跳过"); return }
        val len = (b - a).toInt()
        val s0 = a - gg.ctxL
        val win = gg.ctxL + len + gg.right
        val w48 = in48.copy(s0, win)
        val w16 = if (gg.grid % 3 == 0 && s0 % 3 == 0L) in16.copy(s0 / 3, win / 3) else EMPTY
        val m = models[level]
        val lv = level
        val myG = guardGen.get()
        inflight.incrementAndGet()
        val job = Runnable {
            try {
                if (m != null && gen.get() == my) {
                    val t0 = System.nanoTime()
                    try {
                        val y = m.run(w48, w16)
                        require(y.size == w48.size) { "模型输出 ${y.size} 个样本，应为 ${w48.size}" }
                        blk.seg = gg.keep(y, len)
                        val ms = (System.nanoTime() - t0) / 1e6
                        note(ms)
                        synchronized(lock) { if (guardGen.get() == myG) guard.onBlock(ms, waitMax)?.let { nl -> degraded(lv, nl, "连续 $degradeN 块耗时超过 ${"%.0f".format(waitMax)}ms（最近 ${"%.0f".format(ms)}ms）") } }
                    } catch (t: Throwable) {
                        if (t is InterruptedException) throw t
                        synchronized(lock) { if (guardGen.get() == myG) guard.onError()?.let { nl -> degraded(lv, nl, "出错：${t.message ?: t.javaClass.simpleName}") } }
                    }
                }
            } catch (_: InterruptedException) { Thread.currentThread().interrupt()   // close() 时打断，安静退出
            } finally { inflight.decrementAndGet(); blk.done.countDown() }
        }
        if (exec != null) exec.execute(job) else job.run()
    }

    /** p 处补全后的高频；该处没有补全（缺块 / 普通重采样）返回 null */
    private fun hfAt(p: Long): Float? {
        var c = cur
        if (c == null || p >= c.b) {
            // 换块：丢掉已过去的
            c = null; curHf = null; fade = null
            while (queue.isNotEmpty() && queue.first().b <= p) { queue.removeFirst(); join.drop() }
            val nx = queue.firstOrNull()
            if (nx != null && nx.a <= p) {
                queue.removeFirst(); c = nx
                val seg = resolve(nx)
                if (seg != null) curHf = join.add(seg) else { fade = join.miss(); if (nx.gen == gen.get()) misses++ }
            } else join.drop()
            cur = c
        }
        if (c == null) return null
        val h = curHf ?: return null
        return h[(p - c.a).toInt()]
    }

    /** 在调用里等这块算完，最多等到提交后 [waitBudgetMs] */
    private fun resolve(b: Block): FloatArray? {
        if (b.gen != gen.get()) return null
        if (b.done.count > 0) {
            val t0 = System.nanoTime()
            val leftNs = b.t0 + (waitBudgetMs * 1e6).toLong() - t0
            if (leftNs > 0) runCatching { b.done.await(leftNs, TimeUnit.NANOSECONDS) }
            val w = (System.nanoTime() - t0) / 1e6
            synchronized(waits) { waits.addLast(w); while (waits.size > 30) waits.removeFirst() }
        } else synchronized(waits) { waits.addLast(0.0); while (waits.size > 30) waits.removeFirst() }
        return b.seg
    }

    /** 后台线程（持 [lock]）：状态机给出降一级 */
    private fun degraded(from: BweLevel, to: BweLevel, why: String) {
        degrades++
        want = to; wantSrc = "自动"
        log("高频补全：自动降级 ${from.name} → ${to.name}（$why），不影响变声")
    }

    /**
     * 切换落地（高频已淡出到 0）：输出时间轴按新旧延迟差挪动，跳点交叉淡化 10 ms。
     * 延迟变小：往前跳，丢掉多出来的缓冲；延迟变大：往后挪，挪的那段重放（调用方挑静音时做，见 [decide]）。
     */
    private fun jump(to: BweLevel) {
        pending = null
        val ng = geos[to]?.takeIf { to != BweLevel.PLAIN && to in models }
        val nd = ng?.lag ?: 0
        val d = delay - nd
        val oldMs = delayMs
        val from = label(level, offNow)
        val offTo = to == BweLevel.PLAIN && choice == BweChoice.OFF
        gen.incrementAndGet()
        queue.clear(); cur = null; curHf = null; fade = null
        level = to; geo = ng; offNow = offTo
        if (d != 0) { outPos += d; jumpLeft = XF_SMOOTH; jumpDelta = d.toLong(); delay = nd }
        if (ng != null) { join = OverlapJoin(ng.xf); cut = Math.floorDiv(outPos, ng.grid.toLong()) * ng.grid }
        synchronized(times) { times.clear() }
        synchronized(waits) { waits.clear() }
        waitBudgetMs = waitMax
        val how = when {
            d > 0 -> "丢弃 ${d * 1000 / BweDsp.SR}ms 缓冲"
            d < 0 -> "输出时间轴后移 ${-d * 1000 / BweDsp.SR}ms 重新对齐"
            else -> "延迟不变"
        }
        log("高频补全：已切到 ${label(to, offTo)}（$pendSrc，$from → ${label(to, offTo)}），额外延迟 $oldMs → ${delayMs}ms（$how，跳点交叉淡化 ${XF_SMOOTH * 1000 / BweDsp.SR}ms）")
    }

    private fun note(ms: Double) {
        synchronized(times) { times.addLast(ms); while (times.size > 30) times.removeFirst() }
        if (ms > maxMs) maxMs = ms
        blocks++
        updateBudget()
    }

    private fun updateBudget() {
        val l = synchronized(times) { times.toList().sorted() }
        if (l.isEmpty()) return
        val p95 = l[((l.size - 1) * 0.95).toInt()]
        waitBudgetMs = (p95 + waitPad).coerceIn(waitMin, waitMax)
    }

    /** 最近一段的统计：块数、耗时 p50 / 最长、调用内等待 p50 / p95、等待上限、断流、级别、延迟 */
    fun stats(): String {
        val l = synchronized(times) { times.toList().sorted() }
        val w = synchronized(waits) { waits.toList().sorted() }
        fun q(x: List<Double>, f: Double) = if (x.isEmpty()) 0.0 else x[((x.size - 1) * f).toInt()]
        if (level == BweLevel.PLAIN && offNow) { maxMs = 0.0; return "高频补全 关" }
        val s = "高频补全 ${level.name} 块=$blocks 块耗时p50=${"%.0f".format(q(l, .5))}ms 最长=${"%.0f".format(maxMs)}ms " +
            "等待p50=${"%.0f".format(q(w, .5))}ms p95=${"%.0f".format(q(w, .95))}ms 上限=${"%.0f".format(waitBudgetMs)}ms 断流=$misses 降级=$degrades 额外延迟=${delayMs}ms+等待"
        maxMs = 0.0
        return s
    }
    /** 调用内等待的 p50（ms），给 perf 的延迟估计 */
    fun waitP50(): Long = if (level == BweLevel.PLAIN) 0L else synchronized(waits) { val x = waits.toList().sorted(); if (x.isEmpty()) 0L else x[(x.size - 1) / 2].toLong() }

    /** 重新开始（静音后再开口）：清掉内容，延迟按当前级别（开头 [delay] 个样本输出静音） */
    fun reset() {
        gen.incrementAndGet()
        req.getAndSet(null)?.let { applyChoice(it) }
        // 没有输出在途：要切的级别直接落地，不用淡化、不用等静音
        val t = want
        pending = null; realignWaited = 0
        if (t != level) {
            val oldMs = delayMs; val from = label(level, offNow)
            val ng = geos[t]?.takeIf { t != BweLevel.PLAIN && t in models }
            level = t; geo = ng; delay = ng?.lag ?: 0; offNow = t == BweLevel.PLAIN && choice == BweChoice.OFF
            log("高频补全：已切到 ${label(t, offNow)}（$wantSrc，$from → ${label(t, offNow)}，重新开始时），额外延迟 $oldMs → ${delayMs}ms")
        }
        synchronized(waits) { waits.clear() }
        queue.clear(); cur = null; curHf = null; fade = null
        up.reset(); lr.reset(); join = OverlapJoin(geo?.xf ?: 1)
        in48.clear(); in16.clear()
        cut = 0; outPos = -delay.toLong(); g = 0f; jumpLeft = 0; jumpDelta = 0
    }

    override fun close() {
        gen.incrementAndGet()
        exec?.shutdownNow()
        runCatching { exec?.awaitTermination(2, TimeUnit.SECONDS) }
    }

    companion object {
        /** 高频淡入淡出、降级跳点交叉淡化：10 ms */
        const val XF_SMOOTH = 480
        private val EMPTY = FloatArray(0)
    }

    /** 按绝对下标存的输入历史（下标 < 0 或已裁掉的位置读作 0） */
    private class Hist {
        private var buf = FloatArray(1 shl 16)
        private var base = 0L      // buf[0] 对应的绝对下标
        private var n = 0
        val end get() = base + n
        fun append(x: FloatArray) {
            if (n + x.size > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, n + x.size))
            System.arraycopy(x, 0, buf, n, x.size); n += x.size
        }
        fun get(i: Long): Float { val j = i - base; return if (j < 0 || j >= n) 0f else buf[j.toInt()] }
        fun copy(start: Long, len: Int) = FloatArray(len) { get(start + it) }
        fun trim(from: Long) {
            val d = (from - base).coerceIn(0L, n.toLong()).toInt()
            if (d == 0) return
            System.arraycopy(buf, d, buf, 0, n - d); n -= d; base += d
        }
        fun clear() { base = 0; n = 0 }
    }
}
