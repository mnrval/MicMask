package com.taocrypt.micmask.kx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KxSortTest {
    private val names = listOf("Reverb", "eq_p1", "Compressor", "Delay")
    private val cmp = String.CASE_INSENSITIVE_ORDER

    @Test fun cycle() {
        assertEquals(1, KxSort.next(0)); assertEquals(2, KxSort.next(1)); assertEquals(0, KxSort.next(2)); assertEquals(0, KxSort.next(9))   // 越界按倒序处理，下一步回默认
    }
    @Test fun modes() {
        assertEquals(names, KxSort.apply(names, KxSort.DEFAULT, cmp) { it })
        assertEquals(listOf("Compressor", "Delay", "eq_p1", "Reverb"), KxSort.apply(names, KxSort.ASC, cmp) { it })
        assertEquals(listOf("Reverb", "eq_p1", "Delay", "Compressor"), KxSort.apply(names, KxSort.DESC, cmp) { it })
    }
    @Test fun foldToggle() {
        assertTrue(KxSort.foldAllNext(listOf(1, 2, 3), emptySet()))      // 全展开 → 按钮做「全部折叠」
        assertFalse(KxSort.foldAllNext(listOf(1, 2, 3), setOf(2)))       // 有折叠 → 按钮做「全部展开」
        assertFalse(KxSort.foldAllNext(listOf(1, 2), setOf(1, 2)))
    }
}

class KxRackListFoldTest {
    private val ids = (0 until 10).map { "r$it" }
    @Test fun fold() {
        assertEquals((0 until 6).toList(), KxRackListFold.visible(ids, "r2", 6, false))
        assertEquals(listOf(0, 1, 2, 3, 4, 9), KxRackListFold.visible(ids, "r9", 6, false))
        assertEquals(ids.indices.toList(), KxRackListFold.visible(ids, "r9", 6, true))
        assertEquals(listOf(0, 1), KxRackListFold.visible(ids.take(2), "", 6, false))
    }
}
