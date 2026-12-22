package com.taocrypt.micmask

import android.content.Context
import java.io.File

/**
 * MeanVC2 试听素材与 WAV 输出（「提取音色」页的试听用）。
 * 输入：内置 CC0 男声（assets/meanvc2/src_male16.pcm，16 kHz 单声道 int16 LE）。
 * 原 P0「实验：MeanVC2 测速」（MeanVc2Bench）已随设置里的入口一并删除，这里只留试听还在用的两个函数。
 */
object MeanVc2Clip {
    internal fun source(ctx: Context): FloatArray {
        val b = ctx.assets.open("meanvc2/src_male16.pcm").use { it.readBytes() }
        return FloatArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() / 32768f }
    }

    internal fun writeWav(f: File, pcm: ByteArray, sr: Int = MeanVc2Stream.SR) {
        val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + pcm.size); h.put("WAVEfmt ".toByteArray()); h.putInt(16)
        h.putShort(1); h.putShort(1); h.putInt(sr); h.putInt(sr * 2); h.putShort(2); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(pcm.size)
        f.outputStream().use { it.write(h.array()); it.write(pcm) }
    }
}
