package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 延迟高反馈 12-21（vivo iPA2556 / MT8796）：试跑失败结论跨版本重试、NEON 优先退路、原生报错挑选、预缓冲、自检建议顺序（纯逻辑） */
class NpuVocFallbackTest {

    // ---------------------------------------------------------------- 试跑失败结论

    @Test fun oldTrialVerdictWithoutVersionRetries() {
        // 用户机器上 alpha.11–15 写下的：{"ok":false,"why":"试跑失败","soc":…}，没有 appVer
        assertTrue(NpuTrialVerdict.retry(false, "试跑失败", null, false, -1L, 209))
    }

    @Test fun trialVerdictSameVersionDoesNotRetry() {
        assertFalse(NpuTrialVerdict.retry(false, "试跑失败", NpuTrialVerdict.KIND_TRIAL, false, 209, 209))
        assertTrue(NpuTrialVerdict.retry(false, "试跑失败", NpuTrialVerdict.KIND_TRIAL, false, 208, 209))   // 升级后再试一次
    }

    @Test fun otherVerdictsStayPermanent() {
        assertFalse(NpuTrialVerdict.retry(false, "与 fp32 原生声码器 SNR 9.0 dB（…）", null, false, -1, 209))   // 校验不过
        assertFalse(NpuTrialVerdict.retry(false, "写图失败：x", null, false, -1, 209))
        assertFalse(NpuTrialVerdict.retry(false, "连续 2 次在编译 / 试跑 … 时进程退出", null, true, -1, 209))   // 崩溃保护
        assertFalse(NpuTrialVerdict.retry(true, "与 fp32 原生声码器 SNR 30 dB", null, false, -1, 209))         // 通过的不动
        assertFalse(NpuTrialVerdict.retry(null, null, null, false, -1, 209))
    }

    // ---------------------------------------------------------------- NEON 优先退路

    @Test fun fallbackOnlyForNonSnrFailures() {
        assertTrue(NpuVocFallback.failed("trial"))
        assertTrue(NpuVocFallback.failed("build"))
        assertTrue(NpuVocFallback.failed("verdict"))
        assertTrue(NpuVocFallback.failed("error"))
        assertFalse(NpuVocFallback.failed(NpuVocFallback.SNR))   // 校验不过：按原灰区规则
        assertFalse(NpuVocFallback.failed(null))                 // 成功 / 没试
    }

    @Test fun neonFirstThenOrt() {
        assertEquals(NpuVocFallback.Choice.NEON, NpuVocFallback.choose(110, 151))   // NEON 比 ORT int8 快
        assertEquals(NpuVocFallback.Choice.ORT, NpuVocFallback.choose(150, 151))    // 没快 5%：ORT
        assertEquals(NpuVocFallback.Choice.ORT, NpuVocFallback.choose(null, 151))   // NEON 没建成
        assertEquals(NpuVocFallback.Choice.ORT, NpuVocFallback.choose(0, 151))
        assertEquals(NpuVocFallback.Choice.NEON, NpuVocFallback.choose(200, -1))    // ORT 没测
    }

    // ---------------------------------------------------------------- 原生报错

    @Test fun pickNativeLines() {
        val lines = listOf(
            "I/MicMask( 123): live 天玑 NPU HuBERT 就绪：48ms",                     // 自己的日志，排除
            "E/tflite  ( 123): Node number 12 (TRANSPOSE_CONV) failed to invoke.",
            "W/AudioTrack( 123): underrun",
            "E/litert  ( 123): ERROR: [neuron] NeuronExecution_compute returned 4",
            "E/apusys  ( 123): " + "x".repeat(400),
        )
        val got = LiteRtDiag.pick(lines, "MicMask", 2)
        assertEquals(2, got.size)
        assertTrue(got[0].contains("NeuronExecution_compute"))
        assertEquals(LiteRtDiag.LINE_MAX, got[1].length)
        assertEquals(3, LiteRtDiag.pick(lines, "MicMask", 12).size)
    }

    @Test fun chainWithStatus() {
        val e = RuntimeException("outer", IllegalStateException("Failed to invoke the compiled model"))
        val s = LiteRtDiag.chain(e) { if (it is IllegalStateException) "ErrorRuntimeFailure" else null }
        assertEquals("RuntimeException: outer；原因 IllegalStateException[ErrorRuntimeFailure]: Failed to invoke the compiled model", s)
        assertEquals("RuntimeException: outer", LiteRtDiag.chain(e, max = 1))
    }

    // ---------------------------------------------------------------- 预缓冲

    @Test fun primeByTier() {
        assertEquals(330, LivePrime.forTier(3))
        assertEquals(380, LivePrime.forTier(1))
        assertEquals(580, LivePrime.forTier(2))
        assertEquals(380, LivePrime.forTier(0))
    }

    @Test fun hotStartUsesTierPrime() {
        // 反馈日志：热启动 RVC_OUT_TARGET baseMs=380，而 0.25 s 档定档是 330
        assertEquals(330, LivePrime.start(linkRx = false, rvcHere = true, requestMs = 380, tierPrimeMs = 330))
        assertEquals(380, LivePrime.start(false, true, 380, 0))       // 还没定档：照请求
        assertEquals(200, LivePrime.start(true, false, 200, 330))     // 传音接收：照请求
        assertEquals(380, LivePrime.start(false, false, 100, 380))    // App 内推理：旧行为取大
    }

    // ---------------------------------------------------------------- 自检建议

    private fun mt8796(npuFailed: Boolean) = LatencySnapshot(socModel = "MT8796", live = true, rtf = 0.63f, latencyMs = 1193, tierSetting = 3, blockMs = 250,
        powerSave = false, batteryPct = 80, charging = false, ignoringBatteryOpt = true, availMemMb = 6000, totalMemMb = 12000,
        thermalStatus = 0, batteryTempC = 33f, freqCapRatio = 1f, output = LatOutput.SPEAKER, npuVocFailed = npuFailed)

    @Test fun npuVocoderTipBeforeChipUpgrade() {
        val before = LatencyAdvisor.evaluate(mt8796(false))
        assertEquals(LatTip.CHIP_UPGRADE, before.tips.first())          // 旧行为：天玑 9300 档首条是换手机
        val after = LatencyAdvisor.evaluate(mt8796(true))
        assertEquals(LatTip.NPU_VOCODER, after.tips.first())
        assertTrue(LatTip.CHIP_UPGRADE in after.tips)
        assertTrue(after.tips.indexOf(LatTip.CHIP_UPGRADE) > 0)
    }

    @Test fun npuVocoderTipNotFirstEvenWhenComputeBound() {
        val r = LatencyAdvisor.evaluate(mt8796(true).copy(rtf = 0.95f, recentDrops = 2))
        assertEquals(LatTip.NPU_VOCODER, r.tips.first())
        assertTrue(LatTip.CHIP_UPGRADE in r.tips)
    }

    @Test fun npuVocMissingReadsMarker() {
        val bench = "高级档：每步 250ms · 特征 65ms · 合成 151ms · 初筛估算负载 60%${NpuVocFallback.NOTE} · HuBERT 天玑 NPU 48ms"
        assertTrue(LatencyAdvisor.npuVocMissing(3, true, bench))
        assertFalse(LatencyAdvisor.npuVocMissing(0, true, bench))      // 声码器不是 NPU
        assertFalse(LatencyAdvisor.npuVocMissing(3, false, bench))     // 没在变声
        assertFalse(LatencyAdvisor.npuVocMissing(3, true, "高级档：每步 250ms · NPU 声码器"))
        assertFalse(LatencyAdvisor.npuVocMissing(3, true, "标准档(高级跟不上自动退回)：每步 300ms"))   // 降档说明不写声码器：不误判
        assertTrue(LiveRvc.NPU_VOC_FAIL_NOTE == NpuVocFallback.NOTE)
    }
}
