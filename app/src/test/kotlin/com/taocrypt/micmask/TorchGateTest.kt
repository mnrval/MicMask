package com.taocrypt.micmask

import micmask.core.BenchmarkSpeech
import kotlin.math.abs

class TorchGateTest {
    @org.junit.Test fun incrementalDenoiseKeepsOnlyRealOverlap() {
        val n = 48_960
        val reference = TorchGate()
        val gate = TorchGate()
        val history = FloatArray(n) { Float.NaN }
        val expected = FloatArray(n)
        val window = FloatArray(n)
        val random = kotlin.random.Random(421)
        // 48,000 after a missed 500 ms block, 57,600 after three missed 300 ms blocks.
        val advances = listOf(14400, 14400, 12000, 24000, 28800, 43200, 46912, 46913,
            48000, 48959, 48960, 57600, 14400, 14400)
        for ((i, advance) in advances.withIndex()) {
            val count = if (i == 0) n else minOf(n, advance)
            val keep = n - count
            window.copyInto(window, 0, count)
            for (j in keep until n) window[j] = random.nextFloat() - .5f
            val snapshot = window.clone()
            val offset = maxOf(0, keep - 2048)
            val context = keep - offset
            val y = reference.process(window.copyOfRange(offset, n), if (i == 0) 2048 else context)
            expected.copyInto(expected, 0, count)
            y.copyInto(expected, keep, context)
            check(gate.appendWindow(window, history, advance, i == 0) === history)
            check(window.contentEquals(snapshot))
            check(history.contentEquals(expected)) { "advance=$advance" }
        }
    }

    @org.junit.Test fun noOldSpeechAfterCompleteWindowReplacement() {
        val gate = TorchGate()
        val history = FloatArray(48_960)
        gate.appendWindow(FloatArray(history.size) { .5f }, history, 14_400, true)
        check(history.takeLast(2048).any { it != 0f })
        gate.appendWindow(FloatArray(history.size), history, 57_600, false)
        check(history.all { it == 0f })
    }

    @org.junit.Test fun verifiesTorchGate() {
        val pcm = BenchmarkSpeech.read48k()
        val x = FloatArray(16_448) { pcm[it + 13_000] / 32768f }
        val silent = FloatArray(26_400)
        val gate = TorchGate()
        val first = gate.process(x, 2048)
        val copy = first.copyOf()
        check(first.all { it.isFinite() } && first.any { abs(it) > .001f })
        check(gate.process(silent).all { it == 0f })
        gate.process(x, 2048)
        check(first.contentEquals(copy))
        gate.reset()
        check(first.contentEquals(gate.process(x, 2048)))

        // A 0-strength mask reconstructs the original samples including the reflected boundaries.
        val identity = TorchGate(prop = 0f)
        val inplace = TorchGate()
        val reference = TorchGate()
        for (n in listOf(0, 1, 1024, 1025, 14048, 16448, 16800, 26400, 16_448)) {
            val data = FloatArray(n) { pcm[50_000 + it] / 32768f }
            if (n > 0) { data[0] = 1f; data[n - 1] = -1f }
            val actual = identity.process(data, 2048)
            check(actual !== data && actual.size == n)
            check(data.indices.all { abs(data[it] - actual[it]) < 1e-6f })
            val expected = reference.process(data, 2048)
            check(inplace.process(data, 2048, data) === data && data.contentEquals(expected))
        }
        println("TorchGate: finite speech, silence, retained ownership, reset, length changes, boundaries and bit-exact in-place output passed")
    }
}
