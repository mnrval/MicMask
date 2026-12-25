/*
 * MicMask — 伴奏抓取方式的选择 / 回退状态机与 Quve 方式的混音规则规划（纯逻辑，可在 JVM 单测）。
 *
 * [planMixRules] 与 [CAPTURED_USAGES] / [NON_CAPTURED_USAGES] / [MAX_CRITERIA_PER_MIX] 改编自 Quve
 * （https://github.com/nanbeimerco/Quve，app/src/main/java/com/superglobalpeq/app/service/AudioLoopbackUserService.kt，
 * v1.11.2 / 54d4720），Quve 以 GNU General Public License v3.0 发布；MicMask 同为 GPL-3.0。
 * 改动：去掉 Quve 的「本 App / 服务 uid 必排」合并逻辑（MicMask 由注入进程自己给出必排 uid）、加「只抓指定 uid」的包含模式。
 *
 * This file is part of MicMask, free software under the GNU General Public License v3.0 (or later).
 * Portions adapted from Quve, licensed under the GNU General Public License v3.0.
 */
package com.taocrypt.micmask.inject

/** 伴奏抓取方式（设置「伴奏抓取方式」；App → 注入进程 TX_MIX op 5 末尾的 int） */
object AccCapMode {
    const val AUTO = 0
    const val SCRCPY = 1
    const val QUVE = 2
    fun clamp(m: Int) = if (m in AUTO..QUVE) m else AUTO
}

/** 实际在跑的抓取路径（0 = 没在抓） */
object AccCapPath {
    const val NONE = 0
    const val SCRCPY = 1
    const val QUVE = 2
    fun name(p: Int) = when (p) { SCRCPY -> "scrcpy"; QUVE -> "quve"; else -> "none" }
}

/**
 * 回退状态机（一次 op 5 新建一个）：
 * - 固定方式（SCRCPY / QUVE）：只试这一条，失败 / 全 0 只报告不切换。
 * - 自动：按 [order] 试；注册失败立即试下一条；跑起来后「有媒体在播放却 3 s 全 0」也切下一条（每条只切走一次）；
 *   全都试过：注册失败时退回之前能注册上的那条（虽然全 0 也比没有强），都注册不上就报失败；全 0 时留在当前这条不再来回切。
 * - [prefer]：本注入进程里上次真正抓到过声音的路径，自动模式下先试它。
 */
class AccCapSwitch(mode: Int, prefer: Int = AccCapPath.NONE) {
    val mode = AccCapMode.clamp(mode)
    val order: List<Int> = when (this.mode) {
        AccCapMode.SCRCPY -> listOf(AccCapPath.SCRCPY)
        AccCapMode.QUVE -> listOf(AccCapPath.QUVE)
        else -> if (prefer == AccCapPath.QUVE) listOf(AccCapPath.QUVE, AccCapPath.SCRCPY) else listOf(AccCapPath.SCRCPY, AccCapPath.QUVE)
    }
    private val tried = LinkedHashMap<Int, String>()
    private val registered = LinkedHashSet<Int>()
    var current = AccCapPath.NONE; private set
    /** 当前路径已抓到过非零声音 */
    var heard = false; private set
    /** 每次切换 / 失败的原因（写日志用，也回给 App 状态行） */
    val history = ArrayList<String>()

    fun first(): Int { current = order.first(); return current }

    fun onStarted(path: Int) { current = path; registered += path; heard = false }

    fun onSound(path: Int) { if (path == current) heard = true }

    /** 注册 / 建 sink 失败：返回下一条要试的路径，null = 没得试了 */
    fun onStartFail(path: Int, reason: String): Int? {
        tried[path] = "start: $reason"; history += "${AccCapPath.name(path)} start failed: $reason"
        registered -= path
        val next = nextUntried()
        if (next != null) { current = next; return next }
        // 自动：之前那条能注册（只是全 0），退回它
        val back = if (mode == AccCapMode.AUTO) registered.lastOrNull() else null
        current = back ?: AccCapPath.NONE
        if (back != null) history += "back to ${AccCapPath.name(back)}"
        return back
    }

    /** 跑着但「有媒体在播放却 3 s 全 0」：返回要切去的路径，null = 不切 */
    fun onSilent(path: Int): Int? {
        if (mode != AccCapMode.AUTO || path != current || heard) return null
        if (tried.containsKey(path)) return null
        tried[path] = "silent"; history += "${AccCapPath.name(path)} silent 3s"
        val next = nextUntried() ?: return null
        current = next
        return next
    }

    /** 跑着时 read 出错停了：自动模式切下一条（等同注册失败） */
    fun onRunFail(path: Int, reason: String): Int? = if (path != current) null else onStartFail(path, "run: $reason")

    private fun nextUntried(): Int? = if (mode != AccCapMode.AUTO) null else order.firstOrNull { it !in tried && it != current }
}

// ---------------------------------------------------------------- Quve 方式的规则规划（改编自 Quve，GPL-3.0）

/** AudioPolicy.h MAX_CRITERIA_PER_MIX：JNI 层会悄悄丢掉超出的条件（Quve 注释原意） */
const val MAX_CRITERIA_PER_MIX = 20

/** AudioAttributes.USAGE_*（常量直接写数值，免得单测依赖 android.jar） */
object AccUsage {
    const val UNKNOWN = 0; const val MEDIA = 1; const val VOICE_COMMUNICATION = 2; const val VOICE_COMMUNICATION_SIGNALLING = 3
    const val ALARM = 4; const val NOTIFICATION = 5; const val NOTIFICATION_RINGTONE = 6; const val NOTIFICATION_COMMUNICATION_REQUEST = 7
    const val NOTIFICATION_COMMUNICATION_INSTANT = 8; const val NOTIFICATION_COMMUNICATION_DELAYED = 9; const val NOTIFICATION_EVENT = 10
    const val ASSISTANCE_ACCESSIBILITY = 11; const val ASSISTANCE_NAVIGATION_GUIDANCE = 12; const val ASSISTANCE_SONIFICATION = 13
    const val GAME = 14; const val ASSISTANT = 16
}

/** 要抓的用途：媒体 / 游戏 / 未知 */
val CAPTURED_USAGES = listOf(AccUsage.MEDIA, AccUsage.GAME, AccUsage.UNKNOWN)

/** SDK 里 App 能设的其余用途（「排除用途」模式下逐个 excludeRule） */
val NON_CAPTURED_USAGES = listOf(
    AccUsage.VOICE_COMMUNICATION, AccUsage.VOICE_COMMUNICATION_SIGNALLING, AccUsage.ALARM, AccUsage.NOTIFICATION,
    AccUsage.NOTIFICATION_RINGTONE, AccUsage.NOTIFICATION_COMMUNICATION_REQUEST, AccUsage.NOTIFICATION_COMMUNICATION_INSTANT,
    AccUsage.NOTIFICATION_COMMUNICATION_DELAYED, AccUsage.NOTIFICATION_EVENT, AccUsage.ASSISTANCE_ACCESSIBILITY,
    AccUsage.ASSISTANCE_NAVIGATION_GUIDANCE, AccUsage.ASSISTANCE_SONIFICATION, AccUsage.ASSISTANT,
)

/**
 * 一个回环混音的条件：
 * - [excludeUsages] = true：[usages] 是「不抓」的用途（excludeRule），抓其余全部；false：[usages] 是要抓的（addRule）。
 * - [includeUids] 非空：只抓这些 uid（addMixRule RULE_MATCH_UID）；否则 [excludedUids] 逐个 excludeMixRule。
 * - [droppedUids]：超出 20 条上限、没能排除的 uid（日志里报）。
 */
class MixRulePlan(val excludeUsages: Boolean, val usages: List<Int>, val includeUids: List<Int>, val excludedUids: List<Int>, val droppedUids: List<Int>) {
    val criteria get() = usages.size + includeUids.size + excludedUids.size
    override fun toString() = "excludeUsages=$excludeUsages usages=${usages.size} include=${includeUids} exclude=${excludedUids}" +
        if (droppedUids.isNotEmpty()) " dropped=$droppedUids" else ""
}

/**
 * Quve：AudioService 在有「点名 USAGE_MEDIA」的回环策略时跳过 ACTION_AUDIO_BECOMING_NOISY（拔耳机不暂停、直接外放）；
 * 改成「排除其余用途」抓到的是同一批声音却不点名 MEDIA，系统照常先暂停播放器。代价是条件多，[excludedUids] 放不下时
 * 退回「点名要抓的用途」。[excludedUids] 须把必排 uid（本进程 / 本 App / 目标聊天 App）放前面：超限时从末尾丢。
 * [nonCapturedUsages] 是本机 AudioAttributes 规整后的值（新系统会把废弃的通知用途合并，能多放几个 uid）。
 * MicMask 加：[includeUids] 非空时只抓这些 App（点名用途 + uid 包含），不再排除 uid。
 */
fun planMixRules(excludedUids: IntArray, nonCapturedUsages: List<Int> = NON_CAPTURED_USAGES, includeUids: IntArray = IntArray(0)): MixRulePlan {
    if (includeUids.isNotEmpty()) {
        val cap = MAX_CRITERIA_PER_MIX - CAPTURED_USAGES.size
        val inc = includeUids.distinct()
        return MixRulePlan(false, CAPTURED_USAGES, inc.take(cap), emptyList(), inc.drop(cap))
    }
    val ex = excludedUids.distinct()
    val distinctUsages = nonCapturedUsages.distinct()
    val excludeUsages = distinctUsages.size + ex.size <= MAX_CRITERIA_PER_MIX
    val usages = if (excludeUsages) distinctUsages else CAPTURED_USAGES
    val uidCapacity = MAX_CRITERIA_PER_MIX - usages.size
    return MixRulePlan(excludeUsages, usages, emptyList(), ex.take(uidCapacity), ex.drop(uidCapacity))
}

/** 「排除用途」那套被系统拒绝时的退路：点名要抓的用途 + 同样的 uid 排除 */
fun planMixRulesInclusive(excludedUids: IntArray): MixRulePlan {
    val ex = excludedUids.distinct()
    val cap = MAX_CRITERIA_PER_MIX - CAPTURED_USAGES.size
    return MixRulePlan(false, CAPTURED_USAGES, emptyList(), ex.take(cap), ex.drop(cap))
}

/** 必排 uid 排在前（本进程、真麦录音 uid、MicMask App），其后目标聊天 App；去重、去掉负数 */
fun accExcludeUids(mandatory: List<Int>, targets: List<Int>): IntArray =
    (mandatory + targets).filter { it >= 0 }.distinct().toIntArray()
