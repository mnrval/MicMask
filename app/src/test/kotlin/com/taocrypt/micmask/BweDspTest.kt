package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** 高频补全纯 DSP（BweDsp / BweStream）单测，纯 JVM */
class BweDspTest {
    private fun noise(n: Int, seed: Long = 1): FloatArray { val r = java.util.Random(seed); return FloatArray(n) { (r.nextGaussian() * 0.2).toFloat() } }

    @Test fun stftIstftRoundTrip() {
        val x = noise(512 * 40)
        val (re, im, t) = BweDsp.stft(x)
        assertEquals(40, t)
        val y = BweDsp.istft(re, im, t)
        assertEquals(x.size, y.size)
        var e = 0.0
        for (i in x.indices) e = maxOf(e, abs((x[i] - y[i]).toDouble()))
        assertTrue("往返最大误差 $e", e < 1e-5)
    }

    @Test fun melShape() {
        val x = FloatArray(512 * 37) { (0.3 * sin(2 * PI * 440 * it / 48000)).toFloat() }
        val m = BweDsp.mel(x)
        assertEquals(80 * 37, m.size)
        assertEquals(37, BweDsp.frames(x.size))
        assertTrue(m.all { it.isFinite() && it >= kotlin.math.ln(1e-5f) - 1e-4f })
        // 440 Hz 落在低 mel 带：低带能量远大于高带
        val t = 37
        val lo = (0 until t).map { m[5 * t + it] }.average(); val hi = (0 until t).map { m[75 * t + it] }.average()
        assertTrue("lo=$lo hi=$hi", lo > hi + 3)
        // 滤波器：fmax 8000 以上的 bin 权重为 0（按 44100 构造，bin 间距 22050/1024）
        val maxBin = BweDsp.MEL_FB.maxOf { it.lo + it.w.size }
        assertTrue("最高非零 bin $maxBin", maxBin * 22050.0 / 1024 <= 8000.0 + 22050.0 / 1024)
    }

    @Test fun lrSumIsAllPass() {
        val lr = LinkwitzRiley4()
        val n = 8192
        val imp = FloatArray(n).also { it[0] = 1f }
        val h = lr.merge(imp, imp)
        val f = Fft(n); val re = DoubleArray(n) { h[it].toDouble() }; val im = DoubleArray(n)
        f.transform(re, im, false)
        var worst = 0.0
        for (b in 1 until n / 2) { val db = 20 * log10(sqrt(re[b] * re[b] + im[b] * im[b])); worst = maxOf(worst, abs(db)) }
        assertTrue("LR4 低通+高通 幅度偏差 $worst dB", worst < 0.01)
        // 单路：截止频率处各 -6 dB
        val lr2 = LinkwitzRiley4(); val lp = FloatArray(n) { lr2.low(imp[it]) }
        val r2 = DoubleArray(n) { lp[it].toDouble() }; val i2 = DoubleArray(n); f.transform(r2, i2, false)
        val b8 = (8000.0 / 48000 * n).toInt()
        val db8 = 20 * log10(sqrt(r2[b8] * r2[b8] + i2[b8] * i2[b8]))
        assertEquals(-6.02, db8, 0.1)
    }

    @Test fun crossFadeNoJump() {
        val xf = 480                                            // 10 ms
        val j = OverlapJoin(xf)
        val out = ArrayList<Float>()
        // 每块的内容是同一条正弦，但带不同直流偏移（模拟相邻窗口结果不一致）；块长不等（跟着来块分块）
        var pos = 0
        for ((k, len) in listOf(5632, 6144, 5632, 6144, 5632, 6144).withIndex()) {
            val off = if (k % 2 == 0) 0.05f else -0.05f
            val p0 = pos
            val seg = FloatArray(len + xf) { i -> (0.5 * sin(2 * PI * 300 * (p0 + i) / 48000)).toFloat() + off }
            val o = j.add(seg); assertEquals(len, o.size); out += o.toList(); pos += len
        }
        var maxStep = 0f
        for (i in 1 until out.size) maxStep = maxOf(maxStep, abs(out[i] - out[i - 1]))
        // 正弦本身每样本最大变化 0.5·2π·300/48000 ≈ 0.0196；直流跳 0.1 被淡化到 0.1/480 量级
        assertTrue("最大相邻差 $maxStep", maxStep < 0.0196f + 0.1f / xf * 2)
        // 同内容（无偏移）时拼接结果等于原信号
        val j2 = OverlapJoin(xf); val sig = { i: Int -> (0.3 * sin(i * 0.01)).toFloat() }
        val o2 = ArrayList<Float>(); var q = 0
        for (len in listOf(1536, 2048, 1024, 3072)) { val q0 = q; o2 += j2.add(FloatArray(len + xf) { sig(q0 + it) }).toList(); q += len }
        for (i in o2.indices) assertEquals(sig(i), o2[i], 1e-6f)
        // 缺块：交出上一块的尾巴（覆盖下一块开头 xf 个），之后不再交叉淡化
        val j3 = OverlapJoin(xf)
        j3.add(FloatArray(1000 + xf) { 1f })
        assertEquals(xf, j3.miss()!!.size)
        assertNull(j3.miss())
    }

    @Test fun geoLagAndCut() {
        val g = BweGeo(512, 512 * 12, 4608 - 480, 480)
        assertEquals(4608 + 511, g.lag)                         // 106.6 ms
        assertEquals(0L, g.cut(4608 + 511))
        assertEquals(512L, g.cut(4608 + 512))
        val n = BweGeo(3, 960, 0, 240)
        assertEquals(242, n.lag)                                // 5 ms
        assertEquals(5760L - 240, n.cut(5760))
        // 只要求 grid 的倍数
        assertTrue(runCatching { BweGeo(512, 1000, 32, 480) }.isFailure)
    }

    @Test fun guardDegrades() {
        val g = BweGuard(listOf(BweLevel.LAVASR, BweLevel.NOVASR, BweLevel.PLAIN), 3)
        assertNull(g.onBlock(400.0, 320.0)); assertNull(g.onBlock(400.0, 320.0))
        assertNull(g.onBlock(100.0, 320.0))                    // 不连续，清零
        assertNull(g.onBlock(400.0, 320.0)); assertNull(g.onBlock(400.0, 320.0))
        assertEquals(BweLevel.NOVASR, g.onBlock(400.0, 320.0))
        assertEquals(BweLevel.PLAIN, g.onError())
        assertNull(g.onError()); assertNull(g.onBlock(999.0, 1.0))
        assertEquals(BweLevel.PLAIN, g.level)
    }

    private val lavaGeo = BweGeo(512, 1024, 32, 480)            // 右侧 512，延迟 1023
    private val novaGeo = BweGeo(3, 960, 0, 240)                // 延迟 242
    private fun feed(s: BweStream, x16: FloatArray, chunk: Int = 1920): FloatArray {
        val out = ArrayList<Float>(); var i = 0
        while (i < x16.size) { val n = minOf(chunk, x16.size - i); out += s.process(x16.copyOfRange(i, i + n)).toList(); i += n }
        return out.toFloatArray()
    }

    @Test fun streamDegradesAndKeepsAudio() {
        var lavaCalls = 0
        val slow = BweModel { w48, _ -> lavaCalls++; Thread.sleep(45); w48.copyOf() }
        val nova = BweModel { _, _ -> throw IllegalStateException("假模型出错") }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to slow, BweLevel.NOVASR to nova), mapOf(BweLevel.LAVASR to lavaGeo, BweLevel.NOVASR to novaGeo),
            degradeN = 3, async = false, waitMax = 30.0, log = { logs += it })
        assertEquals(1023, s.delay)
        val x16 = FloatArray(16000) { (0.3 * sin(2 * PI * 200 * it / 16000)).toFloat() }
        val out = feed(s, x16, 640)
        assertEquals(x16.size * 3, out.size)
        assertEquals(BweLevel.PLAIN, s.level)
        assertEquals(2, s.degrades)
        assertEquals(3, lavaCalls)
        assertEquals("降到普通重采样后不再有额外延迟", 0, s.delay)
        assertTrue(logs.joinToString(), logs.any { it.contains("LAVASR → NOVASR") } && logs.any { it.contains("NOVASR → PLAIN") })
        assertTrue(logs.joinToString(), logs.any { it.contains("已切到 NOVASR（自动") } && logs.any { it.contains("已切到 PLAIN（自动") })
        // 降级后输出 ≈ 普通重采样：有声、没有爆音、跳点没有咔哒（相邻差不超过正弦本身的量级）
        val tail = out.copyOfRange(out.size / 2, out.size)
        val rms = sqrt(tail.sumOf { (it * it).toDouble() } / tail.size)
        assertTrue("rms $rms", rms in 0.15..0.25)
        assertTrue(out.all { abs(it) < 0.45f })
        var step = 0f
        for (i in 1 until out.size) step = maxOf(step, abs(out[i] - out[i - 1]))
        assertTrue("最大相邻差 $step", step < 0.02f)            // 0.3·2π·200/48000 ≈ 0.008，跳点淡化另加 ≤ 0.6/480
    }

    @Test fun streamIdentityModelIsTransparent() {
        // 模型原样返回输入 → 补全路 = 普通路，输出应等于「普通重采样延迟 delay 后过全通」
        val id = BweModel { w48, _ -> w48.copyOf() }
        val s = BweStream(mapOf(BweLevel.LAVASR to id), mapOf(BweLevel.LAVASR to lavaGeo), async = false)
        val ref = BweStream(emptyMap(), emptyMap(), async = false)   // 只有 PLAIN，延迟 0
        assertEquals(0, ref.delay)
        val x16 = FloatArray(24000) { (0.3 * sin(2 * PI * 330 * it / 16000)).toFloat() }
        val a = feed(s, x16); val b = feed(ref, x16)
        val d = s.delay
        var e = 0.0
        for (t in d until a.size) e = maxOf(e, abs((a[t] - b[t - d]).toDouble()))
        for (t in 0 until d) e = maxOf(e, abs(a[t].toDouble()))
        assertTrue("恒等模型与普通路最大差 $e", e < 1e-4)
        assertEquals(0L, s.misses)
    }

    /** 补全路带一个 12 kHz 成分（相位按窗口下标，窗口起点都是 512 的倍数，块间一致） */
    private fun hfModel(slowOn: Int = -1, slowMs: Long = 0): BweModel {
        var real = 0
        return BweModel { w48, _ ->
            if (w48.any { it != 0f }) { real++; if (real == slowOn) Thread.sleep(slowMs) }
            FloatArray(w48.size) { i -> w48[i] + 0.1f * (if (i % 4 < 2) 1f else -1f) }
        }
    }
    private fun maxEnvStep(x: FloatArray, from: Int): Float {
        // 4 样本一段取峰值，看相邻段的峰值变化（硬切 12 kHz 成分会一步跳 ~0.1）
        var prev = -1f; var worst = 0f; var i = from
        while (i + 4 <= x.size) { var m = 0f; for (k in i until i + 4) m = maxOf(m, abs(x[k])); if (prev >= 0) worst = maxOf(worst, abs(m - prev)); prev = m; i += 4 }
        return worst
    }

    @Test fun missFadesOutInsteadOfCutting() {
        // 异步：第 3 块算 300 ms，超过等待上限 → 断流；高频应在尾巴长度内淡出、之后淡入，不硬切
        val s = BweStream(mapOf(BweLevel.LAVASR to hfModel(3, 300)), mapOf(BweLevel.LAVASR to lavaGeo), async = true, waitMin = 5.0, waitMax = 40.0)
        val x16 = FloatArray(16000 * 2) { 1e-4f }               // 几乎静音的输入：输出只剩补全的高频成分
        val out = feed(s, x16)
        s.close()
        assertTrue("断流 ${s.misses}", s.misses >= 1)
        val st = maxEnvStep(out, s.delay)
        assertTrue("高频包络最大跳变 $st", st < 0.02f)
    }

    @Test fun levelSwitchDropsDelayWithoutClick() {
        // LavaSR 太慢降到 NovaSR：延迟从 1023 降到 242，跳点交叉淡化
        val slowLava = BweModel { w48, _ -> Thread.sleep(35); w48.copyOf() }
        val nova = BweModel { w48, _ -> w48.copyOf() }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to slowLava, BweLevel.NOVASR to nova), mapOf(BweLevel.LAVASR to lavaGeo, BweLevel.NOVASR to novaGeo),
            degradeN = 2, async = false, waitMax = 20.0, log = { logs += it })
        val x16 = FloatArray(16000 * 2) { (0.3 * sin(2 * PI * 330 * it / 16000)).toFloat() }
        val out = feed(s, x16)
        assertEquals(x16.size * 3, out.size)
        assertEquals(BweLevel.NOVASR, s.level)
        assertEquals(242, s.delay)
        assertTrue(logs.joinToString(), logs.any { it.contains("额外延迟 21 → 5ms") })
        var step = 0f
        for (i in 1 until out.size) step = maxOf(step, abs(out[i] - out[i - 1]))
        assertTrue("最大相邻差 $step", step < 0.02f)
        // 切换后与普通路（延迟 242）一致
        val ref = feed(BweStream(emptyMap(), emptyMap(), async = false), x16)
        var e = 0.0
        for (t in out.size / 2 until out.size) e = maxOf(e, abs((out[t] - ref[t - 242]).toDouble()))
        assertTrue("切换后与普通路差 $e", e < 1e-3)
    }

    @Test fun resetKeepsLevelDelay() {
        val id = BweModel { w48, _ -> w48.copyOf() }
        val s = BweStream(mapOf(BweLevel.NOVASR to id), mapOf(BweLevel.NOVASR to novaGeo), async = false)
        assertEquals(BweLevel.NOVASR, s.level); assertEquals(242, s.delay)
        feed(s, FloatArray(4000) { 0.1f }); s.reset()
        val o = s.process(FloatArray(1920) { 0.2f })
        assertEquals(5760, o.size)
        for (t in 0 until 242) assertEquals(0f, o[t], 0f)      // 开头 delay 个样本静音
    }

    private fun feedQ(s: BweStream, x16: FloatArray, quiet: Boolean, chunk: Int = 1920): FloatArray {
        val out = ArrayList<Float>(); var i = 0
        while (i < x16.size) { val n = minOf(chunk, x16.size - i); out += s.process(x16.copyOfRange(i, i + n), quiet).toList(); i += n }
        return out.toFloatArray()
    }
    private fun maxStep(x: FloatArray): Float { var m = 0f; for (i in 1 until x.size) m = maxOf(m, abs(x[i] - x[i - 1])); return m }
    private fun sine(n: Int, f: Double = 330.0) = FloatArray(n) { (0.3 * sin(2 * PI * f * it / 16000)).toFloat() }

    @Test fun userOffOnSwitchNoJump() {
        // 开 → 关：立即降到普通重采样、延迟 0；关 → 开：延迟加回 1023，两次跳点都交叉淡化，没有咔哒
        val id = BweModel { w48, _ -> w48.copyOf() }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to id), mapOf(BweLevel.LAVASR to lavaGeo), async = false, log = { logs += it })
        val x = sine(48000)
        val a = feed(s, x.copyOfRange(0, 16000))
        s.select(BweChoice.OFF)
        val b = feed(s, x.copyOfRange(16000, 32000))
        assertEquals(BweLevel.PLAIN, s.level); assertEquals(0, s.delay)
        assertEquals("高频补全 关", s.stats())
        assertEquals(0L, s.waitP50())
        assertTrue(logs.joinToString(), logs.any { it.contains("用户选择 AUTO → OFF") } && logs.any { it.contains("（用户，LAVASR → 关），额外延迟 21 → 0ms") })
        s.select(BweChoice.AUTO)
        val c = feed(s, x.copyOfRange(32000, 48000))
        assertEquals(BweLevel.LAVASR, s.level); assertEquals(1023, s.delay)
        assertTrue(logs.joinToString(), logs.any { it.contains("（用户，关 → LAVASR），额外延迟 0 → 21ms") })
        assertTrue(s.stats().startsWith("高频补全 LAVASR"))
        val all = a + b + c
        assertEquals(16000 * 3 * 3, all.size)
        assertTrue("最大相邻差 ${maxStep(all)}", maxStep(all) < 0.02f)
        // 重新开上之后与普通路（延迟 1023）一致
        val ref = feed(BweStream(emptyMap(), emptyMap(), async = false), sine(48000))
        var e = 0.0
        for (t in all.size - 12000 until all.size) e = maxOf(e, abs((all[t] - ref[t - 1023]).toDouble()))
        assertTrue("重新开上后与普通路差 $e", e < 1e-3)
    }

    @Test fun userSwitchHfEnvelopeSmooth() {
        // 补全路带 12 kHz 成分：关 / 开 / 换引擎时高频包络都应渐变，不硬切
        val hf = hfModel()
        val s = BweStream(mapOf(BweLevel.LAVASR to hf, BweLevel.NOVASR to hfModel()), mapOf(BweLevel.LAVASR to lavaGeo, BweLevel.NOVASR to novaGeo), async = false)
        val q = FloatArray(16000) { 1e-4f }
        val parts = ArrayList<FloatArray>()
        parts += feed(s, q)
        s.select(BweChoice.NOVASR); parts += feed(s, q); assertEquals(BweLevel.NOVASR, s.level); assertEquals(242, s.delay)
        s.select(BweChoice.OFF); parts += feed(s, q); assertEquals(BweLevel.PLAIN, s.level)
        s.select(BweChoice.LAVASR); parts += feed(s, q); assertEquals(BweLevel.LAVASR, s.level); assertEquals(1023, s.delay)
        val all = parts.reduce { x, y -> x + y }
        val st = maxEnvStep(all, 1023)
        assertTrue("高频包络最大跳变 $st", st < 0.02f)
    }

    @Test fun realignWaitsForQuiet() {
        // 关 → 开要把延迟加大：说话中（realignOk=false）先等，等到静音再对齐；等满 realignMaxMs 也会对齐
        val id = BweModel { w48, _ -> w48.copyOf() }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to id), mapOf(BweLevel.LAVASR to lavaGeo), async = false, choice = BweChoice.OFF, realignMaxMs = 500, log = { logs += it })
        assertEquals(BweLevel.PLAIN, s.level); assertEquals(0, s.delay); assertEquals("高频补全 关", s.stats())
        feedQ(s, sine(3200), quiet = false)
        s.select(BweChoice.AUTO)
        feedQ(s, sine(1920 * 3), quiet = false)                // 360 ms < 500 ms：还在等
        assertEquals(BweLevel.PLAIN, s.level)
        assertTrue(logs.joinToString(), logs.any { it.contains("等静音时再对齐") })
        feedQ(s, sine(1920), quiet = true)                     // 静音到了：对齐
        assertEquals(BweLevel.LAVASR, s.level)
        // 超时路径
        s.select(BweChoice.OFF); feedQ(s, sine(1920 * 2), quiet = false); assertEquals(BweLevel.PLAIN, s.level)
        s.select(BweChoice.LAVASR)
        feedQ(s, sine(1920 * 6), quiet = false)                // 720 ms > 500 ms
        assertEquals(BweLevel.LAVASR, s.level)
        assertTrue(logs.joinToString(), logs.any { it.contains("没等到静音，直接对齐") })
    }

    @Test fun manualOverridesAutoDegrade() {
        // 自动：LavaSR 太慢降到 NovaSR；手选 LavaSR 覆盖自动（梯子只剩 LavaSR → 普通），太慢就降到普通、不经 NovaSR；
        // 再选自动：状态机从 LavaSR 重新开始，又降回 NovaSR
        val slowLava = BweModel { w48, _ -> Thread.sleep(35); w48.copyOf() }
        val nova = BweModel { w48, _ -> w48.copyOf() }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to slowLava, BweLevel.NOVASR to nova), mapOf(BweLevel.LAVASR to lavaGeo, BweLevel.NOVASR to novaGeo),
            degradeN = 2, async = false, waitMax = 20.0, log = { logs += it })
        val x = sine(16000 * 4)                                  // 一条连续的正弦，分段喂
        var pos = 0
        fun next(n: Int) = x.copyOfRange(pos, pos + n).also { pos += n }
        val out = ArrayList<FloatArray>()
        out += feed(s, next(16000)); assertEquals(BweLevel.NOVASR, s.level)
        s.select(BweChoice.LAVASR)
        out += feed(s, next(1920 * 2)); assertEquals("手选立即覆盖自动降级", BweLevel.LAVASR, s.level)
        val iUser = logs.indexOfFirst { it.contains("用户选择 AUTO → LAVASR") }
        out += feed(s, next(16000)); assertEquals(BweLevel.PLAIN, s.level); assertEquals(0, s.delay)
        assertTrue(logs.joinToString(), logs.drop(iUser).any { it.contains("自动降级 LAVASR → PLAIN") })
        assertTrue("手选 LavaSR 时不降到 NovaSR", logs.drop(iUser).none { it.contains("自动降级 LAVASR → NOVASR") })
        assertTrue("自动降到普通不是用户关：统计行照常", s.stats().startsWith("高频补全 PLAIN"))
        s.select(BweChoice.AUTO)
        out += feed(s, next(16000)); assertEquals(BweLevel.NOVASR, s.level); assertEquals(242, s.delay)
        assertTrue(logs.joinToString(), logs.any { it.contains("（用户，PLAIN → LAVASR）") } && logs.count { it.contains("自动降级 LAVASR → NOVASR") } == 2)
        val all = out.reduce { a, b -> a + b }
        assertTrue("最大相邻差 ${maxStep(all)}", maxStep(all) < 0.02f)
        // 已在自动时再选自动：不动
        val n = logs.size; s.select(BweChoice.AUTO); feed(s, next(1920))
        assertEquals(n, logs.size); assertEquals(BweLevel.NOVASR, s.level)
    }

    @Test fun resetAppliesPendingChoice() {
        val id = BweModel { w48, _ -> w48.copyOf() }
        val s = BweStream(mapOf(BweLevel.NOVASR to id), mapOf(BweLevel.NOVASR to novaGeo), async = false, choice = BweChoice.OFF)
        feed(s, FloatArray(4000) { 0.1f })
        s.select(BweChoice.NOVASR); s.reset()
        assertEquals(BweLevel.NOVASR, s.level); assertEquals(242, s.delay)
        val o = s.process(FloatArray(1920) { 0.2f })
        for (t in 0 until 242) assertEquals(0f, o[t], 0f)
        // 选了没加载的引擎：按普通重采样
        s.select(BweChoice.LAVASR); feed(s, FloatArray(1920 * 2))
        assertEquals(BweLevel.PLAIN, s.level)
    }

    @Test fun offlineLengthAndIdentity() {
        val x16 = FloatArray(16000 * 3 + 123) { (0.3 * sin(2 * PI * 250 * it / 16000)).toFloat() }
        val plain = BweOffline.process(x16, null)
        assertEquals(x16.size * 3, plain.size)
        // 恒等「模型」：高频 = 普通路 → 输出 = 普通路过 LR4 全通，能量不变
        val y = BweOffline.process(x16, BweModel { w48, _ -> w48.copyOf() })
        assertEquals(x16.size * 3, y.size)
        val e0 = plain.sumOf { (it * it).toDouble() }; val e1 = y.sumOf { (it * it).toDouble() }
        assertEquals(1.0, e1 / e0, 0.01)
    }
}
