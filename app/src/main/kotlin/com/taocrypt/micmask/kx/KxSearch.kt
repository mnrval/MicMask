package com.taocrypt.micmask.kx

/**
 * 悬浮调音台展开页的插件搜索：按插件类型名（kX 名 / 微码名）、包里的实例名、类型中文名与其英文翻译、
 * 以及中文的拼音首字母匹配（大小写不敏感，子串即命中）。纯 Kotlin，可单测。
 */
object KxSearch {
    /** 常见 kX 插件类型 → 中文类别名（界面再经 tr 得英文） */
    private val TYPE_ZH = listOf(
        Regex("(?i)reverb") to "混响", Regex("(?i)delay|echo") to "延迟回声", Regex("(?i)chorus") to "合唱", Regex("(?i)flang") to "镶边",
        Regex("(?i)phas") to "移相", Regex("(?i)\\beq|equali|shelf|parametric|tone|timbre") to "均衡", Regex("(?i)compress|comp\\b|dynamic") to "压缩",
        Regex("(?i)limit") to "限幅", Regex("(?i)gate") to "噪声门", Regex("(?i)gain|volume|amp\\b") to "增益", Regex("(?i)mix|mx6|fxbus") to "混音",
        Regex("(?i)wah") to "哇音", Regex("(?i)fuzz|drive|distort|tube") to "失真", Regex("(?i)pitch|shift") to "变调", Regex("(?i)3d|surround|stereo") to "立体声",
        Regex("(?i)^src$|source") to "输入源", Regex("(?i)noise") to "噪声", Regex("(?i)filter|lpf|hpf|bpf") to "滤波",
    )
    fun typeZh(name: String): String = TYPE_ZH.filter { it.first.containsMatchIn(name) }.joinToString(" ") { it.second }

    /** 一个插件可被搜到的全部文字（小写） */
    fun keys(s: KxSlot, tr: (String) -> String = { it }): List<String> {
        val type = listOfNotNull(s.def?.kxName, s.mc.name.takeIf { it.isNotBlank() }, s.name).joinToString(" ")
        val zh = typeZh(type)
        val base = listOf(type, s.instName, zh, zh.split(' ').joinToString(" ") { tr(it) }).filter { it.isNotBlank() }
        val py = base.map { initials(it) }.filter { it.isNotBlank() }
        return (base + py).map { it.lowercase() }
    }

    fun matches(s: KxSlot, q: String, tr: (String) -> String = { it }): Boolean {
        val k = q.trim().lowercase(); if (k.isEmpty()) return true
        val parts = k.split(Regex("\\s+"))
        val ks = keys(s, tr)
        return parts.all { p -> ks.any { it.contains(p) } || ks.any { it.replace(" ", "").contains(p) } }
    }

    // GB2312 一级汉字按拼音排序：首字母分界（区位码），经典做法
    private val BOUND = intArrayOf(0xB0A1, 0xB0C5, 0xB2C1, 0xB4EE, 0xB6EA, 0xB7A2, 0xB8C1, 0xB9FE, 0xBBF7, 0xBFA6, 0xC0AC, 0xC2E8, 0xC4C3, 0xC5B6, 0xC5BE, 0xC6DA, 0xC8BB, 0xC8F6, 0xCBFA, 0xCDDA, 0xCEF4, 0xD1B9, 0xD4D1, 0xD7FA)
    private const val LETTERS = "abcdefghjklmnopqrstwxyz"
    private val GBK = runCatching { charset("GBK") }.getOrNull()

    /** 拼音首字母：中文转首字母（GB2312 一级字；二级字 / 生僻字跳过），英文与数字原样，其余丢掉。例：「混响 Delay」→ "hx delay" */
    fun initials(t: String): String {
        val b = StringBuilder()
        for (ch in t) {
            when {
                ch.code < 128 -> if (ch.isLetterOrDigit() || ch == ' ') b.append(ch.lowercaseChar())
                GBK != null && ch.code in 0x4E00..0x9FFF -> {
                    val e = ch.toString().toByteArray(GBK)
                    if (e.size == 2) {
                        val c = ((e[0].toInt() and 0xff) shl 8) or (e[1].toInt() and 0xff)
                        if (c in 0xB0A1..0xD7F9) { var i = BOUND.size - 1; while (i > 0 && c < BOUND[i]) i--; b.append(LETTERS[i]) }
                    }
                }
            }
        }
        return b.toString().trim()
    }
}
