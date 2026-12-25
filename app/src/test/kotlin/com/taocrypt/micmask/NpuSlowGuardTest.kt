package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 断音反馈 12-22（小米 MT6991，NPU HuBERT 偶发一块约 3 s）：慢返回退避、录音环 / 放宽上限、冷启动保留（纯逻辑） */
class NpuSlowGuardTest {
    private val sr = 48000

    @Test fun thresholds() {
        assertEquals(500L, NpuSlowGuard.slowMs(250))
        assertEquals(600L, NpuSlowGuard.slowMs(300))
        assertEquals(1000L, NpuSlowGuard.slowMs(500))
        assertEquals(400L, NpuSlowGuard.slowMs(100))       // 下限
        assertEquals(2000L, NpuSlowGuard.excessMs(250))
        assertEquals(2000L, NpuSlowGuard.excessMs(500))
        assertEquals(4000L, NpuSlowGuard.excessMs(1000))
    }

    @Test fun normalAndJitterAreOk() {
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.OK, g.note(80, 250, 0))
        assertEquals(NpuSlowGuard.Verdict.OK, g.note(499, 250, 100))    // 不到 2 倍块长
        assertEquals(0, g.inWindow)
        assertEquals(0, g.trips)
    }

    @Test fun singleThreeSecondStallParksAtOnce() {
        // 日志实测：hubert=3037 / 3051 / 3048 ms，块长 250 ms：一次就超出 2750 ms ≥ 2000 ms
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.PARK, g.note(3037, 250, 1_000))
        assertTrue(g.parked)
        assertEquals(1, g.lastCount)
        assertEquals(2787L, g.lastExcessMs)
        assertEquals(0, g.inWindow)                    // 触发后窗口清空
    }

    @Test fun twoModerateStallsInWindowPark() {
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 0))   // 超出 900 < 2000
        assertEquals(NpuSlowGuard.Verdict.PARK, g.note(900, 300, 10_000))
        assertEquals(2, g.lastCount)
    }

    @Test fun stallsOutsideWindowDoNotAccumulate() {
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 0))
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 30_001))   // 第一次已出窗口
        assertEquals(1, g.lastCount)
        assertFalse(g.parked)
    }

    @Test fun retryOnceNextSessionThenOff() {
        val g = NpuSlowGuard()
        assertFalse(g.sessionStart())                                  // 没退避过：不重试
        assertEquals(NpuSlowGuard.Verdict.PARK, g.note(3000, 250, 0))
        assertTrue(g.sessionStart())                                   // 下次会话：换回 NPU 再试一次
        assertFalse(g.sessionStart())                                  // 只给一次
        assertFalse(g.off)
        assertEquals(NpuSlowGuard.Verdict.OFF, g.note(3000, 250, 60_000))
        assertTrue(g.off)
        assertFalse(g.parked)
        assertFalse(g.sessionStart())                                  // 本次运行不再用 NPU
        g.reset()
        assertFalse(g.off)
        assertEquals(0, g.trips)
    }

    @Test fun sessionStartClearsWindow() {
        val g = NpuSlowGuard()
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 0))
        g.sessionStart()
        assertEquals(NpuSlowGuard.Verdict.SLOW, g.note(1200, 300, 1_000))   // 上一会话的那次不算
        assertEquals(1, g.lastCount)
    }

    @Test fun dropKeepsTripCount() {
        val g = NpuSlowGuard()
        g.note(3000, 250, 0)
        g.drop()
        assertFalse(g.parked)
        assertFalse(g.sessionStart())
        assertEquals(1, g.trips)
    }

    @Test fun micRingHoldsAThreeSecondStallWithinHoldLimit() {
        // 卡约 3 s 后积压约 3 s + 一块，仍在放宽上限内；放宽上限加一块（0.5 s 档）还小于录音环，环不会先被覆盖
        val stall = sr * 3 + sr / 2
        assertTrue(stall <= RvcBacklog.holdSamples(sr))
        assertTrue(RvcBacklog.holdSamples(sr) + sr / 2 < sr * RvcBacklog.MIC_RING_MS / 1000)
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.CAP_3, stall, sr * 3 / 10, sr, 5_000, hold = true))
    }

    @Test fun startKeep() {
        // 重载 / 改参数：全丢
        assertEquals(0, RvcBacklog.startKeepSamples(false, sr * 3, true, 0, sr))
        // 首次冷启动，外部模式，目标还没在录：最多 2.5 s
        assertEquals(sr * 5 / 2, RvcBacklog.startKeepSamples(true, sr * 6, true, 0, sr))
        assertEquals(sr, RvcBacklog.startKeepSamples(true, sr, true, 0, sr))
        // 目标已在录 / 不知道 / 非外部模式：仍最多 1 s
        assertEquals(sr, RvcBacklog.startKeepSamples(true, sr * 6, true, 1, sr))
        assertEquals(sr, RvcBacklog.startKeepSamples(true, sr * 6, true, -1, sr))
        assertEquals(sr, RvcBacklog.startKeepSamples(true, sr * 6, false, 0, sr))
        assertEquals(0, RvcBacklog.startKeepSamples(true, 0, true, 0, sr))
    }
}
