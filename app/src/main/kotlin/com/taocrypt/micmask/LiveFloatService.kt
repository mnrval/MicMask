package com.taocrypt.micmask

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.ui2.cardPresets
import com.taocrypt.micmask.ui2.pitchPresets
import kotlin.math.abs

/**
 * 实时变声悬浮窗：收起是小球（颜色=运行状态，字=当前模式），展开是面板：
 * 性能（CPU/温度/内存/进程/断流）· 三模式切换 · 当前模式预设 · 启动/停止 · 耳返；单击悬浮球展开/收起，双击打开 App，长按关闭悬浮窗。
 * 操作经 MainViewModel.current（App 进程在就能用；Activity 被回收时提示打开 App）。
 */
class LiveFloatService : Service() {
    companion object {
        private const val CH = "micmask_live_float"; private const val NID = 0xA772
        @Volatile var running = false; private set
        fun toggle(ctx: Context, on: Boolean) {
            val i = Intent(ctx, LiveFloatService::class.java).setAction(if (on) "show" else "hide")
            runCatching { ctx.startService(i) }.onFailure { L.w("LiveFloatService：${it.message}") }
        }
        private val MODES get() = listOf("AI", tr("普通"), tr("声卡"))
        private const val ACCENT = 0xFF3482FF.toInt()
        private const val RING_OFF = 0x66FFFFFF
        val LOOK_KEYS = setOf("lf_ball_dp", "lf_ball_alpha", "lf_panel_scale", "lf_panel_alpha", "lf_autohide", "lf_panel_w", "lf_panel_h")
        private const val RING_BUSY = 0xFFFF9F0A.toInt()
        /** round5：麦克风临时静音中（色环 + 角标 + 按钮同色） */
        private const val MUTE_RED = 0xFFE5484D.toInt()
        // ---- Tactical Grid v2 design tokens（仅 v2 元素使用；模式/预设行沿用原 ACCENT 蓝，不改旧行为）----
        /** 面板底：#0E1116 @ ~0.94（实色半透明，不用 RenderEffect/blur，避免 GPU 负担加重断流） */
        private const val V2_BG = 0xF00E1116.toInt()
        /** pad 底：#181C23 */
        private const val V2_PAD = 0xFF181C23.toInt()
        /** pad 发丝描边：#272E3A 1dp */
        private const val V2_STROKE = 0xFF272E3A.toInt()
        /** 激活绿：#10B981（播放中 / 进度 / NR ON / 过滤 chip） */
        private const val V2_ACCENT = 0xFF10B981.toInt()
        /** 激活绿 14%  tint 填充 */
        private const val V2_ACCENT_FILL = 0x2410B981
        /** 本地音频琥珀：#F59E0B（左 stripe + LOCAL 角标） */
        private const val V2_LOCAL = 0xFFF59E0B.toInt()
        /** 停止/紧急：#EF4444（描边 + 高对比文字） */
        private const val V2_STOP = 0xFFEF4444.toInt()
        /** 主文字 #F3F4F6 / 次文字 #9CA3AF */
        private const val V2_TEXT = 0xFFF3F4F6.toInt()
        private const val V2_SUB = 0xFF9CA3AF.toInt()
    }

    private val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private lateinit var lp: WindowManager.LayoutParams
    private var expanded = false
    private lateinit var ball: android.widget.FrameLayout
    private lateinit var ring: GradientDrawable
    private var muteBadge: TextView? = null
    /** v2.1：dock 三态 0=左贴边 1=右贴边 2=free（松手中区Stay，含正中）；旧 lf_right 布尔迁移到前两态 */
    private var dock = 0
    /** v2.1：ball 规范位置（左上角，屏幕 px）——drag/snap/persist/panel 定位全围绕它；place() 由此派生窗口 lp.x/lp.y */
    private var ballX = 0
    private var ballY = 0
    /** v2.1：展开方向——true=panel 在 ball 上方（下方空间不够时）；由 fitPanelHeight() 计算 */
    private var expandAbove = false
    /** 外观（设置页可调）：悬浮球直径 dp、悬浮球透明度、控制窗缩放、控制窗透明度 */
    private var ballDp = 45; private var ballAlpha = 0.9f; private var ps = 0.85f; private var panelAlpha = 1f
    private fun sdp(v: Int) = (v * ps * resources.displayMetrics.density).toInt()
    private val prefL = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k != null && k in LOOK_KEYS) h.post { if (root != null) { val ex = expanded; remove(); add(); running = true; if (ex) setExpanded(true) } }
    }
    private lateinit var panel: LinearLayout
    private lateinit var stat: TextView
    private lateinit var modeRow: LinearLayout
    private lateinit var presetRow: LinearLayout
    /** after-211：AI 模式开了「后期」时，在音色下面列出对应普通变声 / 声卡的预设 */
    private lateinit var postRow: LinearLayout
    private lateinit var postWrap: LinearLayout
    private var lastPostKey = ""
    /** 普通模式（无 Shizuku）录播按钮：按住录音，松手转换并外放，上滑取消 */
    private lateinit var recBtn: TextView
    private lateinit var playBtn: TextView
    private lateinit var recRow: LinearLayout
    private lateinit var sfxRow: LinearLayout
    /** 「音效包」小标题和上下间隔：音效包全部关闭（且没在放音效）时连同 sfxRow 一起隐藏，不留空白（2.1.1-alpha.27） */
    private val sfxHead = ArrayList<View>()
    private var lastSfxKey = ""
    private var lastPresetKey = ""
    /** v2：模式行也按 key 差量重建（不再每秒 removeAllViews，遥测 tick 不扰动网格） */
    private var lastModeKey = ""
    /** v2 3B：过滤（0=全部 1=置顶 2=本地音频 3=我的音效）/ 网格列数 / 窗口钉住（lf_pin 不在 LOOK_KEYS，切换不重建窗口、滚动状态不丢） */
    private var lfFilter = 0
    private var lfCols = 3
    private var pinOn = false
    private lateinit var sfxToolbar: LinearLayout
    private var lastStatT = 0L
    /** v2 3C：搜索词（内存过滤，不持久化——新窗口会话从空开始）+ 搜索框焦点态 */
    private var lfQuery = ""
    private var searchEdit: EditText? = null
    private var searchClear: TextView? = null
    private var searchFocused = false
    /** v2 3C deck：进度（wall-clock 估算——引擎无 progress 回调）+ 全局音量 + LOOP */
    private lateinit var deckPct: TextView
    private lateinit var deckLoop: TextView
    private lateinit var deckProgress: ProgressBar
    private lateinit var deckVol: SeekBar
    private lateinit var deckVolPct: TextView
    private var volDragging = false
    private var sfxStartMs = 0L
    private var lastDeckId = ""

    /** v2 3C：搜索 debounce ~150ms（纯内存 contains，无 IO；重建只动网格与 chip，搜索框本体不重建 → 焦点/IME 不断） */
    private val queryRun = Runnable {
        val q = searchEdit?.text?.toString()?.trim().orEmpty()
        if (q != lfQuery) { lfQuery = q; refresh(true) }
        searchClear?.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
    }

    /** v2 3C：deck 进度节流 250ms——仅 sfxPlaying && expanded 时走表；LOOP 时取模回绕 */
    private val deckTick = object : Runnable {
        override fun run() {
            val st = vm()?.state?.value
            val playing = st?.sfxPlaying
            if (playing == null || !expanded) { stopDeckTick(); return }
            val s = st.sounds.firstOrNull { it.id == playing }
            if (s != null && s.durMs > 0) {
                val el = SystemClock.uptimeMillis() - sfxStartMs
                val frac = if (st.sfxLoop) (el % s.durMs).toDouble() / s.durMs else (el.toDouble() / s.durMs).coerceAtMost(1.0)
                if (::deckProgress.isInitialized) deckProgress.progress = (frac * 1000).toInt().coerceIn(0, 1000)
                if (::deckPct.isInitialized) deckPct.text = "${(frac * 100).toInt()}%"
            }
            h.postDelayed(this, 250)
        }
    }
    private fun startDeckTick() { if (!h.hasCallbacks(deckTick)) h.postDelayed(deckTick, 250) }
    private fun stopDeckTick() {
        h.removeCallbacks(deckTick)
        if (::deckProgress.isInitialized) deckProgress.progress = 0
        if (::deckPct.isInitialized) deckPct.text = "—"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // round5：intent == null = 进程被杀后系统按 sticky 重建服务。用户没打开 App，不自己弹悬浮球；lf_on 不动，打开 App 时 restoreLiveFloat 照常恢复
        if (intent == null) {
            L.note(applicationContext, "悬浮窗服务被系统重建，已忽略（flags=$flags startId=$startId）")
            stopSelf(); return START_NOT_STICKY
        }
        I18n.init(applicationContext)
        if (intent.action == "hide") { Prefs.main(applicationContext).edit().putBoolean("lf_on", false).apply(); remove(); stopSelf(); return START_NOT_STICKY }
        // 不单独发通知：悬浮窗可见时进程本身算前台可感知；变声时由 LiveService 的常驻通知提供「开启悬浮窗」
        runCatching { getSystemService(NotificationManager::class.java).deleteNotificationChannel(CH) }
        if (root == null) {
            if (!FloatingPlayService.canDraw(this)) { stopSelf(); return START_NOT_STICKY }
            add()
        }
        running = true
        LiveService.refresh(applicationContext)
        return START_NOT_STICKY
    }

    override fun onDestroy() { Prefs.main(applicationContext).unregisterOnSharedPreferenceChangeListener(prefL); remove(); running = false; super.onDestroy() }

    private fun foreground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, tr("变声悬浮窗"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val hide = PendingIntent.getService(this, 2, Intent(this, LiveFloatService::class.java).setAction("hide"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(tr("变声悬浮窗")).setContentText(tr("点小球展开：切换模式、预设、看性能"))
            .addAction(Notification.Action.Builder(null, tr("关闭悬浮窗"), hide).build()).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(NID, n)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val R1 = 6
    private val R2 = 16
    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun add() {
        wm = getSystemService(WindowManager::class.java)
        val p = Prefs.main(applicationContext)
        lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // SPLIT_TOUCH：别的 App 里正按住按钮（如长按微信录音）时，第二根手指也能点到悬浮窗
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SPLIT_TOUCH,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = p.getInt("lf_x", dp(8)); y = p.getInt("lf_y", dp(200)) }

        // v2.1：dock 三态（lf_dock 优先；旧安装迁移 lf_right）；ball 位置沿用 lf_x/lf_y（语义现为 ball 规范位置）
        dock = p.getInt("lf_dock", if (p.getBoolean("lf_right", false)) 1 else 0)
        ballX = p.getInt("lf_x", dp(8)); ballY = p.getInt("lf_y", dp(200))
        ballDp = p.getInt("lf_ball_dp", 45).coerceIn(32, 80); ballAlpha = p.getFloat("lf_ball_alpha", 0.9f).coerceIn(0.2f, 1f)
        ps = p.getFloat("lf_panel_scale", 0.85f).coerceIn(0.7f, 1.5f); panelAlpha = p.getFloat("lf_panel_alpha", 1f).coerceIn(0.3f, 1f)
        lfFilter = p.getInt("lf_filter", 0).coerceIn(0, 3)
        lfCols = if (p.getInt("lf_grid_cols", 3) == 4) 4 else 3
        pinOn = p.getBoolean("lf_pin", false)
        lastSfxKey = ""; lastPresetKey = ""; lastModeKey = ""; sfxChips.clear()
        lfQuery = ""; searchFocused = false; sfxStartMs = 0L; lastDeckId = ""
        p.unregisterOnSharedPreferenceChangeListener(prefL); p.registerOnSharedPreferenceChangeListener(prefL)
        // 悬浮球 = App 图标 + 状态色环（灰=未开启，蓝=变声中，橙=AI 还在输出）
        ring = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x00000000); setStroke(dp(3), RING_OFF) }
        ball = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ballDp), dp(ballDp)); alpha = ballAlpha
            background = ring; setPadding(dp(3), dp(3), dp(3), dp(3)); elevation = dp(6).toFloat()
            addView(android.widget.ImageView(this@LiveFloatService).apply {
                setImageResource(R.drawable.float_logo); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // round5：麦克风临时静音角标（收起成小球时也看得出在静音）
            val badge = TextView(this@LiveFloatService).apply {
                text = tr("静音"); setTextColor(Color.WHITE); textSize = 8f; typeface = Typeface.DEFAULT_BOLD; includeFontPadding = false
                gravity = Gravity.CENTER; background = round(MUTE_RED, 6); setPadding(dp(3), dp(1), dp(3), dp(1)); visibility = View.GONE
            }
            muteBadge = badge
            addView(badge, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
        stat = TextView(this).apply { setTextColor(0xFFAAAAAA.toInt()); textSize = 10f * ps; typeface = Typeface.MONOSPACE; text = tr("读取中…") }
        modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        postRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lastPostKey = ""
        postWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(space(6))
            addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(postRow) })
        }
        recBtn = recButton()
        playBtn = playButton()
        recRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; visibility = View.GONE
            addView(recBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = sdp(8) })
            addView(playBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = sdp(8); marginStart = sdp(6) })
        }
        sfxRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // 底栏：左下性能信息（可换行，占满剩余宽度），右下缩放工具 A− / A+ / ⤡
        // 启动/停止按钮已去掉：点正在运行的模式按钮即停止；「打开 App」「关闭」改为双击 / 长按悬浮球
        val tools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.END or Gravity.BOTTOM
            addView(scaleBtn("A−", -0.05f)); addView(scaleBtn("A+", 0.05f)); addView(resizeHandle())
        }
        val bottomWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; gravity = Gravity.CENTER_VERTICAL
            addView(stat, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        relayBottom = null
        val pw = panelW(); val ph = panelH()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // after-211：模式行可横向滑动（窗口被拖窄时不再挤扁按钮）；默认宽 / 双击恢复仍按整行按钮宽度（fitDefaultWidth）
            // v2 3B Row 1：右侧加 Pin（钉住当前位置，不再自动半藏屏边）与 Collapse（收起成 mini-dock；仅 GONE 面板，不重建 → 滚动状态不丢）
            val pinBtn = TextView(this@LiveFloatService).apply {
                text = "📌"; textSize = 12f * ps; gravity = Gravity.CENTER; includeFontPadding = false
                setPadding(sdp(4), sdp(4), sdp(4), sdp(4)); alpha = if (pinOn) 1f else 0.4f
                contentDescription = tr("置顶")
                setOnClickListener {
                    cancelHide()
                    pinOn = !pinOn
                    Prefs.main(applicationContext).edit().putBoolean("lf_pin", pinOn).apply()
                    alpha = if (pinOn) 1f else 0.4f
                    if (pinOn) cancelHide() else scheduleHide()
                }
            }
            val collapseBtn = TextView(this@LiveFloatService).apply {
                text = "▾"; textSize = 13f * ps; setTextColor(V2_SUB); gravity = Gravity.CENTER; includeFontPadding = false
                setPadding(sdp(6), sdp(4), sdp(6), sdp(4)); contentDescription = tr("收起")
                setOnClickListener { setExpanded(false) }
            }
            addView(LinearLayout(this@LiveFloatService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false
                addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true
                    (modeRow.parent as? ViewGroup)?.removeView(modeRow); addView(modeRow) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(pinBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = sdp(2) })
                addView(collapseBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            })
            addView(recRow)
            addView(space(8)); addView(HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(presetRow) })
            addView(postWrap)
            sfxHead.clear()
            // v2 3B Row 3：utility toolbar（过滤 全部/置顶/本地/我的音效 + 密度 3x/4x + 🔒 LOCK 徽标）——随音效包 section 一起显隐
            sfxToolbar = LinearLayout(this@LiveFloatService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false
            }
            val toolbarScroll = HorizontalScrollView(this@LiveFloatService).apply { isHorizontalScrollBarEnabled = false; addView(sfxToolbar) }
            // v2 3C Row 3a：搜索框——debounce 150ms 内存过滤；获焦才临时去 FLAG_NOT_FOCUSABLE，失焦/Done/Back/收起必恢复
            searchEdit = EditText(this@LiveFloatService).apply {
                hint = tr("搜索音效"); setHintTextColor(V2_SUB)
                setTextColor(V2_TEXT); setHighlightColor(V2_ACCENT_FILL); textSize = 11.5f * ps
                setSingleLine(true); includeFontPadding = false; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                setPadding(sdp(8), sdp(6), sdp(8), sdp(6))
                background = GradientDrawable().apply { setColor(V2_PAD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), V2_STROKE) }
                setOnFocusChangeListener { _, has ->
                    searchFocused = has
                    setWindowFocusable(has)
                    if (!has) hideIme()
                }
                setOnEditorActionListener { _, _, _ -> searchEdit?.clearFocus(); true }
                setOnKeyListener { v, keyCode, event ->
                    if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                        v.clearFocus(); hideIme(); true
                    } else false
                }
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun afterTextChanged(s: android.text.Editable?) { h.removeCallbacks(queryRun); h.postDelayed(queryRun, 150) }
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                })
            }
            searchClear = TextView(this@LiveFloatService).apply {
                text = "✕"; setTextColor(V2_SUB); textSize = 13f * ps; gravity = Gravity.CENTER; includeFontPadding = false
                // v2.1：≥38dp 命中区
                setPadding(sdp(10), sdp(8), sdp(10), sdp(8)); minHeight = dp(38); visibility = View.GONE
                setOnClickListener { searchEdit?.setText(""); searchEdit?.clearFocus(); hideIme() }
            }
            val searchRow = LinearLayout(this@LiveFloatService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false
                addView(searchEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(searchClear, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = sdp(2) })
            }
            listOf(space(8), TextView(this@LiveFloatService).apply { text = tr("音效包"); setTextColor(V2_SUB); textSize = 11f * ps }, space(2),
                searchRow, space(3), toolbarScroll, space(4))
                .forEach { v -> sfxHead += v; addView(v) }
            addView(sfxRow)
        }
        bodyScroll = android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = false; addView(body) }
        // v2 Row 5：thumb-zone deck（固定行，不随网格滚动）——3C 完整：全名+LOOP+STOP ／ 进度条（估算）+百分比 ／ 全局音量
        deckName = TextView(this).apply {
            setTextColor(V2_SUB); textSize = 12f * ps; gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END; includeFontPadding = false; text = "—"
        }
        deckStop = TextView(this).apply {
            text = tr("停止"); setTextColor(V2_STOP); textSize = 13f * ps; setTypeface(Typeface.DEFAULT_BOLD)
            background = GradientDrawable().apply { setColor(0x00000000); setStroke(dp(1), V2_STOP); cornerRadius = dp(R2).toFloat() }
            // v2.1：≥40dp 高 + ≥60dp 宽命中区（旧 ~26dp 游戏握持时指尖难中）；字居中
            gravity = Gravity.CENTER; minHeight = dp(40); minWidth = dp(60); includeFontPadding = false
            setPadding(sdp(12), sdp(8), sdp(12), sdp(8)); alpha = 0.35f
            setOnClickListener {
                cancelHide()
                vm()?.stopSound()
                val cur = vm()?.state?.value
                paintSfx(cur); updateDeck(cur)
            }
        }
        // v2 3C：进度百分比（monospace，数字宽度恒定不抖）
        deckPct = TextView(this).apply {
            setTextColor(V2_SUB); textSize = 10f * ps; typeface = Typeface.MONOSPACE; includeFontPadding = false
            gravity = Gravity.END; text = "—"; setPadding(sdp(4), 0, sdp(2), 0)
        }
        // v2 3C：LOOP chip——真实 setSfxLoop API（绿描边+tint=开）；点击 toggleLoop()
        deckLoop = TextView(this).apply {
            text = "LOOP"; setTextColor(V2_SUB); textSize = 12f * ps; setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER; includeFontPadding = false
            background = GradientDrawable().apply { setColor(0x00000000); cornerRadius = dp(R2).toFloat(); setStroke(dp(1), V2_STROKE) }
            // v2.1：≥40dp 高 + ≥58dp 宽命中区（与 STOP 同排同高，单手盲触不跑偏）
            minHeight = dp(40); minWidth = dp(58)
            setPadding(sdp(10), sdp(8), sdp(10), sdp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = sdp(6) }
            setOnClickListener { cancelHide(); toggleLoop() }
        }
        // v2 3C：进度条（thin，绿色 progress tint；数值由 deckTick 250ms 节流写入）
        deckProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progress = 0
            setProgressTintList(android.content.res.ColorStateList.valueOf(V2_ACCENT))
            layoutParams = LinearLayout.LayoutParams(0, sdp(5), 1f).apply { marginEnd = sdp(2) }
        }
        // v2 3C：全局音量 SeekBar（0–150% ↔ setSfxGain 真实 API；拖动中不写 state，松手才提交，避免每像素 flood prefs）
        deckVol = SeekBar(this).apply {
            max = 150; progress = Math.round((vm()?.state?.value?.sfxGain ?: 0.8f) * 100)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, fromUser: Boolean) {
                    if (::deckVolPct.isInitialized) deckVolPct.text = "$v%"
                }
                override fun onStartTrackingTouch(sb: SeekBar) { volDragging = true }
                override fun onStopTrackingTouch(sb: SeekBar) {
                    volDragging = false
                    vm()?.setSfxGain(sb.progress / 100f)
                }
            })
        }
        deckVolPct = TextView(this).apply {
            setTextColor(V2_SUB); textSize = 10f * ps; typeface = Typeface.MONOSPACE; includeFontPadding = false
            gravity = Gravity.END; text = "80%"; setPadding(sdp(2), 0, 0, 0)
        }
        val deckRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, sdp(6), 0, 0)
            addView(LinearLayout(this@LiveFloatService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false
                addView(deckName, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(deckLoop)
                addView(deckStop, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = sdp(6) })
            })
            addView(LinearLayout(this@LiveFloatService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false
                setPadding(0, sdp(4), 0, 0)
                addView(deckProgress)
                addView(deckPct)
            })
            addView(LinearLayout(this@LiveFloatService).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false
                setPadding(0, sdp(2), 0, 0)
                addView(TextView(this@LiveFloatService).apply {
                    text = "🔊"; textSize = 10f * ps; includeFontPadding = false
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = sdp(4) }
                })
                addView(deckVol)
                addView(deckVolPct)
            })
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = round(V2_BG, 10); setPadding(sdp(12), sdp(10), sdp(12), sdp(10)); alpha = panelAlpha
            layoutParams = LinearLayout.LayoutParams(pw, ph).apply { topMargin = dp(6) }
            addView(bodyScroll, scrollLp(ph))
            addView(deckRow); addView(space(8)); addView(bottomWrap)
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // v2.1：水平对齐随 dock——右=贴安全区右缘；free=ball 居中于 panel（ball 中心=panel 中心）；左=贴左缘
            gravity = when (dock) { 1 -> Gravity.END; 2 -> Gravity.CENTER_HORIZONTAL; else -> Gravity.START }
            addView(ball); addView(panel)
        }
        attachDrag(ball)
        wm.addView(root, lp)
        // v2.1b：rekam inset real-time window ini → ball langsung di-re-clamp + re-place saat bar muncul/sembunyi（anti「tembus navigation」）
        root?.setOnApplyWindowInsetsListener { _, insets ->
            // v2.1b：getInsets() mengembalikan android.graphics.Insets——konversi ke Rect（equals berbasis nilai → guard anti-loop andal）
            val r = runCatching { insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()) }
                .getOrNull()?.let { android.graphics.Rect(it.left, it.top, it.right, it.bottom) }
            if (r != null && liveInsetRect != r) {
                liveInsetRect = r
                val sa = safeArea()
                val bw = ball.width.takeIf { it > 0 } ?: dp(ballDp)
                val bh = ball.height.takeIf { it > 0 } ?: bw
                val nx = ballX.coerceIn(sa.l, maxOf(sa.l, sa.r - bw))
                val ny = ballY.coerceIn(sa.t, maxOf(sa.t, sa.b - bh))
                if (nx != ballX || ny != ballY) { ballX = nx; ballY = ny }
                fitPanelHeight(); applyExpandOrder(); place(false)
            }
            insets
        }
        peeked = false
        root?.post {
            // v2.1：panel 高度按安全区可用空间封顶（替代旧「屏幕 78%」规则）+ 展开方向 + 定位
            fitPanelHeight(); applyExpandOrder(); place(false)
        }
        tick(); scheduleHide()
    }

    /** after-211：默认宽度（没手动拖过 / 双击恢复默认后）至少放得下整行模式按钮（加了「后期」后 268dp 放不下，最后一个被挤扁） */
    private fun fitDefaultWidth() {
        if (resizing || Prefs.main(applicationContext).getInt("lf_panel_w", 0) > 0) return
        val p = panel.layoutParams as? LinearLayout.LayoutParams ?: return
        modeRow.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val sa = safeArea()
        val want = minOf(maxOf(dp(268), modeRow.measuredWidth + panel.paddingLeft + panel.paddingRight), sa.w - dp(8))
        val base = minOf(dp(268), sa.w - dp(8))
        val target = maxOf(base, want)
        if (p.width != target) { p.width = target; panel.layoutParams = p; root?.post { place(true) } }
    }

    private fun space(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, sdp(h)) }

    /** 正在拖「⤡」缩放：期间不重排底栏；松手后 relayBottom 重排一次 */
    private var resizing = false
    private var relayBottom: (() -> Unit)? = null
    /** 右下角缩放柄：长按后拖动缩放控制窗，松手保存 */
    private var bodyScroll: android.widget.ScrollView? = null
    /** 控制窗宽高（px）：宽默认 268dp，高 0 = 随内容 */
    private fun panelW() = Prefs.main(applicationContext).getInt("lf_panel_w", 268).let { minOf(dp(it), safeArea().w - dp(8)).coerceAtLeast(dp(160)) }
    private fun panelH() = Prefs.main(applicationContext).getInt("lf_panel_h", 0).let { if (it <= 0) ViewGroup.LayoutParams.WRAP_CONTENT else minOf(dp(it), safeArea().h - dp(80)) }
    private fun scrollLp(ph: Int) = if (ph == ViewGroup.LayoutParams.WRAP_CONTENT) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(-1, 0, 1f)

    private var scaleToast: android.widget.Toast? = null
    /** 内容缩放：文字/按钮整体变大变小（0.7–1.5），写配置后自动重建并保持展开 */
    private fun scaleBtn(t: String, step: Float) = TextView(this).apply {
        // 纯文字图标，无按钮底：省位置，和底栏「启动/停止」同一行贴右下角
        text = t; setTextColor(0xCCFFFFFF.toInt()); textSize = 13f * ps; gravity = Gravity.CENTER; includeFontPadding = false
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(sdp(5), sdp(6), sdp(5), sdp(6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnClickListener {
            // 每次 5%，点击时短暂提示当前比例
            val n = (Math.round((ps + step) * 20) / 20f).coerceIn(0.7f, 1.5f)
            if (n != ps) Prefs.main(applicationContext).edit().putFloat("lf_panel_scale", n).apply()
            scaleToast?.cancel()
            scaleToast = android.widget.Toast.makeText(applicationContext,
                tr("内容缩放 {0}%", Math.round(n * 100)) + (if (n == ps) (if (step > 0) tr("（已最大）") else tr("（已最小）")) else ""), android.widget.Toast.LENGTH_SHORT).also { it.show() }
        }
    }

    /** 「⤡」长按后拖动：横向改宽、纵向改高，宽高比例自由；双击恢复默认 */
    private fun resizeHandle() = object : View(this) {
        // 自绘双向斜箭头：字体里的「⤡」基线/大小和 A−/A+ 不一致，永远对不齐；这里按 A 的字高居中画
        val tp = android.graphics.Paint().apply { textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 13f * ps, resources.displayMetrics) }
        val fm = tp.fontMetrics
        val capH = android.graphics.Rect().also { tp.getTextBounds("A", 0, 1, it) }.height().toFloat()
        val padV = sdp(6); val padH = sdp(5)
        val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt(); style = android.graphics.Paint.Style.STROKE
            strokeWidth = capH * 0.13f; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        }
        override fun onMeasure(wms: Int, hms: Int) {
            setMeasuredDimension((capH + padH * 2).toInt(), (fm.descent - fm.ascent + padV * 2).toInt())
        }
        override fun onDraw(c: android.graphics.Canvas) {
            val cy = padV - fm.ascent - capH / 2; val cx = width / 2f; val r = capH / 2
            val a = r * 0.55f
            c.drawLine(cx - r, cy - r, cx + r, cy + r, pen)
            c.drawLine(cx - r, cy - r, cx - r + a, cy - r, pen); c.drawLine(cx - r, cy - r, cx - r, cy - r + a, pen)
            c.drawLine(cx + r, cy + r, cx + r - a, cy + r, pen); c.drawLine(cx + r, cy + r, cx + r, cy + r - a, pen)
        }
    }.apply {
        contentDescription = tr("调整窗口大小")
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = sdp(2) }
        var armed = false; var sx = 0f; var sy = 0f; var w0 = 0; var h0 = 0; var lastTap = 0L
        setOnClickListener {
            val now = SystemClock.uptimeMillis()
            if (now - lastTap < 350) {
                Prefs.main(applicationContext).edit().remove("lf_panel_w").remove("lf_panel_h").apply()
                // after-211：恢复默认时宽度按整行模式按钮重算（含「后期」）
                h.post { fitDefaultWidth() }
            }
            lastTap = now
        }
        setOnLongClickListener { armed = true; resizing = true; w0 = panel.width; h0 = panel.height
            parent?.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); true }
        setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; false }
                MotionEvent.ACTION_MOVE -> if (armed) {
                    // v2.1：resize 上限随安全区，且为 ball+间隙预留空间——panel+ball 永远完整在屏内（修「拉宽拉高后 layout 沉底」）
                    val sa = safeArea()
                    val bh = ball.height.takeIf { it > 0 } ?: dp(ballDp)
                    val dx = (e.rawX - sx).toInt() * (if (dock == 1) -1 else 1)
                    val nw = (w0 + dx).coerceIn(dp(180), maxOf(dp(180), sa.w - dp(8)))
                    val nh = (h0 + (e.rawY - sy).toInt()).coerceIn(dp(120), maxOf(dp(120), sa.h - bh - dp(24)))
                    val l = panel.layoutParams as LinearLayout.LayoutParams
                    if (l.width != nw || l.height != nh) {
                        l.width = nw; l.height = nh; panel.layoutParams = l
                        bodyScroll?.layoutParams = scrollLp(nh)
                    }
                    true } else false
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (armed) {
                    armed = false; resizing = false; relayBottom?.invoke()
                    val d = resources.displayMetrics.density
                    Prefs.main(applicationContext).edit().putInt("lf_panel_w", (panel.layoutParams.width / d).toInt())
                        .putInt("lf_panel_h", (panel.layoutParams.height / d).toInt()).apply()
                    root?.post { fitPanelHeight(); place(true) }
                    true } else false
                else -> false
            }
        }
    }

    /** 一级按钮（模式/启动停止/耳返）小圆角 R1，二级按钮（预设/音效等）胶囊 R2 */
    private fun chip(text: String, bg: Int, r: Int = R2, onLong: (() -> Unit)? = null, onClick: () -> Unit) = TextView(this).apply {
        if (onLong != null) setOnLongClickListener { onLong(); h.postDelayed({ refresh(true) }, 150); true }
        this.text = text; setTextColor(Color.WHITE); textSize = 13f * ps; gravity = Gravity.CENTER
        background = round(bg, r); setPadding(sdp(12), sdp(6), sdp(12), sdp(6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = sdp(6) }
        setOnClickListener { onClick(); h.postDelayed({ refresh(true) }, 150) }
    }

    private fun attachDrag(v: View) {
        // v2.1b：sx/sy = titik sentuh awal; sbx/sby = posisi ball saat DOWN — dx/dy kumulatif dihitung terhadap ANCOR AWAL,
        // bukan terhadap ballX yang berubah tiap event（bug v2.1: ballX + dx kumulatif = lari berakselerasi「kabur kesana kemari」）
        var sx = 0f; var sy = 0f; var sbx = 0; var sby = 0; var moved = false
        // 单击展开/收起（等双击超时才执行）；双击打开 App；长按关闭悬浮窗
        var longFired = false; var lastUp = 0L
        val dbl = android.view.ViewConfiguration.getDoubleTapTimeout().toLong()
        val singleRun = Runnable { setExpanded(!expanded) }
        val longRun = Runnable {
            longFired = true
            runCatching { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
            h.post { vm()?.setLiveFloat(false) ?: toggle(applicationContext, false) }
        }
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { cancelHide(); if (peeked) unpeek(); dockAnim?.cancel(); sx = e.rawX; sy = e.rawY; sbx = ballX; sby = ballY; moved = false
                    longFired = false; h.postDelayed(longRun, android.view.ViewConfiguration.getLongPressTimeout().toLong()); true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!moved && abs(dx) + abs(dy) > dp(6)) { moved = true; h.removeCallbacks(longRun) }
                    if (moved) {
                        // v2.1：ball 规范位置始终夹在安全区内（永不进导航栏/状态栏/cutout → 永远可点）；展开时整窗随 ball 平移
                        val sa = safeArea()
                        val bw = ball.width.takeIf { it > 0 } ?: dp(ballDp)
                        val bh = ball.height.takeIf { it > 0 } ?: bw
                        val nbx = (sbx + dx.toInt()).coerceIn(sa.l, maxOf(sa.l, sa.r - bw))
                        val nby = (sby + dy.toInt()).coerceIn(sa.t, maxOf(sa.t, sa.b - bh))
                        if (nbx != ballX || nby != ballY) {
                            ballX = nbx; ballY = nby
                            val r = root
                            if (r != null) {
                                val (tx, ty) = targetLp()
                                if (tx != lp.x || ty != lp.y) { lp.x = tx; lp.y = ty; runCatching { wm.updateViewLayout(r, lp) } }
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    h.removeCallbacks(longRun)
                    if (longFired) { /* 长按已关闭悬浮窗 */ }
                    else if (!moved) {
                        if (e.action == MotionEvent.ACTION_UP) {
                            val t = e.eventTime
                            if (t - lastUp <= dbl) { h.removeCallbacks(singleRun); lastUp = 0L; openApp() }
                            else { lastUp = t; h.postDelayed(singleRun, dbl) }
                        }
                    }
                    else {
                        // v2.1：松手位置决定 dock——距任一侧 ≤12% 安全区宽 = 贴边；中间区 = free（Stay 原位，含正中）
                        val sa = safeArea()
                        val bw = ball.width.takeIf { it > 0 } ?: dp(ballDp)
                        val bh = ball.height.takeIf { it > 0 } ?: bw
                        ballX = ballX.coerceIn(sa.l, maxOf(sa.l, sa.r - bw))
                        ballY = ballY.coerceIn(sa.t, maxOf(sa.t, sa.b - bh))
                        val cx = ballX + bw / 2
                        val zone = (sa.w * 0.12f).toInt()
                        dock = when {
                            cx <= sa.l + zone -> 0
                            cx >= sa.r - zone -> 1
                            else -> 2
                        }
                        root?.gravity = when (dock) { 1 -> Gravity.END; 2 -> Gravity.CENTER_HORIZONTAL; else -> Gravity.START }
                        Prefs.main(applicationContext).edit().putInt("lf_dock", dock).putBoolean("lf_right", dock == 1)
                            .putInt("lf_x", ballX).putInt("lf_y", ballY).apply()
                        // 展开中松手：按最终 ball 位置重估展开方向与 panel 高度（拖到底部→自动翻到 ball 上方）
                        if (expanded) root?.post { fitPanelHeight(); applyExpandOrder(); place(true) }
                        else root?.post { place(true) }
                    }
                    scheduleHide()
                    true
                }
                else -> false
            }
        }
    }

    // 收起几秒后半隐藏到屏幕边缘，碰一下恢复
    private var peeked = false
    private val hideRun = Runnable { peek() }
    /** v2 3B：Pin（lf_pin）后悬浮窗固定当前位置，不再自动半藏屏边；lf_pin 不在 LOOK_KEYS，切换不触发窗口重建 */
    private fun autoHide() = !pinOn && Prefs.main(applicationContext).getBoolean("lf_autohide", true)
    private fun cancelHide() = h.removeCallbacks(hideRun)
    private fun scheduleHide() { cancelHide(); if (!expanded && autoHide()) h.postDelayed(hideRun, 3000) }
    private fun peek() {
        val r = root ?: return
        if (expanded || peeked) return
        peeked = true
        // v2.1：半藏向安全区最近缘（露出的一半仍可点按恢复）；free dock 按 ball 中心就近决定方向
        val sa = safeArea()
        val bw = ball.width.takeIf { it > 0 } ?: dp(ballDp)
        val goRight = dock == 1 || (dock == 2 && ballX + bw / 2 >= (sa.l + sa.r) / 2)
        val tx = if (goRight) sa.r - bw / 2 else sa.l - bw / 2
        dockAnim?.cancel()
        val x0 = lp.x
        dockAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a -> lp.x = (x0 + (tx - x0) * (a.animatedValue as Float)).toInt(); if (root != null) runCatching { wm.updateViewLayout(r, lp) } }
            start()
        }
        ball.animate().alpha(ballAlpha * 0.55f).setDuration(240).start()
    }
    private fun unpeek() {
        peeked = false
        ball.animate().alpha(ballAlpha).setDuration(150).start()
        place(true)
    }

    /** v2 3C：动态切换 FLAG_NOT_FOCUSABLE——仅搜索框获焦期间移除；失焦/Done/Back/收起/移除必恢复，背景屏幕/游戏焦点永不 macet */
    private fun setWindowFocusable(on: Boolean) {
        val r = root ?: return
        lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { wm.updateViewLayout(r, lp) }
    }
    private fun hideIme() {
        runCatching {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(searchEdit?.windowToken, 0)
        }
    }

    private fun setExpanded(on: Boolean) {
        expanded = on
        cancelHide(); if (peeked) { peeked = false; ball.alpha = ballAlpha }
        if (!on) {
            // v2 3C：收起时停 deck ticker + 退出搜索焦点（经 focus listener 恢复 FLAG_NOT_FOCUSABLE）；view 仅 GONE 不销毁 → ScrollState 不丢
            stopDeckTick(); searchEdit?.clearFocus()
        }
        panel.visibility = if (on) View.VISIBLE else View.GONE
        panel.alpha = 0f; if (on) panel.animate().alpha(1f).setDuration(160).start()
        refresh(true)
        root?.post {
            // v2.1：展开方向（上/下）+ panel 高度按可用空间封顶 + 定位——panel 永不伸出安全区；收起时复位子顺序
            fitPanelHeight(); applyExpandOrder(); place(false)
            // v2.1：二次遍历——首次展开时 panel 可能尚未被测高，layout traversal 后再 fit+place 一次（幂等，修 expandAbove 首展 0 高度 glitch）
            root?.post { fitPanelHeight(); place(false) }
        }
        scheduleHide()
    }

    /** v2.1：安全区（px）= 屏幕 bounds 减去状态栏 / 导航栏（三键或手势，随旋转换位）/ cutout。
     *  所有 clamp（drag/snap/resize/panel 高度）都以它为界——横屏时导航栏在右侧，旧 screen()（不减 inset）
     *  会让 ball 右贴边后沉进导航按钮下方变得不可点，这就是「只能放左边、中间放不下」的根因。 */
    private class Sa(val l: Int, val t: Int, val r: Int, val b: Int) { val w get() = r - l; val h get() = b - t }
    /** v2.1b：inset yang benar-benar ter-dispatch ke window ini（listener real-time——tampil/sembunyi nav immersive、cutout、rotasi） */
    private var liveInsetRect: android.graphics.Rect? = null
    /** v2.1b：Safe area = bounds layar − inset MAX dari semua sumber（defensif multi-sumber: listener window /
     *  rootWindowInsets / currentWindowMetrics）——sumber mana pun yang melaporkan tinggi bar, ball dijamin di atasnya;
     *  mode immersive（semua sumber 0）→ layar penuh tetap terpakai. */
    private fun safeArea(): Sa {
        val bd = if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds
        else resources.displayMetrics.let { android.graphics.Rect(0, 0, it.widthPixels, it.heightPixels) }
        var l = 0; var t = 0; var r = 0; var b = 0
        liveInsetRect?.let { l = maxOf(l, it.left); t = maxOf(t, it.top); r = maxOf(r, it.right); b = maxOf(b, it.bottom) }
        runCatching { root?.rootWindowInsets?.let { ri ->
            val i = ri.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            l = maxOf(l, i.left); t = maxOf(t, i.top); r = maxOf(r, i.right); b = maxOf(b, i.bottom)
        } }
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val i = wm.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            l = maxOf(l, i.left); t = maxOf(t, i.top); r = maxOf(r, i.right); b = maxOf(b, i.bottom)
        }
        return Sa(bd.left + l, bd.top + t, bd.right - r, bd.bottom - b)
    }

    /** v2.1：由 ball 规范位置 + dock + 展开方向派生窗口目标位置（lp.x/lp.y）；place() 与 drag 共用同一公式 */
    private fun targetLp(): Pair<Int, Int> {
        val sa = safeArea()
        val bw = ball.width.takeIf { it > 0 } ?: dp(ballDp)
        val rw = root?.width?.takeIf { it > 0 } ?: bw
        val tx = when (dock) {
            1 -> sa.r - rw
            2 -> (ballX + bw / 2 - rw / 2).coerceIn(sa.l, maxOf(sa.l, sa.r - rw))
            else -> sa.l
        }
        val ty = if (expanded && expandAbove) ballY - panelHeightNow() - dp(6) else ballY
        return tx to ty
    }

    /** v2.1：panel 当前生效高度（显式高度优先，否则实测高度） */
    private fun panelHeightNow(): Int {
        val l = panel.layoutParams as? LinearLayout.LayoutParams
        return l?.height?.takeIf { it > 0 } ?: panel.height.takeIf { it > 0 } ?: 0
    }

    /** v2.1：展开方向 = 哪边空间大（上>下 → panel 在 ball 上方）；panel 高度封顶到该方向可用空间，
     *  超出部分由 bodyScroll 内滚——panel 永远不会再「沉」出屏幕（resize 后 tenggelam 的根因是旧逻辑不减 ball+安全区） */
    private fun fitPanelHeight() {
        val sa = safeArea()
        val bh = ball.height.takeIf { it > 0 } ?: dp(ballDp)
        val gap = dp(6)
        val below = sa.b - (ballY + bh) - gap
        val above = ballY - sa.t - gap
        expandAbove = above > below
        val avail = maxOf(below, above).coerceAtLeast(dp(120))
        val prefH = Prefs.main(applicationContext).getInt("lf_panel_h", 0)
        val contentH = panel.height
        val target = if (prefH > 0) minOf(dp(prefH), avail) else if (contentH > avail) avail else 0
        val l = panel.layoutParams as? LinearLayout.LayoutParams ?: return
        val want = if (target > 0) target else ViewGroup.LayoutParams.WRAP_CONTENT
        if (l.height != want) {
            l.height = want; panel.layoutParams = l
            bodyScroll?.layoutParams = scrollLp(want)
        }
    }

    /** v2.1：root 子顺序——展开向上时 [panel, ball]，否则 [ball, panel]；只在展开/收起/拖拽松手时切换 */
    private fun applyExpandOrder() {
        val r = root ?: return
        val wantFirst = if (expanded && expandAbove) panel else ball
        if (r.getChildAt(0) === wantFirst) return
        r.removeView(panel); r.removeView(ball)
        if (wantFirst === panel) { r.addView(panel); r.addView(ball) } else { r.addView(ball); r.addView(panel) }
    }

    private var dockAnim: android.animation.ValueAnimator? = null
    /** v2.1：定位引擎——同步 ball 规范位置（左右 dock 贴安全区缘；free 被 clamp 时跟随 panel 中心），
     *  再由 targetLp() 派生窗口 lp；panel 始终完整落在安全区内 */
    private fun place(animate: Boolean) {
        val r = root ?: return
        val sa = safeArea()
        val bw = ball.width.takeIf { it > 0 } ?: dp(ballDp)
        val bh = ball.height.takeIf { it > 0 } ?: bw
        val rw = if (r.width > 0) r.width else bw
        ballX = when (dock) {
            1 -> sa.r - bw
            2 -> {
                val t = (ballX + bw / 2 - rw / 2).coerceIn(sa.l, maxOf(sa.l, sa.r - rw))
                t + (rw - bw) / 2
            }
            else -> sa.l
        }.coerceIn(sa.l, maxOf(sa.l, sa.r - bw))
        ballY = ballY.coerceIn(sa.t, maxOf(sa.t, sa.b - bh))
        val (tx, ty) = targetLp()
        dockAnim?.cancel()
        if (!animate) { lp.x = tx; lp.y = ty; runCatching { wm.updateViewLayout(r, lp) }; return }
        val x0 = lp.x; val y0 = lp.y
        dockAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220; interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { a -> val f = a.animatedValue as Float
                lp.x = (x0 + (tx - x0) * f).toInt(); lp.y = (y0 + (ty - y0) * f).toInt()
                if (root != null) runCatching { wm.updateViewLayout(r, lp) } }
            start()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        root?.post {
            // v2.1：旋转后安全区变化（导航栏换边）——重算 fit / 展开方向 / 定位
            fitPanelHeight(); applyExpandOrder(); place(false)
        }
    }

    // AI 变声时快速轮询输出状态，给色环上色
    private var outVoiced = false
    private var lastClip = false
    private val fast = object : Runnable { override fun run() {
        val st = vm()?.state?.value
        val ai = (st?.liveOn == true) && st.liveMode == 0
        outVoiced = ai && (MicInjector.outState()?.let { it.first in 0..250 } ?: false)
        paintRing(st?.liveOn == true)
        val clip = expanded && (st?.recording == true || st?.clipBusy == true || st?.qqPlaying == true)
        if (clip || clip != lastClip) paintRec(st)
        lastClip = clip
        h.postDelayed(this, if (ai) 120 else if (clip) 200 else 600)
    } }
    private fun paintRing(on: Boolean) {
        val muted = on && MicInjector.liveOn && MicInjector.micMuted
        ring.setStroke(dp(3), when { muted -> MUTE_RED; outVoiced -> RING_BUSY; on -> ACCENT; else -> RING_OFF })
        muteBadge?.visibility = if (muted) View.VISIBLE else View.GONE
    }

    private fun vm(): MainViewModel? = MainViewModel.current

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private val loop = object : Runnable { override fun run() { refresh(false); h.postDelayed(this, 1000) } }
    private fun tick() { h.post(loop); h.post(fast) }

    private fun refresh(force: Boolean) {
        if (root == null) return
        val vm = vm()
        val st = vm?.state?.value
        val on = st?.liveOn == true
        // 普通模式（无 Shizuku、未在变声）：悬浮窗换成录播 UI —— 模式只有 AI/普通，按住录音松手转换外放
        val speaker = st?.speakerMode == true && !on
        val mode = (st?.liveMode ?: 0).let { if (speaker) minOf(it, 1) else it }
        paintRing(on)
        if (!expanded) return
        // 性能：每秒一次
        val now = System.currentTimeMillis()
        if (force || now - lastStatT >= 900) { lastStatT = now; stat.text = statText() }
        // 模式按钮：v2 — 只在模式相关状态变化时重建（1 秒遥测 tick 不再每秒 removeAllViews，避免扰动网格父容器布局）
        val mkey = "$mode|$on|$speaker|${st?.liveMonitor}|${st?.liveAec}|${if (on && MicInjector.liveOn) MicInjector.micMuted else false}|${st?.aiPostFx}|${runCatching { MicInjector.shizukuGranted() }.getOrDefault(false)}"
        recRow.visibility = if (speaker) View.VISIBLE else View.GONE
        if (force || mkey != lastModeKey) {
            lastModeKey = mkey
            modeRow.removeAllViews()
            if (speaker) {
                MODES.take(2).forEachIndexed { i, n ->
                    modeRow.addView(chip(n, if (mode == i) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.pickMode(i) })
                }
                paintRec(st)
            } else MODES.forEachIndexed { i, n ->
                // 声卡依赖 Shizuku 注入：未授权（外放模式）时不显示
                if (i == 2 && !runCatching { com.taocrypt.micmask.inject.MicInjector.shizukuGranted() }.getOrDefault(false)) return@forEachIndexed
                val sel = st != null && mode == i
                modeRow.addView(chip(if (on && sel) "■ $n" else n, if (on && sel) ACCENT else if (sel) 0x553482FF else 0x33FFFFFF, R1) {
                    if (vm == null) openApp() else vm.startMode(i)
                })
            }
            if (!speaker) {
                // 耳返（放在声卡后面）：只写「耳返」，颜色标识开关；戴耳机用，外放会啸叫
                val mon = st?.liveMonitor == true
                modeRow.addView(chip(tr("耳返"), if (mon) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.requestLiveMonitor(!mon, fromFloat = true) })
                // 降噪（通话录音源，带回声消除/降噪）：变声中切换会自动重启一次
                val aec = st?.liveAec == true
                modeRow.addView(chip(tr("降噪"), if (aec) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.toggleLiveAecAnywhere() })
                // round5：麦克风临时静音（只在注入变声中显示）：人声置零，音效包 / 本地音频照常送出；停止变声自动复位
                if (on && MicInjector.liveOn) {
                    val muted = MicInjector.micMuted
                    modeRow.addView(chip(if (muted) tr("已静音") else tr("静音"), if (muted) MUTE_RED else 0x33FFFFFF, R1) { toggleMute() })
                }
                // after-211：AI 模式下「后期」按钮，点一下在 后期（无）→ 普通 → 声卡 之间循环，变声中即时生效
                if (mode == 0) {
                    val pf = st?.aiPostFx ?: 0
                    val name = if (pf == com.taocrypt.micmask.AiPostFx.CARD) tr("声卡") else if (pf == com.taocrypt.micmask.AiPostFx.NORMAL) tr("普通") else tr("后期")
                    modeRow.addView(chip(name, if (pf != 0) ACCENT else 0x33FFFFFF, R1) { if (vm == null) openApp() else vm.toggleAiPostFx() })
                }
            }
        }
        fitDefaultWidth()

        // 语音包。round5：播放 / 停止不再整栏重建。v2（Tactical Grid）：素材区改为纵向等宽网格，唯一滚动轴 = bodyScroll；
        // 播放状态走 paintSfx 就地改色（文字不变 → 零宽度变化），重建只发生在素材/分组 key 变化时，且重建前保存、重建后恢复 scrollY。
        val pinsKey = Prefs.main(applicationContext).getStringSet("sfx_pins", emptySet()).orEmpty().sorted().joinToString(",")
        val sk = "${st?.sounds?.joinToString(",") { it.id }}|${st?.packsOff}|${vm != null}|$lfFilter|$lfCols|$pinsKey|$lfQuery"
        if (force || sk != lastSfxKey) {
            if (sk != lastSfxKey || sfxChips.isEmpty()) {
                lastSfxKey = sk
                rebuildSfx(vm, st)
            }
        }
        paintSfx(st)
        // after-211：AI 模式 + 后期（普通 / 声卡）：音色下面再列一行对应模式的预设，点了即时套到 AI 输出
        val pf = if (mode == 0 && st?.speakerMode != true) st?.aiPostFx ?: 0 else 0
        val pm = when (pf) { com.taocrypt.micmask.AiPostFx.NORMAL -> 1; com.taocrypt.micmask.AiPostFx.CARD -> 2; else -> 0 }
        val psel = when (pm) { 2 -> st?.fxCardPreset; 1 -> st?.fxPreset; else -> null }.orEmpty()
        val pkey = "$pm|$psel|${st?.userPresets?.get(pm)?.size}"
        if (force || pkey != lastPostKey) {
            lastPostKey = pkey
            postRow.removeAllViews()
            postWrap.visibility = if (pm == 0 || vm == null || st == null) View.GONE else View.VISIBLE
            if (pm != 0 && vm != null && st != null) {
                postRow.addView(TextView(this).apply { text = if (pm == 2) tr("声卡") else tr("普通"); setTextColor(0xFFBBBBBB.toInt()); textSize = 10.5f * ps
                    setPadding(0, 0, sdp(6), 0); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_VERTICAL } })
                if (pm == 1) {
                    pitchPresets.forEach { p -> postRow.addView(chip(tr(p.name), if (p.name == psel) ACCENT else 0x33FFFFFF) { vm.setPitchSemis(p.semis); vm.applyFxPreset(1, p.name, p.fx) }) }
                    st.userPresets[1].orEmpty().forEach { p -> postRow.addView(chip("★" + p.name, if (p.name == psel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }) }
                } else {
                    cardPresets.forEach { (n, fx) -> postRow.addView(chip(tr(n), if (n == psel) ACCENT else 0x33FFFFFF) { vm.applyFxPreset(2, n, fx) }) }
                    st.userPresets[2].orEmpty().forEach { p -> postRow.addView(chip("★" + p.name, if (p.name == psel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }) }
                }
            }
        }
        // 预设：仅在模式/选中变化时重建
        val sel = when (mode) { 2 -> st?.fxCardPreset; 1 -> st?.fxPreset; else -> st?.liveVoice }.orEmpty()
        val key = "$mode|$sel|${st?.userPresets?.get(mode)?.size}|${st?.liveVoices?.size}"
        if (force || key != lastPresetKey) {
            // 普通模式：切换音色/预设后，用保留的原声按新参数重新转换，不用重录
            if (lastPresetKey.isNotEmpty() && key != lastPresetKey && st?.speakerMode == true && mode <= 1) vm?.clipReconvertIfStale(mode)
            lastPresetKey = key
            presetRow.removeAllViews()
            if (vm == null || st == null) { presetRow.addView(chip(tr("先打开 App"), 0x33FFFFFF) { openApp() }); return }
            when (mode) {
                0 -> st.liveVoices.forEach { v -> presetRow.addView(chip(vm.voiceLabel(v) + if (vm.isCompatVoice(v)) tr("·兼容") else "", if (v == sel) ACCENT else 0x33FFFFFF) { vm.setLiveVoice(v) }) }
                1 -> {
                    pitchPresets.forEach { p -> presetRow.addView(chip(tr(p.name), if (p.name == sel) ACCENT else 0x33FFFFFF) { vm.setPitchSemis(p.semis); vm.applyFxPreset(1, p.name, p.fx) }) }
                    st.userPresets[1].orEmpty().forEach { p -> presetRow.addView(chip("★" + p.name, if (p.name == sel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }) }
                }
                else -> {
                    cardPresets.forEach { (n, fx) -> presetRow.addView(chip(tr(n), if (n == sel) ACCENT else 0x33FFFFFF) { vm.applyFxPreset(2, n, fx) }) }
                    st.userPresets[2].orEmpty().forEach { p -> presetRow.addView(chip("★" + p.name, if (p.name == sel) ACCENT else 0x33FFFFFF) { vm.applyUserPreset(p) }) }
                }
            }
        }
    }

    private fun toggleMute() {
        val want = !MicInjector.micMuted
        Thread {
            val err = MicInjector.setMicMute(want)
            h.post {
                if (err != null) android.widget.Toast.makeText(applicationContext, tr("静音失败：{0}", err), android.widget.Toast.LENGTH_SHORT).show()
                else android.widget.Toast.makeText(applicationContext, if (want) tr("麦克风已静音：对方听不到你说话，音效和本地音频照常播放") else tr("已取消静音"), android.widget.Toast.LENGTH_SHORT).show()
                paintRing(vm()?.state?.value?.liveOn == true); refresh(true)
            }
        }.start()
    }

    /** v2 网格 pad：id → (根容器, 标签, 是否本地, 全名)。播放状态只改根容器底色/描边与标签颜色——不改文字 → 零宽度变化 → 滚动不跳 */
    private class SfxPad(val root: android.widget.FrameLayout, val label: TextView, val local: Boolean, val name: String)
    private val sfxChips = LinkedHashMap<String, SfxPad>()
    /** v2 Row 5 deck：当前音效全名 + 常驻 STOP（3C 再接进度条 / 全局音量 / LOOP） */
    private lateinit var deckName: TextView
    private lateinit var deckStop: TextView

    /** v2 网格列数（3B：lf_grid_cols 持久化，3/4 切换） */
    private fun gridCols() = lfCols
    /** pad 高度：跟随内容缩放但不低于 48dp 触摸标准 */
    private fun padH() = maxOf(sdp(56), dp(48))
    private fun padDrawable(local: Boolean, playing: Boolean): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(if (playing) V2_ACCENT_FILL else V2_PAD)
        d.cornerRadius = dp(8).toFloat()
        d.setStroke(dp(1), if (playing) V2_ACCENT else V2_STROKE)
        return d
    }
    /** v2 显示别名（纯函数，不改 path/URI）：长名且含「 - 」时取最后一段（去掉「艺术家 - 」前缀），全名在 deck 显示 */
    private fun fmtLabel(raw: String): String {
        val n = raw.trim()
        if (n.length <= 20) return n
        val i = n.lastIndexOf(" - ")
        return if (i in 0 until n.length - 3) n.substring(i + 3).trim().ifEmpty { n } else n
    }

    /** v2 3B：toolbar chip（绿描边+tint=激活；点击即写 prefs，短暂延迟后 refresh(true) 差量重建，避免触摸期间重入） */
    private fun v2chip(text: String, active: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; setTextColor(if (active) V2_ACCENT else V2_SUB)
        textSize = 11f * ps; gravity = Gravity.CENTER; includeFontPadding = false
        background = GradientDrawable().apply {
            setColor(if (active) V2_ACCENT_FILL else 0x00000000)
            cornerRadius = dp(R2).toFloat(); setStroke(dp(1), if (active) V2_ACCENT else V2_STROKE)
        }
        setPadding(sdp(9), sdp(4), sdp(9), sdp(4))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = sdp(5) }
        setOnClickListener { cancelHide(); onClick(); h.postDelayed({ refresh(true) }, 80) }
    }

    /** v2 3B：Row 3 utility toolbar——过滤（全部/置顶/本地音频/我的音效）+ 密度 3x/4x + 🔒 徽标（网格滚动位置已锁定，播放/遥测不重置） */
    private fun rebuildToolbar() {
        if (!::sfxToolbar.isInitialized) return
        sfxToolbar.removeAllViews()
        listOf(tr("全部") to 0, tr("置顶") to 1, tr("本地音频") to 2, tr("我的音效") to 3).forEach { (label, f) ->
            sfxToolbar.addView(v2chip(label, lfFilter == f) {
                lfFilter = f; Prefs.main(applicationContext).edit().putInt("lf_filter", f).apply()
            })
        }
        sfxToolbar.addView(v2chip("${lfCols}x", false) {
            lfCols = if (lfCols == 3) 4 else 3
            Prefs.main(applicationContext).edit().putInt("lf_grid_cols", lfCols).apply()
        })
        sfxToolbar.addView(TextView(this).apply {
            text = "🔒"; textSize = 10f * ps; alpha = 0.75f; includeFontPadding = false
            setPadding(sdp(4), sdp(4), sdp(2), sdp(4)); contentDescription = tr("滚动位置锁定")
        })
    }

    private fun rebuildSfx(vm: MainViewModel?, st: UiState?) {
        // v2：纵向滚动位置先记后恢复（唯一滚动轴 = bodyScroll；重建只发生在素材/分组变化时，播放状态永不重建）
        val y = bodyScroll?.scrollY ?: 0
        sfxRow.removeAllViews(); sfxChips.clear()
        sfxHead.forEach { it.visibility = View.VISIBLE }; sfxRow.visibility = View.VISIBLE
        if (vm == null || st == null) { bodyScroll?.let { b -> b.post { b.scrollTo(0, y) } }; return }
        rebuildToolbar()
        val pins = Prefs.main(applicationContext).getStringSet("sfx_pins", emptySet()).orEmpty()
        var visible = st.sounds.filter { it.pack !in st.packsOff }
        visible = when (lfFilter) {
            1 -> visible.filter { it.id in pins }
            2 -> visible.filter { it.pack == SoundBoard.PACK_LOCAL }
            3 -> visible.filter { it.pack != SoundBoard.PACK_LOCAL && it.pack != SoundBoard.PACK_FX }
            else -> visible
        }
        // v2 3C：搜索 = 内存大小写不敏感 contains（全名 / 显示别名 / 分组名）；debounce 已在输入端（queryRun 150ms）处理
        val q = lfQuery
        if (q.isNotEmpty()) visible = visible.filter { it.name.contains(q, true) || it.pack.contains(q, true) || fmtLabel(it.name).contains(q, true) }
        // v2 3B：置顶项静态排前（稳定排序保留各组原序）；只在重建时重排，播放中绝不移动
        visible = visible.sortedBy { if (it.id in pins) 0 else 1 }
        if (visible.isEmpty()) {
            sfxRow.addView(if (st.sounds.isEmpty()) chip(tr("去 App 导入素材"), 0x33FFFFFF) { openApp() }
                else TextView(this).apply { text = tr("无匹配素材"); setTextColor(V2_SUB); textSize = 11f * ps; setPadding(sdp(2), sdp(6), sdp(2), sdp(6)) })
        } else {
            val cols = gridCols(); val pH = padH()
            visible.chunked(cols).forEach { rowItems ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                rowItems.forEach { so ->
                    val local = so.pack == SoundBoard.PACK_LOCAL
                    val label = TextView(this).apply {
                        text = fmtLabel(so.name)
                        setTextColor(V2_TEXT); textSize = 11.5f * ps; maxLines = 2
                        // v2 design tokens：label pad semibold（sans-serif-medium）
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER; includeFontPadding = false
                        setPadding(sdp(6), sdp(2), sdp(6), sdp(2))
                    }
                    val pad = android.widget.FrameLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, pH, 1f).apply {
                            marginStart = sdp(3); marginEnd = sdp(3); topMargin = sdp(3); bottomMargin = sdp(3)
                        }
                        background = padDrawable(local, false)
                        // v2 design tokens：stripe kiri——#F59E0B（Local Audio）/ #10B981（My sounds & preset）；
                        // sudut kiri dibulatkan mengikuti radius pad（setCornerRadii eksplisit: getter baru API 29, hindari synthetic property）
                        // this@LiveFloatService：di dalam apply(FrameLayout) `this` = pad, bukan Service（Context）
                        addView(View(this@LiveFloatService).apply {
                            layoutParams = android.widget.FrameLayout.LayoutParams(sdp(3), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                            }
                            background = GradientDrawable().apply {
                                setColor(if (local) V2_LOCAL else V2_ACCENT)
                                setCornerRadii(floatArrayOf(dp(8).toFloat(), dp(8).toFloat(), 0f, 0f, 0f, 0f, dp(8).toFloat(), dp(8).toFloat()))
                            }
                        })
                        addView(label, android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        if (local) addView(TextView(this@LiveFloatService).apply {
                            text = "LOCAL"; setTextColor(V2_LOCAL); textSize = 7f * ps
                            includeFontPadding = false; setPadding(sdp(3), 0, sdp(3), 0)
                            layoutParams = android.widget.FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                                Gravity.BOTTOM or Gravity.END)
                        })
                        // v2 3B：右上角星形角标 = pin 切换（独立点击区，不触发播放）；★ 已置顶（琥珀）/ ☆ 未置顶（暗）
                        // v2.1：固定 34dp 命中盒（旧 wrap ~18dp 指尖难中）；字形居中、盒仍贴 TOP|END
                        addView(TextView(this@LiveFloatService).apply {
                            text = if (so.id in pins) "★" else "☆"
                            setTextColor(if (so.id in pins) V2_LOCAL else 0x66FFFFFF)
                            textSize = 12f * ps; gravity = Gravity.CENTER; includeFontPadding = false
                            layoutParams = android.widget.FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP or Gravity.END)
                            setOnClickListener {
                                cancelHide()
                                val cur = Prefs.main(applicationContext).getStringSet("sfx_pins", emptySet()).orEmpty().toMutableSet()
                                if (!cur.add(so.id)) cur.remove(so.id)
                                Prefs.main(applicationContext).edit().putStringSet("sfx_pins", cur).apply()
                                refresh(true)
                            }
                        })
                        // 点击 = 送麦播放（toggle）；长按 = 外放播放。只就地改色，不触发整栏重建 / refresh(true)
                        setOnClickListener {
                            cancelHide()
                            vm.playSound(so.id)
                            val cur = vm()?.state?.value
                            paintSfx(cur); updateDeck(cur)
                        }
                        setOnLongClickListener {
                            vm.playSoundSpeaker(so.id)
                            val cur = vm()?.state?.value
                            paintSfx(cur); updateDeck(cur); true
                        }
                    }
                    sfxChips[so.id] = SfxPad(pad, label, local, so.name)
                    row.addView(pad)
                }
                // 末行补空位：所有 pad 等宽（weight 均分），最后一行不出现窄块
                repeat(cols - rowItems.size) {
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, pH, 1f).apply {
                            marginStart = sdp(3); marginEnd = sdp(3); topMargin = sdp(3); bottomMargin = sdp(3)
                        }
                        visibility = View.INVISIBLE
                    })
                }
                sfxRow.addView(row)
            }
        }
        bodyScroll?.let { b -> b.post { b.scrollTo(0, y) } }
    }

    private fun paintSfx(st: UiState?) {
        val playing = st?.sfxPlaying
        // O(1) 就地更新：只改底色/描边/标签颜色，文字不变 → 零宽度变化 → 滚动位置不跳
        sfxChips.forEach { (id, p) ->
            val on = id == playing
            p.root.background = padDrawable(p.local, on)
            p.label.setTextColor(if (on) V2_ACCENT else V2_TEXT)
        }
        updateDeck(st)
        if (st != null) {
            // 音效包全部关闭：整栏（小标题 + 间隔 + 内容）隐藏；开任一包或正在放音效时恢复显示
            val hide = st.sounds.isNotEmpty() && st.sounds.none { it.pack !in st.packsOff } && playing == null
            sfxHead.forEach { it.visibility = if (hide) View.GONE else View.VISIBLE }
            sfxRow.visibility = if (hide) View.GONE else View.VISIBLE
        }
    }

    /** v2 Row 5 deck：播放中显示全名 + STOP 提亮；空闲显示「—」+ STOP 变暗（常驻不消失）；3C 起同步 LOOP / 音量 / 进度 ticker 生命周期 */
    private fun updateDeck(st: UiState?) {
        if (!::deckName.isInitialized) return
        val playing = st?.sfxPlaying
        val s = st?.sounds?.firstOrNull { it.id == playing }
        if (s != null) {
            deckName.text = "▶ " + s.name
            deckName.setTextColor(V2_TEXT)
            deckStop.alpha = 1f
        } else {
            deckName.text = "—"
            deckName.setTextColor(V2_SUB)
            deckStop.alpha = 0.35f
        }
        // v2 3C：LOOP chip 状态（真实 setSfxLoop API；绿描边+tint=开）
        if (::deckLoop.isInitialized) {
            val loopOn = st?.sfxLoop == true
            deckLoop.setTextColor(if (loopOn) V2_ACCENT else V2_SUB)
            deckLoop.background = GradientDrawable().apply {
                setColor(if (loopOn) V2_ACCENT_FILL else 0x00000000)
                cornerRadius = dp(R2).toFloat(); setStroke(dp(1), if (loopOn) V2_ACCENT else V2_STROKE)
            }
        }
        // v2 3C：全局音量从 state 同步（用户拖动中不覆盖）
        if (::deckVol.isInitialized && !volDragging) {
            val g = Math.round((st?.sfxGain ?: 0.8f) * 100).coerceIn(0, 150)
            if (deckVol.progress != g) deckVol.progress = g
            if (::deckVolPct.isInitialized) deckVolPct.text = "$g%"
        }
        // v2 3C：进度 ticker 生命周期——仅播放中且展开时走表；停止即复位并清基准
        if (s != null && expanded) {
            if (lastDeckId != s.id) { lastDeckId = s.id; sfxStartMs = SystemClock.uptimeMillis() }
            startDeckTick()
        } else {
            stopDeckTick()
            if (s == null) { lastDeckId = ""; sfxStartMs = 0L }
        }
    }

    /** v2 3C：LOOP 切换——引擎在播放启动时读取 loop 标志，故正在播放时重放当前音效使其立即生效 */
    private fun toggleLoop() {
        val vm = vm() ?: return
        val st = vm.state.value
        vm.setSfxLoop(!st.sfxLoop)
        val playing = st.sfxPlaying
        if (playing != null) { vm.stopSound(); vm.playSound(playing) }
        val cur = vm.state.value
        paintSfx(cur); updateDeck(cur)
    }

    private fun paintRec(st: UiState?) {
        if (!::recBtn.isInitialized) return
        val rec = st?.recording == true; val busy = st?.clipBusy == true; val playing = st?.qqPlaying == true
        recBtn.text = when {
            st == null -> tr("先打开 App")
            busy -> "${st.clipStage} ${Math.round(st.clipProgress * 100)}%"
            recCancel -> tr("松开取消")
            rec -> tr("录音中 %d:%02d · 松手转换，上滑取消").format(st.recElapsedMs / 60000, st.recElapsedMs / 1000 % 60)
            else -> tr("按住 录一句")
        }
        recBtn.background = round(when { recCancel -> 0xFFE5484D.toInt(); rec -> ACCENT; busy -> 0x22FFFFFF; else -> 0x33FFFFFF }, R2)
        if (::playBtn.isInitialized) {
            val has = st?.qqPendingName != null && !busy && !rec
            playBtn.text = if (playing) "■" else "▶"
            playBtn.alpha = if (has || playing) 1f else 0.35f
            playBtn.background = round(if (playing) ACCENT else 0x33FFFFFF, R2)
        }
    }

    private var recCancel = false
    /** 普通模式悬浮窗：手动播放/停止最近一次转换结果 */
    private fun playButton() = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 14f * ps; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setPadding(sdp(16), sdp(12), sdp(16), sdp(12)); text = "▶"
        setOnClickListener {
            cancelHide()
            val vm = vm(); val st = vm?.state?.value
            when {
                vm == null || st == null -> openApp()
                st.qqPlaying -> vm.stopQqLoop()
                st.clipBusy || st.recording -> {}
                st.qqPendingName == null -> android.widget.Toast.makeText(applicationContext, tr("还没有录音，先按住录一句"), android.widget.Toast.LENGTH_SHORT).show()
                else -> vm.clipPlay(st.liveMode.coerceAtMost(1))
            }
            h.postDelayed({ paintRec(vm()?.state?.value) }, 80); scheduleHide()
        }
    }
    private fun recButton() = TextView(this).apply {
        setTextColor(Color.WHITE); textSize = 14f * ps; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setPadding(sdp(12), sdp(12), sdp(12), sdp(12))
        var y0 = 0f; var active = false
        setOnTouchListener { v, e ->
            val vm = vm(); val st = vm?.state?.value
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelHide(); active = false; recCancel = false
                    when {
                        vm == null || st == null -> openApp()
                        st.clipBusy -> {}
                        !vm.hasMicPermission() -> { android.widget.Toast.makeText(applicationContext, tr("需要麦克风权限才能录音"), android.widget.Toast.LENGTH_SHORT).show(); openApp() }
                        else -> { y0 = e.rawY; active = true; v.parent?.requestDisallowInterceptTouchEvent(true)
                            runCatching { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }; vm.clipStart() }
                    }
                    h.postDelayed({ paintRec(vm()?.state?.value) }, 80)
                }
                MotionEvent.ACTION_MOVE -> if (active) { val c = y0 - e.rawY > dp(72); if (c != recCancel) { recCancel = c; paintRec(st) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (active && vm != null) {
                        val cur = st?.liveMode?.coerceAtMost(1) ?: 0
                        if (recCancel || e.actionMasked == MotionEvent.ACTION_CANCEL) vm.clipCancel() else vm.clipStop(cur, autoPlay = false)
                    }
                    active = false; recCancel = false
                    h.postDelayed({ paintRec(vm()?.state?.value) }, 80); scheduleHide()
                }
            }
            true
        }
    }

    private fun statText(): String {
        val am = getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val avail = mi.availMem / (1 shl 20); val total = mi.totalMem / (1 shl 20)
        val bat = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val ss = if (MicInjector.liveOn) MicInjector.sysStat() else null
        val cpu = ss?.cpu?.takeIf { it >= 0 }?.let { "%.0f%%".format(it) } ?: "—"
        val temp = ss?.temp?.takeIf { it > 0 }?.let { "%.0f℃".format(it) } ?: if (bat > 0) tr("电池%.0f℃").format(bat / 10f) else "—"
        val rss = ss?.rssMb?.takeIf { it > 0 }?.let { "${it}M" } ?: "—"
        // 一行显示：段内不断行（不换行空格），宽度不够时才在段与段之间换行
        val segs = mutableListOf("CPU $cpu", temp, tr("内存 %.1f/%.1fG").format(avail / 1024f, total / 1024f) + if (mi.lowMemory) " ⚠" else "")
        if (ss != null) { segs += tr("进程 {0}", rss); segs += tr("断流 {0}", ss.underruns) } else segs += tr("未开始变声")
        // 每段内部用不换行空格 + 词连接符（U+2060）粘住，只在段与段之间换行，避免「进/程624M」这种拆字
        return segs.joinToString("  ") { seg -> seg.replace(' ', '\u00A0').toList().joinToString("\u2060") }
    }

    private fun remove() {
        h.removeCallbacksAndMessages(null)
        // v2 3C：先置空搜索引用（窗口移除过程中触发的 focus listener 会安全 no-op），再移除窗口
        searchEdit = null; searchClear = null; searchFocused = false
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null; running = false
        LiveService.refresh(applicationContext)
    }
}
