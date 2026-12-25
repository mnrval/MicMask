package com.taocrypt.micmask

/**
 * NPU HuBERT / 音高「慢返回」退避（断音反馈 12-22，小米 25060RK16C / MT6991）。纯逻辑，不依赖 Android，便于 JVM 单测。
 *
 * 现象：天玑 NPU HuBERT 平时一块 45–80 ms，偶发一块卡约 3 s 才返回（不报错），成串出现（间隔约 3.2 s）。
 * 卡住期间录音环被撑满、积压上限丢说话段，按语音键前后的话被吃掉。原来只有「连续出错 3 次」才改 CPU，慢返回算成功。
 * 这里参照声码器的卡顿退避（LiveRvc.noteVocStall）：
 *  - 慢返回：单次耗时 ≥ [slowMs]（块长 × [SLOW_FACTOR]，至少 [SLOW_FLOOR_MS]）。
 *  - 触发：[WINDOW_MS] 内慢返回 ≥ [SLOW_MAX] 次（连续卡），或这些慢返回累计超出预算（耗时 − 块长）≥ [excessMs]
 *   （一次卡约 3 s 就足以撑爆 3 s 的录音环，不等第二次）。
 *  - 第一次触发 = [Verdict.PARK]：本次会话改用 CPU，NPU 对象留着，下次开始变声（[sessionStart]）再试一次；
 *    再次触发 = [Verdict.OFF]：本次加载内不再用 NPU（重新加载模型后重新计数）。
 * 不是线程安全的：只在特征线程上调用（LiveRvc 的 live-feat）。
 */
class NpuSlowGuard {
    enum class Verdict { OK, SLOW, PARK, OFF }

    companion object {
        const val SLOW_FACTOR = 2
        /** 块长很短时也至少这么久才算慢（正常抖动、GC 不算） */
        const val SLOW_FLOOR_MS = 400L
        const val WINDOW_MS = 30_000L
        const val SLOW_MAX = 2
        /** 累计超出预算的下限；另取块长 × [EXCESS_BLOCKS] 的较大值 */
        const val EXCESS_FLOOR_MS = 2000L
        const val EXCESS_BLOCKS = 4
        /** 退避后允许重试 NPU 的次数（每次在下一次开始变声时） */
        const val RETRIES = 1

        fun slowMs(blockMs: Int): Long = maxOf(blockMs.toLong() * SLOW_FACTOR, SLOW_FLOOR_MS)
        fun excessMs(blockMs: Int): Long = maxOf(blockMs.toLong() * EXCESS_BLOCKS, EXCESS_FLOOR_MS)
    }

    /** 窗口内的慢返回：[时刻 ms, 超出预算 ms] */
    private val slow = ArrayDeque<LongArray>()
    var trips = 0; private set
    /** true = 已退避（NPU 暂停），等下次会话重试 */
    var parked = false; private set
    val inWindow: Int get() = slow.size
    val windowExcessMs: Long get() = slow.sumOf { it[1] }
    /** 最近一次 [note] 判为慢时，窗口内的慢返回次数与累计超出（触发后窗口会清空，日志读这两个） */
    var lastCount = 0; private set
    var lastExcessMs = 0L; private set
    /** 本次运行已不再用 NPU（触发次数超过可重试次数） */
    val off: Boolean get() = trips > RETRIES

    /** 记一次 NPU 推理耗时；[blockMs] = 当前块长（预算）。返回本次的判断 */
    fun note(ms: Long, blockMs: Int, nowMs: Long): Verdict {
        if (blockMs <= 0 || ms < slowMs(blockMs)) return Verdict.OK
        while (slow.isNotEmpty() && nowMs - slow.first()[0] > WINDOW_MS) slow.removeFirst()
        slow.addLast(longArrayOf(nowMs, (ms - blockMs).coerceAtLeast(0)))
        lastCount = slow.size; lastExcessMs = windowExcessMs
        if (slow.size < SLOW_MAX && windowExcessMs < excessMs(blockMs)) return Verdict.SLOW
        slow.clear()
        trips++
        return if (trips <= RETRIES) { parked = true; Verdict.PARK } else { parked = false; Verdict.OFF }
    }

    /** 开始新的变声会话：之前退避过且还能重试 → 返回 true（调用方把 NPU 换回来），只返回一次 */
    fun sessionStart(): Boolean {
        slow.clear()
        if (!parked) return false
        parked = false
        return true
    }

    /** 暂停中的 NPU 对象被丢掉了（换维度 / 关开关）：不再等重试，次数保留 */
    fun drop() { slow.clear(); parked = false }

    /** 换了新的 NPU 模型（重新加载 / 维度变了）：从头计数 */
    fun reset() { slow.clear(); trips = 0; parked = false }
}
