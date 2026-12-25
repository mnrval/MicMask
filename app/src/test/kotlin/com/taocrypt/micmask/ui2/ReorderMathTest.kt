package com.taocrypt.micmask.ui2

import org.junit.Assert.assertEquals
import org.junit.Test

/** test13：拖动排序跟手——越过相邻项中线即交换，偏移按跨过的行高修正（视觉位置不跳） */
class ReorderMathTest {
    @Test fun followAndSwapAtMidline() {
        val h = intArrayOf(100, 100, 100, 100)
        assertEquals(0 to 49f, ReorderMath.settle(h.copyOf(), 0, 49f))      // 没过中线：不换，偏移原样（跟手）
        assertEquals(1 to -49f, ReorderMath.settle(h.copyOf(), 0, 51f))     // 过了：换到 1，偏移扣掉 100
        assertEquals(3 to 10f, ReorderMath.settle(h.copyOf(), 0, 310f))     // 一次跨多行
        assertEquals(0 to -20f, ReorderMath.settle(h.copyOf(), 2, -220f))
        assertEquals(0 to -500f, ReorderMath.settle(h.copyOf(), 0, -500f))  // 顶端不再换
    }
    @Test fun unequalHeights() {
        val h = intArrayOf(40, 200, 60)
        // 0 号（40 高）往下拖 101：越过 200 高那行的中线（100）
        val (i, off) = ReorderMath.settle(h, 0, 101f)
        assertEquals(1, i); assertEquals(-99f, off, 0f)
        // 视觉位置不变：原 top 0 + 101 = 新 top 200 + (-99)
        assertEquals(101f, 200f + off, 0f)
    }
    @Test fun indexAt() {
        val h = intArrayOf(30, 40, 50)
        assertEquals(0, ReorderMath.indexAt(h, 0f)); assertEquals(1, ReorderMath.indexAt(h, 30f)); assertEquals(2, ReorderMath.indexAt(h, 119f)); assertEquals(-1, ReorderMath.indexAt(h, 120f))
    }
}
