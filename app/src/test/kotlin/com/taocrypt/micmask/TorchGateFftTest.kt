package com.taocrypt.micmask

import kotlin.math.abs

class TorchGateFftTest {
    @org.junit.Test fun realFftPreservesDcNyquistAndPhase() {
        for (fft in listOf(512, 1024, 2048, 4096)) {
            val gate = TorchGate(nFft = fft, prop = 0f)
            val n = 3 * fft + 17
            val inputs = listOf(
                FloatArray(n) { .25f },
                FloatArray(n) { if (it % 2 == 0) .75f else -.75f },
                FloatArray(n) { kotlin.math.sin(2 * Math.PI * 37 * it / fft).toFloat() },
                FloatArray(n) { if (it == fft / 2 || it == n - 1) -1f else 0f },
                FloatArray(n)
            )
            for (signal in inputs) {
                val expected = signal.clone()
                gate.process(signal, 0, signal)
                check(signal.indices.all { abs(signal[it] - expected[it]) < 1e-6f }) { "fft=$fft" }
            }
        }
    }

}
