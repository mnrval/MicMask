package com.taocrypt.micmask.inject

/**
 * fb1840（用户日志 iQOO Pad5 Pro / MT8799）：本机采集「全是数字 0」时要不要提示、要不要换录音源的纯规则（不碰 Android API，JVM 单测）。
 *
 * 以前原始麦克风连续 3 s 全 0 就提示「采集到的是纯静音（麦克风可能被系统静音或被占用）」。vivo 平板挂了系统降噪 / 回声消除后，
 * 说话停顿时也会稳定输出全 0，系统却没报任何静音，提示反复出现，用户当成「麦克风被占用」。现在只在下面任一条件成立时提示：
 * - 系统报告了静音（本机这路录音或目标应用被系统静音），且全 0 已满 [SYS_ZERO_MS]；
 * - 有目标应用正在录音，且全 0 已持续 [TGT_ZERO_MS]（目标在录、用户一直不出声的情况少见，连续这么久多半真没声音）。
 * 「换源[本机纯静音]」同样收紧：目标被系统静音时照旧（源 7 为 5 s、其他源 2 s），否则要连续 [TGT_ZERO_MS] 才换。
 */
object MicZeroHint {
    /** 系统报了静音时，全 0 持续这么久就提示（与以前的 3 s 相同） */
    const val SYS_ZERO_MS = 3000L
    /** 系统没报静音时，目标在录且全 0 持续这么久才提示 / 才换源 */
    const val TGT_ZERO_MS = 8000L

    /** shell 侧 micHint 原文（App 侧 tr() 翻译，不带 ⚠ 等符号） */
    const val TEXT_SYS = "麦克风被系统静音，采集到的是纯静音"
    const val TEXT_TGT = "目标应用在录音，但采集到的一直是纯静音"
    /** 本机录音被系统静音（以前是「麦克风被系统静音（其他应用可能占用了录音）」，去掉括号里的「占用」猜测，App 侧也不加 ⚠） */
    const val TEXT_MUTED = "麦克风被系统静音"

    enum class Why { NONE, SYS_SILENCED, TGT_REC_LONG }

    /**
     * [zeroMs] = 本机连续全 0 的时长；[ownSil] / [tgtSil] = 系统报本机 / 目标被静音；
     * [tgtRecZeroMs] = 其中目标应用一直在录音的那段连续时长（目标没在录为 0）。
     */
    fun decide(zeroMs: Long, ownSil: Boolean, tgtSil: Boolean, tgtRecZeroMs: Long): Why = when {
        zeroMs >= SYS_ZERO_MS && (ownSil || tgtSil) -> Why.SYS_SILENCED
        tgtRecZeroMs >= TGT_ZERO_MS && zeroMs >= TGT_ZERO_MS -> Why.TGT_REC_LONG
        else -> Why.NONE
    }

    fun text(why: Why): String = when (why) {
        Why.SYS_SILENCED -> TEXT_SYS
        Why.TGT_REC_LONG -> TEXT_TGT
        Why.NONE -> ""
    }

    /** 这条提示是不是本规则出的（App 侧显示时不加 ⚠） */
    fun isZeroHint(s: String): Boolean = s == TEXT_SYS || s == TEXT_TGT

    /** App 状态行显示这条 micHint 时不加 ⚠：纯静音两条 + 被系统静音 */
    fun noWarn(s: String): Boolean = isZeroHint(s) || s == TEXT_MUTED

    /**
     * 「换源[本机纯静音]」要连续多少秒（每秒峰值 ≤ -100 dB、目标在录、本机没被静音）。
     * [v7] = 当前是通话录音源 7；[tgtSil] = 目标被系统静音（系统报告的静音，照旧快速换）。
     */
    fun ownDeadNeedSec(v7: Boolean, tgtSil: Boolean): Int {
        val base = if (v7) 5 else 2
        return if (tgtSil) base else maxOf(base, (TGT_ZERO_MS / 1000).toInt())
    }
}
