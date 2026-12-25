package com.taocrypt.micmask.kx

/**
 * 悬浮调音台插件列表排序（按机架记在 km_sort_<机架 id>）：0 = 默认顺序（机架加载顺序）、1 = 插件名正序、2 = 插件名倒序。
 * 点排序按钮按 0 → 1 → 2 → 0 循环。名称比较用 Collator（中文按当前语言规则），名称相同按加载顺序稳定。
 */
object KxSort {
    const val DEFAULT = 0; const val ASC = 1; const val DESC = 2
    fun next(m: Int) = (m.coerceIn(DEFAULT, DESC) + 1) % 3
    fun <T> apply(list: List<T>, mode: Int, cmp: Comparator<String>, name: (T) -> String): List<T> = when (mode) {
        ASC -> list.sortedWith { a, b -> cmp.compare(name(a), name(b)) }
        DESC -> list.sortedWith { a, b -> cmp.compare(name(b), name(a)) }
        else -> list
    }
    /** 排序记忆键（悬浮调音台与声卡页「插件」页共用） */
    fun key(rackId: String) = "km_sort_$rackId"
    fun get(p: android.content.SharedPreferences, rackId: String) = p.getInt(key(rackId), DEFAULT).coerceIn(DEFAULT, DESC)
    fun put(p: android.content.SharedPreferences, rackId: String, m: Int) { p.edit().putInt(key(rackId), m).apply() }
    /** 当前语言的名称比较（中文按 Collator 规则） */
    fun collator(): Comparator<String> { val c = java.text.Collator.getInstance(java.util.Locale.getDefault()); return Comparator { a, b -> c.compare(a, b) } }
    /** 搜索 + 排序（两处共用）：[match] 用 [KxSearch.matches]，空搜索词不过滤 */
    fun <T> view(list: List<T>, q: String, mode: Int, cmp: Comparator<String>, name: (T) -> String, match: (T, String) -> Boolean): List<T> {
        val k = q.trim()
        return apply(if (k.isEmpty()) list else list.filter { match(it, k) }, mode, cmp, name)
    }
    /** 「全部折叠 / 全部展开」合并按钮：可折叠的插件全部展开时（一个都没折）显示「全部折叠」，否则显示「全部展开」 */
    fun foldAllNext(foldable: Collection<Int>, folded: Set<Int>): Boolean = foldable.none { it in folded }
}
