package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Test

class ListArrangeTest {
    @Test fun pinnedFirstThenOrderThenNew() {
        val ids = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf("d", "c", "a", "b", "e"), ListArrange.arrange(ids, order = listOf("c", "a", "b"), pins = listOf("d", "zz")))
    }
    @Test fun moveStaysInGroup() {
        val l = listOf("p1", "p2", "a", "b", "c")
        val pins = listOf("p1", "p2")
        // 普通项拖到置顶组里 → 停在普通组最前
        assertEquals(listOf("p1", "p2", "c", "a", "b") to pins, ListArrange.move(l, pins, 4, 0))
        // 置顶项拖到普通组里 → 停在置顶组最后
        assertEquals(listOf("p2", "p1", "a", "b", "c") to listOf("p2", "p1"), ListArrange.move(l, pins, 0, 4))
        assertEquals(listOf("p1", "p2", "b", "a", "c") to pins, ListArrange.move(l, pins, 2, 3))
    }
    @Test fun togglePin() {
        val l = listOf("p1", "a", "b")
        assertEquals(listOf("p1", "b", "a") to listOf("p1", "b"), ListArrange.togglePin(l, listOf("p1"), "b"))
        assertEquals(listOf("p1", "a", "b") to emptyList<String>(), ListArrange.togglePin(l, listOf("p1"), "p1"))
    }
    @Test fun uniqueNameAndCodec() {
        assertEquals("X (3)", ListArrange.uniqueName("X", setOf("x", "X (2)")))
        assertEquals("Y", ListArrange.uniqueName("Y", setOf("X")))
        assertEquals(listOf("a", "b"), ListArrange.decode(ListArrange.encode(listOf("a", "b"))))
        assertEquals(emptyList<String>(), ListArrange.decode(null))
    }
    @Test fun paletteCovers() {
        val p = com.taocrypt.micmask.skin.SkinPalette.ALL
        assertEquals(6, p.size)
        val rx = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
        p.forEach { pal -> pal.entries().forEach { (_, _, c) -> assert(rx.matches(c)) { c } } }
    }
}
