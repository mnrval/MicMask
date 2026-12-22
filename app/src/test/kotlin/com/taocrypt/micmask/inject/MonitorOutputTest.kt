package com.taocrypt.micmask.inject

import com.taocrypt.micmask.MonQueue
import com.taocrypt.micmask.PlayoutAligner
import org.junit.Test

class MonitorOutputTest {
    @Test fun shortAndZeroWritesPreservePcmAcrossWrapAndAdvanceOnlyAcceptedEchoSamples() {
        val a = PlayoutAligner(48000)
        val output = MonitorOutput(MonQueue(), a, 1597)
        val original = ShortArray(480 * 40) { (it + 31).toShort() }
        val actual = ShortArray(original.size)
        var received = 0
        var writes = 0
        repeat(40) { i ->
            val f = original.copyOfRange(i * 480, (i + 1) * 480)
            val before = f.clone()
            // Unknown playback position bypasses MonQueue's intentional startup trim.
            check(output.offer(f, 480, -1, false) { p, at, count ->
                val accepted = when (writes++ % 7) {
                    0 -> if (i < 35) 0 else count
                    1 -> if (i < 35) minOf(127, count) else count
                    else -> count
                }
                p.copyInto(actual, received, at, at + accepted)
                received += accepted
                accepted
            })
            check(before.contentEquals(f))
            check(a.written == received.toLong())
            check(received + output.pending == (i + 1) * 480)
        }
        check(output.partialWrites > 0 && output.pending == 0 && output.dropped == 0L)
        check(actual.contentEquals(original))
    }

    @Test fun zeroPaddingAndReplacementAgreeWithPlaybackClock() {
        val a = PlayoutAligner(48000)
        val output = MonitorOutput(MonQueue(), a, 4800)
        val f = ShortArray(480) { 123 }
        check(output.offer(f, 480, 0, false) { _, _, n -> n })
        check(output.offer(f, 480, 480, true) { p, at, n ->
            check(n == 2400 && (0 until 1920).all { p[at + it] == 0.toShort() })
            100
        })
        check(a.written == 580L && output.pending == 2300)
        check(!output.offer(f, 480, 480, false) { _, _, _ -> -6 })
        output.reset()
        check(a.written == 0L && output.pending == 0)
        repeat(11) { check(output.offer(f, 480, -1, false) { _, _, _ -> 0 }) }
        check(output.pending == 4800 && output.dropped == 480L)

        output.reset()
        repeat(11) { check(output.offer(f, 480, 0, false) { _, _, _ -> 0 }) }
        check(output.pending == 1920 && output.dropped == 0L)
    }
}
