package com.taocrypt.micmask

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.taocrypt.micmask.inject.AccPlayer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** 伴奏播放状态（App 内调音台卡 / 调音台悬浮窗显示用）：[lenMs] = 0 表示没载入 */
data class AccPlay(val playing: Boolean, val posMs: Int, val lenMs: Int)

/**
 * test16：未在变声（注入进程没在跑）时，在 App 进程里本地预览播放导入的伴奏（files/acc/<id>.pcm，48k 单声道 s16le）。
 * 播放逻辑（渐变、跳转、单曲循环、音量）直接复用注入进程的 [AccPlayer]；输出走本机 AudioTrack（媒体音量）。
 * 开始变声时由 [handoff] 停掉并交出当前位置，改由注入进程接着播，两边不会同时出声。
 * 音量与调音台「伴奏音量」一致（0..1.5，超过 1 时软件增益 + 削顶）。没在播放约 1 s 后自动释放 AudioTrack。
 */
object AccPreview {
    const val SR = 48000
    private const val BLOCK = 960   // 20 ms
    @Volatile private var player = AccPlayer(SR)
    @Volatile private var path = ""
    @Volatile var vol = 1f
        set(v) { field = v; player.vol = v }
    @Volatile var looping = false
        set(v) { field = v; player.looping = v }
    private var thread: Thread? = null

    val loaded: Boolean get() = path.isNotEmpty() && player.loaded
    val loadedPath: String get() = path
    val playing: Boolean get() = player.playing

    fun state(): AccPlay? {
        val p = player
        if (path.isEmpty() || !p.loaded) return null
        return AccPlay(p.playing, (p.position.toLong() * 1000 / SR).toInt(), (p.length.toLong() * 1000 / SR).toInt())
    }

    /** 载入 [f]（同一文件已载入则不动）；失败返回 false */
    @Synchronized fun load(f: File): Boolean {
        if (f.path == path && player.loaded) return true
        val sb = runCatching {
            RandomAccessFile(f, "r").use { raf ->
                raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length() and 1L.inv()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            }
        }.getOrElse { L.w("伴奏预览载入失败：${it.message}"); return false }
        val p = AccPlayer(SR).apply { vol = this@AccPreview.vol; looping = this@AccPreview.looping; load(sb) }
        player = p; path = f.path
        return p.loaded
    }

    @Synchronized fun unload() { player.pause(); player = AccPlayer(SR); path = "" }

    @Synchronized fun play() {
        val p = player
        if (!p.loaded) return
        p.play()
        if (thread?.isAlive != true) thread = Thread(::loop, "acc-preview").apply { isDaemon = true; start() }
    }

    fun pause() = player.pause()

    fun seekMs(ms: Int) { val p = player; if (p.loaded) p.seek((ms.toLong() * SR / 1000).toInt()) }

    /** 开始变声时调用：停掉本地预览并卸载；返回 本地正在播放的位置（ms），没在播放（或不是 [curPath] 这首）返回 null */
    @Synchronized fun handoff(curPath: String): Int? {
        val p = player
        val pos = if (p.playing && path == curPath) (p.position.toLong() * 1000 / SR).toInt() else null
        unload()
        return pos
    }

    private fun loop() {
        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setBufferSizeInBytes(maxOf(minBuf, BLOCK * 4 * 4)).setTransferMode(AudioTrack.MODE_STREAM).build()
        }.getOrElse { L.w("伴奏预览 AudioTrack 创建失败：${it.message}"); player.pause(); synchronized(this) { thread = null }; return }
        val buf = FloatArray(BLOCK)
        var idle = 0
        try {
            track.play()
            while (true) {
                val p = player
                val has = p.read(buf, BLOCK)
                if (!has) {
                    java.util.Arrays.fill(buf, 0f)
                    if (!p.playing && ++idle > 50) synchronized(this) { if (!player.playing) { thread = null; return } else idle = 0 }
                } else {
                    idle = 0
                    for (i in 0 until BLOCK) buf[i] = buf[i].coerceIn(-1f, 1f)
                }
                if (track.write(buf, 0, BLOCK, AudioTrack.WRITE_BLOCKING) < 0) { player.pause(); synchronized(this) { thread = null }; return }
            }
        } catch (t: Throwable) {
            L.w("伴奏预览播放出错：${t.message}"); player.pause(); synchronized(this) { thread = null }
        } finally {
            runCatching { track.stop() }; runCatching { track.release() }
        }
    }
}
