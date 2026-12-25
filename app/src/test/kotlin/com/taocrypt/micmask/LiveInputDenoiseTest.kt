package com.taocrypt.micmask

import micmask.core.GtcrnStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 采集线程 GTCRN 路径的对齐：用「原样输出」的假模型、不混原声时，覆盖到 LiveDecimator 窗口上的降噪段应与
 * 直接抽取的窗口逐样本一致（错 1 个样本在 140 Hz 谐波上就是 0.05 量级的差）。
 */
class LiveInputDenoiseTest {
    private val identity = { object : GtcrnStream.Model {
        override fun step(mix: FloatArray, enh: FloatArray) { mix.copyInto(enh) }
        override fun reset() {}
        override fun close() {}
    } }

    private fun pcm(n: Int): ShortArray {
        val r = java.util.Random(4)
        return ShortArray(n) { i ->
            val t = i / 48000.0
            var v = 0.0
            for (h in 1..10) v += sin(2 * PI * 140.0 * h * t + h) / h
            (6000 * v + 300 * r.nextGaussian()).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    @Test fun overlayAlignsWithDecimatedWindow() {
        val logging = L.enabled
        L.enabled = false
        try {
            val x = pcm(48000 * 4)
            val dn = LiveInputDenoise(identity)
            val hist = micmask.core.CaptureWindow(LiveRvc.WIN48)
            val r = java.util.Random(9)
            var i = 0; var checks = 0; var nextCheck = 14_400 * 4
            var on = true
            while (i < x.size) {
                // 和 pumpLoop 一样：每块正好在块边界（14400 的倍数）提交，窗口起点的 48 kHz 相位恒为 3 的倍数
                val n = minOf(1 + r.nextInt(900), x.size - i, nextCheck - i)
                hist.append(x, i, n)
                // 中途关一次再开：重新起步后窗口前段标为无效，保留原声
                if (i in 100_000..110_000) on = false else if (i > 110_000) on = true
                dn.append(x, i, n, on, 0f)
                i += n
                if (i >= nextCheck) nextCheck += 14_400 else continue
                if (on) {
                    val win = hist.snapshot()
                    val raw = LiveDecimator().process(win)
                    val snap = dn.snapshot()
                    assertNotNull(snap); snap!!
                    val from = snap.from; val to = snap.to
                    assertTrue("valid $from..$to", to - from > 1000)
                    // 末尾保留原声：至少 256 + 16 个 16 kHz 样本（OLA + 抽取核右半），至多再加一个 hop
                    val tail = LiveInputDenoise.WIN16 - to
                    assertTrue("tail $tail", tail in 256 + 14..256 + 16 + 256 + 2)
                    val a16 = raw.copyOf()
                    dn.overlay(a16, snap)
                    // 窗口两端 LiveDecimator 是零填充，避开 48 个点；交叉淡化区外逐样本比较
                    val lo = maxOf(from + LiveInputDenoise.XF16, 20); val hi = to - LiveInputDenoise.XF16
                    var md = 0f
                    for (k in lo until hi) md = maxOf(md, abs(a16[k] - raw[k]))
                    assertTrue("max diff $md @check $checks", md < 2e-4f)
                    for (k in to until a16.size) assertEquals(raw[k], a16[k], 0f)
                    checks++
                }
            }
            assertTrue(checks >= 8)
            // 关掉之后不再出快照
            dn.append(x, 0, 480, false, 0f)
            assertNull(dn.snapshot())
            dn.close()
        } finally { L.enabled = logging }
    }

    /** 现有「轻量」算法（TorchGate）在特征线程上每块的耗时：0.3 s 新样本 + 2048 上下文，与 LiveRvc.denoiseWindow 相同 */
    @Test fun timingLightPerBlock() {
        val tg = TorchGate(48000)
        val x = FloatArray(14_400 + 2048) { i -> (0.3 * sin(2 * PI * 220.0 * i / 48000)).toFloat() + ((i * 7919) % 101 - 50) / 5000f }
        val out = FloatArray(x.size)
        repeat(20) { tg.process(x, 2048, out) }
        val ts = LongArray(50) { val t = System.nanoTime(); tg.process(x, 2048, out); System.nanoTime() - t }
        ts.sort()
        println("TORCHGATE_TIMING msPerBlock(p50)=${"%.2f".format(ts[25] / 1e6)}（JVM，0.3 s 块）")
    }

    @Test fun restartMarksEarlierPartInvalid() {
        val x = pcm(48000 * 2)
        val dn = LiveInputDenoise(identity)
        dn.append(x, 0, 60_000, false, 0f)
        dn.append(x, 60_000, x.size - 60_000, true, 0.25f)
        val snap = dn.snapshot()!!
        // 窗口起点 = 总数 - WIN48；降噪从 60000 起（3 的倍数）
        val base = (x.size - LiveRvc.WIN48 + 1) / 3
        assertEquals(60_000 / 3 - base, snap.from)
        dn.recycle(snap)
    }
}
