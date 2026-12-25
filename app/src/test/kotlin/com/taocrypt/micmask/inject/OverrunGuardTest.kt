package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 超时自动旁路：预热不判、连续 N 窗超预算才触发、中间一窗正常就重新计数、rearm 在下一段开头清零恢复 */
class OverrunGuardTest {
    private val blk = 10_000_000L   // 10 ms
    private fun g() = OverrunGuard("t", budgetFrac = 0.35f, limit = 5, warmupWindows = 10, windowNs = blk)

    @Test fun warmupNeverTrips() {
        val g = g()
        repeat(10) { assertFalse(g.feed(blk * 5, blk)) }   // 预热期严重超时也不判
        assertFalse(g.bypassed)
        assertEquals(0, g.streak)
    }

    @Test fun tripsAfterConsecutiveOverruns() {
        val g = g()
        repeat(10) { g.feed(0, blk) }
        repeat(4) { assertFalse(g.feed(4_000_000L, blk)) }   // 4 ms > 3.5 ms 预算
        assertFalse(g.bypassed)
        assertTrue(g.feed(4_000_000L, blk))
        assertTrue(g.bypassed)
        assertTrue(g.takeReport()); assertFalse(g.takeReport())
        assertEquals(3_500_000L, g.tripBudgetNs)
        assertEquals(4_000_000L, g.tripElapsedNs)
        assertFalse(g.feed(4_000_000L, blk))   // 已旁路：不再计
        assertTrue(g.describeTrip().contains("模块=t"))
    }

    @Test fun oneGoodWindowResetsStreak() {
        val g = g()
        repeat(10) { g.feed(0, blk) }
        repeat(20) { i -> g.feed(if (i % 4 == 3) 1_000_000L else 4_000_000L, blk) }   // 每 3 次超时夹一次正常
        assertFalse(g.bypassed)
    }

    @Test fun exactlyAtBudgetIsNotOverrun() {
        val g = g()
        repeat(10) { g.feed(0, blk) }
        repeat(50) { g.feed(3_500_000L, blk) }
        assertFalse(g.bypassed)
    }

    @Test fun accumulatesSmallChunksIntoWindows() {
        // 块长不定（GTCRN 采集线程）：1 ms 一小块，其中每 10 块里有一块要 3 ms（撞上一次推理），一窗合计 3.9 ms ≤ 50% → 不触发
        val g = OverrunGuard("gt", 0.5f, 3, 0, 10_000_000L)
        repeat(1000) { i -> g.feed(if (i % 10 == 0) 3_000_000L else 100_000L, 1_000_000L) }
        assertFalse(g.bypassed)
        // 每小块都 0.6 ms（60%）→ 连续 3 窗后触发
        repeat(30) { g.feed(600_000L, 1_000_000L) }
        assertTrue(g.bypassed)
    }

    @Test fun rearmRestoresOnNextBlockAndCountsAgain() {
        val g = g()
        repeat(10) { g.feed(0, blk) }
        repeat(5) { g.feed(9_000_000L, blk) }
        assertTrue(g.bypassed)
        assertFalse(g.rearmIfAsked())     // 没有请求：不变
        assertTrue(g.bypassed)
        val t = Thread { g.rearm() }; t.start(); t.join()   // 任意线程请求
        assertTrue(g.bypassed)            // 还没到下一段开头
        assertTrue(g.rearmIfAsked())
        assertFalse(g.bypassed)
        assertEquals(0, g.windows)
        // 重新预热后仍会再次触发，且再报一次
        repeat(10) { g.feed(9_000_000L, blk) }
        assertFalse(g.bypassed)
        repeat(5) { g.feed(9_000_000L, blk) }
        assertTrue(g.bypassed)
        assertTrue(g.takeReport())
    }

    @Test fun presetValues() {
        val c = OverrunGuard.card("x")
        assertEquals(0.35f, c.budgetFrac); assertEquals(20, c.limit); assertEquals(100, c.warmupWindows)
        val gt = OverrunGuard.gtcrn()
        assertEquals(0.5f, gt.budgetFrac); assertEquals(5, gt.limit); assertEquals(100_000_000L, gt.windowNs)
    }

    // test10：kX 专用判据——真机 test8/test9 单块 4–6 ms / 10 ms 并未断音，不能旁路
    @Test fun kxDoesNotTripAtTypicalPhoneLoad() {
        val g = OverrunGuard.kx()
        repeat(OverrunGuard.CARD_WARMUP) { g.feed(0, blk) }
        repeat(2000) { i -> g.feed(if (i % 7 == 0) 7_000_000L else 5_500_000L, blk) }   // 55% 为主，偶有 70%
        assertFalse(g.bypassed)
    }

    @Test fun kxTripsOnSustainedOverload() {
        val g = OverrunGuard.kx()
        repeat(OverrunGuard.CARD_WARMUP) { g.feed(0, blk) }
        repeat(OverrunGuard.KX_LIMIT - 1) { assertFalse(g.feed(8_000_000L, blk)) }   // 80% > 75%
        assertTrue(g.feed(8_000_000L, blk))
    }

    @Test fun kxHysteresisHoldsStreakBetween60And75() {
        val g = OverrunGuard.kx()
        repeat(OverrunGuard.CARD_WARMUP) { g.feed(0, blk) }
        repeat(30) { g.feed(8_000_000L, blk) }
        repeat(100) { g.feed(6_800_000L, blk) }   // 68%：不清零也不增加
        assertEquals(30, g.streak)
        g.feed(5_000_000L, blk)                    // 50% < 60%：清零
        assertEquals(0, g.streak)
    }

    @Test fun kxBlockLongerThanAudioCountsDouble() {
        val g = OverrunGuard.kx()
        repeat(OverrunGuard.CARD_WARMUP) { g.feed(0, blk) }
        repeat(OverrunGuard.KX_LIMIT / 2 - 1) { assertFalse(g.feed(12_000_000L, blk)) }
        assertTrue(g.feed(12_000_000L, blk))
    }
}
