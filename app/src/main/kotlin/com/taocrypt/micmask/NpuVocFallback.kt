package com.taocrypt.micmask

/**
 * 延迟高反馈（12-21，vivo iPA2556 / MT8796）：天玑 NPU 声码器第一次试跑抛「Failed to invoke the compiled model」，
 * 写下 ok=false「试跑失败」后每次加载都直接跳过，又因为设置是「NPU」不建 NEON 候选，一直落在 ORT int8 整图（p50 151 ms）。
 * 这里是三件事的纯逻辑（不依赖 Android，JVM 单测）：
 *  - [NpuTrialVerdict]：「试跑失败」的结论带 App versionCode，版本变了允许再试一次；
 *  - [NpuVocFallback]：NPU 声码器不可用（不是 SNR 校验不过）时，先试 NEON，NEON 没建成或不比 ORT 快才用 ORT 整图；
 *  - [LiteRtDiag]：试跑失败时从 logcat 里挑 LiteRT / 联发科原生报错行。
 */
object NpuTrialVerdict {
    /** 结论文件 kind 字段：试跑（第一次 invoke）失败 */
    const val KIND_TRIAL = "trial"

    fun isTrialFail(why: String?, kind: String?): Boolean =
        kind == KIND_TRIAL || (why != null && why.startsWith("试跑失败"))

    /**
     * 之前的结论能不能作废再试一次：只针对「试跑失败」（不是 SNR 校验不过、写图失败或编译崩溃），
     * 且结论里记的 App versionCode 和现在不同（旧版本写的结论没有这个字段，[storedVer] = -1，也算不同）。
     * 再试还失败会写下新版本号，同一版本内不再重试。
     */
    fun retry(ok: Boolean?, why: String?, kind: String?, crash: Boolean, storedVer: Long, curVer: Long): Boolean =
        ok == false && !crash && isTrialFail(why, kind) && storedVer != curVer
}

object NpuVocFallback {
    /** MtkVocoder.lastFail() 的取值：这些表示 NPU 声码器本身用不了（改走 NEON 优先）；"snr" 是校验不过，按原规则 */
    const val SNR = "snr"
    /** 档位说明（benchSummary）里的标记：设为 NPU、NPU 声码器不可用、退到了 NEON / ORT。延迟自检据此判断（[LatencyAdvisor.npuVocMissing]） */
    const val NOTE = "（NPU 声码器不可用）"

    fun failed(reason: String?): Boolean = reason != null && reason != SNR

    enum class Choice { NEON, ORT }

    /** NEON 测得 [neonMs]（null = 没建成 / 试跑出错），ORT 整图 [ortMs]（< 0 = 没测）：与「自动」同一个口径，NEON 比 ORT 快 5% 以上才用 */
    fun choose(neonMs: Long?, ortMs: Long): Choice = when {
        neonMs == null || neonMs <= 0 -> Choice.ORT
        ortMs < 0 -> Choice.NEON
        neonMs * 100 < ortMs * 95 -> Choice.NEON
        else -> Choice.ORT
    }
}

object LiteRtDiag {
    private val KEYS = listOf("litert", "tflite", "neuron", "apusys", "apu", "mdla", "npu", "dispatch", "mediatek", "mtk")
    /** 每行最多保留这么多字符 */
    const val LINE_MAX = 240

    /**
     * 从 logcat（本进程）里挑原生报错：含关键字（不分大小写）且不是 App 自己的日志（TAG [ownTag]），取最后 [max] 行。
     * App 自己的中文日志里也常有「NPU」，不排除的话会把自己刚写的行当成原生报错。
     */
    fun pick(lines: List<String>, ownTag: String, max: Int): List<String> =
        lines.asSequence()
            .filter { l -> !l.contains(ownTag) && KEYS.any { l.contains(it, ignoreCase = true) } }
            .map { it.trim().take(LINE_MAX) }
            .filter { it.isNotEmpty() }
            .toList().takeLast(max)

    /** 异常链：类名[状态]: 消息，最多 [max] 层；[status] 取 LiteRtException 的状态（反射读，读不到为 null） */
    fun chain(e: Throwable, max: Int = 4, status: (Throwable) -> String? = { null }): String =
        generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.take(max).joinToString("；原因 ") { t ->
            t.javaClass.simpleName + (status(t)?.let { "[$it]" } ?: "") + (t.message?.let { ": ${it.take(LINE_MAX)}" } ?: "")
        }
}
