package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccListTest {
    private val l = listOf(AccItem("a1", "一", 1000), AccItem("a2", "二\t带制表", 2000), AccItem("a3", "三", 3000))

    @Test fun roundTrip() {
        val d = AccList.decode(AccList.encode(l))
        assertEquals(listOf("a1", "a2", "a3"), d.map { it.id })
        assertEquals("二 带制表", d[1].name)
        assertEquals(2000, d[1].lenMs)
    }

    @Test fun decodeDropsBadLinesAndDupes() {
        val d = AccList.decode("a1\t10\tx\n\nbad line\n../evil\t1\ty\na1\t5\tdup\nb_2\tzz\tn")
        assertEquals(listOf("a1", "b_2"), d.map { it.id })
        assertEquals(0, d[1].lenMs)
        assertTrue(AccList.decode(null).isEmpty())
    }

    @Test fun stepWraps() {
        assertEquals("a2", AccList.step(l, "a1", 1))
        assertEquals("a1", AccList.step(l, "a3", 1))
        assertEquals("a3", AccList.step(l, "a1", -1))
        assertEquals("a1", AccList.step(l, "gone", 1))
        assertNull(AccList.step(emptyList(), "", 1))
    }

    @Test fun afterEndOnlyInListLoop() {
        assertNull(AccList.afterEnd(l, "a1", AccLoop.ONE))
        assertNull(AccList.afterEnd(l, "a1", AccLoop.REPEAT_ONE))
        assertEquals("a2", AccList.afterEnd(l, "a1", AccLoop.REPEAT_ALL))
        assertEquals("a1", AccList.afterEnd(l, "a3", AccLoop.REPEAT_ALL))
    }

    @Test fun afterRemove() {
        assertEquals("a1", AccList.afterRemove(l, "a1", "a2"))
        assertEquals("a3", AccList.afterRemove(l, "a2", "a2"))
        assertEquals("a2", AccList.afterRemove(l, "a3", "a3"))
        assertEquals("", AccList.afterRemove(listOf(l[0]), "a1", "a1"))
    }

    @Test fun endedNaturally() {
        assertTrue(AccList.endedNaturally(true, false, 2900, 3000))
        assertFalse(AccList.endedNaturally(true, false, 1000, 3000))   // 用户暂停
        assertFalse(AccList.endedNaturally(false, false, 3000, 3000))
        assertFalse(AccList.endedNaturally(true, true, 3000, 3000))
    }

    @Test fun loopCycle() {
        assertEquals(AccLoop.REPEAT_ONE, AccLoop.next(AccLoop.ONE))
        assertEquals(AccLoop.REPEAT_ALL, AccLoop.next(AccLoop.REPEAT_ONE))
        assertEquals(AccLoop.ONE, AccLoop.next(AccLoop.REPEAT_ALL))
        assertEquals(AccLoop.ONE, AccLoop.clamp(9))
    }
}
