package com.taocrypt.micmask.ui2

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.taocrypt.micmask.FloatingPlayService
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.QuickRec
import com.taocrypt.micmask.QuickRecService
import com.taocrypt.micmask.tr
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 「悬浮窗录音」按钮（feat/meanvc2 P3，可复用）：选录音源（麦克风 / 其他 App 正在播放的声音）→ 补齐权限（麦克风、悬浮窗、录屏授权）→
 * 打开 [QuickRecService] 悬浮窗。录完由 MainViewModel 按 [target] 处理（提取音色 / 添加音效 / 导入本地音频）。
 * [precheck] 返回 false 时不打开（例如还没下载编码器，由调用方弹自己的提示）；[live] 实时变声中不能录麦克风（被注入占用）。
 */
@Composable
internal fun QuickRecButton(vm: MainViewModel, target: String, modifier: Modifier = Modifier, enabled: Boolean = true, live: Boolean = false,
                            precheck: () -> Boolean = { true }) {
    val ctx = LocalContext.current
    var choose by remember { mutableStateOf(false) }
    var pendingSrc by remember { mutableIntStateOf(0) }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) QuickRecService.start(ctx, target, 1, r.resultCode, r.data)
        else vm.toast(tr("没有同意录制授权，无法录其他 App 的声音"))
    }
    fun go(src: Int) {
        if (!FloatingPlayService.canDraw(ctx, "快捷录音")) {
            vm.toast(tr("请先授予「显示在其他应用上层」权限，再点一次悬浮窗录音"))
            runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        if (src == 1) runCatching { capture.launch(QuickRec.captureIntent(ctx)) }.onFailure { vm.toast(tr("打不开录制授权：{0}", it.message ?: "")) }
        else QuickRecService.start(ctx, target, 0)
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) go(pendingSrc) else vm.toast(tr("没有麦克风权限，无法录音"))
    }
    fun pick(src: Int) {
        choose = false
        // test15：打开「混入伴奏」且可用时，麦克风改经注入进程录（不和注入抢麦克风）
        if (src == 0 && live && !(QuickRec.mixPref(ctx) && QuickRec.mixBlock(0) == null)) { vm.toast(tr("正在实时变声，麦克风被占用；可以停止变声后再录，或改录其他 App 的声音")); return }
        pendingSrc = src
        // 录其他 App 的声音同样需要 RECORD_AUDIO
        if (vm.hasMicPermission()) go(src) else perm.launch(android.Manifest.permission.RECORD_AUDIO)
    }
    TextButton(tr("悬浮窗录音"), onClick = {
        if (QuickRecService.running) { vm.toast(tr("快捷录音悬浮窗已经开着")); return@TextButton }
        if (precheck()) { if (QuickRec.playbackSupported) choose = true else pick(0) }
    }, enabled = enabled, modifier = modifier)
    if (choose) WindowDialog(show = true, title = tr("悬浮窗快捷录音"),
        summary = tr("弹出一个可拖动的小窗，切到别的 App 也能录；录完点「完成」自动回到这里。录其他 App 的声音需要同意「屏幕录制」授权（只取声音，不录画面），部分 App 禁止被录制，会录到静音。"),
        onDismissRequest = { choose = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // test15：混入伴奏（默认关）：注入进程在变声且调音台伴奏来源为抓取 / 导入时可用，否则置灰并说明原因
            var mix by remember { mutableStateOf(QuickRec.mixPref(ctx)) }
            val why = QuickRec.mixBlock(0)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("混入伴奏"), fontSize = 15.sp, color = if (why == null) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSecondaryVariant)
                    Text(why ?: tr("按调音台伴奏音量把伴奏混进录音"), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
                Switch(checked = mix && why == null, onCheckedChange = { mix = it; QuickRec.setMixPref(ctx, it) }, enabled = why == null)
            }
            TextButton(tr("录麦克风"), onClick = { pick(0) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
            TextButton(tr("录其他 App 正在播放的声音"), onClick = { pick(1) }, modifier = Modifier.fillMaxWidth())
            TextButton(tr("取消"), onClick = { choose = false }, modifier = Modifier.fillMaxWidth())
        }
    }
}
