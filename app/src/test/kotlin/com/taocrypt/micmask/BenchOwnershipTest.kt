package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchOwnershipTest {
    @Test fun normalResultIsWritten() {
        val owner = BenchOwnership()
        val t = owner.begin()
        var written = ""
        assertTrue(owner.publish(t) { written = "NEON 合成 120ms" })
        assertEquals("NEON 合成 120ms", written)
        assertTrue(owner.finish(t))
    }

    @Test fun lateResultAfterVoiceSwitchIsDropped() {
        val owner = BenchOwnership()
        val t = owner.begin()
        owner.selectionChanged()          // 测速期间换了音色
        var written = false
        assertFalse(owner.publish(t) { written = true })
        assertFalse(written)
        assertTrue(owner.finish(t))       // 过期的票仍可清自己的忙态
    }

    @Test fun lateResultAfterSessionChangeIsDropped() {
        val owner = BenchOwnership()
        val t = owner.begin()
        owner.sessionChanged()            // 开始 / 停止了变声
        var written = false
        assertFalse(owner.publish(t) { written = true })
        assertFalse(written)
    }

    @Test fun newerBenchSupersedesOlder() {
        val owner = BenchOwnership()
        val old = owner.begin()
        val now = owner.begin()
        var who = ""
        assertFalse(owner.publish(old) { who = "old" })
        assertTrue(owner.publish(now) { who = "new" })
        assertEquals("new", who)
        assertFalse(owner.finish(old))    // 旧任务收尾不清新任务的忙态
        assertTrue(owner.finish(now))
    }

    @Test fun liveSummaryFollowsSessionNotSelection() {
        val owner = BenchOwnership()
        owner.sessionChanged()
        val s = owner.snapshot()
        owner.selectionChanged()          // 变声中热切换音色：摘要仍属于这次会话
        var n = 0
        assertTrue(owner.publishSession(s) { n++ })
        owner.sessionChanged()            // 停止后上一会话迟到的摘要丢弃
        assertFalse(owner.publishSession(s) { n++ })
        assertEquals(1, n)
    }
}
