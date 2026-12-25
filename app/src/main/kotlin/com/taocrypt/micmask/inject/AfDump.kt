package com.taocrypt.micmask.inject

/**
 * test19：解析 `dumpsys media.audio_flinger` 里录音线程（Input thread）的效果链：每个 session 挂了哪些效果（名称 / UUID / TYPE / 是否启用）、
 * 所在线程的输入设备。用于排查「抓取伴奏送麦音质差」是否因为目标录音 App 的会话被系统挂了 AEC / NS / AGC 预处理。
 * 各版本 Android 的输出格式略有不同，这里按关键字宽松解析，认不出的行跳过。纯 Kotlin（JVM 单测 AfDumpTest）。
 */
object AfDump {
    class Effect(val name: String, val uuid: String, val type: String, val enabled: Boolean?) {
        /** 按 TYPE（或名字）归类：AEC / NS / AGC / 其他 */
        val kind: String get() = when {
            type.equals(TYPE_AEC, true) || name.contains("echo", true) -> "AEC"
            type.equals(TYPE_NS, true) || name.contains("noise", true) -> "NS"
            type.equals(TYPE_AGC, true) || name.contains("gain", true) -> "AGC"
            else -> "?"
        }
        override fun toString() = "$name[$kind ${if (enabled == null) "?" else if (enabled) "开" else "关"} uuid=$uuid]"
    }
    class Session(val session: Int, val device: String, val effects: List<Effect>)

    /** android.media.audiofx.AudioEffect.EFFECT_TYPE_AEC / NS / AGC（公开常量的字符串形式） */
    const val TYPE_AEC = "7b491460-8d4d-11e0-bd61-0002a5d5c51b"
    const val TYPE_NS = "58b4b260-8e06-11e0-aa8e-0002a5d5c51b"
    const val TYPE_AGC = "0a8abfe0-654c-11e0-ba26-0002a5d5c51b"

    private val SESSION_RE = Regex("""\(session\s+(\d+)\)|effects for session\s+(\d+)|Effect Chain .*?session\s*[:=]?\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val UUID_RE = Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")

    /** 只解析 Input thread 段落（播放线程里的效果不管）；返回 session → 信息（同一 session 合并） */
    fun parse(text: String): Map<Int, Session> {
        val out = LinkedHashMap<Int, Session>()
        var inInput = false
        var device = ""
        var sess = -1
        var effs = ArrayList<Effect>()
        // 当前效果的字段
        var name: String? = null; var uuid = ""; var type = ""; var enabled: Boolean? = null; var inEffect = false
        var enIdx = -1; var enCol = -1
        fun flushEffect() {
            if (inEffect && sess >= 0) effs += Effect(name ?: "?", uuid, type, enabled)
            inEffect = false; name = null; uuid = ""; type = ""; enabled = null; enIdx = -1
        }
        fun flushSession() {
            flushEffect()
            if (sess >= 0) {
                val prev = out[sess]
                out[sess] = Session(sess, device.ifEmpty { prev?.device.orEmpty() }, (prev?.effects ?: emptyList()) + effs)
            }
            sess = -1; effs = ArrayList()
        }
        for (raw in text.lines()) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            if (raw.startsWith("Output thread") || raw.startsWith("Input thread") || raw.startsWith("MMAP")) {
                flushSession()
                inInput = raw.startsWith("Input thread"); device = ""
                continue
            }
            if (!inInput) continue
            if (l.startsWith("Input device:", true) || l.startsWith("Input devices:", true)) {
                device = l.substringAfter(':').trim(); continue
            }
            val sm = SESSION_RE.find(l)
            if (sm != null && (l.startsWith("Effect Chain", true) || l.contains("effects for session", true))) {
                val n = sm.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toIntOrNull() ?: continue
                if (n != sess) { flushSession(); sess = n }
                continue
            }
            if (l.startsWith("Effect ID", true)) { flushEffect(); inEffect = true; continue }
            if (!inEffect) continue
            if (enIdx == -2) {
                // 表头下一行 = 数值：Session State Registered Enabled Suspended
                val t = l.split(Regex("\\s+"))
                enabled = t.getOrNull(enCol)?.let { v -> when (v.lowercase()) { "y", "yes", "1", "true" -> true; "n", "no", "0", "false" -> false; else -> null } }
                enIdx = -1; continue
            }
            if (l.contains("Enabled") && l.contains("Session")) {
                enCol = l.trimEnd(':').split(Regex("\\s+")).indexOf("Enabled"); enIdx = -2; continue
            }
            when {
                l.startsWith("- UUID:", true) -> uuid = UUID_RE.find(l)?.value.orEmpty()
                l.startsWith("- TYPE:", true) -> type = UUID_RE.find(l)?.value.orEmpty()
                l.startsWith("- name:", true) -> name = l.substringAfter(':').trim()
            }
        }
        flushSession()
        return out
    }

    /** 一行日志：session、来源、设备、效果 */
    fun describe(s: Session?, session: Int, source: Int, pkg: String): String =
        "$pkg session=$session 来源=${sourceName(source)} 设备=${s?.device?.ifEmpty { "?" } ?: "?"} 效果=${s?.effects?.takeIf { it.isNotEmpty() }?.joinToString("，") ?: "无（或 dumpsys 里没列出）"}"

    fun sourceName(src: Int): String = when (src) {
        0 -> "DEFAULT"; 1 -> "MIC"; 5 -> "CAMCORDER"; 6 -> "VOICE_RECOGNITION"; 7 -> "VOICE_COMMUNICATION"; 9 -> "UNPROCESSED"; 10 -> "VOICE_PERFORMANCE"
        else -> src.toString()
    }
}
