package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** a16fix（ph-2017 alpha.16 真机日志）：重载合并队列、拖动节流最终值、试听尾巴判断、释放等待栈顶摘要（纯逻辑） */
class A16LiveFixTest {

    // ---------------------------------------------------------------- RetuneQueue

    @Test fun firstRequestSpawnsWorker() {
        val q = RetuneQueue()
        val r = q.request(seq = 10, nowNs = 0)
        assertTrue(r.spawn); assertNull(r.superseded); assertNull(r.busy)
        val j = q.begin()!!
        assertEquals(r.id, j.id); assertEquals(10L, j.seq); assertEquals(1, j.merged)
        assertNull("领走后没有排队的", q.begin())
        q.end(j.id)
        assertNull(q.running())
    }

    @Test fun ph2017SequenceOnlyOneWaits() {
        // 20:14:26.620 第一次（声码器 NPU + 音高 FCPE）开始做；26.962、54.386、55.650 又来三次
        val q = RetuneQueue()
        val a = q.request(1, 0); assertTrue(a.spawn)
        val ja = q.begin()!!                                     // 工作线程 A 持锁在做
        val b = q.request(2, 1); assertTrue("A 在做：B 要一个排队线程", b.spawn); assertEquals(ja.id, b.busy)
        val c = q.request(3, 2); assertFalse("已有排队线程：不再起", c.spawn); assertEquals(b.id, c.superseded)
        val d = q.request(4, 3); assertFalse(d.spawn); assertEquals(c.id, d.superseded); assertEquals(ja.id, d.busy)
        q.end(ja.id)
        val jb = q.begin()!!                                     // 排队线程拿到锁：领到最新的那次
        assertEquals(d.id, jb.id); assertEquals(4L, jb.seq); assertEquals(3, jb.merged)
        assertEquals("等锁时间从最早排队算", 1L, jb.queuedNs)
        assertNull(q.begin())
        q.end(jb.id)
        assertFalse(q.pending())
    }

    @Test fun staleEndDoesNotClearNewer() {
        val q = RetuneQueue()
        q.request(1, 0); val j1 = q.begin()!!
        q.end(j1.id)
        q.request(2, 0); val j2 = q.begin()!!
        q.end(j1.id)                                             // 重复 / 过期的 end 不影响正在做的
        assertEquals(j2.id, q.running())
    }

    @Test fun concurrentRequestsNeverMoreThanTwoWorkers() {
        // 用真线程 + 一把锁模拟 engineLock：任何时刻工作线程（在做 + 排队）不超过 2 个，最后一次请求一定被做到
        val q = RetuneQueue()
        val lock = Any()
        val live = AtomicInteger(); val peak = AtomicInteger()
        val done = java.util.Collections.synchronizedList(ArrayList<Long>())
        val pool = Executors.newCachedThreadPool()
        val callers = Executors.newFixedThreadPool(4)
        val seq = AtomicInteger()
        val go = CountDownLatch(1)
        repeat(200) {
            callers.execute {
                go.await()
                // 取号和登记一起做（注入进程里是 binder 线程按顺序 startSeq++ 再登记）
                val r = synchronized(q) { q.request(seq.incrementAndGet().toLong(), System.nanoTime()) }
                if (r.spawn) {
                    peak.accumulateAndGet(live.incrementAndGet(), ::maxOf)
                    pool.execute {
                        synchronized(lock) {
                            val j = q.begin()
                            if (j != null) { Thread.sleep(1); done += j.seq; q.end(j.id) }
                            live.decrementAndGet()
                        }
                    }
                }
            }
        }
        go.countDown()
        callers.shutdown(); assertTrue(callers.awaitTermination(20, TimeUnit.SECONDS))
        pool.shutdown(); assertTrue(pool.awaitTermination(20, TimeUnit.SECONDS))
        assertTrue("工作线程峰值 ${peak.get()}", peak.get() <= 2)
        assertFalse(q.pending())
        assertEquals("最后一次调整一定被做到", seq.get().toLong(), done.maxOrNull())
    }

    // ---------------------------------------------------------------- LatestThrottle

    @Test fun throttleFinalValueAlwaysOut() {
        // 20:13:37 UI 拖到 100%：注入进程 37.189 记了 38%，之后 1 s 内的值（含 100%）以前一个都不记
        val t = LatestThrottle<Int>(1000)
        assertEquals(38, t.offer(38, 0))
        assertNull(t.offer(60, 100)); assertNull(t.offer(100, 200))
        assertTrue(t.hasPending())
        assertNull("窗口没过不补", t.flush(500))
        assertEquals(100, t.flush(1050))
        assertFalse(t.hasPending())
        assertNull("补过了不重复", t.flush(5000))
    }

    @Test fun throttleFlushSkipsSameAsLast() {
        val t = LatestThrottle<Int>(1000)
        t.offer(50, 0); t.offer(70, 10); t.offer(50, 20)
        assertNull("压下的最终值与已记的相同：不重复记", t.flush(2000))
        assertFalse(t.hasPending())
    }

    @Test fun throttleFinishIgnoresWindow() {
        // App 侧：拖动约 100 ms 下发一次，松手无条件发最终值
        val t = LatestThrottle<Float>(100)
        assertEquals(0.62f, t.offer(0.62f, 0))
        assertNull(t.offer(0.13f, 30))
        assertEquals(1f, t.finish(1f, 40), 0f)
        assertFalse(t.hasPending())
        assertNull("松手后窗口重新计", t.offer(0.5f, 90))
        assertEquals(0.4f, t.offer(0.4f, 140))
    }

    // ---------------------------------------------------------------- PreviewDrain

    @Test fun previewTailIsNotAWarning() {
        // 20:17:24 head=40128 written=40800 captured=40800：差 672 样本 = 14 ms
        assertEquals(PreviewDrain.Verdict.TAIL, PreviewDrain.judge(40128, 40800, 40800, 48_000))
        assertEquals(PreviewDrain.Verdict.OK, PreviewDrain.judge(40800, 40800, 40800, 48_000))
        assertEquals(PreviewDrain.Verdict.OK, PreviewDrain.judge(40900, 40800, 40800, 48_000))
        assertEquals("差 40 ms 以内都算尾巴", PreviewDrain.Verdict.TAIL, PreviewDrain.judge(40800 - 1920, 40800, 40800, 48_000))
        assertEquals(PreviewDrain.Verdict.SHORT, PreviewDrain.judge(40800 - 1921, 40800, 40800, 48_000))
        assertEquals("没写完是真问题", PreviewDrain.Verdict.SHORT, PreviewDrain.judge(30000, 30000, 40800, 48_000))
        assertEquals("播放头读不到只记信息", PreviewDrain.Verdict.TAIL, PreviewDrain.judge(-1, 40800, 40800, 48_000))
    }

    // ---------------------------------------------------------------- ReleaseWait

    @Test fun releaseWaitTopSkipsNoise() {
        val f = listOf("OrtSession.run", "LiveRvc.runFcpe", "LiveRvc.runF0", "LiveRvc.swapF0Async\$lambda", "ThreadPoolExecutor.runWorker", "Thread.run")
        assertEquals("OrtSession.run < LiveRvc.runFcpe < LiveRvc.runF0", ReleaseWait.top(f, 3))
        assertEquals("（无）", ReleaseWait.top(listOf("Thread.run")))
        assertTrue(ReleaseWait.WARN_MS in 1_000L..10_000L)
    }
}
