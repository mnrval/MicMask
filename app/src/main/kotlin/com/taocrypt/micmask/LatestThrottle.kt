package com.taocrypt.micmask

/**
 * a16fix：拖动类控件的节流（纯逻辑，单测见 A16LiveFixTest）。窗口内第一次立刻放行，其余只记最新值；
 * [flush] 在窗口过后补出最后那个值，[finish]（松手）无条件给出最终值。
 * 以前耳返音量的注入进程日志只按「每秒第一次」记，最后一个值永远不记（ph-2017 20:13:30–37 看起来像最终值没送到）。
 */
class LatestThrottle<T : Any>(private val windowMs: Long) {
    private var lastMs = Long.MIN_VALUE
    private var pending: T? = null
    private var last: T? = null

    /** 新值：返回要立刻处理的值（窗口已过），否则 null（值留着等 [flush] / [finish]） */
    @Synchronized fun offer(v: T, nowMs: Long): T? {
        if (lastMs == Long.MIN_VALUE || nowMs - lastMs >= windowMs) {
            lastMs = nowMs; pending = null; last = v
            return v
        }
        pending = v
        return null
    }

    /** 窗口过后补出被压下的最新值（与上次放行的相同则不重复）；没有返回 null */
    @Synchronized fun flush(nowMs: Long): T? {
        val p = pending ?: return null
        if (nowMs - lastMs < windowMs) return null
        pending = null; lastMs = nowMs
        if (p == last) return null
        last = p
        return p
    }

    /** 松手：无条件给出最终值 [v]（不管窗口），清掉压下的值 */
    @Synchronized fun finish(v: T, nowMs: Long): T {
        pending = null; lastMs = nowMs; last = v
        return v
    }

    @Synchronized fun hasPending(): Boolean = pending != null
}
