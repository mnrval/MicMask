package com.taocrypt.micmask

import com.taocrypt.micmask.inject.TargetOpenRules
import org.junit.Assert.*
import org.junit.Test

class RecordingTargetCountTest {
    private fun count(vararg uids: Int) = uids.count {
        TargetOpenRules.countRecording(it, true, intArrayOf(), 10100, 2000, 2000, false)
    }
    @Test fun systemRecorderDoesNotKeepShortSessionOpen() {
        assertEquals(0, count(2000, 1000))
        repeat(3) {
            assertEquals(1, count(2000, 1000, 10528)) // first and repeated opens
            assertEquals(0, count(2000, 1000)) // stop returns to idle
        }
    }
    @Test fun continuousAppRecordingRemainsActive() {
        repeat(1000) { assertEquals(1, count(2000, 1000, 10528)) }
    }
    @Test fun manualScopeAndOwnClientsAreExcluded() {
        fun selected(uid: Int, telephony: Boolean = false) =
            TargetOpenRules.countRecording(uid, false, intArrayOf(10528), 10100, 2000, 2000, telephony)
        assertTrue(selected(10528)); assertFalse(selected(10529))
        assertFalse(selected(10100)); assertFalse(selected(2000)); assertFalse(selected(1000))
        assertFalse(selected(10528, true))
    }
    @Test fun hiddenUidCompatibilityRetained() {
        assertEquals(1, count(-1))
        assertTrue(TargetOpenRules.countRecording(-1, false, intArrayOf(10528), -1, 2000, 2000, false))
    }
}
