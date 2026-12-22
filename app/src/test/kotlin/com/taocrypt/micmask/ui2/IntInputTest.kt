package com.taocrypt.micmask.ui2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntInputTest {
    @Test fun onlyDigits() {
        assertEquals("120", intInputFilter("1a2.0"))
        assertEquals("15", intInputFilter("-15"))
        assertEquals("1234", intInputFilter("123456"))
        assertEquals("", intInputFilter("abc"))
    }

    @Test fun clampToRange() {
        assertEquals(150, parseIntClamped("999", 0, 150))
        assertEquals(150, parseIntClamped("151", 0, 150))
        assertEquals(0, parseIntClamped("0", 0, 150))
        assertEquals(73, parseIntClamped("073", 0, 150))
        assertEquals(15, parseIntClamped("-15", 0, 150))
        assertNull(parseIntClamped("", 0, 150))
        assertNull(parseIntClamped("  ", 0, 150))
    }

    @Test fun sfxGainStepIsOnePercent() {
        // 音效音量 1% 一档：滑块值按 0.01 取整
        assertEquals(0.73f, kotlin.math.round(0.7349f * 100) / 100f, 1e-6f)
        assertEquals(1.5f, kotlin.math.round(1.5f * 100) / 100f, 1e-6f)
    }
}
