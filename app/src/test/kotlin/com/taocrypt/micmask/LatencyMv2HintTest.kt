package com.taocrypt.micmask

import com.taocrypt.micmask.ui2.mv2HintShown
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「延迟太高？」里「试试 MeanVC2」的显示条件：RVC 音色且本页显示的延迟 ≥ 2500 ms */
class LatencyMv2HintTest {
    @Test fun shownOnlyForRvcAtOrAbove2500() {
        assertTrue(mv2HintShown(true, 2500))
        assertTrue(mv2HintShown(true, 4100))
        assertFalse(mv2HintShown(true, 2499))
        assertFalse(mv2HintShown(true, null))      // 没在实时变声：页面没有延迟数值
        assertFalse(mv2HintShown(false, 3000))     // 当前是 MeanVC2 声纹音色
    }
}
