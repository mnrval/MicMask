package com.taocrypt.micmask.ui2

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.ModelStore
import com.taocrypt.micmask.repo.DownloadNetHint
import com.taocrypt.micmask.repo.ResourcePage
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * round8：下载提示里的「去哪儿手动下载」改为官网资源下载页（ResourcePage，每类资源一张卡片，带锚点自动滚动高亮），不再让用户去腾讯频道搜 tag。
 * 入口 → 锚点见 [ResourcePage.anchors]（DownloadNetHint.TOPIC_* 先经 refine 细化）；[baseReady] = 本机已有 RVC 基础模型（HuBERT + RMVPE）。
 */
internal fun resourceName(anchor: String): String = when (anchor) {
    ResourcePage.RVC_BASE -> tr("RVC 基础模型")
    ResourcePage.RVC_VOICE -> tr("RVC 音色模型")
    ResourcePage.MV2_BASE -> tr("MeanVC2 基础模型")
    ResourcePage.MV2_VOICE -> tr("MeanVC2 音色模型")
    ResourcePage.TTS_BASE -> tr("GPT-SoVITS 基础模型")
    ResourcePage.TTS_VOICE -> tr("GPT-SoVITS 音色模型")
    ResourcePage.SOUNDPACK -> tr("音效包")
    ResourcePage.SHIZUKU -> tr("Shizuku 最新版")
    ResourcePage.VSC -> tr("虚拟声卡")
    else -> anchor
}

internal fun resourceTip(topic: Int, baseReady: Boolean): String {
    val a = ResourcePage.anchors(topic, baseReady)
    return when {
        topic == DownloadNetHint.TOPIC_FCPE -> tr("去官网资源下载页下载「RVC 基础模型」（内含 FCPE 音高模型 fcpe_q8.onnx），下好后回 App 用「导入模型」导入。")
        a == listOf(ResourcePage.RVC_BASE, ResourcePage.RVC_VOICE) -> tr("这台手机还没有 RVC 基础模型：去官网资源下载页先下载「RVC 基础模型」，再下载需要的「RVC 音色模型」，下好后回 App 用「导入模型」导入。")
        a == listOf(ResourcePage.TTS_BASE, ResourcePage.TTS_VOICE) -> tr("去官网资源下载页下载「GPT-SoVITS 基础模型」（文字转语音必需）和需要的「GPT-SoVITS 音色模型」，下好后回 App 在文字转语音页用「从手机导入」导入。")
        a == listOf(ResourcePage.RVC_BASE) -> tr("去官网资源下载页下载「RVC 基础模型」（hubert_dyn8.onnx、rmvpe_q8.onnx、fcpe_q8.onnx，AI 变声与文件变声共用），下好后回 App 用「导入模型」导入。")
        a == listOf(ResourcePage.RVC_VOICE) -> tr("去官网资源下载页下载「RVC 音色模型」，下好后回 App 用「导入模型」导入。")
        a == listOf(ResourcePage.MV2_BASE) -> tr("去官网资源下载页下载「MeanVC2 基础模型」（实时套装 + 说话人编码器），下好后回 App 导入。")
        a == listOf(ResourcePage.TTS_BASE) -> tr("去官网资源下载页下载「GPT-SoVITS 基础模型」，下好后回 App 在文字转语音页用「从手机导入」导入。")
        a == listOf(ResourcePage.TTS_VOICE) -> tr("去官网资源下载页下载「GPT-SoVITS 音色模型」，下好后回 App 在文字转语音页用「从手机导入」导入。")
        a == listOf(ResourcePage.SOUNDPACK) -> tr("去官网资源下载页下载「音效包」，下好后回 App 用「导入音效包」导入。")
        else -> tr("去官网资源下载页按需要下载：RVC 基础模型 / 音色模型（AI 变声、文件变声）、MeanVC2 基础模型 / 音色模型、GPT-SoVITS 基础模型 / 音色模型（文字转语音）、音效包，下好后回 App 导入。")
    }
}

/** 本机是否已有 RVC 基础模型（HuBERT + RMVPE），决定 AI 变声 / 文件变声入口给一个还是两个资源页按钮 */
internal fun rvcBaseReady(ctx: android.content.Context): Boolean =
    runCatching { ModelStore.locate(ctx, ModelStore.HUBERT) != null && ModelStore.locate(ctx, ModelStore.RMVPE) != null }.getOrDefault(false)

/** 「打开资源下载页」按钮：一个锚点一个按钮（两个时按钮写上资源名），区分不了入口时打开页面顶部 */
@Composable
internal fun ResourcePageButtons(anchors: List<String>, top: androidx.compose.ui.unit.Dp = 8.dp, onOpen: () -> Unit = {}) {
    val ctx = LocalContext.current
    if (anchors.size <= 1) {
        val a = anchors.firstOrNull()
        TextButton(tr("打开资源下载页"), onClick = {
            runCatching { com.taocrypt.micmask.L.i("下载提示：打开资源下载页 ${a ?: "(顶部)"}") }
            openUrl(ctx, ResourcePage.url(a)); onOpen()
        }, modifier = Modifier.fillMaxWidth().padding(top = top))
    } else anchors.forEachIndexed { i, a ->
        TextButton(tr("打开资源下载页：{0}", resourceName(a)), onClick = {
            runCatching { com.taocrypt.micmask.L.i("下载提示：打开资源下载页 $a") }
            openUrl(ctx, ResourcePage.url(a)); onOpen()
        }, modifier = Modifier.fillMaxWidth().padding(top = if (i == 0) top else 8.dp))
    }
}

/**
 * nopick（用户 12-16 13:34）：点「导入模型 / 导入音效包 / 选择音频」进了系统文件选择器却什么都没选就返回时，
 * 问一句是不是手上没有，并给一个跳官网资源页对应锚点的按钮（导入模型 → RVC 音色模型；音效包 → 音效包；提取音色选音频 → MeanVC2 音色模型）。
 */
@Composable
internal fun NoPickDialog(title: String, anchor: String, onDismiss: () -> Unit) {
    WindowDialog(show = true, title = title, onDismissRequest = onDismiss) {
        // 用户 12-16 23:06：加「去腾讯频道」按钮，说明可以去频道的「素材分享」板块找
        Text(tr("可以去官网资源下载页下载「{0}」，也可以去腾讯频道的「素材分享」板块找，下好后回来再选。", resourceName(anchor)), fontSize = 14.sp)
        ResourcePageButtons(listOf(anchor), top = 12.dp, onOpen = onDismiss)
        val ctx = LocalContext.current
        TextButton(tr("去腾讯频道"), onClick = {
            runCatching { com.taocrypt.micmask.L.i("未选文件弹窗：去腾讯频道（$anchor）") }
            onDismiss(); openQqChannel(ctx)
        }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        // 用户 12-16 23:35：取消按钮着主色（与「知道了」一致）
        TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = ButtonDefaults.textButtonColorsPrimary())
    }
}

/** dl-net-hint：下载慢 / 中断的网络说明（同一次下载只弹一次；反馈分流选「下载慢 / 中断」也打开它）。App 内不写备用仓库 / 网盘地址（round8：手动下载指向官网资源页） */
@Composable
internal fun DownloadNetHintDialog(openRepo: () -> Unit, manualImport: ((Int) -> Unit)? = null) {
    var show by DownloadNetHint.show
    if (!show) return
    val ctx = LocalContext.current
    val kind = DownloadNetHint.importKind.value
    val topic = DownloadNetHint.topic.value
    val baseReady = androidx.compose.runtime.remember(topic) { rvcBaseReady(ctx) }
    val anchors = ResourcePage.anchors(topic, baseReady)
    // round5：MeanVC2 实时套装 / 说话人编码器下载失败时用 MeanVC2 版（第 3 条不同）；round6：去掉「下载慢或中断？」里的「手动导入」按钮
    val mv2 = kind != 0 && manualImport != null
    val sfx = topic == DownloadNetHint.TOPIC_SFX
    // round5：没有启用模型仓库 / round6：启用的仓库里没有官方仓库 → 不下载，提示去设置或官网资源下载页（round8；round9 起 MeanVC2 / 编码器也不再给「手动导入」，用户 12-15 16:46 定）
    val noRepo = DownloadNetHint.noRepo.value
    val noOff = DownloadNetHint.noOfficial.value
    if (noRepo || noOff) {
        WindowDialog(show = true, title = if (noRepo) tr("还没有启用模型仓库") else tr("没有启用官方模型仓库"), onDismissRequest = { show = false }) {
            if (noRepo) Text(tr("在线下载要先在「设置 › 模型仓库」添加并启用官方仓库，地址可在 QQ 群或腾讯频道获取。"), fontSize = 14.sp)
            else Text(tr("已启用的模型仓库都不是官方仓库。第三方仓库由第三方维护，MicMask 无法审核其内容，里面可能没有基础模型等文件，下载可能失败或用不了。建议在「设置 › 模型仓库」添加并启用官方仓库，地址可在 QQ 群或腾讯频道获取。"), fontSize = 14.sp)
            Text(tr("也可以：") + resourceTip(topic, baseReady), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            // round9（用户 12-15 16:46）：说明「仍然下载」后不再提醒（noOfficialAck 只在本次运行内有效，与 round6 规则一致）
            if (noOff) Text(tr("点「仍然下载」后，在你关闭并重新打开 App 之前不会再提醒。"), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            TextButton(tr("打开模型仓库设置"), onClick = { show = false; openRepo() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            ResourcePageButtons(anchors)
            if (noOff) TextButton(tr("仍然下载"), onClick = { show = false; val p = DownloadNetHint.proceed; DownloadNetHint.proceed = null; p?.invoke() },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            TextButton(tr("知道了"), onClick = { show = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
        return
    }
    // round6（第 9 项）：文件变声 / TTS 模型下载失败（非网络）→ 说明 + 去官网资源下载页手动下载（round8）
    val fail = DownloadNetHint.failMsg.value
    if (fail.isNotEmpty()) {
        WindowDialog(show = true, title = tr("模型下载失败"), onDismissRequest = { show = false }) {
            Text(fail, fontSize = 14.sp)
            Text(tr("可以检查「设置 › 模型仓库」里是否启用了官方仓库；也可以：") + resourceTip(topic, baseReady), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            TextButton(tr("打开模型仓库设置"), onClick = { show = false; openRepo() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            ResourcePageButtons(anchors)
            TextButton(tr("知道了"), onClick = { show = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
        return
    }
    WindowDialog(show = true, title = tr("下载慢或中断？"), onDismissRequest = { show = false }) {
        Text(tr("这通常是网络问题，与 App 无关。可以试试："), fontSize = 14.sp)
        listOf(
            if (sfx) tr("1. 换用备用仓库：在模型仓库设置里添加或切换，地址可在 QQ 群或腾讯频道获取（音效包素材也来自模型仓库）")
            else tr("1. 换用备用仓库：在模型仓库设置里添加或切换，地址可在 QQ 群或腾讯频道获取"),
            tr("2. 换个网络，比如改用移动数据（很多用户反馈会变快）"),
            "3. " + resourceTip(topic, baseReady),
        ).forEach { Text(it, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        TextButton(tr("打开模型仓库设置"), onClick = { show = false; openRepo() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        ResourcePageButtons(anchors)
        TextButton(tr("知道了"), onClick = { show = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            colors = ButtonDefaults.textButtonColorsPrimary())
    }
}
