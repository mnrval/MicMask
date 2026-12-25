package com.taocrypt.micmask.inject

import java.util.concurrent.atomic.AtomicInteger

/**
 * 定长 FloatArray 参数的无锁三缓冲（写线程 → 音频线程，最新值覆盖旧值）。
 *
 * 三块预分配的数组：写方独占 back、读方独占 front，中间一块 middle 由一个原子整数（下标 + 「有新数据」位）交换。
 * 写方把新参数整段写进 back，再原子地把 back 与 middle 对换并置位；读方在块开头检查位，有新数据就把 middle 与 front 对换。
 * 两边都不分配、读方不加锁；读到的永远是某一次完整写入（不会半新半旧），中间被覆盖的旧值直接丢掉（只关心最新）。
 *
 * 多个写线程（Binder 线程池）之间用 [publish] 上的 synchronized 互斥——只在写方之间，音频线程从不碰这把锁。
 */
class ParamTripleBuffer(val size: Int) {
    private val bufs = Array(3) { FloatArray(size) }
    /** 低 2 位 = middle 下标，第 2 位 = 有新数据 */
    private val mid = AtomicInteger(1)
    private var back = 0     // 只有写方读写（在锁内）
    private var front = 2    // 只有读方读写

    /** 写方：把 [src]（不足 [size] 时用 [fill] 补齐剩下的项）作为最新参数发布 */
    @Synchronized fun publish(src: FloatArray, fill: FloatArray? = null) {
        val b = bufs[back]
        val n = minOf(src.size, size)
        System.arraycopy(src, 0, b, 0, n)
        if (n < size) { if (fill != null) System.arraycopy(fill, n, b, n, size - n) else java.util.Arrays.fill(b, n, size, 0f) }
        back = mid.getAndSet(back or DIRTY) and IDX
    }

    /** 读方：有新参数就拷进 [dst] 并返回 true；没有返回 false（dst 不动） */
    fun poll(dst: FloatArray): Boolean {
        if (mid.get() and DIRTY == 0) return false
        front = mid.getAndSet(front) and IDX
        System.arraycopy(bufs[front], 0, dst, 0, minOf(size, dst.size))
        return true
    }

    private companion object { const val IDX = 3; const val DIRTY = 4 }
}
