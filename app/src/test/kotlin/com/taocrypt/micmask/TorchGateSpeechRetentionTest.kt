package com.taocrypt.micmask

import kotlin.math.*
import kotlin.random.Random
import org.junit.Test

class TorchGateSpeechRetentionTest {
    private fun rms(x: FloatArray) = sqrt(x.sumOf { it.toDouble() * it } / x.size)

    @Test fun sustainedVoiceIsNotLearnedAsNoise() {
        val random = Random(1912)
        val n = 14400
        val noise = FloatArray(n) { (random.nextFloat() - .5f) * .001f }
        val gate = TorchGate()
        repeat(8) { gate.process(noise) }
        val ratios = mutableListOf<Double>()
        repeat(100) { block ->
            val x = FloatArray(n) { i ->
                val t = (block * n + i) / 48000.0
                val envelope = .7 + .3 * sin(2 * PI * 3.7 * t)
                (envelope * (.12 * sin(2 * PI * 180 * t) + .06 * sin(2 * PI * 360 * t) +
                    .03 * sin(2 * PI * 720 * t))).toFloat() + noise[i]
            }
            ratios += rms(gate.process(x)) / rms(x)
        }
        val first = ratios.take(3).average()
        val last = ratios.takeLast(3).average()
        println("RETENTION sustained first=$first last=$last at3s=${ratios[9]} at6s=${ratios[19]} at9s=${ratios[29]}")
        check(first > .8 && last > first * .8) { "Unchanged voice faded: $first -> $last" }
        val quiet = rms(gate.process(noise)) / rms(noise)
        println("RETENTION noiseAfterVoice=$quiet")
        check(quiet < .5) { "Noise filtering was lost: $quiet" }
        repeat(8) { gate.process(FloatArray(n)) }
        val onset = FloatArray(n) { i -> (.12 * sin(2 * PI * 180 * i / 48000.0)).toFloat() }
        val afterPause = rms(gate.process(onset)) / rms(onset)
        check(afterPause > .8) { "Voice after silence was suppressed: $afterPause" }
        println("RETENTION afterPause=$afterPause")
    }

    @Test fun backgroundNoiseAfterDigitalSilenceCanStillBeLearned() {
        for (colored in listOf(false, true)) {
            val random = Random(2212)
            val gate = TorchGate()
            repeat(8) { gate.process(FloatArray(14400)) }
            var state = 0f
            val ratios = List(100) {
                val x = FloatArray(14400) {
                    val white = (random.nextFloat() - .5f) * .01f
                    if (colored) { state += .25f * (white - state); state } else white
                }
                rms(gate.process(x)) / rms(x)
            }
            println("RETENTION noiseAfterSilence colored=$colored first=${ratios.first()} last=${ratios.last()}")
            check(ratios.takeLast(3).average() < .5) { "Noise was never learned after silence, colored=$colored" }
        }
    }
}
