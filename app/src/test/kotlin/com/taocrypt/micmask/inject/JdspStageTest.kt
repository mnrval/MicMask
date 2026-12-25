package com.taocrypt.micmask.inject

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM 下 libjamesdsp 加载不了（available=false）：开着也只是直通；这里测并发下发 / 旁路清零逻辑不抛异常、不改信号 */
class JdspStageTest {
    @Test fun concurrentSetWhileProcessing() {
        val st = JdspStage(48000)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val audio = Thread { val a = FloatArray(480); while (!stop.get()) { java.util.Arrays.fill(a, 0.1f); st.process(a, 480); check(a.all { it == 0.1f }) } }
        audio.start()
        val ws = (0 until 3).map { t -> Thread { for (k in 0 until 3000) st.set(JdspCfg(on = k % 7 != 0, bassOn = true, bassGain = (k % 15).toFloat(), liveOn = k % 11 == 0, live = "@sample\nspl0=spl0;$t$k")) } }
        ws.forEach { it.start() }; ws.forEach { it.join() }
        Thread.sleep(300)
        stop.set(true); audio.join()
    }

    @Test fun guardRearmOnTurnOn() {
        val st = JdspStage(48000)
        st.set(JdspCfg(on = true)); st.process(FloatArray(480), 480)
        val g = st.guard
        repeat(g.warmupWindows + g.limit) { g.feed(g.windowNs, g.windowNs) }
        assertTrue(g.bypassed)
        st.set(JdspCfg(on = true, post = 3f)); st.process(FloatArray(480), 480)
        assertTrue(g.bypassed)                       // 调参数不清零
        st.set(JdspCfg(on = false)); st.set(JdspCfg(on = true))
        st.process(FloatArray(480), 480)
        assertFalse(g.bypassed)                      // 关掉再打开：清零
    }
}
