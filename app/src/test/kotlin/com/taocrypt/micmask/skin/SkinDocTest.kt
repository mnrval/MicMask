package com.taocrypt.micmask.skin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/** App 内皮肤编辑器：生成的包能通过 SkinPackage 校验，且「打包 → 读回 → 再打包」逐字节一致 */
class SkinDocTest {
    private fun png(w: Int, h: Int): ByteArray {
        val img = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until w) for (y in 0 until h) img.setRGB(x, y, (0xFF shl 24) or (x * 7 shl 16) or (y * 5 shl 8))
        return ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
    }
    private fun defaultSkin() = listOf(File("src/main/assets/skins/default.mkxs"), File("app/src/main/assets/skins/default.mkxs")).first { it.isFile }.readBytes()

    @Test fun editedBlankSkinValidatesAndRoundTrips() {
        val d = SkinDoc.blank("my.skin", "我的皮肤")
        for (t in SkinCtl.TYPES) d.add(SkinDoc.COMPACT, t)
        val k = d.add(SkinDoc.COMPACT, "knob")
        d.set(SkinDoc.COMPACT, k, "bind.param", "kx:slot=3:p=1")
        d.set(SkinDoc.COMPACT, k, "style.fillColor", "#FF9F0A")
        d.set(SkinDoc.COMPACT, k, "style.gradient", mapOf("type" to "sweep", "colors" to listOf("#FF0000", "#00FF00"), "angle" to 90.0))
        d.set(SkinDoc.COMPACT, k, "style.shadow", mapOf("dx" to 0.0, "dy" to 2.0, "blur" to 4.0, "color" to "#00000066"))
        d.setRect(SkinDoc.COMPACT, k, 20.0, 30.0, 64.0, 64.0)
        val cap = d.addMedia("我的 cap.png", png(32, 32))
        d.set(SkinDoc.COMPACT, k, "style.thumb", cap)
        val b = d.add(SkinDoc.COMPACT, "button")
        d.set(SkinDoc.COMPACT, b, "style.states", mapOf("normal" to cap, "pressed" to cap))
        val lb = d.add(SkinDoc.COMPACT, "label")
        d.set(SkinDoc.COMPACT, lb, "style.marquee", true); d.set(SkinDoc.COMPACT, lb, "style.marqueeSpeed", 45.0)
        d.set(SkinDoc.COMPACT, lb, "bind.value", "kx.latency")
        val bgImg = d.addMedia("bg.png", png(300, 168))
        d.setBg(SkinDoc.COMPACT, "image", bgImg); d.setBg(SkinDoc.COMPACT, "fit", "cover")
        d.ensureLayout(SkinDoc.RACK)
        d.add(SkinDoc.RACK, "toggle")
        d.addMedia("unused.png", png(8, 8))   // 没被引用：不打进包

        val (zip, r) = d.build()
        assertEquals("my.skin", r.manifest.id)
        assertEquals(setOf("compact", "rack"), r.layouts.keys)
        assertTrue(r.entries.keys.none { it.contains("unused") })
        val knob = r.layouts.getValue("compact").controls.first { it.id == k }
        assertEquals(0xFFFF9F0A.toInt(), knob.style.fillColor)
        assertEquals(cap, knob.style.thumb?.path)
        assertTrue(r.layouts.getValue("compact").controls.first { it.id == lb }.style.marquee == true)

        // 往返：读回再打包逐字节一致
        val back = SkinDoc.fromPackage(zip)
        assertArrayEquals(zip, back.toZip())
        assertEquals(d.controls(SkinDoc.COMPACT).size, back.controls(SkinDoc.COMPACT).size)
    }

    @Test fun copyOfDefaultSkinValidatesAndRoundTrips() {
        val d = SkinDoc.fromPackage(defaultSkin())
        d.id = "copy.default"; d.name = "默认（副本）"
        d.set(SkinDoc.COMPACT, "lock", "style.iconColor", "#FFD60A")
        val (zip, r) = d.build()
        assertEquals("copy.default", r.manifest.id)
        assertArrayEquals(zip, SkinDoc.fromPackage(zip).toZip())
    }

    @Test fun undoRedo() {
        val d = SkinDoc.blank("u.skin", "U")
        val n0 = d.controls(SkinDoc.COMPACT).size
        val id = d.add(SkinDoc.COMPACT, "slider")
        d.setRect(SkinDoc.COMPACT, id, 1.0, 2.0, 100.0, 20.0)
        assertTrue(d.undo()); assertEquals(n0 + 1, d.controls(SkinDoc.COMPACT).size)
        assertTrue(d.undo()); assertEquals(n0, d.controls(SkinDoc.COMPACT).size)
        assertFalse(d.undo())
        assertTrue(d.redo()); assertTrue(d.redo())
        assertArrayEquals(doubleArrayOf(1.0, 2.0, 100.0, 20.0), d.rect(SkinDoc.COMPACT, id), 0.0)
        d.delete(SkinDoc.COMPACT, id); assertFalse(d.canRedo)
    }

    @Test fun badEditsAreRejectedByValidation() {
        val d = SkinDoc.blank("b.skin", "B")
        val k = d.add(SkinDoc.COMPACT, "knob")
        d.set(SkinDoc.COMPACT, k, "style.fillColor", "red")
        try { d.build(); fail("颜色不合法应拒收") } catch (e: SkinError) { assertTrue(e.key.contains("颜色")) }
        d.undo()
        d.set(SkinDoc.COMPACT, k, "bind.param", null)
        try { d.build(); fail("旋钮没绑参数应拒收") } catch (e: SkinError) { assertTrue(e.key.contains("绑定参数")) }
        try { d.addMedia("x.svg", ByteArray(4)); fail() } catch (e: SkinError) { }
    }
}
