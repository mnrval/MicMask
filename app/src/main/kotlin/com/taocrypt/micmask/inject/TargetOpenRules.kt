package com.taocrypt.micmask.inject

/**
 * 2.1.4-alpha.2：目标开麦前后、蓝牙通话链路、目标窗口小结的纯规则（不碰 Android API、不调 tr()，JVM 单测）。
 * 日志文字由 InjectorService 拼，这里只管判定和数字。
 */
object TargetOpenRules {
    /** Hidden UIDs retain the old compatibility fallback; known system clients are not app targets. */
    fun countRecording(uid: Int, all: Boolean, targets: IntArray, caller: Int, self: Int,
                       recorder: Int, telephony: Boolean): Boolean =
        uid != self && uid != recorder && !(uid == caller && uid >= 0) && !telephony &&
            (uid < 0 || (uid >= 10000 && (all || uid in targets)))

    // ---- A1：目标开麦即被静音 → 立即走静音处理，不等每秒计数满 2 s
    /** 目标开麦（录音数 0 → ≥1）后这段时间内本机录音被系统静音，算「开麦即被静音」 */
    const val SIL_FAST_WINDOW_MS = 2000L
    /** 开麦窗口内额外查一次本机静音状态的间隔（平时每 1 s 查一次） */
    const val SIL_FAST_POLL_MS = 100L
    /** 最近一次重建录音（任何原因，含看门狗 read 出错）之后这么久内不走快速路径，免得和看门狗 / 其他重建叠在一起 */
    const val SIL_FAST_REBUILD_GAP_MS = 1000L

    /** 是否立即按「被系统静音 2 s」处理。[openAgeMs] = 目标开麦至今；[sinceRebuildMs] = 上次重建录音至今（没重建过传很大的数） */
    fun fastSilence(openAgeMs: Long, silenced: Boolean, sinceRebuildMs: Long): Boolean =
        silenced && openAgeMs in 0..SIL_FAST_WINDOW_MS && sinceRebuildMs >= SIL_FAST_REBUILD_GAP_MS

    // ---- A2：目标开麦时裁旧积压
    /** 开麦前近这么久输出全是静音，才用更积极的口径 */
    const val QUIET_BEFORE_MS = 1000L
    /** 积极口径的下限（毫秒） */
    const val QUIET_KEEP_MIN_MS = 150
    /** 积极裁剪后这么久内断流 → 本次变声改回原口径（弱机保护） */
    const val QUIET_GUARD_MS = 2000L

    /** 积极口径要把近 1 s 谷底拉到的位置：预缓冲的一半，且不低于 [QUIET_KEEP_MIN_MS] */
    fun quietTarget(prime: Int, sr: Int): Int = maxOf(sr * QUIET_KEEP_MIN_MS / 1000, prime / 2)

    /**
     * 开麦裁剪后保留多少样本（≥ obNow = 不裁）。
     * 原口径：把谷底拉回预缓冲，且至少留 预缓冲 + 余量；积极口径（[quietOk]：开麦前近 1 s 全是静音输出、本次没被弱机保护关掉）：
     * 把谷底拉到 [quietTarget]，取两者中留得少的。[valley] < 0（还没有完整 1 s 统计）不裁。
     */
    fun openKeep(obNow: Int, valley: Int, prime: Int, trimJit: Int, sr: Int, quietOk: Boolean): Int {
        if (valley < 0) return obNow
        val normal = maxOf(prime + trimJit, obNow - (valley - prime))
        if (!quietOk) return normal
        val t = quietTarget(prime, sr)
        return minOf(normal, maxOf(t, obNow - (valley - t)))
    }

    // ---- B2：蓝牙麦只在目标录音时占用通话链路
    /** 目标停录这么久后释放通话链路（防按住说话频繁切换） */
    const val BT_IDLE_RELEASE_MS = 3000L
    /** 目标开麦后重新打开通话链路：通信设备已是蓝牙且过了这么久才把录音切到蓝牙麦（SCO 建链 0.3–1 s，期间机身麦顶上） */
    const val BT_READY_MIN_MS = 500L
    /** 最多等这么久，到点不管通信设备状态都切过去（之后由蓝牙麦全 0 判定兜底） */
    const val BT_READY_MAX_MS = 1500L

    fun btShouldPark(lazy: Boolean, btSelected: Boolean, fellBack: Boolean, recCount: Int, idleMs: Long, parked: Boolean): Boolean =
        lazy && btSelected && !fellBack && !parked && recCount == 0 && idleMs >= BT_IDLE_RELEASE_MS

    fun btSwitchNow(elapsedMs: Long, commIsBt: Boolean): Boolean =
        (commIsBt && elapsedMs >= BT_READY_MIN_MS) || elapsedMs >= BT_READY_MAX_MS
}

/** 2.1.4-alpha.2（快手隔字吞 F1）：一次目标录音窗口（目标录音数 ≥1 → 0）的统计 */
data class TargetWindow(
    val pkg: String,
    val durMs: Long,
    /** 推理块（不含静音跳过的块） */
    val blocks: Long,
    val drops: Long,
    val gated: Long,
    val under: Long,
    val featP50: Long,
    val synP50: Long,
    val blockMs: Int,
    /** 窗口内每秒采样的大核当前频率（各大核取最高）中位，MHz；-1 = 读不到 */
    val bigMhz: Int,
    /** 同上 ÷ cpuinfo_max_freq 的中位；< 0 = 读不到 */
    val bigRatio: Float,
    val fg: String,
    val sched27: Boolean,
) {
    val dropPct: Int get() = if (blocks + drops <= 0) 0 else (drops * 100 / (blocks + drops)).toInt()
}

/**
 * 按目标应用记最近一次窗口是否「丢块多且被限频」，给状态行 / 「延迟太高？」用。
 * 判定：丢块 ≥ [MIN_DROPS] 且丢块率 ≥ [SLOW_DROP_PCT]%，且大核当前频率中位 ≤ 峰值的 [SLOW_FREQ_RATIO]。
 * 同一应用后来一次窗口丢块率 < [CLEAR_DROP_PCT]%（且推理块够多）就撤掉提示。线程安全。
 */
class SlowAppTracker {
    companion object {
        const val MIN_DROPS = 3L
        const val SLOW_DROP_PCT = 20
        const val SLOW_FREQ_RATIO = 0.5f
        const val CLEAR_DROP_PCT = 10
        const val CLEAR_MIN_BLOCKS = 6L

        fun slow(w: TargetWindow): Boolean =
            w.drops >= MIN_DROPS && w.dropPct >= SLOW_DROP_PCT && w.bigRatio >= 0f && w.bigRatio <= SLOW_FREQ_RATIO

        fun clean(w: TargetWindow): Boolean = w.blocks >= CLEAR_MIN_BLOCKS && w.dropPct < CLEAR_DROP_PCT

        /** 中位数（空 = -1） */
        fun median(v: List<Int>): Int = if (v.isEmpty()) -1 else v.sorted()[v.size / 2]
        fun medianF(v: List<Float>): Float = if (v.isEmpty()) -1f else v.sorted()[v.size / 2]
        /** 出现最多的（空 = "?"） */
        fun mode(v: List<String>): String = v.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "?"
    }

    private val slowPkgs = LinkedHashMap<String, TargetWindow>()

    /** 记一次窗口；返回这次判定（true = 提示中） */
    @Synchronized fun update(w: TargetWindow): Boolean {
        if (w.pkg.isEmpty()) return false
        return when {
            slow(w) -> { slowPkgs.remove(w.pkg); slowPkgs[w.pkg] = w; true }
            clean(w) -> { slowPkgs.remove(w.pkg); false }
            else -> w.pkg in slowPkgs
        }
    }

    /** 最近一次被判定为「丢块多且被限频」的应用（没有 = null） */
    @Synchronized fun latest(): TargetWindow? = slowPkgs.values.lastOrNull()

    @Synchronized fun clear() = slowPkgs.clear()

    /** 状态字段 slow= 的值：包名,丢块率,大核MHz,频率比%,27版调度(1/0)；没有为空 */
    @Synchronized fun statusValue(): String = latest()?.let {
        "${it.pkg},${it.dropPct},${it.bigMhz},${if (it.bigRatio < 0f) -1 else (it.bigRatio * 100).toInt()},${if (it.sched27) 1 else 0}"
    } ?: ""
}
