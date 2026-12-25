package com.taocrypt.micmask

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 页面内试听：直接走扬声器/耳机（媒体通道），不进麦克风。
 * AudioTrack 的 play / write / stop / release 都在播放线程里做（以前 UI 线程在阻塞 write 期间 release，有并发崩溃隐患）；
 * UI 线程的 stop() 只把代数加一，并对当前持有的音轨 pause()（线程安全，会打断阻塞的 write），让声音马上停。
 */
object SoundPreview {
    private val gen = AtomicInteger()
    /** 播放线程当前持有的音轨；UI 线程只对它 pause()，释放归播放线程 */
    private val current = AtomicReference<AudioTrack?>(null)

    fun stop() {
        gen.incrementAndGet()
        current.get()?.let { runCatching { it.pause() } }
    }

    /** 返回时长 ms；onEnd 在播完（未被打断）时回调 */
    fun play(f: File, gain: Float, onEnd: () -> Unit): Long {
        stop()   // 先让旧试听静音，新旧两段不重叠
        val bytes = f.readBytes()
        val n = bytes.size / 2
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(SoundBoard.SR).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(SoundBoard.SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2, 19200))
            .build()
        val my = gen.incrementAndGet()
        current.set(t)
        Thread {
            var completed = false
            try {
                if (gen.get() != my) return@Thread
                t.setVolume(gain.coerceIn(0f, 1f))
                t.play()
                var off = 0
                while (off < bytes.size && gen.get() == my) {
                    val w = t.write(bytes, off, minOf(9600, bytes.size - off))
                    if (w <= 0) break
                    off += w
                }
                if (gen.get() == my) {
                    Thread.sleep(150)
                    completed = true
                }
            } catch (e: Throwable) {
                L.e("试听播放失败", e)
                completed = true
            } finally {
                // 被撤销：先 pause + flush 丢掉已缓冲的数据再 stop，否则流模式 stop() 会把缓冲播完
                if (gen.get() != my) runCatching { t.pause(); t.flush() }
                runCatching { t.stop() }
                runCatching { t.release() }
                current.compareAndSet(t, null)
            }
            if (completed && gen.compareAndSet(my, my + 1)) onEnd()
        }.apply { isDaemon = true; name = "sfx-preview" }.start()
        return n * 1000L / SoundBoard.SR
    }
}
