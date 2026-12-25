package com.taocrypt.micmask.kx

import android.content.SharedPreferences

/**
 * test10：紧凑态（首页）四个旋钮的「固定参数」。每套机架各记一份（Prefs km_pin_<机架 id>），
 * 格式 "pgm:idx|pgm:idx||"（4 格，空格 = 未固定，该位置按 [KxUi.mainParams] 自动补）。
 * 浮窗展开页 / 声卡页长按参数 →「固定到首页」；首页旋钮长按 → 替换 / 取消固定。
 */
object KxPins {
    const val N = 4
    private fun key(rack: String) = "km_pin_$rack"

    /** 解析：长度固定为 [N]，元素 null = 未固定 */
    fun parse(s: String?): Array<Pair<Int, Int>?> {
        val out = arrayOfNulls<Pair<Int, Int>>(N)
        s.orEmpty().split('|').take(N).forEachIndexed { i, t ->
            val a = t.split(':'); val pg = a.getOrNull(0)?.toIntOrNull(); val ix = a.getOrNull(1)?.toIntOrNull()
            if (pg != null && ix != null && ix >= 0) out[i] = pg to ix
        }
        return out
    }
    fun format(p: Array<Pair<Int, Int>?>): String = (0 until N).joinToString("|") { i -> p.getOrNull(i)?.let { "${it.first}:${it.second}" } ?: "" }

    fun get(sp: SharedPreferences, rack: String): Array<Pair<Int, Int>?> = parse(sp.getString(key(rack), null))
    fun put(sp: SharedPreferences, rack: String, p: Array<Pair<Int, Int>?>) { sp.edit().putString(key(rack), format(p)).apply() }

    /** 某参数固定在第几格（-1 = 没固定） */
    fun indexOf(p: Array<Pair<Int, Int>?>, pgm: Int, idx: Int) = p.indexOfFirst { it != null && it.first == pgm && it.second == idx }
    /** 第一个空格（-1 = 满了） */
    fun firstFree(p: Array<Pair<Int, Int>?>) = p.indexOfFirst { it == null }

    /** 参数能不能固定（开关、保留项、空范围除外——与 mainParams 选参的口径一致，但不排除 raw 单位） */
    fun pinnable(s: KxSlot, idx: Int): Boolean {
        val p = s.paramDefs.getOrNull(idx) ?: return false
        return s.status != KxRack.SKIP && p.max > p.min && p.name != "保留"
    }

    /**
     * 首页 4 格实际显示的参数：固定的（仍存在且可固定）占自己的格，其余格按 mainParams 顺序补上没被固定占用的参数。
     * 返回长度 ≤ [N]，元素 null = 这格没有可显示的参数。
     */
    fun resolve(rack: KxRack, pins: Array<Pair<Int, Int>?>): List<KxUi.Ref?> {
        val out = arrayOfNulls<KxUi.Ref>(N)
        val used = HashSet<String>()
        for (i in 0 until N) {
            val p = pins.getOrNull(i) ?: continue
            val s = rack.slot(p.first) ?: continue
            if (!pinnable(s, p.second)) continue
            out[i] = KxUi.Ref(s, p.second); used += "${p.first}:${p.second}"
        }
        val auto = KxUi.mainParams(rack, N * 2).filter { "${it.slot.pgm}:${it.idx}" !in used }.iterator()
        for (i in 0 until N) if (out[i] == null && auto.hasNext()) out[i] = auto.next()
        return out.toList()
    }
}
