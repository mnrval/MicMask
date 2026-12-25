package com.taocrypt.micmask

/**
 * test12：皮肤 / kX 机架列表的手动顺序与置顶（纯逻辑，便于单测）。参照本地音色：置顶的排最前（按置顶先后），其余按拖动后的顺序，
 * 没记过顺序的（新导入）排最后、彼此保持原顺序。顺序与置顶都按 id 记在 Prefs（<key>_order / <key>_pins，用 \n 分隔）。
 */
object ListArrange {
    fun arrange(ids: List<String>, order: List<String>, pins: List<String>): List<String> {
        val set = ids.toSet()
        val p = pins.filter { it in set }.distinct()
        val rank = HashMap<String, Int>().also { m -> order.forEachIndexed { i, s -> m.putIfAbsent(s, i) } }
        val rest = ids.filter { it !in p }.withIndex().sortedWith(compareBy({ rank[it.value] ?: Int.MAX_VALUE }, { it.index })).map { it.value }
        return p + rest
    }

    /**
     * 拖动：在已排好的完整列表里把 [from] 挪到 [to]，返回（新顺序, 新置顶）。只在同一组内移动（置顶组 / 普通组）：
     * 越过分界时停在本组边界，置顶状态不因拖动改变。
     */
    fun move(arranged: List<String>, pins: List<String>, from: Int, to: Int): Pair<List<String>, List<String>> {
        if (from !in arranged.indices || to !in arranged.indices || from == to) return arranged to pins.filter { it in arranged }
        val ps = pins.toSet()
        val nPin = arranged.count { it in ps }
        val id = arranged[from]
        val t = if (id in ps) to.coerceIn(0, nPin - 1) else to.coerceIn(nPin, arranged.lastIndex)
        val l = arranged.toMutableList(); l.removeAt(from); l.add(t, id)
        return l to l.filter { it in ps }
    }

    /** 置顶 / 取消置顶：新置顶的排在置顶组最后；取消后回到普通组最前 */
    fun togglePin(arranged: List<String>, pins: List<String>, id: String): Pair<List<String>, List<String>> {
        val p = pins.filter { it in arranged }.toMutableList()
        val l = arranged.toMutableList()
        if (id in p) { p.remove(id); l.remove(id); l.add(p.size, id) }
        else if (id in l) { l.remove(id); l.add(p.size, id); p.add(id) }
        return l to p
    }

    /** 同名追加 (2)、(3)…（不区分大小写） */
    fun uniqueName(base: String, taken: Set<String>): String {
        val t = taken.map { it.lowercase() }.toSet()
        if (base.lowercase() !in t) return base
        var k = 2; while ("$base ($k)".lowercase() in t) k++
        return "$base ($k)"
    }

    fun decode(s: String?): List<String> = s?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
    fun encode(l: List<String>): String = l.joinToString("\n")
}
