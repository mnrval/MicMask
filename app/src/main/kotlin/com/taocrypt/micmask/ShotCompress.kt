package com.taocrypt.micmask

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import java.io.File

/**
 * 12-19（用户定）：反馈截图上传前在本地压缩，画质优先、文字要清楚（电脑版 DeskFeedback.kt 的 ShotCompress 同规则）：
 *  - 原图不超过 1 MB 且长边不超过 2560 px：不动；GIF（可能是动图）不动。
 *  - 否则长边缩到 2560 px 以内（只缩不放，双线性滤波），按 EXIF 方向转正，透明部分铺白底，存 JPEG 质量 92。
 *  - 压出来不比原图小就用原图；读不了 / 写不了也用原图（只记日志）。
 * 压缩结果放 cacheDir/feedback-shots，超过一天的旧文件顺手清掉。
 */
object ShotCompress {
    const val MAX_SIDE = 2560
    const val QUALITY = 92
    const val SKIP_BYTES = 1L shl 20

    /** 目标尺寸（纯函数，单测覆盖）：长边超过 [MAX_SIDE] 时等比缩到 [MAX_SIDE]，否则原样 */
    fun target(w: Int, h: Int): Pair<Int, Int> {
        val m = maxOf(w, h)
        if (m <= MAX_SIDE || m <= 0) return w to h
        val k = MAX_SIDE.toDouble() / m
        return maxOf(1, Math.round(w * k).toInt()) to maxOf(1, Math.round(h * k).toInt())
    }

    /** 返回压缩后的文件；不需要压缩、压不小或失败时返回 null（调用方用原图） */
    fun compress(ctx: Context, uri: Uri, name: String, size: Long): File? = runCatching {
        val cr = ctx.contentResolver
        if (cr.getType(uri) == "image/gif" || name.endsWith(".gif", ignoreCase = true)) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val rot = runCatching {
            cr.openInputStream(uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull()?.let { when (it) { android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90; android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180; android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270; else -> 0 } } ?: 0
        if (size in 0..SKIP_BYTES && maxOf(o.outWidth, o.outHeight) <= MAX_SIDE && rot == 0) return null
        // 先按 2 的幂粗缩（解码省内存），缩完仍不小于目标，再精确缩放
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= MAX_SIDE) s *= 2
        val src = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) } ?: return null
        val (w0, h0) = target(src.width, src.height)
        val (w, h) = if (rot == 90 || rot == 270) h0 to w0 else w0 to h0
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val m = Matrix().apply {
            postScale(w0.toFloat() / src.width, h0.toFloat() / src.height)
            postRotate(rot.toFloat())
            val r = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()); mapRect(r); postTranslate(-r.left, -r.top)
        }
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)) }
        src.recycle()
        val dir = File(ctx.cacheDir, "feedback-shots").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
        val base = name.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(60).ifBlank { "shot" }
        val f = File(dir, "$base-${System.nanoTime()}.jpg")
        f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        out.recycle()
        if (size > 0 && f.length() >= size && rot == 0) { f.delete(); null }
        else { L.i("反馈：截图已压缩 ${o.outWidth}x${o.outHeight} ${size / 1024}KB → ${w}x$h ${f.length() / 1024}KB"); f }
    }.getOrElse { L.w("反馈：截图压缩失败，用原图 ${it.message}"); null }
}
