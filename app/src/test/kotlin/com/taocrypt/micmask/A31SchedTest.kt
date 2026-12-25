package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ShortRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** alpha.31：调度方式分流默认值、输入积压处理（静音优先）、27 版在途上限 */
class A31SchedTest {
    private val sr = 48_000
    private val block = 14_400   // 300 ms

    @Test fun platformDefaults() {
        // 自动：天玑 → PR #3，骁龙等 → 27 版；强制选项不看平台
        assertTrue(RvcSched.usePr3(RvcSched.AUTO, mediaTek = true))
        assertFalse(RvcSched.usePr3(RvcSched.AUTO, mediaTek = false))
        assertFalse(RvcSched.usePr3(RvcSched.A27, mediaTek = true))
        assertTrue(RvcSched.usePr3(RvcSched.PR3, mediaTek = false))
        // 默认值跟着路径：27 版（骁龙）积压关、ADPF 整块、NPU 不退 NEON；PR #3（天玑）3 块静音优先、ADPF 60%、退 NEON
        assertEquals(RvcBacklog.OFF, RvcSched.defaultBacklog(false))
        assertEquals(RvcBacklog.CAP_3, RvcSched.defaultBacklog(true))
        assertFalse(RvcSched.defaultAdpfTight(false)); assertTrue(RvcSched.defaultAdpfTight(true))
        assertFalse(RvcSched.defaultNpuGrey(false)); assertTrue(RvcSched.defaultNpuGrey(true))
    }

    @Test fun packRoundTrip() {
        for (m in 0..2) for (b in 0..2) for (g in listOf(true, false)) {
            assertEquals(Triple(m, b, g), RvcSched.unpack(RvcSched.pack(m, b, g)))
        }
        assertNull(RvcSched.unpack(0))            // 旧版 App 不传
        assertNull(RvcSched.unpack(1))            // 不是本格式
        assertNull(RvcSched.unpack(RvcSched.pack(3, 0, false)))
        assertNull(RvcSched.unpack(RvcSched.pack(0, 3, false)))
    }

    private fun speech(n: Int, amp: Int = 8000) = ShortArray(n) { i -> (amp * kotlin.math.sin(i * 0.07)).toInt().toShort() }
    private fun quiet(n: Int) = ShortArray(n) { i -> if (i % 7 == 0) 3 else 0 }   // 约 -80 dBFS 底噪

    @Test fun planCutsOnlySilence() {
        val frame = sr / 100
        val pcm = speech(sr / 2) + quiet(sr) + speech(sr / 2) + quiet(sr / 10)   // 0.5 s 说话 + 1 s 停顿 + 0.5 s 说话 + 0.1 s 短停顿
        val cuts = RvcBacklog.planSilence(pcm, 480, Int.MAX_VALUE, frame, -60f, sr * RvcBacklog.MIN_RUN_MS / 1000, sr * RvcBacklog.KEEP_MS / 1000)
        assertEquals(1, cuts.size)                                // 0.1 s 的短停顿不压
        val c = cuts[0]
        val keep = sr * RvcBacklog.KEEP_MS / 1000
        assertTrue(c.first >= sr / 2 + keep - frame && c.last < sr / 2 + sr - keep)   // 停顿两头各留 60 ms
        for (i in c) assertTrue(kotlin.math.abs(pcm[i].toInt()) <= 3)               // 只删静音
        // want 限量：只删到够为止
        val part = RvcBacklog.planSilence(pcm, 480, 4800, frame, -60f, sr / 5, keep)
        assertEquals(4800, part.sumOf { it.last - it.first + 1 })
        // 门限以上的都是说话：什么都不删
        assertTrue(RvcBacklog.planSilence(speech(sr * 2), 0, Int.MAX_VALUE, frame, -60f, sr / 5, keep).isEmpty())
    }

    @Test fun compressKeepsSpeechIntact() {
        val a = speech(sr / 2, 9000); val b = speech(sr / 2, 7000)
        val ring = ShortRing(sr * 3)
        val all = a + quiet(sr) + b
        ring.write(all, 0, all.size)
        val removed = ring.compressSilence(480, Int.MAX_VALUE, sr / 100, -60f, sr / 5, sr * 60 / 1000, 480)
        assertTrue(removed > sr / 2)
        assertEquals(all.size - removed, ring.size())
        assertEquals(removed.toLong(), ring.trimmedSamples)
        val out = ShortArray(ring.size()); ring.read(out, 0, out.size)
        // 说话段一个样本都没少、没变
        for (i in a.indices) assertEquals(a[i], out[i])
        for (i in b.indices) assertEquals(b[i], out[out.size - b.size + i])
    }

    @Test fun speechDropHoldNearTargetOpen() {
        val hold = RvcBacklog.holdSamples(sr)
        assertEquals(sr * 4, hold)                                                                            // 断音反馈 12-22：2.5 s → 4 s
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.CAP_3, hold, block, sr, 5_000, hold = true))        // 放宽后 4 s 内不丢
        assertEquals(block, RvcBacklog.speechDrop(RvcBacklog.CAP_3, hold + 1, block, sr, 5_000, hold = true)) // 超出仍丢
        assertEquals(true, RvcBacklog.hold(0, Long.MAX_VALUE))      // 目标没在录
        assertEquals(true, RvcBacklog.hold(1, 1_999))               // 刚开麦
        assertEquals(false, RvcBacklog.hold(1, 2_000))
        assertEquals(false, RvcBacklog.hold(-1, 0))                 // 不知道：照旧
    }

    @Test fun speechDropOnlyBeyondLimit() {
        val lim3 = RvcBacklog.limitSamples(RvcBacklog.CAP_3, block)
        assertEquals(block * 3, lim3)
        assertEquals(block * 3 / 2, RvcBacklog.limitSamples(RvcBacklog.CAP_1_5, block))
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.CAP_3, lim3, block, sr, 5_000))            // 正好在上限：不丢
        assertEquals(block, RvcBacklog.speechDrop(RvcBacklog.CAP_3, lim3 + 1, block, sr, 5_000))    // 超一点：丢 1 块
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.OFF, block * 20, block, sr, 5_000))        // 关：永远不丢
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.CAP_3, block * 20, block, sr, 1_999))      // 开局宽限
        assertEquals(0, RvcBacklog.silenceWant(RvcBacklog.CAP_3, block * 3 / 2, block, 5_000))      // 1.5 块以内不压静音
        assertEquals(block * 3 / 2 + 1 - block, RvcBacklog.silenceWant(RvcBacklog.CAP_3, block * 3 / 2 + 1, block, 5_000))  // 超 1.5 块：追平到 1 块
        assertEquals(lim3 + 1 - block, RvcBacklog.silenceWant(RvcBacklog.CAP_3, lim3 + 1, block, 5_000))
        assertEquals(0, RvcBacklog.silenceWant(RvcBacklog.OFF, block * 20, block, 5_000))
    }

    /**
     * 持续过载（推理每块 330 ms、块长 300 ms，约 110%，同 log-1656 天玑实测量级），说话 2 s + 停顿 [pauseMs] 循环 120 s：
     * 3 块模式下积压被收住；停顿够多时说话段一点不丢，停顿不够才在积压超过上限时丢说话段
     */
    private fun overload(mode: Int, pauseMs: Int): Triple<Int, Long, Long> {
        val ring = ShortRing(sr * 3)
        val hop = 480
        var procFreeAt = 0L; var pending = 0; var t = 0L; var maxQueued = 0
        var speechDropped = 0L; var silenceCut = 0L
        val cycle = 2000 + pauseMs
        val tone = speech(hop)
        while (t < 120_000) {
            val inSpeech = (t % cycle) < 2000
            ring.write(if (inSpeech) tone else quiet(hop), 0, hop)
            t += 10
            if (t >= procFreeAt) {
                val need = block - pending
                pending += ring.read(ShortArray(need), 0, need)
                if (pending == block) {
                    pending = 0
                    val q = ring.size()
                    val want = RvcBacklog.silenceWant(mode, q, block, t)
                    val cut = if (want > 0) ring.compressSilence(480, want, sr / 100, -60f, sr / 5, sr * 60 / 1000, 480) else 0
                    silenceCut += cut
                    val d = RvcBacklog.speechDrop(mode, q - cut, block, sr, t)
                    if (d > 0) speechDropped += ring.spliceOut(480, d, 480)
                    procFreeAt = t + 330
                }
            }
            if (t > 10_000) maxQueued = maxOf(maxQueued, ring.size())
        }
        assertEquals("录音环不应被覆盖", 0L, if (mode == RvcBacklog.OFF) 0L else ring.overwrittenSamples)
        return Triple(maxQueued, speechDropped, silenceCut)
    }

    @Test fun sustainedOverloadBounded() {
        val lim = RvcBacklog.limitSamples(RvcBacklog.CAP_3, block)
        // 停顿 600 ms（占 23%）> 过载约 13%：只压静音（1.5 块起），说话段 0 丢弃，积压不超过上限 + 一次推理期间到达的录音
        val (q1, sp1, si1) = overload(RvcBacklog.CAP_3, 600)
        assertEquals(0L, sp1)
        assertTrue(si1 > 0)
        assertTrue("积压 ${q1 * 1000 / sr}ms", q1 <= lim + sr * 330 / 1000 + 480)
        // 没有停顿：只能在积压超过上限时丢说话段，积压同样被收住
        val (q2, sp2, si2) = overload(RvcBacklog.CAP_3, 0)
        assertEquals(0L, si2)
        assertTrue(sp2 > 0 && sp2 % block == 0L)
        assertTrue("积压 ${q2 * 1000 / sr}ms", q2 <= lim + sr * 330 / 1000 + 480)
        // 1.5 块：同样收住，上限更低
        val (q3, _, _) = overload(RvcBacklog.CAP_1_5, 0)
        assertTrue(q3 <= RvcBacklog.limitSamples(RvcBacklog.CAP_1_5, block) + sr * 330 / 1000 + 480)
    }

    @Test fun legacyAdmission() {
        // alpha.27：开始 2 s 内或稳态有余量容 3 块在途，否则 2 块
        assertEquals(3, Rvc27Admit.cap(1_000_000_000L, false))
        assertEquals(2, Rvc27Admit.cap(3_000_000_000L, false))
        assertEquals(3, Rvc27Admit.cap(3_000_000_000L, true))
        assertTrue(Rvc27Admit.headroom(200, 220, 8, 300))
        assertFalse(Rvc27Admit.headroom(200, 230, 8, 300))   // 超过 75%
        assertFalse(Rvc27Admit.headroom(100, 100, 7, 300))   // 样本不足 8 块
        val order = RvcBlockOrder()
        assertTrue(order.tryAcquire(block, 2) != null)
        assertTrue(order.tryAcquire(block, 2) != null)
        assertNull(order.tryAcquire(block, 2))                // 在途满：不等，直接返回（调用方丢块补静音）
        assertTrue(order.tryAcquire(block, 3) != null)
        order.finish(); order.finish(); order.finish()
        assertEquals(0, order.pending)
    }
}
