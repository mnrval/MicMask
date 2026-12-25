package com.taocrypt.micmask.skin

import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * 导入失败的原因：[key] 是中文界面模板（界面 tr(key, *args)），[args] 填 {0}{1}…；i18n_check 收集 SkinError("…") 字面量。
 */
class SkinError(val key: String, vararg val args: Any?) : Exception(key)

/**
 * `.mkxs` 皮肤包校验（纯 Kotlin，不依赖 Android，可单测）。规范见 docs/skin-spec.md。
 * 自己读 zip 中央目录（不用 ZipInputStream）：这样能在解压前就按声明大小、压缩比、路径、符号链接、加密、重复名拒收，
 * 解压时再按声明大小封顶并核对 CRC —— 整包任何一项不过就整包拒收，不部分导入。
 * 逐个条目解压后交给 [sink]（导入时写临时目录，成功再改名；单测写内存）。
 */
object SkinPackage {
    const val EXT = ".mkxs"
    const val MAX_PACKAGE = 32L shl 20
    const val MAX_ENTRIES = 512
    const val MAX_FILE = 16L shl 20
    const val MAX_TOTAL = 64L shl 20
    const val MAX_RATIO = 100
    const val MAX_IMG_SIDE = 2048
    const val MAX_FRAMES = 300
    const val MAX_FONT = 4L shl 20
    const val MAX_FONTS = 4
    const val MAX_JSON = 512L shl 10
    const val MAX_VIDEO_LONG = 1920
    const val MAX_VIDEO_SHORT = 1080
    const val MAX_VIDEO_MS = 30_000L
    const val MAX_PATH = 160

    private val PATH_OK = Regex("[A-Za-z0-9._/-]+")
    /** 可执行 / 可带脚本的内容：一律拒收（另有白名单，这里只为给出更明确的原因） */
    val FORBIDDEN_EXT = setOf("js", "mjs", "html", "htm", "xhtml", "svg", "dex", "so", "jar", "apk", "class", "kts", "kt", "lua", "py", "sh", "bat", "cmd", "exe", "dll", "wasm", "php", "jsp")
    val IMG_EXT = setOf("png", "apng", "jpg", "jpeg", "webp", "gif")
    val FONT_EXT = setOf("ttf", "otf")
    val VIDEO_EXT = setOf("mp4")

    enum class Kind { MANIFEST, LAYOUT, IMAGE, FONT, VIDEO }
    class MediaInfo(val w: Int, val h: Int, val frames: Int, val ms: Long = 0, val animated: Boolean = frames > 1)
    class Entry(val name: String, val kind: Kind, val size: Long, val media: MediaInfo?)
    class Result(val manifest: SkinManifest, val layouts: Map<String, SkinLayout>, val styles: SkinStyles, val entries: Map<String, Entry>)

    /** 按扩展名 / 目录判类；不允许的直接抛 [SkinError] */
    fun kindOf(name: String): Kind {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in FORBIDDEN_EXT) throw SkinError("皮肤包含脚本或可执行文件（{0}），已拒收", name)
        val dir = name.substringBefore('/', "")
        return when {
            name == "manifest.json" -> Kind.MANIFEST
            dir == "layout" && ext == "json" -> Kind.LAYOUT
            dir == "img" && ext in IMG_EXT -> Kind.IMAGE
            dir == "font" && ext in FONT_EXT -> Kind.FONT
            dir == "video" && ext in VIDEO_EXT -> Kind.VIDEO
            else -> throw SkinError("皮肤包含不允许的文件：{0}", name)
        }
    }

    /** 路径规则：相对路径、[A-Za-z0-9._/-]、无 ..、无空段、无反斜杠、长度 ≤ 160、深度 ≤ 4 */
    fun checkPath(name: String) {
        val ok = name.isNotEmpty() && name.length <= MAX_PATH && !name.startsWith("/") && '\\' !in name && PATH_OK.matches(name) &&
            name.trimEnd('/').split('/').let { seg -> seg.size <= 4 && seg.none { it.isEmpty() || it == "." || it == ".." } }
        if (!ok) throw SkinError("皮肤包路径不合法：{0}", name.take(80))
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int) = (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)

    private class Cd(val name: String, val method: Int, val crc: Long, val csize: Long, val usize: Long, val lho: Long)

    /**
     * 校验整包。[sink] 收到每个通过校验的文件（名字、解压后内容）；抛 [SkinError] 表示拒收。
     */
    fun read(zip: ByteArray, sink: (String, ByteArray) -> Unit = { _, _ -> }): Result {
        if (zip.size > MAX_PACKAGE) throw SkinError("皮肤包过大（上限 {0} MB）", MAX_PACKAGE shr 20)
        if (zip.size < 22) throw SkinError("不是有效的 .mkxs 皮肤包")
        // —— 中央目录 ——
        var eocd = -1
        val lo = maxOf(0, zip.size - 22 - 65535)
        for (i in zip.size - 22 downTo lo) if (u32(zip, i) == 0x06054b50L) { eocd = i; break }
        if (eocd < 0) throw SkinError("不是有效的 .mkxs 皮肤包")
        val disk = u16(zip, eocd + 4); val cdDisk = u16(zip, eocd + 6)
        val nThis = u16(zip, eocd + 8); val n = u16(zip, eocd + 10)
        val cdSize = u32(zip, eocd + 12); val cdOff = u32(zip, eocd + 16)
        if (disk != 0 || cdDisk != 0 || nThis != n || n == 0xffff || cdOff == 0xffffffffL) throw SkinError("不支持分卷或 ZIP64 皮肤包")
        if (n > MAX_ENTRIES) throw SkinError("皮肤包条目过多（{0}，上限 {1}）", n, MAX_ENTRIES)
        if (cdOff + cdSize > eocd) throw SkinError("不是有效的 .mkxs 皮肤包")
        val cds = ArrayList<Cd>(n)
        val seen = HashSet<String>()
        var p = cdOff.toInt(); var total = 0L
        repeat(n) {
            if (p + 46 > eocd || u32(zip, p) != 0x02014b50L) throw SkinError("不是有效的 .mkxs 皮肤包")
            val made = u16(zip, p + 4); val flags = u16(zip, p + 8); val method = u16(zip, p + 10)
            val crc = u32(zip, p + 16); val cs = u32(zip, p + 20); val us = u32(zip, p + 24)
            val nl = u16(zip, p + 28); val xl = u16(zip, p + 30); val cl = u16(zip, p + 32)
            val ext = u32(zip, p + 38); val lho = u32(zip, p + 42)
            if (p + 46 + nl > eocd) throw SkinError("不是有效的 .mkxs 皮肤包")
            val name = String(zip, p + 46, nl, Charsets.ISO_8859_1)
            p += 46 + nl + xl + cl
            checkPath(name)
            if (!seen.add(name.lowercase())) throw SkinError("皮肤包有重复文件名：{0}", name)
            if (flags and 1 != 0) throw SkinError("不支持加密的皮肤包")
            if ((made shr 8) == 3 && ((ext ushr 16) and 0xF000L) == 0xA000L) throw SkinError("皮肤包含符号链接：{0}", name)
            if (name.endsWith("/")) return@repeat   // 目录条目
            if (method != 0 && method != 8) throw SkinError("皮肤包压缩方式不支持：{0}", name)
            val kind = kindOf(name)
            val cap = when (kind) { Kind.MANIFEST, Kind.LAYOUT -> MAX_JSON; Kind.FONT -> MAX_FONT; else -> MAX_FILE }
            if (us > cap) throw SkinError("文件过大：{0}（上限 {1} KB）", name, cap shr 10)
            if (us > 64 * 1024 && cs > 0 && us / cs > MAX_RATIO) throw SkinError("压缩比异常（疑似 zip 炸弹）：{0}", name)
            if (cs == 0L && us > 0 && method == 8) throw SkinError("压缩比异常（疑似 zip 炸弹）：{0}", name)
            total += us
            if (total > MAX_TOTAL) throw SkinError("皮肤包解压后过大（上限 {0} MB）", MAX_TOTAL shr 20)
            cds += Cd(name, method, crc, cs, us, lho)
        }
        // —— 逐个解压 + 内容校验 ——
        val entries = LinkedHashMap<String, Entry>()
        val json = HashMap<String, String>()
        var fonts = 0
        for (c in cds) {
            val data = extract(zip, c)
            val kind = kindOf(c.name)
            val media = when (kind) {
                Kind.MANIFEST, Kind.LAYOUT -> { json[c.name] = utf8(data, c.name); null }
                Kind.IMAGE -> SkinMedia.probeImage(data, c.name).also {
                    if (it.w <= 0 || it.h <= 0 || it.w > MAX_IMG_SIDE || it.h > MAX_IMG_SIDE) throw SkinError("图片尺寸超限：{0}（{1}×{2}，上限 {3}×{3}）", c.name, it.w, it.h, MAX_IMG_SIDE)
                    if (it.frames > MAX_FRAMES) throw SkinError("动图帧数过多：{0}（{1} 帧，上限 {2}）", c.name, it.frames, MAX_FRAMES)
                }
                Kind.FONT -> { if (++fonts > MAX_FONTS) throw SkinError("字体过多（上限 {0} 个）", MAX_FONTS); SkinMedia.checkFont(data, c.name); null }
                Kind.VIDEO -> SkinMedia.probeMp4(data, c.name).also {
                    val lg = maxOf(it.w, it.h); val sh = minOf(it.w, it.h)
                    if (lg > MAX_VIDEO_LONG || sh > MAX_VIDEO_SHORT) throw SkinError("视频分辨率超限：{0}（{1}×{2}，上限 1080p）", c.name, it.w, it.h)
                    if (it.ms > MAX_VIDEO_MS + 500) throw SkinError("视频过长：{0}（上限 {1} 秒）", c.name, MAX_VIDEO_MS / 1000)
                }
            }
            entries[c.name] = Entry(c.name, kind, data.size.toLong(), media)
            sink(c.name, data)
        }
        val mtext = json["manifest.json"] ?: throw SkinError("皮肤包缺少 manifest.json")
        val manifest = SkinManifest.parse(parseJson(mtext, "manifest.json"), entries.keys)
        val styles = manifest.styles?.let { SkinStyles.parse(parseJson(json[it] ?: throw SkinError("找不到文件：{0}", it), it), entries, manifest) } ?: SkinStyles.EMPTY
        val layouts = LinkedHashMap<String, SkinLayout>()
        for ((k, path) in manifest.layouts) {
            val t = json[path] ?: throw SkinError("找不到文件：{0}", path)
            layouts[k] = SkinLayout.parse(parseJson(t, path), entries, manifest, styles)
        }
        if ("compact" !in layouts) throw SkinError("manifest.layouts 缺少 compact")
        return Result(manifest, layouts, styles, entries)
    }

    private fun parseJson(t: String, name: String): Any? = try { SkinJson.parse(t) } catch (e: SkinJsonException) { throw SkinError("JSON 格式错误：{0}（{1}）", name, e.message ?: "") }

    private fun utf8(b: ByteArray, name: String): String {
        val d = Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        return try { d.decode(java.nio.ByteBuffer.wrap(b)).toString() } catch (e: Exception) { throw SkinError("JSON 不是 UTF-8：{0}", name) }
    }

    private fun extract(zip: ByteArray, c: Cd): ByteArray {
        val o = c.lho.toInt()
        if (c.lho + 30 > zip.size || u32(zip, o) != 0x04034b50L) throw SkinError("不是有效的 .mkxs 皮肤包")
        val nl = u16(zip, o + 26); val xl = u16(zip, o + 28)
        if (o + 30 + nl > zip.size || String(zip, o + 30, nl, Charsets.ISO_8859_1) != c.name) throw SkinError("皮肤包本地文件头与目录不一致：{0}", c.name)
        val start = o + 30 + nl + xl
        if (start + c.csize > zip.size) throw SkinError("不是有效的 .mkxs 皮肤包")
        val out: ByteArray
        if (c.method == 0) {
            if (c.csize != c.usize) throw SkinError("不是有效的 .mkxs 皮肤包")
            out = zip.copyOfRange(start, start + c.csize.toInt())
        } else {
            out = ByteArray(c.usize.toInt())
            val inf = Inflater(true)
            try {
                inf.setInput(zip, start, c.csize.toInt())
                var got = 0
                while (got < out.size) {
                    val k = inf.inflate(out, got, out.size - got)
                    if (k == 0) { if (inf.finished() || inf.needsDictionary() || inf.needsInput()) break }
                    got += k
                }
                // 声明大小之外还有数据 = 大小作假
                val probe = ByteArray(1)
                if (got != out.size || (!inf.finished() && inf.inflate(probe) > 0)) throw SkinError("皮肤包文件大小与声明不符：{0}", c.name)
            } catch (e: java.util.zip.DataFormatException) { throw SkinError("皮肤包数据损坏：{0}", c.name) } finally { inf.end() }
        }
        val crc = CRC32().apply { update(out) }.value
        if (crc != c.crc) throw SkinError("皮肤包数据损坏：{0}", c.name)
        return out
    }
}
