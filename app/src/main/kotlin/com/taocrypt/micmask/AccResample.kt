package com.taocrypt.micmask

/**
 * test13：导入伴奏的流式重采样（任意采样率 → 48 kHz 单声道）。4 点 Hermite 插值；降采样时先过两级二阶低通（截止约 0.45 × 目标采样率）防混叠。
 * 纯 Kotlin，JVM 单测直接跑。输出分块交给 [sink]（数组可复用，回调里用完即可）。
 */
class AccResample(private val inRate: Int, private val outRate: Int = 48000) {
    private val step = inRate.toDouble() / outRate
    private var buf = FloatArray(8192)
    private var len = 1          // buf[0] = 前置的 0（让第一个真实样本也有左邻）
    private var pos = 1.0
    private val out = FloatArray(4096)
    private var on = 0
    private val lp = if (inRate > outRate) arrayOf(Lp2(0.45 * outRate / inRate), Lp2(0.45 * outRate / inRate)) else null

    private class Lp2(fc: Double) {
        private val b0: Float; private val b1: Float; private val b2: Float; private val a1: Float; private val a2: Float
        private var z1 = 0f; private var z2 = 0f
        init {
            val w = 2 * Math.PI * fc; val c = Math.cos(w); val al = Math.sin(w) / (2 * 0.7071); val a0 = 1 + al
            b0 = ((1 - c) / 2 / a0).toFloat(); b1 = ((1 - c) / a0).toFloat(); b2 = b0; a1 = (-2 * c / a0).toFloat(); a2 = ((1 - al) / a0).toFloat()
        }
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
    }

    fun push(x: FloatArray, n: Int, sink: (FloatArray, Int) -> Unit) {
        if (inRate == outRate) { var i = 0; while (i < n) { val m = minOf(out.size, n - i); System.arraycopy(x, i, out, 0, m); sink(out, m); i += m }; return }
        if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n))
        for (i in 0 until n) { var v = x[i]; if (lp != null) { v = lp[0].run(v); v = lp[1].run(v) }; buf[len + i] = v }
        len += n
        while (pos + 2 < len) {
            val i = pos.toInt(); val f = (pos - i).toFloat()
            val xm = buf[i - 1]; val x0 = buf[i]; val x1 = buf[i + 1]; val x2 = buf[i + 2]
            val c1 = 0.5f * (x1 - xm); val c2 = xm - 2.5f * x0 + 2f * x1 - 0.5f * x2; val c3 = 0.5f * (x2 - xm) + 1.5f * (x0 - x1)
            out[on++] = ((c3 * f + c2) * f + c1) * f + x0
            if (on == out.size) { sink(out, on); on = 0 }
            pos += step
        }
        val keep = pos.toInt() - 1
        if (keep > 0) { System.arraycopy(buf, keep, buf, 0, len - keep); len -= keep; pos -= keep }
    }

    /** 收尾：补 3 个 0 把剩下的插值算完，交出最后一块 */
    fun flush(sink: (FloatArray, Int) -> Unit) {
        if (inRate != outRate) push(FloatArray(3), 3, sink)
        if (on > 0) { sink(out, on); on = 0 }
    }
}
