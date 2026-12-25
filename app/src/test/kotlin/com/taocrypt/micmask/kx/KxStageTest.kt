package com.taocrypt.micmask.kx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KxStage 的句柄交换：arm64 Android 的堆指针带 TBI 标签（高字节 0xB4），转成 jlong 是负数。
 * test5 用「> 0 才是句柄」判断，真机上机架从不运行；这里用假后端发负数句柄回归。
 */
class KxStageTest {
    private class Fake : KxBackend {
        var next = 0xB400_007A_1234_5000uL.toLong()
        val live = HashSet<Long>(); val freed = ArrayList<Long>(); val ran = ArrayList<Long>()
        override val available = true
        override fun create(img: IntArray): Long { next += 0x40; live += next; return next }
        override fun free(h: Long) { assertTrue("double free $h", live.remove(h)); freed += h }
        override fun process(h: Long, buf: FloatArray, n: Int) { assertTrue(h in live); ran += h; for (i in 0 until n) buf[i] *= 0.5f }
        override fun push(h: Long, cmds: IntArray) = cmds.size / 4
        override fun instr(h: Long) = 10L
    }

    @Test fun taggedNegativeHandleRuns() {
        val be = Fake(); val st = KxStage(be)
        assertTrue(st.load(intArrayOf(1)))
        val h1 = st.latestHandle(); assertTrue("句柄应为负（带标签）", h1 < 0)
        st.setOn(true)
        val buf = FloatArray(480) { 0.4f }
        st.process(buf, 480)
        assertEquals(h1, st.current)
        assertEquals(0.2f, buf[0], 0f)
        // 换一套：旧的交回 Binder 线程释放
        assertTrue(st.load(intArrayOf(2))); val h2 = st.latestHandle()
        st.process(buf, 480); assertEquals(h2, st.current); assertEquals(listOf(h1, h2), be.ran)
        assertTrue(st.load(intArrayOf(3))); val h3 = st.latestHandle()
        assertTrue(h1 in be.freed)               // load 时回收上一次退下来的
        // 卸载
        assertTrue(st.load(null)); assertTrue(h3 in be.freed)   // 没被音频线程取走的 pending 直接释放
        val b2 = FloatArray(480) { 0.4f }; st.process(b2, 480)
        assertEquals(0L, st.current); assertEquals(0.4f, b2[0], 0f)
        val d = st.diag()!!
        assertTrue(d, d.contains("on=0"))
        st.release(); assertTrue(be.live.isEmpty())
    }

    @Test fun diagReportsRunningBlocks() {
        val st = KxStage(Fake())
        assertEquals(null, st.diag())
        st.load(intArrayOf(1)); st.setOn(true)
        repeat(3) { st.process(FloatArray(480) { 0.5f }, 480) }
        val d = st.diag()!!
        assertTrue(d, d.contains("on=1") && d.contains("运行=3 块") && d.contains("改动块 3/3") && d.contains("句柄=0xb400"))
    }
}
