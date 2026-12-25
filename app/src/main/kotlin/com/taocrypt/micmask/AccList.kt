package com.taocrypt.micmask

/**
 * test14：导入伴奏的播放列表（多首）。每首解码成 files/acc/<id>.pcm（48k 单声道 s16le），列表与当前首记在 Prefs：
 * acc_list（[encode]）、acc_cur、acc_loop_mode（[AccLoop]）。纯逻辑，JVM 单测见 AccListTest。
 */
data class AccItem(val id: String, val name: String, val lenMs: Int)

object AccLoop {
    /** 播完这一首就停 */
    const val ONE = 0
    /** 单曲循环（注入进程 AccPlayer.looping） */
    const val REPEAT_ONE = 1
    /** 列表循环：播完自动下一首，最后一首后回到第一首 */
    const val REPEAT_ALL = 2
    fun next(m: Int) = (m + 1) % 3
    fun clamp(m: Int) = if (m in ONE..REPEAT_ALL) m else ONE
}

object AccList {
    /** 一行一首：id \t lenMs \t name（名字里的制表符 / 换行换成空格） */
    fun encode(items: List<AccItem>): String = items.joinToString("\n") { "${it.id}\t${it.lenMs}\t${it.name.replace('\t', ' ').replace('\n', ' ')}" }

    fun decode(s: String?): List<AccItem> = s.orEmpty().split('\n').mapNotNull { line ->
        val p = line.split('\t', limit = 3)
        if (p.size < 3 || p[0].isBlank() || !p[0].all { it.isLetterOrDigit() || it == '_' || it == '-' }) null
        else AccItem(p[0], p[2], p[1].toIntOrNull()?.coerceAtLeast(0) ?: 0)
    }.distinctBy { it.id }

    /** 手动「下一首 / 上一首」：总是绕回 */
    fun step(items: List<AccItem>, cur: String, dir: Int): String? {
        if (items.isEmpty()) return null
        val i = items.indexOfFirst { it.id == cur }
        if (i < 0) return items.first().id
        return items[((i + dir) % items.size + items.size) % items.size].id
    }

    /** 一首自然播完后接哪一首：只有列表循环才接（最后一首绕回第一首）；null = 停 */
    fun afterEnd(items: List<AccItem>, cur: String, mode: Int): String? =
        if (mode != AccLoop.REPEAT_ALL || items.isEmpty()) null else step(items, cur, 1)

    /** 删掉一首后当前首：删的不是当前 → 不变；是当前 → 同位置的下一首（没有就上一首），列表空了 = "" */
    fun afterRemove(items: List<AccItem>, cur: String, removed: String): String {
        if (cur != removed) return cur
        val i = items.indexOfFirst { it.id == removed }
        val rest = items.filter { it.id != removed }
        if (rest.isEmpty()) return ""
        return rest[i.coerceIn(0, rest.size - 1)].id
    }

    /** 自然播完的判定：上一拍在播、这一拍停了、且位置已到结尾附近（不是用户点的暂停） */
    fun endedNaturally(wasPlaying: Boolean, playing: Boolean, posMs: Int, lenMs: Int): Boolean =
        wasPlaying && !playing && lenMs > 0 && posMs >= lenMs - 300

    fun newId(now: Long, n: Int): String = "a${now.toString(36)}$n"
}
