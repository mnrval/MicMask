package com.taocrypt.micmask.inject

/**
 * 单生产者单消费者的 float 环形缓冲（无锁、不分配）：抓取线程写、注入线程读。
 * 读端保持一个小目标积压：不够一块时缺的补 0（返回实际读到的数），积压超过 [maxFill] 时丢掉最旧的，回到 [keepFill]。
 */
class FloatSpsc(cap: Int) {
    private val buf = FloatArray(cap)
    private val size = cap
    @Volatile private var w = 0L
    @Volatile private var r = 0L
    /** 写端：写满时丢新数据（读端会追上来）；返回写入数 */
    fun write(src: FloatArray, n: Int): Int {
        val wr = w; val free = size - (wr - r).toInt()
        val m = minOf(n, free)
        var p = (wr % size).toInt()
        for (i in 0 until m) { buf[p] = src[i]; p++; if (p == size) p = 0 }
        w = wr + m
        return m
    }
    fun available(): Int = (w - r).toInt()
    /** 读端：读 [n] 个进 [dst]，不够补 0；返回真实读到的数 */
    fun read(dst: FloatArray, n: Int, maxFill: Int, keepFill: Int): Int {
        var rd = r
        val av = (w - rd).toInt()
        if (av > maxFill) { rd += (av - keepFill).toLong(); r = rd }
        val m = minOf(n, (w - rd).toInt())
        var p = (rd % size).toInt()
        for (i in 0 until m) { dst[i] = buf[p]; p++; if (p == size) p = 0 }
        for (i in m until n) dst[i] = 0f
        r = rd + m
        return m
    }
    fun clear() { r = w }
}
