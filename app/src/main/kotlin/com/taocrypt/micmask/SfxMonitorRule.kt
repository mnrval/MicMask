package com.taocrypt.micmask

/**
 * 送麦时本机怎么听音效（纯规则，不调 tr()，JVM 单测 SfxMonitorRuleTest）。
 *
 * test20（用户报：调音台耳返拉到 0 仍能听到音效）：以前送麦时 App 另起 SpeakerSfx 用媒体流外放一份，完全绕过调音台耳返总线。现在：
 *  - 变声中（注入 liveOn）+ 耳返开：音效经注入进程 ConsoleMix 的耳返总线出声（音效推子 × 音效送耳返 × 耳返总推子），不再额外外放，避免双份；
 *  - 变声中 + 耳返关 + 「送麦时外放」开：SpeakerSfx 外放，增益乘调音台音效耳返增益（[com.taocrypt.micmask.inject.ConsoleMix.SfxMon]），
 *    拉到 0 / 静音即不外放，推子变化实时更新；
 *  - 没在变声（注入没开）：行为不变，只看「送麦时外放」开关。
 */
object SfxMonitorRule {
    /** 注入服务耳返里是否含音效：test20 起含（ConsoleMix 耳返总线，音效默认送耳返 0 dB） */
    const val MONITOR_HAS_SFX = true

    /**
     * [monSwitch] 当前素材对应的「送麦时外放」开关（音效包 / 本地音频各一个）；
     * [earMonitor] 实时耳返开关；[injLive] 注入通道在运行（在送麦）。返回 true = App 里用媒体流再放一份
     */
    fun playLocal(monSwitch: Boolean, earMonitor: Boolean, injLive: Boolean): Boolean =
        monSwitch && !(MONITOR_HAS_SFX && earMonitor && injLive)

    /** App 外放这一份的增益：变声中乘调音台音效耳返增益 [mixMon]，否则原样 */
    fun localGain(base: Float, injLive: Boolean, mixMon: Float): Float = if (injLive) base * mixMon.coerceIn(0f, 4f) else base

    /** 日志用：本地听到音效的途径 */
    fun localPath(monSwitch: Boolean, earMonitor: Boolean, injLive: Boolean): String = when {
        MONITOR_HAS_SFX && earMonitor && injLive -> "调音台耳返总线（音效推子 × 音效送耳返 × 耳返总推子）"
        playLocal(monSwitch, earMonitor, injLive) -> if (injLive) "App 媒体流外放（× 调音台音效耳返增益）" else "App 媒体流外放"
        else -> "无（送麦时外放关）"
    }
}
