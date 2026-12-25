package com.taocrypt.micmask

import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.core.animation.doOnEnd
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

class MainActivity : ComponentActivity() {
    companion object {
        /** test19：调音台悬浮窗「音效」页空状态「去导入」→ 打开音效包页（音效包那一栏） */
        const val EXTRA_OPEN_SFX = "open_sfx"
    }

    private var vmRef: MainViewModel? = null
    /** uiround2：快捷设置磁贴请求开始变声（界面还没建好时先记下，ViewModel 就绪后执行） */
    private var tileToggle = false

    /** 首帧画完前一直保留启动页，避免露出空白窗口 */
    @Volatile private var firstFrame = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // 上次启动崩溃 → 先去 :crash 进程的提示页（导出日志 / 安全模式 / 忽略），这里什么都不初始化
        if (CrashGuard.onLaunch(applicationContext)) {
            super.onCreate(savedInstanceState)
            CrashActivity.open(this, "prompt")
            finish()
            return
        }
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val t0 = SystemClock.uptimeMillis()
        // Android 12+ 启动页播放图标绘制动画（splash_anim，约 1 s）：首帧就绪后至少留到 0.7 s（描线、填色已完成），最多 1.1 s；
        // 系统关闭了动画（开发者选项动画时长 0）时动画直接显示结束帧，不额外等待。Android 11 及以下为静态图标，仍是首帧或 0.8 s。
        val animIcon = android.os.Build.VERSION.SDK_INT >= 31 && android.animation.ValueAnimator.areAnimatorsEnabled()
        val minMs = if (animIcon) 700L else 0L
        val maxMs = if (animIcon) 1100L else 800L
        splash.setKeepOnScreenCondition {
            val el = SystemClock.uptimeMillis() - t0
            el < maxMs && (!firstFrame || el < minMs)
        }
        splash.setOnExitAnimationListener { p ->
            // 退场：背景和图标整体一起淡出（同 GitHub）；有动画时图标同时轻微放大，动画没播完也顺滑收尾
            if (animIcon) runCatching {
                p.iconView.animate().scaleX(1.06f).scaleY(1.06f).setDuration(220)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
            p.view.animate().alpha(0f).setDuration(if (animIcon) 220 else 180)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction { p.remove() }.start()
        }
        enableEdgeToEdge()
        L.init(applicationContext)
        I18n.init(applicationContext)
        if (savedInstanceState == null) handleIntent(intent)
        // 启动检查：开关关闭时也查，只为强制更新（Updater 内部只在强制时弹框）
        com.taocrypt.micmask.update.Updater.check(applicationContext, silent = true)
        setContent {
            val vm: MainViewModel = viewModel()
            vmRef = vm
            com.taocrypt.micmask.ui2.V2App(vm)
            LaunchedEffect(vm) { if (tileToggle) runTileToggle(vm) }
            LaunchedEffect(Unit) { withFrameNanos { }; firstFrame = true; CrashGuard.onFirstFrame(applicationContext) }
        }
        watchKeepScreen()
        if (CrashGuard.safeMode) android.widget.Toast.makeText(this,
            tr("安全模式：本次未加载插件与实验功能、未自动连接。下次正常打开即恢复。"), android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: android.content.Intent?) {
        if (i?.getBooleanExtra(LiveTileService.EXTRA_TOGGLE, false) == true) {
            i.removeExtra(LiveTileService.EXTRA_TOGGLE)
            tileToggle = true
            vmRef?.let { runTileToggle(it) }
        }
        if (i?.getBooleanExtra("open_update", false) == true) com.taocrypt.micmask.update.Updater.dialog.value = true
        if (i?.getBooleanExtra(EXTRA_OPEN_SFX, false) == true) {
            i.removeExtra(EXTRA_OPEN_SFX)
            vmRef?.setSfxTab(0) ?: Prefs.main(applicationContext).edit().putInt("sfx_tab", 0).apply()
            com.taocrypt.micmask.ui2.PageJump.go(2)
            L.i("调音台悬浮窗：去音效包页导入")
        }
        // 从 QQ/微信/文件管理器「分享」或「打开方式」进来（借鉴 mobile-rvc）：交给界面按扩展名分流
        val uris = when (i?.action) {
            android.content.Intent.ACTION_SEND -> listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java))
            android.content.Intent.ACTION_SEND_MULTIPLE -> androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java).orEmpty()
            android.content.Intent.ACTION_VIEW -> listOfNotNull(i.data)
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            // 第 6 轮：分享 / 打开方式选的是「导入到 MicMask 音效包」（activity-alias .SfxImport）→ 导入音效包。round10 已删除该别名（只剩「导入到 MicMask」），这里只为兼容旧快捷方式
            val toSfx = i?.component?.className?.endsWith(".SfxImport") == true
            L.i("收到分享/打开 ${uris.size} 个文件 type=${i?.type}${if (toSfx) "（导入音效包）" else ""}")
            SharedIn.toSfx = toSfx; SharedIn.uris.value = uris; i?.action = null
        }
    }

    /**
     * 磁贴「实时变声」开始：App 在前台，按「开始」按钮同样的 toggleLive() 启动（前台才能启动麦克风前台服务）。
     * 1.5 秒后若已在变声、且没有弹出缺模型 / 权限说明，就把 App 退到后台回到原来的应用；否则留在 App 里给用户看提示。
     */
    private fun runTileToggle(vm: MainViewModel) {
        if (!tileToggle) return
        tileToggle = false
        if (vm.state.value.liveOn || com.taocrypt.micmask.inject.MicInjector.liveOn) { LiveTileService.requestUpdate(this); return }
        vm.toggleLive()
        LiveTileService.requestUpdate(this)
        lifecycleScope.launch {
            kotlinx.coroutines.delay(1500)
            val st = vm.state.value
            val needUi = !st.liveOn || st.baseMissDialog || st.mv2MissDialog.isNotEmpty() || st.shellNoRouteAsk || st.shizukuCompatAsk
            L.i("快捷设置磁贴：开始变声 ${if (st.liveOn) "已启动" else "未启动"}${if (needUi) "，停留在 App 显示提示" else "，退回原来的应用"}")
            if (!needUi) moveTaskToBack(true)
        }
    }

    /**
     * 12-18：传音「高级 › 传音时不熄屏」。开关开着、且发送 / 接收 / 为对方变声任一进行中时，给本窗口加 FLAG_KEEP_SCREEN_ON；
     * 全部停止或关开关立即清掉。只在界面可见（STARTED）期间收集：退到后台 / 锁屏时清标志并记日志（系统本来也只对可见窗口保持常亮），
     * 回到前台再按当前状态加回。不用已弃用的 SCREEN_BRIGHT 唤醒锁。
     */
    private fun watchKeepScreen() {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                try {
                    com.taocrypt.micmask.link.LinkHub.state
                        .map { s -> com.taocrypt.micmask.link.LinkHub.keepScreenWanted(s) to s }
                        .distinctUntilChanged { a, b -> a.first == b.first }
                        .collect { (on, s) ->
                            setKeepScreen(on, when {
                                on -> listOfNotNull(if (s.txOn) "发送" else null, if (s.rxOn && s.rxWant) "接收" else null,
                                    if (s.vcServing.isNotEmpty()) "为对方变声" else null).joinToString(" / ") + "进行中，MicMask 界面在前台"
                                !s.keepScreen -> "开关已关"
                                else -> "传音已全部停止"
                            })
                        }
                } finally {
                    setKeepScreen(false, "MicMask 界面不在前台（切到其他应用 / 锁屏），按系统设置熄屏")
                }
            }
        }
    }

    private fun setKeepScreen(on: Boolean, why: String) {
        runCatching {
            if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }.onFailure { L.w("传音：不熄屏 设置窗口标志失败：${it.message}") }
        com.taocrypt.micmask.link.LinkHub.noteKeepScreen(on, why)
    }

    // 从系统授权页 / 无障碍设置返回时刷新状态
    override fun onResume() {
        super.onResume()
        vmRef?.refreshQqWatchState()
        vmRef?.refreshInjectState()
        vmRef?.refreshFloatingState()
        vmRef?.refreshLiveFloat()
        // 传音「自动连接」：回到前台时恢复接收 / 连上已配对的接收端（开关在传音页「高级」里，默认开）
        if (!CrashGuard.safeMode) com.taocrypt.micmask.link.LinkHub.onForeground()
    }
}

/** 外部分享/打开方式送进来的文件，界面取走后清空 */
object SharedIn {
    val uris = kotlinx.coroutines.flow.MutableStateFlow<List<android.net.Uri>>(emptyList())
    /** 这批文件是从「导入到 MicMask 音效包」分享 / 打开进来的 */
    @Volatile var toSfx = false
}
