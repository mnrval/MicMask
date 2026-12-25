package micmask.core

import kotlin.random.Random
import org.junit.Test

class FcpeSlidingTest {
    @Test fun reusedSpectrumMatchesWholeWindowsAcrossGaps() {
        val random = Random(411)
        val signal = FloatArray(100_000) { random.nextFloat() - .5f }
        val sliding = FcpeMel.Sliding()
        var offset = 0
        for (advance in listOf(0, 4800, 9600, 14400, 19200, 4801, 4800)) {
            offset += advance
            val window = signal.copyOfRange(offset, offset + 16320)
            if (advance == 4801) window[123] += .1f
            check(FcpeMel.logMel(window).contentEquals(sliding.borrowLogMel(window, advance)))
        }
        sliding.reset()
        val window = signal.copyOfRange(0, 16320)
        check(FcpeMel.logMel(window).contentEquals(sliding.borrowLogMel(window, 0)))
    }
}
