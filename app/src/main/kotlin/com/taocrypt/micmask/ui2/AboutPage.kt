package com.taocrypt.micmask.ui2

import com.taocrypt.micmask.ui2.chrome.FoldContent
import com.taocrypt.micmask.ui2.chrome.FoldArrow
import androidx.compose.ui.graphics.luminance
import com.taocrypt.micmask.tr
import com.taocrypt.micmask.QqLinks

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.painterResource
import top.yukonga.miuix.kmp.basic.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.taocrypt.micmask.BuildConfig
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.update.Updater
import androidx.compose.runtime.collectAsState
import top.yukonga.miuix.kmp.preference.SwitchPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.net.HttpURLConnection
import java.net.URL

/** 关于页的所有外链集中在这里，改地址只动这一处。 */
object AboutLinks {
    const val HOME = "https://github.com/Taocrypt/MicMask"
    const val RELEASES = "https://github.com/Taocrypt/MicMask/releases"
    const val ISSUES = "https://github.com/Taocrypt/MicMask/issues"
    /** 官网（GitHub Pages；round8：与资源下载页共用 ResourcePage.SITE） */
    const val SITE = com.taocrypt.micmask.repo.ResourcePage.SITE
    /** 官网模块下载独立页（site/module/index.html：完整阅读免责声明 + 倒计时后才能下载） */
    const val SITE_MODULE = "${SITE}module/"
    val RELEASE_TAG get() = "$RELEASES/tag/v${BuildConfig.VERSION_NAME}"
    const val QQ_GROUP = "https://qm.qq.com/q/WHDZb3bXws"
    const val QQ_GROUP_NAME = "MicMask用户交流群"
    const val QQ_GROUP_NO = "780988679"
    /** 直接拉起 QQ/TIM 的群资料卡（点「加入群聊」即可）；没装 QQ 时回退到网页链接。 */
    const val QQ_GROUP_APP = "mqqapi://card/show_pslcard?src_type=internal&version=1&uin=$QQ_GROUP_NO&card_type=group&source=qrcode"
    /**
     * 腾讯频道（QQ 群经常满人时的备用入口）的网页地址：点「加入频道」先用 `mqqapi://forward/url` 唤起 QQ 打开它
     * （与 QQ 网页「加入频道」按钮一致；`mqqguild://` 唤起实测白屏，不再使用），唤起失败再用浏览器打开。
     * 公告 / 推荐位等远程下发的 mqqguild / pd.qq.com 链接同样处理，见 [openQqWeb]。
     */
    const val QQ_CHANNEL = QqLinks.CHANNEL_WEB
    const val QQ_CHANNEL_NAME = "MicMask唯一"
    const val QQ_CHANNEL_NO = "MicMask001"
    /** 赞赏链接：爱发电「MicMask 赞助」方案下单页，留空则显示「即将开放」。 */
    const val DONATE_PLAN = "5a2e6d94e42011f18ad35254001e7c00"
    const val DONATE = "https://afdian.com/order/create?plan_id=$DONATE_PLAN&product_type=0"
    const val DONATE_HOME = "https://afdian.com/a/taocrypt"
    /** 赞赏墙名单（GitHub Action 定时从爱发电生成，只有赞助者），按顺序尝试。 */
    val SPONSORS = listOf(
        "https://raw.githubusercontent.com/Taocrypt/MicMask/main/sponsors/sponsors.json",
        "https://cdn.jsdelivr.net/gh/Taocrypt/MicMask@main/sponsors/sponsors.json",
    )
    /** 赞赏墙快照（GitHub Action 每天北京 08:05 从后台拉一次，含贡献者和档位）：后台连不上时先用它，按顺序尝试。 */
    val SPONSOR_SNAPSHOT = listOf(
        "https://raw.githubusercontent.com/Taocrypt/MicMask/main/sponsors/wall.json",
        "https://cdn.jsdelivr.net/gh/Taocrypt/MicMask@main/sponsors/wall.json",
    )

    /**
     * 参考项目按功能分组（用户 12-15 16:33 定序）：实时变声 → 虚拟声卡（test4 新增）→ 声纹变声 → 文字转语音 → 音高提取与人声处理 →
     * 推理运行时 → 系统权限与注入 → 界面组件；组内顺序同样按用户给定。关于页摘要、参考项目页共用；README 致谢列表同分组同序。
     */
    val REF_GROUPS get() = listOf(
        tr("实时变声") to listOf(
            Triple("RVC WebUI", tr("Retrieval-based Voice Conversion 音色转换"), "https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI"),
            Triple("atri-vc", tr("本项目的起点，实时 RVC 安卓实现"), "https://github.com/spider996/atri-vc"),
            Triple("mobile-rvc", tr("手机端实时变声参考（状态行、分享导入、文件变声分段等思路）；原生 NEON fp16 声码器内核移植自此项目（MIT）"), "https://github.com/nasuiyile/mobile-rvc"),
            Triple("RVC-Android", tr("安卓端 RVC 推理方案参考（性能优化思路）"), "https://github.com/ouor/RVC-Android"),
        ),
        // test4：新增「虚拟声卡」分组（GTCRN 仍在「音高提取与人声处理」）
        tr("虚拟声卡") to listOf(
            Triple("MicUp", tr("重模块超时自动旁路等思路参考（papergray，MIT），代码自写"), "https://github.com/papergray/MicUp"),
            Triple("RNNoise", tr("声卡「清理」卡的降噪与语音判定（Xiph.Org，BSD-3-Clause），随 APK 附带"), "https://github.com/xiph/rnnoise"),
            Triple("Quve", tr("声卡调音台「伴奏 → 抓取播放」的 Quve 方式：只回环的 AudioPolicy、排除用途写法的混音规则与 sink 回退改编自此项目（nanbeimerco，GPL-3.0），保留其版权声明"), "https://github.com/nanbeimerco/Quve"),
            Triple("scrcpy", tr("伴奏抓取 scrcpy 方式：回环并外放的播放音频源思路参考（Genymobile，Apache-2.0），代码自写"), "https://github.com/Genymobile/scrcpy"),
            Triple("ViPER4Shizuku", tr("伴奏抓取自建录音 sink 时归属 shell 包的做法参考（TheIceJi，GPL-3.0）"), "https://github.com/Jirayu-ninl/ViPER4Shizuku"),
            Triple("kX Project", tr("声卡「kX 机架」：FX8010 指令语义与 LOG/EXP 算法依据其头文件与文档，插件微码表抽取自其插件源码并保留各插件版权行（Eugene Gavrilov 等，GPL-2.0 或更高，以 GPL-3.0 随附）；解释器代码自写"), "https://github.com/kxproject/kx-audio-driver"),
            Triple("libjamesdsp", tr("声卡「高级」卡的 JamesDSP 音效引擎（james34602，GPL-2.0，按「任一版本」以 GPL-3.0 随附），单独原生库，按需加载"), "https://github.com/james34602/JamesDSPManager"),
            Triple("RootlessJamesDSP", tr("JamesDSP 原生封装接口与预设导入格式参考（ThePBone，GPL-3.0），代码自写"), "https://github.com/ThePBone/RootlessJamesDSP"),
        ),
        tr("声纹变声") to listOf(
            Triple("MeanVC2", tr("实验性的声纹变声引擎：零样本流式音色转换（ASLP-lab，代码与权重 Apache-2.0），模型按需下载"), "https://github.com/ASLP-lab/MeanVC2"),
            Triple("MeanVC2-ONNX", tr("MeanVC2 的 ONNX 导出（kiarina，Apache-2.0）；MicMask 的 MeanVC2 流式推理与声纹提取逐行移植自其 meanvc2_onnx"), "https://github.com/kiarina/meanvc2_onnx"),
            Triple("Vocos", tr("MeanVC2 使用的声码器（Copyright (c) 2023 Charactr Inc.，MIT）"), "https://github.com/gemelo-ai/vocos"),
            Triple("LavaSR", tr("MeanVC2 高频补全模型（Yatharth Sharma，Apache-2.0），由 MicMask 转换为 ONNX（含 fp16 / int8 版本），按需下载"), "https://github.com/ysharma3501/LavaSR"),
            Triple("NovaSR", tr("MeanVC2 高频补全的轻量模型（Yatharth Sharma，Apache-2.0），由 MicMask 转换为 ONNX，按需下载"), "https://github.com/ysharma3501/NovaSR"),
            Triple("WavLM", tr("说话人编码器的语音表征模型 WavLM-Large（Copyright (c) Microsoft Corporation，MIT）"), "https://github.com/microsoft/unilm/tree/master/wavlm"),
            Triple(tr("说话人编码器（UniSpeech）"), tr("提取音色用的 WavLM-Large + ECAPA-TDNN 说话人验证模型（Microsoft，CC BY-SA 3.0；kiarina 导出为 ONNX 并 int8 量化），按需下载，不随 APK 分发"), "https://github.com/microsoft/UniSpeech/tree/main/downstreams/speaker_verification"),
        ),
        tr("文字转语音") to listOf(
            Triple("GPT-SoVITS", tr("文本转语音与语气参考"), "https://github.com/RVC-Boss/GPT-SoVITS"),
        ),
        tr("音高提取与人声处理") to listOf(
            Triple("FCPE", tr("可选的快速音高提取模型（MIT），由 MicMask 转成 ONNX 并量化，按需下载"), "https://github.com/CNChTu/FCPE"),
            Triple("Alkove", tr("可选的声纹聚焦（端侧目标人声提取，Apache-2.0），原生库随 APK，模型按需下载"), "https://github.com/alkove-ai/alkove"),
            Triple("GTCRN", tr("AI 变声「输入降噪」默认用的超轻量流式降噪模型（Rong Xiaobin，MIT），随 APK 附带"), "https://github.com/Xiaobin-Rong/gtcrn"),
            Triple("android-realtime-voice-isolation", tr("GTCRN 在安卓上逐帧流式调用的做法参考（André Naumann，MIT），代码自写"), "https://github.com/sk2andy/android-realtime-voice-isolation"),
        ),
        tr("推理运行时") to listOf(
            Triple("LiteRT", tr("Google 端侧推理引擎（Apache-2.0），天玑 NPU 声码器（测试中）经它调用联发科 NPU"), "https://github.com/google-ai-edge/LiteRT"),
            Triple("ONNX Runtime", tr("端侧推理引擎"), "https://github.com/microsoft/onnxruntime"),
        ),
        tr("系统权限与注入") to listOf(
            Triple("Shizuku", tr("免 Root 获取 shell 权限，注入麦克风"), "https://github.com/RikkaApps/Shizuku"),
        ),
        // 组内顺序 Haze → Miuix → NetPilot（uiround3：随 OS3 动态背景删除移除 MiuixExample）
        tr("界面组件") to listOf(
            Triple("Haze", tr("柔光玻璃、模糊顶栏与下拉面板的背景模糊（Apache-2.0）"), "https://github.com/chrisbanes/haze"),
            Triple("Miuix", tr("界面组件库；连续曲率圆角用其 miuix-squircle（Apache-2.0）"), "https://github.com/compose-miuix-ui/miuix"),
            Triple("NetPilot", tr("模糊顶栏、玻璃返回按钮、柔光玻璃底栏、宽屏侧栏、下拉弹窗、按钮弹簧动画与省电时关闭模糊的设计参考（Apache-2.0）"), "https://github.com/katiusu/NetPilot"),
        ),
    )
    val REFS get() = REF_GROUPS.flatMap { it.second }
}

internal fun openUrl(ctx: Context, url0: String) {
    // QQ 频道 / 语音房（mqqguild:// 或 pd.qq.com 网页）：先唤起 QQ 打开网页，失败再用浏览器
    QqLinks.channelWeb(url0)?.let { openQqWeb(ctx, it); return }
    openBrowser(ctx, url0)
}

private fun openBrowser(ctx: Context, url: String): Boolean {
    val ok = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    if (!ok) Toast.makeText(ctx, tr("没有可打开链接的应用"), Toast.LENGTH_SHORT).show()
    return ok
}

/**
 * 频道 / 语音房网页：先 `mqqapi://forward/url` 唤起 QQ（装了 QQ / TIM 时指定包名优先交给它），
 * 没有能接的应用或唤起抛异常（ActivityNotFound / Security）时用浏览器打开网页。返回是否打开了任何一个。
 */
internal fun openQqWeb(ctx: Context, web: String, quietFail: Boolean = false): Boolean {
    val app = QqLinks.forward(web, System.currentTimeMillis())
    val pm = ctx.packageManager
    fun intent(pkg: String?) = Intent(Intent.ACTION_VIEW, Uri.parse(app)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (pkg != null) setPackage(pkg) }
    val installed = QqLinks.QQ_PACKAGES.filter { runCatching { pm.getPackageInfo(it, 0) }.isSuccess }
    for (pkg in installed + listOf<String?>(null)) {
        val i = intent(pkg)
        if (runCatching { i.resolveActivity(pm) }.getOrNull() == null) continue
        if (runCatching { ctx.startActivity(i) }.isSuccess) {
            com.taocrypt.micmask.L.i("加入频道：已唤起 QQ（${pkg ?: i.resolveActivity(pm)?.packageName ?: "?"}）→ $web")
            return true
        }
    }
    com.taocrypt.micmask.L.i("加入频道：唤起 QQ 失败（已装 ${installed.ifEmpty { listOf("无") }.joinToString()}），改用浏览器打开网页 → $web")
    if (quietFail) return runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    return openBrowser(ctx, web)
}

internal fun openQqGroup(ctx: Context) {
    val ok = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AboutLinks.QQ_GROUP_APP)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
    if (!ok) openUrl(ctx, AboutLinks.QQ_GROUP)
}

/** 打开腾讯频道：先唤起 QQ 打开频道网页，失败用浏览器打开网页；都打不开时复制频道号并提示。 */
internal fun openQqChannel(ctx: Context) {
    if (!openQqWeb(ctx, AboutLinks.QQ_CHANNEL, quietFail = true)) {
        runCatching {
            ctx.getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText(tr("频道号"), AboutLinks.QQ_CHANNEL_NO))
        }
        Toast.makeText(ctx, tr("已复制频道号 {0}，请在 QQ 里搜索加入", AboutLinks.QQ_CHANNEL_NO), Toast.LENGTH_LONG).show()
    }
}

@Composable
fun AboutPage(vm: MainViewModel, openLogs: () -> Unit, openMirrors: () -> Unit = {}, openDisclaimer: () -> Unit = {}, openRefs: () -> Unit = {}, openPrivacy: () -> Unit = {}, openFeedback: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val upd by Updater.state.collectAsState()
    var auto by remember { mutableStateOf(Updater.autoCheck(ctx)) }
    val icon = remember {
        runCatching { ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(288, 288).asImageBitmap() }.getOrNull()
    }
    LaunchedEffect(Unit) { if (upd is Updater.State.Idle || upd is Updater.State.Fail) Updater.check(ctx, silent = true) }
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val pad = PaddingValues(horizontal = 12.dp)
    var stars by remember { mutableStateOf(com.taocrypt.micmask.Prefs.main(ctx).getInt("gh_stars", -1).takeIf { it >= 0 }) }
    LaunchedEffect(Unit) { fetchStars()?.let { stars = it; com.taocrypt.micmask.Prefs.main(ctx).edit().putInt("gh_stars", it).apply() } }
    var boom by remember { mutableStateOf(0) }   // 彩蛋：点图标放烟花
    if (boom > 0) Fireworks(boom) { boom = 0 }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        com.taocrypt.micmask.ui2.chrome.ChromeTopSpacer()
        // ---- 头部 ----
        Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null) Image(icon, null, Modifier.size(88.dp).clip(RoundedCornerShape(22.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { boom++ })
            Spacer(Modifier.height(12.dp))
            Text("MicMask", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(tr("安卓实时变声 · 直通游戏与通话麦克风"), fontSize = 13.sp, color = summary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 三个胶囊同款：图标 + 文字；底色跟随莫奈取色，压成低饱和的浅色/深色调
                val cs = MiuixTheme.colorScheme
                val dark = cs.background.luminance() < 0.5f
                val logo = androidx.compose.ui.graphics.lerp(androidx.compose.ui.graphics.Color(0xFF8E6CE0), cs.primary, 0.35f)
                val gray = androidx.compose.ui.graphics.lerp(cs.onSurface, cs.primary, 0.2f)
                fun tone(c: androidx.compose.ui.graphics.Color) =
                    androidx.compose.ui.graphics.lerp(cs.surface, c, if (dark) 0.22f else 0.14f) to
                        androidx.compose.ui.graphics.lerp(c, if (dark) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color.Black, if (dark) 0.25f else 0.15f)
                val (vb, vf) = tone(cs.primary); val (gb, gf) = tone(gray); val (wb, wf) = tone(logo)
                Pill(com.taocrypt.micmask.R.drawable.ic_tag, "v${BuildConfig.VERSION_NAME}", vb, vf) { openUrl(ctx, AboutLinks.RELEASE_TAG) }
                Pill(com.taocrypt.micmask.R.drawable.ic_github, stars?.let { "★ $it" } ?: "GitHub", gb, gf) { openUrl(ctx, AboutLinks.HOME) }
                Pill(com.taocrypt.micmask.R.drawable.ic_globe, "Website", wb, wf) { openUrl(ctx, AboutLinks.SITE) }
            }
        }

        // ---- 版本信息（更新 + 设备信息，设备信息默认折叠） ----
        SmallTitle(tr("版本信息"))
        Card(Modifier.fillMaxWidth().padding(pad)) {
            val (t, s) = when (val u = upd) {
                Updater.State.Idle -> tr("检查更新") to tr("点此检查")
                Updater.State.Checking -> tr("检查更新") to tr("正在检查…")
                is Updater.State.Latest -> tr("已是最新版") to tr("最新发布 {0}", u.tag)
                is Updater.State.Newer -> tr("发现新版本 {0}", u.r.tag) to tr("点此查看更新内容")
                is Updater.State.Downloading -> tr("正在下载 {0}", u.r.tag) to (if (u.total > 0) "${u.got * 100 / u.total}% · ${u.source}" else u.source)
                is Updater.State.Downloaded -> tr("{0} 已下载", u.r.tag) to tr("点此安装")
                is Updater.State.Fail -> tr("检查更新") to u.msg
            }
            ArrowPreference(title = t, summary = s, onClick = {
                when (upd) {
                    is Updater.State.Newer, is Updater.State.Downloading, is Updater.State.Downloaded -> Updater.dialog.value = true
                    Updater.State.Checking -> Unit
                    else -> Updater.check(ctx)
                }
            })
            var beta by remember { mutableStateOf(Updater.betaChannel(ctx)) }
            SwitchPreference(checked = beta, onCheckedChange = { beta = it; Updater.setBetaChannel(ctx, it); Updater.check(ctx) }, title = tr("接收测试版"),
                summary = if (beta) tr("测试版通道：alpha / beta / rc 和正式版都会推送，新功能先到，可能不稳定") else tr("稳定版通道：只推送正式版"))
            SwitchPreference(checked = auto, onCheckedChange = { auto = it; Updater.setAutoCheck(ctx, it) }, title = tr("启动时检查"),
                summary = tr("关闭后仍会检查强制更新"))
            ArrowPreference(title = tr("下载镜像"), summary = tr("GitHub 不通时自动测速选择镜像"), onClick = openMirrors)
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "-"
            Collapsible("Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL} · $abi") {
                InfoRow(tr("系统"), "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                InfoRow(tr("设备"), "${Build.MANUFACTURER} ${Build.MODEL}")
                InfoRow(tr("架构"), abi)
                InfoRow(tr("版本"), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                InfoRow(tr("构建"), (if (Regex("alpha|beta|rc", RegexOption.IGNORE_CASE).containsMatchIn(BuildConfig.VERSION_NAME)) tr("测试版") else tr("正式版")) +
                    if (BuildConfig.DEBUG) " · debug" else "")
                InfoRow(tr("包名"), ctx.packageName)
            }
        }

        // ---- 反馈 ----
        SmallTitle(tr("交流反馈"))
        Card(Modifier.fillMaxWidth().padding(pad)) {
            ArrowPreference(title = tr("加群交流"), summary = tr("加入MicMask用户交流Q群"), onClick = { openQqGroup(ctx) })
            ArrowPreference(title = tr("加入频道"), summary = tr("群满请加入频道{0}", AboutLinks.QQ_CHANNEL_NO), onClick = { openQqChannel(ctx) })
            ArrowPreference(title = tr("反馈问题"), summary = if (com.taocrypt.micmask.BeaconHub.enabled) tr("描述问题，可附带日志和截图")
                else tr("QQ 群 {0} · 频道 {1} · GitHub Issues", AboutLinks.QQ_GROUP_NO, AboutLinks.QQ_CHANNEL_NO), onClick = openFeedback)
        }
        val liveOn = vm.state.collectAsState().value.liveOn
        BeaconSlotCard("about", liveOn, Modifier.fillMaxWidth().padding(pad).padding(top = 12.dp))

        // ---- 赞赏 ----
        SmallTitle(tr("支持开发"))
        var donateDlg by remember { mutableStateOf(false) }
        SponsorWall {
            val ready = AboutLinks.DONATE.isNotBlank()
            ArrowPreference(title = tr("赞赏支持"), summary = when {
                !ready -> tr("即将开放，感谢关注")
                com.taocrypt.micmask.BeaconHub.isSponsor -> tr("感谢支持！推广已隐藏")
                com.taocrypt.micmask.BeaconHub.enabled -> tr("爱发电 · ¥5/月，赞助期内关闭推广")
                else -> tr("爱发电 · ¥5/月，请作者喝杯奶茶")
            }, enabled = ready, onClick = {
                if (!ready) Unit
                else if (com.taocrypt.micmask.BeaconHub.enabled) donateDlg = true
                else openUrl(ctx, AboutLinks.DONATE)
            })
        }
        SponsorDialog(donateDlg) { donateDlg = false }

        // ---- 其他：匿名统计、隐私说明、免责声明、参考项目 ----
        SmallTitle(tr("其他"))
        Card(Modifier.fillMaxWidth().padding(pad)) {
            val hub = com.taocrypt.micmask.BeaconHub
            if (hub.enabled) SwitchPreference(checked = hub.analytics, onCheckedChange = { hub.setAnalytics(it) }, title = tr("匿名统计"),
                summary = if (hub.analytics) tr("已开：上报版本、机型、功能使用与崩溃信息，不含录音") else tr("已关：只上报基础统计（启动、公告与推荐的曝光点击）"))
            ArrowPreference(title = tr("隐私说明"), summary = if (hub.enabled) tr("收集什么、不收集什么") else tr("当前版本未启用统计"), onClick = openPrivacy)
            ArrowPreference(title = tr("免责声明"), summary = tr("版权归属、使用准则与隐私"), onClick = openDisclaimer)
            ArrowPreference(title = tr("参考项目"), summary = AboutLinks.REFS.joinToString(" · ") { it.first }, onClick = openRefs)
        }
        Text("© 2026 Taocrypt · Made with AI & ❤️",
            fontSize = 11.sp, color = summary, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp))
    }
}

@Composable
private fun InfoRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(k, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(v, fontSize = 14.sp, textAlign = TextAlign.End, modifier = Modifier.padding(start = 16.dp))
    }
}

/** 折叠卡片内容：头部一行摘要 + 展开/收起箭头，默认收起（uiround2：改用公共 FoldContent / FoldArrow） */
@Composable
internal fun Collapsible(summary: String, content: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (open) tr("收起") else summary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.weight(1f))
            FoldArrow(open, MiuixTheme.colorScheme.onSurfaceVariantSummary, Modifier.padding(start = 8.dp))
        }
        FoldContent(open) { Column(Modifier.padding(bottom = 8.dp)) { content() } }
    }
}

/** GitHub star 数（匿名 API，失败返回 null，界面用缓存） */
private suspend fun fetchStars(): Int? = withContext(Dispatchers.IO) {
    runCatching {
        val c = (URL("https://api.github.com/repos/Taocrypt/MicMask").openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000; readTimeout = 6000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "MicMask/${BuildConfig.VERSION_NAME}")
        }
        if (c.responseCode != 200) null else JSONObject(c.inputStream.bufferedReader().readText()).optInt("stargazers_count", -1).takeIf { it >= 0 }
    }.getOrNull()
}

@Composable
private fun Pill(icon: Int, text: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color, onClick: (() -> Unit)? = null) {
    Row(Modifier.clip(RoundedCornerShape(50)).background(bg).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(14.dp), tint = fg)
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 12.sp, color = fg)
    }
}
