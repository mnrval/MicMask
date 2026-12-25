package com.taocrypt.micmask

/**
 * 「延迟太高？」自检的判断规则（latency-help）。纯 Kotlin、不依赖 Android，便于 JVM 单测；
 * 采集见 LatencyProbe（Android），界面文案见 ui2/LatencyHelp.kt（这里只出枚举，不调 tr()）。
 *
 * 口径（用户实测，12-12～12-13 开 NPU 后）：骁龙 8 Gen 3 及以上、天玑 9400 及以上（MT6991 / MT6993，开 NPU）都可做到面板显示延迟 1000 ms 以内
 * （实测约 610–690 ms：vivo X100 8 Gen3 前台 610–646 ms；OnePlus MT6991 688 / 后台 666 ms；Xiaomi MT6993 682 / 后台 668 ms）；更低档的天玑与其他处理器可能更高。
 */
object LatencyRules {
    /** 实时率低于它而延迟高 → 算力够，延迟来自块长 / 缓冲，建议换更快档位 */
    const val RTF_BUFFER_BOUND = 0.7f
    /** 实时率达到它（或最近有丢块）→ 本机到极限，不要再调快档位 */
    const val RTF_LIMIT = 0.9f
    /** 型号未识别时，实时率达到它按「芯片可能不足」处理 */
    const val RTF_UNKNOWN_CHIP = 0.85f
    /** 状态行「流畅 / 偏慢」：实时率低于它且最近窗口内没有丢块才算流畅 */
    const val FLUENT_RTF_MAX = 0.85f
    /** 「最近丢块」统计窗口 */
    const val RECENT_WINDOW_MS = 30_000L
    /** 面板延迟目标（用户实测骁龙 8 Gen 3 及以上可达） */
    const val TARGET_LATENCY_MS = 1000L

    const val THERMAL_WARN = 1          // PowerManager.THERMAL_STATUS_LIGHT
    const val THERMAL_BAD = 3           // THERMAL_STATUS_SEVERE
    /** 2.1.4-alpha.1：系统温控达到它（MODERATE）就明确提示「发热降频」 */
    const val THERMAL_THROTTLE = 2
    /** PowerManager.getThermalHeadroom：1.0 = 到 SEVERE；0.9 以上算快要降频 */
    const val HEADROOM_WARN = 0.9f
    const val HEADROOM_BAD = 1.0f
    /** 注入进程读到的 CPU / SoC 传感器温度（推断阈值：骁龙 8 Gen 3 正常跑 87–89 °C 不降频，天玑 9300+ 100 °C 以上块耗时明显冲高） */
    const val CPU_TEMP_WARN = 95f
    const val BATT_TEMP_WARN = 38f
    const val BATT_TEMP_BAD = 42f
    /** 大核 scaling_max_freq ÷ cpuinfo_max_freq：低于它说明被温控 / 省电压了频率上限 */
    const val FREQ_CAP_WARN = 0.85f
    const val FREQ_CAP_BAD = 0.6f
    const val BATT_LOW_PCT = 20
    /** 系统可用内存 ÷ 总内存 */
    const val MEM_WARN = 0.25f
    const val MEM_BAD = 0.15f
    /** 系统整体 CPU 占用（/proc/stat，可读时） */
    const val SYS_CPU_WARN = 65f
    const val SYS_CPU_BAD = 85f
    /** 前后台对比：每边至少这么多个采样（状态轮询约 300 ms 一次 → 约 6 s） */
    const val PHASE_MIN_SAMPLES = 20
    /** 后台比前台延迟多出这么多 ms，或实时率高出这个比例且后台 ≥ RTF_BUFFER_BOUND，算「后台明显更差」 */
    const val BG_WORSE_MS = 150L
    const val BG_WORSE_RTF_RATIO = 1.2f
}

enum class LatLevel { OK, WARN, BAD, NA }

enum class ChipTier {
    /** 骁龙 8 Gen 3 及以上（SM8650 / SM8735 / SM8750 / SM8850 …） */
    SD8G3_PLUS,
    /** 低于骁龙 8 Gen 3 档次的骁龙 */
    SNAPDRAGON_LOWER,
    /** 天玑 9400 及以上（MT6991 / MT6993 …，开 NPU 实测与骁龙 8 Gen 3 同档；含平板型号 MT8799 = 天玑 9400+ 平板版） */
    MTK_9400_PLUS,
    /** 其他天玑 / 联发科 */
    MEDIATEK,
    /** 其他厂商（Exynos、Tensor、麒麟、紫光展锐…） */
    OTHER,
    UNKNOWN,
}

object ChipRule {
    private val SM = Regex("sm(\\d{4})")
    private val MT = Regex("mt\\d{4}")
    private val MT_NUM = Regex("mt(\\d{4})")
    /** board / hardware 代号 */
    private val HIGH_CODE = setOf("pineapple", "sun", "canoe")
    private val LOW_CODE = setOf("kalama", "taro", "lahaina", "kona", "msmnile", "sdm845", "cape", "ukee", "cliffs", "crow", "parrot",
        "volcano", "pitti", "lito", "holi", "blair", "yupik", "bengal", "trinket", "atoll", "sm6150", "sdm710", "khaje", "monaco", "niobe")
    /** fb1840（iQOO Pad5 Pro）：天玑 9400 档的平板编号（MT8799 = 天玑 9400+ 平板版），手机编号 MT6991–6999 之外单独列出 */
    private val MTK_9400_TABLET = setOf(8799)
    /** 8s Gen 3（SM8635）比 8 Gen 3 弱一档 */
    private val SM_EXCLUDE = setOf(8635)

    fun classify(socManufacturer: String?, socModel: String?, hardware: String?, board: String?): ChipTier {
        val parts = listOf(socModel, hardware, board).map { it.orEmpty().trim().lowercase() }
        val all = parts.joinToString(" ")
        SM.find(all)?.groupValues?.get(1)?.toIntOrNull()?.let { n ->
            return if (n >= 8650 && n !in SM_EXCLUDE && n < 9000) ChipTier.SD8G3_PLUS else ChipTier.SNAPDRAGON_LOWER
        }
        if (parts.any { it in HIGH_CODE }) return ChipTier.SD8G3_PLUS
        if (parts.any { it in LOW_CODE }) return ChipTier.SNAPDRAGON_LOWER
        val mfr = socManufacturer.orEmpty().lowercase()
        MT_NUM.find(all)?.groupValues?.get(1)?.toIntOrNull()?.let { n -> if (n in 6991..6999 || n in MTK_9400_TABLET) return ChipTier.MTK_9400_PLUS }
        if (MT.containsMatchIn(all) || mfr.contains("mediatek") || mfr == "mtk" || all.contains("mediatek")) return ChipTier.MEDIATEK
        if (listOf("exynos", "s5e", "tensor", "gs101", "gs201", "zuma", "kirin", "hi36", "unisoc", "spreadtrum", "ums", "samsung", "google", "hisilicon")
                .any { all.contains(it) || mfr.contains(it) }) return ChipTier.OTHER
        return ChipTier.UNKNOWN
    }

    /** 芯片是否是延迟偏高的主要限制：低于 8 Gen 3 档次 / 天玑 9400 以下等；未知型号按实时率 */
    fun limited(tier: ChipTier, rtf: Float?): Boolean = when (tier) {
        ChipTier.SD8G3_PLUS, ChipTier.MTK_9400_PLUS -> false
        ChipTier.UNKNOWN -> rtf != null && rtf >= LatencyRules.RTF_UNKNOWN_CHIP
        else -> true
    }
}

enum class LatOutput { WIRED, SPEAKER, BT_A2DP, BT_LE, BT_SCO, USB, UNKNOWN }

/** 一段时间（前台 / 后台）的平均延迟、实时率与丢块 / 断流增量 */
data class PhaseStats(val samples: Int, val latencyMs: Long, val rtf: Float, val drops: Long, val under: Long)

/** 一次自检采集到的数据；读不到的项为 null / -1 */
data class LatencySnapshot(
    val socManufacturer: String? = null,
    val socModel: String? = null,
    val hardware: String? = null,
    val board: String? = null,
    val thermalStatus: Int = -1,
    /** PowerManager.getThermalHeadroom(10)（Android 11+），读不到为 null */
    val thermalHeadroom: Float? = null,
    /** 注入进程读到的 CPU / SoC 温度（°C，实时变声时才有），读不到为 null */
    val cpuTempC: Float? = null,
    val batteryTempC: Float? = null,
    /** 大核 scaling_max_freq ÷ cpuinfo_max_freq 的最小值 */
    val freqCapRatio: Float? = null,
    /** 大核 scaling_cur_freq ÷ cpuinfo_max_freq 的平均值（随负载变化，只展示） */
    val freqCurRatio: Float? = null,
    val batteryPct: Int? = null,
    val charging: Boolean? = null,
    val powerSave: Boolean? = null,
    val ignoringBatteryOpt: Boolean? = null,
    val availMemMb: Long? = null,
    val totalMemMb: Long? = null,
    val lowMemory: Boolean? = null,
    val memThresholdMb: Long? = null,
    val procPssMb: Long? = null,
    /** 本 App 进程 CPU 占用（占全部核心的百分比） */
    val procCpuPct: Float? = null,
    /** 系统整体 CPU 占用（/proc/stat 可读时） */
    val sysCpuPct: Float? = null,
    val live: Boolean = false,
    /** 档位设置：0 自动 / 3 高级 0.25s / 1 标准 0.3s / 2 省电 0.5s */
    val tierSetting: Int = 0,
    val blockMs: Int = 0,
    val backend: String = "",
    val rtf: Float? = null,
    val latencyMs: Long? = null,
    val recentDrops: Long = 0,
    val output: LatOutput = LatOutput.UNKNOWN,
    val fg: PhaseStats? = null,
    val bg: PhaseStats? = null,
    /** 2.1.4-alpha.2：最近一次被判定「丢块多且大核被限频」的目标应用（注入服务的目标窗口小结），没有为 null */
    val slowApp: SlowAppInfo? = null,
    /** 延迟高反馈 12-21：声码器设为 NPU，但这次 NPU 声码器没用上（改用 NEON / ORT），见 [LatencyAdvisor.npuVocMissing] */
    val npuVocFailed: Boolean = false,
)

/** 注入服务状态字段 slow=包名,丢块率,大核MHz,频率比%,27版调度 解析结果 */
data class SlowAppInfo(val pkg: String, val dropPct: Int, val bigMhz: Int, val freqPct: Int, val sched27: Boolean) {
    companion object {
        fun parse(v: String?): SlowAppInfo? {
            val p = v?.takeIf { it.isNotBlank() }?.split(",") ?: return null
            if (p.size < 5 || p[0].isBlank()) return null
            return SlowAppInfo(p[0], p[1].toIntOrNull() ?: 0, p[2].toIntOrNull() ?: -1, p[3].toIntOrNull() ?: -1, p[4] == "1")
        }
    }
}

enum class LatItem { CHIP, THERMAL, POWER, MEMORY, CPU, RUNTIME, OUTPUT, BACKGROUND }

enum class LatReason {
    CHIP_HIGH, CHIP_MTK_HIGH, CHIP_LOWER, CHIP_OTHER, CHIP_UNKNOWN_OK, CHIP_UNKNOWN_SLOW, CHIP_UNKNOWN,
    THERMAL_OK, THERMAL_HOT, THERMAL_NA,
    POWER_OK, POWER_SAVE, BATTERY_LOW, BATTERY_OPT_ON,
    MEM_OK, MEM_LOW,
    CPU_OK, CPU_BUSY, CPU_PROC_ONLY,
    RT_NO_DATA, RT_BUFFER, RT_MARGIN, RT_LIMIT, RT_OK,
    OUT_BT, OUT_BT_SCO, OUT_OK,
    BG_NO_DATA, BG_SIMILAR, BG_WORSE,
}

enum class LatVerdict { NO_DATA, BUFFER_BOUND, MARGINAL, COMPUTE_BOUND }

enum class LatTip {
    /** 2.1.4-alpha.2：某个目标应用在前台录音时丢块多且大核被限频 */
    APP_THROTTLED,
    THROTTLED,
    /** 延迟高反馈 12-21：声码器设为 NPU 却没用上，先把声码器改「自动」并重新测速（比劝换手机更有用） */
    NPU_VOCODER,
    FASTER_TIER, CHIP_UPGRADE, USE_LINK, POWER_SAVE_OFF, COOL_DOWN, CHARGE, CLEAR_BG,
    BG_LOCK_RECENTS, BATTERY_OPT, BG_FLOAT, BG_GAME_QUALITY, LIGHT_VOICE, WIRED,
}

data class LatFinding(val item: LatItem, val level: LatLevel, val reasons: List<LatReason>)

data class LatencyReport(
    val chip: ChipTier,
    val verdict: LatVerdict,
    val findings: List<LatFinding>,
    /** 去重并按优先级排好的建议 */
    val tips: List<LatTip>,
    val bgWorse: Boolean,
    /** FASTER_TIER 建议的目标档位值（3 高级 / 1 标准），无为 -1 */
    val fasterTier: Int,
)

object LatencyAdvisor {
    private fun worst(vararg l: LatLevel): LatLevel = l.filter { it != LatLevel.NA }.maxByOrNull { it.ordinal } ?: LatLevel.NA

    fun verdict(s: LatencySnapshot): LatVerdict {
        val r = s.rtf ?: return LatVerdict.NO_DATA
        if (!s.live) return LatVerdict.NO_DATA
        return when {
            r >= LatencyRules.RTF_LIMIT || s.recentDrops > 0 -> LatVerdict.COMPUTE_BOUND
            r < LatencyRules.RTF_BUFFER_BOUND -> LatVerdict.BUFFER_BOUND
            else -> LatVerdict.MARGINAL
        }
    }

    /** 比当前档位更快的一档（自动 / 省电 → 标准 0.3s；标准 → 高级 0.25s；已是高级 → -1） */
    fun fasterTier(tierSetting: Int, blockMs: Int): Int = when {
        tierSetting == 3 -> -1
        tierSetting == 1 -> 3
        tierSetting == 2 -> 1
        // 自动：实际块长大于 300 ms（降到了省电）→ 标准；已是 300 → 高级；250 → 无
        blockMs in 1..250 -> -1
        blockMs in 251..300 -> 3
        else -> 1
    }

    /** 后台是否明显比前台差（两边都有足够采样才判断） */
    fun bgWorse(fg: PhaseStats?, bg: PhaseStats?): Boolean {
        if (fg == null || bg == null || fg.samples < LatencyRules.PHASE_MIN_SAMPLES || bg.samples < LatencyRules.PHASE_MIN_SAMPLES) return false
        if (bg.latencyMs - fg.latencyMs >= LatencyRules.BG_WORSE_MS) return true
        if (bg.rtf >= LatencyRules.RTF_BUFFER_BOUND && bg.rtf >= fg.rtf * LatencyRules.BG_WORSE_RTF_RATIO) return true
        // 丢块 / 断流频率：按每 100 个采样计
        val fr = (fg.drops + fg.under) * 100f / fg.samples
        val br = (bg.drops + bg.under) * 100f / bg.samples
        return br >= 1f && br >= fr * 2f
    }

    fun evaluate(s: LatencySnapshot): LatencyReport {
        val chip = ChipRule.classify(s.socManufacturer, s.socModel, s.hardware, s.board)
        val v = verdict(s)
        val rtf = if (v == LatVerdict.NO_DATA) null else s.rtf
        val chipLimited = ChipRule.limited(chip, rtf)
        val tips = LinkedHashSet<LatTip>()
        val f = ArrayList<LatFinding>()
        val high = v == LatVerdict.COMPUTE_BOUND

        // 芯片
        f += when (chip) {
            ChipTier.SD8G3_PLUS -> LatFinding(LatItem.CHIP, LatLevel.OK, listOf(LatReason.CHIP_HIGH))
            ChipTier.MTK_9400_PLUS -> LatFinding(LatItem.CHIP, LatLevel.OK, listOf(LatReason.CHIP_MTK_HIGH))
            ChipTier.SNAPDRAGON_LOWER -> LatFinding(LatItem.CHIP, if (high) LatLevel.BAD else LatLevel.WARN, listOf(LatReason.CHIP_LOWER))
            ChipTier.MEDIATEK, ChipTier.OTHER -> LatFinding(LatItem.CHIP, if (high) LatLevel.BAD else LatLevel.WARN, listOf(LatReason.CHIP_OTHER))
            ChipTier.UNKNOWN -> when {
                rtf == null -> LatFinding(LatItem.CHIP, LatLevel.NA, listOf(LatReason.CHIP_UNKNOWN))
                chipLimited -> LatFinding(LatItem.CHIP, if (high) LatLevel.BAD else LatLevel.WARN, listOf(LatReason.CHIP_UNKNOWN_SLOW))
                else -> LatFinding(LatItem.CHIP, LatLevel.OK, listOf(LatReason.CHIP_UNKNOWN_OK))
            }
        }

        // 运行状态
        val ft = fasterTier(s.tierSetting, s.blockMs)
        f += when (v) {
            LatVerdict.NO_DATA -> LatFinding(LatItem.RUNTIME, LatLevel.NA, listOf(LatReason.RT_NO_DATA))
            LatVerdict.BUFFER_BOUND -> LatFinding(LatItem.RUNTIME, if (ft >= 0) LatLevel.WARN else LatLevel.OK, listOf(if (ft >= 0) LatReason.RT_BUFFER else LatReason.RT_OK))
            LatVerdict.MARGINAL -> LatFinding(LatItem.RUNTIME, LatLevel.WARN, listOf(LatReason.RT_MARGIN))
            LatVerdict.COMPUTE_BOUND -> LatFinding(LatItem.RUNTIME, LatLevel.BAD, listOf(LatReason.RT_LIMIT))
        }

        // 温度
        val th = when {
            s.thermalStatus < 0 -> LatLevel.NA
            s.thermalStatus >= LatencyRules.THERMAL_BAD -> LatLevel.BAD
            s.thermalStatus >= LatencyRules.THERMAL_WARN -> LatLevel.WARN
            else -> LatLevel.OK
        }
        val bt = s.batteryTempC?.let { when { it >= LatencyRules.BATT_TEMP_BAD -> LatLevel.BAD; it >= LatencyRules.BATT_TEMP_WARN -> LatLevel.WARN; else -> LatLevel.OK } } ?: LatLevel.NA
        val cap = s.freqCapRatio?.let { when { it < LatencyRules.FREQ_CAP_BAD -> LatLevel.BAD; it < LatencyRules.FREQ_CAP_WARN -> LatLevel.WARN; else -> LatLevel.OK } } ?: LatLevel.NA
        val hr = s.thermalHeadroom?.takeIf { !it.isNaN() && it >= 0f }?.let { when { it >= LatencyRules.HEADROOM_BAD -> LatLevel.BAD; it >= LatencyRules.HEADROOM_WARN -> LatLevel.WARN; else -> LatLevel.OK } } ?: LatLevel.NA
        val ct = s.cpuTempC?.let { if (it >= LatencyRules.CPU_TEMP_WARN) LatLevel.WARN else LatLevel.OK } ?: LatLevel.NA
        val tl = worst(th, bt, cap, hr, ct)
        // 2.1.4-alpha.1：系统温控 ≥ 中等、温控余量 ≥ 0.9，或 CPU 传感器 ≥ 95 °C → 单独一条「发热降频」建议，排在最前
        val throttled = s.thermalStatus >= LatencyRules.THERMAL_THROTTLE || hr == LatLevel.WARN || hr == LatLevel.BAD || ct == LatLevel.WARN
        f += LatFinding(LatItem.THERMAL, tl, listOf(when (tl) { LatLevel.NA -> LatReason.THERMAL_NA; LatLevel.OK -> LatReason.THERMAL_OK; else -> LatReason.THERMAL_HOT }))

        // 电量 / 省电 / 电池优化
        val pr = ArrayList<LatReason>()
        var pl = if (s.powerSave == null && s.batteryPct == null && s.ignoringBatteryOpt == null) LatLevel.NA else LatLevel.OK
        if (s.powerSave == true) { pr += LatReason.POWER_SAVE; pl = LatLevel.BAD }
        if (s.batteryPct != null && s.batteryPct <= LatencyRules.BATT_LOW_PCT && s.charging != true) { pr += LatReason.BATTERY_LOW; pl = worst(pl, LatLevel.WARN) }
        if (s.ignoringBatteryOpt == false) { pr += LatReason.BATTERY_OPT_ON; pl = worst(pl, LatLevel.WARN) }
        if (pr.isEmpty()) pr += LatReason.POWER_OK
        f += LatFinding(LatItem.POWER, pl, pr)

        // 内存
        val ratio = if (s.availMemMb != null && s.totalMemMb != null && s.totalMemMb > 0) s.availMemMb.toFloat() / s.totalMemMb else null
        val ml = when {
            s.lowMemory == true || (ratio != null && ratio < LatencyRules.MEM_BAD) -> LatLevel.BAD
            ratio != null && ratio < LatencyRules.MEM_WARN -> LatLevel.WARN
            ratio == null -> LatLevel.NA
            else -> LatLevel.OK
        }
        f += LatFinding(LatItem.MEMORY, ml, listOf(if (ml == LatLevel.WARN || ml == LatLevel.BAD) LatReason.MEM_LOW else LatReason.MEM_OK))

        // CPU
        val cl = s.sysCpuPct?.let { when { it >= LatencyRules.SYS_CPU_BAD -> LatLevel.BAD; it >= LatencyRules.SYS_CPU_WARN -> LatLevel.WARN; else -> LatLevel.OK } }
            ?: if (s.procCpuPct != null) LatLevel.OK else LatLevel.NA
        f += LatFinding(LatItem.CPU, cl, listOf(when { s.sysCpuPct == null -> LatReason.CPU_PROC_ONLY; cl == LatLevel.OK -> LatReason.CPU_OK; else -> LatReason.CPU_BUSY }))

        // 输出设备
        val ol = when (s.output) { LatOutput.BT_A2DP, LatOutput.BT_LE, LatOutput.BT_SCO -> LatLevel.WARN; LatOutput.UNKNOWN -> LatLevel.NA; else -> LatLevel.OK }
        f += LatFinding(LatItem.OUTPUT, ol, listOf(when (s.output) { LatOutput.BT_SCO -> LatReason.OUT_BT_SCO; LatOutput.BT_A2DP, LatOutput.BT_LE -> LatReason.OUT_BT; else -> LatReason.OUT_OK }))

        // 前后台对比
        val enough = s.fg != null && s.bg != null && s.fg.samples >= LatencyRules.PHASE_MIN_SAMPLES && s.bg.samples >= LatencyRules.PHASE_MIN_SAMPLES
        val bw = bgWorse(s.fg, s.bg)
        f += LatFinding(LatItem.BACKGROUND, if (!enough) LatLevel.NA else if (bw) LatLevel.BAD else LatLevel.OK,
            listOf(if (!enough) LatReason.BG_NO_DATA else if (bw) LatReason.BG_WORSE else LatReason.BG_SIMILAR))

        // ---- 建议（去重、按优先级）
        val fasterOk = ft >= 0 && v == LatVerdict.BUFFER_BOUND
        if (s.slowApp != null) tips += LatTip.APP_THROTTLED
        if (throttled) tips += LatTip.THROTTLED
        // NPU 声码器没用上：先改声码器设置、重新测速；这时「换手机」往后放（不在最前）
        if (s.npuVocFailed) tips += LatTip.NPU_VOCODER
        if (high && chipLimited && !s.npuVocFailed) tips += LatTip.CHIP_UPGRADE           // 实时率接近 / 超过 1：换手机置顶
        if (fasterOk) tips += LatTip.FASTER_TIER
        if (chipLimited) tips += LatTip.CHIP_UPGRADE
        if (high || chipLimited || bw || (rtf != null && rtf >= LatencyRules.RTF_UNKNOWN_CHIP)) tips += LatTip.USE_LINK
        if (s.powerSave == true) tips += LatTip.POWER_SAVE_OFF
        if (tl == LatLevel.WARN || tl == LatLevel.BAD) tips += LatTip.COOL_DOWN
        if (LatReason.BATTERY_LOW in pr || (high && s.charging == false)) tips += LatTip.CHARGE
        if (ml == LatLevel.WARN || ml == LatLevel.BAD || cl == LatLevel.WARN || cl == LatLevel.BAD || high) tips += LatTip.CLEAR_BG
        if (bw) {
            tips += LatTip.BG_LOCK_RECENTS
            tips += LatTip.BATTERY_OPT
            tips += LatTip.BG_FLOAT
            tips += LatTip.BG_GAME_QUALITY
            // 后台变慢但还有算力余量（后台实时率 < 极限）时，更快档位也能压一点延迟
            val bgRtf = s.bg?.rtf ?: 1f
            if (ft >= 0 && bgRtf < LatencyRules.RTF_LIMIT && !high) tips += LatTip.FASTER_TIER
        }
        if (LatReason.BATTERY_OPT_ON in pr) tips += LatTip.BATTERY_OPT
        if (high) tips += LatTip.LIGHT_VOICE
        if (ol == LatLevel.WARN) tips += LatTip.WIRED
        return LatencyReport(chip, v, f, tips.toList(), bw, if (LatTip.FASTER_TIER in tips) ft else -1)
    }

    /**
     * 2.1.4-alpha.2：状态行实时率。原口径 = 阶段负载中位 ÷ 块长，只算处理了的块；27 版调度在途满就丢块，被丢的块不进统计、
     * 丢块还让剩下的块少抢核跑得快，于是持续过载时实时率反而偏低（ks-tun 日志：丢块 12 仍显示 RTF 0.85，推断）。
     * 最近 [winN] 次放行里有 [winDrop] 块被丢，说明处理已饱和：这段时间只处理得了 winN 块，需求是 winN + winDrop 块，
     * 负载下限 = (winN + winDrop) / winN。取两者大值；没有丢块时不变
     */
    fun effectiveRtf(work: Long, blk: Long, winN: Long, winDrop: Long): Float {
        if (blk <= 0L) return 0f
        val base = work.toFloat() / blk
        if (winDrop <= 0L || winN <= 0L) return base
        return maxOf(base, (winN + winDrop).toFloat() / winN)
    }

    /** 状态行「流畅 / 偏慢」：true = 流畅 */
    fun fluent(rtf: Float, recentDrops: Long): Boolean = rtf < LatencyRules.FLUENT_RTF_MAX && recentDrops == 0L

    /**
     * 声码器设为 NPU（[vocSetting] = 3）、正在变声、档位说明带「NPU 声码器不可用」标记（引擎退到 NEON / ORT 时写）→ 这次没用上 NPU 声码器。
     * 只认标记：降档后的说明不写声码器，不能靠「没有 NPU 声码器字样」判断
     */
    fun npuVocMissing(vocSetting: Int, live: Boolean, bench: String): Boolean =
        vocSetting == 3 && live && bench.contains(NpuVocFallback.NOTE)

    /** 写日志 / 导出用的一行摘要（中文，不翻译） */
    fun logLine(s: LatencySnapshot, r: LatencyReport): String = buildString {
        append("芯片=").append(listOfNotNull(s.socModel, s.hardware, s.board).filter { it.isNotBlank() }.joinToString("/").ifEmpty { "?" }).append("(").append(r.chip).append(")")
        append(" 判断=").append(r.verdict)
        append(" 实时率=").append(s.rtf?.let { "%.2f".format(it) } ?: "-").append(" 延迟约=").append(s.latencyMs ?: "-").append("ms")
        append(" 档位=").append(s.tierSetting).append(" 块长=").append(s.blockMs).append("ms 后端=").append(s.backend.ifEmpty { "?" })
        append(" 最近丢块=").append(s.recentDrops)
        append(" 温控=").append(s.thermalStatus).append(" 温控余量=").append(s.thermalHeadroom?.takeIf { !it.isNaN() }?.let { "%.2f".format(it) } ?: "-")
            .append(" CPU温度=").append(s.cpuTempC?.let { "%.0f".format(it) } ?: "-").append(" 电池温度=").append(s.batteryTempC?.let { "%.1f".format(it) } ?: "-")
        append(" 大核上限比=").append(s.freqCapRatio?.let { "%.2f".format(it) } ?: "-").append(" 当前比=").append(s.freqCurRatio?.let { "%.2f".format(it) } ?: "-")
        append(" 电量=").append(s.batteryPct ?: "-").append(" 充电=").append(s.charging ?: "-").append(" 省电=").append(s.powerSave ?: "-").append(" 忽略电池优化=").append(s.ignoringBatteryOpt ?: "-")
        append(" 内存可用=").append(s.availMemMb ?: "-").append("/").append(s.totalMemMb ?: "-").append("MB low=").append(s.lowMemory ?: "-").append(" 本进程PSS=").append(s.procPssMb ?: "-").append("MB")
        append(" 本进程CPU=").append(s.procCpuPct?.let { "%.0f%%".format(it) } ?: "-").append(" 系统CPU=").append(s.sysCpuPct?.let { "%.0f%%".format(it) } ?: "不可读")
        append(" 输出=").append(s.output)
        append(" NPU声码器未用上=").append(s.npuVocFailed)
        append(" 限频应用=").append(s.slowApp?.let { "${it.pkg}/丢块${it.dropPct}%/大核${it.bigMhz}MHz(${it.freqPct}%)/${if (it.sched27) "27版" else "PR3"}" } ?: "-")
        append(" | 前台=").append(phase(s.fg)).append(" 后台=").append(phase(s.bg)).append(" 后台明显更差=").append(r.bgWorse)
        append(" | 各项=").append(r.findings.joinToString(",") { "${it.item}:${it.level}" })
        append(" | 建议=").append(r.tips.joinToString(","))
    }

    fun phase(p: PhaseStats?): String = p?.let { "n${it.samples}/${it.latencyMs}ms/RTF${"%.2f".format(it.rtf)}/丢块${it.drops}/断流${it.under}" } ?: "-"
}

/**
 * 实时变声期间按 App 前台 / 后台分别累计延迟、实时率、丢块 / 断流增量（状态轮询每次喂一次），
 * 另记最近 [LatencyRules.RECENT_WINDOW_MS] 内的丢块数给状态行「流畅 / 偏慢」用。线程安全。
 */
class LatencyStats {
    private class Acc { var n = 0; var lat = 0L; var rtf = 0.0; var drops = 0L; var under = 0L }
    private var fg = Acc(); private var bg = Acc()
    private var lastDrop = -1L; private var lastUnder = -1L
    private val recent = ArrayDeque<LongArray>()   // [t, 本次丢块增量]

    @Synchronized fun reset() { fg = Acc(); bg = Acc(); lastDrop = -1L; lastUnder = -1L; recent.clear() }

    /** 计数器回绕（引擎重载 / 热切换后从 0 开始）时把当前值当增量 */
    private fun delta(cur: Long, last: Long): Long = when { cur < 0 -> 0; last < 0 -> 0; cur >= last -> cur - last; else -> cur }

    /**
     * [rtf] < 0 表示这次没有推理块（等待说话），只记丢块 / 断流增量，不计入平均。
     */
    @Synchronized fun add(tMs: Long, foreground: Boolean, latencyMs: Long, rtf: Float, dropCum: Long, underCum: Long) {
        val a = if (foreground) fg else bg
        val dd = delta(dropCum, lastDrop); val du = delta(underCum, lastUnder)
        if (dropCum >= 0) lastDrop = dropCum
        if (underCum >= 0) lastUnder = underCum
        a.drops += dd; a.under += du
        if (dd > 0) recent.addLast(longArrayOf(tMs, dd))
        while (recent.isNotEmpty() && tMs - recent.first()[0] > LatencyRules.RECENT_WINDOW_MS) recent.removeFirst()
        if (rtf >= 0f) { a.n++; a.lat += latencyMs; a.rtf += rtf }
    }

    @Synchronized fun recentDrops(tMs: Long): Long {
        while (recent.isNotEmpty() && tMs - recent.first()[0] > LatencyRules.RECENT_WINDOW_MS) recent.removeFirst()
        return recent.sumOf { it[1] }
    }

    @Synchronized fun phase(foreground: Boolean): PhaseStats? {
        val a = if (foreground) fg else bg
        if (a.n == 0) return null
        return PhaseStats(a.n, a.lat / a.n, (a.rtf / a.n).toFloat(), a.drops, a.under)
    }
}
