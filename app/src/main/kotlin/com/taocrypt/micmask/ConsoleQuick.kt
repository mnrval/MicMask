package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ConsoleMix
import com.taocrypt.micmask.inject.MixMeter

/**
 * test17：调音台快捷开关与信息行（声卡页调音台卡与调音台悬浮窗共用，口径一致）。
 *
 * 快捷开关都映射到已有功能，不新造状态：
 *  - 虚拟声卡 = 声卡模式（liveMode 2）在运行；点 = [MainViewModel.startMode] (2)（在跑就停，其他模式在跑就切过来）。
 *  - 耳返 = [UiState.liveMonitor]；点 = [MainViewModel.requestLiveMonitor]（外放时 App 内弹确认、悬浮窗 4 秒内再点确认，同变声悬浮窗）。
 *  - 降噪 = [UiState.liveAec]（通话录音源回声消除 + 降噪，同变声悬浮窗「降噪」；变声中切换会重启一次）。
 *  - （test20 起快捷行不再有「音效包」跳转键；音效页签 / 区块本身保留，见 [ConsoleSfx]）
 *  - 回荡 = 人声回音（延迟回声，见 [ConsoleEcho]）。test20 起是注入进程里独立的回声单元（EchoRack），不再改 FxChain 的回声参数：
 *    开关 / 程度 / 位置 / 耳返也加 = 调音台参数 ConsoleMix.P_ECHO_ON / P_ECHO_AMT / P_ECHO_POS / P_ECHO_MON（随 mix_cfg 持久化与下发）。
 *    调音台卡 / 悬浮窗里开着时可调程度与位置（位置 = 混音后时多一个「耳返也加回荡」）。
 *  - 闪避 = 调音台「说话闪避」（ConsoleMix.P_DUCK）。
 *
 * 信息行：当前模式 · 链路延迟（与悬浮 kX 调音台同一组 latencyParts，同一算法）· 伴奏对齐延后（MixMeter.delayMs）。
 */
object ConsoleQuick {
    const val Q_VSC = 0
    const val Q_MON = 1
    const val Q_NR = 2
    // 3 = 原「音效包」（test20 移除），编号不复用
    const val Q_REV = 4
    const val Q_DUCK = 5

    class Item(val id: Int, val label: String, val on: Boolean)

    fun echoOn(st: UiState): Boolean = (st.mix.getOrNull(ConsoleMix.P_ECHO_ON) ?: 0f) > 0.5f
    fun echoPos(st: UiState): Int = com.taocrypt.micmask.inject.EchoRack.pos(st.mix.getOrNull(ConsoleMix.P_ECHO_POS) ?: Float.NaN)
    fun echoMon(st: UiState): Boolean = (st.mix.getOrNull(ConsoleMix.P_ECHO_MON) ?: 1f) > 0.5f
    /** 位置选项（下标 = EchoRack.POS_*） */
    fun echoPosLabels(): List<String> = listOf(tr("效果链后"), tr("kX 后"), tr("JamesDSP 后"), tr("混音后"))

    fun items(st: UiState): List<Item> = listOf(
        Item(Q_VSC, tr("虚拟声卡"), st.liveOn && st.liveMode == 2),
        Item(Q_MON, tr("耳返"), st.liveMonitor),
        Item(Q_NR, tr("降噪"), st.liveAec),
        Item(Q_REV, tr("回荡"), echoOn(st)),
        Item(Q_DUCK, tr("闪避"), (st.mix.getOrNull(ConsoleMix.P_DUCK) ?: 0f) > 0.5f),
    )

    fun toggle(vm: MainViewModel, id: Int, fromFloat: Boolean) {
        val st = vm.state.value
        when (id) {
            Q_VSC -> vm.startMode(2)
            Q_MON -> vm.requestLiveMonitor(!st.liveMonitor, fromFloat = fromFloat)
            Q_NR -> vm.toggleLiveAecAnywhere()
            Q_REV -> setEcho(vm, !echoOn(st))
            Q_DUCK -> vm.setMix(ConsoleMix.P_DUCK, if ((st.mix.getOrNull(ConsoleMix.P_DUCK) ?: 0f) > 0.5f) 0f else 1f)
        }
        L.i("调音台快捷开关 $id（${if (fromFloat) "悬浮窗" else "App"}）")
    }

    fun echoAmt(vm: MainViewModel): Float = ConsoleEcho.amt(vm.state.value.mix.getOrNull(ConsoleMix.P_ECHO_AMT) ?: ConsoleEcho.DEFAULT)

    /** 回荡开 / 关（关 = 注入进程里停止送新输入，尾音自然放完再旁路） */
    fun setEcho(vm: MainViewModel, on: Boolean) { vm.setMix(ConsoleMix.P_ECHO_ON, if (on) 1f else 0f); L.i("调音台回荡 → ${if (on) "开" else "关"}") }
    /** 调「回荡程度」：关着也记下，下次打开用 */
    fun setEchoAmt(vm: MainViewModel, a: Float) = vm.setMix(ConsoleMix.P_ECHO_AMT, ConsoleEcho.amt(a))
    /** 回荡位置（EchoRack.POS_*）；旧位置的尾音自然放完 */
    fun setEchoPos(vm: MainViewModel, pos: Int) { vm.setMix(ConsoleMix.P_ECHO_POS, pos.coerceIn(0, 3).toFloat()); L.i("调音台回荡位置 → $pos") }
    fun setEchoMon(vm: MainViewModel, on: Boolean) = vm.setMix(ConsoleMix.P_ECHO_MON, if (on) 1f else 0f)

    fun modeText(st: UiState): String =
        if (!st.liveOn) tr("未开始变声") else listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡")).getOrElse(st.liveMode) { "" }

    /** 链路延迟（同悬浮 kX 调音台 latencyText：各项正值相加，含估算项加「约」）；没有数据时空串 */
    fun latText(l: FloatArray?): String {
        if (l == null || l.size < 5 || l.any { it.isNaN() } || l[0] < 0f) return ""
        val total = l[0] + maxOf(0f, l[1]) + maxOf(0f, l[2]) + maxOf(0f, l[3]) + maxOf(0f, l[4])
        val est = l[2] > 0f || l[4] > 0f
        return tr("延迟 {0}{1} ms", if (est) tr("约 ") else "", total.toInt())
    }

    /**
     * test18：调音台电平读不到（meter == null）时的状态文字，按 [com.taocrypt.micmask.inject.MicInjector.lastMixErr] 区分：
     * 连接中 / 读取失败（重试中）/ 真·旧版本（收到应答但 magic 不对）。
     */
    fun meterNullText(): String = when (com.taocrypt.micmask.inject.MicInjector.lastMixErr) {
        com.taocrypt.micmask.inject.MicInjector.MIX_OLD -> tr("注入服务版本过旧，调音台不可用")
        com.taocrypt.micmask.inject.MicInjector.MIX_FAIL -> tr("调音台读取失败，正在重试")
        else -> tr("注入服务连接中…")
    }

    /** 信息行：模式 · 链路延迟 · 伴奏延后 · 闪避中 */
    fun infoLine(st: UiState, lat: FloatArray?, mt: MixMeter?): String {
        val segs = mutableListOf(modeText(st))
        if (st.liveOn) {
            latText(lat).takeIf { it.isNotEmpty() }?.let { segs += it }
            if (st.accSrc != 0 && mt != null) segs += tr("伴奏 +{0} ms", mt.delayMs)
        }
        return segs.joinToString(" · ")
    }
}
