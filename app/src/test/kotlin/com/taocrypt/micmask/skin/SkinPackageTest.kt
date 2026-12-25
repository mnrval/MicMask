package com.taocrypt.micmask.skin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** .mkxs 皮肤安全单测：全部用自造样本（不依赖 Android） */
class SkinPackageTest {
    private val manifest = """{"format":1,"id":"t.skin","name":"T","layouts":{"compact":"layout/compact.json"}}"""
    private val compact = """{"size":[300,160],"controls":[{"id":"k","type":"knob","rect":[10,10,50,50],"bind":{"param":"kx:main=0"}}]}"""

    private fun zip(vararg files: Pair<String, ByteArray>, method: Int = ZipEntry.DEFLATED): ByteArray {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            for ((n, d) in files) {
                val e = ZipEntry(n)
                if (method == ZipEntry.STORED) { e.method = ZipEntry.STORED; e.size = d.size.toLong(); e.compressedSize = d.size.toLong(); e.crc = CRC32().apply { update(d) }.value }
                z.putNextEntry(e); z.write(d); z.closeEntry()
            }
        }
        return bo.toByteArray()
    }
    private fun ok(vararg extra: Pair<String, ByteArray>) = zip("manifest.json" to manifest.toByteArray(), "layout/compact.json" to compact.toByteArray(), *extra)
    private fun rejects(b: ByteArray, keyPart: String) {
        try { SkinPackage.read(b); fail("应拒收（$keyPart）") } catch (e: SkinError) { assertTrue("原因「${e.key}」应含「$keyPart」", e.key.contains(keyPart)) }
    }

    // —— 自造最小媒体文件 ——
    private fun pngChunk(o: ByteArrayOutputStream, t: String, d: ByteArray) {
        fun i32(v: Int) { o.write(v ushr 24); o.write(v ushr 16); o.write(v ushr 8); o.write(v) }
        i32(d.size); o.write(t.toByteArray()); o.write(d); i32(CRC32().apply { update(t.toByteArray()); update(d) }.value.toInt())
    }
    private fun png(w: Int, h: Int, frames: Int = 0): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ih = ByteArray(13).also { b -> for (k in 0..3) { b[k] = (w ushr (24 - 8 * k)).toByte(); b[4 + k] = (h ushr (24 - 8 * k)).toByte() }; b[8] = 8; b[9] = 6 }
        pngChunk(o, "IHDR", ih)
        if (frames > 0) pngChunk(o, "acTL", byteArrayOf(0, 0, (frames ushr 8).toByte(), frames.toByte(), 0, 0, 0, 0))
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
    private fun box(t: String, body: ByteArray): ByteArray { val o = ByteArrayOutputStream(); val n = body.size + 8; o.write(n ushr 24); o.write(n ushr 16); o.write(n ushr 8); o.write(n); o.write(t.toByteArray()); o.write(body); return o.toByteArray() }
    private fun be(v: Long, n: Int) = ByteArray(n) { (v ushr (8 * (n - 1 - it))).toByte() }
    private fun mp4(w: Int, h: Int, sec: Int, video: Boolean = true): ByteArray {
        val mvhd = box("mvhd", ByteArray(4) + be(0, 4) + be(0, 4) + be(1000, 4) + be(sec * 1000L, 4) + ByteArray(80))
        val tkhd = box("tkhd", ByteArray(4) + ByteArray(20) + ByteArray(8) + ByteArray(8) + ByteArray(36) + be(w.toLong() shl 16, 4) + be(h.toLong() shl 16, 4))
        val hdlr = box("hdlr", ByteArray(4) + ByteArray(4) + (if (video) "vide" else "soun").toByteArray() + ByteArray(12))
        val trak = box("trak", tkhd + box("mdia", hdlr))
        return box("ftyp", "isom".toByteArray() + ByteArray(4)) + box("moov", mvhd + trak)
    }

    @Test fun defaultSkinAssetIsValid() {
        val f = listOf(File("src/main/assets/skins/default.mkxs"), File("app/src/main/assets/skins/default.mkxs")).first { it.isFile }
        val r = SkinPackage.read(f.readBytes())
        assertEquals("micmask.default", r.manifest.id)
        assertNotNull(r.layouts["compact"]); assertNotNull(r.layouts["rack"]); assertNotNull(r.layouts["rack"]!!.list)
        assertTrue(r.styles.types.containsKey("knob"))
    }

    @Test fun minimalOk() {
        val got = HashMap<String, Int>()
        val r = SkinPackage.read(ok("img/a.png" to png(64, 32), "img/b.gif" to gif(10, 10, 3), "video/bg.mp4" to mp4(1920, 1080, 30))) { n, d -> got[n] = d.size }
        assertEquals(setOf("manifest.json", "layout/compact.json", "img/a.png", "img/b.gif", "video/bg.mp4"), got.keys)
        assertEquals(3, r.entries["img/b.gif"]!!.media!!.frames)
        assertEquals(30_000L, r.entries["video/bg.mp4"]!!.media!!.ms)
    }

    @Test fun storedOk() { SkinPackage.read(ok(method = ZipEntry.STORED)) }
    private fun ok(method: Int) = zip("manifest.json" to manifest.toByteArray(), "layout/compact.json" to compact.toByteArray(), method = method)

    @Test fun pathTraversalAndBadNames() {
        rejects(ok("img/../../x.png" to png(4, 4)), "路径不合法")
        rejects(ok("/abs.png" to png(4, 4)), "路径不合法")
        rejects(ok("img\\x.png" to png(4, 4)), "路径不合法")
        rejects(ok("img/中文.png" to png(4, 4)), "路径不合法")
        rejects(ok("img//x.png" to png(4, 4)), "路径不合法")
    }

    @Test fun scriptsRejected() {
        for (n in listOf("img/x.js", "layout/a.html", "classes.dex", "lib/a.so", "img/a.svg", "x.lua")) rejects(ok(n to "1".toByteArray()), "脚本或可执行")
        rejects(ok("readme.txt" to "1".toByteArray()), "不允许的文件")
        rejects(ok("img/x.json" to "{}".toByteArray()), "不允许的文件")
    }

    @Test fun duplicateCaseInsensitive() {
        val z = zip("manifest.json" to manifest.toByteArray(), "layout/compact.json" to compact.toByteArray(), "img/A.png" to png(4, 4), "img/a.png" to png(4, 4))
        rejects(z, "重复文件名")
    }

    @Test fun entryCountLimit() {
        val files = (0 until SkinPackage.MAX_ENTRIES).map { "img/p$it.png" to png(2, 2) }.toTypedArray()
        rejects(ok(*files), "条目过多")
    }

    @Test fun zipBombRatio() {
        rejects(ok("img/bomb.png" to ByteArray(2 shl 20)), "压缩比异常")
    }

    @Test fun perFileAndJsonLimits() {
        val big = ByteArray((SkinPackage.MAX_JSON + 10).toInt()) { ' '.code.toByte() }
        rejects(zip("manifest.json" to big, "layout/compact.json" to compact.toByteArray()), "文件过大")
    }

    @Test fun packageSizeLimit() { rejects(ByteArray((SkinPackage.MAX_PACKAGE + 1).toInt()), "过大") }

    @Test fun imageLimits() {
        rejects(ok("img/huge.png" to png(4096, 16)), "图片尺寸超限")
        rejects(ok("img/many.png" to png(16, 16, frames = 301)), "帧数过多")
        rejects(ok("img/many.gif" to gif(8, 8, 301)), "帧数过多")
        rejects(ok("img/fake.png" to "GIF89a....".toByteArray()), "格式与扩展名不符")
        rejects(ok("img/fake.jpg" to png(4, 4)), "格式与扩展名不符")
    }

    @Test fun videoLimits() {
        SkinPackage.read(ok("video/p.mp4" to mp4(1080, 1920, 10)))   // 竖屏 1080p 可以
        rejects(ok("video/4k.mp4" to mp4(3840, 2160, 10)), "分辨率超限")
        rejects(ok("video/long.mp4" to mp4(1280, 720, 31)), "视频过长")
        rejects(ok("video/audio.mp4" to mp4(1280, 720, 5, video = false)), "视频格式无效")
        rejects(ok("video/x.mp4" to png(4, 4)), "视频格式无效")
    }

    @Test fun fontChecks() {
        val ttf = byteArrayOf(0, 1, 0, 0) + ByteArray(64)
        val m = """{"format":1,"id":"t","name":"T","layouts":{"compact":"layout/compact.json"},"fonts":{"f":"font/a.ttf"}}"""
        SkinPackage.read(zip("manifest.json" to m.toByteArray(), "layout/compact.json" to compact.replace("\"bind\"", "\"style\":{\"font\":\"f\"},\"bind\"").toByteArray(), "font/a.ttf" to ttf))
        rejects(ok("font/b.ttf" to "<html>".toByteArray() + ByteArray(16)), "字体文件无效")
        rejects(ok(*(0..4).map { "font/f$it.otf" to ("OTTO".toByteArray() + ByteArray(16)) }.toTypedArray()), "字体过多")
        // 布局用了没声明的字体
        rejects(zip("manifest.json" to manifest.toByteArray(), "layout/compact.json" to compact.replace("\"bind\"", "\"style\":{\"font\":\"nope\"},\"bind\"").toByteArray()), "字体未在")
    }

    @Test fun jsonDepthAndGarbage() {
        val deep = "[".repeat(40) + "]".repeat(40)
        rejects(zip("manifest.json" to manifest.toByteArray(), "layout/compact.json" to """{"size":[300,160],"x":$deep}""".toByteArray()), "JSON 格式错误")
        rejects(zip("manifest.json" to "{\"format\":1,".toByteArray(), "layout/compact.json" to compact.toByteArray()), "JSON 格式错误")
        rejects(zip("manifest.json" to byteArrayOf(0xC3.toByte(), 0x28), "layout/compact.json" to compact.toByteArray()), "UTF-8")
    }

    @Test fun manifestAndLayoutSemantics() {
        rejects(zip("layout/compact.json" to compact.toByteArray()), "缺少 manifest.json")
        rejects(zip("manifest.json" to manifest.replace("\"format\":1", "\"format\":2").toByteArray(), "layout/compact.json" to compact.toByteArray()), "格式版本")
        rejects(zip("manifest.json" to manifest.replace("t.skin", "../x").toByteArray(), "layout/compact.json" to compact.toByteArray()), "不合法")
        rejects(zip("manifest.json" to manifest.toByteArray()), "找不到文件")
        fun lay(c: String) = zip("manifest.json" to manifest.toByteArray(), "layout/compact.json" to c.toByteArray())
        rejects(lay("""{"size":[300,160],"controls":[{"id":"a","type":"script","rect":[0,0,10,10]}]}"""), "未知控件类型")
        rejects(lay("""{"size":[300,160],"controls":[{"id":"a","type":"button","rect":[0,0,10,10],"bind":{"action":"http.get"}}]}"""), "不支持的动作")
        rejects(lay("""{"size":[300,160],"controls":[{"id":"a","type":"knob","rect":[0,0,10,10],"bind":{"param":"sys:exec"}}]}"""), "参数绑定不合法")
        rejects(lay("""{"size":[300,160],"controls":[{"id":"a","type":"knob","rect":[0,0,10,10]}]}"""), "需要绑定参数")
        rejects(lay("""{"size":[300,160],"controls":[{"id":"a","type":"image","rect":[0,0,10,10],"style":{"image":"img/none.png"}}]}"""), "找不到图片")
        rejects(lay("""{"size":[300,160],"controls":[{"id":"a","type":"label","rect":[0,0,10,10],"style":{"color":"red"}}]}"""), "颜色格式")
        rejects(lay("""{"size":[300,160],"controls":[{"id":"a","type":"label","rect":[0,0,10,10],"class":"missing"}]}"""), "找不到样式类")
        rejects(lay("""{"size":[300,160],"controls":[{"id":"a","type":"label","rect":[0,0,10,10]},{"id":"a","type":"label","rect":[0,0,10,10]}]}"""), "重复")
        rejects(lay("""{"size":[10,160]}"""), "size 超出范围")
        rejects(lay("""{"size":[300,160],"background":{"video":"video/none.mp4"}}"""), "找不到视频")
    }

    @Test fun styleClassesMergeAndFallback() {
        val m = """{"format":1,"id":"t","name":"T","layouts":{"compact":"layout/compact.json"},"styles":"layout/styles.json"}"""
        val styles = """{"types":{"knob":{"trackColor":"#112233","fillColor":"#445566"}},"classes":{"a":{"fillColor":"#FF0000","radius":4},"b":{"radius":8}}}"""
        val lay = """{"size":[300,160],"controls":[{"id":"k","type":"knob","rect":[0,0,40,40],"class":"a b","style":{"thumbColor":"#00FF0080"},"bind":{"param":"kx:slot=3:p=1"}}]}"""
        val r = SkinPackage.read(zip("manifest.json" to m.toByteArray(), "layout/compact.json" to lay.toByteArray(), "layout/styles.json" to styles.toByteArray()))
        val s = r.layouts["compact"]!!.controls[0].style
        assertEquals(0xFF112233.toInt(), s.trackColor)       // 类型默认
        assertEquals(0xFFFF0000.toInt(), s.fillColor)        // 类 a 覆盖类型默认
        assertEquals(8f, s.radius)                           // 后面的类 b 覆盖 a
        assertEquals(0x8000FF00.toInt(), s.thumbColor)       // 内联 #RRGGBBAA → ARGB
        assertEquals(null, s.fontSize)                       // 未指定 → 渲染时回落默认皮肤
        val fb = SkinStyle(fontSize = 11f, trackColor = 1)
        assertEquals(11f, s.over(fb).fontSize); assertEquals(0xFF112233.toInt(), s.over(fb).trackColor)
        val p = r.layouts["compact"]!!.controls[0].bind.param as SkinParam.Slot
        assertEquals(3, p.pgm); assertEquals(1, p.idx)
    }

    @Test fun corruptedCrcAndSizeLie() {
        val good = ok(method = ZipEntry.STORED)
        // 改坏 layout 内容一个字节（STORED，CRC 不再匹配）
        val s = String(good, Charsets.ISO_8859_1); val i = s.indexOf("\"size\"")
        val bad = good.copyOf(); bad[i + 1] = 'X'.code.toByte()
        rejects(bad, "数据损坏")
    }

    @Test fun symlinkRejected() {
        val z = ok(method = ZipEntry.STORED)
        // 把第一个中央目录条目标成 Unix 符号链接（version made by = 3，外部属性 0xA1FF）
        val cd = run { var p = -1; for (k in 0 until z.size - 4) if (z[k] == 0x50.toByte() && z[k + 1] == 0x4b.toByte() && z[k + 2] == 1.toByte() && z[k + 3] == 2.toByte()) { p = k; break }; p }
        assertTrue(cd > 0)
        val b = z.copyOf(); b[cd + 5] = 3; b[cd + 40] = 0xFF.toByte(); b[cd + 41] = 0xA1.toByte()
        rejects(b, "符号链接")
    }
}
