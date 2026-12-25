package com.taocrypt.micmask.skin

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import com.taocrypt.micmask.L
import java.io.File

/**
 * 皮肤 MP4 背景：MediaExtractor 只选视频轨（音轨不读、不解码、不出声），MediaCodec 直接解到 TextureView，无声循环。
 * 帧率上限按 manifest.maxFps（超出的帧不渲染直接丢）；[setPlaying] false 时停在当前帧；低功耗时只解首帧。
 * 播放前再按规范上限核对一次分辨率与时长（≤1080p、≤30 s），不合格就不播。
 *
 * test19 修「视频背景把悬浮窗撑高」（用户实测平铺 / 裁剪都一样）：TextureView 用默认 onMeasure 时，在按内容 WRAP 的面板里
 * MATCH_PARENT 会先量到父级给的最大尺寸（整屏高）→ 面板被撑大。现在 [onMeasure] 只在父级给 EXACTLY 时取该尺寸，否则量成 0，
 * 不参与面板测量；FrameLayout 量完内容后再按面板实际大小 EXACTLY 重量一次。铺放按 [fit]（cover / contain / stretch）用 [SkinGeom.videoScale] 做 setTransform。
 */
class SkinVideo(ctx: Context, private val file: File, maxFps: Int, private val firstFrameOnly: Boolean, private val fit: String? = "cover") : TextureView(ctx), TextureView.SurfaceTextureListener {
    private val minGapUs = 1_000_000L / maxFps.coerceIn(1, 60)
    private var thread: HandlerThread? = null
    private var h: Handler? = null
    private var surface: Surface? = null
    private var ex: MediaExtractor? = null
    private var codec: MediaCodec? = null
    @Volatile private var playing = false
    @Volatile private var want = false
    private var firstShown = false
    private var t0Ms = 0L; private var pts0 = -1L; private var lastRenderUs = Long.MIN_VALUE / 2
    private var inputEos = false
    var onSize: ((Int, Int) -> Unit)? = null

    init { surfaceTextureListener = this; isOpaque = false }
    private var vidW = 0; private var vidH = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        fun dim(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
        setMeasuredDimension(dim(widthMeasureSpec), dim(heightMeasureSpec))
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); applyFit() }
    private fun applyFit() {
        if (width <= 0 || height <= 0 || vidW <= 0 || vidH <= 0) return
        val k = SkinGeom.videoScale(width.toFloat(), height.toFloat(), vidW.toFloat(), vidH.toFloat(), fit)
        setTransform(android.graphics.Matrix().apply { setScale(k[0], k[1], width / 2f, height / 2f) })
    }

    fun setPlaying(on: Boolean) { want = on; h?.post { resume() } }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        val t = HandlerThread("skin-video").apply { start() }; thread = t
        val hh = Handler(t.looper); h = hh
        surface = Surface(st)
        hh.post { runCatching { open() }.onFailure { L.w("皮肤视频背景打开失败：${it.message}"); close() } }
    }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        val hh = h; h = null
        hh?.post { close(); thread?.quitSafely() }
        return true
    }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    private fun open() {
        val e = MediaExtractor(); ex = e
        e.setDataSource(file.path)
        var vi = -1
        for (i in 0 until e.trackCount) if (e.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { vi = i; break }
        require(vi >= 0) { "no video track" }
        e.selectTrack(vi)   // 只选视频轨：音轨不读
        val f = e.getTrackFormat(vi)
        val w = f.getInteger(MediaFormat.KEY_WIDTH); val hgt = f.getInteger(MediaFormat.KEY_HEIGHT)
        val dur = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
        require(maxOf(w, hgt) <= SkinPackage.MAX_VIDEO_LONG && minOf(w, hgt) <= SkinPackage.MAX_VIDEO_SHORT) { "video too large ${w}x$hgt" }
        require(dur <= (SkinPackage.MAX_VIDEO_MS + 500) * 1000) { "video too long" }
        post { vidW = w; vidH = hgt; applyFit(); onSize?.invoke(w, hgt) }
        val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
        c.configure(f, surface, null, 0); c.start(); codec = c
        playing = true; firstShown = false
        h?.post(pump)
    }

    private fun resume() {
        if (codec == null) return
        val go = want && !firstFrameOnly
        if (go && !playing) { playing = true; pts0 = -1; h?.removeCallbacks(pump); h?.post(pump) }
        else if (!go && firstShown) playing = false
    }

    private val info = MediaCodec.BufferInfo()
    private val pump = object : Runnable { override fun run() {
        val c = codec ?: return; val e = ex ?: return
        if (!playing) return
        runCatching {
            if (!inputEos) {
                val ii = c.dequeueInputBuffer(0)
                if (ii >= 0) {
                    val buf = c.getInputBuffer(ii)!!
                    val n = e.readSampleData(buf, 0)
                    if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputEos = true }
                    else { c.queueInputBuffer(ii, 0, n, e.sampleTime, 0); e.advance() }
                }
            }
            val oi = c.dequeueOutputBuffer(info, 2000)
            if (oi >= 0) {
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val pts = info.presentationTimeUs
                if (pts0 < 0) { pts0 = pts; t0Ms = SystemClock.uptimeMillis() }
                // 按时间戳控速；距上一帧不足 minGap 的直接丢（帧率上限）
                val due = t0Ms + (pts - pts0) / 1000
                val wait = due - SystemClock.uptimeMillis()
                if (wait > 0) SystemClock.sleep(minOf(wait, 100))
                val render = !eos && info.size > 0 && (pts - lastRenderUs >= minGapUs || !firstShown)
                c.releaseOutputBuffer(oi, render)
                if (render) { lastRenderUs = pts; if (!firstShown) { firstShown = true; if (!want || firstFrameOnly) { playing = false; return } } }
                if (eos) { e.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC); c.flush(); inputEos = false; pts0 = -1; lastRenderUs = Long.MIN_VALUE / 2 }
            }
        }.onFailure { L.w("皮肤视频背景解码出错，停止：${it.message}"); playing = false; return }
        h?.post(this)
    } }

    private fun close() {
        playing = false
        runCatching { codec?.stop() }; runCatching { codec?.release() }; codec = null
        runCatching { ex?.release() }; ex = null
        runCatching { surface?.release() }; surface = null
    }
}
