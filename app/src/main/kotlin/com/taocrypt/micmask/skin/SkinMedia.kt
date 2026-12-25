package com.taocrypt.micmask.skin

/**
 * 皮肤里图片 / 字体 / 视频的文件头探测（纯 Kotlin）：导入时在解码之前就拿到尺寸与帧数，
 * 先拒收超限的，避免把「解压炸弹」交给系统解码器。内容类型必须与扩展名一致。
 */
object SkinMedia {
    private fun be16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)
    private fun be32(b: ByteArray, o: Int) = (be16(b, o).toLong() shl 16) or be16(b, o + 2).toLong()
    private fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun le24(b: ByteArray, o: Int) = le16(b, o) or ((b[o + 2].toInt() and 0xff) shl 16)
    private fun le32(b: ByteArray, o: Int) = le16(b, o).toLong() or (le16(b, o + 2).toLong() shl 16)
    private fun tag(b: ByteArray, o: Int) = if (o + 4 <= b.size) String(b, o, 4, Charsets.ISO_8859_1) else ""
    private fun bad(name: String): Nothing = throw SkinError("图片格式与扩展名不符或已损坏：{0}", name)

    fun probeImage(b: ByteArray, name: String): SkinPackage.MediaInfo {
        val ext = name.substringAfterLast('.').lowercase()
        return when (ext) {
            "png", "apng" -> png(b, name)
            "jpg", "jpeg" -> jpeg(b, name)
            "gif" -> gif(b, name)
            "webp" -> webp(b, name)
            else -> bad(name)
        }
    }

    private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private fun png(b: ByteArray, name: String): SkinPackage.MediaInfo {
        if (b.size < 33 || !b.copyOfRange(0, 8).contentEquals(PNG_SIG) || tag(b, 12) != "IHDR") bad(name)
        val w = be32(b, 16).toInt(); val h = be32(b, 20).toInt()
        var p = 8; var frames = 1
        while (p + 12 <= b.size) {
            val len = be32(b, p); val t = tag(b, p + 4)
            if (len < 0 || p + 12 + len > b.size) bad(name)
            if (t == "acTL" && len >= 8) frames = be32(b, p + 8).toInt().let { if (it <= 0) bad(name) else it }
            if (t == "IEND") break
            p += 12 + len.toInt()
        }
        return SkinPackage.MediaInfo(w, h, frames)
    }

    private fun jpeg(b: ByteArray, name: String): SkinPackage.MediaInfo {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) bad(name)
        var p = 2
        while (p + 4 <= b.size) {
            if (b[p] != 0xFF.toByte()) bad(name)
            val m = b[p + 1].toInt() and 0xff
            if (m == 0xFF) { p++; continue }
            if (m == 0xD8 || m in 0xD0..0xD7 || m == 0x01) { p += 2; continue }
            val len = be16(b, p + 2)
            if (len < 2) bad(name)
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                if (p + 9 > b.size) bad(name)
                return SkinPackage.MediaInfo(be16(b, p + 7), be16(b, p + 5), 1)
            }
            p += 2 + len
        }
        bad(name)
    }

    private fun gif(b: ByteArray, name: String): SkinPackage.MediaInfo {
        if (b.size < 13 || !(tag(b, 0) == "GIF8" && (b[4] == '7'.code.toByte() || b[4] == '9'.code.toByte()))) bad(name)
        val w = le16(b, 6); val h = le16(b, 8)
        var p = 13
        if (b[10].toInt() and 0x80 != 0) p += 3 * (1 shl ((b[10].toInt() and 7) + 1))
        var frames = 0
        fun skipSub() { while (true) { if (p >= b.size) bad(name); val n = b[p].toInt() and 0xff; p++; if (n == 0) return; p += n } }
        while (p < b.size) {
            when (b[p].toInt() and 0xff) {
                0x2C -> {
                    if (p + 10 > b.size) bad(name)
                    val f = b[p + 9].toInt() and 0xff; p += 10
                    if (f and 0x80 != 0) p += 3 * (1 shl ((f and 7) + 1))
                    p++   // LZW 最小码长
                    skipSub(); frames++
                    if (frames > SkinPackage.MAX_FRAMES) return SkinPackage.MediaInfo(w, h, frames)
                }
                0x21 -> { p += 2; skipSub() }
                0x3B -> break
                else -> bad(name)
            }
        }
        if (frames == 0) bad(name)
        return SkinPackage.MediaInfo(w, h, frames)
    }

    private fun webp(b: ByteArray, name: String): SkinPackage.MediaInfo {
        if (b.size < 30 || tag(b, 0) != "RIFF" || tag(b, 8) != "WEBP") bad(name)
        var p = 12; var w = 0; var h = 0; var frames = 0; var still = false
        while (p + 8 <= b.size) {
            val t = tag(b, p); val len = le32(b, p + 4)
            if (len < 0 || p + 8 + len > b.size) bad(name)
            val d = p + 8
            when (t) {
                "VP8X" -> if (len >= 10) { w = le24(b, d + 4) + 1; h = le24(b, d + 7) + 1 }
                "VP8 " -> if (len >= 10 && w == 0) { w = le16(b, d + 6) and 0x3fff; h = le16(b, d + 8) and 0x3fff; still = true } else still = true
                "VP8L" -> if (len >= 5 && w == 0) { val v = le32(b, d + 1); w = (v and 0x3fff).toInt() + 1; h = ((v shr 14) and 0x3fff).toInt() + 1; still = true } else still = true
                "ANMF" -> frames++
            }
            p += 8 + len.toInt() + (len.toInt() and 1)
        }
        if (w == 0 || (frames == 0 && !still)) bad(name)
        return SkinPackage.MediaInfo(w, h, maxOf(1, frames))
    }

    /** 只收 TrueType / OpenType 单字体（不收 .ttc 集合与 WOFF） */
    fun checkFont(b: ByteArray, name: String) {
        if (b.size < 12) throw SkinError("字体文件无效：{0}", name)
        val t = tag(b, 0)
        val ok = (b[0].toInt() == 0 && b[1].toInt() == 1 && b[2].toInt() == 0 && b[3].toInt() == 0) || t == "OTTO" || t == "true"
        if (!ok) throw SkinError("字体文件无效：{0}", name)
    }

    /**
     * MP4：读 moov/mvhd 时长、各 trak 的 tkhd 宽高与 hdlr 类型；必须至少有一条视频轨（音轨忽略，播放时也只取视频轨）。
     */
    fun probeMp4(b: ByteArray, name: String): SkinPackage.MediaInfo {
        fun badv(): Nothing = throw SkinError("视频格式无效（需要 MP4，含视频轨）：{0}", name)
        if (tag(b, 4) != "ftyp") badv()
        var ms = -1L; var vw = 0; var vh = 0
        fun boxes(s: Int, e: Int, f: (String, Int, Int) -> Unit) {
            var p = s
            while (p + 8 <= e) {
                var sz = be32(b, p); val t = tag(b, p + 4); var hd = 8
                if (sz == 1L) { if (p + 16 > e) badv(); sz = (be32(b, p + 8) shl 32) or be32(b, p + 12); hd = 16 }
                else if (sz == 0L) sz = (e - p).toLong()
                if (sz < hd || p + sz > e) badv()
                f(t, p + hd, (p + sz).toInt()); p = (p + sz).toInt()
            }
        }
        var moov = false
        boxes(0, b.size) { t, s, e ->
            if (t != "moov") return@boxes
            moov = true
            boxes(s, e) { t2, s2, e2 ->
                if (t2 == "mvhd" && e2 - s2 >= 20) {
                    val v = b[s2].toInt()
                    val (ts, dur) = if (v == 1 && e2 - s2 >= 32) be32(b, s2 + 20) to ((be32(b, s2 + 24) shl 32) or be32(b, s2 + 28)) else be32(b, s2 + 12) to be32(b, s2 + 16)
                    if (ts > 0) ms = dur * 1000 / ts
                }
                if (t2 == "trak") {
                    var w = 0; var h = 0; var vide = false
                    boxes(s2, e2) { t3, s3, e3 ->
                        if (t3 == "tkhd") {
                            val v = b[s3].toInt(); val off = if (v == 1) 4 + 8 + 8 + 4 + 4 + 8 + 8 + 2 + 2 + 2 + 2 + 36 else 4 + 4 + 4 + 4 + 4 + 4 + 8 + 2 + 2 + 2 + 2 + 36
                            if (s3 + off + 8 <= e3) { w = (be32(b, s3 + off) shr 16).toInt(); h = (be32(b, s3 + off + 4) shr 16).toInt() }
                        }
                        if (t3 == "mdia") boxes(s3, e3) { t4, s4, e4 -> if (t4 == "hdlr" && e4 - s4 >= 12 && tag(b, s4 + 8) == "vide") vide = true }
                    }
                    if (vide && vw == 0) { vw = w; vh = h }
                }
            }
        }
        if (!moov || vw <= 0 || vh <= 0 || ms < 0) badv()
        return SkinPackage.MediaInfo(vw, vh, 2, ms, true)
    }
}
