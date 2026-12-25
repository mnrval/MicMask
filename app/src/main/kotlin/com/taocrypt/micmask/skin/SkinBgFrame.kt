package com.taocrypt.micmask.skin

import android.content.Context
import android.view.View
import android.widget.FrameLayout

/**
 * test19：皮肤面板容器（kX 悬浮面板与调音台悬浮窗共用）：面板大小只由内容（非背景子视图）决定，背景层（[addBg] 加入的视频 / 图片 / 暗化层）
 * 量完内容后再按面板实际大小 EXACTLY 重量，不参与面板测量。
 * 原因：FrameLayout 只有 ≥ 2 个 MATCH_PARENT 子视图时才会按自身大小重量它们；而 TextureView 等默认 onMeasure 在 WRAP 父级里
 * 会先量成父级给的最大尺寸 → 视频背景把悬浮窗撑到接近整屏高（用户实测）。背景视图自身也应在非 EXACTLY 时量成 0（见 [SkinVideo.onMeasure]、[BgLayer]）。
 */
class SkinBgFrame(ctx: Context) : FrameLayout(ctx) {
    private val bgs = HashSet<View>()

    /** 加一个背景层（按加入先后叠在内容下面：先加的在底层） */
    fun addBg(v: View) { bgs += v; addView(v, bgs.size - 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }

    override fun removeView(view: View?) { bgs.remove(view); super.removeView(view) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val w = measuredWidth - paddingLeft - paddingRight; val h = measuredHeight - paddingTop - paddingBottom
        for (v in bgs) if (v.visibility != GONE && v.parent === this)
            v.measure(MeasureSpec.makeMeasureSpec(maxOf(0, w), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(maxOf(0, h), MeasureSpec.EXACTLY))
    }

    /** 不参与测量的背景层基类：非 EXACTLY 时量成 0 */
    open class BgLayer(ctx: Context) : View(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            fun dim(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
            setMeasuredDimension(dim(widthMeasureSpec), dim(heightMeasureSpec))
        }
    }
}
