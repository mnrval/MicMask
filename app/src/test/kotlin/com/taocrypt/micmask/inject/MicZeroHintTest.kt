package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.MicZeroHint.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicZeroHintTest {
    /** fb1840 iQOO Pad5 Pro：停顿 3 s 全 0、系统没报静音、目标没在录 → 不提示 */
    @Test fun pauseWithoutSystemSilenceNoHint() {
        assertEquals(Why.NONE, MicZeroHint.decide(3000, ownSil = false, tgtSil = false, tgtRecZeroMs = 0))
        assertEquals(Why.NONE, MicZeroHint.decide(60_000, ownSil = false, tgtSil = false, tgtRecZeroMs = 0))
    }

    @Test fun systemSilencedHintsAfter3s() {
        assertEquals(Why.NONE, MicZeroHint.decide(2900, ownSil = true, tgtSil = false, tgtRecZeroMs = 0))
        assertEquals(Why.SYS_SILENCED, MicZeroHint.decide(3000, ownSil = true, tgtSil = false, tgtRecZeroMs = 0))
        assertEquals(Why.SYS_SILENCED, MicZeroHint.decide(3000, ownSil = false, tgtSil = true, tgtRecZeroMs = 3000))
    }

    @Test fun targetRecordingNeedsLongZero() {
        assertEquals(Why.NONE, MicZeroHint.decide(7000, ownSil = false, tgtSil = false, tgtRecZeroMs = 7000))
        assertEquals(Why.TGT_REC_LONG, MicZeroHint.decide(8000, ownSil = false, tgtSil = false, tgtRecZeroMs = 8000))
        // 全 0 很久，但目标刚开始录 → 还不够
        assertEquals(Why.NONE, MicZeroHint.decide(20_000, ownSil = false, tgtSil = false, tgtRecZeroMs = 2000))
    }

    @Test fun textsHaveNoOccupiedOrSymbols() {
        for (t in listOf(MicZeroHint.TEXT_SYS, MicZeroHint.TEXT_TGT)) {
            assertFalse(t.contains("占用"))
            assertFalse(t.contains("⚠"))
            assertFalse(t.contains("→"))
            assertFalse(t.any { it in '\u2460'..'\u24FF' })   // 圈号
            assertTrue(MicZeroHint.isZeroHint(t))
        }
        assertEquals("", MicZeroHint.text(Why.NONE))
        assertFalse(MicZeroHint.isZeroHint("麦克风只录到静音，正在换录音方式"))
        assertFalse(MicZeroHint.noWarn("麦克风只录到静音，正在换录音方式"))
    }

    @Test fun mutedHintPlain() {
        val t = MicZeroHint.TEXT_MUTED
        assertEquals("麦克风被系统静音", t)
        assertFalse(t.contains("占用"))
        assertFalse(t.contains("（"))
        assertFalse(t.contains("⚠"))
        assertTrue(MicZeroHint.noWarn(t))
        assertFalse(MicZeroHint.isZeroHint(t))
        for (z in listOf(MicZeroHint.TEXT_SYS, MicZeroHint.TEXT_TGT)) assertTrue(MicZeroHint.noWarn(z))
        // 其余 startsWith("麦克风被系统静音") 的判断仍然认得新文案
        assertTrue(t.startsWith("麦克风被系统静音"))
    }

    @Test fun ownDeadSwitchTightened() {
        // 目标被系统静音：照旧（源 7 为 5 s，其他 2 s）
        assertEquals(2, MicZeroHint.ownDeadNeedSec(v7 = false, tgtSil = true))
        assertEquals(5, MicZeroHint.ownDeadNeedSec(v7 = true, tgtSil = true))
        // 系统没报静音：至少 8 s
        assertEquals(8, MicZeroHint.ownDeadNeedSec(v7 = false, tgtSil = false))
        assertEquals(8, MicZeroHint.ownDeadNeedSec(v7 = true, tgtSil = false))
    }
}
