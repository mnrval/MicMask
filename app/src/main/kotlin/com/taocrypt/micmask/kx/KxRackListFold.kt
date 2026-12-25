package com.taocrypt.micmask.kx

/** 声卡页机架列表折叠：只显示前 [limit] 个，当前选中项始终可见（在前 limit 之外时替换掉第 limit 个）；返回要显示的下标（保持原顺序） */
object KxRackListFold {
    const val CARD_N = 6
    const val LIST_N = 8
    fun visible(ids: List<String>, cur: String, limit: Int, all: Boolean): List<Int> {
        if (all || ids.size <= limit) return ids.indices.toList()
        val head = (0 until limit).toMutableList()
        val ci = ids.indexOf(cur)
        if (ci >= limit) { head.removeAt(head.size - 1); head += ci }
        return head
    }
}
