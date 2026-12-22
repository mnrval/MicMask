package com.taocrypt.micmask.inject

import org.junit.Assert.*
import org.junit.Test

class PcmWriteTest {
    @Test fun replacementPublishedDuringWritePreservesUnwrittenTail() {
        for (failure in listOf(-6, -3)) for (throws in listOf(true, false)) {
            val old = Any()
            val fresh = Any()
            val current = java.util.concurrent.atomic.AtomicReference(old)
            val captured = java.util.concurrent.CountDownLatch(1)
            val retired = java.util.concurrent.CountDownLatch(1)
            val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
            val delivered = ArrayList<Int>()
            try {
                val result = executor.submit<Int> {
                    var selected = old
                    writePcmFully(12, { offset, count ->
                        writePcmOnCurrentTrack(selected, { current.get() }, -6) { active ->
                            selected = active
                            if (active === old && offset > 0) {
                                captured.countDown()
                                check(retired.await(5, java.util.concurrent.TimeUnit.SECONDS))
                                if (throws) throw IllegalStateException("Unable to retrieve AudioTrack pointer for write()")
                                failure
                            } else {
                                val n = if (active === old) 4 else count
                                delivered.addAll(offset until offset + n)
                                n
                            }
                        }
                    }, { error("Published replacement must not need rebuilding") })
                }
                assertTrue(captured.await(5, java.util.concurrent.TimeUnit.SECONDS))
                current.set(fresh)
                retired.countDown()
                assertEquals(12, result.get(5, java.util.concurrent.TimeUnit.SECONDS).toInt())
                assertEquals((0 until 12).toList(), delivered)
            } finally { retired.countDown(); executor.shutdownNow() }
        }
    }

    @Test fun deadReplacementIsNotRetriedForever() {
        val old = Any()
        val fresh = Any()
        var writes = 0
        assertEquals(-6, writePcmOnCurrentTrack(old, { fresh }, -6) {
            writes++
            throw IllegalStateException("released")
        })
        assertEquals(2, writes)
        assertEquals(-6, writePcmOnCurrentTrack(old, { old }, -6) { -6 })
        assertEquals(-6, writePcmOnCurrentTrack(old, { null }, -6) { -6 })
    }

    @Test fun successfulWritesAndArgumentErrorsKeepTheirMeaning() {
        val track = Any()
        assertEquals(8, writePcmOnCurrentTrack(track, { error("No handoff expected") }, -6) { 8 })
        assertEquals(-2, writePcmOnCurrentTrack(track, { track }, -6) { -2 })
        val invalid = IllegalArgumentException("unsupported write mode")
        try {
            writePcmOnCurrentTrack(track, { track }, -6) { throw invalid }
            fail("Argument errors must reach the existing fallback")
        } catch (actual: IllegalArgumentException) { assertSame(invalid, actual) }
    }

    @Test fun shortWritesDeliverEachByteExactlyOnce() {
        val delivered = ArrayList<Int>()
        assertEquals(12, writePcmFully(12, { offset, count ->
            val n = minOf(4, count)
            delivered.addAll(offset until offset + n)
            n
        }, { error("No recovery expected") }))
        assertEquals((0 until 12).toList(), delivered)
    }

    @Test fun recoveryDoesNotReplayAnAlreadyWrittenPrefix() {
        val returns = ArrayDeque(listOf(4, -6, 8))
        val delivered = ArrayList<Int>()
        var recoveries = 0
        assertEquals(12, writePcmFully(12, { offset, count ->
            returns.removeFirst().also { n ->
                check(n <= count)
                if (n > 0) delivered.addAll(offset until offset + n)
            }
        }, { recoveries++; true }))
        assertEquals(1, recoveries)
        assertEquals((0 until 12).toList(), delivered)
    }

    @Test fun repeatedZeroOrFailureTerminatesInsteadOfHanging() {
        for (failure in listOf(0, -6)) {
            var writes = 0
            var recoveries = 0
            assertEquals(failure, writePcmFully(8, { _, _ -> writes++; failure }, { recoveries++; true }))
            assertEquals(2, writes)
            assertEquals(1, recoveries)
        }
    }

    @Test fun fullWriteAndEmptyInputNeedNoRecovery() {
        assertEquals(8, writePcmFully(8, { offset, count -> assertEquals(0, offset); count }, { false }))
        assertEquals(0, writePcmFully(0, { _, _ -> error("Empty input") }, { false }))
    }
}
