package com.taocrypt.micmask.ui2

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.L
import com.taocrypt.micmask.LatFinding
import com.taocrypt.micmask.LatItem
import com.taocrypt.micmask.LatLevel
import com.taocrypt.micmask.LatOutput
import com.taocrypt.micmask.LatReason
import com.taocrypt.micmask.LatTip
import com.taocrypt.micmask.LatVerdict
import com.taocrypt.micmask.LatencyReport
import com.taocrypt.micmask.LatencySnapshot
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/** 「延迟太高？」弹窗的开关：状态行按钮、反馈分流都从这里打开（V2App 根部渲染） */
internal object LatencyHelpUi {
    val show = mutableStateOf(false)
    /** 关闭时回调一次（反馈分流用：自检完回到导出） */
    var onClosed: (() -> Unit)? = null
    fun open(after: (() -> Unit)? = null) { onClosed = after; show.value = true }
}

/**
 * 「试试 MeanVC2」（用户 12-19 22:12）：当前选的是 RVC 音色、且本页「本机检测 › 运行」显示的延迟（[LatencySnapshot.latencyMs]，
 * 即注入服务的 perfEst，只在实时变声中有值）≥ [MV2_HINT_MS] 时，在「还是觉得高」上方显示；点后跳「提取音色」页并弹 [Mv2CompareDialog]。
 */
internal const val MV2_HINT_MS = 2500L
internal fun mv2HintShown(isRvc: Boolean, latencyMs: Long?): Boolean = isRvc && latencyMs != null && latencyMs >= MV2_HINT_MS

/** MeanVC2 与 RVC 对比弹窗的开关（V2App 根部渲染，跳到「提取音色」页后弹出） */
internal object Mv2CompareUi { val show = mutableStateOf(false) }

/** MeanVC2 与 RVC 的对比说明：优点 / 缺点，「知道了」关闭 */
@Composable
internal fun Mv2CompareDialog() {
    var show by Mv2CompareUi.show
    if (!show) return
    val sum = MiuixTheme.colorScheme.onSurfaceVariantSummary
    WindowDialog(show = true, title = tr("MeanVC2 与 RVC 对比"), onDismissRequest = { show = false }) {
        Text(tr("MeanVC2 是另一种变声引擎：在本页提取一段声音的声纹，存成音色后，在变声页选它即可使用。"), fontSize = 14.sp)
        Text(tr("优点"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
        listOf(tr("延迟低"), tr("性能占用低，对机型要求低"), tr("不需要单独的音色模型，提取音色即可"))
            .forEach { Text("· $it", fontSize = 13.sp, color = sum) }
        Text(tr("缺点"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        listOf(tr("还原度不如 RVC"), tr("不能唱歌"))
            .forEach { Text("· $it", fontSize = 13.sp, color = sum) }
        TextButton(tr("知道了"), onClick = { show = false }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            colors = ButtonDefaults.textButtonColorsPrimary())
    }
}

private fun tierLabel(t: Int) = when (t) { 3 -> tr("高级 0.25s"); 1 -> tr("标准 0.3s"); 2 -> tr("省电 0.5s"); else -> tr("自动") }

@Composable
private fun levelText(l: LatLevel): Pair<String, Color> = when (l) {
    LatLevel.OK -> tr("正常") to Color(0xFF2E9E5B)
    LatLevel.WARN -> tr("注意") to Color(0xFFD08A00)
    LatLevel.BAD -> tr("影响大") to Color(0xFFE5484D)
    LatLevel.NA -> tr("读不到") to MiuixTheme.colorScheme.onSurfaceVariantSummary
}

private fun itemName(i: LatItem) = when (i) {
    LatItem.CHIP -> tr("芯片"); LatItem.THERMAL -> tr("温度"); LatItem.POWER -> tr("电量与省电"); LatItem.MEMORY -> tr("内存")
    LatItem.CPU -> tr("CPU"); LatItem.RUNTIME -> tr("运行状态"); LatItem.OUTPUT -> tr("输出设备"); LatItem.BACKGROUND -> tr("前后台对比")
}

private fun thermalName(t: Int) = when (t) { 0 -> tr("无"); 1 -> tr("轻微"); 2 -> tr("中等"); 3 -> tr("严重"); 4 -> tr("紧急"); else -> tr("极限") }

/** 每项一句结论 */
private fun conclusion(f: LatFinding, s: LatencySnapshot): String {
    val chip = listOfNotNull(s.socModel, s.hardware.takeIf { s.socModel == null }, s.board.takeIf { s.socModel == null })
        .filter { it.isNotBlank() }.distinct().joinToString(" / ").ifEmpty { "?" }
    return when (f.item) {
        LatItem.CHIP -> when (f.reasons.first()) {
            LatReason.CHIP_HIGH -> tr("{0}：骁龙 8 Gen 3 及以上", chip)
            LatReason.CHIP_MTK_HIGH -> tr("{0}：天玑 9400 及以上（建议开 NPU）", chip)
            LatReason.CHIP_LOWER -> tr("{0}：低于骁龙 8 Gen 3 档次", chip)
            LatReason.CHIP_OTHER -> tr("{0}：低于天玑 9400 档次或其他处理器，延迟可能更高", chip)
            LatReason.CHIP_UNKNOWN_OK -> tr("{0}：型号未识别，按实时率看算力够用", chip)
            LatReason.CHIP_UNKNOWN_SLOW -> tr("{0}：型号未识别，实时率偏高", chip)
            else -> tr("{0}：型号未识别，变声时再按实时率判断", chip)
        }
        LatItem.THERMAL -> {
            val parts = listOfNotNull(
                s.thermalStatus.takeIf { it >= 0 }?.let { tr("温控 {0}", thermalName(it)) },
                s.thermalHeadroom?.let { tr("温控余量 {0}", "%.2f".format(it)) },
                s.cpuTempC?.let { tr("CPU {0}°C", "%.0f".format(it)) },
                s.batteryTempC?.let { tr("电池 {0}°C", "%.0f".format(it)) },
                s.freqCapRatio?.let { tr("大核频率上限 {0}%", (it * 100).toInt()) })
            if (parts.isEmpty()) tr("读不到温度") else parts.joinToString(" · ") + if (f.reasons.first() == LatReason.THERMAL_HOT) tr("，可能在降频") else ""
        }
        LatItem.POWER -> {
            val b = s.batteryPct?.let { tr("电量 {0}%", it) + if (s.charging == true) tr(" · 充电中") else "" }
            val r = f.reasons.map { when (it) {
                LatReason.POWER_SAVE -> tr("省电模式开着"); LatReason.BATTERY_LOW -> tr("电量低")
                LatReason.BATTERY_OPT_ON -> tr("受电池优化限制"); else -> tr("正常") } }
            listOfNotNull(b, r.joinToString("，")).joinToString(" · ")
        }
        LatItem.MEMORY -> if (s.availMemMb == null || s.totalMemMb == null) tr("读不到内存") else
            tr("可用 {0} / {1} MB", s.availMemMb, s.totalMemMb) + (s.procPssMb?.let { tr(" · 本 App {0} MB", it) } ?: "") +
                if (f.reasons.first() == LatReason.MEM_LOW) tr("，后台占用多") else ""
        LatItem.CPU -> when (f.reasons.first()) {
            LatReason.CPU_PROC_ONLY -> if (s.procCpuPct == null) tr("读不到 CPU 占用") else tr("本 App {0}%；系统整体占用读不到", "%.0f".format(s.procCpuPct))
            LatReason.CPU_BUSY -> tr("系统 {0}%，有其他应用在抢 CPU", "%.0f".format(s.sysCpuPct ?: 0f))
            else -> tr("系统 {0}%", "%.0f".format(s.sysCpuPct ?: 0f))
        }
        LatItem.RUNTIME -> if (!s.live || s.rtf == null) tr("未在 AI 变声") else
            tr("{0} · 块长 {1} ms · 延迟约 {2} ms", tierLabel(s.tierSetting), s.blockMs, s.latencyMs ?: 0) + (if (s.backend.isNotEmpty()) " · ${s.backend}" else "")
        LatItem.OUTPUT -> when (f.reasons.first()) {
            LatReason.OUT_BT_SCO -> tr("蓝牙耳机（通话模式），额外延迟较大")
            LatReason.OUT_BT -> tr("蓝牙耳机，本身多约 100–300 ms")
            else -> when (s.output) { LatOutput.WIRED -> tr("有线耳机"); LatOutput.USB -> tr("USB 耳机"); LatOutput.SPEAKER -> tr("扬声器"); else -> tr("读不到") }
        }
        LatItem.BACKGROUND -> when (f.reasons.first()) {
            LatReason.BG_NO_DATA -> tr("还没有切到其他应用后的数据")
            else -> tr("在 MicMask 内：{0} ms / 切到其他应用后：{1} ms", s.fg?.latencyMs ?: 0, s.bg?.latencyMs ?: 0) +
                if (f.reasons.first() == LatReason.BG_WORSE) tr("，切走后明显变慢") else ""
        }
    }
}

private fun verdictText(r: LatencyReport, s: LatencySnapshot): String {
    val rtf = s.rtf?.let { "%.2f".format(it) } ?: ""
    return when (r.verdict) {
        LatVerdict.NO_DATA -> tr("开始 AI 变声后再检测，可看到实时率和延迟。")
        LatVerdict.BUFFER_BOUND -> tr("实时率 {0}：算力够用，延迟主要来自块长和缓冲。", rtf)
        LatVerdict.MARGINAL -> tr("实时率 {0}：算力余量不多。", rtf)
        LatVerdict.COMPUTE_BOUND -> if (s.recentDrops > 0) tr("实时率 {0}，最近丢块 {1}：本机已到极限，调快档位没用。", rtf, s.recentDrops)
            else tr("实时率 {0}：本机已到极限，调快档位没用。", rtf)
    }
}

private fun tipText(t: LatTip, s: LatencySnapshot) = when (t) {
    LatTip.APP_THROTTLED -> s.slowApp?.let {
        tr("{0} 在前台录音时变声跟不上（最近一次丢块 {1}%，大核约 {2} MHz，只有峰值的 {3}%），像是系统给这个应用限了频。建议：调度方式改「自动」、积压处理选「3 块」，并在系统设置里打开性能模式；说完多按 1–2 秒再松手",
            com.taocrypt.micmask.inject.MicInjector.appLabel(it.pkg), it.dropPct, it.bigMhz, it.freqPct)
    } ?: tr("某个应用在前台录音时被系统限频，变声跟不上")
    LatTip.THROTTLED -> tr("手机发热降频：建议先降温、关掉后台不用的应用，再看延迟")
    LatTip.NPU_VOCODER -> tr("声码器设成了「NPU」，但本机这次没能用上 NPU，合成改在 CPU 上做，延迟因此偏高。建议把「声码器」改成「自动」，停止变声后再做一次「性能测试」")
    LatTip.FASTER_TIER -> tr("换更快档位：算力有余，块长越短延迟越低")
    LatTip.CHIP_UPGRADE -> tr("延迟偏高主要受芯片性能限制，最有效的办法是换性能更强的手机（实测骁龙 8 Gen 3 及以上、天玑 9400 及以上开 NPU 可在 1000 ms 以内）")
    LatTip.USE_LINK -> tr("用传音：把变声交给电脑或另一台手机")
    LatTip.POWER_SAVE_OFF -> tr("关闭省电模式")
    LatTip.COOL_DOWN -> tr("降温：摘手机壳、别边充边玩、远离热源")
    LatTip.CHARGE -> tr("插上充电器")
    LatTip.CLEAR_BG -> tr("清理后台不用的应用")
    LatTip.BG_LOCK_RECENTS -> tr("在最近任务里锁定 MicMask")
    LatTip.BATTERY_OPT -> tr("关闭 MicMask 的电池优化")
    LatTip.BG_FLOAT -> tr("开着悬浮窗，系统不易压低 MicMask")
    LatTip.BG_GAME_QUALITY -> tr("游戏降低画质和帧率")
    LatTip.LIGHT_VOICE -> tr("换轻量音色，或关掉检索和降噪")
    LatTip.WIRED -> tr("换有线耳机")
}

/** 「延迟太高？」弹窗：通俗说明 → 常见因素 → 本机检测 → 建议；底部「还是觉得高」 */
@Composable
internal fun LatencyHelpDialog(vm: MainViewModel, st: UiState, openLink: () -> Unit, openMv2: () -> Unit = {}) {
    var show by LatencyHelpUi.show
    if (!show) return
    val ctx = LocalContext.current
    val sum = MiuixTheme.colorScheme.onSurfaceVariantSummary
    var gen by remember { mutableIntStateOf(0) }
    var res by remember { mutableStateOf<Pair<LatencySnapshot, LatencyReport>?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var isRvc by remember { mutableStateOf(false) }
    LaunchedEffect(gen) {
        res = null
        isRvc = withContext(Dispatchers.IO) { runCatching { vm.liveVoiceIsRvc() }.getOrDefault(false) }
        res = withContext(Dispatchers.IO) { runCatching { vm.latencyCheck() }.onFailure { L.w("延迟自检失败：${it.message}") }.getOrNull() }
    }
    fun close() { show = false; confirm = false; LatencyHelpUi.onClosed?.also { LatencyHelpUi.onClosed = null }?.invoke() }
    WindowDialog(show = true, title = if (confirm) tr("还是觉得高") else tr("延迟太高？"), onDismissRequest = { close() }) {
        if (confirm) {
            Text(tr("延迟只影响说话衔接，不影响对方听到的音质；开黑、语音聊天等大部分场景不必在意。"), fontSize = 14.sp)
            Text(tr("确认后状态行改为显示「流畅 / 偏慢」，长按可看数字；在 AI 高级设置「显示延迟数值」里可恢复。"), fontSize = 13.sp, color = sum, modifier = Modifier.padding(top = 8.dp))
            TextButton(tr("改为显示流畅 / 偏慢"), onClick = { vm.setShowLatNum(false); close() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                colors = ButtonDefaults.textButtonColorsPrimary())
            TextButton(tr("返回"), onClick = { confirm = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            return@WindowDialog
        }
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("AI 变声完全在手机本地运行，不上传云端，所以很吃性能，建议用旗舰机。打大型游戏等高消耗场景，建议用「传音」把变声交给电脑或另一台手机，本机只收发声音。"), fontSize = 14.sp)
            TextButton(tr("打开传音"), onClick = { close(); openLink() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))

            Text(tr("常见因素"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            listOf(
                tr("芯片：影响最大，决定能跑多快"),
                tr("系统调度：系统分给 MicMask 的 CPU 时间"),
                tr("电量与省电：省电模式、低电量会限速"),
                tr("温度：发热后降频"),
                tr("后台占用：其他应用占内存和 CPU"),
                tr("切到其他应用：系统会降低 MicMask 的优先级，游戏还会抢 CPU / GPU，延迟通常更高"),
                tr("蓝牙耳机：蓝牙本身多约 100–300 ms"),
            ).forEach { Text("· $it", fontSize = 13.sp, color = sum) }

            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("本机检测"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                if (res != null) Text(tr("重新检测"), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.clickable { gen++ }.padding(4.dp))
            }
            val r = res
            if (r == null) Text(tr("检测中…"), fontSize = 13.sp, color = sum)
            else {
                val (s, rep) = r
                Text(verdictText(rep, s), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                rep.findings.forEach { f ->
                    val (lt, lc) = levelText(f.level)
                    Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                        Text(itemName(f.item), fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(lt, fontSize = 13.sp, color = lc)
                    }
                    Text(conclusion(f, s), fontSize = 12.sp, color = sum)
                }
                if (rep.tips.isNotEmpty()) {
                    Text(tr("建议"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                    rep.tips.forEachIndexed { i, t ->
                        Text("${i + 1}. ${tipText(t, s)}", fontSize = 13.sp)
                        when (t) {
                            LatTip.FASTER_TIER -> if (rep.fasterTier >= 0) TextButton(tr("改用 {0}", tierLabel(rep.fasterTier)), onClick = {
                                L.i("延迟自检：一键换档 → ${rep.fasterTier}")
                                vm.setAiTune(tier = rep.fasterTier); vm.commitAiTune(); close()
                            }, modifier = Modifier.fillMaxWidth())
                            LatTip.USE_LINK -> TextButton(tr("打开传音"), onClick = { close(); openLink() }, modifier = Modifier.fillMaxWidth())
                            LatTip.NPU_VOCODER -> if (vm.aiVocoder() == 3) TextButton(tr("声码器改为「自动」"), onClick = {
                                L.i("延迟自检：NPU 声码器没用上，一键把声码器改为自动")
                                vm.setAiVocoder(0); gen++
                            }, modifier = Modifier.fillMaxWidth())
                            LatTip.APP_THROTTLED -> if (vm.aiSchedMode() != com.taocrypt.micmask.RvcSched.AUTO || vm.aiBacklog() != com.taocrypt.micmask.RvcBacklog.CAP_3)
                                TextButton(tr("调度改自动、积压 3 块"), onClick = {
                                    L.i("延迟自检：限频应用一键 → 调度自动、积压 3 块")
                                    vm.setAiSchedMode(com.taocrypt.micmask.RvcSched.AUTO); vm.setAiBacklog(com.taocrypt.micmask.RvcBacklog.CAP_3); gen++
                                }, modifier = Modifier.fillMaxWidth())
                            LatTip.POWER_SAVE_OFF -> TextButton(tr("省电设置"), onClick = {
                                runCatching { ctx.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            }, modifier = Modifier.fillMaxWidth())
                            LatTip.BATTERY_OPT -> if (s.ignoringBatteryOpt == false) TextButton(tr("电池优化设置"), onClick = { vm.addBatteryWhitelist { gen++ } }, modifier = Modifier.fillMaxWidth())
                            else -> {}
                        }
                    }
                }
            }
        }
        val latMs = res?.first?.latencyMs
        if (mv2HintShown(isRvc, latMs)) TextButton(tr("试试 MeanVC2"), onClick = {
            L.i("延迟自检：RVC 延迟约 ${latMs}ms ≥ ${MV2_HINT_MS}ms，点「试试 MeanVC2」→ 提取音色页 + 对比说明")
            close(); openMv2(); Mv2CompareUi.show.value = true
        }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        if (st.showLatNum) TextButton(tr("还是觉得高"), onClick = { confirm = true }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        TextButton(tr("关闭"), onClick = { close() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), colors = ButtonDefaults.textButtonColorsPrimary())
    }
}
