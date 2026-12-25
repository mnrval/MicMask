package com.taocrypt.micmask.skin

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** test19：背景铺放（cover / contain / stretch）与 TextureView 视频缩放：背景按面板算，不改面板尺寸 */
class SkinFitTest {
    @Test fun coverCropsCentered() {
        // 300×168 面板放 1920×1080 视频：等比放大到宽高都铺满，高度方向居中，宽度略超出被裁
        val r = SkinGeom.fit(300f, 168f, 1920f, 1080f, "cover")
        val k = maxOf(300f / 1920f, 168f / 1080f)
        assertArrayEquals(floatArrayOf((300f - 1920f * k) / 2, (168f - 1080f * k) / 2, (300f + 1920f * k) / 2, (168f + 1080f * k) / 2), r, 1e-3f)
        // 竖视频放进横面板：左右铺满，上下裁
        val v = SkinGeom.fit(300f, 100f, 100f, 200f, "cover")
        assertArrayEquals(floatArrayOf(0f, -250f, 300f, 350f), v, 1e-3f)
    }

    @Test fun containAndStretch() {
        assertArrayEquals(floatArrayOf(100f, 0f, 200f, 100f), SkinGeom.fit(300f, 100f, 100f, 100f, "contain"), 1e-3f)
        assertArrayEquals(floatArrayOf(0f, 0f, 300f, 100f), SkinGeom.fit(300f, 100f, 100f, 100f, "stretch"), 1e-3f)
        assertArrayEquals(floatArrayOf(0f, 0f, 300f, 100f), SkinGeom.fit(300f, 100f, 100f, 100f, null), 1e-3f)
        // 尺寸未知（视频还没读到宽高）：先按面板拉伸，不越界
        assertArrayEquals(floatArrayOf(0f, 0f, 300f, 100f), SkinGeom.fit(300f, 100f, 0f, 0f, "cover"), 1e-3f)
    }

    @Test fun videoScaleMatchesFit() {
        // 面板 300×100、视频 100×200（竖）：TextureView 默认拉伸，cover 要在竖向放大 6 倍（目标高 600 / 面板高 100）
        assertArrayEquals(floatArrayOf(1f, 6f), SkinGeom.videoScale(300f, 100f, 100f, 200f, "cover"), 1e-4f)
        assertArrayEquals(floatArrayOf(1f, 1f), SkinGeom.videoScale(300f, 100f, 100f, 200f, "stretch"), 1e-4f)
        // contain：横向缩到 50/300
        assertArrayEquals(floatArrayOf(50f / 300f, 1f), SkinGeom.videoScale(300f, 100f, 100f, 200f, "contain"), 1e-4f)
        // 同比例：三种都是 1
        for (m in listOf("cover", "contain", "stretch")) assertArrayEquals(floatArrayOf(1f, 1f), SkinGeom.videoScale(320f, 180f, 1920f, 1080f, m), 1e-4f)
    }
}
