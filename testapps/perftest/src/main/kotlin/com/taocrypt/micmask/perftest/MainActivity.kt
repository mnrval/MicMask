package com.taocrypt.micmask.perftest

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.system.Os
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import java.io.File

/**
 * 测试流程：
 * 1. 「从 MicMask 复制模型」：用 Shizuku 把正式版已经交给 shell 的模型（/data/local/tmp/micmask-models）拷到本 App 目录；
 *    没装正式版 / 没用过 AI 变声时，用「选择模型文件」自己挑 .onnx（可多选）。
 * 2. 「App 进程测试」「shell 进程测试」各跑一遍 CPU / GPU / NPU。
 * 3. 「复制日志」发给开发者。
 * perftest-1.1：顶部固定状态栏（空闲 / 进行中：<测试项> · 已用 mm:ss · 第 n/m 项 / 已完成 / 失败：<原因>，颜色区分，每秒刷新）；
 *   运行中禁用会冲突的按钮；完成或失败弹 Toast，App 在后台时再发一条本地通知（Android 13+ 需通知权限，拒绝则只 Toast）。测试逻辑不变。
 * perftest-1.0（原 qnntest-9c）：模块 / 目录 / 包名改为 perftest（testapps/perftest，com.taocrypt.micmask.perftest），版本号重新起；
 *   下面的 qnntest-N 是历史测试轮次，按钮里的「qnntest-N」也只是测试项名。
 * qnntest-9c：顶部两按钮文字精简为「导出日志」「复制日志」；按钮滚动区约占 3/5 高度、日志区约 2/5（9b 日志区的 2/3）。
 * qnntest-9b：「导出日志」「复制日志」固定在顶部一行；新增「1''. 导入模型压缩包（zip）」流式解压到模型目录。
 * qnntest-9：「11」「12」天玑 NPU 走 LiteRT CompiledModel + MediaTek NeuroPilot。用 1' 导入成对的 <名>.onnx、<名>.tflite、<名>.onnx.inputs。
 * qnntest-4：「4. qnntest-4 App 进程」只测 dec_rewrite.py 的产物（*_dec_*、*_synth_rw）和 hubert_f32_static，
 *    档位 CPU / NPU fp16 / NPU fp16 整图 / NPU fp16 整图+上下文缓存。模型旁的 <模型>.onnx.inputs 一起导入。
 */
class MainActivity : Activity() {
    private lateinit var log: TextView
    private val sb = StringBuilder()
    private val all = java.util.Collections.synchronizedList(ArrayList<String>())
    private val modelDir by lazy { File(getExternalFilesDir(null), "models").also { it.mkdirs() } }
    private val libDir by lazy { applicationInfo.nativeLibraryDir }
    private val adsp by lazy { "$libDir;/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp" }
    @Volatile private var busy = false
    @Volatile private var stopReq = false             // perftest-1.2：「停止」
    @Volatile private var curProc: Process? = null    // 当前 shell 子进程（「停止」/ 超时时杀掉）

    // ---------- perftest-1.1：状态栏 / 完成提示 ----------
    private lateinit var status: TextView
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var runName = ""
    @Volatile private var runT0 = 0L
    @Volatile private var runProg = ""
    @Volatile private var runShizuku = false          // 本次任务用到 Shizuku（Shizuku Binder 死亡时记为失败）
    private val runFails = java.util.Collections.synchronizedList(ArrayList<String>())
    private val busyBtns = ArrayList<Button>()       // 运行中禁用的按钮（除「复制日志」外全部）
    private var pendingName = ""                     // 最近点的按钮文字，作为测试项名
    @Volatile private var visible = false
    private val tick = object : Runnable {
        override fun run() { if (busy) { renderRunning(); ui.postDelayed(this, 1000) } }
    }
    private val shizukuDead = Shizuku.OnBinderDeadListener { if (busy && runShizuku) noteFail("Shizuku 断开（Binder 死亡）") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // QNN HTP 的 skel 库在 App 的 lib 目录里，DSP 侧按 ADSP_LIBRARY_PATH 找
        runCatching { Os.setenv("ADSP_LIBRARY_PATH", adsp, true) }
        // qnntest-9b：竖屏上 16 个按钮把底部的「导出日志」挤出屏幕（按钮直接放在不滚动的纵向 LinearLayout 里，日志区再占剩余高度）。
        // 现在：顶部固定一行「导出日志 | 复制日志」（WRAP_CONTENT，不参与权重分配，小屏也不会被挤掉），
        // qnntest-9c：其余按钮放进可滚动区（weight 3，约 3/5 高度），下面日志区（weight 2，约 2/5 高度，为 9b 的 2/3）。
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 48, 24, 24) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun mk(t: String, f: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener {
            if (busy && busyBtns.any { b -> b === it }) { Toast.makeText(this@MainActivity, "已有测试在进行中：$runName", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            pendingName = t; f()
        } }
        fun btn(t: String, f: () -> Unit) = mk(t, f).also { list.addView(it); busyBtns.add(it) }
        fun topBtn(t: String, f: () -> Unit) = mk(t, f).also { top.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        topBtn("导出日志") { exportLogs() }.also { busyBtns.add(it) }
        topBtn("停止") { requestStop() }
        topBtn("复制日志") {
            // 剪贴板走 Binder，单次约 1 MB 上限：太长时只留最后 800k 字（完整内容用「导出日志」）
            val t = synchronized(sb) { sb.toString() }.let { if (it.length > 800_000) "（前面已截断，完整日志请用「导出日志」）\n" + it.takeLast(800_000) else it }
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("qnn", t))
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
        }
        btn("1. 从 MicMask 复制模型（需 Shizuku）") { copyFromMicMask() }
        btn("1'. 选择模型文件（.onnx，可多选）") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }, 1)
        }
        btn("1''. 导入模型压缩包（zip，解压到模型目录）") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 3)
        }
        btn("2. App 进程测试（CPU / GPU / NPU）") { appTest() }
        btn("3. shell 进程测试（需 Shizuku）") { shellTest() }
        btn("4. qnntest-4：声码器/hubert fp16（App 进程）") { appTest({ tasks4() }, 600_000L, true) }
        btn("5. qnntest-4：同上（shell 进程，需 Shizuku）") { shellTest({ tasks4() }, true) }
        btn("6a. 导入 QNN 包（zip，按需下载的模拟）") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 2)
        }
        btn("6. qnntest-6：外置 QNN（App 进程）") { appTest({ tasks6() }, 600_000L, true, q6 = true) }
        btn("7. qnntest-6：外置 QNN（shell 进程，需 Shizuku）") { shellTest6() }
        btn("8. qnntest-7：NNAPI + GPU（App 进程）") { appTest({ tasks7() }, 600_000L, true) }
        btn("9. qnntest-7：NNAPI + GPU（shell 进程，需 Shizuku）") { shellTest({ tasks7() }, true) }
        btn("10. qnntest-8：档位压测 0.3 / 0.25 / 0.2 s（shell 进程，需 Shizuku，约 4 分钟）") { tierStress() }
        btn("11. qnntest-9：天玑 NPU · LiteRT（App 进程）") { appTest({ tasks9() }, 900_000L, q9 = true) }
        btn("12. qnntest-9：同上（shell 进程，需 Shizuku）") { shellTest9() }
        log = TextView(this).apply { textSize = 11f; setTextIsSelectable(true) }
        status = TextView(this).apply { textSize = 13f; setPadding(16, 10, 16, 10); maxLines = 3; setTextColor(0xFFFFFFFF.toInt()) }
        root.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // perftest-1.1：状态栏紧跟顶部按钮行，不在滚动区里
        root.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 8; bottomMargin = 8 })
        setStatus("空闲", COLOR_IDLE)
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 3f))
        root.addView(ScrollView(this).apply { addView(log) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 2f))
        setContentView(root)
        out("${Probe.VERSION}（perftest-1.0 = 原 qnntest-9c；1.1 加状态栏 / 完成提示；1.2 加「停止」和 shell 单项超时；1.3 修卡死后界面无响应、可导出上次日志）· 模型目录：$modelDir（现有 ${(models() + tflites()).joinToString { it.name }.ifEmpty { "无" }}）")
        out("提示：测试时保持亮屏、App 在前台；整个过程约 1–3 分钟。")
        if (runMarker.isFile) {
            val what = runCatching { runMarker.readLines().firstOrNull() }.getOrNull() ?: "?"
            out("⚠ 上次「$what」没有正常结束（App 被强停或卡死）。它的完整输出已保留，直接点「导出日志」就会带上（last-run.log / shell-raw/）。")
            runCatching { runLogFile.copyTo(prevLogFile, true); runMarker.delete() }
            runOnUiThread { setStatus("上次「$what」未正常结束：请点「导出日志」发给开发者", COLOR_FAIL) }
        }
        runCatching { Shizuku.addBinderDeadListener(shizukuDead) }
        // Android 13+：通知要运行时权限；拒绝也没关系，结束时只弹 Toast
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            runCatching { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED)
            out("未授予通知权限：测试结束时只弹 Toast（App 在后台时不发通知），不影响测试。")
    }

    override fun onStart() { super.onStart(); visible = true }
    override fun onStop() { visible = false; super.onStop() }
    override fun onDestroy() { runCatching { Shizuku.removeBinderDeadListener(shizukuDead) }; ui.removeCallbacks(tick); super.onDestroy() }

    private fun mmss(ms: Long): String { val s = ms / 1000; return "%02d:%02d".format(s / 60, s % 60) }
    private fun setStatus(t: String, color: Int) { status.text = t; status.setBackgroundColor(color) }
    private fun renderRunning() {
        if (!busy) return
        setStatus("进行中：$runName · 已用 ${mmss(System.currentTimeMillis() - runT0)}" + (runProg.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""), COLOR_RUN)
    }
    /** 运行中进度（第 n/m 项、百分比等），下一秒刷新时显示；也立即刷一次 */
    private fun prog(p: String) { runProg = p; ui.post { renderRunning() } }
    private fun prog(i: Int, n: Int) = prog("第 $i/$n 项")
    /** 记一处失败（超时 / 进程死亡 / shell 异常退出 / 导入失败…）；任务照常跑完，结束时状态显示「失败」 */
    private fun noteFail(reason: String) { runFails.add(reason) }
    private fun setButtonsEnabled(e: Boolean) = busyBtns.forEach { it.isEnabled = e; it.alpha = if (e) 1f else 0.5f }

    private fun finishRun(name: String, elapsed: Long, err: Throwable?, fails: List<String>) = runOnUiThread {
        busy = false
        ui.removeCallbacks(tick)
        setButtonsEnabled(true)
        val ok = err == null && fails.isEmpty()
        val msg = if (stopReq && err == null) "已停止：$name · 用时 ${mmss(elapsed)}" + (if (fails.isNotEmpty()) " · ${fails.first()}" else "") else if (ok) "已完成：$name · 用时 ${mmss(elapsed)}" else {
            val why = err?.let { "异常 ${it.javaClass.simpleName}${it.message?.let { m -> "：" + m.take(80) } ?: ""}" }
                ?: (fails.first() + if (fails.size > 1) "（共 ${fails.size} 处）" else "")
            "失败：$why · $name · 用时 ${mmss(elapsed)}"
        }
        setStatus(msg, if (ok) COLOR_DONE else COLOR_FAIL)
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (!visible) notifyDone(if (ok) "测试完成" else "测试失败", msg, ok)
    }

    /** App 在后台时的完成通知；没有权限（Android 13+ 拒绝）或发送失败就算了，已有 Toast */
    private fun notifyDone(title: String, text: String, ok: Boolean) = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return@runCatching
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(NOTIFY_CH, "测试完成提示", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = packageManager.getLaunchIntentForPackage(packageName) ?: Intent(this, MainActivity::class.java)
        val pi = android.app.PendingIntent.getActivity(this, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(this, NOTIFY_CH)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle("MicMask 性能测试 · $title").setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true).build()
        nm.notify(1, n)
    }

    companion object {
        private const val REQ_NOTIFY = 9
        const val LOG_VIEW_CHARS = 60_000
        const val SH_UI_LINES = 400          // 单个 shell 子进程最多转发到界面 / 日志的行数，超出只写 shell-raw 文件
        const val SH_RAW_MAX = 20_000_000L   // 单个 shell-raw 文件上限 20 MB
        const val RC_TIMEOUT = -1001
        const val RC_STOPPED = -1002
        /** 12（shell · LiteRT）单项超时：header 60 s；NPU 档首次编译约 4 s、20 次推理约 2 s，给 180 s；CPU 档 20 次约 6–8 s，给 120 s */
        fun shellTimeout9(tier: String) = when { tier == "header" -> 60_000L; tier.contains("npu") -> 180_000L; else -> 120_000L }
        private const val NOTIFY_CH = "perftest_done"
        private const val COLOR_IDLE = 0xFF616161.toInt()   // 灰
        private const val COLOR_RUN = 0xFF1565C0.toInt()    // 蓝：进行中
        private const val COLOR_DONE = 0xFF2E7D32.toInt()   // 绿：已完成
        private const val COLOR_FAIL = 0xFFC62828.toInt()   // 红：失败
    }

    /**
     * perftest-1.3：1.2 真机上 12 卡在 4/13 后整个 App 点不动（连「停止」「导出」都不响应）。推断：shell 子进程刷出大量输出，
     * 每行一次 runOnUiThread + 整段 log.text = sb（越来越长）把主线程占满。现在：
     *  - 输出先进 sb（加锁）并实时写 run.log（App 被强停后，下次打开「导出日志」仍能带上上次的完整输出）；
     *  - 界面每 300 ms 最多刷新一次，只显示最后 LOG_VIEW_CHARS 字。
     */
    private fun out(s: String) {
        all.add(s)
        synchronized(sb) { sb.append(s).append('\n') }
        runCatching { synchronized(runLogLock) { runLog?.apply { write(s); write("\n"); flush() } } }
        if (!uiDirty) { uiDirty = true; ui.postDelayed(flushUi, 300) }
    }
    @Volatile private var uiDirty = false
    private val flushUi = Runnable {
        uiDirty = false
        val t = synchronized(sb) { if (sb.length > LOG_VIEW_CHARS) "（界面只显示最后 ${LOG_VIEW_CHARS / 1000}k 字，完整内容见「导出日志」）\n" + sb.substring(sb.length - LOG_VIEW_CHARS) else sb.toString() }
        log.text = t
    }
    private val runLogLock = Any()
    private var runLog: java.io.Writer? = null
    private val runLogFile by lazy { File(filesDir, "run.log") }
    private val prevLogFile by lazy { File(filesDir, "run-prev.log") }
    private val runMarker by lazy { File(filesDir, "run.running") }
    private val shellRawDir by lazy { File(filesDir, "shell-raw") }
    private fun models() = Probe.MODEL_NAMES.map { File(modelDir, it) }.filter { it.isFile } +
        (modelDir.listFiles()?.filter { it.isFile && it.name.endsWith(".onnx") && it.name !in Probe.MODEL_NAMES } ?: emptyList())
    private fun tflites() = modelDir.listFiles()?.filter { it.isFile && it.name.endsWith(".tflite") }.orEmpty()

    /** 所有长操作（测试、导入、导出）都走这里：同一时间只跑一个；状态栏显示进行中 / 已完成 / 失败（perftest-1.1） */
    private fun bg(name: String = pendingName, shizuku: Boolean = false, f: () -> Unit) {
        if (busy) { Toast.makeText(this, "已有测试在进行中：$runName", Toast.LENGTH_SHORT).show(); return }
        busy = true
        val nm = name.ifEmpty { "任务" }
        runName = nm; runT0 = System.currentTimeMillis(); runProg = ""; runShizuku = shizuku; runFails.clear(); stopReq = false
        setButtonsEnabled(false); ui.removeCallbacks(tick); ui.post(tick)
        if (!nm.startsWith("导出")) runCatching {
            synchronized(runLogLock) {
                runLog?.close()
                if (runLogFile.isFile && runLogFile.length() > 0) runLogFile.copyTo(prevLogFile, true)
                runLog = java.io.OutputStreamWriter(java.io.FileOutputStream(runLogFile, false), Charsets.UTF_8)
            }
            if (!nm.startsWith("导出")) shellRawDir.listFiles()?.forEach { it.delete() }
            runMarker.writeText("$nm\n${System.currentTimeMillis()}")
            out("== 开始：$nm · ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())} ==")
        }
        Thread {
            var err: Throwable? = null
            try { f() } catch (t: Throwable) { err = t; out("异常：$t") } finally {
                val el = System.currentTimeMillis() - runT0
                val fails = synchronized(runFails) { runFails.toList() }
                runCatching { runMarker.delete() }
                finishRun(nm, el, err, fails)   // 在主线程里清 busy，避免新任务的状态被上一个的结束回调覆盖
            }
        }.start()
    }

    private fun shizukuOk(): Boolean {
        val ok = runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (!ok) {
            out("Shizuku 未运行或未授权，正在申请…")
            if (busy) noteFail("Shizuku 未运行或未授权")
            else runOnUiThread { setStatus("失败：Shizuku 未运行或未授权 · ${pendingName.ifEmpty { "任务" }}（授权后再点一次）", COLOR_FAIL) }
            runCatching { if (Shizuku.pingBinder()) Shizuku.requestPermission(7) }
        }
        return ok
    }

    /** 以 shell 身份跑命令（newProcess 在 API 13 是私有的，反射调用），逐行回调 */
    private fun newShProc(cmd: String): Process {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        return m.invoke(null, arrayOf("sh", "-c", "$cmd 2>&1"), null, null) as Process
    }

    /**
     * 以 shell 身份跑命令，逐行回调。perftest-1.2：timeoutMs > 0 时超时就杀掉（返回 RC_TIMEOUT）；点「停止」也会杀掉（返回 RC_STOPPED）。
     * 杀法：destroy() 外壳 sh，再 pkill 掉 shell 侧的 ShellProbe（app_process 是 sh 的子进程，destroy 不一定连带杀掉）。
     * 1.1 及以前没有超时：12 在某些机型上第 4/13 项（shell 进程第一次跑 NPU）卡住就一直等下去。
     */
    private fun sh(cmd: String, timeoutMs: Long = 0L, rawName: String? = null, line: (String) -> Unit): Int {
        if (stopReq) return RC_STOPPED
        // 1.3：shell 侧再套一层 toybox timeout（客户端的 Binder 调用万一也卡住，子进程照样会被杀）
        val wrapped = if (timeoutMs > 0) "if command -v timeout >/dev/null 2>&1; then timeout -s KILL ${timeoutMs / 1000 + 15} sh -c ${shq(cmd)}; else sh -c ${shq(cmd)}; fi" else cmd
        val p = newShProc(wrapped)
        curProc = p
        val raw = rawName?.let { n -> runCatching { shellRawDir.mkdirs(); File(shellRawDir, n).bufferedWriter() }.getOrNull() }
        val reader = Thread {
            var n = 0; var rawBytes = 0L; var last: String? = null; var rep = 0
            val tail = java.util.ArrayDeque<String>()
            fun emit(x: String) { if (n < SH_UI_LINES) line(x) else { tail.addLast(x); if (tail.size > 40) tail.removeFirst() }; n++ }
            runCatching { p.inputStream.bufferedReader().forEachLine { l ->
                if (raw != null && rawBytes < SH_RAW_MAX) runCatching { raw.write(l); raw.write("\n"); rawBytes += l.length + 1 }
                // 连续重复（只差数字）的行合并
                val key = l.replace(Regex("[0-9]+"), "#")
                if (key == last) { rep++; return@forEachLine }
                if (rep > 0) { emit("    （上一行重复 $rep 次）"); rep = 0 }
                last = key; emit(l)
                if (n == SH_UI_LINES) line("    …本项输出过多（>$SH_UI_LINES 行），其余只写入导出包 shell-raw/${rawName ?: "?"}")
            } }
            if (rep > 0) emit("    （上一行重复 $rep 次）")
            if (n > SH_UI_LINES) { line("    …省略 ${n - SH_UI_LINES - tail.size} 行，最后 ${tail.size} 行："); tail.forEach(line) }
            runCatching { raw?.close() }
        }.apply { isDaemon = true; start() }
        val t0 = System.currentTimeMillis()
        var rc: Int? = null
        while (rc == null) {
            if (runCatching { p.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)) { rc = runCatching { p.exitValue() }.getOrDefault(-1); break }
            if (stopReq) { killShell(p); rc = RC_STOPPED }
            else if (timeoutMs > 0 && System.currentTimeMillis() - t0 > timeoutMs) { killShell(p); rc = RC_TIMEOUT }
        }
        reader.join(3000)
        curProc = null
        return rc ?: -1
    }

    private fun shq(s: String) = "'" + s.replace("'", "'\\''") + "'"

    private fun killShell(p: Process) {
        runCatching { p.destroy() }
        runCatching { newShProc("pkill -9 -f 'com.taocrypt.micmask.perftest.ShellProbe'; true").waitFor(5, java.util.concurrent.TimeUnit.SECONDS) }
    }

    /** 「停止」：shell 测试立刻杀掉当前子进程并跳过剩余项；App 进程测试在当前项结束（或超时）后停 */
    private fun requestStop() {
        if (!busy) { Toast.makeText(this, "没有进行中的测试", Toast.LENGTH_SHORT).show(); return }
        stopReq = true
        out("== 已点「停止」：结束当前项，跳过剩余项 ==")
        prog("正在停止…")
        Thread { curProc?.let { killShell(it) } }.start()
    }

    private fun copyFromMicMask() {
        if (!shizukuOk()) return
        bg(shizuku = true) {
            out("从 ${Probe.MM_DIR} 复制模型…")
            val files = Probe.MODEL_NAMES.joinToString(" ") { "'${Probe.MM_DIR}/$it'" }
            sh("for f in $files; do [ -f \"\$f\" ] && cp \"\$f\" '$modelDir/' && echo \"已复制 \$(basename \$f)\"; done; ls -l '$modelDir'") { out(it) }
            val m = models()
            out(if (m.isEmpty()) "没找到模型：先在 MicMask 里开一次 AI 实时变声（会把模型交给 shell），或用「选择模型文件」" else "就绪：${m.joinToString { it.name }}")
        }
    }

    @Deprecated("simple test app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2 && resultCode == RESULT_OK && data?.data != null) { importPack(data.data!!); return }
        if (requestCode == 3 && resultCode == RESULT_OK && data?.data != null) { importModelZip(data.data!!); return }
        if (requestCode != 1 || resultCode != RESULT_OK || data == null) return
        val uris = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        fun nameOf(u: android.net.Uri) = runCatching { contentResolver.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow("_display_name")) else null } }.getOrNull()
        // perftest-1.2：多选里选了 zip 不再原样复制进模型目录（1.1 真机上残留了 355 MB 的 zip），只选一个 zip 时直接按「1''」解压
        val zips = uris.filter { nameOf(it)?.endsWith(".zip", true) == true }
        if (zips.size == 1 && uris.size == 1) { importModelZip(zips[0]); return }
        val files = uris - zips.toSet()
        if (zips.isNotEmpty()) out("跳过 ${zips.size} 个 zip（${zips.joinToString { nameOf(it) ?: "?" }}）：压缩包请用「1''. 导入模型压缩包」")
        if (files.isEmpty()) return
        bg("导入模型文件（${files.size} 个）") {
            files.forEachIndexed { i, u ->
                prog("第 ${i + 1}/${files.size} 个文件")
                val name = nameOf(u) ?: "model_${System.nanoTime()}.onnx"
                contentResolver.openInputStream(u)?.use { i -> File(modelDir, name).outputStream().use { i.copyTo(it) } }
                out("已导入 $name")
            }
        }
    }

    /**
     * qnntest-9b：模型压缩包导入。ZipInputStream 流式解压（不整体读入内存；store / deflate 都行），每个条目先写 <名>.part 再改名覆盖同名。
     * 只取文件名（去掉目录前缀，防 zip slip），跳过目录、__MACOSX/ 与以 . 开头的隐藏文件。日志打印每个文件名、大小、进度和完成后的模型目录清单。
     */
    private fun importModelZip(u: android.net.Uri) = bg("导入模型压缩包") {
        val q = runCatching { contentResolver.query(u, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) null else {
                val ni = c.getColumnIndex("_display_name"); val si = c.getColumnIndex("_size")
                (if (ni >= 0) c.getString(ni) else null) to (if (si >= 0 && !c.isNull(si)) c.getLong(si) else -1L)
            }
        } }.getOrNull()
        val zipName = q?.first ?: u.lastPathSegment ?: "?"
        val total = q?.second ?: -1L
        out("导入模型压缩包 $zipName（${if (total > 0) "%.1f MB".format(total / 1e6) else "大小未知"}）→ $modelDir")
        val ins0 = contentResolver.openInputStream(u) ?: run { out("打不开 $zipName"); noteFail("打不开 $zipName"); return@bg }
        var nread = 0L
        val counting = object : java.io.FilterInputStream(java.io.BufferedInputStream(ins0, 1 shl 20)) {
            override fun read(): Int = super.read().also { if (it >= 0) nread++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) nread += it }
            override fun skip(n: Long): Long = super.skip(n).also { if (it > 0) nread += it }
        }
        fun pct() = if (total > 0) " · 总进度 %.0f%%".format(nread * 100.0 / total) else " · 已读 %.1f MB".format(nread / 1e6)
        var n = 0; var bytes = 0L; val t0 = System.currentTimeMillis()
        try {
            java.util.zip.ZipInputStream(counting).use { z ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val e = z.nextEntry ?: break
                    val raw = e.name.replace('\\', '/')
                    val name = raw.substringAfterLast('/')
                    if (e.isDirectory || name.isEmpty()) continue
                    if (raw.startsWith("__MACOSX/") || raw.contains("/__MACOSX/") || name.startsWith(".") || name == "Thumbs.db") { out("  跳过 $raw"); continue }
                    val dst = File(modelDir, name); val tmp = File(modelDir, "$name.part")
                    val size = e.size
                    prog("第 ${n + 1} 个文件 $name${pct()}")
                    out("  解压 $name（${if (size >= 0) "%.1f MB".format(size / 1e6) else "大小未知"}）${if (dst.exists()) " · 覆盖同名" else ""}")
                    var w = 0L; var nextLog = 50_000_000L
                    tmp.outputStream().use { o ->
                        while (true) {
                            val k = z.read(buf); if (k < 0) break
                            o.write(buf, 0, k); w += k
                            if (w >= nextLog) { prog("第 ${n + 1} 个文件 $name${pct()}"); out("    $name " + "%.0f / %s MB".format(w / 1e6, if (size >= 0) "%.0f".format(size / 1e6) else "?") + pct()); nextLog += 50_000_000L }
                        }
                    }
                    if (size >= 0 && w != size) { tmp.delete(); throw java.io.IOException("$name 长度不符：写出 $w B，zip 记录 $size B") }
                    if (dst.exists()) dst.delete()
                    if (!tmp.renameTo(dst)) { tmp.copyTo(dst, true); tmp.delete() }
                    n++; bytes += w
                    out("    完成 $name $w B${pct()}")
                }
            }
            out("压缩包导入完成：$n 个文件，%.1f MB，用时 %.1f s".format(bytes / 1e6, (System.currentTimeMillis() - t0) / 1000.0))
        } catch (t: Throwable) {
            out("压缩包导入失败（已完成 $n 个文件）：$t")
            noteFail("压缩包导入失败：${t.javaClass.simpleName}${t.message?.let { ": " + it.take(60) } ?: ""}")
            modelDir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
        }
        out("模型目录 $modelDir：")
        modelDir.listFiles()?.sortedBy { it.name }?.forEach { out("  ${it.name}  ${it.length()} B") }
    }

    private fun tasks(): List<Pair<File?, String>> = listOf<Pair<File?, String>>(null to "header") +
        models().filter { !Probe.isQ4Model(it.name) }.flatMap { m -> Probe.TIERS.map { m to it.first } }

    /** qnntest-4：先测改写后的声码器（notail → 带尾巴 → 整合成器），再测未改写的对照和 hubert */
    private fun tasks4(): List<Pair<File?, String>> {
        val order = listOf("_dec_rw_notail", "_dec_rw.", "_synth_rw", "_dec_f32", "hubert_f32")
        val ms = models().filter { Probe.isQ4Model(it.name) }.sortedBy { m -> order.indexOfFirst { m.name.contains(it) }.let { if (it < 0) 99 else it } }
        if (ms.isEmpty()) { out("没有 qnntest-4 模型：用「选择模型文件」导入 *_dec_rw*.onnx（连同 .onnx.inputs）或 hubert_f32_static.onnx"); noteFail("没有可测模型") }
        return listOf<Pair<File?, String>>(null to "header") + ms.flatMap { m -> Probe.TIERS4.map { m to it.first } }
    }
    private fun tierName(t: String) = (Probe.TIERS + Probe.TIERS4 + Probe.TIERS6 + Probe.TIERS7 + Probe.TIERS9).first { it.first == t }.second

    /**
     * App 进程：每项起一次 :probe 进程，跟踪它写的日志文件。
     * qnntest-9 修正：崩溃判定改用 Binder 死亡通知（linkToDeath），不再轮询 /proc/<pid>。
     * 7c（realme RMX5060，Android 15）App 组全部「进程崩溃（无输出）」而 header 正常——读码推断是旧判定的误报：
     * 本 App 看不到 :probe 的 /proc/<pid>（hidepid / 进程不可 dump 时同 uid 也看不到），800 ms 后就判崩溃，
     * 而 header 在 800 ms 内跑完所以不受影响。现在每项都打印「/proc/<pid> 可见」用来真机核实；真崩溃时再读系统的
     * ApplicationExitInfo（原因、信号、native 崩溃的 tombstone 摘要）。
     */
    private fun appTest(list: (() -> List<Pair<File?, String>>)? = null, timeoutMs: Long = 180_000L, q4: Boolean = false, q6: Boolean = false, q9: Boolean = false) = bg {
        if (q6 && !File(appQnn, "libQnnHtp.so").isFile) { out("还没导入 QNN 包：先点「6a. 导入 QNN 包」"); noteFail("还没导入 QNN 包"); return@bg }
        val start = all.size
        val lst = list?.invoke() ?: tasks(); var idx = 0   // 1.1：任务列表在 bg 里取（缺模型时记入本次状态）
        for ((m, tier) in lst) {
            if (stopReq) break
            prog(++idx, lst.size)
            if (m != null) out("-- ${m.name} · ${tierName(tier)}")
            val f = File(cacheDir, "probe.log"); f.delete()
            val dead = java.util.concurrent.atomic.AtomicBoolean(false)
            val conn = object : android.content.ServiceConnection {
                override fun onServiceConnected(n: android.content.ComponentName?, b: android.os.IBinder?) {
                    runCatching { b?.linkToDeath({ dead.set(true) }, 0) }.onFailure { dead.set(true) }
                }
                override fun onServiceDisconnected(n: android.content.ComponentName?) { dead.set(true) }
            }
            // 每次用不同的 action，保证 onBind 都会被调用（同一 Intent 的 binder 会被缓存）
            val it = Intent(this, ProbeService::class.java).setAction("run${System.nanoTime()}").putExtra("log", f.path).putExtra("model", m?.path).putExtra("tier", tier)
                .putExtra("q6", q6).putExtra("q9", q9).putExtra("qnn", appQnn.path).putExtra("qnn_noprep", appQnnNoPrep.path)
            bindService(it, conn, BIND_AUTO_CREATE or BIND_IMPORTANT or BIND_ABOVE_CLIENT)
            var read = 0; var pid = 0; var done = false; var ended = false; val t0 = System.currentTimeMillis(); var deadSince = 0L
            fun drain() {
                val lines = if (f.exists()) f.readLines() else emptyList()
                for (l in lines.drop(read)) when {
                    l.startsWith("PID|") -> { pid = l.substring(4).toInt(); out("  [:probe] pid $pid · 界面进程看得到 /proc/$pid：${File("/proc/$pid").exists()}") }
                    l == "END" -> { done = true; ended = true }
                    else -> out(l)
                }
                read = lines.size
            }
            while (!done) {
                Thread.sleep(200)
                drain()
                if (!done && dead.get()) {
                    if (deadSince == 0L) deadSince = System.currentTimeMillis()
                    else if (System.currentTimeMillis() - deadSince > 600) {   // 给最后几行落盘的时间
                        drain()
                        if (!ended) {
                            out("  :probe 进程死亡（未写 END）")
                            noteFail(":probe 进程死亡（${m?.name ?: "header"}${if (m != null) " · " + tierName(tier) else ""}）")
                            exitReason(pid)
                            if (m != null) out("RESULT|${if (q9) m.name.removeSuffix(".tflite") else m.name}|$tier|CRASH")
                        }
                        done = true
                    }
                }
                if (!done && System.currentTimeMillis() - t0 > timeoutMs) {
                    out("  超时 ${timeoutMs / 1000}s"); noteFail("超时 ${timeoutMs / 1000}s（${m?.name ?: "header"}${if (m != null) " · " + tierName(tier) else ""}）"); if (m != null) out("RESULT|${if (q9) m.name.removeSuffix(".tflite") else m.name}|$tier|TIMEOUT"); done = true
                    if (pid != 0) runCatching { android.os.Process.killProcess(pid) }
                }
            }
            runCatching { unbindService(conn) }
            // 等上一项的 :probe 真正退出再开下一项，避免两个进程抢 CPU / 内存
            val w0 = System.currentTimeMillis()
            while (!dead.get() && System.currentTimeMillis() - w0 < 5000) Thread.sleep(100)
            if (!dead.get() && pid != 0) runCatching { android.os.Process.killProcess(pid) }
            Thread.sleep(300)
        }
        when {
            q9 -> Probe.summary9(all.drop(start), "App 进程")
            q4 -> Probe.summary4(all.drop(start))
            else -> Probe.summary(all.drop(start))
        }.forEach(::out)
    }

    /** 系统记录的进程退出原因（API 30+）；native 崩溃再从 tombstone 里抽可读字符串（信号、abort 信息、栈上的库名/函数名） */
    private fun exitReason(pid: Int) {
        if (android.os.Build.VERSION.SDK_INT < 30) { out("  （API < 30，读不到退出原因）"); return }
        runCatching {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val list = am.getHistoricalProcessExitReasons(packageName, pid, 1)
            val e = list.firstOrNull() ?: run { out("  系统没有 pid $pid 的退出记录"); return }
            out("  退出原因：reason=${e.reason} status=${e.status} importance=${e.importance} pss=${e.pss / 1024}MB rss=${e.rss / 1024}MB 描述=${e.description}")
            out("  （reason：4=CRASH(Java) 5=CRASH_NATIVE 6=ANR 3=LOW_MEMORY 2=SIGNALED 1=EXIT_SELF 13=OTHER 10=USER_REQUESTED）")
            e.traceInputStream?.use { ins ->
                val bytes = ins.readBytes()
                val strs = Regex("[\\x20-\\x7e]{6,}").findAll(String(bytes, Charsets.ISO_8859_1)).map { it.value }
                    .filter { s -> Regex("(?i)signal|SIG|abort|\\.so|Exception|Error|fault|backtrace|litert|onnx|neuron|apu").containsMatchIn(s) }.distinct().take(40).toList()
                out("  tombstone/trace 摘要（${bytes.size} B）：")
                strs.forEach { out("    $it") }
            }
        }.onFailure { out("  读退出原因失败：$it") }
    }

    // ---------------- qnntest-6 ----------------
    /** 包解压到外部目录（shell 能读）；App 进程从内部 files/qnn 加载（外部存储不可执行），shell 从 /data/local/tmp 加载 */
    private val packDir by lazy { File(getExternalFilesDir(null), "qnnpack") }
    private val appQnn by lazy { File(filesDir, "qnn") }
    private val appQnnNoPrep by lazy { File(filesDir, "qnn_noprep") }
    private val shQnn = "/data/local/tmp/micmask-qnn"
    private val shQnnNoPrep = "/data/local/tmp/micmask-qnn-noprep"

    private fun importPack(u: android.net.Uri) = bg("导入 QNN 包", shizuku = true) {
        packDir.deleteRecursively(); packDir.mkdirs()
        var n = 0L
        contentResolver.openInputStream(u)?.use { ins ->
            java.util.zip.ZipInputStream(ins).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = File(e.name).name
                    if (e.isDirectory || !name.endsWith(".so")) continue
                    File(packDir, name).outputStream().use { z.copyTo(it) }
                    n += File(packDir, name).length(); prog("已解压 %.1f MB".format(n / 1e6)); out("  解压 $name ${File(packDir, name).length() / 1024} KB")
                }
            }
        }
        for ((dir, noPrep) in listOf(appQnn to false, appQnnNoPrep to true)) {
            dir.deleteRecursively(); dir.mkdirs()
            packDir.listFiles()?.filter { !(noPrep && it.name == "libQnnHtpPrepare.so") }?.forEach { it.copyTo(File(dir, it.name), true) }
        }
        out("QNN 包已导入：共 %.1f MB → ${appQnn.path}（无编译器版 ${appQnnNoPrep.path}）".format(n / 1e6))
        if (Shizuku.pingBinder()) shellCopy()
    }

    private fun shellCopy(): Boolean {
        if (!shizukuOk()) return false
        sh("rm -rf $shQnn $shQnnNoPrep; mkdir -p $shQnn $shQnnNoPrep && cp '${packDir.path}'/*.so $shQnn/ && cp '${packDir.path}'/*.so $shQnnNoPrep/ && rm -f $shQnnNoPrep/libQnnHtpPrepare.so && chmod 755 $shQnn $shQnnNoPrep && chmod 644 $shQnn/*.so $shQnnNoPrep/*.so && echo \"shell 侧 QNN 目录就绪：\$(ls $shQnn | wc -l) 个库\"") { out(it) }
        return true
    }

    /** qnntest-7：hubert / rmvpe / 声码器 × CPU 与 WebGPU */
    private fun tasks7(): List<Pair<File?, String>> {
        val order = listOf("hubert_f32", "hubert_dyn8", "rmvpe", "_dec_rw_notail", "_dec_rw.", "atri48_stream_fp32")
        val ms = models().filter { m -> order.any { m.name.contains(it) } }.sortedBy { m -> order.indexOfFirst { m.name.contains(it) } }
        if (ms.isEmpty()) { out("没有模型：先点 1 从 MicMask 复制，或用 1' 导入 hubert_f32_static.onnx、*_dec_rw*.onnx"); noteFail("没有可测模型") }
        return listOf<Pair<File?, String>>(null to "header") + ms.flatMap { m -> Probe.TIERS7.map { m to it.first } }
    }

    private fun tasks6(): List<Pair<File?, String>> {
        val order = listOf("_dec_rw_notail", "atri48_dec_rw", "_dec_rw.")
        val ms = models().filter { m -> m.name.contains("_dec_rw") }.sortedBy { m -> order.indexOfFirst { m.name.contains(it) }.let { if (it < 0) 99 else it } }
        if (ms.isEmpty()) { out("没有声码器模型：用「选择模型文件」导入 qnntest-4 的 *_dec_rw*.onnx（连同 .onnx.inputs）"); noteFail("没有可测模型") }
        return listOf<Pair<File?, String>>(null to "header") + ms.flatMap { m -> Probe.TIERS6.map { m to it.first } }
    }

    private fun shellTest6() {
        if (!shizukuOk()) return
        if (!File(packDir, "libQnnHtp.so").isFile) { out("还没导入 QNN 包：先点「6a. 导入 QNN 包」"); setStatus("失败：还没导入 QNN 包 · $pendingName", COLOR_FAIL); return }
        bg(shizuku = true) {
            shellCopy()
            val start = all.size
            val apk = applicationInfo.sourceDir
            // LD_LIBRARY_PATH 只给 ORT 本体；QNN 库由 Probe.useQnnDir 从 /data/local/tmp 按绝对路径加载
            val base = "export LD_LIBRARY_PATH='$libDir'; export MICMASK_QNN_DIR='$shQnn'; export MICMASK_QNN_NOPREP='$shQnnNoPrep'; " +
                "CLASSPATH='$apk' app_process -Djava.class.path='$apk' -Djava.library.path='$libDir' /system/bin com.taocrypt.micmask.perftest.ShellProbe"
            val lst = tasks6(); var idx = 0
            for ((m, tier) in lst) {
                if (stopReq) break
                prog(++idx, lst.size)
                if (m != null) out("-- ${m.name} · ${tierName(tier)}（shell）")
                val rc = sh(if (m == null) "$base header" else "$base '${m.path}' $tier q6") { out(it) }
                if (rc != 0 && m != null) { out("  shell 进程异常退出 rc=$rc"); out("RESULT|${m.name}|$tier|CRASH"); noteFail("shell 进程异常退出 rc=$rc（${m.name} · ${tierName(tier)}）") }
            }
            Probe.summary4(all.drop(start)).forEach(::out)
        }
    }

    private fun shellTest(list: (() -> List<Pair<File?, String>>)? = null, q4: Boolean = false) {
        if (!shizukuOk()) return
        bg(shizuku = true) {
            val start = all.size
            val apk = applicationInfo.sourceDir
            val base = "export LD_LIBRARY_PATH='$libDir'; export ADSP_LIBRARY_PATH='$adsp'; " +
                "CLASSPATH='$apk' app_process -Djava.class.path='$apk' -Djava.library.path='$libDir' /system/bin com.taocrypt.micmask.perftest.ShellProbe"
            val lst = list?.invoke() ?: tasks(); var idx = 0   // 1.1：任务列表在 bg 里取（缺模型时记入本次状态）
            for ((m, tier) in lst) {
                if (stopReq) break
                prog(++idx, lst.size)
                if (m != null) out("-- ${m.name} · ${tierName(tier)}（shell）")
                val rc = sh(if (m == null) "$base header" else "$base '${m.path}' $tier") { out(it) }
                if (rc != 0 && m != null) { out("  shell 进程异常退出 rc=$rc"); out("RESULT|${m.name}|$tier|CRASH"); noteFail("shell 进程异常退出 rc=$rc（${m.name} · ${tierName(tier)}）") }
            }
            (if (q4) Probe.summary4(all.drop(start)) else Probe.summary(all.drop(start))).forEach(::out)
        }
    }

    // ---------------- qnntest-9 ----------------
    /**
     * 导出：本次界面里的全部输出（App / shell 两组、汇总行）+ 设备信息 + logcat 片段，打成 zip，经系统分享面板发出。
     *   log.txt       界面日志全文
     *   summary.txt   各组汇总与「汇总一行」、全部 RESULT 行
     *   device.txt    机型 / SoC / Android / ORT 与 LiteRT 版本 / App 原生库目录 / 联发科 vendor 库是否存在
     *   logcat-app.txt   本 App uid 的 logcat（含 :probe 进程，tag litert / tflite / onnxruntime 等）
     *   logcat-shell.txt Shizuku 在线时以 shell 身份抓的 logcat（含 shell 进程测试与系统 neuron / apusys / 崩溃行）
     */
    private fun exportLogs() = bg("导出日志") {
        val ts = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val dir = File(cacheDir, "export").also { d -> d.mkdirs(); d.listFiles()?.forEach { it.delete() } }
        val zf = File(dir, "perftest-${android.os.Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "_")}-$ts.zip")
        val text = synchronized(all) { all.joinToString("\n") }
        val lines = text.lines()
        val keys = Regex("(?i)litert|tflite|onnxruntime|neuron|apusys|apuware|mtk_nn|mvpu|qnntest|perftest|probe|DEBUG|tombstone|FATAL|lowmemory|libc")
        fun logcat(cmd: List<String>): String = runCatching {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val o = p.inputStream.bufferedReader().readLines().filter { keys.containsMatchIn(it) }.takeLast(20_000).joinToString("\n")
            p.waitFor(); o
        }.getOrElse { "抓取失败：$it" }
        val dev = buildString {
            appendLine("导出时间 $ts · ${Probe.VERSION} · 包 $packageName ${runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()}")
            appendLine("机型 ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}（${android.os.Build.DEVICE}）· Android ${android.os.Build.VERSION.RELEASE}（SDK ${android.os.Build.VERSION.SDK_INT}）· 指纹 ${android.os.Build.FINGERPRINT}")
            if (android.os.Build.VERSION.SDK_INT >= 31) appendLine("SoC ${android.os.Build.SOC_MANUFACTURER} ${android.os.Build.SOC_MODEL}")
            appendLine("hardware ${android.os.Build.HARDWARE} · board ${android.os.Build.BOARD} · ABI ${android.os.Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("ORT ${runCatching { ai.onnxruntime.OrtEnvironment.getEnvironment().version }.getOrElse { "?" }} · ${LiteRtProbe.VERSION_NAME}")
            appendLine("nativeLibraryDir $libDir：${File(libDir).list()?.sorted()?.joinToString() ?: "?"}")
            for (n in listOf("libneuronusdk_adapter.mtk.so", "libneuronusdk_adapter.9.mtk.so", "libneuron_adapter_mgvi.so", "libneuron_sys_util.mtk.so", "libapuwareutils_v2.mtk.so"))
                appendLine("  /vendor/lib64/$n 存在=${File("/vendor/lib64/$n").exists()}")
            appendLine("模型目录 $modelDir：" + (modelDir.listFiles()?.sortedBy { it.name }?.joinToString { "${it.name}(${it.length()})" } ?: "?"))
        }
        val summary = lines.filter { it.startsWith("==") || it.startsWith("qnntest-") || it.startsWith("perftest-") || it.contains("汇总") || it.startsWith("RESULT") || it.contains(" · ") && it.contains(": ") && !it.startsWith(" ") }.joinToString("\n")
        prog("抓 logcat")
        val appCat = logcat(listOf("logcat", "-d", "-v", "threadtime"))
        var shellCat = "Shizuku 未运行或未授权：没抓 shell 侧 logcat"
        if (runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)) {
            val b = StringBuilder()
            runCatching { sh("logcat -d -v threadtime | grep -i -E '${keys.pattern.removePrefix("(?i)")}' | tail -n 20000") { b.append(it).append('\n') } }
                .onFailure { b.append("抓取失败：$it") }
            shellCat = b.toString()
        }
        prog("打包 zip")
        java.util.zip.ZipOutputStream(zf.outputStream()).use { z ->
            fun put(n: String, t: String) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
            put("log.txt", text); put("summary.txt", summary); put("device.txt", dev); put("logcat-app.txt", appCat); put("logcat-shell.txt", shellCat)
            // 1.3：上一次运行的完整输出（App 卡死 / 被强停后重开也能导出）+ shell 子进程原始输出
            if (prevLogFile.isFile) runCatching { z.putNextEntry(java.util.zip.ZipEntry("last-run.log")); prevLogFile.inputStream().use { it.copyTo(z) }; z.closeEntry() }
            shellRawDir.listFiles()?.sortedBy { it.name }?.forEach { f -> runCatching { z.putNextEntry(java.util.zip.ZipEntry("shell-raw/${f.name}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() } }
        }
        out("已打包 ${zf.name}（%.1f KB）".format(zf.length() / 1024.0))
        val uri = android.net.Uri.parse("content://${ExportProvider.AUTHORITY}/${zf.name}")
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, zf.name)
            clipData = ClipData.newRawUri(zf.name, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runOnUiThread { startActivity(Intent.createChooser(send, "导出性能测试日志").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
    }

    /** 有 .tflite 的模型（按 声码器 notail → 带尾巴 → hubert 排）× 四档；缺 .onnx / .inputs 的在测试里报 */
    private fun tasks9(): List<Pair<File?, String>> {
        val order = listOf("_dec_rw_notail", "_dec_rw.", "hubert_f32")
        val ms = tflites().sortedBy { m -> order.indexOfFirst { m.name.contains(it) }.let { if (it < 0) 99 else it } }
        if (ms.isEmpty()) { out("没有 .tflite 模型：用 1' 导入 <名>.tflite + <名>.onnx + <名>.onnx.inputs（见测试说明）"); noteFail("没有 .tflite 模型") }
        ms.forEach { t ->
            val b = t.path.removeSuffix(".tflite")
            if (!File("$b.onnx").isFile || !File("$b.onnx.inputs").isFile) out("注意：${t.name} 缺少同名 .onnx 或 .onnx.inputs，SNR / ORT 档会失败")
        }
        return listOf<Pair<File?, String>>(null to "header") + ms.flatMap { m -> Probe.TIERS9.map { m to it.first } }
    }

    private fun shellTest9() {
        if (!shizukuOk()) return
        bg(shizuku = true) {
            val start = all.size
            val apk = applicationInfo.sourceDir
            val base = "export LD_LIBRARY_PATH='$libDir'; export MICMASK_LIBDIR='$libDir'; export MICMASK_LRTCACHE=/data/local/tmp/micmask-lrtcache; export TMPDIR=/data/local/tmp; " +
                "CLASSPATH='$apk' app_process -Djava.class.path='$apk' -Djava.library.path='$libDir' /system/bin com.taocrypt.micmask.perftest.ShellProbe"
            val lst = tasks9(); var idx = 0
            var npuHung = false   // 1.2：shell 进程里 NPU 超时一次后，其余 NPU 档直接跳过（同样会卡，省得每项再等 3 分钟）
            for ((m, tier) in lst) {
                if (stopReq) break
                prog(++idx, lst.size)
                val nm = m?.name?.removeSuffix(".tflite")
                if (m != null) out("-- ${m.name} · ${tierName(tier)}（shell）")
                if (m != null && npuHung && tier.contains("npu")) { out("  跳过：shell 进程里 NPU 前面已超时"); out("RESULT|$nm|$tier|SKIP"); continue }
                val to = shellTimeout9(tier)
                val t1 = System.currentTimeMillis()
                val rc = sh(if (m == null) "$base header q9" else "$base '${m.path}' $tier q9", to, "12-%02d-${nm ?: "header"}-$tier.txt".format(idx)) { out(it) }
                when {
                    rc == RC_STOPPED -> { out("  已停止（本项未完成）"); if (m != null) out("RESULT|$nm|$tier|STOP") }
                    rc == RC_TIMEOUT -> {
                        out("  超时：${to / 1000} s 无结果，已杀掉 shell 进程（上面最后一行就是卡住的位置）")
                        if (m != null) out("RESULT|$nm|$tier|TIMEOUT")
                        noteFail("超时 ${to / 1000} s（${m?.name ?: "header"} · ${tierName(tier)}，shell）")
                        if (tier.contains("npu")) npuHung = true
                    }
                    rc != 0 && m != null -> { out("  shell 进程异常退出 rc=$rc"); out("RESULT|$nm|$tier|CRASH"); noteFail("shell 进程异常退出 rc=$rc（${m.name} · ${tierName(tier)}）") }
                    else -> if (m != null) out("  （shell 本项用时 %.1f s）".format((System.currentTimeMillis() - t1) / 1000.0))
                }
            }
            Probe.summary9(all.drop(start), "shell 进程").forEach(::out)
        }
    }

    /** qnntest-8：解出 assets/tier 的随机权重合成器，缺特征模型就先从 MicMask 复制，然后在 shell 进程里按实时节拍压测三档 */
    private fun tierStress() {
        if (!shizukuOk()) return
        bg(shizuku = true) {
            val tierDir = File(getExternalFilesDir(null), "tier").also { it.mkdirs() }
            for (n in assets.list("tier").orEmpty()) {
                val dst = File(tierDir, n)
                if (!dst.isFile) assets.open("tier/$n").use { i -> dst.outputStream().use { i.copyTo(it) } }
            }
            if (!File(modelDir, "hubert_dyn8.onnx").isFile || !File(modelDir, "rmvpe_q8.onnx").isFile) {
                out("先从 ${Probe.MM_DIR} 复制特征模型…")
                sh("for f in hubert_dyn8.onnx rmvpe_q8.onnx; do [ -f '${Probe.MM_DIR}'/\$f ] && cp '${Probe.MM_DIR}'/\$f '$modelDir/' && echo 已复制 \$f; done") { out(it) }
            }
            out("开始压测：保持亮屏；中途可以切到别的 App 看后台表现，结束前别关 Shizuku。")
            val apk = applicationInfo.sourceDir
            val cmd = "export LD_LIBRARY_PATH='$libDir'; CLASSPATH='$apk' app_process -Djava.class.path='$apk' -Djava.library.path='$libDir' /system/bin " +
                "com.taocrypt.micmask.perftest.ShellProbe stress '$modelDir' '$tierDir' 60 4 3"
            val rc = sh(cmd) { out(it) }
            if (rc != 0) { out("shell 进程异常退出 rc=$rc"); noteFail("shell 进程异常退出 rc=$rc") }
            out("压测结束，点「复制日志」发给开发者。")
        }
    }
}
