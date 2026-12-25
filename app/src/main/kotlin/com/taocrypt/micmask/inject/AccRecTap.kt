package com.taocrypt.micmask.inject

/**
 * test15：悬浮窗录音「混入伴奏」的回传取点（注入进程，实时变声主循环每块写一次；App 经 TX_MIX op 6/7/8 开、拉、关）。
 *
 * 写入（音频线程）：本块真麦（[withMic] 时，效果链之前的原始麦克风，已按麦克风静音置零）+ 本块伴奏（调音台伴奏通道推子 / 静音 × 伴奏送发送电平，
 * 不含总线推子）。两路按块同时写进各自的环形缓冲，样本数始终相同，所以 App 一次拉回的两段天然逐样本对齐。
 *
 * 对齐：伴奏先过一条延迟线，延后 [delayS] 样本再写——用户按「听到伴奏」的时刻唱，人声要再经 采集块 + 麦克风积压 + 采集硬件 才进主循环，
 * 导入伴奏还要加耳返排队（伴奏从主循环到耳机的时间）。延迟由 Binder 侧控制线程估算（inferred，未真机标定），变化 ≥ 20 ms 才跟随（跳变处 1 块交叉淡化）。
 * 只要伴奏（不录真麦）时 App 自己录声音，两者没有共同时钟，延迟固定 0。
 *
 * 防泄漏：开着时满 [maxMs]（App 请求，≤ 6 分钟）或 [IDLE_MS] 内没人来拉 → 自动关闭并记下原因；关着时 [write] 立即返回。
 * 纯 Kotlin（时钟由调用方传入），JVM 单测直接跑。
 */
class AccRecTap(private val sr: Int = 48000, capMs: Int = 2000, maxDelayMs: Int = 1000, private val maxBlock: Int = 4800) {
    companion object {
        const val IDLE_MS = 3000L
        const val MAX_MS = 6 * 60_000L
        /** 延迟变化小于这个（ms）不跟随 */
        const val FOLLOW_MS = 20
        const val STOP_NONE = 0; const val STOP_APP = 1; const val STOP_DEADLINE = 2; const val STOP_IDLE = 3
    }

    private val cap = sr * capMs / 1000
    private val micRing = ShortRing(cap)
    private val accRing = ShortRing(cap)
    private val dlen = sr * maxDelayMs / 1000 + maxBlock
    private val dl = FloatArray(dlen)
    private var dw = 0
    private var curD = 0
    private val micBlk = ShortArray(maxBlock)
    private val accBlk = ShortArray(maxBlock)

    @Volatile var on = false; private set
    @Volatile var withMic = false; private set
    @Volatile var stopReason = STOP_NONE; private set
    @Volatile private var deadline = 0L
    @Volatile private var lastPull = 0L
    /** 当前实际用的伴奏延后（样本） */
    @Volatile var appliedDelay = 0; private set

    @Synchronized fun start(maxMs: Long, mic: Boolean, nowMs: Long) {
        micRing.clear(); accRing.clear()
        java.util.Arrays.fill(dl, 0f); dw = 0; curD = -1
        withMic = mic
        deadline = nowMs + maxMs.coerceIn(1000L, MAX_MS)
        lastPull = nowMs
        stopReason = STOP_NONE
        on = true
    }

    @Synchronized fun stop(reason: Int = STOP_APP) {
        if (!on) return
        on = false; stopReason = reason
        micRing.clear(); accRing.clear()
    }

    /** 到期 / 没人拉：自动关闭。返回 true = 本次关掉了 */
    fun checkExpire(nowMs: Long): Boolean {
        if (!on) return false
        val r = when { nowMs >= deadline -> STOP_DEADLINE; nowMs - lastPull > IDLE_MS -> STOP_IDLE; else -> STOP_NONE }
        if (r == STOP_NONE) return false
        stop(r); return true
    }

    /**
     * 音频线程，每块：[mic] 本块原始麦克风（[withMic] 时需要；null 按 0），[acc] 本块伴奏原样（[accOn] = 有），[gain] 伴奏增益，
     * [delayS] 期望的伴奏延后（样本；只录伴奏时调用方传 0）。
     */
    fun write(mic: ShortArray?, acc: FloatArray?, accOn: Boolean, gain: Float, delayS: Int, n: Int, nowMs: Long) {
        if (!on) return
        if (checkExpire(nowMs)) return
        val k = minOf(n, maxBlock)
        val want = if (withMic) delayS.coerceIn(0, dlen - maxBlock - 1) else 0
        val d0 = if (curD < 0) want else curD
        val d1 = if (curD < 0 || kotlin.math.abs(want - curD) * 1000 >= FOLLOW_MS * sr) want else curD
        // 写延迟线
        var w = dw
        for (i in 0 until k) { dl[w] = if (accOn && acc != null) acc[i] * gain else 0f; w++; if (w == dlen) w = 0 }
        var r0 = dw - d0; if (r0 < 0) r0 += dlen
        var r1 = dw - d1; if (r1 < 0) r1 += dlen
        val inv = 1f / k
        for (i in 0 until k) {
            val y = if (d0 == d1) dl[r1] else { val a = (i + 1) * inv; dl[r0] * (1f - a) + dl[r1] * a }
            accBlk[i] = (y * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            r0++; if (r0 == dlen) r0 = 0; r1++; if (r1 == dlen) r1 = 0
        }
        dw = w; curD = d1; appliedDelay = d1
        synchronized(this) {
            if (!on) return
            if (withMic) {
                if (mic != null) System.arraycopy(mic, 0, micBlk, 0, k) else java.util.Arrays.fill(micBlk, 0, k, 0)
                micRing.write(micBlk, 0, k)
            }
            accRing.write(accBlk, 0, k)
        }
    }

    /** 拉取（Binder 线程）：最多 [max] 样本；返回 (真麦 或 null, 伴奏)，两段等长 */
    @Synchronized fun pull(max: Int, nowMs: Long): Pair<ShortArray?, ShortArray> {
        lastPull = nowMs
        if (!on) return null to ShortArray(0)
        val k = minOf(max.coerceAtLeast(0), accRing.size(), if (withMic) micRing.size() else Int.MAX_VALUE)
        val a = ShortArray(k); accRing.read(a, 0, k)
        val m = if (withMic) ShortArray(k).also { micRing.read(it, 0, k) } else null
        return m to a
    }
}

/** test15：快捷录音混入伴奏的混音（App 进程，纯函数，可单测）：人声 + 伴奏，超出 ±0.95 软限幅（与调音台同一条曲线） */
object AccRecMix {
    /** [voice] 与 [acc] 逐样本相加写回 [out]（可与 [voice] 同一数组）；[acc] 不足 [n] 的部分按 0。返回本块峰值（|s16|） */
    fun mix(voice: ShortArray, acc: ShortArray?, accN: Int, out: ShortArray, n: Int): Int {
        var pk = 0
        for (i in 0 until n) {
            val v = voice[i] / 32768f
            val a = if (acc != null && i < accN) acc[i] / 32768f else 0f
            val y = if (a == 0f) v else ConsoleMix.soft(v + a)
            val s = (y * 32768f).toInt().coerceIn(-32768, 32767)
            out[i] = s.toShort()
            val ab = kotlin.math.abs(s); if (ab > pk) pk = ab
        }
        return pk
    }
}
