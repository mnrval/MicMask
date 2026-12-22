package com.taocrypt.micmask.ui2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.yukonga.miuix.kmp.preference.SwitchPreference
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.MeanVc2Speaker
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 变声页「更多 → 提取声纹」（feat/meanvc2 P2）：录 5–10 秒或选音频 → 16 kHz 单声道、裁首尾静音 → 说话人编码器出 256 维声纹 →
 * 命名保存为声纹音色（<音色>_mv2.emb），在音色列表里选它即走 MeanVC2 实时变声。
 * 首次使用弹窗：编码器大小（取自仓库 hashes.json）、CC BY-SA 3.0 署名、必须勾选「已取得声音本人同意」。
 * 实时变声进行中不能提取（编码器约 400 MB 内存、抢 CPU）。
 */
@Composable
internal fun Mv2ExtractPage(vm: MainViewModel, st: UiState) {
    val stage by vm.mvxStage.collectAsStateWithLifecycle()
    val recMs by vm.mvxRecMs.collectAsStateWithLifecycle()
    val recDb by vm.mvxRecDb.collectAsStateWithLifecycle()
    val result by vm.mvxResult.collectAsStateWithLifecycle()
    val msg by vm.mvxMsg.collectAsStateWithLifecycle()
    val busy = stage != null
    val recording = recMs >= 0
    // 下载完 / 删除后刷新
    val encReady = remember(stage, msg) { vm.mvxEncoderReady() }
    var ask by remember { mutableStateOf(!vm.mvxConsented() || !vm.mvxEncoderReady()) }
    var delAsk by remember { mutableStateOf(false) }
    var mdlDelAsk by remember { mutableStateOf(false) }
    var mdlTick by remember { mutableStateOf(0) }
    val live = st.liveOn
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.mvxRecord() else vm.toast(tr("没有麦克风权限，无法录音"))
    }
    var audioNoPick by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.mvxPickFile(uri) else audioNoPick = true }
    if (audioNoPick) NoPickDialog(tr("没有想提取音色的音频？"), com.taocrypt.micmask.repo.ResourcePage.MV2_VOICE) { audioNoPick = false }
    // round5：MeanVC2 模型 / 说话人编码器手动导入（文件或 zip，可多选；按内置 size + sha256 校验）
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.mv2ImportFiles(uris) }
    /** 编码器手动导入：先走同一个许可 / 本人同意弹窗 */
    var importAsk by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(top = 12.dp, bottom = 24.dp)) {
        com.taocrypt.micmask.ui2.chrome.ChromeTopSpacer()
        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("提取音色（MeanVC2，实验）"), fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(tr("录 5–10 秒想要的声音，或选一段音频（wav / m4a / mp3 等）。自动转成 16 kHz 单声道、裁掉首尾静音，有效语音至少 3 秒。提取出的声纹存成一个音色，在变声页选它即可用 MeanVC2 实时变声，不需要训练。"),
                    fontSize = 12.sp, color = Dim)
                Text(tr("只提取你本人或已取得本人同意的声音，不得用于冒充、诈骗或侵犯他人权益。"), fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                if (live) Text(tr("正在实时变声，请先停止变声再提取音色"), fontSize = 13.sp, color = MiuixTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(10.dp))
                if (recording) {
                    Text(tr("已录 {0} 秒 · 电平 {1} dB", "%.1f".format(recMs / 1000f), "%.0f".format(recDb)), fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = (recMs / (MeanVc2Speaker.REC_MAX_S * 1000f)).coerceIn(0f, 1f))
                    Spacer(Modifier.height(8.dp))
                    val canStop = recMs >= MeanVc2Speaker.REC_MIN_S * 1000
                    TextButton(if (canStop) tr("停止录音") else tr("至少录 {0} 秒", MeanVc2Speaker.REC_MIN_S), onClick = { vm.mvxStopRecord() }, enabled = canStop,
                        modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(tr("选择音频"), onClick = { if (!encReady || !vm.mvxConsented()) ask = true else picker.launch(arrayOf("audio/*")) },
                            enabled = !busy && !live, modifier = Modifier.weight(1f))
                        TextButton(tr("录音"), onClick = {
                            when {
                                !encReady || !vm.mvxConsented() -> ask = true
                                vm.hasMicPermission() -> vm.mvxRecord()
                                else -> perm.launch(android.Manifest.permission.RECORD_AUDIO)
                            }
                        }, enabled = !busy && !live, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                    }
                    // P3：悬浮窗快捷录音（可切到别的 App 录它正在播放的声音），录完自动回来提取
                    QuickRecButton(vm, com.taocrypt.micmask.QuickRec.TARGET_MV2, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !busy && !live,
                        precheck = { if (!encReady || !vm.mvxConsented()) { ask = true; false } else true })
                }
                if (busy && !recording) {
                    Spacer(Modifier.height(10.dp))
                    Text(stage ?: "", fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator()
                    Text(tr("取消"), Modifier.padding(top = 6.dp).clip(RoundedCornerShape(6.dp)).clickable { vm.mvxCancelJob() }.padding(vertical = 4.dp),
                        fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                }
                msg?.let { Text(it, fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
        result?.let { r ->
            var name by remember(r) { mutableStateOf(tr("声纹 {0}", java.text.SimpleDateFormat("MMdd HHmm", java.util.Locale.ROOT).format(java.util.Date()))) }
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(tr("已提取音色"), fontWeight = FontWeight.Medium)
                    Text(tr("来源：{0} · 有效语音 {1} 秒 · 送入编码器 {2} 秒", r.src, "%.1f".format(r.voicedMs / 1000f), "%.1f".format(r.usedMs / 1000f)),
                        fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(8.dp))
                    TextField(value = name, onValueChange = { name = it.take(40) }, label = tr("音色名称"), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    // P3 试听：内置男声约 6 秒用这个声纹转换后播放（模型不在先下载）；实时变声中禁用
                    val prev by vm.mvxPreview.collectAsStateWithLifecycle()
                    TextButton(when (prev) { 1 -> tr("正在生成试听…"); 2 -> tr("停止试听"); else -> tr("试听") }, onClick = { vm.mvxPreviewToggle() },
                        enabled = prev != 1 && !live && !busy, modifier = Modifier.fillMaxWidth())
                    // 高频补全对听：试听生成了高频补全版（48 kHz）时可切换播放开 / 关两版，播放中切换从头播另一版
                    val hasBwe by vm.mvxPrevHasBwe.collectAsStateWithLifecycle()
                    val abOn by vm.mvxPrevBwe.collectAsStateWithLifecycle()
                    if (hasBwe) SwitchPreference(checked = abOn, onCheckedChange = { vm.mvxPreviewAb(it) }, title = tr("试听高频补全版"),
                        summary = if (abOn) tr("正在用高频补全版（48 kHz），关掉可对比原版") else tr("正在用原版（16 kHz），打开可对比高频补全版"))
                    if (live) Text(tr("正在实时变声，停止变声后才能试听"), fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                    else if (prev == 0) Text(tr("用内置的一段男声（约 6 秒）按这个音色转换一遍；首次试听需下载 MeanVC2 模型"), fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(tr("重来"), onClick = { vm.mvxDiscard() }, modifier = Modifier.weight(1f))
                        TextButton(tr("保存为音色"), onClick = { vm.mvxSave(name) }, enabled = name.isNotBlank(),
                            modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("说话人编码器"), fontWeight = FontWeight.Medium)
                Text(if (encReady) tr("已下载（{0} MB），只在提取时加载，提取完立即释放", vm.mvxEncoderMb()) else tr("未下载：提取音色前需从已添加的模型仓库下载"),
                    fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                Text(tr("WavLM-Large + ECAPA-TDNN（Microsoft UniSpeech），CC BY-SA 3.0；ONNX 由 kiarina/MeanVC2-ONNX 导出并 int8 量化"),
                    fontSize = 11.sp, color = Dim, modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (!encReady && !busy) Text(tr("下载说话人编码器"), Modifier.clip(RoundedCornerShape(6.dp)).clickable { ask = true }.padding(vertical = 4.dp),
                        fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                    if (!encReady && !busy && !live) Text(tr("手动导入"), Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                        if (vm.mvxConsented()) importPicker.launch(arrayOf("*/*")) else importAsk = true }.padding(vertical = 4.dp),
                        fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                    if (encReady && !busy) Text(tr("删除说话人编码器"), Modifier.clip(RoundedCornerShape(6.dp)).clickable { delAsk = true }.padding(vertical = 4.dp),
                        fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                }
            }
        }
        // MeanVC2 实时套装（约 70 MB）：下载 / 删除（带二次确认）。原在「设置 → 实验：MeanVC2 测速」，测速删除后挪到这里
        val prevNow by vm.mvxPreview.collectAsStateWithLifecycle()
        val mdlReady = remember(stage, msg, prevNow, mdlTick) { vm.mv2ModelReady() }
        val mdlSize = remember(stage, msg, prevNow, mdlTick) { com.taocrypt.micmask.SizeFmt.of(vm.mv2ModelBytes()) }
        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("MeanVC2 模型"), fontWeight = FontWeight.Medium)
                Text(if (mdlReady) tr("已下载（{0}），MeanVC2 音色实时变声和试听都用它", mdlSize) else tr("未下载：用 MeanVC2 音色实时变声或试听前需要从已添加的模型仓库下载"),
                    fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (!mdlReady && !busy) Text(tr("下载 MeanVC2 模型"), Modifier.clip(RoundedCornerShape(6.dp)).clickable { vm.mv2ModelDownload() }.padding(vertical = 4.dp),
                        fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                    if (!mdlReady && !busy && !live) Text(tr("手动导入"), Modifier.clip(RoundedCornerShape(6.dp)).clickable { importPicker.launch(arrayOf("*/*")) }.padding(vertical = 4.dp),
                        fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                    if (mdlReady && !busy && prevNow != 1) Text(tr("删除 MeanVC2 模型"), Modifier.clip(RoundedCornerShape(6.dp)).clickable { mdlDelAsk = true }.padding(vertical = 4.dp),
                        fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                }
            }
        }
    }
    if (ask && !busy) Mv2EncoderDialog(vm, encReady, onDismiss = { ask = false })
    if (importAsk && !busy) Mv2EncoderDialog(vm, encReady, onDismiss = { importAsk = false }, onImport = { importPicker.launch(arrayOf("*/*")) })
    // P3：删除编码器二次确认（再提取要重新下载约 369 MB）
    if (delAsk) WindowDialog(show = true, title = tr("删除说话人编码器？"),
        summary = tr("删除后再提取音色需要重新下载约 {0} MB。已保存的音色不受影响。", vm.mvxEncoderMb().takeIf { it > 0 } ?: 369), onDismissRequest = { delAsk = false }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(tr("取消"), onClick = { delAsk = false }, modifier = Modifier.weight(1f))
            TextButton(tr("删除"), onClick = { delAsk = false; vm.mvxDeleteEncoder(); vm.mvxDiscard() }, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
    // MeanVC2 模型删除二次确认（删后 MeanVC2 音色实时变声 / 试听要重新下载）
    if (mdlDelAsk) WindowDialog(show = true, title = tr("删除 MeanVC2 模型？"),
        summary = tr("删除后，用 MeanVC2 音色实时变声或试听前需要在本页重新下载（约 {0}）。已保存的音色不受影响。", com.taocrypt.micmask.SizeFmt.of(vm.mv2ModelBytes())),
        onDismissRequest = { mdlDelAsk = false }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(tr("取消"), onClick = { mdlDelAsk = false }, modifier = Modifier.weight(1f))
            TextButton(tr("删除"), onClick = { mdlDelAsk = false; vm.mv2ModelDelete(); mdlTick++ }, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

/** 首次使用弹窗：编码器实际大小（hashes.json）、许可署名（按官方仓库 meanvc2/NOTICE 与 speaker/LICENSE）、本人同意勾选 */
@Composable
internal fun Mv2EncoderDialog(vm: MainViewModel, have: Boolean, onDismiss: () -> Unit, onImport: (() -> Unit)? = null) {
    var agree by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(have) {
        // round5：手动导入不需要仓库，大小用内置的官方文件大小
        if (onImport != null && !have) size = tr("{0} MB（{1} 字节）", "%.0f".format(com.taocrypt.micmask.Mv2Import.SPEAKER.size / 1048576.0), "%,d".format(java.util.Locale.ROOT, com.taocrypt.micmask.Mv2Import.SPEAKER.size))
        else if (have) size = tr("{0} MB（已下载）", vm.mvxEncoderMb())
        else {
            size = tr("正在获取大小…")
            vm.mvxSpeakerBytes { b, err ->
                size = if (b != null) tr("{0} MB（{1} 字节）", "%.0f".format(b / 1048576.0), "%,d".format(java.util.Locale.ROOT, b))
                    else tr("大小未知（{0}）", err ?: "?")
            }
        }
    }
    WindowDialog(show = true, title = tr("提取音色需要说话人编码器"), onDismissRequest = onDismiss) {
        Column {
            Text(if (onImport != null) tr("手动导入说话人编码器 speaker.int8.onnx：{0}。导入时按官方文件的大小和 sha256 校验，只存在本机，只在提取时加载、提取完立即释放，可随时在本页删除。", size ?: "")
                else tr("需要从已添加的模型仓库下载说话人编码器：{0}。下载后校验完整性，只存在本机，只在提取时加载、提取完立即释放，可随时在本页删除。", size ?: ""), fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            Text(tr("许可与署名：该编码器以 CC BY-SA 3.0（知识共享 署名—相同方式共享 3.0 未本地化版本）发布，与 MicMask 其余部分的许可不同。它是 Microsoft 在 microsoft/UniSpeech 发布的 WavLM-Large + ECAPA-TDNN 说话人验证模型（wavlm_large_finetune.pth；WavLM-Large © Microsoft Corporation，MIT；WavLM 模型代码来自 s3prl，Apache-2.0；ECAPA-TDNN 代码来自 ASLP-lab/MeanVC2），由 kiarina 在 MeanVC2-ONNX 中导出为 ONNX 并做 int8 量化（已修改），修改后的文件同样以 CC BY-SA 3.0 发布。原作者不为本应用背书。许可全文：https://creativecommons.org/licenses/by-sa/3.0/"),
                fontSize = 12.sp, color = Dim)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { agree = !agree }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state = ToggleableState(agree), onClick = { agree = !agree })
                Text(tr("我确认只提取我本人或已取得声音本人同意的声音"), fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(if (onImport != null) tr("同意并选择文件") else if (have) tr("同意") else tr("同意并下载"),
                    onClick = { if (onImport != null) { vm.mvxConsent(); onDismiss(); onImport() } else { vm.mvxAcceptAndDownload(); onDismiss() } }, enabled = agree,
                    modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}
