package com.taocrypt.micmask

/**
 * a16fix：录制预览回放结束时播放头没走到 written 的判断（纯逻辑，单测见 A16LiveFixTest）。
 *
 * AudioTrack 流模式下，最后不足一个混音周期的样本在 stop() 之前不一定被混音（AudioFlinger 等凑够一帧），
 * 播放头会停在 written 前面一点；随后 finally 里的 stop() 会把它们播完。ph-2017 20:17:24 差 672 样本（14 ms）就是这种。
 * 只有差得多（或没写完）才是真问题。
 */
object PreviewDrain {
    /** 容许的尾巴：一个混音周期上限 [TAIL_MS] */
    const val TAIL_MS = 40

    enum class Verdict { OK, TAIL, SHORT }

    fun judge(head: Long, written: Int, captured: Int, sampleRate: Int): Verdict {
        if (written != captured) return Verdict.SHORT   // 没写完：真问题
        if (head < 0L) return Verdict.TAIL                // 播放头读不到：只记信息
        val gap = written - head
        return when {
            gap <= 0L -> Verdict.OK
            gap <= sampleRate.toLong() * TAIL_MS / 1000 -> Verdict.TAIL
            else -> Verdict.SHORT
        }
    }
}
