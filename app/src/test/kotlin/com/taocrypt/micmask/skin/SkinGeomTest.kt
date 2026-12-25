package com.taocrypt.micmask.skin

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * test13：悬浮调音台展开页搜索行。真机 test11/12 搜索行位置在 SkinView 布局前计算、全为 0（看不见、点不到，列表却让出高度留空白）。
 * JVM 里没有 View，这里做两件事代替离屏渲染：按默认皮肤的 rack 布局算出的搜索行矩形非空且落在列表区域内；
 * 搜索行底色叠在展开页背景上与背景明显不同（= 该区域会画出非背景像素），文字 / 图标色与搜索行底色也明显不同。
 */
class SkinGeomTest {
    private fun defaultSkin() = SkinPackage.read(listOf(File("src/main/assets/skins/default.mkxs"), File("app/src/main/assets/skins/default.mkxs")).first { it.isFile }.readBytes())

    private fun over(fg: Int, bg: Int): IntArray {
        val a = (fg ushr 24) / 255f
        return IntArray(3) { k -> val sh = 16 - 8 * k; Math.round(((fg shr sh) and 0xff) * a + ((bg shr sh) and 0xff) * (1 - a)) }
    }
    private fun dist(a: IntArray, b: IntArray) = (0 until 3).sumOf { kotlin.math.abs(a[it] - b[it]) }
    private fun rgb(c: Int) = IntArray(3) { k -> (c shr (16 - 8 * k)) and 0xff }

    @Test fun searchBarRectBeforeLayout() {
        val r = defaultSkin()
        val lay = r.layouts.getValue("rack")
        val list = lay.list!!
        for (dens in floatArrayOf(2f, 2.75f, 3.5f)) for (sc in floatArrayOf(0.7f, 1f, 1.6f)) {
            val g = SkinGeom.searchBar(lay, dens, sc)
            assertNotNull(g); g!!
            assertTrue("宽 > 0（dens=$dens scale=$sc）", g[2] > 10f)
            assertTrue("高 > 0", g[3] >= 20f)
            val s = dens * sc
            assertTrue("在列表区域内", g[0] >= list.rect[0] * s - 0.5f && g[1] >= list.rect[1] * s - 0.5f &&
                g[0] + g[2] <= (list.rect[0] + list.rect[2]) * s + 0.5f && g[1] + g[3] <= (list.rect[1] + list.rect[3]) * s + 0.5f)
        }
    }

    @Test fun searchBarVisibleOnDefaultSkin() {
        val r = defaultSkin()
        val lay = r.layouts.getValue("rack")
        val sy = SkinGeom.searchStyle(r.styles.types)
        val bgStyle = lay.bg?.style?.over(r.styles.types["background"]) ?: r.styles.types["background"]
        val bg = bgStyle?.color ?: 0xFF000000.toInt()
        val bgRgb = over(bg, 0xFF000000.toInt())
        val field = over(sy.color!!, bgRgb.let { (0xFF shl 24) or (it[0] shl 16) or (it[1] shl 8) or it[2] })
        // 底色或描边要能和背景分开（描边 1 dp，用描边色也算）
        val strokeD = sy.stroke?.let { dist(over(it.color, (0xFF shl 24) or (field[0] shl 16) or (field[1] shl 8) or field[2]), field) } ?: 0
        assertTrue("搜索框与背景可分（底色差 ${dist(field, bgRgb)} 描边差 $strokeD）", dist(field, bgRgb) >= 24 || strokeD >= 24)
        assertTrue("文字与搜索框底色可分", dist(rgb(sy.textColor!!), field) >= 120)
        assertTrue("图标与搜索框底色可分", dist(rgb(sy.iconColor!!), field) >= 120)
    }

    @Test fun transparentSkinStyleFallsBack() {
        val sy = SkinGeom.searchStyle(mapOf("search" to SkinStyle(color = 0x00000000, textColor = 0x10FFFFFF, iconColor = 0)))
        assertTrue((sy.color!! ushr 24) >= 0x30 && (sy.textColor!! ushr 24) >= 0x30 && (sy.iconColor!! ushr 24) >= 0x30)
    }
}
