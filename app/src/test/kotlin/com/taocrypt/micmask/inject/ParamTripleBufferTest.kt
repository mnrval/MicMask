package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ParamTripleBufferTest {
    @Test fun latestWinsAndPollOnce() {
        val b = ParamTripleBuffer(4); val d = FloatArray(4)
        assertFalse(b.poll(d))
        b.publish(floatArrayOf(1f, 1f, 1f, 1f)); b.publish(floatArrayOf(2f, 2f, 2f, 2f))
        assertTrue(b.poll(d)); assertArrayEquals(floatArrayOf(2f, 2f, 2f, 2f), d, 0f)
        assertFalse(b.poll(d))
        b.publish(floatArrayOf(3f, 3f), fill = floatArrayOf(0f, 0f, 9f, 9f))
        assertTrue(b.poll(d)); assertArrayEquals(floatArrayOf(3f, 3f, 9f, 9f), d, 0f)
    }

    /** 多个写线程并发写「整段同值」的数组，读线程每次读到的必须整段同值（不撕裂），且最后一定读到最后写入的值 */
    @Test fun concurrentWritersNeverTear() {
        val n = 48; val b = ParamTripleBuffer(n)
        val stop = AtomicBoolean(false); val torn = AtomicInteger(0); val reads = AtomicInteger(0)
        val start = CountDownLatch(1)
        val writers = (0 until 4).map { w -> Thread {
            start.await(); val a = FloatArray(n)
            for (k in 1..50_000) { val v = (w * 1_000_000 + k).toFloat(); java.util.Arrays.fill(a, v); b.publish(a) }
        } }
        val reader = Thread {
            start.await(); val d = FloatArray(n)
            while (!stop.get()) if (b.poll(d)) {
                reads.incrementAndGet()
                for (i in 1 until n) if (d[i] != d[0]) { torn.incrementAndGet(); break }
            }
        }
        writers.forEach { it.start() }; reader.start(); start.countDown()
        writers.forEach { it.join() }; stop.set(true); reader.join()
        assertEquals(0, torn.get())
        assertTrue(reads.get() > 0)
        b.publish(FloatArray(n) { 7f }); val d = FloatArray(n)
        assertTrue(b.poll(d)); assertTrue(d.all { it == 7f })
    }
}
