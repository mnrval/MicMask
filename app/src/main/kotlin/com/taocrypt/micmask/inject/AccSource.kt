package com.taocrypt.micmask.inject

import android.content.Context
import android.media.AudioManager

/** test14：伴奏抓取的一条路径（scrcpy 方式 [AccCapture] / Quve 方式 [AccCaptureQuve]），都在注入进程里跑、写各自的 [FloatSpsc] */
interface AccSource {
    /** [AccCapPath] */
    val path: Int
    /** AccCapture.ST_* */
    val status: Int
    val note: String
    /** 本机还能听到原声（系统照常外放 / 本路径自己回放）；false = 调音台把抓到的伴奏强制混进耳返 */
    val renderKept: Boolean
    /** 这次 start 之后抓到过非零声音（自动回退记住「上次能用的方式」） */
    val heard: Boolean
    /** Binder / 控制线程：注册并开始抓取；失败返回原因 */
    fun start(ctx: Context, audioManager: AudioManager, include: IntArray, exclude: IntArray): String?
    /** 注入线程：读一块；false = 没在抓 */
    fun read(dst: FloatArray, n: Int): Boolean
    fun stop()
}

/**
 * 「别的 App 有没有在放媒体」：读 getActivePlaybackConfigurations，只看已开始的媒体 / 游戏 / 未知用途播放，去掉 [exclude] 里的 uid
 * （本进程的耳返、Quve 方式的回放 AudioTrack 都是 USAGE_MEDIA，isMusicActive 会一直是 true）；[include] 非空时只看这些 uid。
 * 读不到 uid / 状态（@SystemApi 反射失败）时返回 null，调用方再退回 isMusicActive。
 */
object AccPlayWatch {
    private const val PLAYER_STATE_STARTED = 2
    /** 抓取线程每 10 ms 一块，查询是 binder 调用：至多每 500 ms 查一次 */
    class Throttle(private val q: () -> Boolean) {
        private var at = 0L; private var v = false
        fun get(now: Long): Boolean { if (now - at > 500_000_000L) { at = now; v = q() }; return v }
    }
    fun othersPlaying(am: AudioManager?, exclude: IntArray, include: IntArray): Boolean? = runCatching {
        val m = am ?: return null
        val list = m.activePlaybackConfigurations
        if (list.isEmpty()) return false
        val cls = android.media.AudioPlaybackConfiguration::class.java
        val gUid = cls.getMethod("getClientUid"); val gSt = cls.getMethod("getPlayerState")
        list.any { c ->
            val uid = gUid.invoke(c) as Int
            val st = gSt.invoke(c) as Int
            val u = c.audioAttributes.usage
            st == PLAYER_STATE_STARTED && u in CAPTURED_USAGES && uid !in exclude && (include.isEmpty() || uid in include)
        }
    }.getOrNull()
}
