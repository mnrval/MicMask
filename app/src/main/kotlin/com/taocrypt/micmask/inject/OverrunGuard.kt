package com.taocrypt.micmask.inject

import java.util.concurrent.atomic.AtomicInteger

/**
 * 重模块超时自动旁路（思路参考 papergray/MicUp 的 PluginHost 看门狗：预热后连续超预算就旁路；MIT，代码自写）。
 *
 * 用法：处理线程每处理一段音频调一次 [feed]（这段的处理耗时、这段音频本身的时长，都按纳秒）。
 * 耗时按「窗口」累加（[windowNs] 音频时长一窗，块长不固定时也不会因为某一小块正好撞上一次推理就误判），
 * 前 [warmupWindows] 窗只计不判（JIT / 缺页 / 首次分配）；之后一窗的耗时超过 音频时长 × [budgetFrac] 记一次超时，
 * 连续 [limit] 窗超时 → [bypassed] = true，调用方从下一段起跳过该模块，音频流不中断；中间只要有一窗没超时就重新计数。
 *
 * 线程：[feed] / [rearmIfAsked] 只在处理线程调；[rearm] 可在任意线程调（只加一个原子计数，处理线程下一段开头清零恢复）。
 * 全程不分配内存、不加锁。日志由别的线程读 [takeReport] 去写（处理线程里不做字符串拼接）。
 */
class OverrunGuard(
    val name: String,
    val budgetFrac: Float,
    val limit: Int,
    val warmupWindows: Int,
    val windowNs: Long,
    /** 滞回：一窗耗时低于 音频时长 × [resetFrac] 才把连续计数清零；介于 resetFrac 与 budgetFrac 之间保持计数不变。默认 = budgetFrac（旧行为） */
    val resetFrac: Float = budgetFrac,
    /** 一窗耗时超过音频时长（真的来不及、会断音）时一次记 [hardWeight] 窗；默认 1（旧行为） */
    val hardWeight: Int = 1,
) {
    private val budgetPermille = Math.round(budgetFrac * 1000f).toLong()
    private val resetPermille = Math.round(resetFrac * 1000f).toLong()
    private fun frac(au: Long, pm: Long) = au / 1000L * pm + au % 1000L * pm / 1000L
    @Volatile var bypassed = false; private set
    /** 触发时那一窗的耗时 / 预算 / 音频时长（纳秒），日志用 */
    @Volatile var tripElapsedNs = 0L; private set
    @Volatile var tripBudgetNs = 0L; private set
    @Volatile var tripAudioNs = 0L; private set
    /** 自上次清零以来判过的窗数（含预热） */
    var windows = 0; private set
    /** 当前连续超时窗数 */
    var streak = 0; private set
    private var accElapsed = 0L
    private var accAudio = 0L
    private val rearmReq = AtomicInteger(0)
    private var rearmSeen = 0
    private val reportGen = AtomicInteger(0)
    private val reported = AtomicInteger(0)

    /** 处理线程：记一段。已旁路时不再计。返回本次调用是否刚刚触发旁路 */
    fun feed(elapsedNs: Long, audioNs: Long): Boolean {
        if (bypassed || audioNs <= 0L) return false
        accElapsed += elapsedNs; accAudio += audioNs
        if (accAudio < windowNs) return false
        val el = accElapsed; val au = accAudio
        accElapsed = 0L; accAudio = 0L
        windows++
        if (windows <= warmupWindows) return false
        val budget = frac(au, budgetPermille)
        if (el > budget) {
            streak += if (el > au) hardWeight else 1
            if (streak >= limit) {
                tripElapsedNs = el; tripBudgetNs = budget; tripAudioNs = au
                bypassed = true
                reportGen.incrementAndGet()
                return true
            }
        } else if (el <= frac(au, resetPermille)) streak = 0
        return false
    }

    /** 任意线程：请求清零恢复（用户在界面重新打开该模块） */
    fun rearm() { rearmReq.incrementAndGet() }

    /** 处理线程：每段开头调；有清零请求就恢复，返回是否刚恢复 */
    fun rearmIfAsked(): Boolean {
        val r = rearmReq.get()
        if (r == rearmSeen) return false
        rearmSeen = r
        val was = bypassed
        bypassed = false; streak = 0; windows = 0; accElapsed = 0L; accAudio = 0L
        return was
    }

    /** 日志线程：有一次还没报过的触发就返回 true（每次触发只返回一次） */
    fun takeReport(): Boolean {
        val g = reportGen.get(); val r = reported.get()
        return g != r && reported.compareAndSet(r, g)
    }

    fun describeTrip(): String = "模块=$name 耗时=${"%.2f".format(tripElapsedNs / 1e6)}ms/${"%.0f".format(tripAudioNs / 1e6)}ms 音频 " +
        "预算=${"%.2f".format(tripBudgetNs / 1e6)}ms（${(budgetFrac * 100).toInt()}%）连续 $limit 窗超时"

    companion object {
        /** 声卡链（10 ms 一块）：单个重模块预算为块时长的 35%（整条链还要给其余模块、写注入留余量），一窗 = 一块 */
        const val CARD_FRAC = 0.35f
        const val CARD_LIMIT = 20                   // 连续 20 块 ≈ 200 ms
        const val CARD_WARMUP = 100                 // 前 100 块 ≈ 1 s 只计不判
        const val CARD_WINDOW_NS = 10_000_000L
        /** AI 输入降噪 GTCRN（采集线程，每次拉取的块长不定）：按 100 ms 音频一窗，预算 50%（采集线程还要喂历史窗 / 提交块） */
        const val GT_FRAC = 0.5f
        const val GT_LIMIT = 5                      // 连续 5 窗 ≈ 500 ms
        const val GT_WARMUP = 20                    // 前 2 s 只计不判（ORT 首次推理 / 会话热身）
        const val GT_WINDOW_NS = 100_000_000L

        fun card(name: String) = OverrunGuard(name, CARD_FRAC, CARD_LIMIT, CARD_WARMUP, CARD_WINDOW_NS)
        /**
         * test10：kX 机架（逐样本、不增加延迟；真机 test8 单块 4–5 ms / 10 ms 并未断音，test9 用 35% 预算频繁误旁路）。
         * 只在真会断音时旁路：预算 = 块时长 75%（kX 之后的 JamesDSP / 写注入一般 < 1 ms）；一块超过块时长本身记 2 次；
         * 连续计 50 次（≈ 0.5 s 持续超 75%）才旁路；滞回：要回落到 60% 以下才清零，介于 60–75% 时计数不增不减。
         */
        const val KX_FRAC = 0.75f
        const val KX_RESET_FRAC = 0.60f
        const val KX_LIMIT = 50
        fun kx() = OverrunGuard("kX", KX_FRAC, KX_LIMIT, CARD_WARMUP, CARD_WINDOW_NS, resetFrac = KX_RESET_FRAC, hardWeight = 2)
        fun gtcrn() = OverrunGuard("GTCRN", GT_FRAC, GT_LIMIT, GT_WARMUP, GT_WINDOW_NS)

        /** 自动旁路位（注入进程 status 的 fxoff=，界面据此显示提示） */
        const val BIT_RNNOISE = 1
        const val BIT_EQ15 = 2
        const val BIT_JDSP = 4
        const val BIT_GTCRN = 8
        const val BIT_KX = 16
    }
}
