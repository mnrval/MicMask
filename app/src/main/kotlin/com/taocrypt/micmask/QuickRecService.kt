package com.taocrypt.micmask

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.taocrypt.micmask.ui2.MicMaskTheme
import kotlinx.coroutines.flow.MutableStateFlow
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/**
 * 快捷录音（feat/meanvc2 P3）：可拖动的系统悬浮窗（开始 / 停止 / 计时 / 完成 / 关闭），录完把 WAV 交回调用方。
 * 可复用：提取音色、音效包「添加音效」、本地音频「导入」都用它，[QuickRec.target] 区分调用方，结果经 [QuickRec.result] 交给 MainViewModel。
 *
 * 录音源：
 *  - 麦克风：App 进程 AudioRecord（MIC），48 kHz 单声道 16 bit；
 *  - 其他 App 正在播放的声音（Android 10+）：MediaProjection + AudioPlaybackCaptureConfiguration（媒体 / 游戏 / 未知用途），
 *    需要用户同意「屏幕录制」授权（只取声音，不录画面）。对禁止捕获的 App（allowAudioPlaybackCapture=false / setAllowedCapturePolicy、
 *    通话等非 MEDIA/GAME/UNKNOWN 用途；实测抖音即如此）录到的是全 0，连续 3 秒静音悬浮窗用 error 色提示并给出「改用麦克风」按钮，
 *    录完全是静音时不交回（「完成」隐藏，只留「重录」与「改用麦克风」）。点「改用麦克风」[switchToMic]：丢弃本段、释放 MediaProjection、
 *    录音源切到麦克风、回到待录状态（不自动开始）。
 *    开始 / 停止时把正在播放的音频（usage / contentType / 捕获策略）写日志。按双声道录、混成单声道写盘。Android 9 及以下只有麦克风。
 * 前台服务类型：麦克风 = microphone，系统声音 = mediaProjection（Android 14 起拿 MediaProjection 前必须已是该类型的前台服务）。
 * 悬浮窗权限沿用 [FloatingPlayService.canDraw]（OverlayPerm 三路判断）。
 *
 * 界面：ComposeView + 与 App 相同的 Miuix 主题（[MicMaskTheme]：深浅色 / 动态取色 / 主色 / 纯黑跟随「外观」设置），
 * Miuix Card / Text / Button + Material Icons Outlined；Service 里没有 Activity，用 [OverlayOwner] 给 view tree 提供生命周期与状态保存。
 * 拖动由外层 [DragFrame] 处理：按下后移动超过 touch slop 才拦截成拖动，点按钮不会误拖。
 */
class QuickRecService : Service() {
    companion object {
        private const val EXTRA_SRC = "src"
        private const val EXTRA_TARGET = "target"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val ACTION_CLOSE = "com.taocrypt.micmask.action.QUICKREC_CLOSE"
        private const val CH_ID = "micmask_quickrec"
        private const val CH_NAME = "快捷录音"
        private const val NOTI_ID = 0xA772
        const val SR = 48000
        /** 最长 5 分钟 */
        const val MAX_MS = 5 * 60_000L
        /** 最短 1 秒才能完成 */
        const val MIN_MS = 1000L

        @Volatile var running = false; private set

        /** 启动悬浮窗。[src] 0 麦克风 / 1 其他 App 的声音（需 [code]/[data] = 屏幕录制授权结果） */
        fun start(ctx: Context, target: String, src: Int, code: Int = 0, data: Intent? = null) {
            val i = Intent(ctx, QuickRecService::class.java).putExtra(EXTRA_TARGET, target).putExtra(EXTRA_SRC, src)
            if (data != null) i.putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data)
            runCatching { ctx.startForegroundService(i) }.onFailure { L.w("快捷录音：启动失败 ${it.message}"); Toast.makeText(ctx, tr("快捷录音启动失败：{0}", it.message ?: ""), Toast.LENGTH_LONG).show() }
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var root: View? = null
    private var owner: OverlayOwner? = null

    // 悬浮窗界面状态（只在主线程改，Compose 自动重组）
    /** 0 未开始 / 1 录音中 / 2 已停止 */
    private var phase by mutableIntStateOf(0)
    private var timeText by mutableStateOf("00:00")
    private var hintText by mutableStateOf("")
    /** 提示行用警示色（静音 / 太短 / 启动失败） */
    private var hintWarn by mutableStateOf(false)
    private var doneOk by mutableStateOf(false)
    /** 录其他 App 录到静音（录音中连续 3 秒 / 停止后整段峰值 0）：显示「改用麦克风」按钮 */
    private var canSwitch by mutableStateOf(false)

    private var target = ""
    /** 0 麦克风 / 1 其他 App 的声音；Compose 状态（标题行跟着变），只在主线程改 */
    private var src by mutableIntStateOf(0)
    private var projection: MediaProjection? = null
    @Volatile private var recording = false
    @Volatile private var recMs = 0L
    @Volatile private var peak = 0
    @Volatile private var silentMs = 0L
    /** 本次录音的声道数（系统声音录双声道再混成单声道写盘；麦克风单声道） */
    private var recCh = 1
    /** 开始录音时正在播放的音频（usage / contentType / 捕获策略），停止时连同峰值写日志，定位「录到全零」 */
    private var playingAtStart = ""
    /** 连续静音提示已写过日志（每次录音只写一次） */
    private var silentLogged = false
    private var th: Thread? = null
    private var out: File? = null
    /** test15：本次悬浮窗录音混入伴奏（开关打开且注入进程在变声、伴奏来源可用时）；麦克风源此时改经注入进程取原始麦克风（App 的麦克风被注入占用） */
    private var mixAcc by mutableStateOf(false)
    /** 伴奏回传中断（变声停止 / 注入进程关闭了取点） */
    @Volatile private var mixLost = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); L.init(applicationContext); I18n.init(applicationContext); running = true }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE) { close(false); return START_NOT_STICKY }
        if (root != null) { Toast.makeText(this, tr("快捷录音悬浮窗已经开着"), Toast.LENGTH_SHORT).show(); return START_NOT_STICKY }
        target = intent?.getStringExtra(EXTRA_TARGET) ?: ""
        src = intent?.getIntExtra(EXTRA_SRC, 0) ?: 0
        if (src == 1 && Build.VERSION.SDK_INT < 29) src = 0
        mixAcc = QuickRec.mixPref(this) && QuickRec.mixBlock(src) == null
        try { startFg() } catch (t: Throwable) {
            L.e("快捷录音：前台服务启动失败", t); Toast.makeText(this, tr("快捷录音启动失败：{0}", t.message ?: ""), Toast.LENGTH_LONG).show(); stopSelf(); return START_NOT_STICKY
        }
        if (src == 1) {
            val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
            @Suppress("DEPRECATION") val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
            projection = runCatching {
                (getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code, data!!)
            }.onFailure { L.e("快捷录音：拿不到 MediaProjection", it) }.getOrNull()
            if (projection == null) { Toast.makeText(this, tr("没有拿到录制授权，无法录其他 App 的声音"), Toast.LENGTH_LONG).show(); close(false); return START_NOT_STICKY }
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { L.i("快捷录音：MediaProjection 已被系统停止"); h.post { if (recording) stopRec() } }
            }, h)
        }
        if (!FloatingPlayService.canDraw(this, "快捷录音")) {
            Toast.makeText(this, tr("请先授予「显示在其他应用上层」权限"), Toast.LENGTH_LONG).show(); close(false); return START_NOT_STICKY
        }
        addWindow()
        L.i("快捷录音：悬浮窗已显示（调用方 $target，录音源 ${if (src == 1) "其他 App 的声音" else "麦克风"}）")
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_ID, tr(CH_NAME), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val close = PendingIntent.getService(this, 2, Intent(this, QuickRecService::class.java).setAction(ACTION_CLOSE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH_ID).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(tr("快捷录音悬浮窗已开启"))
            .setContentText(if (src == 1) tr("录其他 App 正在播放的声音，录完点「完成」回到 MicMask") else tr("录麦克风，录完点「完成」回到 MicMask"))
            .addAction(Notification.Action.Builder(null, tr("关闭"), close).build())
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) {
            // 录系统声音也要 RECORD_AUDIO，一并声明 microphone
            val type = if (src == 1) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTI_ID, n, type)
        } else startForeground(NOTI_ID, n)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun addWindow() {
        val w = getSystemService(Context.WINDOW_SERVICE) as WindowManager; wm = w
        phase = 0; timeText = "00:00"; hintText = tr("点「开始」录音"); hintWarn = false; doneOk = false; canSwitch = false
        val p = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            val sp = Prefs.main(applicationContext); x = sp.getInt("qrec_x", dp(24)); y = sp.getInt("qrec_y", dp(200))
        }
        val o = OverlayOwner().also { it.create() }; owner = o
        val frame = DragFrame(this, w, p)
        frame.setViewTreeLifecycleOwner(o); frame.setViewTreeSavedStateRegistryOwner(o); frame.setViewTreeViewModelStoreOwner(o)
        frame.addView(ComposeView(this).apply { setContent { MicMaskTheme(this@QuickRecService) { Panel() } } },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        runCatching { w.addView(frame, p) }.onFailure {
            L.e("快捷录音：悬浮窗添加失败", it); Toast.makeText(this, tr("悬浮窗添加失败：{0}", it.message), Toast.LENGTH_LONG).show(); close(false); return
        }
        root = frame
    }

    /** 外层容器：移动超过 touch slop 才拦截为拖动（子按钮收到 CANCEL，不会误点），松手记住位置 */
    @SuppressLint("ViewConstructor")
    private inner class DragFrame(ctx: Context, val w: WindowManager, val p: WindowManager.LayoutParams) : FrameLayout(ctx) {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var dx = 0f; private var dy = 0f; private var sx = 0; private var sy = 0; private var dragging = false
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = p.x; sy = p.y; dragging = false }
                MotionEvent.ACTION_MOVE -> if (!dragging && (abs(e.rawX - dx) > slop || abs(e.rawY - dy) > slop)) dragging = true
            }
            return dragging
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = p.x; sy = p.y }
                MotionEvent.ACTION_MOVE -> { dragging = true; p.x = sx + (e.rawX - dx).toInt(); p.y = sy + (e.rawY - dy).toInt(); runCatching { w.updateViewLayout(this, p) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) Prefs.main(applicationContext).edit().putInt("qrec_x", p.x).putInt("qrec_y", p.y).apply()
                    dragging = false
                }
            }
            return true
        }
    }

    /** 悬浮窗内容：与 App 一致的 Miuix 卡片 */
    @Composable
    private fun Panel() {
        val cs = MiuixTheme.colorScheme
        val shape = RoundedCornerShape(16.dp)
        val summary = cs.onSurfaceVariantSummary
        val recRed = Color(0xFFE5484D)
        // 外留 8dp 给阴影
        Box(Modifier.padding(8.dp)) {
            Card(Modifier.width(232.dp).shadow(6.dp, shape).border(0.5.dp, cs.dividerLine, shape), cornerRadius = 16.dp,
                insideMargin = PaddingValues(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 12.dp)) {
                // 标题行：录音圆点 + 音源 + 关闭
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (phase == 1) {
                        val t = rememberInfiniteTransition(label = "dot")
                        val a by t.animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "dotA")
                        Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(recRed))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text((if (src == 1) tr("录其他 App 的声音") else tr("录麦克风")) + (if (mixAcc) " · " + tr("混入伴奏") else ""), Modifier.weight(1f), fontSize = 13.sp, color = summary, maxLines = 1)
                    IconButton(onClick = { close(false) }, minWidth = 36.dp, minHeight = 36.dp) {
                        Icon(Icons.Outlined.Close, tr("关闭"), Modifier.size(18.dp), tint = summary)
                    }
                }
                PanelBody {
                    Text(timeText, Modifier.fillMaxWidth(), fontSize = 30.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                        color = if (phase == 1) cs.primary else cs.onSurface,
                        style = MiuixTheme.textStyles.main.copy(fontFeatureSettings = "tnum"))
                    Text(hintText, Modifier.fillMaxWidth().padding(top = 2.dp), fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center,
                        color = if (hintWarn) cs.error else summary)
                    // 录其他 App 录到静音：提示行下方给次级按钮「改用麦克风」
                    if (canSwitch && src == 1) {
                        PanelBtn(Icons.Outlined.Mic, tr("改用麦克风"), false, true, Modifier.fillMaxWidth().padding(top = 8.dp)) { switchToMic() }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = if (canSwitch && src == 1) 8.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val recPrimary = phase != 2 || !doneOk
                        when (phase) {
                            1 -> PanelBtn(Icons.Outlined.Stop, tr("停止"), true, true, Modifier.weight(1f)) { stopRec() }
                            2 -> PanelBtn(Icons.Outlined.Refresh, tr("重录"), recPrimary, true, Modifier.weight(1f)) { startRec() }
                            else -> PanelBtn(Icons.Outlined.Mic, tr("开始"), true, true, Modifier.weight(1f)) { startRec() }
                        }
                        // 停止后录其他 App 全是静音：不给「完成」，只留「重录」和上面的「改用麦克风」
                        if (!(phase == 2 && canSwitch && src == 1))
                            PanelBtn(Icons.Outlined.Check, tr("完成"), phase == 2 && doneOk, doneOk && phase != 1, Modifier.weight(1f)) { finish() }
                    }
                }
            }
        }
    }

    /** 右侧留出与标题行关闭按钮对齐的边距（卡片 end 内边距只有 6dp，内容区补到 14dp） */
    @Composable
    private fun PanelBody(content: @Composable () -> Unit) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(end = 8.dp)) { content() }
    }

    @Composable
    private fun PanelBtn(icon: ImageVector, text: String, primary: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
        val colors = if (primary) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors()
        Button(onClick = onClick, modifier = modifier, enabled = enabled, colors = colors, minWidth = 0.dp, minHeight = 38.dp,
            insideMargin = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
            val fg = when {
                !enabled -> if (primary) MiuixTheme.colorScheme.disabledOnPrimaryButton else MiuixTheme.colorScheme.disabledOnSecondaryVariant
                primary -> MiuixTheme.colorScheme.onPrimary
                else -> MiuixTheme.colorScheme.onSecondaryVariant
            }
            Icon(icon, null, Modifier.size(18.dp), tint = fg)
            Spacer(Modifier.width(4.dp))
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
        }
    }

    /**
     * 录系统声音（MediaProjection）：只能匹配 USAGE_MEDIA / GAME / UNKNOWN —— 系统对 AudioPlaybackCapture 只放行这三种 usage，
     * 其他 usage（通话、闹钟、通知、导航、助手等）即使 addMatchingUsage 也不会被捕获（并且部分系统版本直接抛 IllegalArgumentException），所以不扩。
     * 声道：系统声音按双声道录（与 scrcpy 等主流实现一致，避免个别 ROM 的 submix 单声道兼容问题），读出后混成单声道写盘；失败再回退单声道。
     */
    @SuppressLint("MissingPermission")
    private fun buildRecord(ch: Int): AudioRecord {
        val mask = if (ch == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SR).setChannelMask(mask).build()
        val min = AudioRecord.getMinBufferSize(SR, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(SR / 5 * ch)
        val b = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(min * 2)
        val pj = projection
        if (src == 1 && pj != null && Build.VERSION.SDK_INT >= 29) {
            b.setAudioPlaybackCaptureConfig(AudioPlaybackCaptureConfiguration.Builder(pj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build())
        } else b.setAudioSource(MediaRecorder.AudioSource.MIC)
        return b.build()
    }

    /** 系统声音：先试双声道，建不出来 / 未初始化再退单声道；麦克风直接单声道 */
    private fun openRecord(): AudioRecord {
        if (src == 1) {
            val st = runCatching { buildRecord(2) }.onFailure { L.w("快捷录音：双声道 AudioRecord 创建失败（${it.message}），改单声道") }.getOrNull()
            if (st != null && st.state == AudioRecord.STATE_INITIALIZED) { recCh = 2; return st }
            st?.release()
        }
        recCh = 1
        return buildRecord(1)
    }

    /** 当前正在播放的音频：usage / contentType / 捕获策略（非系统 App 拿到的是匿名化副本，没有包名，但属性还在） */
    private fun playingDesc(): String = runCatching {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val l = am.activePlaybackConfigurations
        if (l.isEmpty()) "无" else l.joinToString("; ") { c ->
            val a = c.audioAttributes
            val cap = if (Build.VERSION.SDK_INT >= 29) when (a.allowedCapturePolicy) {
                AudioAttributes.ALLOW_CAPTURE_BY_ALL -> "允许捕获"
                AudioAttributes.ALLOW_CAPTURE_BY_SYSTEM -> "仅系统可捕获"
                AudioAttributes.ALLOW_CAPTURE_BY_NONE -> "禁止捕获"
                else -> "捕获策略${a.allowedCapturePolicy}"
            } else "-"
            "usage=${usageName(a.usage)} content=${a.contentType} $cap"
        }
    }.getOrElse { "读取失败：${it.message}" }

    private fun usageName(u: Int): String = when (u) {
        AudioAttributes.USAGE_UNKNOWN -> "UNKNOWN"; AudioAttributes.USAGE_MEDIA -> "MEDIA"; AudioAttributes.USAGE_GAME -> "GAME"
        AudioAttributes.USAGE_VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"; AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING -> "VOICE_COMM_SIGNALLING"
        AudioAttributes.USAGE_ALARM -> "ALARM"; AudioAttributes.USAGE_NOTIFICATION -> "NOTIFICATION"; AudioAttributes.USAGE_NOTIFICATION_RINGTONE -> "RINGTONE"
        AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY -> "ACCESSIBILITY"; AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE -> "NAVIGATION"
        AudioAttributes.USAGE_ASSISTANCE_SONIFICATION -> "SONIFICATION"; AudioAttributes.USAGE_ASSISTANT -> "ASSISTANT"
        else -> u.toString()
    }

    private fun startRec() {
        if (recording) return
        // test15：混入伴奏时再确认一次注入进程仍在变声、伴奏来源可用（开窗后可能已停）
        if (mixAcc && QuickRec.mixBlock(src) != null) {
            if (src == 0) { hintText = QuickRec.mixBlock(src) ?: ""; hintWarn = true; return }
            mixAcc = false
        }
        // 混入伴奏 + 麦克风：不开 App 的 AudioRecord，真麦与伴奏都从注入进程同一块取（天然对齐）
        val viaInj = mixAcc && src == 0
        val rec: AudioRecord? = if (viaInj) { recCh = 1; null } else {
            val r = runCatching { openRecord() }.getOrElse { L.e("快捷录音：AudioRecord 创建失败", it); hintText = tr("录音启动失败：{0}", it.message ?: ""); hintWarn = true; return }
            if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); hintText = tr("录音启动失败：麦克风可能被占用"); hintWarn = true; return }
            r
        }
        val mix = mixAcc
        mixLost = false
        val dir = File(cacheDir, "quickrec").apply { mkdirs(); listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000L) it.delete() } }
        val f = File(dir, tr("快捷录音") + " " + java.text.SimpleDateFormat("MMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date()) + ".wav")
        out = f; recMs = 0; peak = 0; silentMs = 0; silentLogged = false; recording = true
        val ch = recCh
        playingAtStart = if (src == 1) playingDesc() else ""
        phase = 1; doneOk = false; canSwitch = false; timeText = "00:00"; hintWarn = false
        hintText = if (src == 1) tr("正在录其他 App 的声音…") else tr("正在录麦克风…")
        th = Thread({
            var bytes = 0L
            val inj = com.taocrypt.micmask.inject.MicInjector
            try {
                if (mix) {
                    val r = inj.accRecStart(MAX_MS + 15_000L, viaInj)
                    if (r == null) { mixLost = true; L.w("快捷录音：注入进程不支持 / 拒绝回传伴奏（旧版本或已停止变声）") }
                    else L.i("快捷录音：混入伴奏已开（${if (viaInj) "真麦 + 伴奏经注入进程" else "伴奏经注入进程"}，伴奏来源 ${r.second}，延后估算 ${r.first}ms，inferred）")
                }
                if (mix && viaInj && mixLost) return@Thread
                RandomAccessFile(f, "rw").use { raf ->
                    raf.setLength(0); raf.write(ByteArray(44))
                    // 每次读 20 ms；双声道时 buf 按帧交错（L R L R…），写盘前混成单声道
                    val blk = if (viaInj) SR / 5 else SR / 50
                    val buf = ShortArray(SR / 50 * ch); val mono = ShortArray(blk); val bb = ByteArray(blk * 2)
                    // 录其他 App 的声音 + 伴奏：伴奏按自己的节拍到达，先进小 FIFO 再按本块样本数取
                    val fifo = if (mix && !viaInj) com.taocrypt.micmask.inject.ShortRing(SR) else null
                    val accB = ShortArray(SR / 50)
                    var idleMs = 0L
                    rec?.startRecording()
                    while (recording && recMs < MAX_MS) {
                        var n: Int
                        var pk: Int
                        if (viaInj) {
                            val c = inj.accRecPull(blk)
                            if (c == null || (!c.on && c.acc.isEmpty())) { mixLost = true; L.w("快捷录音：伴奏回传中断（${c?.stopReason ?: "binder"}）"); break }
                            n = c.acc.size
                            if (n == 0) { idleMs += 20; if (idleMs > 2000) { mixLost = true; L.w("快捷录音：2 s 没收到注入进程的声音，停止"); break }; Thread.sleep(20); continue }
                            idleMs = 0
                            pk = com.taocrypt.micmask.inject.AccRecMix.mix(c.mic ?: ShortArray(n), c.acc, n, mono, n)
                        } else {
                            val r = rec!!
                            val got = r.read(buf, 0, buf.size)
                            if (got <= 0) { if (got < 0) { L.w("快捷录音：read=$got"); break }; continue }
                            n = got / ch
                            if (n == 0) continue
                            for (i in 0 until n) mono[i] = if (ch == 2) ((buf[2 * i].toInt() + buf[2 * i + 1].toInt()) shr 1).toShort() else buf[i]
                            if (fifo != null && !mixLost) {
                                val c = inj.accRecPull(SR / 10)
                                if (c == null || !c.on) { mixLost = true; L.w("快捷录音：伴奏回传中断，之后只录原声") }
                                else if (c.acc.isNotEmpty()) fifo.write(c.acc, 0, c.acc.size)
                            }
                            val k = if (fifo != null) fifo.read(accB, 0, minOf(n, fifo.size())) else 0
                            pk = com.taocrypt.micmask.inject.AccRecMix.mix(mono, if (k > 0) accB else null, k, mono, n)
                            // 峰值 / 静音判断仍按录到的原声（伴奏不算「录到了声音」）
                            if (ch == 2) { pk = 0; for (i in 0 until n * 2) { val a = abs(buf[i].toInt()); if (a > pk) pk = a } }
                            else if (k > 0) { pk = 0; for (i in 0 until n) { val a = abs(buf[i].toInt()); if (a > pk) pk = a } }
                        }
                        for (i in 0 until n) { val v = mono[i].toInt(); bb[2 * i] = (v and 0xff).toByte(); bb[2 * i + 1] = ((v shr 8) and 0xff).toByte() }
                        raf.write(bb, 0, n * 2); bytes += n * 2
                        if (pk > peak) peak = pk
                        silentMs = if (pk < 4) silentMs + n * 1000L / SR else 0
                        recMs = bytes / 2 * 1000 / SR
                        if (viaInj) Thread.sleep(20)
                    }
                    wavHeader(raf, bytes)
                }
            } catch (t: Throwable) { L.e("快捷录音：录音线程异常", t) }
            finally {
                rec?.let { runCatching { it.stop() }; it.release() }
                if (mix) runCatching { inj.accRecStop() }
            }
            if (recMs >= MAX_MS) h.post { if (recording) stopRec() }
            else if (mix && viaInj && mixLost) h.post { if (recording) { stopRec(); hintText = tr("变声已停止，伴奏回传中断，录音已停止"); hintWarn = true } }
        }, "quickrec").apply { start() }
        tick()
        L.i("快捷录音：开始录音 → ${f.name}（${if (src == 1) "其他 App 的声音" else "麦克风"}，${SR / 1000}k ${if (ch == 2) "双声道→单声道" else "单声道"}${if (mix) "，混入伴奏" else ""}）")
        if (src == 1) L.i("快捷录音：开始时正在播放：$playingAtStart")
    }

    /** 回填 44 字节 WAV 头（PCM 16 bit 单声道 [SR]） */
    private fun wavHeader(raf: RandomAccessFile, pcm: Long) {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt((36 + pcm).toInt()); b.put("WAVEfmt ".toByteArray()); b.putInt(16)
        b.putShort(1); b.putShort(1); b.putInt(SR); b.putInt(SR * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(pcm.toInt())
        raf.seek(0); raf.write(b.array())
    }

    private fun tick() {
        if (!recording) return
        val s = recMs / 1000
        timeText = "%02d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
        // 连续 3 秒全是静音（每 20 ms 一块，峰值都 < 4）→ 提示行用 error 色
        if (src == 1 && silentMs >= 3000) {
            hintText = tr("没有录到声音：抖音等 App 禁止录制，可切换到麦克风录音"); hintWarn = true; canSwitch = true
            if (!silentLogged) { silentLogged = true; L.w("快捷录音：已连续 ${silentMs}ms 静音，此刻正在播放：${playingDesc()}") }
        }
        else if (src == 1) { hintText = tr("正在录其他 App 的声音…"); hintWarn = false; canSwitch = false }
        h.postDelayed({ tick() }, 200)
    }

    private fun stopRec() {
        if (!recording) return
        recording = false
        runCatching { th?.join(1500) }; th = null
        val ok = recMs >= MIN_MS
        // 录其他 App 整段静音（峰值 < 4，实测禁止捕获时是 0）：不能完成，给「改用麦克风」
        val silentAll = src == 1 && peak < 4
        phase = 2; doneOk = ok && !silentAll; canSwitch = silentAll
        val s = recMs / 1000
        timeText = "%02d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
        hintWarn = !ok || peak < 4
        hintText = when {
            !ok -> tr("太短了，至少录 1 秒")
            silentAll -> tr("没有录到声音：抖音等 App 禁止录制，可切换到麦克风录音")
            peak < 4 -> tr("录到的全是静音：正在播放的 App 可能禁止录制它的声音，重录或改用麦克风")
            else -> tr("已录 {0} 秒，点「完成」回到 MicMask", s)
        }
        if (src == 1) L.i("快捷录音：停止 ${recMs}ms 峰值 $peak（${recCh} 声道）；开始时正在播放：$playingAtStart；停止时正在播放：${playingDesc()}")
        else L.i("快捷录音：停止 ${recMs}ms 峰值 $peak")
    }

    /**
     * 「改用麦克风」：停止并丢弃当前这段（删临时 WAV，不交回）、释放 MediaProjection、录音源切到麦克风、前台服务类型改为只有 microphone，
     * 悬浮窗回到「开始」待录状态。不自动开始录音。（调用方没有「偏好录音源」pref，每次在选择框里选，这里只改本服务的录音源。）
     */
    private fun switchToMic() {
        if (src != 1) return
        val reasonMs = if (recording) silentMs else recMs
        if (recording) { recording = false; runCatching { th?.join(1500) }; th = null }
        out?.delete(); out = null
        L.i("快捷录音：用户切换到麦克风（原因 静音 ${reasonMs}ms）")
        // 先清掉 projection 再 stop：onStop 回调里 recording 已为 false，不会再走 stopRec
        val pj = projection; projection = null
        runCatching { pj?.stop() }.onFailure { L.w("快捷录音：释放 MediaProjection 失败 ${it.message}") }
        src = 0
        // 重新 startForeground：类型只留 microphone，通知文案换成麦克风
        runCatching { startFg() }.onFailure { L.w("快捷录音：切到麦克风后更新前台服务失败 ${it.message}") }
        recMs = 0; peak = 0; silentMs = 0; silentLogged = false; playingAtStart = ""
        phase = 0; timeText = "00:00"; doneOk = false; canSwitch = false
        hintText = tr("已切换到麦克风，点开始录音"); hintWarn = false
    }

    private fun finish() {
        if (recording) stopRec()
        val f = out
        if (f == null || !f.isFile || recMs < MIN_MS) return
        if (peak < 4) { Toast.makeText(this, tr("录到的全是静音，没有交回：正在播放的 App 可能禁止录制它的声音"), Toast.LENGTH_LONG).show(); return }
        QuickRec.result.value = QuickRec.Result(target, f, src, recMs)
        L.i("快捷录音：完成，交回 $target（${f.name} ${recMs}ms）")
        // 回到调用方：把 MicMask 拉回前台（有悬浮窗权限，后台启动 Activity 不受限）
        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
            .onFailure { L.w("快捷录音：回到 MicMask 失败 ${it.message}") }
        close(true)
    }

    private fun close(delivered: Boolean) {
        recording = false
        runCatching { th?.join(1500) }; th = null
        if (!delivered) out?.delete()
        root?.let { r -> runCatching { wm?.removeView(r) } }; root = null
        owner?.destroy(); owner = null
        runCatching { projection?.stop() }; projection = null
        h.removeCallbacksAndMessages(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { running = false; if (root != null) close(false); super.onDestroy() }
}

/** 快捷录音的调用方约定与结果（App 进程内单例） */
object QuickRec {
    const val TARGET_MV2 = "mv2"
    const val TARGET_SFX = "sfx"
    const val TARGET_LOCAL = "local"
    /** round5：文件变声页「悬浮窗录音」，录完作为待转换文件 */
    const val TARGET_FILE = "file"
    class Result(val target: String, val file: File, val src: Int, val ms: Long)
    val result = MutableStateFlow<Result?>(null)
    /** 录屏授权意图（只用于拿 MediaProjection 录声音） */
    fun captureIntent(ctx: Context): Intent = (ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent()
    val playbackSupported get() = Build.VERSION.SDK_INT >= 29

    /** test15：悬浮窗录音「混入伴奏」开关（默认关） */
    private const val PREF_MIX = "qrec_mix_acc"
    fun mixPref(ctx: Context): Boolean = Prefs.main(ctx).getBoolean(PREF_MIX, false)
    fun setMixPref(ctx: Context, on: Boolean) { Prefs.main(ctx).edit().putBoolean(PREF_MIX, on).apply() }
    /**
     * 混入伴奏现在能不能用：null = 能，否则原因（界面置灰时显示）。伴奏只在注入进程的实时变声里有：要在变声中、调音台伴奏来源为抓取或导入。
     * [src] = 1（录其他 App 的声音）且伴奏来源是抓取时，录到的本来就含这段播放，混进去会重复，不混。
     */
    fun mixBlock(src: Int = 0): String? {
        val st = MainViewModel.current?.state?.value
        return when {
            st == null || !st.liveOn || !com.taocrypt.micmask.inject.MicInjector.liveOn -> tr("需要先开始变声（伴奏在注入进程里）")
            st.accSrc == 0 -> tr("调音台伴奏来源为「关」：在声卡页调音台选抓取或导入")
            src == 1 && st.accSrc == 1 -> tr("伴奏来自抓取播放，录其他 App 的声音时已包含，不再混入")
            else -> null
        }
    }
}

/** Service 里给 ComposeView 用的生命周期 / 状态保存 / ViewModelStore 宿主：随悬浮窗创建与销毁驱动 */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val reg = LifecycleRegistry(this)
    private val ssc = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    override val lifecycle: Lifecycle get() = reg
    override val savedStateRegistry: SavedStateRegistry get() = ssc.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store
    fun create() {
        ssc.performAttach(); ssc.performRestore(null)
        reg.handleLifecycleEvent(Lifecycle.Event.ON_CREATE); reg.handleLifecycleEvent(Lifecycle.Event.ON_START); reg.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }
    fun destroy() {
        if (reg.currentState == Lifecycle.State.DESTROYED || reg.currentState == Lifecycle.State.INITIALIZED) return
        reg.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE); reg.handleLifecycleEvent(Lifecycle.Event.ON_STOP); reg.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}
