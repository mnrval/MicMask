package com.taocrypt.micmask

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File

/**
 * 「延迟太高？」自检的采集（latency-help）：读芯片、温度、电量、内存、CPU、输出设备，再并上引擎已有的运行统计。
 * 阻塞约 0.6 s（CPU 占用要隔一段采两次），别在主线程调。每项读不到就留空，判断交给 [LatencyAdvisor]。
 */
object LatencyProbe {
    /** 最近一次自检（导出日志时附上） */
    @Volatile var lastText: String = ""
    @Volatile var lastAt: Long = 0L

    /** 运行状态由调用方给（档位设置、后端），其余从 MicInjector 的统计取 */
    fun collect(ctx: Context, tierSetting: Int, backend: String, npuVocFailed: Boolean = false): LatencySnapshot {
        val app = ctx.applicationContext
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        // CPU：先采一次，最后再采一次
        val cpu0 = sysCpu(); val proc0 = android.os.Process.getElapsedCpuTime(); val t0 = android.os.SystemClock.elapsedRealtime()

        val socModel = if (Build.VERSION.SDK_INT >= 31) runCatching { Build.SOC_MODEL }.getOrNull()?.takeIf { it.isNotBlank() && it != Build.UNKNOWN } else null
        val socMfr = if (Build.VERSION.SDK_INT >= 31) runCatching { Build.SOC_MANUFACTURER }.getOrNull()?.takeIf { it.isNotBlank() && it != Build.UNKNOWN } else null
        val thermal = if (Build.VERSION.SDK_INT >= 29) runCatching { pm.currentThermalStatus }.getOrDefault(-1) else -1
        val headroom = if (Build.VERSION.SDK_INT >= 30) runCatching { pm.getThermalHeadroom(10) }.getOrNull()?.takeIf { !it.isNaN() && it >= 0f } else null
        val batt = runCatching { app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val temp = batt?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE && it > 0 }?.let { it / 10f }
        val lvl = batt?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batt?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (lvl >= 0 && scale > 0) lvl * 100 / scale else null
        val plug = batt?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
        val charging = if (batt == null) null else plug > 0
        val (capR, curR) = freq()
        val mi = android.app.ActivityManager.MemoryInfo()
        val memOk = runCatching { am.getMemoryInfo(mi); true }.getOrDefault(false)
        val pss = runCatching { val d = android.os.Debug.MemoryInfo(); android.os.Debug.getMemoryInfo(d); d.totalPss / 1024L }.getOrNull()
        val out = output(app)

        val inj = com.taocrypt.micmask.inject.MicInjector
        val live = inj.liveOn && inj.perfRtf >= 0f
        // 2.1.4-alpha.1：注入进程（shell）读得到 CPU / SoC 传感器，App 读不到；只在实时变声时取
        val cpuTemp = if (inj.liveOn) runCatching { inj.sysStat()?.temp }.getOrNull()?.takeIf { it > 0f && it < 150f } else null

        Thread.sleep(500)
        val cpu1 = sysCpu(); val proc1 = android.os.Process.getElapsedCpuTime(); val t1 = android.os.SystemClock.elapsedRealtime()
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val procPct = if (t1 > t0) ((proc1 - proc0) * 100f / ((t1 - t0) * cores)).coerceIn(0f, 100f) else null
        val sysPct = if (cpu0 != null && cpu1 != null && cpu1.first > cpu0.first) ((cpu1.second - cpu0.second) * 100f / (cpu1.first - cpu0.first)).coerceIn(0f, 100f) else null

        return LatencySnapshot(
            socManufacturer = socMfr, socModel = socModel, hardware = Build.HARDWARE, board = Build.BOARD,
            thermalStatus = thermal, thermalHeadroom = headroom, cpuTempC = cpuTemp, batteryTempC = temp, freqCapRatio = capR, freqCurRatio = curR,
            batteryPct = pct, charging = charging, powerSave = runCatching { pm.isPowerSaveMode }.getOrNull(),
            ignoringBatteryOpt = runCatching { pm.isIgnoringBatteryOptimizations(app.packageName) }.getOrNull(),
            availMemMb = if (memOk) mi.availMem shr 20 else null, totalMemMb = if (memOk) mi.totalMem shr 20 else null,
            lowMemory = if (memOk) mi.lowMemory else null, memThresholdMb = if (memOk) mi.threshold shr 20 else null, procPssMb = pss,
            procCpuPct = procPct, sysCpuPct = sysPct,
            live = live, tierSetting = tierSetting, blockMs = inj.perfBlk.toInt(), backend = backend,
            rtf = if (live) inj.perfRtf else null, latencyMs = if (live) inj.perfEst else null,
            recentDrops = inj.latStats.recentDrops(System.currentTimeMillis()), output = out,
            fg = inj.latStats.phase(true), bg = inj.latStats.phase(false),
            slowApp = if (inj.liveOn) inj.slowApp else null,
            npuVocFailed = npuVocFailed && live,
        )
    }

    /** /proc/stat 第一行：总 jiffies 与非空闲 jiffies；多数机型 App 读不到（SELinux），读不到为 null */
    private fun sysCpu(): Pair<Long, Long>? = runCatching {
        val p = File("/proc/stat").bufferedReader().use { it.readLine() }.trim().split(Regex("\\s+"))
        if (p.firstOrNull() != "cpu") return null
        val v = p.drop(1).mapNotNull { it.toLongOrNull() }
        if (v.size < 4) return null
        val total = v.sum(); val idle = v[3] + (v.getOrNull(4) ?: 0L)
        total to (total - idle)
    }.getOrNull()

    /** 大核 scaling_max_freq ÷ cpuinfo_max_freq 的最小值、scaling_cur_freq ÷ cpuinfo_max_freq 的平均值；读不到为 null */
    private fun freq(): Pair<Float?, Float?> = runCatching {
        val big = runCatching { CpuPin.bigCores() }.getOrDefault(emptyList()).ifEmpty { (0 until Runtime.getRuntime().availableProcessors()).toList() }
        fun rd(c: Int, n: String) = runCatching { File("/sys/devices/system/cpu/cpu$c/cpufreq/$n").readText().trim().toLongOrNull() }.getOrNull()
        val caps = ArrayList<Float>(); val curs = ArrayList<Float>()
        big.forEach { c ->
            val hw = rd(c, "cpuinfo_max_freq") ?: return@forEach
            if (hw <= 0) return@forEach
            rd(c, "scaling_max_freq")?.let { caps += it.toFloat() / hw }
            rd(c, "scaling_cur_freq")?.let { curs += it.toFloat() / hw }
        }
        (caps.minOrNull()) to (if (curs.isEmpty()) null else curs.average().toFloat())
    }.getOrDefault(null to null)

    private fun output(ctx: Context): LatOutput = runCatching {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.toSet()
        val bleTypes = if (Build.VERSION.SDK_INT >= 31) setOf(AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER) else emptySet()
        @Suppress("DEPRECATION")
        val sco = am.isBluetoothScoOn || (Build.VERSION.SDK_INT >= 31 && am.communicationDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        when {
            sco -> LatOutput.BT_SCO
            outs.any { it in bleTypes } -> LatOutput.BT_LE
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP in outs -> LatOutput.BT_A2DP
            AudioDeviceInfo.TYPE_WIRED_HEADSET in outs || AudioDeviceInfo.TYPE_WIRED_HEADPHONES in outs -> LatOutput.WIRED
            AudioDeviceInfo.TYPE_USB_HEADSET in outs || AudioDeviceInfo.TYPE_USB_DEVICE in outs -> LatOutput.USB
            else -> LatOutput.SPEAKER
        }
    }.getOrDefault(LatOutput.UNKNOWN)

    /** 采集 + 判断 + 记日志，供界面调用（阻塞） */
    fun run(ctx: Context, tierSetting: Int, backend: String, npuVocFailed: Boolean = false): Pair<LatencySnapshot, LatencyReport> {
        val s = collect(ctx, tierSetting, backend, npuVocFailed)
        val r = LatencyAdvisor.evaluate(s)
        val line = LatencyAdvisor.logLine(s, r)
        lastText = line; lastAt = System.currentTimeMillis()
        L.i("延迟自检：$line")
        return s to r
    }

    /** 导出日志附带的文本（没做过自检时只给前后台统计） */
    fun exportText(): String {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val stats = "前台=${LatencyAdvisor.phase(inj.latStats.phase(true))} 后台=${LatencyAdvisor.phase(inj.latStats.phase(false))}"
        val t = if (lastAt > 0) java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(lastAt)) else ""
        return (if (lastText.isNotEmpty()) "最近一次延迟自检（$t）：$lastText\n" else "最近一次延迟自检：未做\n") + "本次 / 上次变声延迟统计：$stats"
    }
}

/** App 是否有界面在前台（Log.init 里注册的 ActivityLifecycleCallbacks 维护）；延迟统计按它分前后台 */
object AppFg {
    @Volatile var fg: Boolean = false
}
