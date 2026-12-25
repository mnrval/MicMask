package com.taocrypt.micmask

import com.taocrypt.micmask.inject.FxChain
import kotlin.math.abs

/**
 * 调音台「回荡」= 人声回音（延迟回声），不是混响。
 *
 * test20：回荡改成注入进程里独立的回声单元（[com.taocrypt.micmask.inject.EchoUnit] / EchoRack），不再写 FxChain 的回声参数；
 * 声卡页 / 普通页里用户自己调的 FxChain 回声（P_ECHO / P_ECHO_MS / P_ECHO_FB）与回荡互不覆盖。
 * 开关 / 程度 / 位置 / 耳返也加 都是调音台参数（ConsoleMix.P_ECHO_*，Prefs mix_cfg），随调音台下发。
 *
 * 映射曲线沿用 test19：「回荡程度」0..1（界面 0–100 %，默认 [DEFAULT]）→ 湿声 [WET_MIN]..[WET_MAX]、反馈 [FB_MIN]..[FB_MAX]；
 * 延迟 test20 起也由程度映射：[MS_MIN]..[MS_MAX] 线性（test19 是沿用效果页的延迟、超范围用 180 ms；独立单元没有效果页延迟可沿用，judgment）。
 * 纯规则，不碰 Android API、不调 tr()（JVM 单测 ConsoleEchoTest）。
 */
object ConsoleEcho {
    /** test19 的程度存这里；test20 起程度在 ConsoleMix.P_ECHO_AMT，这个键只在迁移时读一次 */
    const val AMT_KEY = "cm_echo_amt"
    /** test20 迁移做过的标记 */
    const val MIG_KEY = "cm_echo_mig20"
    const val DEFAULT = 0.5f
    const val MS_MIN = 120f
    const val MS_MAX = 250f
    const val WET_MIN = 0.08f
    const val WET_MAX = 0.6f
    const val FB_MIN = 0.1f
    const val FB_MAX = 0.65f
    /** 湿声低于这个算关（迁移识别 test19 状态用） */
    const val ON_EPS = 0.005f

    fun amt(raw: Float): Float = if (raw.isNaN()) DEFAULT else raw.coerceIn(0f, 1f)
    /** 程度 → 湿声（程度 0 时仍留一点点，开着就听得出；关才没有） */
    fun wet(a: Float): Float = WET_MIN + (WET_MAX - WET_MIN) * amt(a)
    fun fb(a: Float): Float = (FB_MIN + (FB_MAX - FB_MIN) * amt(a)).coerceAtMost(0.85f)
    /** 程度 → 延迟 ms（120..250） */
    fun ms(a: Float): Float = MS_MIN + (MS_MAX - MS_MIN) * amt(a)
    fun pct(a: Float): Int = Math.round(amt(a) * 100f)
    /** − / + 每次 5 % */
    fun step(a: Float, k: Int): Float = amt(Math.round(amt(a) * 20f + k) / 20f)

    /**
     * test20 迁移结果：[echoOn] 新回荡单元开不开；[fx] / [fxCard] 还原后的效果参数（null = 这一页没被 test19 回荡改过，不动）。
     */
    class Mig(val echoOn: Boolean, val amt: Float, val fx: List<Float>?, val fxCard: List<Float>?)

    /**
     * 这一页的 FxChain 回声是不是 test19 回荡写进去的：湿声 = wet(程度) 且反馈 = fb(程度)（test19 每次改程度都按当前程度重写这两项），
     * 延迟在 120–250 ms。用户之后在效果页自己改过回声（值不再吻合）→ 当作用户自己的回声，不动、也不算回荡开着（inferred 判据）。
     */
    fun byT19(fx: List<Float>, a: Float): Boolean {
        val e = fx.getOrNull(FxChain.P_ECHO) ?: return false
        val f = fx.getOrNull(FxChain.P_ECHO_FB) ?: return false
        val m = fx.getOrNull(FxChain.P_ECHO_MS) ?: return false
        return e > ON_EPS && abs(e - wet(a)) < 1e-4f && abs(f - fb(a)) < 1e-4f && m in MS_MIN..MS_MAX
    }

    /**
     * 还原 test19 写进 FxChain 的回声参数：有记录（[prev] = 回荡开启前的 湿声 / 反馈 / 延迟）就用记录，否则湿声与反馈置 0。
     * test19 没有留开启前的记录，所以实际总是置 0；延迟不能为 0（FxChain 范围 60–600 ms），湿声 0 时听不到，保留原值。
     */
    fun restore(fx: List<Float>, prev: Triple<Float, Float, Float>? = null): List<Float> = fx.toMutableList().also {
        if (prev != null) { it[FxChain.P_ECHO] = prev.first; it[FxChain.P_ECHO_FB] = prev.second; it[FxChain.P_ECHO_MS] = prev.third }
        else { it[FxChain.P_ECHO] = 0f; it[FxChain.P_ECHO_FB] = 0f }
    }

    /** 旧设置迁移（只做一次）：两页里任一页的回声是 test19 回荡写的 → 新单元开、程度不变，并还原那一页 */
    fun migrate(rawAmt: Float, fx: List<Float>, fxCard: List<Float>): Mig {
        val a = amt(rawAmt)
        val n = byT19(fx, a); val c = byT19(fxCard, a)
        return Mig(n || c, a, if (n) restore(fx) else null, if (c) restore(fxCard) else null)
    }
}
