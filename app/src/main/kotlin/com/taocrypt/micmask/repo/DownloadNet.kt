package com.taocrypt.micmask.repo

/**
 * 下载慢 / 中断的网络提示（dl-net-hint）：纯 Kotlin 判断部分，便于 JVM 单测；弹窗状态见 [DownloadNetHint]。
 */
object DownloadNetRules {
    /** 连续这么长时间的平均速度低于 [SLOW_MIN_BPS] 算「下载慢」 */
    const val SLOW_WINDOW_MS = 15_000L
    const val SLOW_MIN_BPS = 100L * 1024
    /** 采样间隔（每次读到数据都喂，但最多这么久记一个点） */
    const val SAMPLE_MS = 500L

    private val NET_TYPES = listOf("SocketException", "SocketTimeoutException", "UnknownHostException", "ConnectException",
        "EOFException", "SSLException", "SSLHandshakeException", "SSLProtocolException", "NoRouteToHostException", "InterruptedIOException",
        "PortUnreachableException", "HttpRetryException")
    private val NET_WORDS = listOf("timeout", "timed out", "unable to resolve host", "connection reset", "connection refused", "connection abort",
        "failed to connect", "end of stream", "network is unreachable", "broken pipe", "socketexception", "eofexception", "ssl",
        "提前结束", "下载中断", "http 5", "http 429", "http 408")

    /** 是否像网络问题（断线、超时、DNS、连接被重置、5xx…）；校验失败、LFS 指针、清单错误等不算 */
    fun isNetwork(t: Throwable?): Boolean {
        var e = t; var depth = 0
        while (e != null && depth < 6) {
            if (e is InterruptedException) return false
            val n = e.javaClass.simpleName
            if (NET_TYPES.any { n == it }) return true
            val m = e.message.orEmpty().lowercase()
            if (NET_WORDS.any { m.contains(it) }) return true
            e = e.cause; depth++
        }
        return false
    }
}

/** 同一次下载里「连续 [DownloadNetRules.SLOW_WINDOW_MS] 平均 < [DownloadNetRules.SLOW_MIN_BPS]」只报一次 */
class SlowDownloadDetector(private val windowMs: Long = DownloadNetRules.SLOW_WINDOW_MS, private val minBps: Long = DownloadNetRules.SLOW_MIN_BPS) {
    private val pts = ArrayDeque<LongArray>()   // [t, 累计字节]
    private var cum = 0L
    var fired = false; private set

    /** 读到 [bytes] 字节（可为 0，用来推进时间）；第一次判定为慢时返回 true，之后永远 false */
    @Synchronized fun add(tMs: Long, bytes: Long): Boolean {
        if (pts.isEmpty()) pts.addLast(longArrayOf(tMs, 0L))
        cum += bytes
        if (tMs - pts.last()[0] >= DownloadNetRules.SAMPLE_MS) pts.addLast(longArrayOf(tMs, cum))
        // 保留窗口起点：最后一个 t <= tMs - window 的点作基准
        while (pts.size >= 2 && pts[1][0] <= tMs - windowMs) pts.removeFirst()
        if (fired) return false
        val base = pts.first()
        val span = tMs - base[0]
        if (span < windowMs) return false
        val bps = (cum - base[1]) * 1000 / span
        if (bps < minBps) { fired = true; return true }
        return false
    }
}

/**
 * round7：下载入口细化（round8 起用于选官网资源下载页锚点，原为腾讯频道搜索 tag）（纯逻辑，不碰 Android / Compose）。[entry] = 入口 DownloadNetHint.TOPIC_*，[item] = 正在下的文件名 / TTS 路径（空 = 还没开始下文件）。
 * AI 变声 / 文件变声：hubert / rmvpe / fcpe → #RVC基础模型（TOPIC_RVC_BASE），其余（音色合成器、索引、句级模型）→ #RVC音色模型（TOPIC_RVC_VOICE）；
 * 文字转语音：ref/ 下的参考音色 → #GPT-SoVITS音色模型（TOPIC_TTS_VOICE），其余 → #GPT-SoVITS基础模型（TOPIC_TTS_BASE）；其它入口不变。
 */
object DownloadTopic {
    fun isRvcBase(name: String): Boolean = name.substringAfterLast('/').lowercase().let {
        it.startsWith("hubert") || it.startsWith("rmvpe") || it.startsWith("fcpe")
    }

    fun refine(entry: Int, item: String): Int = when {
        item.isBlank() -> entry
        entry == DownloadNetHint.TOPIC_MODEL || entry == DownloadNetHint.TOPIC_FILE ->
            if (isRvcBase(item)) DownloadNetHint.TOPIC_RVC_BASE else DownloadNetHint.TOPIC_RVC_VOICE
        entry == DownloadNetHint.TOPIC_TTS -> if (item.startsWith("ref/")) DownloadNetHint.TOPIC_TTS_VOICE else DownloadNetHint.TOPIC_TTS_BASE
        else -> entry
    }
}

/**
 * round8：官网「资源下载」引导页（site/resources/index.html，每类资源一张卡片，锚点 id 固定）。App 内只拼这一个地址 + 锚点，
 * 不写任何模型仓库 / 网盘地址；页面带 ?r=<id> 或 #<id> 打开时自动滚到对应卡片并高亮（两者都带，兼容会丢掉 # 的浏览器 / 唤起方式）。
 * 纯逻辑，单测 ResourcePageTest（不调 tr()）。
 */
object ResourcePage {
    /** 官网域名（关于页 AboutLinks.SITE 复用它） */
    const val SITE = "https://micmask.taocrypt.com/"
    const val URL = "${SITE}resources/"

    const val RVC_BASE = "rvc-base"
    const val RVC_VOICE = "rvc-voice"
    const val MV2_BASE = "meanvc2-base"
    const val MV2_VOICE = "meanvc2-voice"
    const val TTS_BASE = "gptsovits-base"
    const val TTS_VOICE = "gptsovits-voice"
    const val SOUNDPACK = "soundpack"
    const val SHIZUKU = "shizuku"
    /** test13：虚拟声卡（kX 机架 / 皮肤 / 场景预设），导入时没选文件的提示跳这里 */
    const val VSC = "vsc"
    val ALL = listOf(RVC_BASE, RVC_VOICE, MV2_BASE, MV2_VOICE, TTS_BASE, TTS_VOICE, SOUNDPACK, SHIZUKU)

    /** 带锚点的资源页地址；[anchor] 为空 = 页面顶部 */
    fun url(anchor: String? = null): String = if (anchor.isNullOrEmpty()) URL else "$URL?r=$anchor#$anchor"

    /**
     * 下载入口（DownloadNetHint.TOPIC_*，已经过 [DownloadTopic.refine] 细化）→ 资源页锚点，第一个是主按钮；空 = 区分不了入口，打开页面顶部。
     * AI 变声 / 文件变声入口还不知道缺哪一类时：本机已有 RVC 基础模型（[rvcBaseReady] = true）→ 只给 RVC 音色；
     * 没有（false）→ 先基础后音色两个按钮；不知道（null）→ 先音色后基础。文字转语音入口 → 先基础后音色（基础是必需的）。
     */
    fun anchors(topic: Int, rvcBaseReady: Boolean? = null): List<String> = when (topic) {
        DownloadNetHint.TOPIC_MV2 -> listOf(MV2_BASE)
        DownloadNetHint.TOPIC_SFX -> listOf(SOUNDPACK)
        DownloadNetHint.TOPIC_RVC_BASE, DownloadNetHint.TOPIC_FCPE -> listOf(RVC_BASE)
        DownloadNetHint.TOPIC_RVC_VOICE -> listOf(RVC_VOICE)
        DownloadNetHint.TOPIC_TTS_BASE -> listOf(TTS_BASE)
        DownloadNetHint.TOPIC_TTS_VOICE -> listOf(TTS_VOICE)
        DownloadNetHint.TOPIC_MODEL, DownloadNetHint.TOPIC_FILE -> when (rvcBaseReady) {
            true -> listOf(RVC_VOICE)
            false -> listOf(RVC_BASE, RVC_VOICE)
            null -> listOf(RVC_VOICE, RVC_BASE)
        }
        DownloadNetHint.TOPIC_TTS -> listOf(TTS_BASE, TTS_VOICE)
        else -> emptyList()
    }
}
