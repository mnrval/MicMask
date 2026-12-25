package micmask.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class GtcrnStreamTest {
    private val env = OrtEnvironment.getEnvironment()

    /** 带噪的合成「人声」：谐波 + 白噪，16 kHz */
    private fun signal(n: Int, seed: Long = 7): FloatArray {
        val r = java.util.Random(seed)
        return FloatArray(n) { i ->
            val t = i / 16000.0
            val env = 0.5 + 0.5 * sin(2 * PI * 2.3 * t)
            var v = 0.0
            for (h in 1..8) v += sin(2 * PI * 140.0 * h * t) / h
            (0.2 * env * v + 0.05 * r.nextGaussian()).toFloat()
        }
    }

    private fun runChunks(s: GtcrnStream, x: FloatArray, chunk: (Int) -> Int): FloatArray {
        val out = FloatArray(x.size + GtcrnStream.HOP)
        var i = 0; var o = 0; var k = 0
        while (i < x.size) {
            val n = minOf(chunk(k++), x.size - i)
            o += s.process(x, i, n, out, o); i += n
        }
        return out.copyOf(o)
    }

    @Test fun streamingChunksMatchOneCallWithRealModel() {
        val bytes = GtcrnStream.readModel()
        val x = signal(16000 * 3)
        val whole = GtcrnStream(GtcrnOrt(env, bytes)).use { runChunks(it, x) { x.size } }
        val r = java.util.Random(3)
        val chunked = GtcrnStream(GtcrnOrt(env, bytes)).use { runChunks(it, x) { 1 + r.nextInt(700) } }
        val tenMs = GtcrnStream(GtcrnOrt(env, bytes)).use { runChunks(it, x) { 160 } }
        assertEquals((x.size / 256) * 256 - 256, whole.size)
        assertEquals(whole.size, chunked.size); assertEquals(whole.size, tenMs.size)
        for (i in whole.indices) {
            assertTrue("NaN @$i", whole[i].isFinite())
            assertEquals("chunked @$i", whole[i], chunked[i], 1e-6f)
            assertEquals("10ms @$i", whole[i], tenMs[i], 1e-6f)
        }
        // 真的在降噪：输出能量低于输入（白噪被压）
        var ex = 0.0; var ey = 0.0
        for (i in 8000 until whole.size) { ex += x[i] * x[i]; ey += whole[i] * whole[i] }
        assertTrue("没有降噪 ex=$ex ey=$ey", ey < ex)
    }

    /** 不用 pinned 输出 / 双缓冲的朴素实现：每帧新建张量、显式拷贝缓存。用来核对 GtcrnOrt 的缓存确实跨帧传递 */
    private class NaiveModel(val env: OrtEnvironment, bytes: ByteArray) : GtcrnStream.Model {
        val s: OrtSession = env.createSession(bytes, OrtSession.SessionOptions().apply { setIntraOpNumThreads(1) })
        var conv = FloatArray(2 * 16 * 16 * 33); var tra = FloatArray(2 * 3 * 16); var inter = FloatArray(2 * 33 * 16)
        override fun step(mix: FloatArray, enh: FloatArray) {
            val ins = mapOf(
                "mix" to OnnxTensor.createTensor(env, FloatBuffer.wrap(mix.copyOf()), longArrayOf(1, 257, 1, 2)),
                "conv_cache" to OnnxTensor.createTensor(env, FloatBuffer.wrap(conv), longArrayOf(2, 1, 16, 16, 33)),
                "tra_cache" to OnnxTensor.createTensor(env, FloatBuffer.wrap(tra), longArrayOf(2, 3, 1, 1, 16)),
                "inter_cache" to OnnxTensor.createTensor(env, FloatBuffer.wrap(inter), longArrayOf(2, 1, 33, 16)))
            s.run(ins).use { r ->
                fun get(n: String) = (r.get(n).get() as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }
                get("enh").copyInto(enh); conv = get("conv_cache_out"); tra = get("tra_cache_out"); inter = get("inter_cache_out")
            }
            ins.values.forEach { it.close() }
        }
        override fun reset() { conv.fill(0f); tra.fill(0f); inter.fill(0f) }
        override fun close() = s.close()
    }

    @Test fun pinnedDoubleBufferedCachesMatchNaiveCopy() {
        val bytes = GtcrnStream.readModel()
        val x = signal(16000 * 2, 11)
        val a = GtcrnStream(GtcrnOrt(env, bytes)).use { runChunks(it, x) { 480 } }
        val b = GtcrnStream(NaiveModel(env, bytes)).use { runChunks(it, x) { 480 } }
        var md = 0f
        for (i in a.indices) md = maxOf(md, abs(a[i] - b[i]))
        assertTrue("max diff $md", md < 1e-5f)
        // reset 后从头再来与新实例一致
        val s = GtcrnStream(GtcrnOrt(env, bytes))
        runChunks(s, signal(9000, 5)) { 333 }
        s.reset()
        val c = runChunks(s, x) { 480 }; s.close()
        for (i in a.indices) assertEquals(a[i], c[i], 1e-6f)
    }

    @Test fun identityModelReconstructsInputAndDryMixes() {
        val id = object : GtcrnStream.Model {
            override fun step(mix: FloatArray, enh: FloatArray) { mix.copyInto(enh) }
            override fun reset() {}
            override fun close() {}
        }
        val x = signal(10000, 2)
        val s = GtcrnStream(id).apply { dry = 0f }
        val y = runChunks(s, x) { 97 }
        for (i in 256 until y.size) assertEquals("@$i", x[i], y[i], 1e-5f)
        // dry = 1：原样输出（与模型无关）
        val zero = object : GtcrnStream.Model {
            override fun step(mix: FloatArray, enh: FloatArray) { enh.fill(0f) }
            override fun reset() {}
            override fun close() {}
        }
        val d = runChunks(GtcrnStream(zero).apply { dry = 1f }, x) { 256 }
        for (i in d.indices) assertEquals(x[i], d[i], 0f)
        val q = runChunks(GtcrnStream(zero).apply { dry = 0.25f }, x) { 256 }
        for (i in q.indices) assertEquals(0.25f * x[i], q[i], 1e-7f)
    }

    @Test fun nanFromModelIsBypassedAndReset() {
        var n = 0
        val bad = object : GtcrnStream.Model {
            var resets = 0
            override fun step(mix: FloatArray, enh: FloatArray) { if (n++ == 5) enh.fill(Float.NaN) else mix.copyInto(enh) }
            override fun reset() { resets++ }
            override fun close() {}
        }
        val s = GtcrnStream(bad).apply { dry = 0f }
        val y = runChunks(s, signal(5000, 9)) { 256 }
        assertTrue(y.all { it.isFinite() }); assertEquals(1L, s.badFrames); assertEquals(1, bad.resets)
    }

    @Test fun timingPerHop() {
        val s = GtcrnStream(GtcrnOrt(env, GtcrnStream.readModel()))
        val x = signal(16000 * 4, 1); val out = FloatArray(x.size + 256)
        s.process(x, 0, 16000, out, 0)   // 暖机
        val t = System.nanoTime(); s.process(x, 16000, x.size - 16000, out, 0); val dt = System.nanoTime() - t
        val hops = (x.size - 16000) / 256
        println("GTCRN_TIMING msPerHop=${"%.3f".format(dt / 1e6 / hops)} hops=$hops（JVM，ORT CPU 单线程，含 STFT）")
        s.close()
    }
}
