package com.taocrypt.micmask.inject

/**
 * test19「防止伴奏被打断」：伴奏来源为「抓取」且开关开着时，让正在录音的目标 App（QQ / 微信 / 游戏开麦）的 TAKE_AUDIO_FOCUS 变成 ignore，
 * 它们开麦时申请音频焦点不再生效，音乐 App 收不到「焦点丢失」也就不会自动暂停（推断的原因；音乐 App 若是检测到录音而暂停则无效）。
 *
 * 由注入进程（shell uid 2000）执行 `cmd appops`；每个包改之前先读原值并记账，停止变声 / 关开关 / 切走抓取 / 注入进程退出时逐一还原
 * （原值 default 就设回 default，不用 `appops reset`，那会重置该包所有权限）。账本同时落盘（[FILE]），注入进程被强杀时
 * 由下一次的注入进程或 App 启动检查按记录还原，绝不遗留。系统电话 / 拨号等排除（[excluded]）。
 * test20：test19 等到对方开麦（录音会话出现）才改，实测晚约 0.9 s（抖音 21:37:53.0 开麦、53.937 才改，开麦那一刻已申请过焦点，音乐已暂停）。
 * 改成「提前生效」：开关开 + 伴奏来源抓取时，立即对「学到的录音 App」（[FocusRules.LEARN_FILE]：凡是本功能处理过的录音方包名，
 * 外加 [FocusRules.SEED]）与当前「指定 App」注入目标预先设 ignore，不等开麦；这些预设的包在生效期间不按 15 s 宽限还原，
 * 关开关 / 停止变声 / 切走抓取时与其他记录一并还原（同一本账、同样落盘与异常还原）。
 * 兜底：[ResumeWatch] 在目标开麦后 3 s 内发现原本在播的播放器变成暂停，就对它发送 play（注入进程执行，最多重试 2 次）。
 * 本文件是纯规则与记账（不碰 Android，JVM 单测 FocusGuardTest / FocusResumeTest）。
 */
object FocusRules {
    const val OP = "TAKE_AUDIO_FOCUS"
    const val FILE = "focus_guard.txt"
    /** test20：学到的录音 App 包名（每行一个；只记包名，不是改动记录） */
    const val LEARN_FILE = "focus_learned.txt"
    const val MAX_LEARNED = 64
    /** test20：内置预设（用户实测：抖音开麦即抢焦点） */
    val SEED = listOf("com.ss.android.ugc.aweme")
    /** 目标停止录音后这么久仍没再开麦才还原（避免 QQ 等短暂断开又重开时反复改） */
    const val GRACE_MS = 15_000L
    private val PKG = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    val MODES = setOf("allow", "ignore", "deny", "default", "foreground")
    /** 系统电话 / 拨号 / 通话界面 / 系统界面与自己：不改 */
    val EXCLUDE = setOf(
        "android", "com.android.phone", "com.android.dialer", "com.google.android.dialer", "com.android.server.telecom", "com.android.incallui",
        "com.samsung.android.dialer", "com.samsung.android.incallui", "com.android.systemui", "com.android.bluetooth", "com.android.shell",
        "com.taocrypt.micmask",
    )

    fun validPkg(p: String) = PKG.matches(p) && p.length <= 200
    fun excluded(pkg: String): Boolean {
        val p = pkg.lowercase()
        return !validPkg(pkg) || pkg in EXCLUDE || p.contains("dialer") || p.contains("incallui") || p.contains("telecom") || p.endsWith(".phone")
    }

    fun getCmd(pkg: String) = "cmd appops get $pkg $OP 2>&1"
    fun setCmd(pkg: String, mode: String) = "cmd appops set $pkg $OP $mode 2>&1"

    /**
     * 解析 `cmd appops get <pkg> TAKE_AUDIO_FOCUS` 的输出：`TAKE_AUDIO_FOCUS: ignore; time=…` → ignore；
     * 「No operations.」（从没设置过）→ default；出错 / 认不出 → null（不改这个包）。
     */
    fun parseMode(out: String): String? {
        val t = out.trim()
        if (t.isEmpty() || t.startsWith("ERR") || t.contains("Error", ignoreCase = true) || t.contains("Unknown", ignoreCase = true) || t.contains("Exception")) return null
        if (t.contains("No operations", ignoreCase = true)) return "default"
        val m = Regex("$OP\\s*:\\s*([a-z]+)").find(t) ?: return null
        return m.groupValues[1].takeIf { it in MODES }
    }
}

/** 记账：哪些包被我们改成了 ignore、原值是什么、最后一次看到它在录音是什么时候 */
class FocusLedger {
    /** 包名 → 原值（按改的先后） */
    val orig = LinkedHashMap<String, String>()
    private val lastSeen = HashMap<String, Long>()

    /** test20：学到的录音 App（按学到的先后，最多 [FocusRules.MAX_LEARNED]） */
    val learned = LinkedHashSet<String>()

    class Plan(val set: List<String>, val restore: List<Pair<String, String>>) { val empty get() = set.isEmpty() && restore.isEmpty() }

    /** test20：提前生效要预设的包：学到的 + 内置 [FocusRules.SEED] + [targets]（当前「指定 App」注入目标），排除规则同开麦的 */
    fun presetPkgs(targets: Collection<String>): List<String> =
        (learned + FocusRules.SEED + targets).filter { !FocusRules.excluded(it) }.distinct()

    /**
     * [active] = 开关开 + 伴奏来源抓取 + 在变声；[recording] = 当前在录音的目标包名；[preset] = 提前生效的包（[presetPkgs]）。
     * 不 active → 全部还原；active → 预设的与新开麦的（未排除、未记账）要改；不在预设里、停止录音超过 [FocusRules.GRACE_MS] 的还原。
     */
    fun plan(active: Boolean, recording: Collection<String>, now: Long, preset: Collection<String> = emptyList()): Plan {
        if (!active) return Plan(emptyList(), orig.map { it.key to it.value })
        val rec = recording.filter { !FocusRules.excluded(it) }.toSet()
        val pre = preset.filter { !FocusRules.excluded(it) }.toSet()
        for (p in rec) lastSeen[p] = now
        val set = (pre + rec).filter { it !in orig }
        val restore = orig.filter { (p, _) -> p !in rec && p !in pre && now - (lastSeen[p] ?: 0L) > FocusRules.GRACE_MS }.map { it.key to it.value }
        return Plan(set, restore)
    }

    /** 已改成 ignore，原值 [mode]；同时记入学到的录音 App（返回 true = 新学到，需落盘） */
    fun applied(pkg: String, mode: String, now: Long): Boolean { orig[pkg] = mode; lastSeen[pkg] = now; return learn(pkg) }

    /** 记入学到的录音 App；超上限丢最早的 */
    fun learn(pkg: String): Boolean {
        if (FocusRules.excluded(pkg) || pkg in learned) return false
        learned += pkg
        while (learned.size > FocusRules.MAX_LEARNED) learned.remove(learned.first())
        return true
    }
    fun serializeLearned(): String = learned.joinToString("\n")
    fun loadLearned(text: String): Int { var n = 0; for (l in text.lines()) { val p = l.trim(); if (p.isNotEmpty() && learn(p)) n++ }; return n }
    fun restored(pkg: String) { orig.remove(pkg); lastSeen.remove(pkg) }

    /** 落盘：每行「包名<TAB>原值」 */
    fun serialize(): String = orig.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    /** 读落盘记录（上次没还原完的）并入账本；已在账上的以账上原值为准。返回并入的个数 */
    fun merge(text: String): Int {
        var n = 0
        for ((p, m) in parse(text)) { learn(p); if (p !in orig) { orig[p] = m; n++ } }
        return n
    }

    companion object {
        /** 解析落盘记录；坏行（包名 / 原值不合法）跳过 */
        fun parse(text: String): List<Pair<String, String>> = text.lines().mapNotNull { l ->
            val a = l.trim().split('\t')
            if (a.size == 2 && FocusRules.validPkg(a[0]) && a[1] in FocusRules.MODES) a[0] to a[1] else null
        }.distinctBy { it.first }
    }
}

/**
 * test20：兜底自动续播（纯规则）。抓取伴奏且开关开时，注入进程每 ~500 ms 喂一次 [step]：目标录音数、音频模式、在播 / 暂停的播放器包名。
 * 目标「开麦」= 目标录音数 0 → ≥1，或音频模式进入 2 / 3（通话 / 通讯）。开麦时记下上一刻在播的播放器（排除目标自己与 MicMask），
 * 开麦后 [windowMs] 内其中某个变成暂停 → 返回它（每次开麦每个包最多一次），由调用方发送 play 并重试。
 * 目标没开麦时用户自己暂停 → 不在窗口里，不干预。
 */
class ResumeWatch(val windowMs: Long = 3000L) {
    private var lastRec = 0
    private var lastMode = 0
    private var prevPlaying: Set<String> = emptySet()
    private var openAt = -1L
    private var cand: Set<String> = emptySet()
    private val fired = HashSet<String>()
    /** 最近一次开麦的原因（日志） */
    var openWhy = ""; private set
    /** 最近一次开麦时记下的在播播放器（日志 / 测试） */
    val candidates: Set<String> get() = cand

    private fun call(m: Int) = m == 2 || m == 3

    fun step(enabled: Boolean, now: Long, recCount: Int, mode: Int, playing: Set<String>, paused: Set<String>, exclude: Set<String>): List<String> {
        val byRec = lastRec == 0 && recCount > 0
        val byMode = call(mode) && !call(lastMode)
        if (enabled && (byRec || byMode)) {
            openAt = now; cand = prevPlaying - exclude; fired.clear()
            openWhy = if (byRec) "目标录音数 $lastRec → $recCount" else "音频模式 $lastMode → $mode"
        }
        val out = if (enabled && openAt >= 0 && now - openAt <= windowMs) cand.filter { it in paused && it !in playing && it !in fired } else emptyList()
        fired += out
        if (!enabled || (openAt >= 0 && now - openAt > windowMs)) { openAt = -1L; cand = emptySet() }
        lastRec = recCount; lastMode = mode; prevPlaying = playing
        return out
    }

    fun reset() { lastRec = 0; lastMode = 0; prevPlaying = emptySet(); openAt = -1L; cand = emptySet(); fired.clear() }
}
