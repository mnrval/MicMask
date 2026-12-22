package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallWaitTest {
    @Test fun defaultWait() {
        val n = CallWait.need(selfOpener = false, recent = false)
        assertEquals(InjectorService.CALL_WAIT_S, n.sec)
        assertEquals("默认", n.why)
    }

    @Test fun selfOpenerOnlyUnchanged() {
        assertEquals(InjectorService.CALL_WAIT_SELF_S, CallWait.need(selfOpener = true, recent = false).sec)
    }

    @Test fun recentOnlyUnchanged() {
        assertEquals(InjectorService.CALL_WAIT_RECENT_S, CallWait.need(selfOpener = false, recent = true).sec)
    }

    /** fb1840：QQ 在自开麦名单里且刚录过音，以前只等 5 s，现在至少 8 s */
    @Test fun selfOpenerAndRecentTakesMax() {
        val n = CallWait.need(selfOpener = true, recent = true)
        assertEquals(8, n.sec)
        assertTrue(n.why.contains("取较大值"))
    }

    @Test fun maxAlsoWhenSelfLonger() {
        // 常量以后若改成自开麦更长，也取较大值
        assertEquals(9, CallWait.need(selfOpener = true, recent = true, base = 2, self = 9, rec = 8).sec)
        assertEquals(2, CallWait.need(selfOpener = false, recent = false, base = 2, self = 9, rec = 8).sec)
    }
}
