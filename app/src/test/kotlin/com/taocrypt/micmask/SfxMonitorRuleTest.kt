package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** test20：变声中本机听音效统一走调音台（耳返开 = 耳返总线，不再另外外放；耳返关 = 外放 × 调音台音效耳返增益）；没在变声不变 */
class SfxMonitorRuleTest {
    @Test fun monitorCarriesSfx() = assertTrue(SfxMonitorRule.MONITOR_HAS_SFX)

    @Test fun earMonitorOnUsesMixerNotLocal() {
        // 变声中 + 耳返开：不再 SpeakerSfx 外放（避免双份，耳返推子管得到）
        for (m in listOf(true, false)) {
            assertFalse(SfxMonitorRule.playLocal(monSwitch = m, earMonitor = true, injLive = true))
            assertTrue(SfxMonitorRule.localPath(m, true, true).startsWith("调音台耳返总线"))
        }
    }

    @Test fun earOffLocalScaledByMixer() {
        assertTrue(SfxMonitorRule.playLocal(true, false, true))
        assertEquals("App 媒体流外放（× 调音台音效耳返增益）", SfxMonitorRule.localPath(true, false, true))
        assertEquals(0f, SfxMonitorRule.localGain(0.8f, true, 0f), 0f)       // 耳返推子拉到 0 / 静音 → 不外放
        assertEquals(0.4f, SfxMonitorRule.localGain(0.8f, true, 0.5f), 1e-6f)
    }

    @Test fun notLiveUnchanged() {
        assertTrue(SfxMonitorRule.playLocal(true, true, false))
        assertTrue(SfxMonitorRule.playLocal(true, false, false))
        assertEquals("App 媒体流外放", SfxMonitorRule.localPath(true, true, false))
        assertEquals(0.8f, SfxMonitorRule.localGain(0.8f, false, 0f), 0f)   // 没在变声：不受调音台影响
        for (e in listOf(true, false)) {
            assertFalse("开关关就不外放", SfxMonitorRule.playLocal(false, e, false))
            assertEquals("无（送麦时外放关）", SfxMonitorRule.localPath(false, e, false))
        }
        assertFalse(SfxMonitorRule.playLocal(false, false, true))
    }
}
