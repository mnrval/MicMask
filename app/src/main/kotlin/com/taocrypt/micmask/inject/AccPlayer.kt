package com.taocrypt.micmask.inject

import java.nio.ShortBuffer

/**
 * test13：导入伴奏的播放器（注入线程）。素材是 App 解码好的 48k 单声道 s16le，shell 侧 mmap 成 [ShortBuffer]（不拷贝、不占堆）。
 * 每块 [read] 出「未延后」的伴奏：耳返总线立刻放它，发送总线由 [ConsoleMix] 的延迟线延后，二者样本级对齐。
 *
 * 控制（Binder 线程）：[load] 换素材（音频线程下一块取走）、[play] / [pause]、[seek]、[loop]、[volume]。
 * 播放 / 暂停 / 跳转都有 5 ms 渐变，不咔哒。音频线程不分配、不加锁。纯 Kotlin，JVM 单测直接跑。
 */
class AccPlayer(private val sr: Int = 48000) {
    @Volatile private var pending: ShortBuffer? = null
    @Volatile private var pendingSet = false
    private var buf: ShortBuffer? = null
    /** 素材长度（样本），Binder 侧在 load 时写 */
    @Volatile var length = 0; private set
    /** 当前播放位置（样本），音频线程写 */
    @Volatile var position = 0; private set
    @Volatile var playing = false; private set
    @Volatile var looping = false
    @Volatile var vol = 1f
    @Volatile private var seekTo = -1
    private var fade = 0f
    private val step = 1f / (sr / 200)
    /** 跳转：先淡出到 0 再换位置再淡入 */
    private var seekPending = -1

    fun load(b: ShortBuffer?) { length = b?.limit() ?: 0; playing = false; pending = b; pendingSet = true; seekTo = 0 }
    fun play() { if (length > 0) { if (position >= length) seekTo = 0; playing = true } }
    fun pause() { playing = false }
    fun seek(sample: Int) { seekTo = sample.coerceIn(0, maxOf(0, length - 1)) }
    val loaded: Boolean get() = length > 0

    /** 音频线程：读 [n] 个样本进 [dst]（-1..1，已乘音量）。返回 true = 本块有伴奏 */
    fun read(dst: FloatArray, n: Int): Boolean {
        if (pendingSet) { pendingSet = false; buf = pending; pending = null; position = 0; fade = 0f; seekPending = -1 }
        val b = buf
        val sk = seekTo
        if (sk >= 0) { seekTo = -1; if (fade <= 0f || !playing) { position = sk; seekPending = -1 } else seekPending = sk }
        val want = playing && seekPending < 0
        if (b == null || (!want && fade <= 0f)) {
            if (seekPending >= 0) { position = seekPending; seekPending = -1 }
            return false
        }
        val len = b.limit()
        var pos = position
        var f = fade
        val g = vol / 32768f
        for (i in 0 until n) {
            f = if (want) (if (f < 1f) minOf(1f, f + step) else 1f) else maxOf(0f, f - step)
            if (pos >= len) { if (looping && len > 0) pos = 0 else { dst[i] = 0f; if (want) { playing = false }; continue } }
            dst[i] = if (f > 0f) b.get(pos) * g * f else 0f
            pos++
        }
        fade = f
        if (seekPending >= 0 && f <= 0f) { pos = seekPending; seekPending = -1 }
        position = pos
        return true
    }
}
