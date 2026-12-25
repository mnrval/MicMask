package com.taocrypt.micmask.skin

/**
 * test13 修「悬浮调音台展开页搜索行空白」：搜索行在面板建好时就要定位，那时 SkinView 还没布局（width = 0），
 * 旧代码用 SkinView.listBounds（按 width / layout.w 换算）得到全 0 的矩形 → 搜索行宽 0、看不见也点不到，列表却已让出 34 dp → 一块空白。
 * 这里按「测量后的缩放」= density × 用户缩放（与 SkinView.onMeasure 一致）直接算，不依赖布局时机。纯 Kotlin，可单测。
 */
object SkinGeom {
    const val BAR_DP = 34f
    /** 内置默认样式（皮肤 styles.types.search 缺省 / 透明时用） */
    val SEARCH_DEF = SkinStyle(color = 0xF2202428.toInt(), radius = 8f, stroke = SkinStroke(1f, 0x59FFFFFF),
        textColor = 0xFFFFFFFF.toInt(), iconColor = 0xE6FFFFFF.toInt(), fontSize = 13f)

    /** 展开页搜索行矩形 [左, 上, 宽, 高]（px，相对面板）；布局没有列表返回 null */
    fun searchBar(layout: SkinLayout, density: Float, userScale: Float): FloatArray? {
        val l = layout.list ?: return null
        val s = density * userScale
        val h = Math.round(BAR_DP * userScale * density).toFloat()
        return floatArrayOf(l.rect[0] * s, l.rect[1] * s, l.rect[2] * s, minOf(h, l.rect[3] * s))
    }

    /** 搜索行最终样式：皮肤给的覆盖内置默认；底色 / 文字 / 图标几乎透明（alpha < 0x30）时退回默认，保证搜索行看得见 */
    fun searchStyle(types: Map<String, SkinStyle>?): SkinStyle {
        val sy = types?.get("search")?.over(SEARCH_DEF) ?: SEARCH_DEF
        fun vis(c: Int?, d: Int?) = if (c == null || (c ushr 24) < 0x30) d else c
        return SkinStyle(color = vis(sy.color, SEARCH_DEF.color), radius = sy.radius, stroke = sy.stroke,
            textColor = vis(sy.textColor, SEARCH_DEF.textColor), iconColor = vis(sy.iconColor, SEARCH_DEF.iconColor), fontSize = (sy.fontSize ?: 13f).coerceIn(8f, 24f))
    }

    /**
     * test19：背景（图片 / 视频）铺放：在 [vw]×[vh] 的面板里放 [sw]×[sh] 的内容，返回目标矩形 [左, 上, 右, 下]（px，相对面板，可超出面板 = 被裁掉）。
     * cover = 等比放大到铺满、居中裁掉多余；contain = 等比完整显示、居中留边；stretch（及未知值）= 拉伸到面板大小。
     * 面板尺寸只由内容决定，背景永远按面板算，不反过来改面板大小。
     */
    fun fit(vw: Float, vh: Float, sw: Float, sh: Float, mode: String?): FloatArray {
        if (vw <= 0f || vh <= 0f || sw <= 0f || sh <= 0f || (mode != "cover" && mode != "contain")) return floatArrayOf(0f, 0f, vw, vh)
        val k = if (mode == "cover") maxOf(vw / sw, vh / sh) else minOf(vw / sw, vh / sh)
        val w = sw * k; val h = sh * k
        return floatArrayOf((vw - w) / 2f, (vh - h) / 2f, (vw + w) / 2f, (vh + h) / 2f)
    }

    /**
     * TextureView 默认把视频拉伸到视图大小；要做到 [fit] 的效果，setTransform 用以视图中心为支点的缩放 [sx, sy]（= 目标宽 / 视图宽、目标高 / 视图高）。
     */
    fun videoScale(vw: Float, vh: Float, sw: Float, sh: Float, mode: String?): FloatArray {
        val r = fit(vw, vh, sw, sh, mode)
        if (vw <= 0f || vh <= 0f) return floatArrayOf(1f, 1f)
        return floatArrayOf((r[2] - r[0]) / vw, (r[3] - r[1]) / vh)
    }
}
