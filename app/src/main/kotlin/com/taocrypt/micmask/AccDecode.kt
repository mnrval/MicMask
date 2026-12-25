package com.taocrypt.micmask

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * test13：导入伴奏解码。MediaExtractor + MediaCodec 把 mp3 / m4a / flac / wav / ogg 解成 PCM，混成单声道、
 * 重采样到链路采样率（48 kHz，[AccResample]），写成 s16le 文件交给注入进程 mmap 播放。时长上限 [MAX_MIN] 分钟。
 */
object AccDecode {
    const val SR = 48000
    const val MAX_MIN = 20
    class Result(val file: File, val samples: Long)

    fun decode(ctx: Context, uri: Uri, out: File, progress: (Float) -> Unit): Result {
        val ex = MediaExtractor()
        try {
            ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd -> ex.setDataSource(pfd.fileDescriptor) }
            val ti = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IllegalArgumentException(tr("文件里没有音轨"))
            ex.selectTrack(ti)
            val inFmt = ex.getTrackFormat(ti)
            val mime = inFmt.getString(MediaFormat.KEY_MIME)!!
            val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else -1L
            if (durUs > MAX_MIN * 60_000_000L) throw IllegalArgumentException(tr("伴奏太长（上限 {0} 分钟）", MAX_MIN))
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inFmt, null, null, 0)
            codec.start()
            val tmp = File(out.path + ".part")
            var total = 0L
            try {
                BufferedOutputStream(FileOutputStream(tmp), 1 shl 16).use { os ->
                    var rate = if (inFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else SR
                    var ch = if (inFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                    var isFloat = false
                    var rs = AccResample(rate, SR)
                    val ob = ByteArray(8192)
                    val sink: (FloatArray, Int) -> Unit = { a, n ->
                        var k = 0
                        for (i in 0 until n) {
                            val v = (a[i] * 32767f).toInt().coerceIn(-32768, 32767)
                            ob[k++] = (v and 0xff).toByte(); ob[k++] = (v shr 8).toByte()
                            if (k == ob.size) { os.write(ob, 0, k); k = 0 }
                        }
                        if (k > 0) os.write(ob, 0, k)
                        total += n
                    }
                    var mono = FloatArray(4096)
                    val info = MediaCodec.BufferInfo()
                    var inDone = false; var outDone = false
                    val maxOut = MAX_MIN * 60L * SR
                    while (!outDone) {
                        if (!inDone) {
                            val ii = codec.dequeueInputBuffer(10_000)
                            if (ii >= 0) {
                                val buf = codec.getInputBuffer(ii)!!
                                val n = ex.readSampleData(buf, 0)
                                if (n < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                                else {
                                    codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                                    if (durUs > 0) progress((ex.sampleTime.toDouble() / durUs).toFloat().coerceIn(0f, 0.99f))
                                    ex.advance()
                                }
                            }
                        }
                        val oi = codec.dequeueOutputBuffer(info, 10_000)
                        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val f = codec.outputFormat
                            val nr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                            isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            if (nr != rate) { rate = nr; if (total == 0L) rs = AccResample(rate, SR) else { rs.flush(sink); rs = AccResample(rate, SR) } }
                        } else if (oi >= 0) {
                            val b = codec.getOutputBuffer(oi)!!.order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            b.position(info.offset); b.limit(info.offset + info.size)
                            val frames = if (isFloat) info.size / 4 / ch else info.size / 2 / ch
                            if (mono.size < frames) mono = FloatArray(frames)
                            if (isFloat) { val fb = b.asFloatBuffer(); for (i in 0 until frames) { var s = 0f; for (c in 0 until ch) s += fb.get(i * ch + c); mono[i] = s / ch } }
                            else { val sb = b.asShortBuffer(); for (i in 0 until frames) { var s = 0; for (c in 0 until ch) s += sb.get(i * ch + c); mono[i] = s / (32768f * ch) } }
                            rs.push(mono, frames, sink)
                            codec.releaseOutputBuffer(oi, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                            if (total > maxOut) throw IllegalArgumentException(tr("伴奏太长（上限 {0} 分钟）", MAX_MIN))
                        }
                    }
                    rs.flush(sink)
                }
            } catch (t: Throwable) { tmp.delete(); throw t }
            finally { runCatching { codec.stop() }; runCatching { codec.release() } }
            if (total <= 0L) { tmp.delete(); throw IllegalArgumentException(tr("解码后没有声音数据")) }
            out.delete(); if (!tmp.renameTo(out)) { tmp.delete(); throw IllegalStateException("rename") }
            progress(1f)
            return Result(out, total)
        } finally { ex.release() }
    }
}
