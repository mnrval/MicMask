package com.taocrypt.micmask

import com.taocrypt.micmask.inject.AccCapMode
import com.taocrypt.micmask.inject.AccCapPath
import com.taocrypt.micmask.inject.AccCapSwitch
import com.taocrypt.micmask.inject.AccUsage
import com.taocrypt.micmask.inject.CAPTURED_USAGES
import com.taocrypt.micmask.inject.MAX_CRITERIA_PER_MIX
import com.taocrypt.micmask.inject.NON_CAPTURED_USAGES
import com.taocrypt.micmask.inject.accExcludeUids
import com.taocrypt.micmask.inject.planMixRules
import com.taocrypt.micmask.inject.planMixRulesInclusive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccCapPlanTest {
    // ---------------- 回退状态机
    @Test fun autoOrderDefaultScrcpyFirst() {
        val sw = AccCapSwitch(AccCapMode.AUTO)
        assertEquals(listOf(AccCapPath.SCRCPY, AccCapPath.QUVE), sw.order)
        assertEquals(AccCapPath.SCRCPY, sw.first())
    }

    @Test fun autoPrefersLastHeardPath() {
        assertEquals(AccCapPath.QUVE, AccCapSwitch(AccCapMode.AUTO, AccCapPath.QUVE).first())
        assertEquals(AccCapPath.SCRCPY, AccCapSwitch(AccCapMode.AUTO, AccCapPath.SCRCPY).first())
    }

    @Test fun fixedModesNeverSwitch() {
        for ((mode, path) in listOf(AccCapMode.SCRCPY to AccCapPath.SCRCPY, AccCapMode.QUVE to AccCapPath.QUVE)) {
            val sw = AccCapSwitch(mode, prefer = if (path == AccCapPath.QUVE) AccCapPath.SCRCPY else AccCapPath.QUVE)
            assertEquals(listOf(path), sw.order)
            sw.onStarted(sw.first())
            assertNull(sw.onSilent(path))
            assertNull(sw.onStartFail(path, "x"))
            assertEquals(AccCapPath.NONE, sw.current)
        }
    }

    @Test fun autoStartFailGoesToOther() {
        val sw = AccCapSwitch(AccCapMode.AUTO)
        val p = sw.first()
        assertEquals(AccCapPath.QUVE, sw.onStartFail(p, "register=-1"))
        assertEquals(AccCapPath.QUVE, sw.current)
        // 两条都注册不上 → 报失败
        assertNull(sw.onStartFail(AccCapPath.QUVE, "sink"))
        assertEquals(AccCapPath.NONE, sw.current)
    }

    @Test fun autoSilentSwitchesOnceThenStays() {
        val sw = AccCapSwitch(AccCapMode.AUTO)
        sw.onStarted(sw.first())
        assertEquals(AccCapPath.QUVE, sw.onSilent(AccCapPath.SCRCPY))
        sw.onStarted(AccCapPath.QUVE)
        // 第二条也全 0：不再来回切
        assertNull(sw.onSilent(AccCapPath.QUVE))
        assertNull(sw.onSilent(AccCapPath.QUVE))
        assertEquals(AccCapPath.QUVE, sw.current)
    }

    @Test fun autoSilentThenOtherFailsFallsBack() {
        val sw = AccCapSwitch(AccCapMode.AUTO)
        sw.onStarted(sw.first())
        assertEquals(AccCapPath.QUVE, sw.onSilent(AccCapPath.SCRCPY))
        // Quve 注册失败 → 退回能注册上的 scrcpy
        assertEquals(AccCapPath.SCRCPY, sw.onStartFail(AccCapPath.QUVE, "register=-1"))
        sw.onStarted(AccCapPath.SCRCPY)
        assertNull(sw.onSilent(AccCapPath.SCRCPY))
    }

    @Test fun heardBlocksSilentSwitch() {
        val sw = AccCapSwitch(AccCapMode.AUTO)
        sw.onStarted(sw.first())
        sw.onSound(AccCapPath.SCRCPY)
        assertTrue(sw.heard)
        assertNull(sw.onSilent(AccCapPath.SCRCPY))
    }

    @Test fun staleEventsIgnored() {
        val sw = AccCapSwitch(AccCapMode.AUTO)
        sw.onStarted(sw.first())
        assertNull(sw.onSilent(AccCapPath.QUVE))
        assertNull(sw.onRunFail(AccCapPath.QUVE, "read=-3"))
        assertEquals(AccCapPath.QUVE, sw.onRunFail(AccCapPath.SCRCPY, "read=-3"))
    }

    @Test fun modeClamp() {
        assertEquals(AccCapMode.AUTO, AccCapMode.clamp(7))
        assertEquals(AccCapMode.AUTO, AccCapMode.clamp(-1))
        assertEquals(AccCapMode.QUVE, AccCapMode.clamp(2))
    }

    // ---------------- 规则规划（改编自 Quve）
    @Test fun excludeUsagesWhenFits() {
        val p = planMixRules(intArrayOf(2000, 10123, 10200))
        assertTrue(p.excludeUsages)
        assertEquals(NON_CAPTURED_USAGES, p.usages)
        assertFalse(p.usages.contains(AccUsage.MEDIA))
        assertEquals(listOf(2000, 10123, 10200), p.excludedUids)
        assertTrue(p.droppedUids.isEmpty())
        assertTrue(p.criteria <= MAX_CRITERIA_PER_MIX)
    }

    @Test fun fallsBackToCapturedUsagesWhenTooManyUids() {
        val uids = IntArray(10) { 10000 + it }
        val p = planMixRules(uids)
        assertFalse(p.excludeUsages)
        assertEquals(CAPTURED_USAGES, p.usages)
        assertEquals(uids.toList(), p.excludedUids)
    }

    @Test fun dropsFromEndBeyondLimit() {
        val uids = IntArray(25) { 10000 + it }
        val p = planMixRules(uids)
        assertEquals(MAX_CRITERIA_PER_MIX - CAPTURED_USAGES.size, p.excludedUids.size)
        assertEquals(10000, p.excludedUids.first())
        assertEquals(uids.drop(17), p.droppedUids)
        assertEquals(MAX_CRITERIA_PER_MIX, p.criteria)
    }

    @Test fun mergedNotificationUsagesLeaveRoom() {
        // 新系统把废弃的通知用途规整成 NOTIFICATION：去重后条件更少
        val merged = NON_CAPTURED_USAGES.map { if (it in 7..9) AccUsage.NOTIFICATION else it }
        val uids = IntArray(9) { 10000 + it }
        assertFalse(planMixRules(uids).excludeUsages)
        assertTrue(planMixRules(uids, merged).excludeUsages)
    }

    @Test fun includeModeOnlyNamedApps() {
        val p = planMixRules(intArrayOf(2000), includeUids = intArrayOf(10300, 10300, 10301))
        assertFalse(p.excludeUsages)
        assertEquals(CAPTURED_USAGES, p.usages)
        assertEquals(listOf(10300, 10301), p.includeUids)
        assertTrue(p.excludedUids.isEmpty())
    }

    @Test fun inclusiveFallbackKeepsExcludes() {
        val p = planMixRulesInclusive(intArrayOf(2000, 2000, 10123))
        assertFalse(p.excludeUsages)
        assertEquals(listOf(2000, 10123), p.excludedUids)
    }

    @Test fun excludeUidsMandatoryFirst() {
        assertEquals(listOf(2000, 10123, 10500, 10501), accExcludeUids(listOf(2000, 2000, 10123, -1), listOf(10500, 10123, 10501)).toList())
    }
}
