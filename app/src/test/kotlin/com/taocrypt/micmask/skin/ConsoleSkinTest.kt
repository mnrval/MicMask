package com.taocrypt.micmask.skin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.Deflater
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail

/** test17：调音台皮肤 = 普通 .mkxs（同 kX 皮肤一套校验），配色往返、内置皮肤、存储 */
class ConsoleSkinTest {
    private fun same(a: ConsoleSkin, b: ConsoleSkin) {
        assertEquals(a.panel, b.panel); assertEquals(a.accent, b.accent); assertEquals(a.track, b.track)
        assertEquals(a.text, b.text); assertEquals(a.sub, b.sub); assertEquals(a.onAccent, b.onAccent)
        assertEquals(a.ball, b.ball); assertEquals(a.ballStroke, b.ballStroke); assertEquals(a.ballIcon, b.ballIcon)
        assertEquals(a.stroke, b.stroke); assertEquals(a.radius, b.radius, 1e-3f)
    }

    @Test fun builtinsRoundTripThroughValidatedPackage() {
        assertTrue(ConsoleSkin.BUILTIN.size in 3..4)
        for (s in ConsoleSkin.BUILTIN) {
            val (zip, r) = s.toDoc().build()   // 整包校验（与导入同一套）
            assertEquals(s.id, r.manifest.id)
            same(s, ConsoleSkin.fromPackage(zip))
        }
    }

    @Test fun firstBuiltinKeepsOriginalTeal() {
        val d = ConsoleSkin.BUILTIN[0]
        assertEquals(ConsoleSkin.DEFAULT_ID, d.id)
        assertEquals(0xE6127A70.toInt(), d.ball)
        assertEquals(0xFF2EC4B6.toInt(), d.accent)
        assertEquals(0xF21B1F22.toInt(), d.panel)
        // 青绿方块保持原样
        assertEquals(0x55FFFFFF, d.ballStroke)
        assertEquals(0xFFFFFFFF.toInt(), d.ballIcon)
    }

    private fun rgb(c: Int) = intArrayOf((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
    private fun lum(c: Int) = rgb(c).let { 0.2126 * it[0] + 0.7152 * it[1] + 0.0722 * it[2] }
    private fun argmax(c: Int) = rgb(c).let { v -> v.indices.maxByOrNull { v[it] }!! }

    /** test18：方块随皮肤换色——四套各不相同、主色调与各自强调色一致、都不是 kX 那种深灰、图标与底色对比够 */
    @Test fun builtinBallsDistinctMatchPanelNotGray() {
        val all = ConsoleSkin.BUILTIN
        assertEquals(all.size, all.map { it.ball }.toSet().size)
        assertEquals(all.size, all.map { it.ball to it.ballStroke to it.ballIcon }.toSet().size)
        for (s in all) {
            val v = rgb(s.ball)
            val chroma = v.max() - v.min()
            assertTrue("${s.id} 方块不能是深灰", chroma >= 60 || lum(s.ball) >= 200)
            assertTrue("${s.id} 方块不透明度够", (s.ball ushr 24) >= 0xC0)
            assertEquals("${s.id} 方块主色调与强调色一致", argmax(s.accent), argmax(s.ball))
            assertTrue("${s.id} 图标与方块对比", kotlin.math.abs(lum(s.ballIcon) - lum(s.ball)) >= 100)
        }
    }

    @Test fun hexIsRgbaOrder() {
        assertEquals("#2EC4B6FF", ConsoleSkin.hex(0xFF2EC4B6.toInt()))
        assertEquals("#1B1F22F2", ConsoleSkin.hex(0xF21B1F22.toInt()))
    }

    @Test fun storeImportSaveDelete() {
        val dir = Files.createTempDirectory("cskin").toFile()
        try {
            val st = ConsoleSkinStore(dir)
            assertEquals(ConsoleSkin.BUILTIN.size, st.list().size)
            val mine = ConsoleSkin.BUILTIN[2].copy(id = st.newId(), name = "我的", accent = 0xFFFF0000.toInt())
            st.save(mine)
            assertEquals(ConsoleSkin.BUILTIN.size + 1, st.list().size)
            same(mine, st.load(mine.id))
            // 内置 id 不能被覆盖
            val bad = runCatching { st.import(ConsoleSkin.BUILTIN[1].toDoc().toZip()) }
            assertTrue(bad.exceptionOrNull() is SkinError)
            // 不存在 / 坏 id 回落默认
            assertEquals(ConsoleSkin.DEFAULT_ID, st.load("nope").id)
            assertEquals(ConsoleSkin.DEFAULT_ID, st.load("../x").id)
            st.delete(mine.id)
            assertEquals(ConsoleSkin.BUILTIN.size, st.list().size)
        } finally { dir.deleteRecursively() }
    }

    // —— test19：.mmcs 扩展名、迁移、背景资源 ——
    private fun pngChunk(o: ByteArrayOutputStream, t: String, d: ByteArray) {
        fun i32(v: Int) { o.write(v ushr 24); o.write(v ushr 16); o.write(v ushr 8); o.write(v) }
        i32(d.size); o.write(t.toByteArray()); o.write(d); i32(CRC32().apply { update(t.toByteArray()); update(d) }.value.toInt())
    }
    private fun png(w: Int, h: Int, pad: Int = 0): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ih = ByteArray(13).also { b -> for (k in 0..3) { b[k] = (w ushr (24 - 8 * k)).toByte(); b[4 + k] = (h ushr (24 - 8 * k)).toByte() }; b[8] = 8; b[9] = 6 }
        pngChunk(o, "IHDR", ih)
        if (pad > 0) pngChunk(o, "tEXt", ByteArray(pad))
        val raw = ByteArray((w * 4 + 1) * minOf(h, 4))
        val d = Deflater(); d.setInput(raw); d.finish(); val buf = ByteArray(raw.size + 64); val n = d.deflate(buf)
        pngChunk(o, "IDAT", buf.copyOf(n)); pngChunk(o, "IEND", ByteArray(0))
        return o.toByteArray()
    }
    private fun gif(w: Int, h: Int, frames: Int): ByteArray {
        val o = ByteArrayOutputStream()
        o.write("GIF89a".toByteArray()); o.write(w and 0xff); o.write(w shr 8); o.write(h and 0xff); o.write(h shr 8); o.write(0); o.write(0); o.write(0)
        repeat(frames) { o.write(0x2C); repeat(4) { o.write(0) }; o.write(1); o.write(0); o.write(1); o.write(0); o.write(0); o.write(2); o.write(2); o.write(0x4C); o.write(0x01); o.write(0) }
        o.write(0x3B); return o.toByteArray()
    }
    private fun rejects(keyPart: String, f: () -> Unit) {
        try { f(); fail("应拒收（$keyPart）") } catch (e: SkinError) { assertTrue("原因「${e.key}」应含「$keyPart」", e.key.contains(keyPart)) }
    }

    @Test fun ownExtensionSeparateFromKx() {
        assertEquals(".mmcs", ConsoleSkin.EXT)
        assertEquals(".mkxs", SkinPackage.EXT)
        assertEquals(ConsoleSkin.Companion.FileKind.CONSOLE, ConsoleSkin.fileKind("my.MMCS"))
        assertEquals(ConsoleSkin.Companion.FileKind.CONSOLE, ConsoleSkin.fileKind("console-a.b.mmcs"))
        assertEquals(ConsoleSkin.Companion.FileKind.KX, ConsoleSkin.fileKind("neon.mkxs"))
        assertEquals(ConsoleSkin.Companion.FileKind.OTHER, ConsoleSkin.fileKind("a.zip"))
        // 拿不到名字 / 没扩展名：按调音台皮肤试（内容照样整包校验）
        assertEquals(ConsoleSkin.Companion.FileKind.CONSOLE, ConsoleSkin.fileKind(null))
        assertEquals(ConsoleSkin.Companion.FileKind.CONSOLE, ConsoleSkin.fileKind("document123"))
    }

    @Test fun migrateLegacyMkxs() {
        val dir = Files.createTempDirectory("cskin").toFile()
        try {
            val a = ConsoleSkin.BUILTIN[1].copy(id = "user.console.1", name = "A")
            val b = ConsoleSkin.BUILTIN[2].copy(id = "user.console.2", name = "B")
            File(dir, "user.console.1.mkxs").writeBytes(a.toDoc().toZip())
            File(dir, "user.console.2.mkxs").writeBytes(ConsoleSkin.BUILTIN[3].copy(id = "user.console.2", name = "旧").toDoc().toZip())
            File(dir, "user.console.2.mmcs").writeBytes(b.toDoc().toZip())
            val st = ConsoleSkinStore(dir)
            assertEquals(1, st.migrate())
            assertTrue(File(dir, "user.console.1.mmcs").isFile)
            assertFalse(File(dir, "user.console.1.mkxs").exists()); assertFalse(File(dir, "user.console.2.mkxs").exists())
            same(a, st.load("user.console.1"))
            assertEquals("B", st.load("user.console.2").name)   // 已有 .mmcs 以新的为准
            assertEquals(0, st.migrate())
            assertEquals(ConsoleSkin.BUILTIN.size + 2, st.list().size)
            // 新存的是 .mmcs
            st.save(ConsoleSkin.BUILTIN[0].copy(id = st.newId(), name = "C"))
            assertTrue(dir.listFiles()!!.all { it.name.endsWith(".mmcs") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun backgroundImageRoundTripInPackage() {
        val img = gif(64, 40, 3)
        val s = ConsoleSkin.BUILTIN[0].copy(id = "user.console.bg", name = "背景", bgName = "bg.gif", bgData = img, bgOpacity = 0.7f, bgDim = 0.5f)
        val (zip, r) = s.toDoc().build()
        assertTrue(r.entries.keys.any { it.startsWith("img/") && it.endsWith(".gif") })
        assertEquals("cover", r.layouts["compact"]!!.bg!!.fit)
        val back = ConsoleSkin.fromPackage(zip)
        assertTrue(back.hasBg); assertTrue(back.bgMaybeAnimated)
        assertTrue(back.bgData!!.contentEquals(img))
        assertEquals(0.7f, back.bgOpacity, 1e-3f); assertEquals(0.5f, back.bgDim, 1e-3f)
        same(s, back)
        // 去掉背景 = 纯色，包里不再带图片
        val plain = back.noBg()
        assertFalse(plain.hasBg)
        val (_, r2) = plain.toDoc().build()
        assertTrue(r2.entries.keys.none { it.startsWith("img/") })
        assertNull(ConsoleSkin.fromPackage(plain.toDoc().toZip()).bgData)
        // 旧包（无 console 段）暗化回落默认
        assertEquals(ConsoleSkin.BG_DIM_DEFAULT, ConsoleSkin.fromPackage(ConsoleSkin.BUILTIN[1].toDoc().toZip()).bgDim, 0f)
    }

    @Test fun backgroundValidation() {
        ConsoleSkin.checkBg("a.png", png(32, 32))
        rejects("背景只支持") { ConsoleSkin.checkBg("a.bmp", ByteArray(10)) }
        rejects("格式与扩展名不符") { ConsoleSkin.checkBg("a.jpg", png(8, 8)) }
        rejects("尺寸超限") { ConsoleSkin.checkBg("big.png", png(4096, 16)) }
        rejects("帧数过多") { ConsoleSkin.checkBg("many.gif", gif(8, 8, 301)) }
        rejects("背景图过大") { ConsoleSkin.checkBg("huge.png", png(16, 16, pad = (4 shl 20) + 1)) }
        // 包里的背景图超 4 MB（kX 上限 16 MB 能过包校验）→ 调音台读包时拒收
        val big = png(16, 16, pad = (4 shl 20) + 1)
        val doc = ConsoleSkin.BUILTIN[0].toDoc("user.console.big", "大")
        val path = doc.addMedia("big.png", big); doc.setBg(SkinDoc.COMPACT, "image", path, snap = false)
        rejects("背景图过大") { ConsoleSkin.fromPackage(doc.toZip()) }
        rejects("背景图过大") { ConsoleSkinStore(Files.createTempDirectory("cskin2").toFile()).import(doc.toZip()) }
    }
}
