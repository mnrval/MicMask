package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fb1840：iQOO Pad5 Pro（MT8799 = 天玑 9400+ 平板版）以前被归为普通天玑，「延迟太高？」把它当限制机型 */
class ChipTabletTest {
    @Test fun mt8799Is9400Plus() {
        assertEquals(ChipTier.MTK_9400_PLUS, ChipRule.classify("Mediatek", "MT8799", null, null))
        assertEquals(ChipTier.MTK_9400_PLUS, ChipRule.classify(null, null, "mt8799", null))       // API<31 只有 hardware
        assertEquals(ChipTier.MTK_9400_PLUS, ChipRule.classify("MediaTek", " mt8799 ", "mt8799", "k8799v1_64"))
        assertFalse(ChipRule.limited(ChipRule.classify("Mediatek", "MT8799", null, null), 0.7f))
        // 天玑 9300（MT6989）仍是普通天玑
        assertEquals(ChipTier.MEDIATEK, ChipRule.classify("Mediatek", "MT6989", null, null))
    }

    @Test fun mt8799AdvisorChipOk() {
        val r = LatencyAdvisor.evaluate(LatencySnapshot(socManufacturer = "Mediatek", socModel = "MT8799", live = true, rtf = 0.69f, latencyMs = 1073, tierSetting = 1, blockMs = 300))
        val chip = r.findings.first { it.item == LatItem.CHIP }
        assertEquals(LatLevel.OK, chip.level)
        assertEquals(listOf(LatReason.CHIP_MTK_HIGH), chip.reasons)
    }

    /** 其他按平台分的地方（绑核、调度、天玑 NPU 入口）只看「是不是天玑」，MT8799 本来就算 */
    @Test fun mt8799IsMediaTekPlatform() {
        assertTrue(micmask.core.isMediaTekPlatform("Mediatek", "MT8799", "mt8799", null))
    }
}
