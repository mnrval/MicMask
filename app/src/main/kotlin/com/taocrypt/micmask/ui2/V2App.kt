package com.taocrypt.micmask.ui2

import com.taocrypt.micmask.QnnPack
import com.taocrypt.micmask.tr

import com.taocrypt.micmask.Prefs

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.absoluteValue
import com.taocrypt.micmask.inject.FxChain
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.UiState
import com.taocrypt.micmask.repo.ModelRepo
import com.taocrypt.micmask.ui2.glass.FloatingBottomBar
import com.taocrypt.micmask.ui2.glass.FloatingBottomBarItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.scrollBy
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Download
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Mic
import top.yukonga.miuix.kmp.icon.extended.Music
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Share
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import com.taocrypt.micmask.ui2.chrome.ChromeNavDefaults
import com.taocrypt.micmask.ui2.chrome.ChromeNavItem
import com.taocrypt.micmask.ui2.chrome.ChromeStyle
import com.taocrypt.micmask.ui2.chrome.ChromeCaps
import com.taocrypt.micmask.ui2.chrome.ChromeTopBar
import com.taocrypt.micmask.ui2.chrome.GlassDropdownPreference
import com.taocrypt.micmask.ui2.chrome.LocalChrome
import com.taocrypt.micmask.ui2.chrome.LocalChromeHaze
import com.taocrypt.micmask.ui2.chrome.LocalChromeTopInset
import com.taocrypt.micmask.ui2.chrome.yieldEdgeToSystemBack
import com.taocrypt.micmask.ui2.chrome.FoldArrow
import com.taocrypt.micmask.ui2.chrome.FoldContent
import com.taocrypt.micmask.ui2.chrome.foldContentSize
import com.taocrypt.micmask.ui2.chrome.SoftGlassBottomBar
import com.taocrypt.micmask.ui2.chrome.SoftGlassRail
import com.taocrypt.micmask.ui2.chrome.isWideScreen
import com.taocrypt.micmask.ui2.chrome.rememberSpringPressIndication
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.foundation.LocalIndication
import androidx.compose.runtime.CompositionLocalProvider
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ------------------------------------------------------------------ 外观设置（存 prefs "ui"）

// 主色列表 KeyColors、主题决定逻辑 micMaskThemeController / OledTheme 在 AppTheme.kt（App 与快捷录音悬浮窗共用）

private class UiPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("ui", 0)
    init {
        // uiround2 迁移：原「柔光玻璃」（soft）、「液态玻璃 / 高斯模糊」（glass）两个开关合并为「底栏样式」下拉（navstyle）。
        // 选过高斯模糊（glass=false）或其他旧组合的一律回到默认值（液态玻璃可用时液态玻璃，否则柔光玻璃）：只删旧键、不写 navstyle。
        if (sp.contains("glass") || sp.contains("soft")) {
            val g = sp.getBoolean("glass", true); val so = sp.getBoolean("soft", true)
            sp.edit().remove("glass").remove("soft").apply()
            runCatching { com.taocrypt.micmask.L.i("外观迁移：旧底栏设置 soft=$so glass=$g（${if (!g) "高斯模糊" else if (so) "柔光玻璃" else "液态玻璃"}）→ 底栏样式恢复默认") }
        }
        // uiround3：「预测性返回」（pback）与「OS3 动态背景」（bgfx）两项已删除，清掉 uiround2 测试包留下的旧键
        if (sp.contains("pback") || sp.contains("bgfx")) sp.edit().remove("pback").remove("bgfx").apply()
    }
    var mode by mutableIntStateOf(sp.getInt("mode", 0))          // 0 跟随系统 1 浅色 2 深色
    var monet by mutableStateOf(sp.getBoolean("monet", true))
    var key by mutableIntStateOf(sp.getInt("key", 0))
    var oled by mutableStateOf(sp.getBoolean("oled", false))     // 深色时背景纯黑
    var topbar by mutableStateOf(sp.getBoolean("topbar", true))   // 模糊顶栏 + 玻璃返回按钮（默认开）
    var nav by mutableIntStateOf(sp.getInt("navstyle", -1))       // 底栏样式：-1 默认（液态玻璃可用时液态玻璃）/ 0 柔光玻璃 / 1 液态玻璃
    var rail by mutableStateOf(sp.getBoolean("rail", true))       // 宽屏侧栏（默认开）
    var squircle by mutableStateOf(sp.getBoolean("squircle", true))   // 连续曲率圆角（默认开）
    var saveBlur by mutableStateOf(sp.getBoolean("psblur", true))     // 省电模式时关闭模糊 / 玻璃（默认开）
    fun save() = sp.edit().putInt("mode", mode).putBoolean("monet", monet).putInt("key", key).putBoolean("oled", oled)
        .putBoolean("topbar", topbar).putInt("navstyle", nav).putBoolean("rail", rail)
        .putBoolean("squircle", squircle).putBoolean("psblur", saveBlur).apply()
    /** 实际底栏样式（没选过 = 默认；液态玻璃不可用时只能柔光玻璃） */
    val navEff: Int get() = if (!ChromeCaps.liquidGlass) ChromeStyle.NAV_SOFT else if (nav < 0) ChromeStyle.defaultNav else nav
    fun chrome(powerSave: Boolean) = ChromeStyle(topBar = topbar, navStyle = navEff, rail = rail, blurOff = saveBlur && powerSave,
        squircle = squircle)
    fun controller(): ThemeController = micMaskThemeController(mode, monet, key)
}

/** v2 界面：四栏（变声〔AI 变声 / 普通变声 / 虚拟声卡 三段〕/ 传音 / 语音 / 设置）+ 二级页，悬浮液态玻璃底栏 */
@Composable
fun V2App(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ui = remember { UiPrefs(ctx) }
    // uiround3：导航状态放在主题（OledTheme）外层：外观切换深浅色 / 纯黑 / 取色时即使主题子树有变化，也不丢当前二级页与 tab
    // 二级页返回栈（栈顶 = 当前页，空 = 主页）。打开二级页压栈，左上角返回与系统返回都弹回打开它的页面
    // （如 关于 → 反馈问题，返回回到关于）；回主页某一栏的入口（PageJump）清空。规则见 SubNav。
    var navStack by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.listSaver<List<String>, String>(save = { it }, restore = { it })) {
        mutableStateOf(emptyList<String>())
    }
    // 从说明弹窗打开使用教程时要跳到的小节锚点（null = 从头看）
    var manualJump by rememberSaveable { mutableStateOf<String?>(null) }
    // 主页当前 tab 提到外层：进二级页再返回时 MainTabs 会重建，靠它回到原来的 tab
    var mainPage by rememberSaveable { mutableStateOf(0) }
    val controller = remember(ui.mode, ui.monet, ui.key) { ui.controller() }
    OledTheme(controller, ui.oled) {
    // 按钮弹簧按压（Miuix 的 Button / TextButton / 可点卡片默认读 LocalIndication）+ 顶栏 / 底栏 / 侧栏样式
    val pressInd = rememberSpringPressIndication(MiuixTheme.colorScheme.onBackground.copy(alpha = 0.08f))
    val powerSave = com.taocrypt.micmask.ui2.chrome.rememberPowerSave()
    val chrome = remember(ui.topbar, ui.nav, ui.rail, ui.squircle, ui.saveBlur, powerSave) { ui.chrome(powerSave) }
    CompositionLocalProvider(LocalIndication provides pressInd, LocalChrome provides chrome,
        com.taocrypt.micmask.ui2.chrome.LocalChromeSquircle provides chrome.squircle,
        top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled provides chrome.squircle) {
        val isLight = MiuixTheme.colorScheme.background.luminance() >= 0.5f
        val window = (ctx as? Activity)?.window
        SideEffect {
            window?.let { w -> WindowCompat.getInsetsController(w, w.decorView).apply {
                isAppearanceLightStatusBars = isLight; isAppearanceLightNavigationBars = isLight } }
        }
        val st by vm.state.collectAsStateWithLifecycle()
        // toast 改由 MainViewModel 统一弹出（后台/悬浮窗也显示）
        LaunchedEffect(st.error) { st.error?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.clearError() } }

        val sub: String? = navStack.lastOrNull()
        fun openSub(p: String) { navStack = SubNav.push(navStack, p) }
        // from：二级页自己的返回按钮传本页名；转场动画中退出的旧页面再点返回时（已不是栈顶）忽略，避免连退两层
        fun goBack(from: String? = null) {
            if (from != null && navStack.lastOrNull() != from) return
            if (navStack.lastOrNull() == "manual") manualJump = null
            navStack = SubNav.pop(navStack)
        }
        fun goHome() { if ("manual" in navStack) manualJump = null; navStack = emptyList() }
        val shared by com.taocrypt.micmask.SharedIn.uris.collectAsStateWithLifecycle()
        LaunchedEffect(shared) {
            if (shared.isEmpty()) return@LaunchedEffect
            val list = shared; com.taocrypt.micmask.SharedIn.uris.value = emptyList()
            val toSfx = com.taocrypt.micmask.SharedIn.toSfx; com.taocrypt.micmask.SharedIn.toSfx = false
            vm.handleShared(list, toSfx)?.let { if (it == "@sfx") { goHome(); PageJump.go(2) } else openSub(it) }
        }
        LaunchedEffect(sub) { com.taocrypt.micmask.L.i("打开页面：${sub ?: "主页"}") }
        // 系统返回（手势 / 返回键）与各二级页左上角返回走同一个 goBack：弹回打开它的页面，栈空回主页
        BackHandler(enabled = navStack.isNotEmpty()) { goBack() }

        LaunchedEffect(Unit) { vm.initFx() }
        // 子页面：从右侧推入 + 主页轻微后退变暗；返回时反向（仿 MIUI 页面转场）
        AnimatedContent(
            targetState = navStack,
            transitionSpec = {
                // 压栈（进入更深一层）= 前进动画，弹栈 / 回主页 = 返回动画
                val forward = targetState.size > initialState.size
                val dur = 380
                val ease = CubicBezierEasing(0.2f, 0.9f, 0.1f, 1f)
                if (forward) {
                    (slideInHorizontally(tween(dur, easing = ease)) { it } + fadeIn(tween(dur / 2))) togetherWith
                        (slideOutHorizontally(tween(dur, easing = ease)) { -it / 4 } + fadeOut(tween(dur, easing = ease), 0.6f))
                } else {
                    (slideInHorizontally(tween(dur, easing = ease)) { -it / 4 } + fadeIn(tween(dur, easing = ease), 0.6f)) togetherWith
                        (slideOutHorizontally(tween(dur, easing = ease)) { it } + fadeOut(tween(dur / 2)))
                }.apply { targetContentZIndex = if (forward) 1f else 0f }
            },
            label = "sub",
        ) { stack ->
            val page = stack.lastOrNull()
            Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.background)) {
                when (page) {
                    "tts" -> SubPage(tr("文字转语音"), { goBack(page) }, underScroll = true) { TtsPage(vm, st) }
                    "file" -> SubPage(tr("文件变声"), { goBack(page) }, underScroll = true) { FilePage(vm, st) }
                    "mv2extract" -> SubPage(tr("提取音色"), { goBack(page) }, underScroll = true) { Mv2ExtractPage(vm, st) }
                    "whitelist" -> SubPage(tr("目标应用"), { goBack(page) }, underScroll = true) { WhitelistPage(vm) }
                    "zygtargets" -> SubPage(tr("进程内供音目标应用"), { goBack(page) }, underScroll = true) { WhitelistPage(vm, zyg = true, restart = st.zygRestart) }
                    "theme" -> SubPage(tr("外观"), { goBack(page) }, underScroll = true) { ThemePage(ui) }
                    "about" -> SubPage(tr("关于"), { goBack(page) }, underScroll = true) { AboutPage(vm, { openSub("logs") }, { openSub("mirrors") }, { openSub("disclaimer") }, { openSub("refs") }, { openSub("privacy") }, { openSub("feedback") }) }
                    "disclaimer" -> SubPage(tr("免责声明"), { goBack(page) }, underScroll = true) { DisclaimerPage() }
                    "refs" -> SubPage(tr("参考项目"), { goBack(page) }, underScroll = true) { RefsPage() }
                    "mirrors" -> SubPage(tr("下载镜像"), { goBack(page) }, underScroll = true) { com.taocrypt.micmask.update.MirrorPage() }
                    "logs" -> SubPage(tr("日志"), { goBack(page) }, underScroll = true) { LogPage(vm) }
                    "mim3" -> SubPage(tr("制作音效包"), { goBack(page) }, underScroll = true) { Mim3Page(vm, st) }
                    "feedback" -> SubPage(tr("反馈问题"), { goBack(page) }, underScroll = true) { FeedbackPage(st.aiTier, st.speakerMode) }
                    "privacy" -> SubPage(tr("隐私说明"), { goBack(page) }, underScroll = true) { PrivacyPage() }
                    "manual" -> SubPage(tr("使用教程"), { goBack(page) }, underScroll = true) { ManualPage(manualJump) }
                    else -> MainTabs(vm, st, ui, mainPage, { mainPage = it }) { openSub(it) }
                }
            }
        }
        com.taocrypt.micmask.update.UpdateDialog(st.liveOn)
        com.taocrypt.micmask.update.UpdateNoticeDialog()
        // round10：分享 / 打开方式进来的普通音频 → 选「文件变声 / 导入本地音频 / 加入音效包」
        if (st.shareAudioAsk.isNotEmpty()) {
            fun go(r: String?) { r?.let { if (it == "@sfx") { goHome(); PageJump.go(2) } else openSub(it) } }
            WindowDialog(show = true, title = tr("导入到 MicMask"), summary = tr("收到 {0} 个音频，要用来做什么？", st.shareAudioAsk.size),
                onDismissRequest = { vm.shareAudioChoose(null) }) {
                top.yukonga.miuix.kmp.basic.TextButton(tr("文件变声"), onClick = { go(vm.shareAudioChoose(true)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("导入本地音频"), onClick = { go(vm.shareAudioToLocal()) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("加入音效包"), onClick = { go(vm.shareAudioChoose(false)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { vm.shareAudioChoose(null) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.echoAsk) {
            WindowDialog(show = true, title = tr("外放回音提醒"), onDismissRequest = { vm.echoHintDone(false) }) {
                Text(tr("两人同时开麦时，对方说的话被你这边又变声传了出去，而且声音越来越尖？\n\n外放时对方声音会被麦克风收进去再变声送回，形成回音。每绕一圈就再变一次调，所以越来越尖。请戴耳机，或关闭耳返、调高静音门限。\n\n只要有一方戴耳机，越绕越尖的循环就会断开；两人都戴效果最好。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.echoHintDone(false) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("不再提示"), onClick = { vm.echoHintDone(true) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // alpha.10：安卓 13 以下 + Magisk Alpha，下载模块前再确认一次
        var moduleRiskAsk by remember { mutableStateOf(false) }
        LaunchedEffect(st.shellNoRouteAsk) { if (st.shellNoRouteAsk) vm.refreshMagiskAlphaRisk() }
        if (moduleRiskAsk) {
            WindowDialog(show = true, title = tr("刷入模块前请注意"), onDismissRequest = { moduleRiskAsk = false }) {
                MagiskAlphaWarning()
                top.yukonga.miuix.kmp.basic.TextButton(tr("我已了解风险，继续下载"), onClick = {
                    moduleRiskAsk = false
                    runCatching { com.taocrypt.micmask.L.w("模块风险提示：用户确认后继续打开模块下载页") }
                    openUrl(ctx, AboutLinks.SITE_MODULE)
                }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { moduleRiskAsk = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
            }
        }
        // alpha.32：这台手机的系统不允许 shell（Shizuku / adb）注入麦克风
        if (st.shellNoRouteAsk) {
            WindowDialog(show = true, title = tr("这台手机不能用 Shizuku 注入"), onDismissRequest = { vm.dismissShellNoRoute() }) {
                Text(tr("这台手机的系统没有给 shell（Shizuku / adb 启动的服务）音频路由权限（MODIFY_AUDIO_ROUTING），MicMask 没法把变声送进其他应用的麦克风，反复点开始也不会成功。\n\n解决办法：\n· 手机已 ROOT：刷入 MicMask 模块，在「设置 → 运行模式」开启「系统权限模式」（ROOT 模式注入时同样降为 shell 身份，单开 ROOT 模式通常也不行）。\n· 没有 ROOT：可以用普通模式（外放录播），或用传音让电脑 / 另一台手机变声。\n\n已记住这个结果：之后在当前模式下点开始会直接显示这条说明，不再启动注入。切换运行模式、升级 App 或在「设置 → 其他 → 重置换源」后会重新检测。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissShellNoRoute() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("查看说明"), onClick = {
                    vm.dismissShellNoRoute()
                    manualJump = Md.slug(com.taocrypt.micmask.inject.ShellRouteGate.MANUAL_HEADING)
                    openSub("manual")
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                if (vm.magiskAlphaRisk.value) MagiskAlphaWarning(Modifier.padding(top = 12.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("下载模块"), onClick = {
                    vm.dismissShellNoRoute()
                    if (vm.magiskAlphaRisk.value) moduleRiskAsk = true else openUrl(ctx, AboutLinks.SITE_MODULE)
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // 2.1.4：模块防卡开机自救——上次开机异常，模块已自动降级 / 停用
        st.moduleRescue?.let { r ->
            val why = when (r.reason) {
                "privapp-allowlist" -> tr("系统权限白名单不全（privapp 权限）")
                "micmask-zygisk" -> tr("进程内供音（Zygisk）崩溃")
                "zygisk-env" -> tr("Zygisk 环境（Zygisk 实现冲突或不兼容）")
                "system_server-crash" -> tr("系统服务崩溃")
                "watchdog-loop" -> tr("开机时系统进程反复重启")
                else -> tr("未知（请导出日志）")
            }
            WindowDialog(show = true, title = tr("上次开机异常，模块已自动降级"), onDismissRequest = { vm.dismissModuleRescue() }) {
                Text((if (r.mode == "hard") tr("关闭功能后开机仍然失败，MicMask 模块已整体停用（管理器里显示为已停用），手机这次已正常开机。")
                    else tr("上次开机没有完成（卡在开机画面 45 秒以上，或系统进程反复重启），MicMask 模块已自动关闭「系统权限」和「进程内供音」，手机这次已正常开机。")) +
                    tr("\n\n时间：{0}\n原因猜测：{1}\n\n建议先导出日志反馈，再逐项恢复：每次只恢复一项并重启，能正常开机再恢复另一项。恢复后如果再开机失败，模块会再次自动关闭。恢复需要 ROOT 授权，重启手机后生效。", r.time.ifEmpty { "-" }, why),
                    fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("导出日志反馈"), onClick = { vm.dismissModuleRescue(); openSub("logs") }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("只恢复系统权限"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.PRIV) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("只恢复进程内供音"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.ZYG) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("全部恢复"), onClick = { vm.restoreModule(com.taocrypt.micmask.inject.ModuleRescueInfo.Kind.ALL) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("保持关闭"), onClick = { vm.dismissModuleRescue() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // alpha.32：装的是第三方 Shizuku 兼容版，它启动注入进程后会立即退出（自启也不行）
        if (st.shizukuCompatAsk) {
            WindowDialog(show = true, title = tr("当前 Shizuku 不是官方版"), onDismissRequest = { vm.dismissShizukuCompat() }) {
                Text(tr("这台手机装的是第三方 Shizuku 兼容版，不是 RikkaApps 的官方 Shizuku。它启动 MicMask 的注入进程后会立即退出（日志里是「ClassNotFoundException: moe.shizuku.api.BinderContainer」），MicMask 换用自启方式也没有成功，反复点开始不会好。\n\n解决办法：卸载这个兼容版，安装官方 Shizuku（RikkaApps 出品，从 GitHub 或 Google Play 下载），启动后回到 MicMask 重新授权。\n\n已记住这个结果：之后在 Shizuku 模式下点开始会直接显示这条说明，不再启动注入。换装官方 Shizuku 后重新授权、切换运行模式、升级 App 或在「设置 → 其他 → 重置换源」后会重新检测。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissShizukuCompat() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("查看说明"), onClick = {
                    vm.dismissShizukuCompat()
                    manualJump = Md.slug(com.taocrypt.micmask.inject.ShizukuCompatGate.MANUAL_HEADING)
                    openSub("manual")
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // latency-help：「延迟太高？」自检弹窗（状态行按钮 / 反馈分流打开）
        LatencyHelpDialog(vm, st, openLink = { goHome(); PageJump.go(1) }, openMv2 = { openSub("mv2extract") })
        // 「试试 MeanVC2」：跳到「提取音色」页后弹 MeanVC2 与 RVC 对比
        Mv2CompareDialog()
        // dl-net-hint：下载慢 / 中断网络说明；「打开模型仓库设置」= 设置栏并展开「模型仓库」
        // round5：MeanVC2 下载失败时的「手动导入」（编码器先走许可 / 本人同意弹窗）
        // 用户 12-16 23:37：「还缺基础模型」「MeanVC2 实时套装不完整」点手动导入却没选文件 → 再弹「没有想导入的模型？」指向资源下载页
        var baseNoPick by remember { mutableStateOf("") }
        val mv2Picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) vm.mv2ImportFiles(uris) else baseNoPick = com.taocrypt.micmask.repo.ResourcePage.MV2_BASE
        }
        if (baseNoPick.isNotEmpty()) NoPickDialog(tr("没有想导入的模型？"), baseNoPick) { baseNoPick = "" }
        var mv2ConsentAsk by remember { mutableStateOf(false) }
        // 用户 12-16 23:36：「还缺基础模型」弹窗加「手动导入」（直接选 HuBERT / RMVPE 等文件，可多选）
        val basePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importModelFiles(uris) else baseNoPick = com.taocrypt.micmask.repo.ResourcePage.RVC_BASE }
        DownloadNetHintDialog(openRepo = {
            ctx.getSharedPreferences("ui", 0).edit().putBoolean("fold_repo", false).apply()
            SettingsJump.go("repo"); goHome(); PageJump.go(3)
        }, manualImport = { kind ->
            if (kind == com.taocrypt.micmask.repo.DownloadNetHint.IMPORT_MV2_SPEAKER && !vm.mvxConsented()) mv2ConsentAsk = true
            else mv2Picker.launch(arrayOf("*/*"))
        })
        if (vm.shizukuMissing.value) {
            WindowDialog(show = true, title = tr("没有安装 Shizuku"), onDismissRequest = { vm.shizukuMissing.value = false }) {
                Text(tr("Shizuku 注入模式需要先安装 Shizuku 并启动它的服务。可以在官网资源下载页下载 Shizuku，安装、启动后回到这里再点「授权 Shizuku」。已 Root 的手机也可以改用 Root 模式。"), fontSize = 14.sp)
                TextButton(tr("打开资源下载页"), onClick = {
                    vm.shizukuMissing.value = false
                    runCatching { com.taocrypt.micmask.L.i("Shizuku 未安装：打开资源下载页 shizuku") }
                    openUrl(ctx, com.taocrypt.micmask.repo.ResourcePage.url(com.taocrypt.micmask.repo.ResourcePage.SHIZUKU))
                }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp), colors = ButtonDefaults.textButtonColorsPrimary())
                TextButton(tr("知道了"), onClick = { vm.shizukuMissing.value = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (mv2ConsentAsk) Mv2EncoderDialog(vm, vm.mvxEncoderReady(), onDismiss = { mv2ConsentAsk = false }, onImport = { mv2Picker.launch(arrayOf("*/*")) })
        // test19：各「从文件导入」入口选了无效文件 → 统一弹窗说明原因（机架 / 皮肤 / 预设 / JamesDSP 预设 / 脚本 / 伴奏 / 音效）
        st.importFail?.let { (t, r) -> ImportFailDialog(t, r) { vm.dismissImportFail() } }
        if (st.monSpeakerAsk) {
            WindowDialog(show = true, title = tr("外放时打开耳返？"), onDismissRequest = { vm.monSpeakerDone(false) }) {
                Text(tr("现在没有戴耳机。耳返会从扬声器放出变声后的声音，再被麦克风收进去，容易啸叫或产生回音，对方也会听到。建议先戴耳机。"), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { vm.monSpeakerDone(false) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("仍然打开"), onClick = { vm.monSpeakerDone(true) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        // alpha.11：声纹音色开始变声前发现 MeanVC2 实时套装不全
        if (st.mv2MissDialog.isNotEmpty() && !st.importing) {
            WindowDialog(show = true, title = tr("MeanVC2 实时套装不完整"), onDismissRequest = { vm.dismissMv2Miss() }) {
                Text(redArg(tr("当前选的是声纹音色，需要 MeanVC2 实时套装（约 74 MB）。这台手机上还缺：{0}\n\n可以从模型仓库下载（已下好的部分会保留），也可以去官网资源下载页下载「MeanVC2 基础模型」后手动导入（zip 或模型文件都行）。", RED_MARK), st.mv2MissDialog.joinToString("、")), fontSize = 14.sp)
                // alpha.12：下载改为跳到「提取音色」页再开始（进度显示在该页步骤行）；手动导入放资源页按钮下面
                top.yukonga.miuix.kmp.basic.TextButton(tr("从模型仓库下载"), onClick = { vm.dismissMv2Miss(); openSub("mv2extract"); vm.mv2ModelDownload() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                ResourcePageButtons(listOf(com.taocrypt.micmask.repo.ResourcePage.MV2_BASE), top = 8.dp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("手动导入"), onClick = { vm.dismissMv2Miss(); mv2Picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissMv2Miss() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.baseMissDialog && !st.importing) {
            WindowDialog(show = true, title = tr("还缺基础模型"), onDismissRequest = { vm.dismissBaseDialog() }) {
                // 用户 12-16 23:59：写明具体缺哪个
                val baseMiss = remember(st.baseMissDialog, st.modelItems) { vm.baseMissingFiles() }
                Text(redArg(tr("RVC 音色要用到基础模型 HuBERT 和 RMVPE，这台手机上还缺：{0}\n\n请先到「设置 → 模型仓库」添加官方模型仓库，然后在 AI 变声页下载任意一个音色，基础模型会一起下好。之后你导入的音色就能用了。", RED_MARK),
                    baseMiss.joinToString("、").ifEmpty { "HuBERT、RMVPE" }), fontSize = 14.sp)
                // round6：也可以手动下载基础模型后导入（round8：改为官网资源下载页 #rvc-base，自动滚动高亮）
                Text(tr("也可以去官网资源下载页下载「RVC 基础模型」（HuBERT、RMVPE 等），下好后点「手动导入」选这些文件（可多选）。"), fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp))
                ResourcePageButtons(listOf(com.taocrypt.micmask.repo.ResourcePage.RVC_BASE), top = 12.dp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("手动导入"), onClick = {
                    runCatching { com.taocrypt.micmask.L.i("还缺基础模型弹窗：手动导入") }
                    vm.dismissBaseDialog(); basePicker.launch(arrayOf("*/*"))
                }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissBaseDialog() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
            }
        }
        // 音色独立配置：导入包带的配置与本机已有的不同，问覆盖还是保留
        st.vcfgImportAsk.firstOrNull()?.takeIf { !st.importing }?.let { vid ->
            WindowDialog(show = true, title = tr("导入的音色带有配置"), onDismissRequest = { vm.vcfgImportAnswer(vid, false) }) {
                Text(tr("「{0}」在本机已有单独配置。用导入包里的配置覆盖本机，还是保留本机的？", vm.voiceLabel(vid)), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("覆盖"), onClick = { vm.vcfgImportAnswer(vid, true) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
                top.yukonga.miuix.kmp.basic.TextButton(tr("保留本机"), onClick = { vm.vcfgImportAnswer(vid, false) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        if (st.importing && st.importTotal > 0) {
            WindowDialog(show = true, title = tr("正在导入模型"), summary = "${st.importDone}/${st.importTotal}  ${st.importName}") {
                LinearProgressIndicator(progress = st.importDone.toFloat() / st.importTotal.coerceAtLeast(1))
            }
        }
        // 首启同意弹窗：等导入弹窗、更新弹窗都结束再弹（启动后稍等一下，让启动时的更新检查先出结果）
        val updShow by com.taocrypt.micmask.update.Updater.dialog.collectAsStateWithLifecycle()
        val updForced by com.taocrypt.micmask.update.Updater.forced.collectAsStateWithLifecycle()
        val updNotice by com.taocrypt.micmask.update.Updater.notice.collectAsStateWithLifecycle()
        var consentNeed by remember { mutableStateOf(com.taocrypt.micmask.BeaconHub.consentNeeded(ctx)) }
        var settled by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(1500); settled = true }
        val otherDialog = st.importing || updShow || updForced != null || updNotice
        // 阻断公告（停服维护）优先于同意弹窗与其他公告；变声中不打断，停止后再弹（期间不能开始新的变声，见 MainViewModel.toggleLive）
        val blockShown = BeaconBlockDialog(blocked = !settled || otherDialog || st.liveOn)
        BeaconConsentDialog(show = consentNeed && settled && !otherDialog && !blockShown) { consentNeed = false }
        // dialog 公告：同意之后、变声中不弹
        BeaconNoticeDialogs(blocked = !settled || consentNeed || otherDialog || st.liveOn || blockShown)
    }
    }
}

private val tabSpring = spring<Float>(dampingRatio = 0.86f, stiffness = 260f)

private data class Tab(val title: String, val icon: ImageVector)
// 2.1.1-alpha.11：原第 2 栏「效果」（虚拟声卡页）并入「变声」页第 3 段，空出的第 2 栏改为「传音」
private val Tabs get() = listOf(Tab(tr("变声"), MiuixIcons.Mic), Tab(tr("传音"), MiuixIcons.Link), Tab(tr("语音"), MiuixIcons.Music), Tab(tr("设置"), MiuixIcons.Settings))
private val TabTitles get() = listOf(tr("变声"), tr("传音"), tr("语音"), tr("设置"))

/** 请求主页切到某一页（[page]：0 变声 1 传音 2 语音（音效包）3 设置），请求号递增 */
/**
 * 用户 12-16 23:15：「打开模型仓库设置」→ 设置栏自动滚到「模型仓库」、展开并高亮一下。
 * [go] 记目标并递增 [req]；设置栏列表处理完把 [done] 设为 req；[flash] 非空时对应分组闪一下背景。
 */
/** 用户 12-17 00:43：缺的模型名标红 */
private const val RED_MARK = "\u0001"

/** [full] = tr(zh, RED_MARK)；把 RED_MARK 处换成 [arg] 并标 error 色加粗（译文里没有占位时追加在末尾不标色） */
@Composable
private fun redArg(full: String, arg: String): androidx.compose.ui.text.AnnotatedString {
    val red = MiuixTheme.colorScheme.error
    return androidx.compose.ui.text.buildAnnotatedString {
        val k = full.indexOf(RED_MARK)
        if (k < 0) { append(full); return@buildAnnotatedString }
        append(full.substring(0, k))
        withStyle(androidx.compose.ui.text.SpanStyle(color = red, fontWeight = FontWeight.SemiBold)) { append(arg) }
        append(full.substring(k + RED_MARK.length))
    }
}

internal object SettingsJump {
    val req = androidx.compose.runtime.mutableIntStateOf(0)
    var done = 0
    var target = ""
    val flash = androidx.compose.runtime.mutableStateOf("")
    fun go(t: String) { target = t; req.intValue++ }
}

/** 用户 12-17 00:58：「已获取 N 个音色」的「去查看」跳到变声 › AI 变声后，自动滚到「模型仓库」标题并高亮 */
internal object VoiceJump {
    val req = androidx.compose.runtime.mutableIntStateOf(0)
    var done = 0
    val flash = androidx.compose.runtime.mutableStateOf(false)
    fun go() { req.intValue++ }
}

internal object PageJump {
    val req = androidx.compose.runtime.mutableIntStateOf(0)
    @Volatile var page = 0
    var done = 0
    fun go(p: Int) { page = p; req.intValue++ }
}

@Composable
private fun MainTabs(vm: MainViewModel, st: UiState, ui: UiPrefs, page0: Int, onPage: (Int) -> Unit, open: (String) -> Unit) {
    val pager = rememberPagerState(initialPage = page0.coerceIn(0, Tabs.size - 1)) { Tabs.size }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { onPage(it) } }
    // 模型仓库试听：离开「变声 › AI 变声」页（翻到别的栏、切到普通变声 / 声卡、进子页面、App 退到后台）就停
    LaunchedEffect(pager.currentPage, st.voiceTab) { if (pager.currentPage != 0 || st.voiceTab != 0) vm.stopVoicePreview() }
    val vpLife = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(vpLife) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) vm.stopVoicePreview() }
        vpLife.lifecycle.addObserver(obs)
        onDispose { vpLife.lifecycle.removeObserver(obs); vm.stopVoicePreview() }
    }
    // 外部请求切页（第 6 轮：分享音频导入音效包后跳到音效包页）
    val jump = PageJump.req.intValue
    LaunchedEffect(jump) { if (jump > PageJump.done) { PageJump.done = jump; pager.animateScrollToPage(PageJump.page.coerceIn(0, Tabs.size - 1), animationSpec = tabSpring) } }
    val scope = rememberCoroutineScope()
    // after-211：底栏双击当前页 → 滚回顶部，并把本页临时展开的内容恢复成默认（重建本页列表；记在设置里的折叠分组保持用户选择）
    val topReq = remember { androidx.compose.runtime.mutableStateListOf(*Array(Tabs.size) { 0 }) }
    val resetGen = remember { androidx.compose.runtime.mutableStateListOf(*Array(Tabs.size) { 0 }) }
    val lastTap = remember { longArrayOf(0L, -1L) }  // [时间, 页]
    val tabTap: (Int) -> Unit = { i ->
        val now = android.os.SystemClock.uptimeMillis()
        if (i == pager.currentPage && lastTap[1] == i.toLong() && now - lastTap[0] < 400L) { topReq[i]++; lastTap[0] = 0L }
        else { lastTap[0] = now; lastTap[1] = i.toLong(); if (i != pager.targetPage) scope.launch { pager.animateScrollToPage(i, animationSpec = tabSpring) } }
    }
    // 底栏三种形态：宽屏侧栏（外观开了「宽屏侧栏」且屏幕够宽）/ 柔光玻璃（haze，全版本；液态玻璃不可用时自动回退到它）/ 液态玻璃（miuix-blur，Android 13+）
    val chrome = LocalChrome.current
    val wide = chrome.rail && isWideScreen()
    val soft = !wide && chrome.useSoftGlass
    val floating = !wide && !soft          // 液态玻璃悬浮底栏
    val surface = MiuixTheme.colorScheme.surface
    val backdrop = rememberLayerBackdrop { drawRect(surface); drawContent() }
    val navHaze = rememberHazeState()
    // uiround2：省电模式关模糊时，底栏 / 侧栏 / 顶栏 / 下拉面板都不接 haze（退回半透明纯色）
    val blur = !chrome.blurOff
    val navItems = Tabs.map { ChromeNavItem(it.icon, it.title) }
    Scaffold(
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
    ) { _ ->
        Box(Modifier.fillMaxSize().yieldEdgeToSystemBack()) {
            HorizontalPager(pager, Modifier.fillMaxSize()
                .then(if (wide) Modifier.padding(start = ChromeNavDefaults.RailReserved) else Modifier)
                .then(if (floating) Modifier.layerBackdrop(backdrop) else Modifier)
                .then(if (!floating && blur) Modifier.hazeSource(navHaze) else Modifier),
                beyondViewportPageCount = 1) { page ->
                val sb = MiuixScrollBehavior()
                val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                val pageHaze = rememberHazeState()
                Scaffold(modifier = Modifier.graphicsLayer {
                        // 翻页时：离开的页轻微缩小、变淡，进来的页反向，减少「硬切」感
                        val off = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                        alpha = 1f - off * 0.35f
                        val sc = 1f - off * 0.06f
                        scaleX = sc; scaleY = sc
                    }, topBar = {
                        if (chrome.topBar) ChromeTopBar(title = TabTitles[page], hazeState = if (blur) pageHaze else null, scrollBehavior = sb, large = true,
                            contentScrolled = { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 })
                        else TopAppBar(title = TabTitles[page], scrollBehavior = sb)
                    },
                    contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0)) { pad ->
                    val bottom = if (wide) 24.dp else 100.dp
                    val req = topReq[page]
                    val done = remember { intArrayOf(req) }
                    LaunchedEffect(req) {
                        if (req != done[0]) { done[0] = req; listState.animateScrollToItem(0); resetGen[page]++ }
                    }
                    if (page == 0) {
                        val vj = VoiceJump.req.intValue
                        LaunchedEffect(vj) {
                            if (vj == VoiceJump.done) return@LaunchedEffect
                            VoiceJump.done = vj
                            kotlinx.coroutines.withTimeoutOrNull(1500) { snapshotFlow { pager.currentPage == 0 && !pager.isScrollInProgress }.first { it } }
                            kotlinx.coroutines.delay(150)
                            // 列表项数随音色多少变化，没有固定下标：按 key 找「模型仓库」标题，看不到就一屏屏往下滚（最多 40 次）
                            var found = false
                            for (i in 0 until 40) {
                                val hit = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "repo_title" }
                                if (hit != null) { runCatching { listState.animateScrollToItem(hit.index) }; found = true; break }
                                if (!listState.canScrollForward) break
                                val vp = listState.layoutInfo.viewportSize.height
                                runCatching { listState.scrollBy(vp * 0.8f) }
                                kotlinx.coroutines.delay(16)
                            }
                            runCatching { com.taocrypt.micmask.L.i("AI 变声：定位到模型仓库 found=$found") }
                            if (found) VoiceJump.flash.value = true
                        }
                    }
                    if (page == 3) {
                        val jr = SettingsJump.req.intValue
                        LaunchedEffect(jr) {
                            if (jr == SettingsJump.done) return@LaunchedEffect
                            SettingsJump.done = jr
                            val t = SettingsJump.target
                            val idx = SETTINGS_INDEX[t] ?: return@LaunchedEffect
                            // 等翻到设置栏（最多 1.5 s），再滚到分组顶部并高亮
                            kotlinx.coroutines.withTimeoutOrNull(1500) { snapshotFlow { pager.currentPage == 3 && !pager.isScrollInProgress }.first { it } }
                            kotlinx.coroutines.delay(120)
                            runCatching { listState.animateScrollToItem(idx) }
                            SettingsJump.flash.value = t
                            runCatching { com.taocrypt.micmask.L.i("设置栏：定位到 $t") }
                        }
                    }
                    CompositionLocalProvider(LocalChromeHaze provides (if (!blur) null else if (chrome.topBar) pageHaze else if (!floating) navHaze else null)) {
                    androidx.compose.runtime.key(resetGen[page]) {
                    LazyColumn(
                        Modifier.fillMaxSize()
                            .then(if (chrome.topBar && blur) Modifier.hazeSource(pageHaze) else Modifier)
                            .overScrollVertical().nestedScroll(sb.nestedScrollConnection),
                        state = listState,
                        contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = bottom),
                    ) {
                        when (page) {
                            0 -> voicePage(vm, st, open)
                            1 -> linkPage(vm, st)
                            2 -> soundBoardPage(vm, st, open)
                            else -> settingsPage(vm, st, open)
                        }
                    }
                    }
                    }
                }
            }
            if (wide) {
                SoftGlassRail(
                    items = navItems,
                    selectedIndex = { pager.targetPage },
                    onClick = { i -> tabTap(i) },
                    hazeState = if (blur) navHaze else null,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = ChromeNavDefaults.RailMargin),
                )
            } else if (soft) {
                SoftGlassBottomBar(
                    items = navItems,
                    selectedIndex = { pager.targetPage },
                    onClick = { i -> tabTap(i) },
                    hazeState = if (blur) navHaze else null,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp)
                        .padding(horizontal = 24.dp),
                )
            } else {
                FloatingBottomBar(
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp)
                        .clickable(remember { MutableInteractionSource() }, null) {},
                    // 用 targetPage：跨两页切换时 currentPage 会经过中间页，玻璃条拿到中间页会回调 onSelected 把翻页截停在中间
                    selectedIndex = { pager.targetPage },
                    onSelected = { i -> if (i != pager.targetPage) scope.launch { pager.animateScrollToPage(i, animationSpec = tabSpring) } },
                    backdrop = backdrop,
                    onReselect = { tabTap(pager.targetPage) },
                    tabsCount = Tabs.size,
                    // uiround2：去掉「高斯模糊」选项，液态玻璃固定用透镜折射
                    isBlurEnabled = true,
                    isGaussianBlurEnabled = false,
                ) {
                    Tabs.forEachIndexed { i, t ->
                        FloatingBottomBarItem(onClick = { tabTap(i) },
                            modifier = Modifier.defaultMinSize(minWidth = 72.dp)) {
                            Icon(t.icon, t.title, tint = MiuixTheme.colorScheme.onSurface)
                            Text(t.title, fontSize = 11.sp, lineHeight = 14.sp, color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
                        }
                    }
                }
            }
        }
    }
    // AI/音调页 LiveCard 共用 ui 状态，无需额外处理
}

/**
 * 二级页外框。外观里开了「模糊顶栏」时：透明顶栏 + 滚动后淡入的渐进模糊底带 + 圆形玻璃返回按钮；
 * [underScroll] 的页面内容一直延伸到顶栏下面（页内滚动列首放 ChromeTopSpacer 让出顶栏高度），模糊才看得到内容。
 */
@Composable
private fun SubPage(title: String, onBack: () -> Unit, underScroll: Boolean = false, content: @Composable () -> Unit) {
    if (!LocalChrome.current.topBar) {
        Scaffold(topBar = {
            SmallTopAppBar(title = title, navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp)) { Icon(MiuixIcons.Back, tr("返回")) }
            })
        }) { pad -> Box(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) { content() } }
        return
    }
    val haze0 = rememberHazeState()
    val haze = if (LocalChrome.current.blurOff) null else haze0
    // 子页内容的滚动由各页自己持有；这里在外层累计子级实际滚掉的距离，判断内容是否已离开顶部
    var scrolledPx by remember { mutableFloatStateOf(0f) }
    val watch = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
                scrolledPx = (scrolledPx + consumed.y).coerceAtMost(0f)
                if (available.y > 0f) scrolledPx = 0f   // 已顶到头还在往下拉 = 回到了顶部
                return Offset.Zero
            }
        }
    }
    Scaffold(topBar = {
        ChromeTopBar(title = title, hazeState = haze, scrollBehavior = null, large = false,
            contentScrolled = { scrolledPx < -1f }, onBack = onBack)
    }) { pad ->
        CompositionLocalProvider(LocalChromeHaze provides haze,
            LocalChromeTopInset provides (if (underScroll) pad.calculateTopPadding() else 0.dp)) {
            Box(Modifier.then(if (underScroll) Modifier else Modifier.padding(top = pad.calculateTopPadding())).fillMaxSize()
                .then(if (haze != null) Modifier.hazeSource(haze) else Modifier).nestedScroll(watch)) { content() }
        }
    }
}

private val PagePad = PaddingValues(horizontal = 12.dp)
private val Summary @Composable get() = MiuixTheme.colorScheme.onSurfaceVariantSummary

// ------------------------------------------------------------------ 主控卡（三栏共用）

/** mode: 0=AI 1=音调 2=声卡（声卡暂复用变调链路，效果器下一版接入） */
@Composable
private fun HeroCard(vm: MainViewModel, st: UiState, mode: Int) {
    val ai = mode == 0
    val mine = st.liveOn && st.liveMode == mode
    val otherMode = st.liveOn && !mine
    val primary = MiuixTheme.colorScheme.primary
    val onPrimary = MiuixTheme.colorScheme.onPrimary
    val cSpec = tween<androidx.compose.ui.graphics.Color>(420)
    val c1 by animateColorAsState(if (mine) primary else MiuixTheme.colorScheme.surfaceContainer, cSpec, label = "c1")
    val c2 by animateColorAsState(if (mine) primary.copy(alpha = 0.65f) else MiuixTheme.colorScheme.surfaceContainer, cSpec, label = "c2")
    val bg = Brush.linearGradient(listOf(c1, c2))
    val fg by animateColorAsState(if (mine) onPrimary else MiuixTheme.colorScheme.onSurface, cSpec, label = "fg")
    val fg2 by animateColorAsState(if (mine) onPrimary.copy(alpha = 0.8f) else Summary, cSpec, label = "fg2")
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 12.dp).animateContentSize(), insideMargin = PaddingValues(0.dp)) {
        Column(Modifier.background(bg).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(if (mine) onPrimary.copy(alpha = 0.2f) else primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center) {
                    Icon(listOf(MiuixIcons.Mic, MiuixIcons.Tune, MiuixIcons.Music)[mode], null, tint = if (mine) onPrimary else primary)
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(when { mine -> tr("正在变声"); otherMode -> tr("另一模式运行中"); else -> tr("未运行") },
                        fontWeight = FontWeight.Bold, fontSize = 20.sp, color = fg)
                    val target = vm.whitelist()
                    Text(if (st.speakerMode) tr("外放模式 · 扬声器播放，对方也会听到原声") else if (vm.scopeAuto()) tr("自动识别录音应用 · {0}", if (st.liveAec) tr("通话录音") else tr("原始麦克风")) else if (target.isEmpty()) tr("未选目标应用 · 仅本机试听") else tr("目标 {0} 个应用 · {1}", target.size, if (st.liveAec) tr("通话录音") else tr("原始麦克风")),
                        fontSize = 13.sp, color = fg2)
                }
            }
            if (ai) Text(tr("音色 {0}", if (st.liveVoice.isEmpty()) tr("未安装") else vm.voiceLabel(st.liveVoice)) +
                (if (st.voicePending.isNotEmpty()) " · " + tr("正在切换到 {0}…", vm.voiceLabel(st.voicePending))
                 else if (st.liveBench.isNotEmpty()) " · ${st.liveBench}" else ""), fontSize = 13.sp, color = fg2, maxLines = 2)
            // rt-overload：NPU 声码器校验在灰区没通过（摘要里带「NPU 校验 … 未过」）时单独提示一行
            if (ai && st.voicePending.isEmpty() && st.liveBench.contains("NPU 校验")) Text(
                if (st.liveBench.contains("音质可能下降")) tr("该音色的 NPU 声码器校验未通过，已改用 CPU 整图声码器，音质可能下降。可以在「高级」里把声码器设为 NEON fp16 试试")
                else tr("该音色的 NPU 声码器校验未通过，已改用 NEON fp16 声码器（CPU 负载更高）。若出现卡顿，把档位改成省电"),
                fontSize = 12.sp, color = fg2)
            if (otherMode) Text(tr("{0} 正在运行，先回到那一页停止，再在这里开始。", listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡")).getOrElse(st.liveMode) { "" }),
                fontSize = 12.sp, color = fg2)
            if (st.speakerMode && !st.liveOn && mode < 2) {
                Text(tr("普通模式（录播）：按住下方按钮录一句，松手自动转换并从扬声器播放；悬浮窗里也能按住录音。"),
                    fontSize = 12.sp, color = fg2)
                TextButton(tr("授权 Shizuku（切换到实时变声）"), onClick = { vm.setNormalMode(false) }, modifier = Modifier.fillMaxWidth())
                return@Column
            }
            if (mine && st.livePerf.isNotEmpty()) {
                // 性能状态行：点一下展开各阶段耗时（借鉴 mobile-rvc）
                var open by rememberSaveable { mutableStateOf(false) }
                // latency-help：关了「显示延迟数值」时显示「流畅 / 偏慢」，长按临时显示数字 5 秒
                var peek by remember { mutableStateOf(false) }
                LaunchedEffect(peek) { if (peek) { kotlinx.coroutines.delay(5000); peek = false } }
                val fluent = st.livePerfFluent
                val perfText = if (!st.showLatNum && !peek && fluent != null) (if (fluent) tr("流畅") else tr("偏慢")) else st.livePerf
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .pointerInput(Unit) { detectTapGestures(onTap = { open = !open }, onLongPress = { peek = true }) }.padding(vertical = 2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // uiround3：uiround2 改成「文字 weight(fill=false) + 箭头 + Spacer weight」后两个权重平分剩余宽度，文字只拿到一半而折成两行。
                        // 改为文字与箭头放进同一个占满剩余宽度的 Row：文字单行（放不下省略），箭头固定 16dp 紧跟文字末尾
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(perfText, Modifier.weight(1f, fill = false), fontSize = 13.sp, color = fg, fontWeight = FontWeight.Medium,
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            FoldArrow(open, fg, Modifier.padding(start = 2.dp), size = 16.dp)
                        }
                        Text(tr("延迟太高？"), fontSize = 12.sp, color = fg2, maxLines = 1,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { LatencyHelpUi.open() }.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    val warn = st.liveMsg.lines().filter { it.startsWith("⚠") }
                    warn.forEach { Text(it, fontSize = 12.sp, color = fg2) }
                    FoldContent(open) {
                        Text(st.livePerfDetail, fontSize = 12.sp, color = fg2)
                        Text(st.liveMsg.lines().first(), fontSize = 11.sp, color = fg2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else if (st.liveMsg.isNotEmpty() && (mine || !st.liveOn)) Text(st.liveMsg, fontSize = 12.sp, color = fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Button(
                onClick = { vm.startMode(mode) },
                enabled = !otherMode && !st.liveBenching,
                modifier = Modifier.fillMaxWidth(),
                colors = if (mine) ButtonDefaults.buttonColors(color = onPrimary) else ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(if (mine) tr("停止") else tr("开始"), fontWeight = FontWeight.SemiBold, color = if (mine) primary else onPrimary)
            }
        }
    }
    if (st.speakerMode && !st.liveOn && mode < 2) { ClipRecorder(vm, st, mode); return }
    // 按住录制预览（松手回放，上滑取消）
    HoldToRecord(vm, st, enabled = mine)
}

/** 录播（外放模式）：按住录音，松手转换；上滑取消 */
@Composable
private fun ClipRecorder(vm: MainViewModel, st: UiState, mode: Int) {
    val ctx = LocalContext.current
    val primary = MiuixTheme.colorScheme.primary
    var cancel by remember { mutableStateOf(false) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Toast.makeText(ctx, tr("需要麦克风权限才能录音"), Toast.LENGTH_LONG).show()
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cancelPx = with(density) { 72.dp.toPx() }
    val enabled = !st.clipBusy
    val rec = st.recording
    val bgc by animateColorAsState(when { !enabled -> MiuixTheme.colorScheme.surfaceContainer; cancel -> Color(0xFFE5484D)
        rec -> primary; else -> primary.copy(alpha = 0.12f) }, label = "clipc")
    val fgc = if (rec || cancel) MiuixTheme.colorScheme.onPrimary else if (enabled) primary else Summary
    Box(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp).height(64.dp)
        .clip(RoundedCornerShape(32.dp)).background(bgc)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                if (!vm.hasMicPermission()) { perm.launch(android.Manifest.permission.RECORD_AUDIO); return@awaitEachGesture }
                cancel = false; vm.clipStart()
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    cancel = (down.position.y - c.position.y) > cancelPx
                    if (!c.pressed) break
                    c.consume()
                }
                if (cancel) vm.clipCancel() else vm.clipStop(mode)
                cancel = false
            }
        }, contentAlignment = Alignment.Center) {
        Text(when {
            st.clipBusy -> "${st.clipStage} ${(st.clipProgress * 100).roundToInt()}%"
            cancel -> tr("松开取消")
            rec -> tr("录音中 %d:%02d · 松手转换，上滑取消").format(st.recElapsedMs / 60000, st.recElapsedMs / 1000 % 60)
            else -> tr("按住 录一句")
        }, color = fgc, fontWeight = FontWeight.SemiBold)
    }
    if (st.clipBusy) LinearProgressIndicator(progress = st.clipProgress, modifier = Modifier.padding(PagePad).padding(bottom = 12.dp))
}

@Composable
private fun HoldToRecord(vm: MainViewModel, st: UiState, enabled: Boolean) {
    val primary = MiuixTheme.colorScheme.primary
    var pressed by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cancelPx = with(density) { 72.dp.toPx() }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.96f else 1f, label = "hold")
    val bgc by animateColorAsState(when { !enabled -> MiuixTheme.colorScheme.surfaceContainer; cancel -> androidx.compose.ui.graphics.Color(0xFFE5484D)
        pressed -> primary; else -> primary.copy(alpha = 0.12f) }, label = "holdc")
    val fgc = if (pressed || cancel) MiuixTheme.colorScheme.onPrimary else if (enabled) primary else Summary
    Box(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 12.dp).height(56.dp).graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(28.dp)).background(bgc)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                pressed = true; cancel = false; vm.holdPreview(true)
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    cancel = (down.position.y - c.position.y) > cancelPx
                    if (!c.pressed) break
                    c.consume()
                }
                vm.holdPreview(false, cancel); pressed = false; cancel = false
            }
        }, contentAlignment = Alignment.Center) {
        Text(when { !enabled -> tr("开始变声后可按住录制预览"); cancel -> tr("松开取消"); pressed -> tr("录制中 {0}s · 松手回放，上滑取消", st.previewLeft)
            st.previewPhase == 2 -> tr("转换中…"); st.previewPhase == 3 -> tr("播放中 {0}s · 按住重录", st.previewLeft); else -> tr("按住 录制预览") },
            color = fgc, fontWeight = FontWeight.SemiBold)
    }
}

// ------------------------------------------------------------------ 卡片网格 / 列表

internal class Tile(val text: String, val sel: Boolean, val accent: Boolean = false, val sub: String? = null,
                    val onLong: (() -> Unit)? = null, val action: (@Composable () -> Unit)? = null, val onClick: () -> Unit)

/** 标题 + 网格/列表切换（全局记忆） */
@Composable
private fun SectionHead(title: String, vm: MainViewModel, st: UiState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SmallTitle(title, Modifier.weight(1f))
        Text(if (st.gridLayout) tr("▦ 网格") else tr("☰ 列表"), Modifier.padding(end = 24.dp).clip(RoundedCornerShape(10.dp))
            .clickable { vm.setGridLayout(!st.gridLayout) }.padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
    }
}

@Composable
private fun TileCell(t: Tile, grid: Boolean, modifier: Modifier) {
    val primary = MiuixTheme.colorScheme.primary
    val bg by animateColorAsState(if (t.sel) primary else MiuixTheme.colorScheme.secondaryContainer, label = "tile")
    val fg = if (t.sel) MiuixTheme.colorScheme.onPrimary else if (t.accent) primary else MiuixTheme.colorScheme.onSecondaryContainer
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(bg)
        .pointerInput(t.text, t.onLong, t.onClick) { detectTapGestures(onTap = { t.onClick() }, onLongPress = { t.onLong?.invoke() }) }) {
        if (grid) Column(Modifier.fillMaxWidth().defaultMinSize(minHeight = 64.dp).padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(t.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (t.sub != null) Text(t.sub, fontSize = 11.sp, color = fg.copy(alpha = 0.7f), maxLines = 1)
            if (t.action != null) { Spacer(Modifier.height(4.dp)); t.action.invoke() }
        } else Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.sub != null) Text(t.sub, fontSize = 12.sp, color = fg.copy(alpha = 0.7f))
            }
            t.action?.invoke()
        }
    }
}

/** 默认多行多列卡片（3 列）；列表模式一行一个 */
@Composable
private fun TileGroup(tiles: List<Tile>, grid: Boolean, cols: Int = 3) {
    Column(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 4.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (grid) tiles.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t -> TileCell(t, true, Modifier.weight(1f)) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        } else tiles.forEach { t -> TileCell(t, false, Modifier.fillMaxWidth()) }
    }
}

// ------------------------------------------------------------------ 预设行（内置 + 自存 + 保存/导入）

@Composable
private fun PresetBar(vm: MainViewModel, st: UiState, mode: Int, builtins: List<String>, onBuiltin: (Int) -> Unit) {
    val selected = if (mode == 2) st.fxCardPreset else st.fxPreset
    val mine = st.userPresets[mode].orEmpty()
    var saving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<com.taocrypt.micmask.UserPreset?>(null) }
    var shareAsk by remember { mutableStateOf<com.taocrypt.micmask.UserPreset?>(null) }
    // test11：「导入」分两种方式：剪贴板分享码 / 文件（含分享码的文本）
    var importing by remember { mutableStateOf(false) }
    val miss = rememberImportMiss()
    ImportMissDialog(miss)
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importPresetFromUri(u) else miss.value = if (mode == 2) tr("场景预设") else tr("预设") }
    if (importing) WindowDialog(show = true, title = tr("导入预设"), onDismissRequest = { importing = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(tr("从剪贴板导入"), onClick = { importing = false; vm.importPresetFromClipboard() }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
            TextButton(tr("从文件导入（.mvscp）"), onClick = { importing = false; filePicker.launch(arrayOf("text/plain", "application/zip", "application/octet-stream", "*/*")) }, modifier = Modifier.fillMaxWidth())
            TextButton(tr("取消"), onClick = { importing = false }, modifier = Modifier.fillMaxWidth())
        }
    }
    val primary = MiuixTheme.colorScheme.primary
    @Composable fun Chip(text: String, sel: Boolean, accent: Boolean = false, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
        val bg by animateColorAsState(if (sel) primary else MiuixTheme.colorScheme.secondaryContainer, label = "chip")
        Box(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).background(bg)
            .pointerInput(text, onLong) { detectTapGestures(onTap = { onClick() }, onLongPress = { onLong?.invoke() }) }
            .padding(horizontal = 16.dp, vertical = 9.dp)) {
            Text(text, fontSize = 14.sp, color = if (sel) MiuixTheme.colorScheme.onPrimary else if (accent) primary else MiuixTheme.colorScheme.onSecondaryContainer)
        }
    }
    val entries = buildList {
        builtins.forEachIndexed { i, n -> add(Tile(tr(n), selected == n) { onBuiltin(i) }) }
        mine.forEach { p -> add(Tile("★ " + p.name, selected == p.name, onLong = { menu = p }) { vm.applyUserPreset(p) }) }
        add(Tile(tr("保存"), false, accent = true) { saving = true })
        add(Tile(tr("导入"), false, accent = true) { importing = true })
    }
    TileGroup(entries, st.gridLayout)
    if (mine.isNotEmpty()) Text(tr("长按 ★ 预设可分享、重命名、删除"), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), fontSize = 11.sp, color = Summary)
    if (saving) {
        var text by remember { mutableStateOf(if (selected == "自定义" || selected in builtins) "" else selected) }
        WindowDialog(show = true, title = tr("保存为预设"), summary = tr("保存当前{0}参数", if (mode == 1) tr("音调和音色") else tr("全部旋钮推子")), onDismissRequest = { saving = false }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("预设名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { saving = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.saveCurrentPreset(mode, text); saving = false }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    // test12：引用了外部文件（kX 机架、Liveprog 脚本）的预设分享前问一句：打包成 .mvscp，还是只发文本码
    shareAsk?.let { p ->
        var pack by remember(p) { mutableStateOf(true) }
        val names = p.card?.files.orEmpty().joinToString("、") { it.name }
        WindowDialog(show = true, title = tr("分享预设"), summary = tr("这个预设引用了外部文件：{0}", names), onDismissRequest = { shareAsk = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("打包外部文件"), fontSize = 15.sp)
                        Text(if (pack) tr("生成 .mvscp 预设包（含外部文件与校验），对方导入即可用") else tr("只发文本分享码；对方没有这些文件时，导入后对应模块会被关闭"), fontSize = 12.sp, color = Summary)
                    }
                    Switch(checked = pack, onCheckedChange = { pack = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { shareAsk = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("分享"), onClick = { vm.sharePreset(p, pack); shareAsk = null }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    menu?.let { p ->
        var text by remember(p) { mutableStateOf(p.name) }
        WindowDialog(show = true, title = p.name, onDismissRequest = { menu = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(24) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("删除"), onClick = { vm.deleteUserPreset(mode, p.name); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("分享"), onClick = { if (p.card?.hasExternal == true) shareAsk = p else vm.sharePreset(p); menu = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameUserPreset(mode, p.name, text); menu = null }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 变声（AI / 音调 双模式）

private fun LazyListScope.voicePage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    if (com.taocrypt.micmask.BeaconHub.banners.isNotEmpty()) item(key = "beacon_banners") { BeaconBanners() }
    // 推荐位 banner：复用横幅样式，排在公告横幅之后，标题前自动打「推广」
    item(key = "slot_banner") { BeaconSlotBanner(st.liveOn) }
    item(key = "mode_switch") { ModeSwitch(vm, st) }
    when (st.voiceTab) { 0 -> aiPage(vm, st, open); 1 -> pitchPage(vm, st); else -> soundCardPage(vm, st) }
    item(key = "slot_home_bottom") { BeaconSlotCard("home_bottom", st.liveOn, Modifier.fillMaxWidth().padding(PagePad).padding(top = 12.dp)) }
}

@Composable
private fun ModeSwitch(vm: MainViewModel, st: UiState) {
    val primary = MiuixTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 4.dp)
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(4.dp)) {
        // 三段：英文按全称放不下，换成短写
        (if (com.taocrypt.micmask.I18n.english) listOf("AI", "Basic", "Sound Card") else listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡"))).forEachIndexed { i, n ->
            val sel = st.voiceTab == i
            val bg by animateColorAsState(if (sel) primary else androidx.compose.ui.graphics.Color.Transparent, tween(260), label = "seg$i")
            Box(Modifier.weight(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(bg)
                .clickable {
                    // after-211：点段只翻页，不再运行中直接切换模式（以前 AI↔普通/声卡 要停+重启，偶发被当成停止）；
                    // 另一模式运行中时该页提示「另一模式运行中」并灰掉开始按钮，正在运行的那段标题前加小圆点
                    if (st.voiceTab != i) vm.setVoiceTab(i)
                }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                val fgSeg = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (st.liveOn && st.liveMode == i) Box(Modifier.padding(end = 5.dp).size(6.dp).clip(CircleShape)
                        .background(if (sel) MiuixTheme.colorScheme.onPrimary else primary))
                    Text(n, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, softWrap = false, color = fgSeg)
                }
            }
        }
    }
}

@Composable
private fun GainBody(vm: MainViewModel, mode: Int, db: Float) {
            var input by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("音量增益"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                // 第 6 轮：−24 ~ +24 dB、0.5 dB；点数值可直接输入
                Text("${fmtSigned(db)} dB", color = Summary, modifier = Modifier.clickable { input = true })
                if (db != 0f) Text(tr("  重置"), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.clickable { vm.setGain(mode, 0f) })
            }
            Slider(value = db, onValueChange = { vm.setGain(mode, snapTo(it, 0.5f)) },
                valueRange = com.taocrypt.micmask.GAIN_MIN..com.taocrypt.micmask.GAIN_MAX)
            Text(tr("对方听着太小声就调高；声音发炸、破音就调低。开着变声也能实时调。高增益时输出由限幅器压住峰值，不会硬削波。点数值可直接输入。"), fontSize = 12.sp, color = Summary)
            if (input) NumberInputDialog(tr("音量增益"), "dB", db, com.taocrypt.micmask.GAIN_MIN, com.taocrypt.micmask.GAIN_MAX, 0.5f, { input = false }) { vm.setGain(mode, it) }
}

/**
 * after-211：AI 变声「后期效果」：AI 输出后再套普通变声的音色（不含音调）或虚拟声卡的效果，不另设参数。
 * 变声中切换即时生效；点「去调参」跳到对应页（只切页面，不切变声方式）。
 */
@Composable
private fun AiPostFxBody(vm: MainViewModel, st: UiState) {
    Text(tr("后期效果"), fontWeight = FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(tr("无") to com.taocrypt.micmask.AiPostFx.NONE, tr("普通变声") to com.taocrypt.micmask.AiPostFx.NORMAL,
            tr("虚拟声卡") to com.taocrypt.micmask.AiPostFx.CARD).forEach { (t, v) ->
            val on = st.aiPostFx == v
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { vm.setAiPostFx(v) }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    val src = st.aiPostFx
    if (src == com.taocrypt.micmask.AiPostFx.NONE) {
        Text(tr("AI 输出后再套一层「普通变声」或「虚拟声卡」的效果。"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    } else {
        val preset = if (src == com.taocrypt.micmask.AiPostFx.CARD) st.fxCardPreset else st.fxPreset
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (src == com.taocrypt.micmask.AiPostFx.CARD) tr("套用声卡：{0}", tr(preset)) else tr("套用普通变声音色：{0}", tr(preset)),
                Modifier.weight(1f), fontSize = 13.sp)
            Text(tr("去调参 ›"), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary,
                modifier = Modifier.clickable { vm.setVoiceTab(src) })
        }
        Text(if (src == com.taocrypt.micmask.AiPostFx.NORMAL) tr("只用音色，不含音调；改动即时生效。")
            else tr("改旋钮推子即时生效。"), fontSize = 12.sp, color = Summary)
        val g = com.taocrypt.micmask.AiPostFx.gateDb(src, st.fx.toFloatArray(), st.fxCard.toFloatArray())
        if (g != null) Text(tr("所选来源开着噪声门（{0} dB），可能切掉字尾。", fmtSigned(g)),
            fontSize = 12.sp, color = MiuixTheme.colorScheme.error, modifier = Modifier.padding(top = 2.dp))
    }
    Text(tr("普通模式和传音「为对方变声」不支持。"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 2.dp))
}

/**
 * AI 实时变声「高级」：默认折叠。
 * 2026-12 重排：按功能分组、组内按使用频率排序（常用组在前）；实验项收进默认收起的「实验功能」。
 * 只改排版：各项的设置键、默认值、生效逻辑、依赖显示条件（骁龙才有 NPU、非天玑才有实验测速等）都不变。
 */
@Composable
private fun AiAdvanced(vm: MainViewModel, st: UiState) {
    var open by rememberSaveable { mutableStateOf(false) }
    // feat/meanvc2 P3：当前是声纹音色（MeanVC2）时隐藏只对 RVC 有效的项；「已自定义」也只看当前音色类型下显示的项
    val mv2 = remember(st.liveVoice, st.liveVoices) { vm.liveVoiceMv2() }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(tr("高级"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        val custom = st.aiGate != com.taocrypt.micmask.LiveRvc.GATE_DB || (!mv2 && (st.aiTier != 0 || st.aiFeatTh != 3 || st.aiSynTh != 4 || vm.aiVocoder() != 0 || vm.aiHubNpu() ||
            vm.indexCap() != com.taocrypt.micmask.IndexConvert.CAP_DEFAULT || vm.aiSchedCustom()))
        if (!open && custom) Text(tr("已自定义  "), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
        Text(if (open) tr("收起") else tr("展开"), fontSize = 13.sp, color = Summary)
        FoldArrow(open, Summary, Modifier.padding(start = 2.dp), size = 18.dp)
    }
    FoldContent(open) {
    // ① 性能与延迟：档位最常用，线程次之，核心分配 / ADPF 少动
    AdvGroupTitle(tr("性能与延迟"), tr("断音、卡顿或想再快一点时先调这里"))
    if (mv2) {
        Text(tr("档位"), Modifier.padding(top = 8.dp), fontSize = 14.sp)
        Text(tr("声纹音色固定用 MeanVC2 120 ms 模型（每 120 ms 推一步），不分档位，也不用调线程"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    } else {
    Text(tr("档位"), Modifier.padding(top = 8.dp), fontSize = 14.sp)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // 显示顺序：自动 / 高级 0.25s / 标准 0.3s / 省电 0.5s；档位值 0 / 3 / 1 / 2（3 是后加的，不改旧值）
        listOf(0 to tr("自动"), 3 to tr("高级 0.25s"), 1 to tr("标准 0.3s"), 2 to tr("省电 0.5s")).forEach { (i, t) ->
            val on = st.aiTier == i
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { vm.setAiTune(tier = i); vm.commitAiTune() }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 12.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    Text(when (st.aiTier) { 3 -> tr("比标准再快约 0.1 秒：用标准档模型每 0.25 秒推一次，算力多约 20%。只建议高端旗舰；跟不上会自动退回标准 0.3s"); 1 -> tr("手机跟不上会断音，且不会自动降档"); 2 -> tr("延迟多约 0.2 秒，算力省约 40%，发热少"); else -> tr("按测速选能跑稳的最低延迟档，频繁断音时自动降到省电") },
        fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    }
    SwitchPreference(checked = st.showLatNum, onCheckedChange = { vm.setShowLatNum(it) }, title = tr("显示延迟数值"),
        summary = tr("关掉后状态行只显示「流畅 / 偏慢」，长按看数字"))

    if (!mv2) {
    val cores = Runtime.getRuntime().availableProcessors()
    Row(Modifier.padding(top = 14.dp)) { Text(tr("特征线程"), Modifier.weight(1f), fontSize = 14.sp); Text("${st.aiFeatTh}", color = Summary) }
    Slider(value = st.aiFeatTh.toFloat(), onValueChange = { vm.setAiTune(feat = it.roundToInt()) }, valueRange = 1f..8f, steps = 6,
        onValueChangeFinished = { vm.commitAiTune() })
    Row(Modifier.padding(top = 8.dp)) { Text(tr("合成线程"), Modifier.weight(1f), fontSize = 14.sp); Text("${st.aiSynTh}", color = Summary) }
    Slider(value = st.aiSynTh.toFloat(), onValueChange = { vm.setAiTune(syn = it.roundToInt()) }, valueRange = 1f..8f, steps = 6,
        onValueChangeFinished = { vm.commitAiTune() })
    Text(tr("本机系统报告 {0} 个可用核心。保持默认 3 / 4 时会按本机核心自动调小，一般不用改。要手动改的话：特征和合成两段同时在跑，加起来别超过大核数；拿不准就点「性能测试」让它比较。改档位或线程会重新加载模型，变声中会停顿几秒", cores),
        fontSize = 12.sp, color = Summary)
    }
    // 绑大核 / ADPF 两个开关 alpha.31 起移到「实验功能 → 调度诊断」（与调度方式、积压处理放在一起，骁龙/天玑默认不同）

    // ② 音质与音色：静音门限、检索比例最常用；检索条数上限只影响之后的导入，放最后
    AdvGroupTitle(tr("音质与音色"), tr("像不像原音色、吞字和底噪；多数可在变声中直接调"))
    Row(Modifier.padding(top = 14.dp)) { Text(tr("静音门限"), Modifier.weight(1f), fontSize = 14.sp); Text("${st.aiGate.roundToInt()} dB", color = Summary) }
    Slider(value = st.aiGate, onValueChange = { vm.setAiTune(gate = it.roundToInt().toFloat()) }, valueRange = -75f..com.taocrypt.micmask.LiveRvc.GATE_MAX, steps = 34,
        onValueChangeFinished = { vm.commitAiTune() })
    Text(tr("低于它的声音不送进模型（省电、去底噪）。越高越容易把说话当成静音：字被吞就调低，环境吵、有杂音才调高。默认 -60"), fontSize = 12.sp, color = Summary)

    if (!mv2) {
    var idx by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiIndex()) }
    val hasIdx = remember(st.liveVoice, st.liveVoices) { vm.voiceHasIndex() }
    Row(Modifier.padding(top = 14.dp)) { Text(tr("检索比例（index）"), Modifier.weight(1f), fontSize = 14.sp)
        Text(if (idx <= 0.01f) tr("关") else "%.2f".format(idx), color = Summary) }
    Slider(value = idx, onValueChange = { idx = (it * 20).roundToInt() / 20f; vm.setAiIndex(idx) }, valueRange = 0f..1f, steps = 19,
        onValueChangeFinished = { vm.commitAiTune() })
    Text(if (hasIdx) tr("越高越像原音色、口音和原声漏出越少，但咬字可能变糊；默认 0.3") else tr("当前音色没有检索索引：导入模型时把 .index 和 .pth 一起选上即可"),
        fontSize = 12.sp, color = Summary)
    // 无声段保护（RVC protect）：检索开启时清音 / 辅音 / 呼吸帧少用检索特征；0.5 = 关闭
    var prot by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiProtect()) }
    Row(Modifier.padding(top = 14.dp)) { Text(tr("无声段保护"), Modifier.weight(1f), fontSize = 14.sp)
        Text(if (prot >= 0.5f) tr("关") else "%.2f".format(prot), color = Summary) }
    Slider(value = prot, onValueChange = { prot = ((it * 100).roundToInt() / 100f).coerceIn(0f, 0.5f); vm.setAiProtect(prot) }, valueRange = 0f..0.5f, steps = 49,
        onValueChangeFinished = { vm.commitAiTune() })
    Text(tr("检索开着时，没有音高的字头、辅音和呼吸声少用检索特征，减少咬字发糊、气声被唱出音调。越小保护越强，0.5 为关闭；检索比例为 0 时不起作用。默认 0.33"),
        fontSize = 12.sp, color = Summary)
    }
    var dnIn by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiDnIn()) }
    SwitchPreference(checked = dnIn, onCheckedChange = { dnIn = it; vm.setAiDnIn(it) }, title = tr("输入降噪"),
        summary = tr("送进模型前先降噪，免得把风扇、电流声、键盘声也「唱」出来。改用无障碍录音后系统降噪不生效时尤其有用。默认关"))
    if (dnIn) {
        var dnAlgo by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiDnAlgo()) }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to tr("AI 降噪"), 1 to tr("轻量")).forEach { (v, t) ->
                val on = dnAlgo == v
                Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                    .clickable { dnAlgo = v; vm.setAiDnAlgo(v) }, contentAlignment = Alignment.Center) {
                    Text(t, fontSize = 13.sp, maxLines = 1,
                        color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
        if (dnAlgo == 0 && st.fxAutoOff and com.taocrypt.micmask.inject.OverrunGuard.BIT_GTCRN != 0)
            AutoOffHint(tr("AI 降噪已因超时自动关闭：本机处理不过来，本次改用轻量降噪，声音不断。关掉再打开输入降噪可重试。"))
        if (dnAlgo == 0) {
            var dry by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiDnDry()) }
            Row(Modifier.padding(top = 10.dp)) { Text(tr("保留原声"), Modifier.weight(1f), fontSize = 14.sp); Text("$dry%", color = Summary) }
            Slider(value = dry.toFloat(), onValueChange = { dry = (it / 5).roundToInt() * 5; vm.setAiDnDry(dry) }, valueRange = 0f..60f, steps = 11,
                onValueChangeFinished = { vm.commitAiTune() })
            Text(tr("AI 降噪（GTCRN 模型）对风扇、电流嗡、键盘声都有效，在录音线程上算，不占变声的算力。保留原声越多，s / sh 等擦音和气声保得越完整，底噪也留得越多；多人说话的背景里建议不低于 20%。默认 25%"),
                fontSize = 12.sp, color = Summary)
            Text(tr("额外延迟 0 ms：每块末尾约 {0}–{1} ms 还没降噪完的部分直接用原声补上并淡入衔接，不等它", com.taocrypt.micmask.LiveInputDenoise.RAW_TAIL_MIN_MS, com.taocrypt.micmask.LiveInputDenoise.RAW_TAIL_MIN_MS + 16),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 4.dp))
        } else {
            Text(tr("轻量：原来的谱门限降噪，只对持续的底噪（风扇、电流声）有效，不加延迟，在变声的特征线程上算"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
        }
    }
    var dnOut by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiDnOut()) }
    SwitchPreference(checked = dnOut, onCheckedChange = { dnOut = it; vm.setAiDnOut(it) }, title = tr("输出降噪"),
        summary = tr("对变声后的声音再降一次噪，去掉合成出来的嘶声。可能让声音略发闷。实验功能，默认关"))
    // 导入 .index 时保留多少条检索向量：1 万（默认，与旧版一致）/ 3 万 / 全部（按本机内存自动限制）
    if (!mv2) {
    var icap by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.indexCap()) }
    Text(tr("检索条数上限（导入时）"), Modifier.padding(top = 14.dp), fontSize = 14.sp)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(10000 to tr("1 万"), 30000 to tr("3 万"), Int.MAX_VALUE to tr("全部")).forEach { (v, t) ->
            val on = icap == v
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { icap = v; vm.setIndexCap(v) }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    val capMax = remember { vm.indexCapMaxV2() }
    Text(tr("越多越像原音色，占内存越多（v2 约每 1 万条 30 MB）；改后需重新导入 .index 才生效。默认 1 万") +
        (if (icap == Int.MAX_VALUE) tr("；「全部」按本机内存自动限制，本机最多约 {0} 条（v2）", capMax / 1000 * 1000) else ""),
        fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    }

    // ③ 推理后端：声码器 / 音高算法；HuBERT NPU 与 NPU 组件仍只在骁龙（npuArch != null）显示
    AdvGroupTitle(tr("推理后端"), tr("声码器、音高和 NPU 加速用什么算，一般保持「自动」"))
    var voc by remember(st.liveBench, vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiVocoder()) }
    var hubNpu by remember(st.liveBench, vm.aiResetGen.intValue) { mutableStateOf(vm.aiHubNpu()) }
    val neonOk = remember { vm.neonVocoderSupported() }
    val npuArch = remember { vm.npuArch() }
    val mtkNpu = remember { vm.mtkNpu() }
    var npuHave by remember { mutableStateOf(vm.npuInstalled()) }
    // 回到前台时重新查一次：组件目录被清理软件删掉后显示「未下载」，而不是等到加载时报错
    val npuLife = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(npuLife) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && npuArch != null && !vm.npuBusy()) npuHave = vm.npuInstalled()
        }
        npuLife.lifecycle.addObserver(obs)
        onDispose { npuLife.lifecycle.removeObserver(obs) }
    }
    if (mv2) Text(tr("声码器、音高算法和 NPU 加速只对 RVC 音色有效，对声纹音色无效"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    else {
    Text(tr("声码器"), Modifier.padding(top = 12.dp), fontSize = 14.sp)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf(tr("自动"), "ORT", "NEON") + if (npuArch != null || mtkNpu) listOf("NPU") else emptyList()).forEachIndexed { i, t ->
            val on = voc == i
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { voc = i; vm.setAiVocoder(i); vm.commitAiTune() }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    Text(when (voc) {
        1 -> tr("ONNX Runtime 整图推理（原来的方式）")
        2 -> if (!neonOk) tr("本机 CPU 不支持 fp16 运算，会改用 ORT") else tr("合成器最后一段改用原生 fp16 计算，音质更接近原模型；首次使用要处理模型几秒")
        3 -> if (mtkNpu) tr("合成器最后一段交给天玑 NPU（测试中，只在这里选 NPU 时使用）；每个音色首次使用要编译约 5 秒并和原模型比对，出错自动改用 CPU")
            else if (npuHave) tr("合成器最后一段交给骁龙 NPU；每个音色首次使用要编译约 10 秒，出错自动改用 CPU") else tr("还没下载 NPU 组件，先用 CPU")
        else -> tr("加载时各方式都测一次，选最快的")
    }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    F0Algo(vm)
    if (npuArch != null) {
        SwitchPreference(checked = hubNpu, onCheckedChange = { hubNpu = it; vm.setAiHubNpu(it); vm.commitAiTune() }, title = tr("HuBERT / 音高用 NPU"),
            summary = if (!npuHave) tr("还没下载 NPU 组件，先用 CPU")
                else tr("内容特征（HuBERT）和音高（RMVPE 卷积部分）交给骁龙 NPU（测试中）；首次使用要在手机上生成并编译模型，约 10–40 秒，另占约 400 MB 存储；明显比 CPU 慢或校验不通过会自动留在 CPU"))
        NpuPack(vm, npuArch, npuHave) { npuHave = it }
    } else if (mtkNpu) {
        SwitchPreference(checked = hubNpu, onCheckedChange = { hubNpu = it; vm.setAiHubNpu(it); vm.commitAiTune() }, title = tr("HuBERT / 音高用 NPU"),
            summary = tr("内容特征（HuBERT）和音高（RMVPE）交给天玑 NPU（测试中）；首次使用要在手机上生成并编译模型，约 10–40 秒，另占约 1.2 GB 存储；校验不通过或出错会自动改用 CPU"))
    }
    }

    // ④ 实验功能：默认收起（展开状态按 rememberSaveable 保留，不新增设置键）
    var expOpen by rememberSaveable { mutableStateOf(false) }
    val bweGenV = vm.bweGen.intValue
    val expCustom = remember(vm.aiResetGen.intValue, expOpen, bweGenV, mv2) {
        // 只看当前音色类型下显示的项：声纹音色不显示共振峰、相位锁定、NEON 合并、调度诊断，这些改过也不算
        (mv2 && vm.bweOn()) || vm.aiRms() > 0.01f ||
            (!mv2 && (kotlin.math.abs(vm.aiFormant()) >= 0.05f || vm.aiFormantAlgo() != 0 || vm.aiPhaseLock() || vm.aiFusedNeon() || vm.aiSchedCustom())) ||
            (com.taocrypt.micmask.CpuPin.qualcomm && vm.aiFirstSpeechGuard())
    }
    AdvFoldTitle(tr("实验功能"), tr("效果和稳定性还在验证，一般不需要动；调度诊断几项骁龙和天玑的默认不同"), expOpen, expCustom) { expOpen = !expOpen }
    FoldContent(expOpen) {
        if (!mv2) SchedDiag(vm)
        var rms by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiRms()) }
        Row(Modifier.padding(top = 14.dp)) { Text(tr("响度跟随"), Modifier.weight(1f), fontSize = 14.sp)
            Text(if (rms <= 0.01f) tr("关") else "%.2f".format(rms), color = Summary) }
        Slider(value = rms, onValueChange = { rms = (it * 20).roundToInt() / 20f; vm.setAiRms(rms) }, valueRange = 0f..1f, steps = 19,
            onValueChangeFinished = { vm.commitAiTune() })
        Text(tr("让变声后的音量起伏跟着原声走，轻声说话也轻；越高越贴原声。默认关"), fontSize = 12.sp, color = Summary)
        if (!mv2) {
        var fmt by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiFormant()) }
        // 滑块按 0.1 取整
        fun setFmt(v: Float) { fmt = ((v * 10).roundToInt() / 10f).coerceIn(-6f, 6f); vm.setAiFormant(fmt) }
        Row(Modifier.padding(top = 14.dp)) { Text(tr("共振峰"), Modifier.weight(1f), fontSize = 14.sp)
            Text(if (kotlin.math.abs(fmt) < 0.05f) tr("关") else "%+.1f".format(fmt), color = Summary) }
        Slider(value = fmt, onValueChange = { setFmt(it) }, valueRange = -6f..6f,
            onValueChangeFinished = { vm.commitAiTune() })
        Text(tr("音高不变，只改声音的厚薄：往右更细更亮，往左更厚更沉。实验功能，默认 0"), fontSize = 12.sp, color = Summary)
        var fAlgo by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiFormantAlgo()) }
        Text(tr("共振峰算法"), Modifier.padding(top = 10.dp), fontSize = 14.sp)
        SchedChips(listOf(0 to tr("PSOLA"), 1 to tr("包络（实验）")), fAlgo) { fAlgo = it; vm.setAiFormantAlgo(it) }
        Text(if (fAlgo == 1) tr("实验：只挪共振峰不动音高，含清辅音，更耗 CPU，约多 30 ms 延迟") else tr("默认算法：只处理有声的部分，几乎不耗 CPU、不加延迟"),
            fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
        var pl by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiPhaseLock()) }
        SwitchPreference(checked = pl, onCheckedChange = { pl = it; vm.setAiPhaseLock(it) }, title = tr("相位锁定"),
            summary = tr("让每段合成的声音首尾相位接上，减轻块与块之间的轻微「嗒嗒」声。实验功能，切换会重新加载模型"))
        }
        // 高频补全（开关 / 引擎 / LavaSR 精度 / 删除模型）：2026-12-20 从「设置 › 高级」搬来，收进实验功能，排在「首句缓冲保护」之上（用户 10:26 要求）；
        // 只在当前音色是声纹音色（MeanVC2，mv2 = vm.liveVoiceMv2()，随 st.liveVoice 变化重算）时显示。只隐藏界面，不改已存设置、不改运行时（高频补全只在 MeanVC2 链路里用）
        if (mv2) BweSettings(vm)
        // 首句缓冲保护（PR #9，实验，默认关；2.1.4-alpha.5 草稿起排在 NEON 合并计算之前）：只在骁龙显示，非骁龙 shell 也不启用
        if (com.taocrypt.micmask.CpuPin.qualcomm) {
            var fsg by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiFirstSpeechGuard()) }
            SwitchPreference(checked = fsg, onCheckedChange = { fsg = it; vm.setAiFirstSpeechGuard(it) }, title = tr("首句缓冲保护"),
                summary = tr("静音后开口的第一句被吞时可以试试：静音时多留一点输出缓冲给第一句。会让开口延迟略增加，最多约一个块长。默认关，即时生效"))
        }
        if (!mv2) {
        val neonSelected = com.taocrypt.micmask.rvcCanUseNeon(voc)
        var fused by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiFusedNeon()) }
        val status = when {
            !neonOk -> tr("这台手机用不了，开着也会照原来的方式算")
            !neonSelected -> tr("现在的声码器用不到它，想试先把声码器切到「自动」或「NEON」")
            else -> tr("声码器用 NEON 时生效；每次会先核对声音，对不上就自动退回原来的算法")
        }
        SwitchPreference(checked = fused, enabled = true,
            onCheckedChange = {
                fused = it
                vm.setAiFusedNeon(it)
                if (neonOk && neonSelected) vm.commitAiTune()
            },
            title = tr("NEON 合并计算"),
            summary = tr("实验功能，默认关，一般不需要打开。把合成声音的几步计算合成一步，可能少卡一点、延迟低一点。") + " " + status)
        // alpha.31：只有走 PR #3 调度时测速配置才会被用到（27 版调度不读它），所以 27 版路径下不显示
        if (!com.taocrypt.micmask.CpuPin.mediaTek && vm.aiSchedPr3()) {
            Text(tr("实验：CPU／NEON 联合测速（默认不需要）"), Modifier.padding(top = 12.dp), fontSize = 14.sp)
            Text(tr("用一段内置人声把线程数、核心分配和声码器的几种组合都试一遍，挑最不卡的一组。只在你点按钮时运行，结果只对当前音色和当前设置有效；需要先停止变声。用了反而更卡，就点「清除当前测速配置」回到原来的自动方式"),
                fontSize = 12.sp, color = Summary)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("CPU／NEON 实验测速"), onClick = { vm.calibrateVoice(false) }, enabled = !st.liveBenching && !st.benchTuning && !st.liveOn,
                    modifier = Modifier.weight(1f))
                TextButton(tr("清除当前测速配置"), onClick = { vm.calibrateVoice(true) }, enabled = !st.liveBenching && !st.benchTuning && !st.liveOn,
                    modifier = Modifier.weight(1f))
            }
        }
        }
    }

    // 音色独立配置总开关（2.1.4-alpha.5 草稿，默认关）：放在「恢复默认」上方，恢复默认的范围随它变
    SwitchPreference(checked = st.voiceCfgOn, onCheckedChange = { vm.setVoiceCfgEnabled(it) }, enabled = st.voicePending.isEmpty(),
        title = tr("音色独立配置"),
        summary = if (st.voiceCfgOn) tr("每个音色单独记住音高、增益、共振峰、检索等，切换音色时自动换上。关闭后所有音色共用此刻这套设置，已存的配置保留")
            else tr("关闭：所有音色共用同一套音高、增益、共振峰、检索等设置。打开后每个音色单独记住，切换时自动换上"))
    var resetAsk by remember { mutableStateOf(false) }
    Text(tr("恢复默认"), Modifier.padding(top = 12.dp).clip(RoundedCornerShape(8.dp)).clickable { resetAsk = true }.padding(vertical = 4.dp),
        fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
    if (resetAsk) ResetAiDialog(vm, st) { resetAsk = false }
    }
}

/**
 * 「恢复默认」确认框里列出的已自定义项：与「高级」「实验功能」标题旁「已自定义」用同一套判断，
 * 只列当前音色类型下显示的项（声纹音色 / MeanVC2 不列 RVC 专用项）。名称用界面上的标题原文
 */
private fun aiCustomNames(vm: MainViewModel, st: UiState, mv2: Boolean): List<String> = buildList {
    if (!mv2 && st.aiTier != 0) add(tr("档位"))
    if (st.aiGate != com.taocrypt.micmask.LiveRvc.GATE_DB) add(tr("静音门限"))
    if (!mv2 && st.aiFeatTh != 3) add(tr("特征线程"))
    if (!mv2 && st.aiSynTh != 4) add(tr("合成线程"))
    if (!mv2 && vm.aiVocoder() != 0) add(tr("声码器"))
    if (!mv2 && vm.aiHubNpu()) add(tr("HuBERT / 音高用 NPU"))
    if (!mv2 && vm.indexCap() != com.taocrypt.micmask.IndexConvert.CAP_DEFAULT) add(tr("检索条数上限（导入时）"))
    if (!mv2 && vm.aiSchedCustom()) add(tr("调度诊断"))
    if (vm.aiRms() > 0.01f) add(tr("响度跟随"))
    if (!mv2 && kotlin.math.abs(vm.aiFormant()) >= 0.05f) add(tr("共振峰"))
    if (!mv2 && vm.aiFormantAlgo() != 0) add(tr("共振峰算法"))
    if (!mv2 && vm.aiPhaseLock()) add(tr("相位锁定"))
    if (mv2 && vm.bweOn()) add(tr("高频补全"))
    if (com.taocrypt.micmask.CpuPin.qualcomm && vm.aiFirstSpeechGuard()) add(tr("首句缓冲保护"))
    if (!mv2 && vm.aiFusedNeon()) add(tr("NEON 合并计算"))
}

/** 高级页「恢复默认」确认框：全局项照旧恢复；当前音色的音色参数回出厂值（音高、增益不动），其他音色不动；可勾选同时清除所有音色的单独配置 */
@Composable
private fun ResetAiDialog(vm: MainViewModel, st: UiState, onDismiss: () -> Unit) {
    var clearAll by remember { mutableStateOf(false) }
    WindowDialog(show = true, title = tr("恢复默认"),
        summary = if (st.voiceCfgOn) tr("高级参数恢复默认；当前音色「{0}」的共振峰、检索、保护、响度、相位锁定、音高算法回到默认值，音高和增益不变。其他音色的单独配置不受影响。", vm.voiceLabel(st.liveVoice))
            else tr("高级参数恢复默认；共振峰、检索、保护、响度、相位锁定、音高算法回到默认值（所有音色共用），音高和增益不变。"),
        onDismissRequest = onDismiss) {
        Column {
            // 列出当前已自定义的具体项（与「已自定义」标记同一套判断，只看当前音色类型下显示的项）
            val names = remember(vm.aiResetGen.intValue, vm.bweGen.intValue, st.liveVoice) { aiCustomNames(vm, st, vm.liveVoiceMv2()) }
            Text(if (names.isEmpty()) tr("目前没有改过的高级参数。") else tr("已自定义：{0}", names.joinToString("、")),
                fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
            // 总开关关着：不动每音色配置，不给「清除全部」
            if (st.voiceCfgOn) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { clearAll = !clearAll }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state = ToggleableState(clearAll), onClick = { clearAll = !clearAll })
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("同时清除所有音色的单独配置"), fontSize = 14.sp)
                    Text(tr("当前音色以默认值重新建立配置，其他音色的「已配置」标记会消失；之后切换到它们时沿用上一个音色的设置"), fontSize = 11.sp, color = Summary)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(tr("恢复默认"), onClick = { vm.resetAiTune(clearAll && st.voiceCfgOn); onDismiss() }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

/**
 * alpha.31 调度诊断（实验功能里）：调度方式、输入积压处理、绑大核、ADPF、NPU 过载退 NEON。
 * 默认值跟着「实际生效的调度方式」走：自动 = 天玑走 PR #3 调度，其余机型（骁龙等）走 27 版调度
 */
@Composable
private fun SchedDiag(vm: MainViewModel) {
    var gen by remember { mutableIntStateOf(0) }
    val g = gen + vm.aiResetGen.intValue
    val mode = remember(g) { vm.aiSchedMode() }
    val pr3 = remember(g) { vm.aiSchedPr3() }
    val backlog = remember(g) { vm.aiBacklog() }
    val mtk = com.taocrypt.micmask.CpuPin.mediaTek
    Text(tr("调度诊断"), Modifier.padding(top = 12.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Text(tr("排查卡顿、延迟、咬字变差用。本机默认：{0}。改调度方式会重新加载模型", if (mtk) tr("天玑，走 PR #3 调度（积压 3 块、静音优先）") else tr("非天玑，走 27 版调度（积压不处理）")),
        fontSize = 12.sp, color = Summary)
    Text(tr("调度方式"), Modifier.padding(top = 10.dp), fontSize = 14.sp)
    SchedChips(listOf(0 to tr("自动"), 1 to tr("27 版调度"), 2 to tr("PR #3 调度")), mode) { vm.setAiSchedMode(it); gen++ }
    Text(tr("当前生效：{0}。27 版调度 = 和 2.1.1-alpha.27 一样：绑大核、处理跟不上时丢块补静音、不用测速配置；PR #3 调度 = 天玑优化：交给系统调度、用联合测速配置、积压与起播缓冲处理",
        if (pr3) tr("PR #3 调度") else tr("27 版调度")), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    Text(tr("输入积压处理"), Modifier.padding(top = 10.dp), fontSize = 14.sp)
    SchedChips(listOf(0 to tr("关"), 1 to tr("1.5 块"), 2 to tr("3 块")), backlog) { vm.setAiBacklog(it); gen++ }
    Text(tr("处理跟不上、录音越积越多时怎么办。积压超过 1.5 块就先压缩句间停顿（只删静音），超过上限才丢最旧的说话段。关 = 不处理（27 版行为），延迟可能越来越大。本路径默认：{0}",
        if (com.taocrypt.micmask.RvcSched.defaultBacklog(pr3) == com.taocrypt.micmask.RvcBacklog.OFF) tr("关") else tr("3 块")),
        fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    var pin by remember(g) { mutableStateOf(vm.aiPin()) }
    SwitchPreference(checked = pin, onCheckedChange = { pin = it; vm.setAiPin(it); gen++ }, title = tr("推理绑大核（允许测速比较核心分配）"),
        summary = tr("27 版调度：开着就把推理固定在大核上（和 2.1.1-alpha.27 一样），关掉交给系统安排。PR #3 调度平时交给系统安排；测速时开着才允许比较几种核心分配。默认开；改后原有测速结果不再适用"))
    var adpf by remember(g) { mutableStateOf(vm.aiAdpfTight()) }
    SwitchPreference(checked = adpf, onCheckedChange = { adpf = it; vm.setAiAdpfTight(it); gen++ }, title = tr("性能提示收紧目标（ADPF）"),
        summary = tr("开：告诉系统每块推理要在块长的 60% 内做完，系统更少主动降频，但更热；关：目标为整块（27 版行为）。本路径默认：{0}。即时生效", if (com.taocrypt.micmask.RvcSched.defaultAdpfTight(pr3)) tr("开") else tr("关")))
    var grey by remember(g) { mutableStateOf(vm.aiNpuGrey()) }
    SwitchPreference(checked = grey, onCheckedChange = { grey = it; vm.setAiNpuGrey(it); gen++ }, title = tr("NPU 校验不够时退 NEON"),
        summary = tr("NPU 声码器校验差一点（15–20 dB）没通过时，先试 NEON fp16（跟得上才用），否则用 ORT。关 = 27 版行为（直接按测速选）。只对骁龙 NPU 有用。本路径默认：{0}。下次加载模型生效", if (com.taocrypt.micmask.RvcSched.defaultNpuGrey(pr3)) tr("开") else tr("关")))
}

/** 调度诊断里的一排选项块 */
@Composable
private fun SchedChips(items: List<Pair<Int, String>>, sel: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (i, t) ->
            val on = sel == i
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable { onPick(i) }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 12.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

/** 高级页分组小标题 + 一行说明 */
@Composable
private fun AdvGroupTitle(title: String, desc: String) {
    Box(Modifier.padding(top = 20.dp).fillMaxWidth().height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
    Text(title, Modifier.padding(top = 12.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
    Text(desc, Modifier.padding(top = 2.dp), fontSize = 12.sp, color = Summary)
}

/** 高级页里可折叠的分组标题（实验功能）：收起时若有改动显示「已自定义」 */
@Composable
private fun AdvFoldTitle(title: String, desc: String, open: Boolean, custom: Boolean, toggle: () -> Unit) {
    Box(Modifier.padding(top = 20.dp).fillMaxWidth().height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).clickable { toggle() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
        if (!open && custom) Text(tr("已自定义  "), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
        Text(if (open) tr("收起") else tr("展开"), fontSize = 13.sp, color = Summary)
        FoldArrow(open, Summary, Modifier.padding(start = 2.dp), size = 18.dp)
    }
    Text(desc, fontSize = 12.sp, color = Summary)
}

/** 音高算法（2.1.1-alpha.27）：RMVPE（默认）/ FCPE（更快、模型小，需额外下载约 15 MB，音色可能略有不同） */
@Composable
private fun F0Algo(vm: MainViewModel) {
    val prog by vm.fcpeProgress.collectAsStateWithLifecycle()
    val miss by vm.fcpeMiss.collectAsStateWithLifecycle()
    var fcpe by remember(vm.aiResetGen.intValue) { mutableStateOf(vm.aiF0Fcpe()) }
    var have by remember { mutableStateOf(vm.fcpeReady()) }
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    Text(tr("音高算法"), Modifier.padding(top = 12.dp), fontSize = 14.sp)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false to "RMVPE", true to "FCPE").forEach { (v, t) ->
            val on = fcpe == v
            Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                .clickable {
                    // 模型只从已添加的模型仓库下载：一个仓库都没有就直接提示去添加（仍用 RMVPE）
                    if (v && !vm.fcpeReady()) { if (vm.hasRepo()) ask = true else vm.fcpeMiss.value = true; return@clickable }
                    fcpe = v; vm.setAiF0(v)
                }, contentAlignment = Alignment.Center) {
                Text(t, fontSize = 13.sp, maxLines = 1,
                    color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
    Text(when {
        busy -> prog ?: tr("准备下载…")
        prog != null -> prog!!
        fcpe -> tr("FCPE：提取音高更快（约为 RMVPE 的 1/4）、模型小，冷启动更快；和 RMVPE 有少量音高差别，个别音色可能听起来略不同，不满意就切回 RMVPE。变声中切换即时生效")
        else -> tr("RMVPE：默认，最稳，与大多数 RVC 音色训练时用的一致")
    }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
    // 删除前二次确认（12-20 用户要求，与「删除高频补全模型」一致）
    var delAsk by remember { mutableStateOf(false) }
    if (have && !busy) Text(tr("删除 FCPE 模型"), Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).clickable {
        delAsk = true
    }.padding(vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
    if (delAsk) top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("删除 FCPE 模型"), onDismissRequest = { delAsk = false }) {
        Text(tr("删除已下载的 FCPE 音高模型，音高算法改回 RMVPE，之后再选 FCPE 需要重新下载。确定删除？"), fontSize = 14.sp)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { delAsk = false }, modifier = Modifier.weight(1f))
            top.yukonga.miuix.kmp.basic.TextButton(tr("删除"), onClick = { delAsk = false; vm.fcpeDelete(); have = false; fcpe = false }, modifier = Modifier.weight(1f),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
        }
    }
    if (ask) {
        top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("下载 FCPE 音高模型"), onDismissRequest = { ask = false }) {
            Text(tr("FCPE 需要从已添加的模型仓库额外下载约 15 MB 的模型（MIT 许可，来自 CNChTu/FCPE，由 MicMask 转成 ONNX 并量化），下载后校验完整性，只存在本机。"), fontSize = 14.sp)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { ask = false }, modifier = Modifier.weight(1f))
                top.yukonga.miuix.kmp.basic.TextButton(tr("下载"), onClick = {
                    ask = false; busy = true
                    vm.fcpeDownload { ok -> busy = false; have = ok; if (ok) { fcpe = true; vm.setAiF0(true) } }
                }, modifier = Modifier.weight(1f), colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    // 仓库里拿不到 FCPE：口径同「还缺基础模型」，仍用 RMVPE
    miss?.let { noRepo ->
        top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("还缺 FCPE 模型"), onDismissRequest = { vm.dismissFcpeMiss() }) {
            Text(if (noRepo) tr("FCPE 音高模型和基础模型一样，要从模型仓库下载，这台手机上还没有添加（或已全部关闭）模型仓库。\n\n请先到「设置 → 模型仓库」添加官方模型仓库，再回来选 FCPE。现在仍用 RMVPE。")
                 else tr("已添加的模型仓库里没有 FCPE 音高模型。\n\n请先到「设置 → 模型仓库」添加官方模型仓库（官方仓库提供 FCPE），再回来选 FCPE。现在仍用 RMVPE。"), fontSize = 14.sp)
            top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissFcpeMiss() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

/** 骁龙 NPU 组件：同意高通许可后从官方 Maven 仓库下载，本项目不托管 */
@Composable
private fun NpuPack(vm: MainViewModel, arch: String, have: Boolean, setHave: (Boolean) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prog by vm.npuProgress.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    // 删除前二次确认（12-20 用户要求）
    var delAsk by remember { mutableStateOf(false) }
    val mb = remember(arch) { QnnPack.downloadBytes(arch) shr 20 }
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("NPU 组件"), fontSize = 14.sp)
            Text(when {
                busy -> prog ?: tr("准备下载…")
                have -> tr("已安装（高通 QNN {0}，{1}）", QnnPack.VERSION, arch)
                prog != null -> prog!!
                else -> tr("约 {0} MB，从官方 Maven 仓库下载{1}", mb, if (QnnPack.verified(arch)) "" else tr("；本机芯片未经实测"))
            }, fontSize = 12.sp, color = Summary)
        }
        val label = when { busy -> tr("取消"); have -> tr("删除"); else -> tr("下载") }
        Text(label, Modifier.clip(RoundedCornerShape(8.dp)).clickable {
            when {
                busy -> vm.npuCancel()
                have -> delAsk = true
                else -> ask = true
            }
        }.padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
    }
    if (delAsk) top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("删除 NPU 组件"), onDismissRequest = { delAsk = false }) {
        Text(tr("删除已下载的 NPU 组件（高通 QNN 运行库），NPU 加速随之停用，之后再用需要重新下载。确定删除？"), fontSize = 14.sp)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { delAsk = false }, modifier = Modifier.weight(1f))
            top.yukonga.miuix.kmp.basic.TextButton(tr("删除"), onClick = { delAsk = false; vm.npuDelete(); setHave(false) }, modifier = Modifier.weight(1f),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
        }
    }
    if (ask) {
        top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("下载 NPU 组件"), onDismissRequest = { ask = false }) {
            Text(tr("NPU 加速需要高通 QNN 运行库（{0} MB）。它由高通按自己的许可发布，不属于 MicMask 的开源部分；App 会直接从 Maven Central 或其国内镜像下载官方包，逐个校验后只存在本机。", mb),
                fontSize = 14.sp)
            Text(tr("继续即表示你同意高通的许可条款（禁止逆向等）。"), fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            Text(tr("查看许可"), Modifier.padding(top = 8.dp).clip(RoundedCornerShape(6.dp)).clickable { openUrl(ctx, QnnPack.LICENSE_URL) }.padding(vertical = 4.dp),
                fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                top.yukonga.miuix.kmp.basic.TextButton(tr("取消"), onClick = { ask = false }, modifier = Modifier.weight(1f))
                top.yukonga.miuix.kmp.basic.TextButton(tr("同意并下载"), onClick = {
                    ask = false; busy = true
                    vm.npuDownload { ok -> busy = false; setHave(ok) }
                }, modifier = Modifier.weight(1f), colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

// ------------------------------------------------------------------ AI 变声

private fun LazyListScope.aiPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item { AiHeader(vm, st) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 6.dp)) {
            Column(Modifier.padding(16.dp)) {
                var semisInput by remember { mutableStateOf(false) }
                Row { Text(tr("音高偏移"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text(tr("{0} 半音", fmtSigned(st.aiSemis)), color = Summary, modifier = Modifier.clickable { semisInput = true }) }
                // 第 6 轮：±24 半音、精度 0.1；点数值可直接输入
                Slider(value = st.aiSemis.coerceIn(-24f, 24f), onValueChange = { vm.setAiSemis(snapTo(it, 0.1f)) }, valueRange = -24f..24f)
                if (kotlin.math.abs(st.aiSemis) > 12f) Text(tr("超过 ±12 半音：音高超出模型常见范围，可能失真、发虚"), fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
                if (semisInput) NumberInputDialog(tr("音高偏移"), tr("半音"), st.aiSemis, -24f, 24f, 0.1f, { semisInput = false }) { vm.setAiSemis(it) }
                val semisMv2 = remember(st.liveVoice, st.liveVoices) { vm.liveVoiceMv2() }
                // P3：声纹音色已由 MeanVC2 映射到目标音域，不给男→女预设，这里只是对输出整体移调
                if (semisMv2) Text(tr("声纹音色由 MeanVC2 自动映射到目标音域，一般保持 0；这里是对输出整体移调（升降调）"),
                    fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 4.dp))
                // 一键预设：按「你的声音 → 音色」选，再用滑杆微调
                if (!semisMv2) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(tr("男声→女声") to 12f, tr("同性别") to 0f, tr("女声→男声") to -12f).forEach { (t, v) ->
                        val on = st.aiSemis == v
                        Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (on) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer)
                            .clickable { vm.setAiSemis(v) }, contentAlignment = Alignment.Center) {
                            Text(t, fontSize = 13.sp, maxLines = 1,
                                color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                }
                val n = st.aiSemis.roundToInt()
                if (!semisMv2 && kotlin.math.abs(st.aiSemis) <= 12f) Text(when {
                    n >= 10 -> tr("适合男声用女声音色。声音偏低沉可 +12，偏尖可回到 +10")
                    n >= 4 -> tr("介于两者之间，适合声线偏中性或想要少年/低沉女声的效果")
                    n > -4 -> tr("音高基本不变，适合与音色同性别。听起来偏闷或偏尖时 ±1~3 微调")
                    n > -10 -> tr("略降调，适合偏高的男声或想要低沉一些的效果")
                    else -> tr("适合女声用男声音色")
                }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 8.dp))
                Spacer(Modifier.height(18.dp))
                GainBody(vm, 0, st.aiGain)
                Spacer(Modifier.height(18.dp))
                AiPostFxBody(vm, st)
                AiAdvanced(vm, st)
            }
        }
    }
    item { SmallTitle(tr("本地音色")) }
    if (st.liveVoices.isEmpty()) item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Text(tr("还没有音色。从下方仓库下载，或导入模型 zip。"), Modifier.padding(16.dp), color = Summary)
        }
    }
    if (st.liveVoices.isNotEmpty()) item(key = "base-miss") {
        // alpha.11：按当前音色的引擎提示（RVC 音色 → HuBERT / RMVPE；声纹音色 → MeanVC2 实时套装）
        val mv2 = remember(st.liveVoice, st.liveVoices) { vm.liveVoiceMv2() }
        val miss = remember(st.liveVoice, st.liveVoices, st.dlId, st.importing, st.modelItems, mv2) { if (mv2) vm.mv2MissingFiles().isNotEmpty() else vm.baseMissing() }
        if (miss) Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
            Text(if (mv2) tr("当前声纹音色还缺 MeanVC2 实时套装，暂时用不了：到「提取音色」页或官网资源下载页下载「MeanVC2基础模型」手动导入。")
                else tr("还缺基础模型（HuBERT / RMVPE），音色暂时用不了：先在「设置 → 模型仓库」添加官方模型仓库，再下载任意一个音色。"),
                Modifier.padding(16.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.error)
        }
    }
    if (st.liveVoices.isNotEmpty()) item(key = "voices") {
        // 音色过多时折叠：超过 8 个只显示前 6 个（选中的音色总会显示）+「展开全部」，阈值说明见 VoiceFold
        var expanded by rememberSaveable { mutableStateOf(false) }
        val all = st.liveVoices
        val shown = com.taocrypt.micmask.VoiceFold.visible(all, st.liveVoice, expanded)
        // uiround2：展开 / 收起全部音色时高度平滑过渡
        Column(Modifier.foldContentSize()) {
        ReorderList(shown, key = { it }, onMove = { a, b ->
            val (f, t) = com.taocrypt.micmask.VoiceFold.fullMove(all, shown, a, b)
            vm.moveVoice(f, t)
        }) { v, handle, _ -> VoiceItem(vm, st, v, handle) }
        }
        if (com.taocrypt.micmask.VoiceFold.folds(all.size)) {
            Text(if (expanded) tr("收起") else tr("展开全部（共 {0} 个，已隐藏 {1} 个）", all.size, all.size - shown.size),
                fontSize = 14.sp, color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded }.padding(vertical = 10.dp))
        }
    }
    item { ImportRow(vm, st) }
    item(key = "repo_title") {
        // 「去查看」跳来时：标题行主色底闪三下 + 轻微放大（同「添加仓库」高亮）
        val hl = remember { androidx.compose.animation.core.Animatable(0f) }
        val pulse = remember { androidx.compose.animation.core.Animatable(1f) }
        val hlColor = MiuixTheme.colorScheme.primary
        val flashOn = VoiceJump.flash.value
        LaunchedEffect(flashOn) {
            if (!flashOn) return@LaunchedEffect
            kotlinx.coroutines.delay(200)
            repeat(3) {
                kotlinx.coroutines.coroutineScope {
                    launch { hl.animateTo(1f, androidx.compose.animation.core.tween(260)); hl.animateTo(0.2f, androidx.compose.animation.core.tween(340)) }
                    launch { pulse.animateTo(1.03f, androidx.compose.animation.core.tween(260)); pulse.animateTo(1f, androidx.compose.animation.core.tween(340)) }
                }
            }
            hl.animateTo(0f, androidx.compose.animation.core.tween(400))
            VoiceJump.flash.value = false
        }
        Row(Modifier.graphicsLayer { scaleX = pulse.value; scaleY = pulse.value }
            .clip(RoundedCornerShape(16.dp)).background(hlColor.copy(alpha = 0.30f * hl.value)),
            verticalAlignment = Alignment.CenterVertically) {
            SmallTitle(tr("模型仓库"), Modifier.weight(1f))
            IconButton(onClick = { vm.refreshRepo(com.taocrypt.micmask.repo.RepoRefreshGate.Kind.MANUAL) }, enabled = !st.repoLoading, modifier = Modifier.padding(end = 12.dp)) {
                Icon(MiuixIcons.Refresh, tr("刷新"))
            }
        }
    }
    if (st.repoMsg.isNotEmpty() || st.repoLoading) item {
        Text(if (st.repoLoading) tr("正在获取…") else st.repoMsg, Modifier.padding(horizontal = 28.dp, vertical = 4.dp), fontSize = 13.sp, color = Summary)
    }
    if (st.repoModels.isNotEmpty()) item { RepoTabs(vm, st) }
    if (st.repoModels.any { it.preview.isNotEmpty() }) item(key = "repo_preview_bar") { RepoPreviewBar(vm, st) }
    val shown = repoFiltered(st).filter { it.gender == st.repoTab }
    if (st.repoModels.isNotEmpty() && shown.isEmpty()) item {
        Text(if (st.repoQuery.isNotBlank()) tr("没有找到「{0}」", st.repoQuery.trim()) else tr("这个分类下还没有模型"), Modifier.padding(horizontal = 28.dp, vertical = 8.dp), fontSize = 13.sp, color = Summary)
    }
    // 推荐位 repo_list（alpha92）：用户未关闭的全部显示。priority 降序、同优先级按 weight 随机（BeaconHub.slots）；
    // 第 3 个音色后插第 1 条、之后每隔 5 个音色插一条；插入点用完后剩下的依次追加到最后一个音色之后；
    // 音色不足 3 个（含 0 个）时全部放在已有音色之后。仓库加载中/出错（含未配置）不显示。
    val repoSlots = if (st.liveOn || st.repoLoading || !st.repoOk) emptyList() else com.taocrypt.micmask.BeaconHub.slots("repo_list")
    var from = 0
    var at = 3
    var n = 0
    while (n < repoSlots.size && at <= shown.size) {
        val sl = repoSlots[n]
        items(shown.subList(from, at), key = { "r_${it.id}" }) { m -> RepoItem(vm, st, m) }
        item(key = "slot_repo_list_${sl.id}_$n") {
            BeaconSlotRepoItem(sl, "repo_list", st.liveOn, Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp))
        }
        from = at
        at += 5
        n++
    }
    items(shown.subList(from, shown.size), key = { "r_${it.id}" }) { m -> RepoItem(vm, st, m) }
    while (n < repoSlots.size) {
        val sl = repoSlots[n]
        item(key = "slot_repo_list_${sl.id}_$n") {
            BeaconSlotRepoItem(sl, "repo_list", st.liveOn, Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp))
        }
        n++
    }
    item { SmallTitle(tr("更多")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            ArrowPreference(title = tr("提取音色"), summary = tr("录音或选音频提取声纹，基于 MeanVC2"), onClick = { open("mv2extract") })
            ArrowPreference(title = tr("文件变声"), summary = tr("导入或录制音频整段转换，基于 RVC 合成"), onClick = { open("file") })
            ArrowPreference(title = tr("文字转语音"), summary = tr("输入文字合成语音，基于 GPT-SoVITS 合成"), onClick = { open("tts") })
        }
    }
}

/** 搜索词 + 仓库筛选后的仓库模型（分类之前） */
private fun repoFiltered(st: UiState): List<com.taocrypt.micmask.repo.ModelRepo.RModel> {
    val q = st.repoQuery.trim()
    return st.repoModels.filter { m ->
        (st.repoFilter.isEmpty() || m.repo == st.repoFilter) &&
            (q.isEmpty() || m.name.contains(q, true) || m.id.contains(q, true) || m.author.contains(q, true) || m.desc.contains(q, true))
    }
}

/** 模型仓库：搜索框、按仓库筛选（多于一个仓库时）、女声 / 男声 / 其他分类（各带数量） */
@Composable
private fun RepoTabs(vm: MainViewModel, st: UiState) {
    TextField(value = st.repoQuery, onValueChange = { vm.setRepoQuery(it) }, label = tr("搜索模型"), singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
    val srcs = st.repoModels.map { it.repo }.distinct()
    if (srcs.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (u in listOf("") + srcs) {
            val sel = st.repoFilter == u
            val label = if (u.isEmpty()) tr("全部仓库") else st.repos.firstOrNull { it.url == u }?.label ?: u.substringAfter("://")
            Text(label, Modifier.clip(RoundedCornerShape(12.dp))
                .background(if (sel) MiuixTheme.colorScheme.primary.copy(alpha = 0.15f) else MiuixTheme.colorScheme.surfaceContainer)
                .clickable { vm.setRepoFilter(u) }.padding(horizontal = 12.dp, vertical = 6.dp),
                fontSize = 13.sp, maxLines = 1, color = if (sel) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceContainer)
        }
    }
    val base = repoFiltered(st)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((k, label) in listOf("male" to tr("男声"), "female" to tr("女声"), "anime" to tr("动漫"), "other" to tr("其他"))) {
            val sel = st.repoTab == k
            val n = base.count { it.gender == k }
            Text("$label $n", Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                .background(if (sel) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainer)
                .clickable { vm.setRepoTab(k) }.padding(vertical = 8.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 14.sp,
                fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                color = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurfaceContainer)
        }
    }
}

/** 模型仓库试听：选「男声原素材 / 女声原素材」（记住上次选择）、播原声对比、说明（仓库里有试听才显示） */
@Composable
private fun RepoPreviewBar(vm: MainViewModel, st: UiState) {
    val VP = com.taocrypt.micmask.repo.VoicePreview
    val src = vm.prevSrc.value
    val ps = st.repoPreviewSource
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("试听素材"), fontSize = 13.sp, color = Summary)
            for ((k, label) in listOf(VP.MALE to tr("男声原素材"), VP.FEMALE to tr("女声原素材"))) {
                val sel = src == k
                Text(label, Modifier.clip(RoundedCornerShape(12.dp))
                    .background(if (sel) MiuixTheme.colorScheme.primary.copy(alpha = 0.15f) else MiuixTheme.colorScheme.surfaceContainer)
                    .clickable { vm.setVpSrc(k) }.padding(horizontal = 12.dp, vertical = 6.dp),
                    fontSize = 13.sp, maxLines = 1, color = if (sel) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceContainer)
            }
            Spacer(Modifier.weight(1f))
            // 原声对比：播当前所选素材转换前的录音
            if (ps?.clips?.containsKey(src) == true) {
                val tok = VP.token(null, src)
                val on = vm.prevPlaying.value == tok; val loading = vm.prevLoading.value == tok
                Text(when { loading -> tr("下载中…"); on -> tr("■ 停止"); else -> tr("▶ 原声") }, Modifier.clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.15f))
                    .clickable { vm.toggleVoicePreview(null, src) }.padding(horizontal = 12.dp, vertical = 6.dp),
                    fontSize = 13.sp, maxLines = 1, color = MiuixTheme.colorScheme.primary)
            }
        }
        if (ps != null && vm.prevPlaying.value == VP.token(null, src)) LinearProgressIndicator(progress = vm.prevProgress.floatValue, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        Text(tr("按默认参数离线生成，与实时效果略有差别；数字为音调（半音）。只在本机播放，不送麦。"),
            Modifier.padding(top = 4.dp), fontSize = 11.sp, color = Summary)
    }
}

@Composable
private fun AiHeader(vm: MainViewModel, st: UiState) {
    LaunchedEffect(Unit) { if (st.repoModels.isEmpty() && st.repoUrl.isNotBlank()) vm.refreshRepo() }
    HeroCard(vm, st, 0)
}

@Composable
private fun ImportRow(vm: MainViewModel, st: UiState) {
    var noPick by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importModelFiles(uris) else noPick = true
    }
    if (noPick) NoPickDialog(tr("没有想导入的模型？"), com.taocrypt.micmask.repo.ResourcePage.RVC_VOICE) { noPick = false }
    Row(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(tr("导入模型"), onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f))
        st.benchDialog?.let { msg ->
            top.yukonga.miuix.kmp.window.WindowDialog(show = true, title = tr("性能测试结果"), onDismissRequest = { vm.dismissBenchDialog() }) {
                Text(msg, fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.TextButton(tr("知道了"), onClick = { vm.dismissBenchDialog() }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary())
            }
        }
        TextButton(if (st.liveBenching) tr("测试中…") else if (st.benchTuning) tr("试线程中…") else tr("性能测试"), onClick = { vm.runLiveBench() },
            enabled = !st.liveBenching && !st.benchTuning && !st.liveOn, modifier = Modifier.weight(1f))
    }
    // 非联发科机型：实验测速和清除配置放在「高级 → 实验」里（sidefx 修正），这里只给天玑机型（性能测试即联合测速）留清除按钮
    if (com.taocrypt.micmask.CpuPin.mediaTek && vm.aiSchedPr3()) Row(Modifier.fillMaxWidth().padding(PagePad).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(tr("清除当前测速配置"), onClick = { vm.calibrateVoice(true) }, enabled = !st.liveBenching && !st.benchTuning && !st.liveOn,
            modifier = Modifier.weight(1f))
    }

}

/** round10：本地模型列表的操作图标（统一样式：Material Outlined，20dp 图标，44dp 可点区域，保留 contentDescription） */
@Composable
private fun VoiceActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, tint: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            width: androidx.compose.ui.unit.Dp = 44.dp, onClick: () -> Unit) {
    // 音色卡片右侧按钮：宽 40dp（高 44dp，保证可点）；名称最多 3 行、副信息行单行省略，长音色名不会把按钮挤出
    IconButton(onClick = onClick, modifier = Modifier.width(width).height(44.dp), minHeight = 44.dp, minWidth = width) {
        Icon(icon, contentDescription = desc, modifier = Modifier.size(20.dp), tint = tint)
    }
}

@Composable
private fun VoiceItem(vm: MainViewModel, st: UiState, v: String, handle: Modifier = Modifier) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    val sel = v == st.liveVoice
    val primary = MiuixTheme.colorScheme.primary
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp), onClick = { vm.setLiveVoice(v) },
        insideMargin = PaddingValues(0.dp)) {
        Row(Modifier.padding(start = 2.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val label = vm.voiceLabel(v)
            val pinned = v in st.voicePins
            // 拖动把手：长按震动后上下拖排序
            Text("⋮⋮", handle.padding(horizontal = 8.dp, vertical = 10.dp), fontSize = 16.sp, color = Summary)
            Box(Modifier.size(42.dp).clip(CircleShape).background(if (sel) primary else primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Text(label.take(1), fontWeight = FontWeight.Bold, color = if (sel) MiuixTheme.colorScheme.onPrimary else primary)
            }
            Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
                // 名称独占整行宽度、最多 3 行（右侧置顶 + 三个图标已占去大半宽度，单行时长名会被省略）；
                // 「已配置」不再放名称旁（alpha.4 的小标签会把名称挤成省略号），并入下方副信息行
                Text(label, fontWeight = FontWeight.SemiBold, color = if (sel) primary else MiuixTheme.colorScheme.onSurface,
                    maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val compat = remember(v, st.liveVoices) { vm.isCompatVoice(v) }
                val loading = v == st.voicePending
                if (loading) {
                    Text(tr("正在切换 · {0}", st.voiceStage.ifEmpty { tr("准备中…") }), fontSize = 12.sp, color = primary)
                    Spacer(Modifier.height(6.dp))
                    top.yukonga.miuix.kmp.basic.LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(end = 8.dp))
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    // P3：引擎小标签（RVC / MeanVC2），放在副信息行最前；两种引擎同一套配色（主色字 + 主色浅底），
                    // 只有选中（使用中）的卡片底色加深，取代原来副信息行里的「使用中」文字
                    val isMv2 = remember(v, st.liveVoices) { vm.voiceIsMv2(v) }
                    Box(Modifier.padding(end = 6.dp).clip(RoundedCornerShape(4.dp))
                        .background(primary.copy(alpha = if (sel) 0.14f else 0.06f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)) {
                        Text(if (isMv2) "MeanVC2" else "RVC", fontSize = 10.sp, maxLines = 1, color = primary)
                    }
                    // 大小：小于 1 MB 显示 KB（声纹音色 .emb 只有几 KB，以前按 %.1f MB 显示成 0.0 MB）
                    val size = remember(v, st.liveVoices) { com.taocrypt.micmask.SizeFmt.of(vm.voiceSizeBytes(v)) }
                    Text("${if (compat) tr("兼容模式 · ") else ""}${if (v in st.voiceCfgs) tr("已配置 · ") else ""}$size", fontSize = 12.sp, color = Summary,
                        modifier = Modifier.weight(1f, fill = false), maxLines = 1, softWrap = false,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            Text(if (pinned) tr("取消置顶") else tr("置顶"), Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.togglePinVoice(v) }
                .padding(horizontal = 6.dp, vertical = 6.dp), fontSize = 13.sp, color = primary, maxLines = 1, softWrap = false)
            // round10：编辑 / 分享 / 删除统一用 Material Icons Outlined，图标 20dp、可点区域 44dp，同一行垂直居中、等间距靠右；删除用 error 色
            VoiceActionIcon(Icons.Outlined.Edit, tr("编辑"), width = 40.dp) { renaming = true }
            VoiceActionIcon(Icons.Outlined.Share, tr("分享"), width = 40.dp) { exporting = true }
            VoiceActionIcon(Icons.Outlined.Delete, tr("删除"), tint = MiuixTheme.colorScheme.error, width = 40.dp) { deleting = true }
        }
    }
    if (exporting) VoiceExportDialog(vm, v) { exporting = false }
    if (renaming) {
        var text by remember(v) { mutableStateOf(vm.voiceLabel(v)) }
        WindowDialog(show = true, title = tr("编辑音色名称"), onDismissRequest = { renaming = false }) {
            Column {
                TextField(value = text, onValueChange = { text = it }, label = tr("显示名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { renaming = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameVoice(v, text); renaming = false }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    if (deleting) {
        WindowDialog(show = true, title = tr("删除音色"), summary = tr("删除「{0}」的全部模型文件？", vm.voiceLabel(v)), onDismissRequest = { deleting = false }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("取消"), onClick = { deleting = false }, modifier = Modifier.weight(1f))
                TextButton(tr("删除"), onClick = { vm.deleteVoice(v); deleting = false }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

/**
 * 导出音色（phone15）：存成「导入模型」能直接导入的 zip（SAF 保存或系统分享）。
 * 导出前提示版权；可选带上基础模型（HuBERT / RMVPE；该音色音高算法选 FCPE 时另含 FCPE）。QNN 库与本机缓存不打包（见 MainViewModel.voiceExportFiles）。
 */
@Composable
private fun VoiceExportDialog(vm: MainViewModel, v: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var withBase by remember { mutableStateOf(false) }
    // 音色独立配置：默认不附带（2.1.4-alpha.5 草稿起，总开关开着也不默认勾），用户手动打开才附带；该音色没有单独配置时置灰
    // 总开关关着：不附带配置，也不显示这一项
    val cfgOn = remember { vm.vcfgEnabled() }
    val hasCfg = remember(v) { cfgOn && vm.vcfgHas(v) }
    var withCfg by remember { mutableStateOf(false) }
    val mb = remember(withBase) { vm.voiceExportBytes(v, withBase) / 1048576f }
    // round7：基础模型大小按实际要打包的文件算（选 FCPE 时含 FCPE）
    val baseFcpe = remember(v) { vm.voiceExportBase(v).names.contains(com.taocrypt.micmask.ModelStore.FCPE) }
    val baseMb = remember(v) { (vm.voiceExportBytes(v, true) - vm.voiceExportBytes(v, false)) / 1048576f }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        // 先关弹窗再 launch 会让这个 launcher 随弹窗一起注销，选完位置收不到结果：SAF 已建好空文件，导出却从没开始（0 B zip）
        if (uri != null) vm.exportVoiceTo(v, uri, withBase, withCfg && hasCfg)
        onDismiss()
    }
    WindowDialog(show = true, title = tr("导出音色"),
        summary = tr("请勿传播未经授权的角色/真人音色。导出的 zip 可在另一台手机「导入模型」直接导入（含显示名与检索索引），本机测速与 NPU 缓存不会打包。"),
        onDismissRequest = onDismiss) {
        Column {
            Text(tr("「{0}」约 {1} MB", vm.voiceLabel(v), "%.1f".format(mb)), fontSize = 14.sp)
            SwitchPreference(checked = withBase, onCheckedChange = { withBase = it }, title = tr("同时打包基础模型"),
                summary = if (baseFcpe) tr("HuBERT / RMVPE / FCPE（该音色音高算法是 FCPE），约 {0} MB；对方还没有基础模型时才需要", "%.0f".format(baseMb))
                    else tr("HuBERT / RMVPE（选 FCPE 音高算法时另含 FCPE），约 {0} MB；对方还没有基础模型时才需要", "%.0f".format(baseMb)))
            if (cfgOn) SwitchPreference(checked = withCfg && hasCfg, onCheckedChange = { withCfg = it }, enabled = hasCfg, title = tr("附带该音色的配置"),
                summary = if (hasCfg) tr("音高、共振峰、检索、保护、响度、增益、音高算法、相位锁定；对方导入后自动用这套设置")
                    else tr("这个音色还没有单独配置"))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("保存到文件"), onClick = { saver.launch(vm.voiceExportName(v)) }, modifier = Modifier.weight(1f))
                TextButton(tr("分享"), onClick = {
                    onDismiss()
                    vm.exportVoiceForShare(v, withBase, withCfg && hasCfg) { f ->
                        if (f != null) runCatching {
                            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                            val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            send.clipData = android.content.ClipData.newRawUri(f.name, uri)
                            ctx.startActivity(Intent.createChooser(send, tr("分享音色")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }.onFailure { com.taocrypt.micmask.L.w("导出音色：唤起分享失败 ${it.message}") }
                    }
                }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

// ------------------------------------------------------------------ 音调变声

// ------------------------------------------------------------------ 效果链参数（音调页、声卡页共用一条链，对三种模式都生效）

private class FxCtl(val label: String, val idx: Int, val min: Float, val max: Float, val unit: String = "") {
    fun norm(v: Float) = ((v - min) / (max - min)).coerceIn(0f, 1f)
    fun denorm(n: Float) = min + (max - min) * n
    fun show(v: Float): String = when (unit) {
        "dB" -> "${if (v > 0) "+" else ""}${v.roundToInt()}dB"
        "Hz" -> if (v <= 25f) tr("关") else "${v.roundToInt()}Hz"
        "ms" -> "${v.roundToInt()}ms"
        "gate" -> if (v <= -79f) tr("关") else "${v.roundToInt()}dB"
        "hum" -> when (v.roundToInt()) { 1 -> "50Hz"; 2 -> "60Hz"; else -> tr("关") }
        "off0" -> if (v <= 0.005f) tr("关") else "${(norm(v) * 100).roundToInt()}"
        else -> "${(norm(v) * 100).roundToInt()}"
    }
}

private val ctlReverb = FxCtl("混响", FxChain.P_REVERB, 0f, 1f)
private val ctlRoom = FxCtl("房间", FxChain.P_ROOM, 0f, 1f)
private val ctlEcho = FxCtl("回声", FxChain.P_ECHO, 0f, 1f)
private val ctlEchoMs = FxCtl("延时", FxChain.P_ECHO_MS, 60f, 600f, "ms")
private val ctlEchoFb = FxCtl("反馈", FxChain.P_ECHO_FB, 0f, 0.85f)
private val ctlChorus = FxCtl("合唱", FxChain.P_CHORUS, 0f, 1f)
private val ctlComp = FxCtl("压缩", FxChain.P_COMP, 0f, 1f)
private val ctlDrive = FxCtl("激励", FxChain.P_DRIVE, 0f, 1f)
private val ctlSub = FxCtl("低音炮", FxChain.P_DUCK, 0f, 1f)
private val ctlGate = FxCtl("噪声门", FxChain.P_GATE, -80f, -30f, "gate")
private val ctlLowCut = FxCtl("低切", FxChain.P_LOWCUT, 20f, 400f, "Hz")
private val ctlLow = FxCtl("低", FxChain.P_LOW, -12f, 12f, "dB")
private val ctlMid = FxCtl("中", FxChain.P_MID, -12f, 12f, "dB")
private val ctlHigh = FxCtl("高", FxChain.P_HIGH, -12f, 12f, "dB")
private val ctlOut = FxCtl("总输出", FxChain.P_OUT, -12f, 12f, "dB")
private val ctlPre = FxCtl("爆音", FxChain.P_PREAMP, 0f, 36f, "dB")
private val ctlCrush = FxCtl("全损", FxChain.P_CRUSH, 0f, 1f)
private val ctlDenoise = FxCtl("降噪", FxChain.P_DENOISE, 0f, 1f, "off0")
private val ctlHum = FxCtl("去嗡", FxChain.P_HUM, 0f, 2f, "hum")
private val ctlTube = FxCtl("电子管", FxChain.P_TUBE, 0f, 1f)
private val ctlBass = FxCtl("动态低音", FxChain.P_BASS, 0f, 1f)
private val ctlLimTh = FxCtl("限幅", FxChain.P_LIM_TH, -24f, -0.5f, "dB")
private val ctlLimRel = FxCtl("释放", FxChain.P_LIM_REL, 10f, 500f, "ms")

internal fun fx(vararg kv: Pair<Int, Float>): FloatArray = FxChain.neutral().also { a -> kv.forEach { (k, v) -> a[k] = v } }

internal class VoicePreset(val name: String, val semis: Float, val fx: FloatArray)
internal val pitchPresets = listOf(
    VoicePreset("原声", 0f, fx()),
    VoicePreset("男变女", 5f, fx(FxChain.P_HIGH to 3f, FxChain.P_LOW to -3f, FxChain.P_LOWCUT to 120f)),
    VoicePreset("萝莉", 9f, fx(FxChain.P_HIGH to 5f, FxChain.P_LOW to -6f, FxChain.P_LOWCUT to 180f)),
    VoicePreset("御姐", 3f, fx(FxChain.P_MID to 2f, FxChain.P_REVERB to 0.12f, FxChain.P_COMP to 0.3f)),
    VoicePreset("女变男", -5f, fx(FxChain.P_LOW to 4f, FxChain.P_HIGH to -2f)),
    VoicePreset("大叔", -7f, fx(FxChain.P_LOW to 5f, FxChain.P_HIGH to -4f, FxChain.P_COMP to 0.4f)),
    VoicePreset("怪兽", -12f, fx(FxChain.P_LOW to 6f, FxChain.P_DRIVE to 0.35f, FxChain.P_REVERB to 0.25f, FxChain.P_ROOM to 0.8f)),
    VoicePreset("机器人", 0f, fx(FxChain.P_CHORUS to 1f, FxChain.P_DRIVE to 0.25f, FxChain.P_ECHO to 0.3f, FxChain.P_ECHO_MS to 60f, FxChain.P_ECHO_FB to 0.6f)),
    VoicePreset("电话音", 0f, fx(FxChain.P_LOWCUT to 400f, FxChain.P_HIGH to -12f, FxChain.P_MID to 6f, FxChain.P_DRIVE to 0.2f)),
)

internal val cardPresets = listOf(
    "原声" to fx(),
    // KTV（空间类）：混响 + 回声为主不变，只加轻降噪；原「高 +2」改到 15 段 6.3k/10k/16k，旧三段归 0
    "KTV" to fx(FxChain.P_REVERB to 0.45f, FxChain.P_ROOM to 0.65f, FxChain.P_ECHO to 0.18f, FxChain.P_ECHO_MS to 180f, FxChain.P_COMP to 0.35f,
        FxChain.P_DENOISE to 0.3f, FxChain.P_EQ0 + 12 to 2f, FxChain.P_EQ0 + 13 to 2f, FxChain.P_EQ0 + 14 to 1.5f),
    // 唱歌（人声 + 空间）：混响 / 合唱 / 压缩不变，加轻降噪与轻去齿音（高频提升易齿音），不加 AGC（保留演唱强弱）；「高 +3」改 15 段
    "唱歌" to fx(FxChain.P_REVERB to 0.35f, FxChain.P_ROOM to 0.55f, FxChain.P_CHORUS to 0.25f, FxChain.P_COMP to 0.45f, FxChain.P_LOWCUT to 90f,
        FxChain.P_DENOISE to 0.3f, FxChain.P_DES_AMT to 0.3f, FxChain.P_EQ0 + 12 to 3f, FxChain.P_EQ0 + 13 to 3f, FxChain.P_EQ0 + 14 to 2f),
    // 喊麦（说话类）：长回声 + 激励 + 重压缩不变；加降噪与低切（大声喊时底噪跟着被压缩抬起）、去齿音、AGC、软削波；「中 +4」改 1–2.5 kHz 三段
    "喊麦" to fx(FxChain.P_ECHO to 0.45f, FxChain.P_ECHO_MS to 320f, FxChain.P_ECHO_FB to 0.45f, FxChain.P_DRIVE to 0.3f, FxChain.P_COMP to 0.7f, FxChain.P_REVERB to 0.2f,
        FxChain.P_DENOISE to 0.4f, FxChain.P_LOWCUT to 100f, FxChain.P_DES_AMT to 0.4f, FxChain.P_AGC to 1f, FxChain.P_SOFTCLIP to 0.4f,
        FxChain.P_EQ0 + 8 to 2f, FxChain.P_EQ0 + 9 to 4f, FxChain.P_EQ0 + 10 to 2f),
    // 炸麦（特效类，test17 起由「炸房」改名，参数不变）：刻意的爆音 + 全损 + 三段拉满就是它的风格，原样保留；不加降噪 / AGC（会把失真压回正常）
    "炸麦" to fx(FxChain.P_GATE to -80f, FxChain.P_LOWCUT to 260f, FxChain.P_LOW to 12f, FxChain.P_MID to 12f, FxChain.P_HIGH to 12f, FxChain.P_DRIVE to 0.603f, FxChain.P_COMP to 0.401f, FxChain.P_CHORUS to 0f, FxChain.P_ECHO to 0f, FxChain.P_ECHO_MS to 250f, FxChain.P_ECHO_FB to 0.85f, FxChain.P_REVERB to 0f, FxChain.P_ROOM to 0.5f, FxChain.P_OUT to 12f, FxChain.P_DUCK to 0.798f, FxChain.P_CRUSH to 1f, FxChain.P_PREAMP to 36f),
    // 主播（说话 + 底噪类）：门 / 低切 / 少量混响不变；加降噪、门 VAD 与侧链高通、去齿音、AGC、软削波（压缩 0.5→0.4）；「低/高 +2」改 15 段：100/160 Hz 厚、250 Hz 去浑、4k 清晰、6.3k/10k 空气
    "主播" to fx(FxChain.P_GATE to -50f, FxChain.P_LOWCUT to 80f, FxChain.P_COMP to 0.4f, FxChain.P_REVERB to 0.08f,
        FxChain.P_DENOISE to 0.5f, FxChain.P_GATE_VAD to 0.5f, FxChain.P_GATE_HP to 100f, FxChain.P_DES_AMT to 0.4f, FxChain.P_AGC to 1f, FxChain.P_SOFTCLIP to 0.3f,
        FxChain.P_EQ0 + 3 to 2f, FxChain.P_EQ0 + 4 to 1f, FxChain.P_EQ0 + 5 to -1f, FxChain.P_EQ0 + 11 to 1f, FxChain.P_EQ0 + 12 to 2f, FxChain.P_EQ0 + 13 to 2f),
    // 大厅（空间类）：大混响不变，只加轻降噪（混响会把底噪一起拉长）
    "大厅" to fx(FxChain.P_REVERB to 0.6f, FxChain.P_ROOM to 1f, FxChain.P_DENOISE to 0.3f),
)

@Composable
private fun PresetRow(names: List<String>, selected: String, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(PagePad), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { i, n ->
            TextButton(n, onClick = { onPick(i) },
                colors = if (selected == n) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
        }
    }
}

@Composable
private fun FxSlider(vm: MainViewModel, st: UiState, c: FxCtl) {
    val v = st.fx[c.idx]
    Column(Modifier.padding(vertical = 6.dp)) {
        Row { Text(tr(c.label), Modifier.weight(1f), fontSize = 14.sp); Text(c.show(v), fontSize = 13.sp, color = Summary) }
        Slider(value = c.norm(v), onValueChange = { vm.setFx(1, c.idx, c.denorm(it)) })
    }
}

private fun LazyListScope.pitchPage(vm: MainViewModel, st: UiState) {
    item { HeroCard(vm, st, 1) }
    item { SectionHead(tr("声线预设"), vm, st) }
    item {
        PresetBar(vm, st, 1, pitchPresets.map { it.name }) { i ->
            val p = pitchPresets[i]; vm.setPitchSemis(p.semis); vm.applyFxPreset(1, p.name, p.fx)
        }
    }
    item { SmallTitle(tr("音调与音量")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad).animateContentSize()) {
            Column(Modifier.padding(16.dp)) {
                var pitchInput by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("音调"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text(tr("{0} 半音", fmtSigned(st.pitchSemis)), color = Summary, modifier = Modifier.clickable { pitchInput = true })
                    // 重置回当前预设的音调（内置或自建预设），没有对应预设时回 0
                    val baseSemis = pitchPresets.firstOrNull { it.name == st.fxPreset }?.semis
                        ?: st.userPresets[1].orEmpty().firstOrNull { it.name == st.fxPreset }?.semis ?: 0f
                    if (st.pitchSemis != baseSemis) Text(tr("  重置"), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.clickable { vm.setPitchSemis(baseSemis) })
                }
                // 第 6 轮：±24 半音、精度 0.1；超过 ±12 当怪声特效（升调时加抗混叠低通）
                Slider(value = st.pitchSemis.coerceIn(-24f, 24f), onValueChange = { vm.setPitchSemis(snapTo(it, 0.1f)) }, valueRange = -24f..24f)
                if (kotlin.math.abs(st.pitchSemis) > 12f) Text(tr("怪声特效：超过 ±12 半音，声音会明显失真（升调时自动加抗混叠）"), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                if (pitchInput) NumberInputDialog(tr("音调"), tr("半音"), st.pitchSemis, -24f, 24f, 0.1f, { pitchInput = false }) { vm.setPitchSemis(it) }
                Spacer(Modifier.height(14.dp))
                GainBody(vm, 1, st.pitchGain)
            }
        }
    }
    item { SmallTitle(tr("音色")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                FxSlider(vm, st, FxCtl(tr("厚度（低频）"), FxChain.P_LOW, -12f, 12f, "dB"))
                FxSlider(vm, st, FxCtl(tr("清晰度（中频）"), FxChain.P_MID, -12f, 12f, "dB"))
                FxSlider(vm, st, FxCtl(tr("明亮度（高频）"), FxChain.P_HIGH, -12f, 12f, "dB"))
                FxSlider(vm, st, FxCtl(tr("去闷（低切）"), FxChain.P_LOWCUT, 20f, 400f, "Hz"))
                FxSlider(vm, st, FxCtl(tr("沙哑（激励）"), FxChain.P_DRIVE, 0f, 1f))
                FxSlider(vm, st, FxCtl(tr("空间感（混响）"), FxChain.P_REVERB, 0f, 1f))
                FxSlider(vm, st, FxCtl(tr("底噪抑制（噪声门）"), FxChain.P_GATE, -80f, -30f, "gate"))
                Text(tr("当前：{0}。只作用于普通变声模式，和声卡互不影响；AI 变声的「后期效果」选了「普通变声」时也会套用这里的音色（不含音调）。", tr(st.fxPreset)), fontSize = 12.sp, color = Summary)
            }
        }
    }
}

// ------------------------------------------------------------------ 虚拟声卡

private fun LazyListScope.soundCardPage(vm: MainViewModel, st: UiState) {
    if (st.speakerMode && !st.liveOn) {
        item {
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 12.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text(tr("声卡需要 Shizuku"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(tr("当前是外放模式：没有 Shizuku 授权时，变声和语音改为扬声器外放，声卡效果不可用。授权 Shizuku 后即可使用。"),
                        fontSize = 13.sp, color = Summary)
                    Spacer(Modifier.height(10.dp))
                    TextButton(tr("授权 Shizuku"), onClick = { vm.requestShizuku() }, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
        return
    }
    item { HeroCard(vm, st, 2) }
    item { SoundCardRack(vm, st) }
    if (st.aiPostFx == com.taocrypt.micmask.AiPostFx.CARD) item(key = "card_ai_postfx") {
        Text(tr("AI 变声的「后期效果」选了「虚拟声卡」：这里的参数也会套到 AI 输出上，AI 变声中改动即时生效。"),
            Modifier.fillMaxWidth().padding(PagePad).padding(top = 6.dp), fontSize = 12.sp, color = Summary)
    }
}

@Composable
private fun KnobRow(vm: MainViewModel, st: UiState, ctls: List<FxCtl>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        ctls.forEach { c -> Knob(tr(c.label), c.norm(st.fxCard[c.idx]), size = if (ctls.size > 3) 56.dp else 64.dp, text = c.show(st.fxCard[c.idx]), reset = c.norm(FxChain.neutral()[c.idx])) { vm.setFx(2, c.idx, c.denorm(it)) } }
    }
}

private val ctlDesAmt = FxCtl("去齿音", FxChain.P_DES_AMT, 0f, 1f, "off0")
private val ctlDesTh = FxCtl("齿音阈值", FxChain.P_DES_TH, -50f, 0f, "dB")
private val ctlDesF = FxCtl("齿音频率", FxChain.P_DES_F, 3000f, 10000f, "Hz")
private val ctlAgcTgt = FxCtl("目标电平", FxChain.P_AGC_TGT, -30f, -6f, "dB")
private val ctlAgcMax = FxCtl("最大增益", FxChain.P_AGC_MAX, 0f, 30f, "dB")
private val ctlAgcSpd = FxCtl("调整速度", FxChain.P_AGC_SPD, 0f, 1f)
private val ctlGateHp = FxCtl("门侧链高通", FxChain.P_GATE_HP, 20f, 500f, "Hz")
private val ctlGateVad = FxCtl("门语音阈值", FxChain.P_GATE_VAD, 0f, 1f, "off0")
private val ctlSoftClip = FxCtl("软削波", FxChain.P_SOFTCLIP, 0f, 1f, "off0")
private val ctlOutWide = FxCtl("输出增益", FxChain.P_OUT, -24f, 24f, "dB")

/** 一张模块卡：哪些参数算「在用」、关掉时回中性、再打开时恢复上次的值（没有就用默认） */
private class FxModule(val title: String, val idxs: IntArray, val defaults: Map<Int, Float>)
private val modClean = FxModule("清理", intArrayOf(FxChain.P_DENOISE, FxChain.P_HUM, FxChain.P_GATE, FxChain.P_GATE_HP, FxChain.P_GATE_VAD), mapOf(FxChain.P_DENOISE to 0.7f))
private val modEq = FxModule("均衡", intArrayOf(FxChain.P_LOWCUT, FxChain.P_LOW, FxChain.P_MID, FxChain.P_HIGH) + IntArray(FxChain.EQ_N) { FxChain.P_EQ0 + it }, mapOf(FxChain.P_LOWCUT to 80f))
private val modDyn = FxModule("动态", intArrayOf(FxChain.P_COMP, FxChain.P_AGC, FxChain.P_AGC_TGT, FxChain.P_AGC_MAX, FxChain.P_AGC_SPD, FxChain.P_DES_AMT, FxChain.P_DES_TH, FxChain.P_DES_F), mapOf(FxChain.P_COMP to 0.35f))
private val modTone = FxModule("音色", intArrayOf(FxChain.P_DRIVE, FxChain.P_TUBE, FxChain.P_BASS, FxChain.P_DUCK, FxChain.P_PREAMP, FxChain.P_CRUSH), mapOf(FxChain.P_TUBE to 0.3f))
private val modSpace = FxModule("空间", intArrayOf(FxChain.P_CHORUS, FxChain.P_ECHO, FxChain.P_ECHO_MS, FxChain.P_ECHO_FB, FxChain.P_REVERB, FxChain.P_ROOM), mapOf(FxChain.P_REVERB to 0.25f))
private val modOut = FxModule("输出", intArrayOf(FxChain.P_OUT, FxChain.P_SOFTCLIP, FxChain.P_LIM_TH, FxChain.P_LIM_REL), mapOf(FxChain.P_SOFTCLIP to 0.3f))
/** 只决定参数、本身不出声的项不算「在用」 */
private val PARAM_ONLY = setOf(FxChain.P_ECHO_MS, FxChain.P_ECHO_FB, FxChain.P_ROOM, FxChain.P_LIM_TH, FxChain.P_LIM_REL, FxChain.P_DES_TH, FxChain.P_DES_F,
    FxChain.P_AGC_TGT, FxChain.P_AGC_MAX, FxChain.P_AGC_SPD, FxChain.P_GATE_HP, FxChain.P_GATE_VAD)
private fun FxModule.isOn(p: List<Float>): Boolean { val n = FxChain.neutral(); return idxs.any { it !in PARAM_ONLY && kotlin.math.abs(p[it] - n[it]) > 1e-3f } }

@Composable
private fun ModCard(title: String, latency: String, on: Boolean, onToggle: (Boolean) -> Unit, autoOff: Boolean = false, menu: List<Pair<String, () -> Unit>> = emptyList(), content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(on) }
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 10.dp).animateContentSize()) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 16.dp, end = ModHeadEnd), verticalAlignment = Alignment.CenterVertically) {
                ModHeadTitle((if (open) "▾ " else "▸ ") + tr(title), menu)
                LatencyChip(latency)
                top.yukonga.miuix.kmp.basic.Switch(checked = on, onCheckedChange = { onToggle(it); if (it) open = true })
            }
            if (on && autoOff) AutoOffHint(tr("已因超时自动关闭：本机处理不过来，为保证声音不断已跳过此模块。关掉再打开此卡可重试。"))
            if (open) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
        }
    }
}

/**
 * test11：「高级（JamesDSP）」卡重排，结构与 kX 机架卡一致：
 * 标题栏（折叠 ▸/▾ + 「+N ms」胶囊 + ⋯ 菜单：从文件导入预设 / 恢复默认 + 总开关）→ 一行状态（已启用子效果数、作用于发送）→
 * 子效果按类分组折叠：空间 / 混响、低音 / 音色、限幅 / 输出、脚本（Liveprog）。每组标题带开关与启用计数（限幅常开无开关），
 * 组内参数统一「名称 + 数值 + 滑块」。默认只展开已启用的组，折叠状态记在 Prefs jdsp_grp_<组>。卡片折叠记在 jdsp_card_open。
 */
@Composable
private fun JdspCard(vm: MainViewModel, st: UiState, onImport: () -> Unit, onEel: () -> Unit) {
    val j = st.jdsp
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pf = remember { com.taocrypt.micmask.Prefs.main(ctx) }
    var open by remember { mutableStateOf(pf.getBoolean("jdsp_card_open", j.on)) }
    val setOpen = { v: Boolean -> open = v; pf.edit().putBoolean("jdsp_card_open", v).apply() }
    val autoOff = st.fxAutoOff and com.taocrypt.micmask.inject.OverrunGuard.BIT_JDSP != 0
    val subs = listOf(j.reverbOn, j.bassOn, j.tubeOn, j.liveOn)
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 10.dp).animateContentSize()) {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { setOpen(!open) }.padding(start = 16.dp, end = ModHeadEnd), verticalAlignment = Alignment.CenterVertically) {
                // test13：标题 → ⋯ → 弹性空白 → 延迟胶囊 → 总开关（各模块卡一致）；test14：标题先占满再省略，不再被弹性空白分走一半而截断
                ModHeadTitle((if (open) "▾ " else "▸ ") + tr("高级（JamesDSP）"),
                    listOf(tr("从文件导入预设") to onImport, tr("恢复默认") to { vm.setJdsp(com.taocrypt.micmask.inject.JdspCfg(on = j.on)) }))
                LatencyChip(if (j.on) tr("约 +0 ms") else tr("0 ms"))
                Switch(checked = j.on, onCheckedChange = { vm.setJdsp(j.copy(on = it)); if (it) setOpen(true) })
            }
            val status = listOf(tr("已启用 {0} / {1} 个子效果", subs.count { it }, subs.size), tr("作用于发送（对方能听到）")).joinToString(" · ")
            Text(status, Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary, maxLines = 2)
            if (j.on && autoOff) AutoOffHint(tr("已因超时自动关闭：本机处理不过来，为保证声音不断已跳过此模块。关掉再打开此卡可重试。"))
            if (!com.taocrypt.micmask.inject.JamesDsp.available) Text(tr("本机加载 JamesDSP 引擎失败，此卡不生效。"), Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
            if (!open) return@Column
            JdspGroup("space", tr("空间 / 混响"), listOf(j.reverbOn), { vm.setJdsp(j.copy(reverbOn = it)) }) {
                Text(tr("混响（progenitor）") + " · " + tr(com.taocrypt.micmask.inject.JdspCfg.REVERB_PRESETS.getOrElse(j.reverbPreset) { "默认" }), fontSize = 13.sp, color = Summary)
                // test13：小一号的选项小卡，选中高亮，换行排列（不再横向滚动 / 溢出）
                ChipGrid(com.taocrypt.micmask.inject.JdspCfg.REVERB_PRESETS.map { tr(it) }, j.reverbPreset) { i -> vm.setJdsp(j.copy(reverbPreset = i, reverbOn = true)) }
            }
            JdspGroup("tone", tr("低音 / 音色"), listOf(j.bassOn, j.tubeOn), { vm.setJdsp(j.copy(bassOn = it, tubeOn = it)) }) {
                JdspSwitchRow(tr("动态低音"), j.bassOn) { vm.setJdsp(j.copy(bassOn = it)) }
                JdspSlider(tr("低音增益"), j.bassGain, 0f, 15f, fmtDb(j.bassGain), j.bassOn) { vm.setJdsp(j.copy(bassGain = it)) }
                JdspSwitchRow(tr("电子管"), j.tubeOn) { vm.setJdsp(j.copy(tubeOn = it)) }
                JdspSlider(tr("电子管驱动"), j.tubeDb, -3f, 12f, fmtDb(j.tubeDb), j.tubeOn) { vm.setJdsp(j.copy(tubeDb = it)) }
            }
            JdspGroup("lim", tr("限幅 / 输出"), emptyList(), null) {
                JdspSlider(tr("限幅"), j.limTh, -12f, 0f, fmtDb(j.limTh), true) { vm.setJdsp(j.copy(limTh = it)) }
                JdspSlider(tr("释放"), j.limRel, 1f, 300f, "${j.limRel.roundToInt()} ms", true) { vm.setJdsp(j.copy(limRel = it)) }
            }
            JdspGroup("live", tr("脚本（Liveprog）"), listOf(j.liveOn), { if (j.live.isNotBlank()) vm.setJdsp(j.copy(liveOn = it)) else if (it) onEel() }) {
                // test13：设置行样式（与皮肤编辑器背景图行同一组件）：标题「脚本」+ 当前文件名，右侧小号描边「选择」，已选时另有 × 清除
                SetRow(tr("脚本"), if (j.live.isBlank()) tr("未选择") else j.liveName.ifEmpty { tr("脚本") }) {
                    SmallBtn(tr("选择"), outline = true, onClick = onEel)
                    if (j.live.isNotBlank()) SmallBtn("×") { vm.setJdsp(j.copy(live = "", liveName = "", liveOn = false)) }
                }
                Text(tr("liveprog 是 EEL2 脚本（@init / @sample），部分立体声脚本在单声道下效果会不同。"), fontSize = 12.sp, color = Summary)
            }
            Text(tr("JamesDSP 引擎接在声卡链末端：单声道复制成立体声处理后取左声道。"), Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary)
        }
    }
}

/** JamesDSP 卡的一组：标题（▸/▾ + 名称 + 启用计数 + 组开关）；[ons] 为空 = 常开无开关。默认展开已启用的组，记在 jdsp_grp_<key> */
@Composable
private fun JdspGroup(key: String, title: String, ons: List<Boolean>, onToggle: ((Boolean) -> Unit)?, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pf = remember { com.taocrypt.micmask.Prefs.main(ctx) }
    val anyOn = ons.isEmpty() || ons.any { it }
    var open by remember { mutableStateOf(if (pf.contains("jdsp_grp_$key")) pf.getBoolean("jdsp_grp_$key", false) else (ons.isNotEmpty() && anyOn)) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))) {
        Row(Modifier.fillMaxWidth().clickable { open = !open; pf.edit().putBoolean("jdsp_grp_$key", open).apply() }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text((if (open) "▾ " else "▸ ") + title, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(if (ons.isEmpty()) tr("常开") else "${ons.count { it }}/${ons.size}", fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 8.dp))
            if (onToggle != null) Switch(checked = ons.any { it }, onCheckedChange = { onToggle(it); if (it && !open) { open = true; pf.edit().putBoolean("jdsp_grp_$key", true).apply() } }, modifier = Modifier.scale(0.85f))
        }
        if (open) Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun JdspSwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.scale(0.78f))
    }
}

@Composable
private fun JdspSlider(label: String, v: Float, min: Float, max: Float, text: String, enabled: Boolean, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontSize = 13.sp, color = if (enabled) MiuixTheme.colorScheme.onSurface else Summary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(text, fontSize = 12.sp, color = Summary, maxLines = 1)
        }
        // test19：改用调音台（伴奏音量 / 闪避压低）同一个小号拖动条 ThinSlider（24 dp 高、3 dp 轨道、6 dp 拇指），数值范围与连续拖动不变
        val span = (max - min).takeIf { it > 0f } ?: 1f
        ThinSlider(value = (v.coerceIn(min, max) - min) / span, onValueChange = { onChange((min + it * span).coerceIn(min, max)) }, enabled = enabled)
    }
}

/** test11：模块卡标题栏右侧的延迟小胶囊（统一「+N ms」样式，不再单占一行） */
@Composable
internal fun LatencyChip(text: String) {
    val t = text.trim().let { if (it.firstOrNull()?.isDigit() == true) "+$it" else it }
    Box(Modifier.padding(start = 6.dp, end = 4.dp).background(MiuixTheme.colorScheme.secondaryContainer, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(t, fontSize = 11.sp, color = Summary, maxLines = 1)
    }
}

/** test14：插件页搜索框与排序按钮共用的高度 */
private val KX_SEARCH_H = 36.dp

/** test14：紧凑搜索框（单行、无浮动标签，空时显示占位），背景与排序按钮同色同圆角 */
@Composable
private fun CompactSearchField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val cs = MiuixTheme.colorScheme
    androidx.compose.foundation.text.BasicTextField(value = value, onValueChange = onChange, singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = cs.onSurface),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(cs.primary),
        modifier = modifier.height(KX_SEARCH_H).clip(RoundedCornerShape(8.dp)).background(cs.secondaryContainer).padding(horizontal = 10.dp),
        decorationBox = { inner ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, fontSize = 14.sp, color = cs.onSurfaceVariantSummary, maxLines = 1)
                inner()
            }
        })
}

/** test14：模块卡标题栏右端留白（原 16 dp，开关右侧显得空，收紧） */
internal val ModHeadEnd = 8.dp

/**
 * test14：模块卡标题 + ⋯：外层占满标题栏剩余宽度，标题在其中先完整显示、放不下才省略（之前标题 weight(fill=false) 与弹性空白平分剩余宽度，
 * 「高级（JamesDSP）」括号里被截断）；⋯ 紧跟标题。
 */
@Composable
internal fun androidx.compose.foundation.layout.RowScope.ModHeadTitle(text: String, menu: List<Pair<String, () -> Unit>>) {
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f, fill = false), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (menu.isNotEmpty()) MoreMenu(menu)
    }
}

/**
 * 标题栏「⋯」菜单（小号）。test13：弹窗锚定在 ⋯ 按钮正下方（左对齐按钮，靠屏幕边缘时向内收），宽度按内容（最宽一项）而不是全宽 / 屏幕中间；点外面关闭。
 */
@Composable
private fun MoreMenu(items: List<Pair<String, () -> Unit>>) {
    var show by remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box {
        Box(Modifier.padding(start = 2.dp).clip(RoundedCornerShape(10.dp)).clickable { show = true }.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Text("⋯", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        if (show) {
            val gap = with(density) { 4.dp.roundToPx() }
            val pos = remember(gap) { AnchorBelow(gap) }
            androidx.compose.ui.window.Popup(popupPositionProvider = pos, onDismissRequest = { show = false },
                properties = androidx.compose.ui.window.PopupProperties(focusable = true)) {
                Column(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).widthIn(min = 120.dp, max = 260.dp)
                    .shadow(6.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
                    items.forEach { (label, run) ->
                        Text(label, Modifier.fillMaxWidth().clickable { show = false; run() }.padding(horizontal = 16.dp, vertical = 10.dp), fontSize = 14.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** 弹窗放在锚点正下方、与锚点左边对齐；超出窗口右边就向左收，下面放不下就放到锚点上方 */
private class AnchorBelow(private val gap: Int) : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                                   layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset {
        val x = anchorBounds.left.coerceAtMost(windowSize.width - popupContentSize.width - gap).coerceAtLeast(gap)
        val below = anchorBounds.bottom + gap
        val y = if (below + popupContentSize.height <= windowSize.height) below else (anchorBounds.top - gap - popupContentSize.height).coerceAtLeast(0)
        return androidx.compose.ui.unit.IntOffset(x, y)
    }
}

/**
 * feat/kx-rack：声卡「kX 机架」卡（test10 重排）。
 * 顶部：总开关、当前机架名（跑马灯）+ 上一套 / 下一套、一行状态（负载 / 延迟，约 1 s 轮询注入进程）、合并的一条可关闭提示条；
 * 下面分段标签：机架（列表 / 导入 / 改名 / 删除 / 恢复）、插件（逐插件状态与参数滑块、固定到首页）、外观（悬浮调音台与皮肤）。
 */
@Composable
private fun KxRackCard(vm: MainViewModel, st: UiState) {
    val miss = rememberImportMiss()
    ImportMissDialog(miss)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importKx(u) else miss.value = tr("机架") }
    val pick = { picker.launch(arrayOf("application/octet-stream", "text/plain", "*/*")) }
    val has = st.kxCur.isNotEmpty()
    val on = st.kxOn && has
    val autoOff = st.fxAutoOff and com.taocrypt.micmask.inject.OverrunGuard.BIT_KX != 0
    // test11：整卡折叠（与其他模块卡一致：点标题栏切换；折叠时仍显示总开关与一行状态），记在 Prefs kx_card_open
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var open by remember { mutableStateOf(com.taocrypt.micmask.Prefs.main(ctx).getBoolean("kx_card_open", true)) }
    val setOpen = { v: Boolean -> open = v; com.taocrypt.micmask.Prefs.main(ctx).edit().putBoolean("kx_card_open", v).apply() }
    // test13：打开 kX 时说明悬浮调音台跟随总开关（原「外观」页里的说明行），可勾「不再提醒」（Prefs kx_mixer_tip_off；悬浮窗设置「恢复默认」时清掉）
    var mixerTip by remember { mutableStateOf(false) }
    if (mixerTip) {
        var never by remember { mutableStateOf(false) }
        WindowDialog(show = true, title = tr("kX机架悬浮窗"), summary = tr("打开 kX 即显示 kX机架悬浮窗；「最小化」收成侧边方块，关掉 kX 一并关闭。"), onDismissRequest = { mixerTip = false }) {
            Column {
                Row(Modifier.fillMaxWidth().clickable { never = !never }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(state = ToggleableState(never), onClick = { never = !never })
                    Text(tr("不再提醒"), fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
                }
                TextButton(tr("知道了"), onClick = { if (never) com.taocrypt.micmask.Prefs.main(ctx).edit().putBoolean("kx_mixer_tip_off", true).apply(); mixerTip = false },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 10.dp).animateContentSize()) {
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { setOpen(!open) }.padding(start = 16.dp, end = ModHeadEnd), verticalAlignment = Alignment.CenterVertically) {
                ModHeadTitle((if (open) "▾ " else "▸ ") + tr("kX 机架"), emptyList())
                LatencyChip(tr("0 ms"))
                Switch(checked = on, onCheckedChange = {
                    if (it && !has) pick() else vm.setKxOn(it); if (it) setOpen(true)
                    if (it && !com.taocrypt.micmask.Prefs.main(ctx).getBoolean("kx_mixer_tip_off", false)) mixerTip = true
                })
            }
            if (!open) { KxStatusLine(vm, st, on); return@Column }
            // 当前机架名（test11：去掉两侧上一套 / 下一套，切换在「机架」页点选）
            Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                val cur = st.kxRacks.firstOrNull { it.id == st.kxCur }
                if (cur != null) MarqueeText(cur.name, Modifier.fillMaxWidth(), fontSize = 15.sp, key = "kxcur:" + cur.id)
                else Text(tr("还没有导入机架"), fontSize = 14.sp, color = Summary)
            }
            KxStatusLine(vm, st, on)
            KxHintStrip(st, has, autoOff)
            var tab by rememberSaveable { mutableIntStateOf(0) }
            KxTabs(listOf(tr("机架"), tr("插件"), tr("外观")), tab) { tab = it; vm.clearKxImport() }
            when (tab) {
                0 -> KxRackTab(vm, st, pick) { tab = 1 }
                1 -> KxPluginTab(vm, st)
                else -> KxMixerRow(vm, st)
            }
        }
    }
}

/** 一行状态：运行中显示 1 s 平均负载与端到端延迟；没在跑时显示插件支持情况 */
@Composable
private fun KxStatusLine(vm: MainViewModel, st: UiState, on: Boolean) {
    var meter by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(on, st.kxCur) {
        meter = null
        while (on) {
            meter = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { vm.kxMeter() }.getOrNull() }
            kotlinx.coroutines.delay(1000)
        }
    }
    val c = IntArray(3); st.kxItems.forEach { if (it.status in 0..2) c[it.status]++ }
    val counts = tr("已支持 {0} · 近似 {1} · 跳过 {2}", c[0], c[1], c[2])
    val m = meter
    val text = when {
        st.kxCur.isEmpty() -> tr("导入 kX 调音台「保存设置」导出的 .kx 后可用")
        !on -> tr("已关闭") + " · " + counts
        m == null -> tr("等待注入（开始实时变声或声卡模式后运行）") + " · " + counts
        else -> {
            val load = (m.getOrNull(3)?.takeIf { it >= 0f } ?: m.getOrNull(2) ?: 0f).toInt()
            val parts = arrayListOf(tr("负载 {0}%", load))
            if (m.size >= 11 && m[6] >= 0f) {
                val total = m[6] + maxOf(0f, m[7]) + maxOf(0f, m[8]) + maxOf(0f, m[9]) + maxOf(0f, m[10])
                parts += tr("延迟 {0}{1} ms", if (m[8] > 0f || m[10] > 0f) tr("约 ") else "", total.toInt())
            }
            if ((m.getOrNull(5) ?: 0f) >= 1f) parts += tr("已被超时旁路")
            tr("运行中") + " · " + parts.joinToString(" · ")
        }
    }
    Text(text, Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary)
}

/** 原先分散的几条提示合成一条，可关闭；内容变了（换机架 / 新警告）会重新出现 */
@Composable
private fun KxHintStrip(st: UiState, has: Boolean, autoOff: Boolean) {
    val msgs = ArrayList<String>()
    if (!com.taocrypt.micmask.kx.KxNative.available) msgs += tr("本机加载 kX 解释器失败，此卡不生效。")
    if (st.kxOn && has && autoOff) msgs += tr("已因超时自动关闭：本机处理不过来，为保证声音不断已跳过此模块。关掉再打开此卡可重试。")
    if (st.kxJustImported) msgs += tr("已导入并设为当前机架。")
    if (has && st.kxGainHigh) msgs += tr("这套机架总增益估计偏高（约 {0} dB），可能爆音；可在「插件」里调低输出 / 增益类参数。", (if (st.kxGainDb >= 0) "+" else "") + "%.1f".format(st.kxGainDb))
    if (has) st.kxItems.filter { it.tail == com.taocrypt.micmask.kx.KxUi.TAIL_ECHO }.map { it.name }.distinct().takeIf { it.isNotEmpty() }?.let { echo ->
        msgs += tr("这套里有回声插件 {0}（延迟 + 反馈）：只旁路混响仍会听到一串逐渐变小的重复尾巴，要去掉请一并旁路它。", echo.joinToString("、"))
    }
    if (msgs.isEmpty()) return
    val sig = msgs.joinToString("\n")
    var closed by rememberSaveable { mutableStateOf("") }
    if (closed == sig) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).background(MiuixTheme.colorScheme.secondaryContainer, RoundedCornerShape(10.dp)).padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Top) {
        Text("⚠ " + msgs.joinToString("\n• ", prefix = if (msgs.size > 1) "• " else ""), Modifier.weight(1f), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSecondaryContainer)
        Text("✕", Modifier.clickable { closed = sig }.padding(horizontal = 10.dp, vertical = 2.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.onSecondaryContainer)
    }
}

/** 分段标签 */
@Composable
private fun KxTabs(labels: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).background(MiuixTheme.colorScheme.secondaryContainer, RoundedCornerShape(11.dp)).padding(2.dp)) {
        labels.forEachIndexed { i, l ->
            val s = i == sel
            Box(Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (s) MiuixTheme.colorScheme.primary else Color.Transparent).clickable { onSel(i) }.padding(vertical = 5.dp),
                contentAlignment = Alignment.Center) {
                Text(l, fontSize = 13.sp, color = if (s) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

/**
 * 「机架」页：已保存的几套（[ManagedList]）+ 说明。test13：「导入机架」移到列表标题栏右侧小号按钮；「整套恢复导入值」移进单项菜单，
 * 参数改过（与导入值不同）的机架卡片打「已改」小标签；连点两下机架卡片 = 设为当前并切到「插件」页。
 */
@Composable
private fun KxRackTab(vm: MainViewModel, st: UiState, pick: () -> Unit, openPlugins: () -> Unit) {
    val has = st.kxCur.isNotEmpty()
    if (st.kxRacks.isNotEmpty()) KxRackList(vm, st, pick, openPlugins)
    else Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("机架 (.kx/.kxrack)"), Modifier.weight(1f), fontSize = 13.sp, color = Summary)
        MiniBtn(tr("导入机架"), primary = true, onClick = pick)
    }
    if (has && st.kxLegacyOrig) Text(tr("这套是旧版本保存的，没有导入时的参数副本：「恢复导入值」恢复到本版首次载入它时的参数。重新导入 .kx 可得到真正的导入值。"),
        Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary)
    Text(tr("运行 kX 驱动的 FX8010 插件微码（逐样本处理，0 延迟），接在上面的声卡效果之后、JamesDSP 之前。导入 kX 调音台「保存设置」导出的 .kx；近似 = 能运行但部分参数按推断换算或硬件相关项不适用；跳过 = 找不到该插件的微码，按直通旁路。"),
        Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary)
}

/**
 * 机架列表（test12 起用共用的 [ManagedList]）：卡片 / 列表两种布局（Prefs kx_rack_layout）、多时折叠（当前项始终可见）、
 * 拖动排序与置顶（kx_rack_order / kx_rack_pins）、长按多选批量删除 / 导出分享（.kxrack）、单项菜单 复制 / 整套恢复导入值 / 重命名 / 分享 / 删除。
 */
@Composable
private fun KxRackList(vm: MainViewModel, st: UiState, pick: () -> Unit, openPlugins: () -> Unit) {
    fun stat(e: com.taocrypt.micmask.kx.KxStore.Entry): String {
        val n = e.counts.sum()
        return tr("{0} 个插件", n) + (if (e.counts.getOrElse(1) { 0 } > 0) " · " + tr("近似 {0}", e.counts[1]) else "") + (if (e.counts.getOrElse(2) { 0 } > 0) " · " + tr("跳过 {0}", e.counts[2]) else "")
    }
    // 当前那套以内存里的编辑副本为准（参数刚改、还没落盘时也能打标签）
    fun changed(e: com.taocrypt.micmask.kx.KxStore.Entry) = if (e.id == st.kxCur) st.kxItems.any { !it.imported } else e.changed
    ManagedList(tr("机架 (.kx/.kxrack)"), "kx_rack_layout", st.kxRacks.map { MItem(it.id, it.name, stat(it), tag = if (changed(it)) tr("已改") else null) }, st.kxCur, st.kxRackPins,
        onSelect = { vm.selectKx(it) }, onMove = { a, b -> vm.moveKxRack(a, b) }, onPin = { vm.pinKxRack(it) },
        onRename = { id, n -> vm.renameKx(id, n) }, onDelete = { vm.deleteKxMany(it) }, onShare = { vm.shareKxRacks(it) },
        headerActions = listOf(tr("导入机架") to pick),
        menuActs = { e ->
            val entry = st.kxRacks.firstOrNull { it.id == e.id }
            listOf(MAct(tr("复制")) { vm.copyKxRack(e.id) },
                MAct(tr("恢复"), entry != null && changed(entry)) { vm.restoreKxRack(e.id) })
        },
        onOpen = { e -> if (e.id != st.kxCur) vm.selectKx(e.id); openPlugins() })
}

/** 「插件」页：逐插件状态、展开后参数滑块（开关类用开关）、固定到首页、恢复导入值 / 插件默认值 */
@Composable
private fun KxPluginTab(vm: MainViewModel, st: UiState) {
    if (st.kxCur.isEmpty()) { Text(tr("还没有导入机架"), Modifier.padding(horizontal = 18.dp), fontSize = 13.sp, color = Summary); return }
    val rack = remember(st.kxCur, st.kxRev, st.kxItems) { vm.kxRack() }
    var pinRev by remember { mutableIntStateOf(0) }
    val pins = remember(st.kxCur, st.kxRev, pinRev) { vm.kxPins() }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pf = remember { com.taocrypt.micmask.Prefs.main(ctx) }
    var showAll by rememberSaveable(st.kxCur) { mutableStateOf(true) }
    // test11：可折叠搜索行 + 输入框右侧排序（与悬浮调音台共用 KxSort / KxSearch 与 km_sort_<id>）+ 单个「全部展开 / 全部折叠」切换
    var q by rememberSaveable(st.kxCur) { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(pf.getBoolean("kx_tab_search_open", true)) }
    var sort by remember(st.kxCur) { mutableIntStateOf(com.taocrypt.micmask.kx.KxSort.get(pf, st.kxCur)) }
    val sortName = when (sort) { com.taocrypt.micmask.kx.KxSort.ASC -> tr("名称正序"); com.taocrypt.micmask.kx.KxSort.DESC -> tr("名称倒序"); else -> tr("默认顺序") }
    val base = if (showAll) st.kxItems else st.kxItems.filter { it.status != com.taocrypt.micmask.kx.KxRack.OK || !it.imported }
    val list = com.taocrypt.micmask.kx.KxSort.view(base, q, sort, com.taocrypt.micmask.kx.KxSort.collator(), { it.name }) { it2, k ->
        rack?.slot(it2.pgm)?.let { sl -> com.taocrypt.micmask.kx.KxSearch.matches(sl, k) { t -> tr(t) } } ?: it2.name.lowercase().contains(k.lowercase()) }
    val pinned = pins.count { it != null }
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("首页旋钮已固定 {0} / {1}", pinned, com.taocrypt.micmask.kx.KxPins.N), Modifier.weight(1f), fontSize = 12.sp, color = Summary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        // test13：筛选改成小号 chip（选中 = 只看近似 / 跳过 / 改过的）
        TinyChip(tr("只看近似/跳过/改过"), !showAll) { showAll = !showAll }
    }
    val cycleSort = { sort = com.taocrypt.micmask.kx.KxSort.next(sort); com.taocrypt.micmask.kx.KxSort.put(pf, st.kxCur, sort) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable { searchOpen = !searchOpen; pf.edit().putBoolean("kx_tab_search_open", searchOpen).apply(); if (!searchOpen) q = "" }.padding(6.dp)) {
            Text(if (searchOpen) "▾" else "▸", fontSize = 14.sp)
        }
        // test14：搜索框改紧凑款，高度与右侧排序按钮一致（KX_SEARCH_H）
        if (searchOpen) CompactSearchField(q, { q = it.take(40).replace("\n", "") }, tr("搜索名称/拼音"), Modifier.weight(1f))
        else Text(tr("搜索插件") + " · " + tr("排序：{0}", sortName), Modifier.weight(1f).clickable { searchOpen = true; pf.edit().putBoolean("kx_tab_search_open", true).apply() }.padding(vertical = 6.dp),
            fontSize = 13.sp, color = Summary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        // test15：App 内插件页的排序按钮主色底 + 白色图标；test16：图标改 90% 白、去掉加粗
        Box(Modifier.padding(start = 6.dp).height(KX_SEARCH_H).widthIn(min = KX_SEARCH_H).clip(RoundedCornerShape(8.dp)).background(MiuixTheme.colorScheme.primary).clickable { cycleSort() }.padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center) {
            Text(when (sort) { com.taocrypt.micmask.kx.KxSort.ASC -> "A↓"; com.taocrypt.micmask.kx.KxSort.DESC -> "Z↓"; else -> "≡" }, fontSize = 13.sp,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.9f))
        }
    }
    var open by remember(st.kxCur) { mutableStateOf(setOf<Int>()) }
    val foldable = list.filter { it.hasParams }.map { it.pgm }
    val collapseNext = foldable.isNotEmpty() && foldable.all { it in open }
    if (foldable.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (q.isBlank()) tr("{0} 个插件", list.size) else tr("匹配 {0} 个", list.size), Modifier.weight(1f).padding(start = 4.dp), fontSize = 12.sp, color = Summary)
        // test13：「全部展开 / 全部折叠」改成小图标切换按钮
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(MiuixTheme.colorScheme.secondaryContainer).clickable { open = if (collapseNext) emptySet() else foldable.toSet() },
            contentAlignment = Alignment.Center) {
            FoldGlyph(collapseNext, MiuixTheme.colorScheme.onSecondaryContainer, Modifier.size(14.dp))
        }
    }
    if (list.isEmpty() && q.isNotBlank()) Text(tr("没有匹配「{0}」的插件", q), Modifier.padding(horizontal = 18.dp), fontSize = 13.sp, color = Summary)
    Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEach { it2 ->
            val isOpen = it2.pgm in open && it2.hasParams
            val slot = rack?.slot(it2.pgm)
            val nParams = slot?.paramDefs?.count { it.max > it.min && it.name != "保留" } ?: 0
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                Row(Modifier.fillMaxWidth().clickable(enabled = it2.hasParams) { open = if (isOpen) open - it2.pgm else open + it2.pgm }, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (!it2.hasParams) "  " else if (isOpen) "▾" else "▸", fontSize = 13.sp, modifier = Modifier.padding(end = 6.dp))
                    Column(Modifier.weight(1f)) {
                        MarqueeText(it2.name, Modifier.fillMaxWidth(), fontSize = 14.sp, key = "kxi:" + st.kxCur + ":" + it2.pgm)
                        val tags = listOfNotNull(
                            when (it2.tail) { com.taocrypt.micmask.kx.KxUi.TAIL_REVERB -> tr("混响"); com.taocrypt.micmask.kx.KxUi.TAIL_ECHO -> tr("回声"); else -> null },
                            when (it2.status) { com.taocrypt.micmask.kx.KxRack.APPROX -> tr("近似"); com.taocrypt.micmask.kx.KxRack.SKIP -> tr("跳过"); else -> null },
                            if (nParams > 0) tr("{0} 个参数", nParams) else null,
                            if (!it2.imported) tr("已改") else null)
                        if (tags.isNotEmpty()) Text(tags.joinToString(" · "), fontSize = 11.sp, color = Summary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    if (slot != null && it2.status != com.taocrypt.micmask.kx.KxRack.SKIP) {
                        var run by remember(slot, st.kxRev) { mutableStateOf(slot.mode == 0) }
                        Switch(checked = run, onCheckedChange = { r -> run = r; vm.setKxMode(it2.pgm, if (r) 0 else 1) })
                    }
                }
                if (it2.note.isNotEmpty() && it2.status != com.taocrypt.micmask.kx.KxRack.OK) Text(tr(it2.note), fontSize = 12.sp, color = Summary)
                if (isOpen) {
                    slot?.paramDefs?.forEachIndexed { i, p ->
                        if (p.max <= p.min || p.name == "保留" || i !in slot.params.indices) return@forEachIndexed
                        KxParamRow(vm, slot, i, p, pins) { pinRev++ }
                    }
                    Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiniBtn(tr("恢复导入值"), enabled = !it2.imported) { vm.restoreKx(it2.pgm, false) }
                        MiniBtn(if (it2.hasDefaults) tr("恢复插件默认值") else tr("无插件默认值"), enabled = it2.hasDefaults && !it2.atDefault) { vm.restoreKx(it2.pgm, true) }
                    }
                }
            }
        }
    }
}

/**
 * 一个 kX 参数：名称 + 当前值 + 细滑块（开关类为小号开关）+ 固定到首页 / 取消固定。
 * test13：次级控件比插件行一级控件更小更轻——细滑块 [ThinSlider]、开关缩小、文字 12 / 11 sp；点数值弹数字键盘直接输入（按显示单位，限参数范围）。
 */
@Composable
private fun KxParamRow(vm: MainViewModel, slot: com.taocrypt.micmask.kx.KxSlot, i: Int, p: com.taocrypt.micmask.kx.KxP, pins: Array<Pair<Int, Int>?>, onPin: () -> Unit) {
    val ui = com.taocrypt.micmask.kx.KxUi
    var v by remember(slot, i, slot.params[i]) { mutableIntStateOf(slot.params[i]) }
    val sw = ui.isSwitch(p)
    val at = com.taocrypt.micmask.kx.KxPins.indexOf(pins, slot.pgm, i)
    val canPin = com.taocrypt.micmask.kx.KxPins.pinnable(slot, i)
    var typing by remember { mutableStateOf(false) }
    val label = ui.label(p.name) { t, a -> tr(t, *a) }
    if (typing) {
        val spec = ui.inputSpec(p)
        NumberInputDialog(label, spec.unit.ifEmpty { tr("原始值") }, ui.toInput(p, v), spec.min, spec.max, spec.step, onDismiss = { typing = false }) { x ->
            val nv = ui.fromInput(p, x); if (nv != v) { v = nv; vm.setKxParam(slot.pgm, i, nv) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (sw) Text(if (v != 0) tr("开") else tr("关"), fontSize = 11.sp, color = Summary)
            else Text(ui.value(p, v), Modifier.clip(RoundedCornerShape(6.dp)).background(MiuixTheme.colorScheme.secondaryContainer).clickable { typing = true }
                .padding(horizontal = 6.dp, vertical = 1.dp), fontSize = 11.sp, color = MiuixTheme.colorScheme.onSecondaryContainer, maxLines = 1)
            if (canPin) Text(if (at >= 0) tr("已固定 {0}", at + 1) else tr("固定到首页"),
                Modifier.clickable {
                    if (!vm.setKxPin(slot.pgm, i, at < 0)) vm.toast(tr("首页 {0} 个旋钮都已固定，先取消一个", com.taocrypt.micmask.kx.KxPins.N))
                    onPin()
                }.padding(start = 8.dp, top = 2.dp, bottom = 2.dp), fontSize = 11.sp,
                color = if (at >= 0) MiuixTheme.colorScheme.primary else Summary)
            if (sw) Switch(checked = v != 0, onCheckedChange = { b -> v = if (b) 1 else 0; vm.setKxParam(slot.pgm, i, v) },
                modifier = Modifier.padding(start = 4.dp).scale(0.72f))
        }
        if (!sw) ThinSlider(ui.toPos(p, v), { f -> val nv = ui.fromPos(p, f); if (nv != v) { v = nv; vm.setKxParam(slot.pgm, i, nv) } })
    }
}

/** test13：小号筛选 chip（比二级按钮再小一号；选中主色底） */
@Composable
private fun TinyChip(t: String, on: Boolean, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    Text(t, Modifier.padding(start = 6.dp).clip(RoundedCornerShape(10.dp)).background(if (on) cs.primary else cs.secondaryContainer).clickable(onClick = onClick)
        .padding(horizontal = 8.dp, vertical = 3.dp), fontSize = 11.sp, maxLines = 1, color = if (on) cs.onPrimary else cs.onSecondaryContainer)
}

/** 全部展开 / 全部折叠图标：[collapse] = true 画「收起」（两道上箭头），否则「展开」（两道下箭头） */
@Composable
private fun FoldGlyph(collapse: Boolean, tint: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width; val h = size.height; val sw = w * 0.13f
        fun chev(y: Float) {
            val dy = if (collapse) -h * 0.18f else h * 0.18f
            drawLine(tint, androidx.compose.ui.geometry.Offset(w * 0.15f, y - dy / 2), androidx.compose.ui.geometry.Offset(w * 0.5f, y + dy / 2), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w * 0.85f, y - dy / 2), androidx.compose.ui.geometry.Offset(w * 0.5f, y + dy / 2), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
        chev(h * 0.32f); chev(h * 0.68f)
    }
}

/**
 * kX 卡「外观」页：.mkxs 皮肤管理（test12：悬浮调音台不再单独开关，跟随 kX 总开关）。
 * 皮肤列表用共用的 [ManagedList]：卡片 = 缩略预览 + 名称 + 作者 + 使用中；列表 = 紧凑单行；拖动排序 / 置顶 / 多选批量删除与分享 / 改名。
 */
@Composable
private fun KxMixerRow(vm: MainViewModel, st: UiState) {
    val miss = rememberImportMiss()
    ImportMissDialog(miss)
    val skinPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importSkin(u) else miss.value = tr("皮肤") }
    val curId = st.skinCur.ifEmpty { com.taocrypt.micmask.skin.SkinStore.DEFAULT_ID }
    // App 内制作皮肤（test13）：标题栏右侧「导入皮肤」「新建」；编辑 / 复制在单项菜单；连点两下卡片 = 编辑（内置默认 = 复制后编辑）
    var editor by remember { mutableStateOf<Pair<String?, Boolean>?>(null) }
    ManagedList(tr("皮肤 (.mkxs)"), "skin_layout",
        st.skins.map { k -> MItem(k.id, if (k.builtin) tr("默认") else k.name, k.author.ifBlank { tr("未署名") }, fixed = k.builtin) }, curId, st.skinPins,
        onSelect = { vm.selectSkin(it) }, onMove = { a, b -> vm.moveSkin(a, b) }, onPin = { vm.pinSkin(it) },
        onRename = { id, n -> vm.renameSkin(id, n) }, onDelete = { vm.deleteSkins(it) }, onShare = { vm.shareSkins(it) },
        thumb = { e, m -> SkinThumb(vm, e.id, st.skins.firstOrNull { it.id == e.id }?.let { it.name + "|" + it.author + "|" + st.skins.size }, m) },
        headerActions = listOf(tr("导入皮肤") to { skinPicker.launch(com.taocrypt.micmask.skin.SkinStore.PICK_MIME) }, tr("新建") to { editor = null to false }),
        menuActs = { e -> listOf(MAct(tr("编辑"), !e.fixed) { editor = e.id to true }, MAct(tr("复制")) { editor = e.id to false }) },
        onOpen = { e -> editor = if (e.fixed) e.id to false else e.id to true },
        fixedNote = tr("内置默认皮肤不能改名或删除"))
    editor?.let { (from, inPlace) -> SkinEditorDialog(vm, from, inPlace) { editor = null } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("低功耗：动态背景改静态首帧"), fontSize = 13.sp)
            Text(tr("皮肤里的 GIF / 动态 WebP / APNG / MP4 背景只显示第一帧。"), fontSize = 11.sp, color = Summary)
        }
        Switch(checked = st.skinLowPower, onCheckedChange = { vm.setSkinLowPower(it) }, modifier = Modifier.scale(0.85f))
    }
}

/** 超时自动旁路提示（注入进程报某模块处理太慢、已自动跳过） */
@Composable
private fun AutoOffHint(text: String) {
    Text("⚠ " + text, Modifier.padding(horizontal = 16.dp).padding(top = 6.dp), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
}

@Composable
private fun ValKnob(label: String, v: Float, min: Float, max: Float, text: String, reset: Float, onChange: (Float) -> Unit) {
    Knob(label, ((v - min) / (max - min)).coerceIn(0f, 1f), size = 56.dp, text = text, reset = ((reset - min) / (max - min)).coerceIn(0f, 1f)) { onChange(min + (max - min) * it) }
}

private fun fmtDb(v: Float) = "${if (v > 0) "+" else ""}${"%.1f".format(v)}dB"


@Composable
private fun SoundCardRack(vm: MainViewModel, st: UiState) {
    val p = st.fxCard; val j = st.jdsp
    // test19：「高级」从文件导入预设 / 选脚本：没选文件也弹 kX 同款「没有想导入的…？」（无效文件由 ViewModel 弹 importFail）
    val jmiss = rememberImportMiss()
    ImportMissDialog(jmiss)
    val presetPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importJdspPreset(u) else jmiss.value = tr("预设") }
    val eelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.loadLiveprog(u) else jmiss.value = tr("脚本") }
    Column {
        SectionHead(tr("场景预设"), vm, st)
        PresetBar(vm, st, 2, cardPresets.map { it.first }) { i -> vm.applyFxPreset(2, cardPresets[i].first, cardPresets[i].second) }
        st.jdspImport?.let { items ->
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 10.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("预设导入结果"), fontWeight = FontWeight.SemiBold)
                    if (items.isEmpty()) Text(tr("预设里没有已启用、可导入的项"), fontSize = 13.sp, color = Summary)
                    items.forEach { it2 ->
                        val s = when (it2.status) { com.taocrypt.micmask.JdspPresetImport.OK -> tr("已导入"); com.taocrypt.micmask.JdspPresetImport.APPROX -> tr("近似"); else -> tr("跳过") }
                        Text("$s · ${tr(it2.label)}" + if (it2.note.isNotEmpty()) "（${tr(it2.note)}）" else "", fontSize = 13.sp)
                    }
                    TextButton(tr("知道了"), onClick = { vm.clearJdspImport() })
                }
            }
        }
        ModCard(modClean.title, if (p[FxChain.P_DENOISE] > 0f) tr("+10 ms") else tr("0 ms"), modClean.isOn(p), { vm.setFxModule(modClean.idxs, it, modClean.defaults) },
            autoOff = st.fxAutoOff and com.taocrypt.micmask.inject.OverrunGuard.BIT_RNNOISE != 0) {
            KnobRow(vm, st, listOf(ctlDenoise, ctlHum, ctlGate))
            KnobRow(vm, st, listOf(ctlGateHp, ctlGateVad))
            Text(tr("降噪去掉电流声、风扇声等底噪（多 10 ms 延迟）；去嗡专消 50/60 Hz 交流嗡声；噪声门侧链高通让嗡声 / 风噪不再误开门，语音阈值要求 RNNoise 判定为人声才开门。"), Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary)
        }
        ModCard(modEq.title, tr("0 ms"), modEq.isOn(p), { vm.setFxModule(modEq.idxs, it, modEq.defaults) },
            autoOff = st.fxAutoOff and com.taocrypt.micmask.inject.OverrunGuard.BIT_EQ15 != 0) {
            KnobRow(vm, st, listOf(ctlLowCut, ctlLow, ctlMid, ctlHigh))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (k in 0 until FxChain.EQ_N) {
                    val f = FxChain.EQ_F[k]; val idx = FxChain.P_EQ0 + k; val v = p[idx]
                    val lb = if (f >= 1000f) "${if (f % 1000f == 0f) (f / 1000f).roundToInt().toString() else "%.1f".format(f / 1000f)}k" else f.roundToInt().toString()
                    Fader(lb, ((v + 12f) / 24f).coerceIn(0f, 1f), text = "${if (v > 0) "+" else ""}${v.roundToInt()}", reset = 0.5f) { vm.setFx(2, idx, -12f + 24f * it) }
                }
            }
            Text(tr("15 段均衡：25 Hz – 16 kHz，每段 ±12 dB（与 JamesDSP 的 15 段频点相同）。左右滑动查看全部频段。"), Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary)
        }
        ModCard(modDyn.title, tr("0 ms"), modDyn.isOn(p), { vm.setFxModule(modDyn.idxs, it, modDyn.defaults) }) {
            KnobRow(vm, st, listOf(ctlComp, ctlDesAmt, ctlDesTh, ctlDesF))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("自动增益（AGC）"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = p[FxChain.P_AGC] > 0.5f, onCheckedChange = { vm.setFx(2, FxChain.P_AGC, if (it) 1f else 0f) })
            }
            if (p[FxChain.P_AGC] > 0.5f) KnobRow(vm, st, listOf(ctlAgcTgt, ctlAgcMax, ctlAgcSpd))
            Text(tr("AGC 只在你说话时调整音量，不说话时保持不动，不会把底噪慢慢拉上来；去齿音只压高频段的「嘶」声。"), Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary)
        }
        ModCard(modTone.title, tr("0 ms"), modTone.isOn(p), { vm.setFxModule(modTone.idxs, it, modTone.defaults) }) {
            KnobRow(vm, st, listOf(ctlDrive, ctlTube, ctlBass))
            KnobRow(vm, st, listOf(ctlPre, ctlCrush, ctlSub))
        }
        ModCard(modSpace.title, tr("0 ms"), modSpace.isOn(p), { vm.setFxModule(modSpace.idxs, it, modSpace.defaults) }) {
            KnobRow(vm, st, listOf(ctlReverb, ctlRoom, ctlChorus))
            KnobRow(vm, st, listOf(ctlEcho, ctlEchoMs, ctlEchoFb))
            Text(tr("合唱 / 回声 / 混响为单声道，对方能听到；立体声类效果（声场展宽、交叉馈送）仅耳返，麦克风是单声道，这里不提供。"), Modifier.padding(horizontal = 18.dp), fontSize = 12.sp, color = Summary)
        }
        ModCard(modOut.title, tr("0 ms"), modOut.isOn(p), { vm.setFxModule(modOut.idxs, it, modOut.defaults) }) {
            // test11：四个旋钮一行等宽四列；窄屏缩小旋钮而不换行，标签 / 数值单行不溢出
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                listOf(ctlOutWide, ctlSoftClip, ctlLimTh, ctlLimRel).forEach { c ->
                    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                        val ks = minOf(56.dp, maxWidth - 8.dp).coerceAtLeast(32.dp)
                        Knob(tr(c.label), c.norm(st.fxCard[c.idx]), size = ks, text = c.show(st.fxCard[c.idx]), reset = c.norm(FxChain.neutral()[c.idx]), oneLine = true) { vm.setFx(2, c.idx, c.denorm(it)) }
                    }
                }
            }
        }
        ConsoleCard(vm, st)
        KxRackCard(vm, st)
        JdspCard(vm, st, onImport = { presetPicker.launch(arrayOf("application/x-tar", "application/octet-stream", "*/*")) }, onEel = { eelPicker.launch(arrayOf("*/*")) })
        Text(tr("未启用的模块默认收起，点标题展开。双击旋钮或推子复位。耳返开关在设置里，外放会啸叫，请戴耳机。"), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), fontSize = 12.sp, color = Summary)
    }
}

// ------------------------------------------------------------------ 语音包

private fun LazyListScope.soundBoardPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item(key = "sfx_tabs") { SfxTabs(vm, st) }
    item(key = "sfx_head") { SfxHeader(vm, st, open) }
    val fx = st.sfxTab == 0
    val mine = st.sounds.filter { com.taocrypt.micmask.SoundBoard.isFx(it) == fx }
    item(key = "sfx_title_$fx") { SectionHead(if (fx) tr("音效包") else tr("本地音频"), vm, st) }
    st.sfxSel?.let { sel -> item(key = "sfx_selbar") { SfxSelBar(vm, st, sel, mine) } }
    if (mine.isEmpty()) item(key = "sfx_empty") {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            Text(if (fx) tr("音效包是空的。添加 mp3 音效、导入 .mim3 音效包，或从下方仓库下载。") else tr("还没有本地音频。导入手机里的音乐或录音。"), Modifier.padding(16.dp), color = Summary)
        }
    }
    mine.groupBy { it.pack }.forEach { (pack, list) ->
        if (fx) item(key = "sfx_pack_$pack") {
            val info = remember(pack, list.size) { vm.packInfo(pack) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 二级标题：分组名用正文色加粗小字 + 左侧色条 + 数量，和上面的「音效包」大标题区分
                Row(Modifier.weight(1f).padding(start = 28.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 3.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(MiuixTheme.colorScheme.primary))
                    Text((if (pack == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else pack), Modifier.padding(start = 8.dp),
                        fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = MiuixTheme.colorScheme.onBackground)
                    Text(tr(" {0} 个", list.size) + (info?.author?.takeIf { it.isNotBlank() }?.let { " · by $it" } ?: ""), fontSize = 12.sp, color = Summary, maxLines = 1)
                }
                var askDel by remember(pack) { mutableStateOf(false) }
                // 预设音效分组：只有用户自己加进来的才可删，全是预设时不显示「删除」
                val delCount = list.count { !com.taocrypt.micmask.SoundBoard.isPreset(it) }
                if (delCount > 0) Text(tr("删除"), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = st.sfxBusy.isEmpty()) { askDel = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = Color(0xFFE5484D))
                if (askDel) WindowDialog(show = true, title = tr("删除分组"), summary = tr("「{0}」里的 {1} 个音效会全部删除，不能恢复。", if (pack == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else pack, delCount) + if (delCount < list.size) tr("预设音效保留。") else "",
                    onDismissRequest = { askDel = false }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(tr("取消"), onClick = { askDel = false }, modifier = Modifier.weight(1f))
                        TextButton(tr("删除"), onClick = { vm.deleteGroup(pack); askDel = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                    }
                }
                // round5：分组改名（预设音效分组不能改）
                var askRen by remember(pack) { mutableStateOf(false) }
                if (pack != com.taocrypt.micmask.SoundBoard.PACK_FX) Text(tr("改名"), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = st.sfxBusy.isEmpty()) { askRen = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                if (askRen) {
                    var nn by remember(pack) { mutableStateOf(pack) }
                    WindowDialog(show = true, title = tr("分组改名"), summary = tr("改名后音效、悬浮窗开关和导出的音效包都用新名字。"), onDismissRequest = { askRen = false }) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TextField(value = nn, onValueChange = { nn = it.take(40) }, label = tr("新分组名"), singleLine = true)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(tr("取消"), onClick = { askRen = false }, modifier = Modifier.weight(1f))
                                TextButton(tr("保存"), onClick = { if (vm.renameGroup(pack, nn)) askRen = false }, enabled = nn.isNotBlank(),
                                    modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                            }
                        }
                    }
                }
                Text(tr("导出"), Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = st.sfxBusy.isEmpty()) { vm.exportGroup(pack) }
                    .padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
                // 开关：关闭后不在悬浮窗显示（App 内照常可播）
                top.yukonga.miuix.kmp.basic.Switch(checked = pack !in st.packsOff, onCheckedChange = { vm.togglePack(pack, it) },
                    modifier = Modifier.padding(start = 4.dp, end = 24.dp))
            }
            if (pack in st.packsOff) Text(tr("已关闭，不在悬浮窗显示"), Modifier.padding(horizontal = 28.dp).padding(bottom = 4.dp), fontSize = 12.sp, color = Summary)
            info?.description?.takeIf { it.isNotBlank() }?.let { Text(it, Modifier.padding(horizontal = 28.dp).padding(bottom = 4.dp), fontSize = 12.sp, color = Summary) }
        }
        item(key = "sfx_grid_${pack}_${st.gridLayout}") { SoundTiles(vm, st, list) }
    }
    if (!fx) return
    item(key = "sfx_repo_title") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SmallTitle(tr("仓库素材"), Modifier.weight(1f))
            IconButton(onClick = { vm.refreshRepo(com.taocrypt.micmask.repo.RepoRefreshGate.Kind.MANUAL) }, enabled = !st.repoLoading, modifier = Modifier.padding(end = 12.dp)) { Icon(MiuixIcons.Refresh, tr("刷新")) }
        }
    }
    if (st.repoSounds.isEmpty()) item(key = "sfx_repo_empty") {
        Text(if (st.repoLoading) tr("正在获取…") else if (st.repoUrl.isBlank()) tr("先在设置里填仓库地址") else tr("仓库里还没有素材（清单 sounds 字段）"),
            Modifier.padding(horizontal = 28.dp, vertical = 4.dp), fontSize = 13.sp, color = Summary)
    }
    items(st.repoSounds, key = { "sfxr_${it.id}" }) { r ->
        val have = st.sounds.any { it.id == r.id }
        Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.name, fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(r.pack, if (r.size > 0) "%.1f MB".format(r.size / 1048576f) else null, if (have) tr("已下载") else null).joinToString(" · "),
                        fontSize = 12.sp, color = Summary)
                    // round6：下载进度（知道大小时显示百分比进度条，否则显示已下 MB 的不定进度）
                    if (st.sfxDlId == r.id) {
                        Spacer(Modifier.height(6.dp))
                        if (st.sfxDlPct >= 0) LinearProgressIndicator(progress = st.sfxDlPct / 100f) else LinearProgressIndicator()
                        Text(st.sfxBusy, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                IconButton(onClick = { vm.downloadRepoSound(r) }, enabled = st.sfxBusy.isEmpty()) {
                    Icon(if (have) MiuixIcons.Refresh else MiuixIcons.Download, tr("下载"))
                }
            }
        }
    }
}

@Composable
private fun SfxTabs(vm: MainViewModel, st: UiState) {
    val primary = MiuixTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 4.dp)
        .clip(RoundedCornerShape(16.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(4.dp)) {
        listOf(tr("音效包"), tr("本地音频")).forEachIndexed { i, n ->
            val sel = st.sfxTab == i
            val bg by animateColorAsState(if (sel) primary else Color.Transparent, tween(260), label = "sfxseg$i")
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(bg).clickable { vm.setSfxTab(i) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center) {
                Text(n, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    color = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun SfxHeader(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    LaunchedEffect(Unit) { vm.refreshSounds(); if (st.repoSounds.isEmpty() && st.repoUrl.isNotBlank() && !st.repoLoading) vm.refreshRepo() }
    var fxNoPick by remember { mutableStateOf(false) }
    val fxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importSounds(uris, fx = true) else fxNoPick = true }
    if (fxNoPick) NoPickDialog(tr("没有想导入的音效包？"), com.taocrypt.micmask.repo.ResourcePage.SOUNDPACK) { fxNoPick = false }
    // test19：本地音频 / 添加音效没选文件也弹 kX 同款提示
    val smiss = rememberImportMiss()
    ImportMissDialog(smiss)
    val localPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importSounds(uris, fx = false) else smiss.value = tr("本地音频") }
    var pendingAdd by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    val addPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) pendingAdd = uris else smiss.value = tr("音效") }
    if (pendingAdd.isNotEmpty()) {
        val groups = remember { vm.fxGroups() }
        var g by remember { mutableStateOf(groups.firstOrNull { it != com.taocrypt.micmask.SoundBoard.PACK_FX } ?: tr("我的音效")) }
        WindowDialog(show = true, title = tr("添加 {0} 个音效到分组", pendingAdd.size), onDismissRequest = { pendingAdd = emptyList() }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (groups.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { x ->
                        val label = if (x == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else x
                        TextButton(label, onClick = { g = x }, colors = if (g == x) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
                    }
                }
                TextField(value = if (g == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else g,
                    onValueChange = { g = it.take(40) }, label = tr("分组名（填新名字即新建分组）"), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { pendingAdd = emptyList() }, modifier = Modifier.weight(1f))
                    TextButton(tr("添加"), onClick = {
                        val target = if (g == tr("预设音效")) com.taocrypt.micmask.SoundBoard.PACK_FX else g
                        vm.importToGroup(pendingAdd, target); pendingAdd = emptyList()
                    }, enabled = g.isNotBlank(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    val fx = st.sfxTab == 0
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(top = 4.dp, bottom = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val sending = st.sounds.firstOrNull { it.id == st.sfxPlaying }
            Text(when {
                sending != null -> tr("正在送进麦克风：{0}", sending.name)
                st.sfxPreview != null -> tr("试听中（扬声器）：{0}", st.sounds.firstOrNull { it.id == st.sfxPreview }?.name.orEmpty())
                else -> tr("点卡片试听（扬声器），点「送麦」播给对方")
            }, fontWeight = FontWeight.SemiBold)
            Text(tr("送麦会叠加在变声之后，没在变声时自动用声卡模式打开麦克风通道。悬浮窗里点素材也是送麦。"), fontSize = 12.sp, color = Summary)
            // 音量 0–150%，1% 一档（以前 5%）；点右侧百分比可直接输入整数，超出范围钳到 0–150。音效包、本地音频共用 sfxGain
            var gainInput by remember { mutableStateOf(false) }
            Row { Text(tr("音量"), Modifier.weight(1f), fontSize = 14.sp)
                Text("${(st.sfxGain * 100).roundToInt()}%", fontSize = 13.sp, color = Summary, modifier = Modifier.clickable { gainInput = true }) }
            Slider(value = st.sfxGain, onValueChange = { vm.setSfxGain((it * 100).roundToInt() / 100f) }, valueRange = 0f..1.5f)
            if (gainInput) IntInputDialog(tr("音量"), "%", (st.sfxGain * 100).roundToInt(), 0, 150, { gainInput = false }) { vm.setSfxGain(it / 100f) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("送麦时循环"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = st.sfxLoop, onCheckedChange = { vm.setSfxLoop(it) })
            }
            // 送音时同时外放（2.1.4-alpha.18 起音效包、本地音频两页共用一个开关，和「送麦时循环」一样）
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("送麦时外放"), Modifier.weight(1f), fontSize = 14.sp)
                top.yukonga.miuix.kmp.basic.Switch(checked = if (fx) st.sfxMonFx else st.sfxMonLocal, onCheckedChange = { vm.setSfxMonitor(fx, it) })
            }
            Text(tr("送给对方的同时在本机播放（扬声器或当前耳机），音量跟随媒体音量。外放可能被麦克风收进去，建议戴耳机。变声中本机听到的音效受调音台控制：耳返开时从耳返出声，音量 = 音效送耳返 × 耳返推子；拉到 0 或静音就听不到。"), fontSize = 12.sp, color = Summary)
            if (fx) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("制作音效包"), onClick = { open("mim3") }, enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f))
                TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("导入音效包"), onClick = { fxPicker.launch(arrayOf("*/*")) },
                    enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (fx) TextButton(tr("添加音效"), onClick = { addPicker.launch(arrayOf("audio/*")) }, enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f))
                else TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("导入本地音频"), onClick = { localPicker.launch(arrayOf("audio/*")) },
                    enabled = st.sfxBusy.isEmpty(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                TextButton(tr("全部停止"), onClick = { vm.stopPreview(); vm.stopSound() }, enabled = st.sfxPlaying != null || st.sfxPreview != null, modifier = Modifier.weight(1f))
            }
            // P3：悬浮窗快捷录音，录完作为导入文件处理（音效包 → 「快捷录音」分组；本地音频 → 导入本地音频）
            QuickRecButton(vm, if (fx) com.taocrypt.micmask.QuickRec.TARGET_SFX else com.taocrypt.micmask.QuickRec.TARGET_LOCAL, Modifier.fillMaxWidth(),
                enabled = st.sfxBusy.isEmpty(), live = st.liveOn)
            Text(if (fx) tr("音效包为 .mim3 文件：「制作音效包」把手机里的音频打包成 .mim3，「导入音效包」导入别人分享的 .mim3；「添加音效」支持 mp3 等常见音频，可自选分组；每个分组标题右侧「导出」可打包分享。")
                else tr("支持 mp3、m4a、wav、ogg、flac 等常见音频。"), fontSize = 12.sp, color = Summary)
        }
    }
}

/** 多选操作条：已选数 / 全选 / 重命名（选 1 个时）/ 删除 / 完成 */
@Composable
private fun SfxSelBar(vm: MainViewModel, st: UiState, sel: Set<String>, all: List<com.taocrypt.micmask.SoundBoard.Sound>) {
    var ask by remember { mutableStateOf(false) }
    var move by remember { mutableStateOf(false) }
    if (move) {
        val groups = remember { vm.fxGroups() }
        var g by remember { mutableStateOf("") }
        WindowDialog(show = true, title = tr("移动 {0} 个音效到分组", sel.size), summary = tr("目标分组里有同名音效时自动加序号；预设音效不移动。"), onDismissRequest = { move = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (groups.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    groups.forEach { x ->
                        val label = if (x == com.taocrypt.micmask.SoundBoard.PACK_FX) tr("预设音效") else x
                        TextButton(label, onClick = { g = label }, colors = if (g == label) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors())
                    }
                }
                TextField(value = g, onValueChange = { g = it.take(40) }, label = tr("分组名（填新名字即新建分组）"), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { move = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("移动"), onClick = { vm.moveSelectedTo(g); move = false }, enabled = g.isNotBlank(), modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    val ids = all.filterNot { com.taocrypt.micmask.SoundBoard.isPreset(it) }.map { it.id }.toSet()
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("已选 {0} 个", sel.size), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(if (sel.containsAll(ids) && ids.isNotEmpty()) tr("全不选") else tr("全选"),
                    onClick = { vm.sfxSelSet(if (sel.containsAll(ids)) emptySet() else ids) }, modifier = Modifier.weight(1f))
                TextButton(tr("重命名"), enabled = sel.size == 1, onClick = { vm.sfxRename(sel.first()) }, modifier = Modifier.weight(1f))
            }
            // round5：移动到其他分组（只在音效包页；本地音频不分组）
            if (st.sfxTab == 0) TextButton(tr("移动到分组"), enabled = sel.isNotEmpty(), onClick = { move = true }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("完成"), onClick = { vm.sfxSelEnd() }, modifier = Modifier.weight(1f))
                TextButton(tr("删除 {0}", sel.size), enabled = sel.isNotEmpty(), onClick = { ask = true }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    if (ask) WindowDialog(show = true, title = tr("删除 {0} 个音效", sel.size), summary = tr("删除后不能恢复。"), onDismissRequest = { ask = false }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(tr("取消"), onClick = { ask = false }, modifier = Modifier.weight(1f))
            TextButton(tr("删除"), onClick = { vm.deleteSelectedSounds(); ask = false }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

@Composable
private fun SoundTiles(vm: MainViewModel, st: UiState, list: List<com.taocrypt.micmask.SoundBoard.Sound>) {
    var edit by remember { mutableStateOf<com.taocrypt.micmask.SoundBoard.Sound?>(null) }
    val primary = MiuixTheme.colorScheme.primary
    val sel = st.sfxSel
    val tiles = list.map { s ->
        val d = s.durMs / 1000
        val prev = st.sfxPreview == s.id
        val send = st.sfxPlaying == s.id
        if (sel != null) {
            val on = s.id in sel
            Tile((if (on) "✓ " else "") + s.name, on, sub = "%d:%02d".format(d / 60, d % 60), onLong = { vm.sfxSelToggle(s.id) }) { vm.sfxSelToggle(s.id) }
        } else
        Tile((if (prev) "▶ " else "") + s.name, prev, sub = if (send) tr("送麦中") else "%d:%02d".format(d / 60, d % 60), onLong = { vm.sfxSelStart(s.id) },
            action = {
                Text(if (send) tr("■ 停止") else tr("送麦"), Modifier.clip(RoundedCornerShape(10.dp))
                    .background(if (send) Color(0xFFE5484D) else primary.copy(alpha = 0.15f))
                    .clickable { vm.playSound(s.id) }.padding(horizontal = 10.dp, vertical = 4.dp),
                    fontSize = 12.sp, color = if (send) Color.White else if (prev) MiuixTheme.colorScheme.onPrimary else primary)
            }) { vm.previewSound(s.id) }
    }
    TileGroup(tiles, st.gridLayout)
    if (sel == null && (st.gridLayout || list.isNotEmpty())) Text(tr("长按进入多选（删除、重命名、移动到分组）"), Modifier.padding(horizontal = 24.dp), fontSize = 11.sp, color = Summary)
    LaunchedEffect(st.sfxRename) { st.sfxRename?.let { id -> list.firstOrNull { it.id == id }?.let { edit = it; vm.sfxRenameDone() } } }
    edit?.let { s ->
        var text by remember(s.id) { mutableStateOf(s.name) }
        WindowDialog(show = true, title = tr("编辑素材"), onDismissRequest = { edit = null }) {
            Column {
                TextField(value = text, onValueChange = { text = it.take(40) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { edit = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), onClick = { vm.renameSound(s, text); edit = null }, modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 设置

/** 悬浮窗外观：悬浮球大小/透明度、控制窗大小/透明度（悬浮窗监听配置变化即时重建） */
@Composable
private fun FloatLookSettings() {
    val ctx = LocalContext.current
    val sp = remember { com.taocrypt.micmask.Prefs.main(ctx) }
    var ball by remember { mutableStateOf(sp.getInt("lf_ball_dp", 45).toFloat()) }
    var ballA by remember { mutableStateOf(sp.getFloat("lf_ball_alpha", 0.9f)) }
    var scale by remember { mutableStateOf(sp.getFloat("lf_panel_scale", 0.85f)) }
    var panelA by remember { mutableStateOf(sp.getFloat("lf_panel_alpha", 1f)) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        @Composable fun row(t: String, v: String, value: Float, range: ClosedFloatingPointRange<Float>, on: (Float) -> Unit, done: () -> Unit) {
            Row(Modifier.padding(top = 6.dp)) { Text(t, Modifier.weight(1f), fontSize = 14.sp); Text(v, fontSize = 13.sp, color = Summary) }
            Slider(value = value, onValueChange = on, valueRange = range, onValueChangeFinished = done)
        }
        row(tr("悬浮球大小"), "${ball.roundToInt()} dp", ball, 32f..80f, { ball = it.roundToInt().toFloat() }) { sp.edit().putInt("lf_ball_dp", ball.roundToInt()).apply() }
        row(tr("悬浮球不透明度"), "${(ballA * 100).roundToInt()}%", ballA, 0.2f..1f, { ballA = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_ball_alpha", ballA).apply() }
        row(tr("控制窗内容缩放"), "${(scale * 100).roundToInt()}%", scale, 0.7f..1.5f, { scale = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_panel_scale", scale).apply() }
        row(tr("控制窗不透明度"), "${(panelA * 100).roundToInt()}%", panelA, 0.3f..1f, { panelA = (it * 20).roundToInt() / 20f }) { sp.edit().putFloat("lf_panel_alpha", panelA).apply() }
        var ah by remember { mutableStateOf(sp.getBoolean("lf_autohide", true)) }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr("收起后自动贴边半隐藏"), fontSize = 14.sp); Text(tr("3 秒不操作，悬浮球缩进屏幕边缘一半"), fontSize = 12.sp, color = Summary) }
            Switch(checked = ah, onCheckedChange = { ah = it; sp.edit().putBoolean("lf_autohide", it).apply() })
        }
        Text(tr("点模式按钮启动，再点一次停止；拖动悬浮球可贴边。控制窗右下角「⤡」长按后拖动，可自由调宽和高；双击「⤡」恢复默认大小。"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(vertical = 6.dp))
        Text(tr("恢复默认"), Modifier.clip(RoundedCornerShape(8.dp)).clickable {
            // 一次性写入，悬浮窗只重建一次；窗口宽高也一并恢复
            sp.edit().remove("lf_ball_dp").remove("lf_ball_alpha").remove("lf_panel_scale").remove("lf_panel_alpha")
                .remove("lf_autohide").remove("lf_panel_w").remove("lf_panel_h").remove("kx_mixer_tip_off").remove("cm_float_tip_off").apply()
            ball = 45f; ballA = 0.9f; scale = 0.85f; panelA = 1f; ah = true
        }.padding(vertical = 4.dp), fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
    }
}

/** 可折叠分组标题（借鉴 mobile-rvc）：折叠后标题旁显示当前值摘要；折叠状态记在 ui prefs fold_<key> */
@Composable
private fun FoldTitle(key: String, title: String, summary: String, folded: Boolean, onToggle: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable {
            val f = !folded; ctx.getSharedPreferences("ui", 0).edit().putBoolean("fold_$key", f).apply(); onToggle(f)
        }.padding(horizontal = 28.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Summary)
        if (folded && summary.isNotEmpty()) Text(summary, Modifier.weight(1f).padding(start = 10.dp), fontSize = 12.sp, color = Summary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        else Spacer(Modifier.weight(1f))
        FoldArrow(!folded, Summary, size = 18.dp)
    }
}

@Composable
private fun rememberFold(key: String): androidx.compose.runtime.MutableState<Boolean> {
    val ctx = LocalContext.current
    return remember { mutableStateOf(ctx.getSharedPreferences("ui", 0).getBoolean("fold_$key", false)) }
}

/**
 * 设置页「声纹」：下拉选 关 / 声纹门限（CAM++）/ 声纹聚焦（Alkove），二者互斥，默认关；只作用于 AI 实时变声。
 * 门限：录入声纹（约 10 秒）、阈值、删除；聚焦：Timbre 学习声纹（约 8 秒）、删除，未注册时按就近人声运行。
 */
@Composable
private fun VoiceprintCard(vm: MainViewModel, st: UiState, mode: Int, setMode: (Int) -> Unit) {
    val prog by vm.vpProgress.collectAsStateWithLifecycle()
    var gen by remember { mutableIntStateOf(0) }
    val data = remember(gen) { vm.vpData() }
    val model = remember(gen, prog) { vm.vpModelReady() }
    val fTime = remember(gen) { vm.focusPrintTime() }
    val fModel = remember(gen, prog) { vm.focusModelsReady() }
    var thr by remember { mutableFloatStateOf(vm.vpThr()) }
    var permFor by remember { mutableIntStateOf(1) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) vm.toast(tr("需要麦克风权限才能录音"))
        else if (permFor == 2) vm.focusEnroll { gen++ } else vm.vpEnroll { gen++ }
    }
    val busy = prog != null
    val fmt = { t: Long -> java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t)) }
    GlassDropdownPreference(items = listOf(tr("关"), tr("声纹门限"), tr("声纹聚焦（Alkove）")), selectedIndex = mode, title = tr("声纹模式"),
        summary = when (mode) {
            1 -> when {
                data == null -> tr("未录入声纹，录入后生效。像你本人的声音正常变声，旁人说话变声后压低 20 dB（AI 实时变声）")
                !model -> tr("打开时会下载声纹模型（约 27 MB）")
                else -> tr("像你本人的声音正常变声，旁人说话变声后压低 20 dB（AI 实时变声）。叠加在静音门限之后")
            }
            2 -> when {
                !fModel -> tr("选择时会下载声纹聚焦模型（约 4.5 MB）")
                fTime == null -> tr("未注册声纹：按就近人声运行，保留离麦克风最近、最响的人声。注册后只保留你的声音（AI 实时变声）")
                else -> tr("只保留你的声音，压低旁人说话和背景声后再变声（AI 实时变声）")
            }
            else -> tr("默认关闭。声纹门限：不像你的声音压低 20 dB；声纹聚焦：从混杂的声音里只留下你的声音再变声")
        },
        enabled = !busy,
        onSelectedIndexChange = { m -> if (m != mode) vm.setVpMode(m) { r -> setMode(r); gen++ } })
    if (busy && mode == 0) Text(prog ?: "", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = Summary)
    if (mode == 1) {
        // 2.1.1-alpha.6：变声中也能录入，走实时链路（与打分同一录音源 / 设备 / 系统处理，分数更准）；未变声时仍在 App 内用机身麦录
        ArrowPreference(title = if (data == null) tr("录入声纹") else tr("重新录入声纹"),
            summary = prog ?: when {
                data == null && st.liveOn -> tr("变声中录入（推荐）：用平常的音量连续说约 {0} 秒，直接取实时链路的声音", com.taocrypt.micmask.Voiceprint.ENROLL_S)
                data == null -> tr("在安静环境用平常的音量连续说约 {0} 秒。建议开着变声录入，分数更准", com.taocrypt.micmask.Voiceprint.ENROLL_S)
                data.source == com.taocrypt.micmask.Voiceprint.SRC_LIVE -> tr("已录入（变声中） · {0}", fmt(data.time))
                else -> tr("已录入（未变声时） · {0}。开着变声重新录入，分数更准", fmt(data.time))
            },
            onClick = {
                if (busy) vm.vpCancelEnroll()
                else if (!vm.hasMicPermission()) { permFor = 1; perm.launch(android.Manifest.permission.RECORD_AUDIO) }
                else vm.vpEnroll { gen++ }
            })
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row { Text(tr("放行阈值"), Modifier.weight(1f), fontSize = 14.sp)
                Text(tr("放行 {0} / 压低 {1}", "%.2f".format(thr), "%.2f".format(com.taocrypt.micmask.VpDecision.thresholds(thr).second)), color = Summary) }
            Slider(value = thr, onValueChange = { thr = (it * 20).roundToInt() / 20f; vm.setVpThr(thr) }, valueRange = 0.1f..0.7f, steps = 11,
                onValueChangeFinished = { vm.commitAiTune() })
            Text(tr("相似度（近两次平均）高于放行阈值判为本人；低于压低阈值（放行 − 0.07）判为旁人，变声后的声音压低 20 dB；两者之间保持上一判定，本人说完再放行 0.7 秒。本人的字被压低就调低，旁人声音漏进来就调高。默认 {0}", "%.2f".format(com.taocrypt.micmask.SpeakerGate.DEFAULT_THR)), fontSize = 12.sp, color = Summary)
            // after-211：按录入后本人说话时实测的相似度给建议阈值，一键采用；不自动改
            if (data != null) VpSuggestRow(vm, st, gen, thr) { thr = it }
        }
        if (data != null && !busy) ArrowPreference(title = tr("删除声纹"), summary = tr("删除录入的声纹并关闭声纹门限"),
            onClick = { vm.vpDelete(); setMode(0); gen++ })
    }
    if (mode == 2) {
        ArrowPreference(title = if (fTime == null) tr("注册声纹（Alkove）") else tr("重新注册声纹（Alkove）"),
            summary = prog ?: if (fTime == null) tr("可选。在安静环境用平常的音量连续说约 {0} 秒，学够自动结束", com.taocrypt.micmask.AlkoveStore.ENROLL_S)
                else tr("已注册 · {0}", fmt(fTime)),
            enabled = !st.liveOn,
            onClick = {
                if (busy) vm.vpCancelEnroll()
                else if (!vm.hasMicPermission()) { permFor = 2; perm.launch(android.Manifest.permission.RECORD_AUDIO) }
                else vm.focusEnroll { gen++ }
            })
        if (st.liveOn) Text(tr("变声中不能录入，先关闭变声"), Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = Summary)
        if (fTime != null && !busy) ArrowPreference(title = tr("删除声纹（Alkove）"), summary = tr("删除后按就近人声运行"),
            onClick = { vm.focusDelete(); gen++ })
    }
}

/** 声纹门限建议阈值（after-211）：变声中每 5 秒向注入进程取一次录入后本人语音的相似度，攒够后显示建议值和「采用」 */
@Composable
private fun VpSuggestRow(vm: MainViewModel, st: UiState, gen: Int, thr: Float, apply: (Float) -> Unit) {
    var sug by remember(gen) { mutableStateOf(vm.vpSuggestion(refresh = false)) }
    LaunchedEffect(gen, st.liveOn) {
        while (st.liveOn) {
            sug = withContext(Dispatchers.IO) { vm.vpSuggestion(refresh = true) }
            kotlinx.coroutines.delay(5000)
        }
    }
    val s = sug
    Column(Modifier.padding(top = 8.dp)) {
        if (s == null) {
            if (st.liveOn) Text(tr("建议阈值：开着声纹门限正常说话，攒够 {0} 次你本人语音的相似度后在这里给出", com.taocrypt.micmask.VpSuggest.MIN_SAMPLES), fontSize = 12.sp, color = Summary)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("建议放行阈值 {0}", "%.2f".format(s.thr)), Modifier.weight(1f), fontSize = 14.sp)
            if (kotlin.math.abs(s.thr - thr) >= 0.001f)
                top.yukonga.miuix.kmp.basic.TextButton(tr("采用"), onClick = { apply(s.thr); vm.vpApplySuggestion(s.thr) })
            else Text(tr("已采用"), color = Summary)
        }
        Text(tr("根据录入后你本人说话时实测的 {0} 次相似度（低分位 {1}、中位 {2}）减去余量 {3} 得出，范围 {4}–{5}；只在你点「采用」时修改。录入后这段时间旁人说话多的话，建议值会偏低",
            s.n, "%.2f".format(s.low), "%.2f".format(s.median), "%.2f".format(com.taocrypt.micmask.VpSuggest.MARGIN),
            "%.2f".format(com.taocrypt.micmask.VpSuggest.LO), "%.2f".format(com.taocrypt.micmask.VpSuggest.HI)), fontSize = 12.sp, color = Summary)
        if (s.clamp < 0) Text(tr("你本人的相似度偏低，建议值已到下限：建议在平时使用的环境里开着变声重新录入声纹"), fontSize = 12.sp, color = Summary)
    }
}

/** 设置栏分组在 LazyColumn 里的位置（[settingsPage] 增删 item 时同步改） */
private val SETTINGS_INDEX = mapOf("repo" to 3)

private fun LazyListScope.settingsPage(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    item {
        var f by rememberFold("voice")
        val sum = listOf(if (vm.scopeAuto()) tr("自动识别") else tr("手动 {0} 个", vm.whitelist().size),
            if (st.liveAec) tr("降噪开") else tr("降噪关"), if (st.liveMonitor) tr("耳返开") else tr("耳返关"),
            if (st.liveFloat) tr("悬浮窗开") else tr("悬浮窗关")).joinToString(" · ")
        Column {
        FoldTitle("voice", tr("变声设置"), sum, f) { f = it }
        FoldContent(!f) { Card(Modifier.fillMaxWidth().padding(PagePad)) {
            val n = vm.whitelist().size
            var auto by remember { mutableStateOf(vm.scopeAuto()) }
            GlassDropdownPreference(items = listOf(tr("自动识别"), tr("手动选择")), selectedIndex = if (auto) 0 else 1, title = tr("生效范围"),
                summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (auto) tr("任何应用开始录音都会变声，不用选应用") else tr("只对下面选中的目标应用变声"),
                enabled = !st.liveOn, onSelectedIndexChange = { auto = it == 0; vm.setScopeAuto(auto) })
            if (!auto) ArrowPreference(title = tr("目标应用"), summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (n == 0) tr("未选择，只做本机试听") else tr("已选 {0} 个应用", n),
                enabled = !st.liveOn, onClick = { if (st.liveOn) vm.toast(tr("请先关闭变声，再修改目标应用")) else open("whitelist") })
            var mic by remember(vm.aiResetGen.intValue) { mutableIntStateOf(vm.aiMic()) }
            val micCtx = LocalContext.current
            // phone15：「蓝牙耳机」需要 BLUETOOTH_CONNECT（API 31+）：选择时申请，拒绝就不切换
            // 2.1.4-alpha.2 B1：第一次选「蓝牙耳机」弹一次说明（蓝牙麦 = 通话模式，视频 / 音乐变单声道）
            var btHint by remember { mutableStateOf(false) }
            val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                if (ok) { mic = 3; vm.setAiMic(3); if (!vm.btMicHintSeen()) btHint = true }
                else android.widget.Toast.makeText(micCtx, tr("没有蓝牙权限，无法使用蓝牙耳机麦克风"), android.widget.Toast.LENGTH_LONG).show()
            }
            GlassDropdownPreference(items = listOf(tr("自动"), tr("机身麦"), tr("耳机麦"), tr("蓝牙耳机")), selectedIndex = mic, title = tr("输入通道"),
                summary = when (mic) {
                    1 -> tr("始终使用机身麦克风"); 2 -> tr("使用耳机麦克风，未连接时用机身")
                    3 -> tr("使用蓝牙耳机麦克风（通话音质，约 16 kHz），断开时自动回退") + vm.btInputNames().let { if (it.isEmpty()) tr("（当前未连接）") else "（$it）" } +
                        tr("。期间耳机处于通话模式，播放的视频 / 音乐会变成单声道、音质下降，建议用机身麦")
                    else -> tr("连接耳机时自动使用耳机麦克风")
                },
                onSelectedIndexChange = {
                    if (it == 3 && !vm.btConnectGranted()) btPerm.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
                    else { mic = it; vm.setAiMic(it); if (it == 3 && !vm.btMicHintSeen()) btHint = true }
                })
            if (mic == 3) {
                var lazy by remember { mutableStateOf(vm.btLazy()) }
                SwitchPreference(checked = lazy, onCheckedChange = { lazy = it; vm.setBtLazy(it) }, title = tr("按需占用"),
                    summary = if (lazy) tr("已开：目标应用停止录音 3 秒后释放蓝牙通话链路，视频 / 音乐恢复立体声；开麦时先用机身麦顶上，约 0.5–1.5 秒后切到蓝牙麦")
                    else tr("已关：变声期间一直占用蓝牙通话链路（开头不会混入机身麦，但视频 / 音乐一直是单声道）"))
            }
            if (btHint) WindowDialog(show = true, title = tr("蓝牙耳机麦克风"), onDismissRequest = { btHint = false; vm.setBtMicHintSeen() }) {
                Text(tr("用蓝牙耳机的麦克风时，系统会让耳机进入通话模式：期间播放的视频、音乐会变成单声道，音质也明显下降（只有约 16 kHz）。这是蓝牙通话协议的限制，不是 MicMask 的问题。"), fontSize = 14.sp)
                Text(tr("建议：输入通道用机身麦，耳机只用来听。一定要用蓝牙麦时，可打开下面的「按需占用」，只在目标应用录音时占用通话链路。"), fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(top = 8.dp))
                TextButton(tr("改用机身麦"), onClick = { btHint = false; vm.setBtMicHintSeen(); mic = 1; vm.setAiMic(1) },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                TextButton(tr("知道了"), onClick = { btHint = false; vm.setBtMicHintSeen() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            }
            // test16：「抓取方式」（伴奏抓取，声卡页调音台「伴奏 → 抓取播放」用）放「输入通道」下面，改回与同页其他项同级的下拉选择（标题 + 当前值）
            var capMode by remember { mutableIntStateOf(vm.accCapMode()) }
            GlassDropdownPreference(items = listOf(tr("自动"), tr("scrcpy"), tr("Quve")), selectedIndex = capMode, title = tr("抓取方式"),
                summary = when (capMode) {
                    1 -> tr("照常外放，部分 App 抓不到")
                    2 -> tr("能抓更多 App，原声略延迟")
                    else -> tr("自动：先试上次成功的方式，失败或 3 秒全静音则换另一种")
                },
                onSelectedIndexChange = { capMode = it; vm.setAccCapMode(it) })
            SwitchPreference(checked = st.liveAec, onCheckedChange = { if (it != st.liveAec) vm.toggleLiveAecAnywhere() }, title = tr("降噪模式"),
                summary = (if (st.liveAec) tr("已开：回声消除 + 降噪") else tr("已关：原始麦克风，音质优先")) + if (st.liveOn) tr("（切换会重启变声）") else "")
            var aecOn by remember { mutableStateOf(vm.aecMode() != 0) }
            SwitchPreference(checked = aecOn, onCheckedChange = { aecOn = it; vm.setAecMode(if (it) 1 else 0) }, title = tr("回声消除"),
                summary = if (aecOn) tr("实验功能，已开：消除耳返/录制预览外放进麦克风的回声；通话录音源的系统回声消除确实生效时、或耳返关闭时自动旁路。消不掉 QQ 等应用外放出来的对方声音，外放请戴耳机") else tr("实验功能，默认关闭。外放耳返时可打开试试"))
            var cr by remember { mutableStateOf(vm.callRecycle()) }
            SwitchPreference(checked = cr, onCheckedChange = { cr = it; vm.setCallRecycle(it) }, title = tr("通话接管"),
                summary = tr("通话开始后对方无声时，自动重新接管"))
            var rc by remember { mutableStateOf(vm.recCompat()) }
            SwitchPreference(checked = rc, onCheckedChange = { rc = it; vm.setRecCompat(it) }, title = tr("兼容录音"),
                summary = tr("录音失败时自动启用，打开则始终使用"))
            // 12-20 用户要求：「实时耳返」连同「耳返音量」挪到「兼容录音」正下方（只改位置）
            SwitchPreference(checked = st.liveMonitor, onCheckedChange = { vm.requestLiveMonitor(it) }, title = tr("实时耳返"),
                summary = tr("变声后的声音送到耳机"))
            // 耳返音量（0–100%，1% 一档，默认 100%）：只在耳返开着时显示；不在「恢复默认」范围里。拖动时约 100 ms 下发一次，松手补发
            if (st.liveMonitor) {
                var mv by remember { mutableFloatStateOf(vm.monVolume()) }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(Modifier.padding(top = 6.dp)) { Text(tr("耳返音量"), Modifier.weight(1f), fontSize = 14.sp); Text("${(mv * 100).roundToInt()}%", fontSize = 13.sp, color = Summary) }
                    Slider(value = mv, onValueChange = { mv = (it * 100).roundToInt() / 100f; vm.setMonVolume(mv) }, valueRange = 0f..1f,
                        onValueChangeFinished = { vm.commitMonVolume(mv) })
                }
            }
            SwitchPreference(checked = st.liveFloat, onCheckedChange = { vm.setLiveFloat(it) }, title = tr("悬浮窗开关"),
                summary = tr("单击展开 · 双击打开 App · 长按关闭"))
            if (st.liveFloat) FloatLookSettings()
        } }
        }
    }
    item {
        var f by rememberFold("vp")
        var mode by remember { mutableIntStateOf(vm.vpMode()) }
        Column {
            FoldTitle("vp", tr("声纹识别"), when (mode) { 1 -> tr("声纹门限"); 2 -> tr("声纹聚焦"); else -> tr("已关") }, f) { f = it }
            FoldContent(!f) { Card(Modifier.fillMaxWidth().padding(PagePad)) { VoiceprintCard(vm, st, mode) { mode = it } } }
        }
    }
    item {
        var f by rememberFold("mode")
        Column {
            FoldTitle("mode", tr("运行模式"), (if (st.privMode) tr("系统权限实时") else if (st.speakerMode) tr("普通模式（录播）") else tr("Shizuku 实时")) +
                (if (st.zygMode && st.zygAvail && st.zygTargets.isNotEmpty()) tr(" · 进程内供音") else ""), f) { f = it }
            FoldContent(!f) { PermModeCard(vm, st, open) }
        }
    }
    item {
        var f by rememberFold("repo")
        val flashOn = SettingsJump.flash.value == "repo"
        LaunchedEffect(flashOn) { if (flashOn) f = false }
        Column {
            FoldTitle("repo", tr("模型仓库"), tr("{0}/{1} 个启用", st.repos.count { it.on }, st.repos.size), f) { f = it }
            FoldContent(!f) { RepoSetting(vm, st) }
        }
    }
    item { SmallTitle(tr("其他")) }
    item {
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            ArrowPreference(title = tr("外观"), summary = tr("深浅色、莫奈取色、底栏样式"), onClick = { open("theme") })
            ArrowPreference(title = tr("日志"), summary = tr("查看、筛选、导出日志"), onClick = { open("logs") })
            ArrowPreference(title = tr("音频还原"), summary = tr("应用没声音时点这里还原"), onClick = { vm.repairAudio() })
            ArrowPreference(title = tr("停止注入"), summary = tr("变声停不下来时点这里"), onClick = { vm.forceStopInjectors() })
            var askReset by remember { mutableStateOf(false) }
            ArrowPreference(title = tr("重置换源"), summary = tr("某个应用一直没声音时点这里重试"), onClick = { askReset = true })
            if (askReset) WindowDialog(show = true, title = tr("重置换源"), onDismissRequest = { askReset = false }) {
                Text(tr("清掉本机记住的换源结果（哪些应用换录音方式无效、通话录音方式会被抢占），下次变声重新判定。确定重置？"), fontSize = 14.sp)
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(tr("取消"), onClick = { askReset = false }, modifier = Modifier.weight(1f))
                    TextButton(tr("重置"), onClick = { askReset = false; vm.clearSwitchRecords() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
            ArrowPreference(title = tr("使用教程"), summary = tr("安装、模式、AI 变声与常见问题"), onClick = { open("manual") })
            var bw by remember { mutableStateOf(vm.batteryWhitelisted()) }
            ArrowPreference(title = tr("电池白名单"), summary = if (bw) tr("已加入。只影响 App 进程（界面、悬浮窗），不影响 shell 注入进程里的变声推理") else tr("未加入，点此一键加入。只影响 App 进程（界面、悬浮窗），对 shell 注入进程里的变声推理无效，切后台卡顿通常不是它造成的"),
                onClick = { vm.addBatteryWhitelist { bw = it } })
            BackupRestorePreference(vm, st)
            ArrowPreference(title = tr("关于 MicMask"), summary = tr("v{0} · 更新、反馈、赞赏", com.taocrypt.micmask.BuildConfig.VERSION_NAME), onClick = { open("about") })
        }
    }
}

@Composable
private fun RepoSetting(vm: MainViewModel, st: UiState) {
    // editing：null 不显示；"" 新增；其它为正在编辑的仓库地址
    var editing by remember { mutableStateOf<String?>(null) }
    // 添加 / 改成官方仓库（地址含 Taocrypt/MicMask）后弹一次说明
    var officialNote by remember { mutableStateOf(false) }
    // 用户 12-16 23:35：从「打开模型仓库设置」跳来时，只在「添加仓库」按钮上闪烁描边高亮（先确保按钮滚进可见区）
    val addBiv = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val hl = remember { androidx.compose.animation.core.Animatable(0f) }
    val hlColor = MiuixTheme.colorScheme.primary
    val flashOn = SettingsJump.flash.value == "repo"
    // 12-16 23:56 用户反馈看不到效果：改为按钮外包一层主色底 + 缩放脉冲（不依赖按钮自身绘制）；flash 由这里播完再清（不再由外层定时清，避免分组刚展开就被清掉）
    val pulse = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(flashOn) {
        if (!flashOn) return@LaunchedEffect
        runCatching { com.taocrypt.micmask.L.i("设置栏：添加仓库按钮高亮") }
        kotlinx.coroutines.delay(350)
        runCatching { addBiv.bringIntoView() }
        kotlinx.coroutines.delay(150)
        repeat(3) {
            kotlinx.coroutines.coroutineScope {
                launch { hl.animateTo(1f, androidx.compose.animation.core.tween(260)); hl.animateTo(0.2f, androidx.compose.animation.core.tween(340)) }
                launch { pulse.animateTo(1.06f, androidx.compose.animation.core.tween(260)); pulse.animateTo(1f, androidx.compose.animation.core.tween(340)) }
            }
        }
        hl.animateTo(0f, androidx.compose.animation.core.tween(400))
        SettingsJump.flash.value = ""
    }
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            if (st.repos.isEmpty()) Text(tr("还没有模型仓库。仓库为社区维护，请只添加你信任、有权使用的仓库。"),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = Summary)
            ReorderList(st.repos, key = { it.url }, onMove = { a, b -> vm.moveRepo(a, b) }) { r, handle, dragging ->
                Row(Modifier.fillMaxWidth()
                    .background(if (dragging) MiuixTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                    .clickable { editing = r.url }.padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("⋮⋮", handle.padding(horizontal = 10.dp, vertical = 10.dp), fontSize = 16.sp, color = Summary)
                    Column(Modifier.weight(1f)) {
                        Text(r.label, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            color = if (r.on) MiuixTheme.colorScheme.onSurface else Summary)
                        if (r.name.isNotBlank()) Text(r.url.substringAfter("://"), fontSize = 12.sp, color = Summary, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    Switch(checked = r.on, onCheckedChange = { vm.toggleRepo(r.url, it) })
                }
            }
            Text(tr("长按 ⋮⋮ 震动后拖动排序，靠上的仓库优先；点一项可改备注名或删除。"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                fontSize = 12.sp, color = Summary)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(tr("刷新全部"), onClick = { vm.refreshRepo(com.taocrypt.micmask.repo.RepoRefreshGate.Kind.MANUAL) }, enabled = st.repos.any { it.on } && !st.repoLoading, modifier = Modifier.weight(1f))
                Box(Modifier.weight(1f).bringIntoViewRequester(addBiv)
                    .graphicsLayer { scaleX = pulse.value; scaleY = pulse.value }
                    .clip(RoundedCornerShape(18.dp)).background(hlColor.copy(alpha = 0.45f * hl.value)).padding(3.dp)) {
                    TextButton(tr("添加仓库"), onClick = { editing = "" }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
            if (st.repoMsg.isNotBlank()) Text(st.repoMsg, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            // 获取成功：醒目提示去 AI 变声页的「模型仓库」看音色，可一键跳过去
            if (!st.repoLoading && st.repoDoneCount > 0) Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(tr("已获取 {0} 个音色，到「变声 → AI 变声」的「模型仓库」查看", st.repoDoneCount), Modifier.weight(1f),
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
                Text(tr("去查看"), Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.setVoiceTab(0); VoiceJump.go(); PageJump.go(0) }
                    .padding(horizontal = 10.dp, vertical = 6.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.primary)
            }
        }
    }
    editing?.let { old ->
        val cur = st.repos.firstOrNull { it.url == old }
        var url by remember(old) { mutableStateOf(cur?.url.orEmpty()) }
        var name by remember(old) { mutableStateOf(cur?.name.orEmpty()) }
        // after-211：保存前先检查清单；有错误 / 不规范时留在对话框里提示，可改地址或「仍然添加」
        var checking by remember(old) { mutableStateOf(false) }
        var chk by remember(old) { mutableStateOf<com.taocrypt.micmask.repo.ModelRepo.Check?>(null) }
        var chkFor by remember(old) { mutableStateOf("") }
        var fixedFrom by remember(old) { mutableStateOf("") }
        // 剪贴板自动填入的提示（只在新增时读一次剪贴板）
        var clipNote by remember(old) { mutableStateOf("") }
        // 非官方仓库保存前的风险确认：非 null = 正在确认这个地址
        var riskFor by remember(old) { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(old) {
            if (cur != null) return@LaunchedEffect
            when (val f = vm.repoClipFill()) {
                is com.taocrypt.micmask.repo.RepoShare.Fill.Filled -> { url = f.url; if (f.name.isNotEmpty()) name = f.name; clipNote = tr("已从剪贴板填入") }
                is com.taocrypt.micmask.repo.RepoShare.Fill.Exists -> clipNote = tr("剪贴板里的仓库已添加")
                else -> {}
            }
        }
        fun saveAndNote(u: String) {
            vm.saveRepo(cur?.url, u, name)
            if (com.taocrypt.micmask.repo.OfficialRepo.isOfficial(u) && (cur == null || !com.taocrypt.micmask.repo.OfficialRepo.isOfficial(cur.url))) officialNote = true
            editing = null
        }
        // 新增或改了地址、且不是官方仓库：先确认风险再保存
        fun confirmSave(u: String) {
            if (!com.taocrypt.micmask.repo.OfficialRepo.isOfficial(u) && (cur == null || u.trim() != cur.url)) riskFor = u else saveAndNote(u)
        }
        val risk = riskFor
        WindowDialog(show = true, title = if (risk != null) tr("添加非官方仓库") else if (cur == null) tr("添加模型仓库") else tr("编辑模型仓库"),
            summary = if (risk != null) null else tr("仓库为社区维护，请只添加你信任、有权使用的仓库"),
            onDismissRequest = { if (riskFor != null) riskFor = null else editing = null }) {
            if (risk != null) Column {
                Text(tr("该仓库由第三方维护，MicMask 无法审核其内容，可能含未经授权或有版权的音色、错误或有害的文件。请只添加你信任、有权使用的仓库，使用后果自行承担。"),
                    fontSize = 14.sp)
                TextButton(tr("我已了解风险，继续添加"), onClick = { riskFor = null; saveAndNote(risk) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                TextButton(tr("取消"), onClick = { riskFor = null }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    colors = ButtonDefaults.textButtonColorsPrimary())
            } else Column {
                TextField(value = name, onValueChange = { name = it.take(20) }, label = tr("备注名（可空）"), singleLine = true)
                Spacer(Modifier.height(8.dp))
                TextField(value = url, onValueChange = { url = it; chk = null; fixedFrom = ""; clipNote = "" }, label = tr("仓库地址或 models.json 链接"), singleLine = true)
                if (clipNote.isNotEmpty()) Text(clipNote, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
                if (fixedFrom.isNotEmpty()) Text(tr("已自动修正地址（原来是 {0}）", fixedFrom), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
                if (checking) Text(tr("正在检查仓库…"), fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
                chk?.let { c ->
                    val red = Color(0xFFE5484D)
                    if (c.error.isNotEmpty()) Text("✕ " + c.error, fontSize = 12.sp, color = red, modifier = Modifier.padding(top = 6.dp))
                    else {
                        Text("✓ " + c.summary, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
                        c.warnings.forEach { Text("⚠ " + it, fontSize = 12.sp, color = Color(0xFFE8A33D), modifier = Modifier.padding(top = 2.dp)) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (cur != null) TextButton(tr("删除"), onClick = { vm.removeRepo(old); editing = null }, modifier = Modifier.weight(1f))
                    else TextButton(tr("取消"), onClick = { editing = null }, modifier = Modifier.weight(1f))
                    // 已检查过当前地址且有问题 → 按钮变「仍然添加」/「仍然保存」，再点直接存
                    val flagged = chk != null && chkFor == url.trim() && (chk!!.error.isNotEmpty() || chk!!.warnings.isNotEmpty())
                    TextButton(if (flagged) (if (cur == null) tr("仍然添加") else tr("仍然保存")) else tr("保存"), onClick = {
                        if (flagged) { confirmSave(url) }
                        // 只改备注名不重新检查
                        else if (cur != null && url.trim() == cur.url) { vm.saveRepo(cur.url, url, name); editing = null }
                        else { checking = true; chk = null
                            // after-211：协议头写错、多空格、中文标点等先自动修正，并把修正后的地址回填到输入框
                            val u = com.taocrypt.micmask.repo.ModelRepo.normalizeInput(url)
                            if (u != url.trim()) { fixedFrom = url.trim(); url = u }
                            scope.launch { val c = vm.checkRepo(cur?.url, u); checking = false; chk = c; chkFor = u
                                if (c.error.isEmpty() && c.warnings.isEmpty()) { confirmSave(u) } } }
                    }, enabled = url.isNotBlank() && !checking,
                        modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
                // 分享 / 复制已保存的仓库（用已保存的备注名和地址）
                if (cur != null) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("分享"), onClick = { vm.shareRepo(cur) }, modifier = Modifier.weight(1f))
                    TextButton(tr("复制"), onClick = { vm.copyRepo(cur) }, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    if (officialNote) WindowDialog(show = true, title = tr("关于官方模型仓库"), onDismissRequest = { officialNote = false }) {
        Column {
            listOf(
                tr("官方仓库的音色模型来自社区维护，仅供试用，不保证变声效果；想要更好的效果，可以自己导入音色模型。"),
                tr("本项目不提供任何额外的音色模型，尤其是未经授权或有版权的模型。如果你有已获授权的音色，欢迎到仓库提交 PR 投稿；也可以按仓库规范自建仓库使用。"),
                tr("MicMask 完全开源免费，相关免责声明见仓库 README。"),
            ).forEach { Text(it, fontSize = 13.sp, color = Summary, modifier = Modifier.padding(bottom = 8.dp)) }
            TextButton(tr("知道了"), onClick = { officialNote = false }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

@Composable
private fun ThemePage(ui: UiPrefs) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        com.taocrypt.micmask.ui2.chrome.ChromeTopSpacer()
        SmallTitle(tr("语言"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            GlassDropdownPreference(items = listOf(tr("跟随系统"), "简体中文", "English"),
                selectedIndex = com.taocrypt.micmask.I18n.lang.coerceIn(0, 2), title = tr("界面语言"),
                summary = tr("日志始终为中文"),
                onSelectedIndexChange = { v ->
                    if (v != com.taocrypt.micmask.I18n.lang) {
                        com.taocrypt.micmask.I18n.set(ctx, v)
                        com.taocrypt.micmask.LiveService.refresh(ctx)
                        (ctx as? android.app.Activity)?.recreate()
                    }
                })
        }
        SmallTitle(tr("主题"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            GlassDropdownPreference(items = listOf(tr("跟随系统"), tr("浅色"), tr("深色")), selectedIndex = ui.mode, title = tr("深浅色"),
                onSelectedIndexChange = { ui.mode = it; ui.save() })
            SwitchPreference(checked = ui.oled, onCheckedChange = { ui.oled = it; ui.save() }, title = tr("纯黑背景"),
                summary = tr("深色模式下背景改为纯黑，OLED 屏更省电"), enabled = ui.mode != 1)
            SwitchPreference(checked = ui.monet, onCheckedChange = { ui.monet = it; ui.save() }, title = tr("莫奈取色"),
                summary = tr("按壁纸或所选主色生成整套配色"))
            if (ui.monet) GlassDropdownPreference(items = KeyColors.map { it.first }, selectedIndex = ui.key, title = tr("主色"),
                onSelectedIndexChange = { ui.key = it; ui.save() })
        }
        SmallTitle(tr("顶栏"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            SwitchPreference(checked = ui.topbar, onCheckedChange = { ui.topbar = it; ui.save() }, title = tr("模糊顶栏"),
                summary = if (ChromeCaps.realBlur) tr("顶栏透明，内容滚到顶栏下方时渐进模糊；二级页左上角改为圆形玻璃返回按钮")
                else tr("顶栏透明，内容滚到顶栏下方时渐显半透明遮罩（Android 12 以下没有实时模糊）；二级页左上角改为圆形玻璃返回按钮"))
        }
        SmallTitle(tr("底栏"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            // uiround2：「柔光玻璃」「液态玻璃」合并为一个下拉，去掉原「高斯模糊」；液态玻璃不可用时只能选柔光玻璃
            val liquidOk = ChromeCaps.liquidGlass
            GlassDropdownPreference(items = listOf(tr("柔光玻璃"), tr("液态玻璃")), selectedIndex = ui.navEff, title = tr("底栏样式"),
                summary = if (!liquidOk) tr("本机低于 Android 13，液态玻璃不可用，只能使用柔光玻璃")
                    else if (ui.navEff == ChromeStyle.NAV_LIQUID) tr("液态玻璃：透镜折射的悬浮底栏（默认）")
                    else tr("柔光玻璃：磨砂模糊的悬浮底栏，所有 Android 版本都能用"),
                itemEnabled = { it == ChromeStyle.NAV_SOFT || liquidOk },
                onSelectedIndexChange = { ui.nav = it; ui.save() })
        }
        SmallTitle(tr("侧栏"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            SwitchPreference(checked = ui.rail, onCheckedChange = { ui.rail = it; ui.save() }, title = tr("宽屏侧栏"),
                summary = tr("平板、折叠屏展开或横屏等宽屏时，用左侧柔光玻璃侧栏代替底栏"))
        }
        SmallTitle(tr("形状"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            SwitchPreference(checked = ui.squircle, onCheckedChange = { ui.squircle = it; ui.save() }, title = tr("连续曲率圆角"),
                summary = tr("卡片、按钮、弹窗、下拉面板等改用连续曲率（超椭圆）圆角，转角过渡更柔和；关闭后为普通圆角"))
        }
        SmallTitle(tr("省电"))
        Card(Modifier.fillMaxWidth().padding(PagePad)) {
            val ps = com.taocrypt.micmask.ui2.chrome.rememberPowerSave()
            SwitchPreference(checked = ui.saveBlur, onCheckedChange = { ui.saveBlur = it; ui.save() }, title = tr("省电模式时关闭模糊"),
                summary = tr("系统开启省电模式时，顶栏模糊、底栏玻璃与下拉面板改为半透明纯色") +
                    if (ps) tr("（当前已处于省电模式）") else "")
        }
        Text(tr("回退规则：液态玻璃需要 Android 13 及以上，更低版本只能用柔光玻璃。柔光玻璃、模糊顶栏和下拉选择面板在 Android 12 及以上是实时模糊，Android 12 以下改为半透明底色。主页左右边缘的系统返回手势区域内不会触发翻页。"),
            fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp).navigationBarsPadding())
    }
}

@Composable
private fun RepoItem(vm: MainViewModel, st: UiState, m: ModelRepo.RModel) {
    val busy = st.dlId == m.id
    val installed = remember(st.liveVoices, m.id, st.dlId) { vm.repoInstalled(m) }
    // 已装但缺部分合成器（如只有 0.5 s 档）：显示「缺 N 个文件」，按钮改为补全、只下缺的
    val missing = remember(st.liveVoices, m.id, st.dlId) { vm.repoMissing(m) }
    Column {
    Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontWeight = FontWeight.SemiBold)
                    val meta = listOfNotNull(m.author.takeIf { it.isNotBlank() }?.let { tr("作者 {0}", it) },
                        if (m.totalSize > 0) "%.0f MB".format(m.totalSize / 1048576f) else null,
                        if (installed && missing > 0) tr("缺 {0} 个文件", missing) else if (installed) tr("已安装") else null,
                        // 多仓库时标出来源
                        st.repos.takeIf { r -> r.count { it.on } > 1 }?.firstOrNull { it.url == m.repo }?.label).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, fontSize = 12.sp, color = Summary)
                }
                IconButton(onClick = { vm.downloadRepoModel(m, onlyMissing = missing > 0) }, enabled = st.dlId == null && !st.liveOn) {
                    Icon(if (installed && missing == 0) MiuixIcons.Refresh else MiuixIcons.Download,
                        if (missing > 0) tr("补全") else if (installed) tr("重新下载") else tr("下载"))
                }
            }
            if (m.desc.isNotBlank()) Text(m.desc, fontSize = 13.sp, color = Summary)
            if (m.license.isNotBlank()) Text(tr("授权：{0}", m.license), fontSize = 12.sp, color = Summary)
            RepoPreviewRow(vm, m)
            if (busy) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = st.dlProgress, modifier = Modifier.padding(end = 8.dp))
                Text("%.0f%%  %s".format(st.dlProgress * 100, st.dlName), fontSize = 12.sp,
                    color = Summary)
            }
        }
    }
    // 推荐位 model_download：下载中显示在该音色卡片下方，下载结束（busy=false）自动收起
    if (busy) BeaconSlotCard("model_download", st.liveOn, Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp))
    }
}


/** 音色卡片里的试听按钮：播所选素材（缺了就用另一段）转换后的版本，显示音调；播放中显示进度、再点停止 */
@Composable
private fun RepoPreviewRow(vm: MainViewModel, m: ModelRepo.RModel) {
    val VP = com.taocrypt.micmask.repo.VoicePreview
    val key = VP.pickKey(vm.prevSrc.value, m.preview.keys) ?: return
    val c = m.preview[key] ?: return
    val tok = VP.token(m.id, key)
    val on = vm.prevPlaying.value == tok
    val loading = vm.prevLoading.value == tok
    val primary = MiuixTheme.colorScheme.primary
    val label = (if (key == VP.MALE) tr("男声原素材 {0}", VP.pitchText(c.pitch)) else tr("女声原素材 {0}", VP.pitchText(c.pitch)))
    Row(Modifier.padding(top = 6.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(when { loading -> tr("下载中…"); on -> tr("■ 停止"); else -> tr("▶ 试听") }, Modifier.clip(RoundedCornerShape(10.dp))
            .background(if (on) primary else primary.copy(alpha = 0.15f))
            .clickable { vm.toggleVoicePreview(m, key) }.padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 12.sp, color = if (on) MiuixTheme.colorScheme.onPrimary else primary)
        Text(label + if (c.duration > 0) " · %.0f s".format(c.duration) else "", Modifier.padding(start = 8.dp).weight(1f), fontSize = 12.sp, color = Summary, maxLines = 1)
    }
    if (on) LinearProgressIndicator(progress = vm.prevProgress.floatValue, modifier = Modifier.padding(top = 6.dp, end = 8.dp))
}

/** 仿真旋钮：上下拖动调值，270° 行程 */
@Composable
fun Knob(label: String, value: Float, size: Dp = 64.dp, text: String? = null, reset: Float? = null, oneLine: Boolean = false, onChange: (Float) -> Unit) {
    val track = MiuixTheme.colorScheme.secondaryContainer
    val accent = MiuixTheme.colorScheme.primary
    val body = MiuixTheme.colorScheme.surfaceContainerHigh
    val cur by androidx.compose.runtime.rememberUpdatedState(value)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val start = remember { value }
        val hap = rememberHaptics()
        Canvas(Modifier.size(size).pointerInput(Unit) {
            detectDragGestures { ch, drag -> ch.consume(); val nv = (cur - drag.y / 300f + drag.x / 600f).coerceIn(0f, 1f); hap.onValue(cur, nv, reset ?: start); onChange(nv) }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { hap.edge(); onChange(reset ?: start) }) }) {
            val r = this.size.minDimension / 2
            val sw = r * 0.14f
            drawArc(track, 135f, 270f, false, style = Stroke(sw, cap = StrokeCap.Round),
                topLeft = Offset(sw / 2, sw / 2), size = androidx.compose.ui.geometry.Size(r * 2 - sw, r * 2 - sw))
            drawArc(accent, 135f, 270f * value, false, style = Stroke(sw, cap = StrokeCap.Round),
                topLeft = Offset(sw / 2, sw / 2), size = androidx.compose.ui.geometry.Size(r * 2 - sw, r * 2 - sw))
            drawCircle(body, r * 0.68f)
            val a = ((135f + 270f * value) * PI / 180).toFloat()
            drawLine(accent, center + Offset(cos(a), sin(a)) * (r * 0.25f), center + Offset(cos(a), sin(a)) * (r * 0.6f),
                strokeWidth = sw * 0.7f, cap = StrokeCap.Round)
        }
        val ov = if (oneLine) androidx.compose.ui.text.style.TextOverflow.Ellipsis else androidx.compose.ui.text.style.TextOverflow.Clip
        Text(label, fontSize = 12.sp, maxLines = if (oneLine) 1 else Int.MAX_VALUE, overflow = ov, softWrap = !oneLine, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(text ?: "${(value * 100).roundToInt()}", fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = if (oneLine) 1 else Int.MAX_VALUE, overflow = ov, softWrap = !oneLine)
    }
}

/** 调音推子：竖直拖动 */
@Composable
fun Fader(label: String, value: Float, text: String? = null, reset: Float? = null, onChange: (Float) -> Unit) {
    val track = MiuixTheme.colorScheme.secondaryContainer
    val accent = MiuixTheme.colorScheme.primary
    val cap = MiuixTheme.colorScheme.onSurface
    val cur by androidx.compose.runtime.rememberUpdatedState(value)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val start = remember { value }
        val hap = rememberHaptics()
        Canvas(Modifier.width(44.dp).height(180.dp).pointerInput(Unit) {
            detectVerticalDragGestures { ch, dy -> ch.consume(); val nv = (cur - dy / size.height).coerceIn(0f, 1f); hap.onValue(cur, nv, reset ?: start); onChange(nv) }
        }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { hap.edge(); onChange(reset ?: start) }) }) {
            val cx = size.width / 2
            val top = 12f; val bot = size.height - 12f
            drawLine(track, Offset(cx, top), Offset(cx, bot), strokeWidth = 8f, cap = StrokeCap.Round)
            val y = bot - (bot - top) * value
            drawLine(accent, Offset(cx, y), Offset(cx, bot), strokeWidth = 8f, cap = StrokeCap.Round)
            for (i in 0..10) { val ty = top + (bot - top) * i / 10f; drawLine(track, Offset(cx + 10f, ty), Offset(cx + 18f, ty), 2f) }
            drawRoundRect(cap, topLeft = Offset(cx - 18f, y - 10f), size = androidx.compose.ui.geometry.Size(36f, 20f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f))
        }
        Text(label, fontSize = 12.sp)
        Text(text ?: "${(value * 100).roundToInt()}", fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}


// ------------------------------------------------------------------ 白名单选择

/** round5：一行 = 一个应用在一个用户里（主空间 / 分身 / 工作资料各一行）；[user] = userId，[kind] 见 CloneUids.userKind */
private class AppInfo(val pkg: String, val label: String, val icon: ImageBitmap?, val installed: Long, val system: Boolean, val game: Boolean = false,
                      val user: Int = 0, val kind: Int = 0) {
    val key: String get() = com.taocrypt.micmask.inject.TargetSpec.token(pkg, user)
}

/** 行标题：主空间不加标注；分身 / 工作资料 / 其他用户标注用户号 */
private fun appRowLabel(a: AppInfo): String = when (a.kind) {
    com.taocrypt.micmask.inject.CloneUids.KIND_MAIN -> a.label
    com.taocrypt.micmask.inject.CloneUids.KIND_CLONE -> tr("{0}（分身 {1}）", a.label, a.user)
    com.taocrypt.micmask.inject.CloneUids.KIND_WORK -> tr("{0}（工作资料 {1}）", a.label, a.user)
    else -> tr("{0}（用户 {1}）", a.label, a.user)
}

@Composable
private fun WhitelistPage(vm: MainViewModel, zyg: Boolean = false, restart: List<String> = emptyList()) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs.main(ctx) }
    var all by remember { mutableStateOf<List<AppInfo>?>(null) }
    // zyg=true：进程内供音的白名单（模块 Zygisk 只在这些应用里加载），与 AudioPolicy 的目标应用分开
    var sel by remember { mutableStateOf(if (zyg) vm.zygTargets() else vm.whitelist()) }
    var q by remember { mutableStateOf("") }
    // 排序：0=名称（默认） 1=安装时间（新→旧）；记住上次选择（新键 wlSort2，旧 wlSort 的 0/1 含义相反，弃用）
    var sort by remember { mutableStateOf(prefs.getInt("wlSort2", 0)) }
    var showSys by remember { mutableStateOf(prefs.getBoolean("wlSystem", false)) }
    // 方向：安装时间默认新→旧，名称默认 A→Z；再点一次当前项切换
    var desc by remember { mutableStateOf(prefs.getBoolean("wlDesc2", sort == 1)) }
    LaunchedEffect(Unit) {
        if (zyg) vm.checkZygRestart()
        all = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val me = com.taocrypt.micmask.inject.MicInjector.myUserId()
            val selPkgs = com.taocrypt.micmask.inject.TargetSpec.pkgs(sel)
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launchable = pm.queryIntentActivities(launch, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.toSet()
            fun row(ai: android.content.pm.ApplicationInfo, pkg: String, installed: Long, user: Int, kind: Int, mainUser: Boolean): AppInfo? {
                if (pkg == ctx.packageName) return null
                // round7 N12：uid < 10000 的系统应用（系统电话 com.android.phone / incallui 等）注入接管不了，不列出（已选中的保留以便取消）
                if (com.taocrypt.micmask.inject.CloneUids.appId(ai.uid) < android.os.Process.FIRST_APPLICATION_UID && pkg !in selPkgs) return null
                // 2.1.4：进程内供音不列关键系统进程（SystemUI、桌面、GMS、电话、设置…，模块 loader 也会硬拒绝）；已选中的保留并标红以便取消
                if (zyg && pkg !in selPkgs && com.taocrypt.micmask.inject.ZygDeny.isCritical(pkg)) return null
                val sysFlag = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (ai.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                // 默认只列有桌面图标的用户应用（分身里的只看系统标志）；勾选「系统应用」后列出全部，已选中的始终保留
                return AppInfo(pkg, ai.loadLabel(pm).toString(),
                    runCatching { ai.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
                    installed, sysFlag || (mainUser && pkg !in launchable),
                    @Suppress("DEPRECATION") (ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME || (ai.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0),
                    user, kind)
            }
            val out = ArrayList<AppInfo>()
            pm.getInstalledPackages(0).forEach { pi -> val ai = pi.applicationInfo ?: return@forEach
                row(ai, pi.packageName, pi.firstInstallTime, me, com.taocrypt.micmask.inject.CloneUids.KIND_MAIN, true)?.let { out += it } }
            // round5：分身 / 工作资料等其他用户里的应用各列一行（只装在分身里、主空间没装的也列出）
            runCatching { vm.userApps() }.getOrDefault(emptyList()).forEach { u ->
                u.pkgs.forEach { pkg ->
                    val pi = runCatching { pm.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES) }.getOrNull() ?: return@forEach
                    val ai = pi.applicationInfo ?: return@forEach
                    row(ai, pkg, pi.firstInstallTime, u.id, u.kind, false)?.let { out += it }
                }
            }
            // 已选但本机查不到的条目（如分身已删除）：仍列出以便取消
            sel.mapNotNull { com.taocrypt.micmask.inject.TargetSpec.parseToken(it) }.filter { e -> e.user != null && out.none { it.pkg == e.pkg && it.user == e.user } }
                .forEach { e -> out += AppInfo(e.pkg, e.pkg, null, 0L, false, false, e.user!!,
                    com.taocrypt.micmask.inject.CloneUids.userKind(e.user!!, me, 0, null, null)) }
            out
        }
    }
    val collator = remember { java.text.Collator.getInstance(java.util.Locale.CHINA) }
    Column(Modifier.fillMaxSize()) {
        // 搜索与排序固定在顶部，让出模糊顶栏的高度（应用列表在其下方滚动）
        com.taocrypt.micmask.ui2.chrome.ChromeTopSpacer()
        TextField(value = q, onValueChange = { q = it }, label = tr("搜索应用"), singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val primary = MiuixTheme.colorScheme.primary
            Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(3.dp)) {
                listOf(tr("名称"), tr("安装时间")).forEachIndexed { i, t ->
                    val on = sort == i
                    val bg by animateColorAsState(if (on) primary else Color.Transparent, label = "wlsort")
                    Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp)).background(bg)
                        .clickable {
                            if (on) desc = !desc else { sort = i; desc = i == 1 }
                            prefs.edit().putInt("wlSort2", sort).putBoolean("wlDesc2", desc).apply()
                        },
                        contentAlignment = Alignment.Center) {
                        Text(if (on) t + if (desc) " ↓" else " ↑" else t, fontSize = 13.sp, maxLines = 1, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
            Row(Modifier.padding(start = 12.dp).clip(RoundedCornerShape(10.dp))
                .clickable { showSys = !showSys; prefs.edit().putBoolean("wlSystem", showSys).apply() }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state = ToggleableState(showSys), onClick = { showSys = !showSys; prefs.edit().putBoolean("wlSystem", showSys).apply() })
                Text(tr("系统应用"), fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp))
            }
        }
        val src = all
        if (src == null) Text(tr("正在读取应用列表…"), Modifier.padding(24.dp))
        else {
            val asc: Comparator<AppInfo> = if (sort == 1) compareBy { it.installed }
                else Comparator { x, y -> collator.compare(x.label, y.label) }
            val byOrder = if (desc) asc.reversed() else asc
            // 已选的置顶，其余按所选方式排
            val isOn = { a: AppInfo -> com.taocrypt.micmask.inject.TargetSpec.isOn(sel, a.pkg, a.user) }
            // 同一应用的主空间 / 分身行排在一起（主空间在前）
            val list = src.filter { (showSys || !it.system || isOn(it)) &&
                    (q.isBlank() || it.label.contains(q, true) || it.pkg.contains(q, true)) }
                .sortedWith(compareBy<AppInfo> { !isOn(it) }.then(byOrder).thenBy { it.pkg }.thenBy { it.kind }.thenBy { it.user })
            val fmt = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA) }
            if (zyg) Text(tr("进程内供音只在勾选的应用里加载（默认不选任何应用）。已在运行的应用需重启后生效；游戏的反作弊可能检测到进程内加载的代码。"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            if (zyg) Text(tr("为防止卡开机，系统界面、桌面、Google 服务、电话、设置等关键系统应用不会列出，模块也不会在其中加载。"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            // round10：勾选 / 保存后检测正在运行、加入白名单前就已启动的目标 → 提示需重启，并提供一键重启（root am force-stop）
            if (zyg && restart.isNotEmpty()) {
                val names = restart.joinToString("、") { p -> src.firstOrNull { it.pkg == p && it.kind == com.taocrypt.micmask.inject.CloneUids.KIND_MAIN }?.label ?: src.firstOrNull { it.pkg == p }?.label ?: p }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("需重启这些应用才能生效：{0}", names), fontSize = 12.sp, color = MiuixTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    TextButton(tr("一键重启"), onClick = { vm.restartZygTargets() }, modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (src.any { it.kind != com.taocrypt.micmask.inject.CloneUids.KIND_MAIN }) Text(tr("主空间和每个分身 / 工作资料里的应用分别列出"),
                fontSize = 12.sp, color = Summary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            Text(tr("{0} 个应用", list.size) + if (sel.isNotEmpty()) tr(" · 已选 {0} 个置顶", list.count(isOn)) else "", fontSize = 12.sp, color = Summary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.key }) { a ->
                    val on = isOn(a)
                    val denied = zyg && com.taocrypt.micmask.inject.ZygDeny.isCritical(a.pkg)
                    // 模块构建 6：字节系应用（自带 ShadowHook）用兼容方式加载
                    val byteApp = zyg && com.taocrypt.micmask.inject.ByteFamily.isByteFamily(a.pkg)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (a.icon != null) Image(a.icon, null, Modifier.size(40.dp)) else Spacer(Modifier.size(40.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(appRowLabel(a) + (if (a.system) tr(" · 系统") else "") + (if (zyg && a.game) tr(" · 游戏（反作弊风险）") else "") +
                                (if (byteApp) tr(" · 字节系（兼容加载）") else ""), fontWeight = FontWeight.Medium)
                            if (denied) Text(tr("系统关键应用，模块不会加载，请取消勾选"), fontSize = 11.sp, color = Color(0xFFE53935))
                            if (byteApp && !denied) Text(tr("模块用兼容方式加载，若仍卡在开屏，请取消勾选"), fontSize = 11.sp, color = Summary)
                            Text("${a.pkg} · ${fmt.format(java.util.Date(a.installed))}", fontSize = 11.sp, color = Summary, maxLines = 1)
                        }
                        Checkbox(state = ToggleableState(on), onClick = cb@{
                            if (denied && !on) { vm.toast(tr("系统关键应用，模块不会加载，请取消勾选")); return@cb }
                            // round5：按用户勾选；旧配置的纯包名第一次改动时展开成当时列出的各用户条目
                            sel = com.taocrypt.micmask.inject.TargetSpec.toggle(sel, a.pkg, a.user, src.filter { it.pkg == a.pkg }.map { it.user })
                            if (zyg) {
                                vm.setZygTargets(sel)
                                // 游戏：进程内供音会把代码加载进它的进程，反作弊可能检测到
                                if (!on && byteApp) android.widget.Toast.makeText(ctx, tr("{0} 是字节系应用：模块会用兼容方式加载（启动时不挂钩，等它自带的同类组件就绪后再接入）。若仍卡在开屏，请取消勾选、强行停止它，并关掉进程内供音改用默认注入", a.label), android.widget.Toast.LENGTH_LONG).show()
                                else if (!on && a.game) android.widget.Toast.makeText(ctx, tr("{0} 是游戏：进程内供音会把代码加载进游戏进程，可能被反作弊检测，请自行斟酌", a.label), android.widget.Toast.LENGTH_LONG).show()
                                else if (!on) vm.toast(tr("已加入；若该应用正在运行，需重启它才生效"))
                            } else vm.setWhitelist(sel)
                        })
                    }
                }
            }
        }
    }
}


// ------------------------------------------------------------------ 制作音效包

@Composable
private fun Mim3Page(vm: MainViewModel, st: UiState) {
    val ctx = LocalContext.current
    var group by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var desc by rememberSaveable { mutableStateOf("") }
    var alsoImport by rememberSaveable { mutableStateOf(true) }
    val items = remember { androidx.compose.runtime.mutableStateListOf<com.taocrypt.micmask.SoundBoard.PackItem>() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u -> if (items.none { it.uri == u }) items += com.taocrypt.micmask.SoundBoard.PackItem(u, com.taocrypt.micmask.SoundBoard.safe(com.taocrypt.micmask.SoundBoard.displayName(ctx, u)), com.taocrypt.micmask.SoundBoard.audioExt(ctx, u)) }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item { com.taocrypt.micmask.ui2.chrome.ChromeTopSpacer() }
        item { SmallTitle(tr("包信息")) }
        item {
            Card(Modifier.fillMaxWidth().padding(PagePad)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(value = group, onValueChange = { group = it.take(40) }, label = tr("分组名（导入后显示的分组）"), singleLine = true)
                    TextField(value = author, onValueChange = { author = it.take(40) }, label = tr("创作者"), singleLine = true)
                    TextField(value = desc, onValueChange = { desc = it.take(200) }, label = tr("简介（可选）"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("打包后同时导入本机"), Modifier.weight(1f), fontSize = 14.sp)
                        top.yukonga.miuix.kmp.basic.Switch(checked = alsoImport, onCheckedChange = { alsoImport = it })
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SmallTitle(tr("音效 {0} 个", items.size), Modifier.weight(1f))
                TextButton(tr("添加音频"), onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.padding(end = 12.dp))
            }
        }
        if (items.isEmpty()) item {
            Text(tr("点「添加音频」选择多个 mp3（也支持 ogg/m4a/wav/flac），文件原样打包不转码。"), Modifier.padding(horizontal = 28.dp, vertical = 4.dp), fontSize = 13.sp, color = Summary)
        }
        items(items.size, key = { items[it].uri.toString() }) { i ->
            val it0 = items[i]
            Card(Modifier.fillMaxWidth().padding(PagePad).padding(bottom = 8.dp)) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        TextField(value = it0.name, onValueChange = { v -> val k = items.indexOfFirst { x -> x.uri == it0.uri }; if (k >= 0) items[k] = it0.copy(name = v.take(40)) },
                            label = tr("名称 · .{0}", it0.ext), singleLine = true)
                    }
                    IconButton(onClick = { items.removeAll { x -> x.uri == it0.uri } }) { Icon(MiuixIcons.Delete, tr("移除")) }
                }
            }
        }
        item {
            Column(Modifier.padding(PagePad).padding(vertical = 12.dp)) {
                TextButton(if (st.sfxBusy.isNotEmpty()) st.sfxBusy else tr("打包为音效包"),
                    onClick = { vm.buildMim3(group, author, desc, items.toList(), alsoImport) },
                    enabled = st.sfxBusy.isEmpty() && items.isNotEmpty() && group.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary())
                Text(tr("保存到 Download/MicMask/<分组名>.mim3，可直接发给别人导入。"),
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 12.sp, color = Summary)
            }
        }
    }
}


/** 设置页「权限模式」：Shizuku（实时注入）/ 普通（扬声器外放）两个卡片按钮，底部描述随所选模式变化 */
@Composable
private fun PermModeCard(vm: MainViewModel, st: UiState, open: (String) -> Unit) {
    val primary = MiuixTheme.colorScheme.primary
    // 授权状态变化后 refreshInjectState 会更新 qqShizuku / speakerMode，以此作为 key 重新读取
    val permitted = remember(st.qqShizuku, st.speakerMode, st.forceNormal, st.rootMode, st.privMode) { com.taocrypt.micmask.inject.MicInjector.shizukuPermitted() }
    // 未授权 Shizuku 时实际按普通模式工作，选中态也显示为普通模式
    val effNormal = st.forceNormal || !permitted
    Card(Modifier.fillMaxWidth().padding(PagePad)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // 0=Shizuku 1=ROOT 2=普通
                listOf(0 to tr("Shizuku 模式"), 1 to tr("ROOT 模式"), 2 to tr("普通模式")).forEach { (mode, name) ->
                    val isNormal = mode == 2
                    // 系统权限模式生效时三个按钮都不选中，点任意一个即退出系统权限模式（st.privMode=false 时与原逻辑相同）
                    val sel = !st.privMode && (if (isNormal) effNormal else !effNormal && st.rootMode == (mode == 1))
                    val selMode = !st.privMode && !isNormal && !st.forceNormal && st.rootMode == (mode == 1)
                    val bg by animateColorAsState(if (sel) primary else MiuixTheme.colorScheme.surfaceContainer, label = "perm")
                    val fg = if (sel) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(bg)
                        .clickable(enabled = !st.liveOn) { if (!sel || (!isNormal && !permitted)) vm.setPermMode(mode) }
                        .padding(vertical = 14.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = fg, maxLines = 1)
                        Text(if (isNormal) tr("无需授权") else if (selMode && permitted) tr("已授权") else if (selMode) tr("未授权") else tr("点击切换"), fontSize = 12.sp, color = fg.copy(alpha = 0.75f))
                    }
                }
            }
            Text(when {
                st.liveOn -> tr("变声中不能切换，先关闭变声。")
                st.privMode -> tr("系统权限模式：MicMask 已作为系统特权应用安装（Magisk/KernelSU 模块），自带音频路由权限，注入服务在 App 内运行，不需要 Shizuku 或 Root 授权。适用于 shell 没有 MODIFY_AUDIO_ROUTING 的机型。实验功能。")
                effNormal -> tr("普通模式：不使用 Shizuku。变声和音效从扬声器外放，AI/普通变声为「录一句再放」的录播方式，声卡不可用；对方可能听到原声。") +
                    if (!st.forceNormal && !permitted) (if (st.rootMode) tr("\nRoot 未授权，点上方「ROOT 模式」重新申请。") else tr("\nShizuku 未授权，点上方「Shizuku 模式」申请。")) else ""
                st.rootMode -> tr("ROOT 模式：不需要 Shizuku，用 su 拉起注入服务（降为 shell 身份），功能与 Shizuku 模式相同。实验功能，没在 Magisk 上测过。")
                else -> tr("Shizuku 模式：把变声直接送进目标应用的麦克风，支持实时 AI 变声、普通变声和虚拟声卡。")
            }, fontSize = 12.sp, color = Summary)
        }
        // 只有 App 已被授予 MODIFY_AUDIO_ROUTING（刷了系统权限模块）才显示
        if (st.privAvail) GlassDropdownPreference(items = listOf(tr("关"), tr("开启")), selectedIndex = if (st.privMode) 1 else 0, title = tr("系统权限模式"),
            summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (st.privMode) tr("已开启：App 自带音频路由权限，不需要 Shizuku / Root") else tr("已检测到系统权限，可开启"),
            enabled = !st.liveOn, onSelectedIndexChange = { vm.setPrivMode(it == 1) })
        // 进程内供音（模块 Zygisk 部分）：检测到模块或用户开过才显示
        if (st.zygAvail || st.zygMode) {
            GlassDropdownPreference(items = listOf(tr("关"), tr("开启")), selectedIndex = if (st.zygMode) 1 else 0, title = tr("进程内供音（模块）"),
                summary = when {
                    st.liveOn -> tr("变声中不可修改，先关闭变声")
                    !st.zygAvail -> tr("不可用：") + com.taocrypt.micmask.inject.MicInjector.zygUnavailableWhy()
                    com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch != null -> com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch!!
                    st.zygMode && st.zygTargets.isEmpty() -> tr("已开启，但还没选目标应用：未选时仍走 AudioPolicy 注入")
                    st.zygMode -> tr("已开启：变声直接送进所选应用的录音读取，不走 AudioPolicy 注入；不可用时自动回退")
                    else -> tr("模块已生效，可开启")
                },
                enabled = !st.liveOn, onSelectedIndexChange = { vm.setZygMode(it == 1) })
            if (st.zygMode) ArrowPreference(title = tr("进程内供音目标应用"),
                summary = if (st.liveOn) tr("变声中不可修改，先关闭变声") else if (st.zygTargets.isEmpty()) tr("未选择（默认空）")
                    else if (st.zygRestart.isNotEmpty()) tr("已选 {0} 个应用；{1} 个正在运行，需重启才生效（点进去可一键重启）", st.zygTargets.size, st.zygRestart.size)
                    else tr("已选 {0} 个应用；已在运行的应用需重启才生效", st.zygTargets.size),
                enabled = !st.liveOn, onClick = { if (st.liveOn) vm.toast(tr("请先关闭变声，再修改目标应用")) else open("zygtargets") })
        }
        // 2.1.4：模块防卡开机自救——模块被自动降级 / 停用后显示，点开是恢复对话框
        if (st.moduleMode == "soft" || st.moduleMode == "partial" || st.moduleMode == "hard")
            ArrowPreference(title = tr("模块自救"), summary = when (st.moduleMode) {
                "hard" -> tr("模块已整体停用（上次开机异常），点此恢复")
                "partial" -> tr("模块已部分恢复，另一项仍关闭；点此查看")
                else -> tr("上次开机异常，模块已自动关闭系统权限与进程内供音，点此恢复")
            }, onClick = { vm.showModuleRescue() })
    }
}

/** alpha.10：安卓 13 以下 + Magisk Alpha 刷模块卡开机的醒目警告（红底） */
@Composable
internal fun MagiskAlphaWarning(modifier: Modifier = Modifier) {
    val red = androidx.compose.ui.graphics.Color(0xFFE5484D)
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth()
        .background(red.copy(alpha = 0.12f), androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
        .then(Modifier.border(1.5.dp, red, androidx.compose.foundation.shape.RoundedCornerShape(12.dp))).padding(12.dp)) {
        Text(tr("⚠ 高风险：可能卡开机"), fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = red)
        Text(tr("检测到这台手机是安卓 13 以下，并且在用 Magisk Alpha。近期刷入 MicMask 模块后卡开机、卡 fastboot 的反馈基本都是这个组合。\n\n建议先换用官方 Magisk 或 KernelSU 再刷；一定要刷的话，请先备份数据，并确认会用救砖方法（开机看到厂商 logo 时一直按住「音量下」进管理器安全模式，再在管理器里删除 MicMask 模块）。"),
            fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
}


/**
 * 变声页 AI「高级 → 实验功能」末尾的「高频补全」（只在当前音色是 MeanVC2 时显示；2026-12-20 前在设置「高级」分组）：MeanVC2 高频补全（默认关）。
 * 开关和引擎变声中即时生效（经 TX_LIVE_TUNE 下发，下一块切换）；LavaSR 精度要换模型文件，下次开始变声生效。需要首次下载模型时（打开开关或换引擎 / 精度缺模型）弹窗写明要下载的大小（仓库清单实际值，取不到写估计值）与 Apache-2.0 署名。
 * 引擎：自动 / LavaSR / NovaSR；LavaSR 精度：自动（实时 int8、离线 fp16）/ fp16 / int8。
 */
@Composable
private fun BweSettings(vm: MainViewModel) {
    val gen = vm.bweGen.intValue
    val on = remember(gen) { vm.bweOn() }
    val eng = remember(gen) { vm.bweEngine() }
    val prec = remember(gen) { vm.bwePrec() }
    val stage by vm.bweStage.collectAsStateWithLifecycle()
    val ask by vm.bweAsk.collectAsStateWithLifecycle()
    val size = remember(gen, stage) { vm.bweModelBytes() }
    SwitchPreference(checked = on, onCheckedChange = { vm.setBweOn(it) }, title = tr("高频补全"),
        summary = tr("只对声纹音色（MeanVC2）生效：把 16 kHz 的输出补出 8 kHz 以上的高频，声音更亮更清楚。录播转换和提取音色后的试听整段处理；实时变声会多约 {0} ms 延迟、多占一些 CPU，手机跟不上时自动换成更轻的方式，不会影响变声。实验功能，默认关；变声中打开、关闭或换引擎即时生效",
            com.taocrypt.micmask.BweSr.rtDelayMs(com.taocrypt.micmask.BweSr.Engine.entries.getOrElse(eng) { com.taocrypt.micmask.BweSr.Engine.AUTO }, com.taocrypt.micmask.BweSr.Prec.entries.getOrElse(prec) { com.taocrypt.micmask.BweSr.Prec.AUTO })))
    if (on) {
        // 引擎 / 精度用与「高级」其它选项一致的按钮组（SchedChips），不用下拉菜单；文案不变
        Text(tr("引擎"), Modifier.padding(top = 10.dp), fontSize = 14.sp)
        SchedChips(listOf(0 to tr("自动"), 1 to "LavaSR", 2 to "NovaSR"), eng) { if (it != eng) vm.setBweEngine(it) }
        Text(when (eng) {
                1 -> tr("只用 LavaSR，手机跟不上时改为普通重采样")
                2 -> tr("只用 NovaSR：模型很小、更省电，高频效果弱一些")
                else -> tr("优先 LavaSR，手机跟不上时依次换成 NovaSR、普通重采样")
            }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
        if (eng != 2) {
            Text(tr("LavaSR 精度"), Modifier.padding(top = 10.dp), fontSize = 14.sp)
            SchedChips(listOf(0 to tr("自动"), 1 to "fp16", 2 to "int8"), prec) { if (it != prec) vm.setBwePrec(it) }
            Text(when (prec) {
                    1 -> tr("实时和整段处理都用 fp16：音质更好，实时更耗电")
                    2 -> tr("实时和整段处理都用 int8：最省电，高频细节差一些")
                    else -> tr("实时变声用 int8（省电），录播转换和试听用 fp16（音质更好）")
                }, fontSize = 12.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
            Text(tr("变声中修改精度，下次开始变声生效"), Modifier.padding(top = 2.dp, bottom = 6.dp), fontSize = 12.sp, color = Summary)
        }
    }
    stage?.let { st ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(st, Modifier.weight(1f), fontSize = 14.sp, color = Summary)
            Text(tr("取消"), Modifier.clip(RoundedCornerShape(6.dp)).clickable { vm.bweCancelDownload() }.padding(4.dp), fontSize = 14.sp,
                color = MiuixTheme.colorScheme.primary)
        }
    }
    if (size > 0 && stage == null) {
        var del by remember { mutableStateOf(false) }
        // 与「删除 FCPE 模型」同样式：一行主色小字链接；删除前仍弹确认框（删后要重新下载）
        Text(tr("删除高频补全模型"), Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).clickable { del = true }.padding(vertical = 4.dp),
            fontSize = 13.sp, color = MiuixTheme.colorScheme.primary)
        if (del) WindowDialog(show = true, title = tr("删除高频补全模型"), onDismissRequest = { del = false }) {
            Text(tr("删除已下载的 LavaSR / NovaSR 模型并关闭高频补全，之后再打开需要重新下载。确定删除？"), fontSize = 14.sp)
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(tr("取消"), onClick = { del = false }, modifier = Modifier.weight(1f))
                TextButton(tr("删除"), onClick = { del = false; vm.bweDelete() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    ask?.let { a ->
        WindowDialog(show = true, title = tr("高频补全"), onDismissRequest = { vm.bweAskDismiss() }) {
            val sizeText = when {
                a.sets.isEmpty() -> tr("所需模型已下载，不用再下载。")
                a.bytes == null -> tr("正在从模型仓库读取下载大小…")
                a.estimated -> tr("需要从模型仓库下载约 {0}（暂时读不到仓库清单，按估计值）。", com.taocrypt.micmask.SizeFmt.of(a.bytes ?: 0L))
                else -> tr("需要从模型仓库下载 {0}。", com.taocrypt.micmask.SizeFmt.of(a.bytes ?: 0L))
            }
            Text(sizeText, fontSize = 14.sp)
            if (a.sets.isNotEmpty()) Text(tr("包含：{0}", a.sets.joinToString("、") { s -> when (s) {
                com.taocrypt.micmask.BweSr.SET_FP16 -> tr("LavaSR fp16（整段处理）"); com.taocrypt.micmask.BweSr.SET_INT8 -> tr("LavaSR int8（实时）"); else -> "NovaSR" } }),
                fontSize = 14.sp, color = Summary, modifier = Modifier.padding(top = 6.dp))
            Text(tr("模型署名与许可：LavaSR 和 NovaSR 均由 Yatharth Sharma 开发，以 Apache License 2.0 发布；MicMask 使用的是转换为 ONNX 的版本（含 fp16 / int8 派生版本）。详见「关于 MicMask」里的第三方声明。"),
                fontSize = 14.sp, color = Summary, modifier = Modifier.padding(top = 8.dp))
            Text(tr("实时变声开着高频补全时，延迟多约 {0} ms，耗电和发热也会增加。", com.taocrypt.micmask.BweSr.RT_DELAY_MS), fontSize = 14.sp, color = Summary, modifier = Modifier.padding(top = 8.dp))
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(tr("取消"), onClick = { vm.bweAskDismiss() }, modifier = Modifier.weight(1f))
                TextButton(if (a.sets.isEmpty()) tr("打开") else tr("下载"), onClick = { vm.bweAskConfirm() }, enabled = a.sets.isEmpty() || a.bytes != null,
                    modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}
