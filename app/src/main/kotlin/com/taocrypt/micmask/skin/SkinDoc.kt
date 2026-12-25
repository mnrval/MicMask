package com.taocrypt.micmask.skin

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * App 内皮肤编辑器的文档模型（纯 Kotlin，可单测）：直接编辑 .mkxs 里的 JSON 树（manifest / 布局 / styles）与媒体文件，
 * 保存时打成 .mkxs 并走 [SkinPackage.read] 同一套校验（编辑器产物与导入的包同等对待）。
 * 撤销 / 重做按「整份文档快照」做（JSON 序列化后的文本 + 媒体文件表的浅拷贝，图片字节共用）。
 */
class SkinDoc private constructor(
    var manifest: MutableMap<String, Any?>,
    val layouts: MutableMap<String, MutableMap<String, Any?>>,
    var styles: MutableMap<String, Any?>?,
    val files: MutableMap<String, ByteArray>,
) {
    companion object {
        const val COMPACT = "compact"; const val RACK = "rack"
        /** 悬浮窗尺寸（dp）：与内置默认皮肤一致 */
        val DEFAULT_SIZE = mapOf(COMPACT to (300.0 to 168.0), RACK to (320.0 to 440.0))
        private val ID_OK = Regex("[^A-Za-z0-9._-]")

        /** 从已有 .mkxs 复制（先整包校验） */
        fun fromPackage(zip: ByteArray): SkinDoc {
            val raw = LinkedHashMap<String, ByteArray>()
            SkinPackage.read(zip) { n, d -> raw[n] = d }
            fun json(n: String): MutableMap<String, Any?> = mutable(SkinJson.parse(String(raw[n] ?: throw SkinError("找不到文件：{0}", n), Charsets.UTF_8))) as? MutableMap<String, Any?> ?: throw SkinError("布局必须是对象")
            val m = json("manifest.json")
            val lays = LinkedHashMap<String, MutableMap<String, Any?>>()
            (m["layouts"] as? Map<*, *>)?.forEach { (k, p) -> lays[k as String] = json(p as String) }
            val stPath = m["styles"] as? String
            val st = stPath?.let { json(it) }
            val files = LinkedHashMap<String, ByteArray>()
            for ((n, d) in raw) if (SkinPackage.kindOf(n).let { it == SkinPackage.Kind.IMAGE || it == SkinPackage.Kind.VIDEO || it == SkinPackage.Kind.FONT }) files[n] = d
            return SkinDoc(m, lays, st, files).also { it.normalize() }
        }

        /** 新建：空白画布（悬浮窗尺寸、深色底、电源键与机架名），可直接保存使用 */
        fun blank(id: String, name: String): SkinDoc {
            val m = linkedMapOf<String, Any?>("format" to 1.0, "id" to id, "name" to name, "version" to "1.0.0", "author" to "", "maxFps" to 30.0)
            val lays = LinkedHashMap<String, MutableMap<String, Any?>>()
            val (w, h) = DEFAULT_SIZE.getValue(COMPACT)
            lays[COMPACT] = linkedMapOf("size" to mutableListOf<Any?>(w, h), "background" to linkedMapOf<String, Any?>("style" to linkedMapOf<String, Any?>("color" to "#1C1C1EE6", "radius" to 14.0)),
                "controls" to mutableListOf<Any?>(
                    linkedMapOf("id" to "name", "type" to "label", "rect" to mutableListOf<Any?>(12.0, 10.0, 220.0, 26.0), "bind" to linkedMapOf<String, Any?>("value" to "rack.name"), "style" to linkedMapOf<String, Any?>("fontSize" to 14.0, "marquee" to true)),
                    linkedMapOf("id" to "master", "type" to "toggle", "rect" to mutableListOf<Any?>(w - 44, h - 44, 36.0, 36.0), "text" to "@power", "bind" to linkedMapOf<String, Any?>("action" to "kx.on"), "style" to linkedMapOf<String, Any?>("radius" to 18.0)),
                ))
            return SkinDoc(m, lays, null, LinkedHashMap()).also { it.normalize() }
        }

        @Suppress("UNCHECKED_CAST")
        fun mutable(v: Any?): Any? = when (v) {
            is Map<*, *> -> LinkedHashMap<String, Any?>().also { o -> v.forEach { (k, x) -> o[k as String] = mutable(x) } }
            is List<*> -> v.mapTo(ArrayList()) { mutable(it) }
            else -> v
        }

        /** 确定性 JSON 输出（键按插入顺序；整数不带小数点） */
        fun toJson(v: Any?, sb: StringBuilder = StringBuilder(), ind: Int = 0): StringBuilder {
            fun nl(d: Int) { sb.append('\n'); repeat(d) { sb.append(' ') } }
            when (v) {
                null -> sb.append("null")
                is Boolean -> sb.append(v)
                is Number -> { val d = v.toDouble(); if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) sb.append(d.toLong()) else sb.append(d) }
                is String -> { sb.append('"'); for (c in v) when { c == '"' -> sb.append("\\\""); c == '\\' -> sb.append("\\\\"); c == '\n' -> sb.append("\\n"); c == '\r' -> sb.append("\\r"); c == '\t' -> sb.append("\\t"); c < ' ' -> sb.append("\\u%04x".format(c.code)); else -> sb.append(c) }; sb.append('"') }
                is Map<*, *> -> { if (v.isEmpty()) { sb.append("{}"); return sb }; sb.append('{'); var f = true
                    for ((k, x) in v) { if (!f) sb.append(','); f = false; nl(ind + 1); toJson(k.toString(), sb); sb.append(": "); toJson(x, sb, ind + 1) }; nl(ind); sb.append('}') }
                is List<*> -> { if (v.isEmpty() || v.all { it !is Map<*, *> && it !is List<*> }) { sb.append('['); v.forEachIndexed { i, x -> if (i > 0) sb.append(", "); toJson(x, sb, ind) }; sb.append(']'); return sb }
                    sb.append('['); v.forEachIndexed { i, x -> if (i > 0) sb.append(','); nl(ind + 1); toJson(x, sb, ind + 1) }; nl(ind); sb.append(']') }
                else -> sb.append('"').append(v.toString()).append('"')
            }
            return sb
        }
        fun safeName(n: String): String = n.substringAfterLast('/').replace(ID_OK, "_").trim('.', '_').take(60).ifEmpty { "file" }
    }

    // ———— manifest ————
    var id: String
        get() = manifest["id"] as? String ?: ""
        set(v) { manifest["id"] = v }
    var name: String
        get() = manifest["name"] as? String ?: ""
        set(v) { manifest["name"] = v }

    /** 布局与 styles 的路径固定（layout/<key>.json、layout/styles.json），manifest.layouts 按现有布局重写 */
    private fun normalize() {
        manifest["format"] = 1.0
        manifest["layouts"] = LinkedHashMap<String, Any?>().also { o -> for (k in listOf(COMPACT, RACK)) if (k in layouts) o[k] = "layout/$k.json" }
        if (styles != null) manifest["styles"] = "layout/styles.json" else manifest.remove("styles")
        for ((_, l) in layouts) if (l["controls"] !is MutableList<*>) l["controls"] = ArrayList<Any?>()
    }

    // ———— 控件 ————
    @Suppress("UNCHECKED_CAST")
    fun controls(lay: String): MutableList<MutableMap<String, Any?>> = (layouts[lay]?.get("controls") as? MutableList<MutableMap<String, Any?>>) ?: ArrayList()
    fun control(lay: String, id: String) = controls(lay).firstOrNull { it["id"] == id }
    fun size(lay: String): Pair<Double, Double> = (layouts[lay]?.get("size") as? List<*>)?.let { (it[0] as Number).toDouble() to (it[1] as Number).toDouble() } ?: DEFAULT_SIZE.getValue(lay)
    /** 展开机架页布局不存在时按默认尺寸建一个（带逐插件列表） */
    fun ensureLayout(lay: String) {
        if (lay in layouts) return
        snapshot()
        val (w, h) = DEFAULT_SIZE.getValue(lay)
        layouts[lay] = linkedMapOf("size" to mutableListOf<Any?>(w, h), "background" to linkedMapOf<String, Any?>("style" to linkedMapOf<String, Any?>("color" to "#1C1C1EE6", "radius" to 14.0)),
            "controls" to ArrayList<Any?>(), "list" to (if (lay == RACK) linkedMapOf<String, Any?>("rect" to mutableListOf<Any?>(8.0, 40.0, w - 16, h - 90), "rowHeight" to 40.0) else null)).also { if (lay != RACK) it.remove("list") }
        normalize()
    }

    /** 新增控件（带能通过校验的默认绑定），放在画布中间，返回 id */
    fun add(lay: String, type: String): String {
        require(type in SkinCtl.TYPES)
        snapshot()
        val ids = controls(lay).map { it["id"] as? String }.toSet()
        var n = 1; while ("$type$n" in ids) n++
        val id = "$type$n"
        val (w, h) = size(lay)
        val (cw, ch) = when (type) { "knob" -> 56.0 to 56.0; "slider" -> 120.0 to 24.0; "meter" -> 8.0 to 60.0; "xy" -> 96.0 to 96.0; "label" -> 120.0 to 22.0; "image" -> 48.0 to 48.0; "toggle" -> 44.0 to 26.0; else -> 64.0 to 28.0 }
        val bind: MutableMap<String, Any?> = when (type) {
            "knob", "slider" -> linkedMapOf("param" to "kx:main=0")
            "xy" -> linkedMapOf("x" to "kx:main=0", "y" to "kx:main=1")
            "button" -> linkedMapOf("action" to "mixer.rack")
            "toggle" -> linkedMapOf("action" to "kx.on")
            "meter" -> linkedMapOf("meter" to "out")
            "label" -> linkedMapOf("value" to "rack.name")
            else -> LinkedHashMap()
        }
        val c = linkedMapOf<String, Any?>("id" to id, "type" to type, "rect" to mutableListOf<Any?>(((w - cw) / 2).rounded(), ((h - ch) / 2).rounded(), cw, ch), "bind" to bind)
        if (type == "button") c["text"] = "@menu"
        controls(lay).add(c)
        return id
    }
    fun delete(lay: String, id: String) { snapshot(); controls(lay).removeAll { it["id"] == id } }
    @Suppress("UNCHECKED_CAST")
    fun rect(lay: String, id: String): DoubleArray? = (control(lay, id)?.get("rect") as? List<Any?>)?.let { r -> DoubleArray(4) { (r[it] as Number).toDouble() } }
    /** 移动 / 缩放：[snap] = 一次手势只记一次撤销（手势开始时 true） */
    fun setRect(lay: String, id: String, x: Double, y: Double, w: Double, h: Double, snap: Boolean = true) {
        val c = control(lay, id) ?: return
        if (snap) snapshot()
        val (lw, lh) = size(lay)
        val ww = w.coerceIn(4.0, lw); val hh = h.coerceIn(4.0, lh)
        c["rect"] = mutableListOf<Any?>(x.coerceIn(-ww + 8, lw - 8).rounded(), y.coerceIn(-hh + 8, lh - 8).rounded(), ww.rounded(), hh.rounded())
    }
    private fun Double.rounded() = Math.round(this * 2) / 2.0

    /** 改控件字段：[path] 如 "bind.param"、"style.fillColor"、"text"；value = null 删除该键（空对象一并删） */
    @Suppress("UNCHECKED_CAST")
    fun set(lay: String, id: String, path: String, value: Any?, snap: Boolean = true) {
        val c = control(lay, id) ?: return
        if (snap) snapshot()
        setPath(c, path, value)
    }
    /** 背景（layout.background）字段 */
    fun setBg(lay: String, path: String, value: Any?, snap: Boolean = true) {
        val l = layouts[lay] ?: return
        if (snap) snapshot()
        @Suppress("UNCHECKED_CAST")
        val bg = (l["background"] as? MutableMap<String, Any?>) ?: LinkedHashMap<String, Any?>().also { l["background"] = it }
        setPath(bg, path, value)
    }
    /**
     * test10 样式编辑：styles.types.<type> 的字段（type = knob / slider / button / toggle / meter / label / ball / list / search / background）。
     * 没有 styles 时建一个（manifest 的 styles 路径由 normalize 补上）；value = null 删除该键。
     */
    @Suppress("UNCHECKED_CAST")
    fun setType(type: String, path: String, value: Any?, snap: Boolean = true) {
        if (snap) snapshot()
        val st = styles ?: LinkedHashMap<String, Any?>().also { styles = it }
        val types = (st["types"] as? MutableMap<String, Any?>) ?: LinkedHashMap<String, Any?>().also { st["types"] = it }
        val t = (types[type] as? MutableMap<String, Any?>) ?: LinkedHashMap<String, Any?>().also { types[type] = it }
        setPath(t, path, value)
        if (t.isEmpty()) types.remove(type)
        normalize()
    }
    @Suppress("UNCHECKED_CAST")
    fun getType(type: String, path: String): Any? {
        var o: Any? = ((styles?.get("types") as? Map<String, Any?>)?.get(type))
        for (k in path.split('.')) o = (o as? Map<String, Any?>)?.get(k)
        return o
    }

    @Suppress("UNCHECKED_CAST")
    fun bg(lay: String): Map<String, Any?> = (layouts[lay]?.get("background") as? Map<String, Any?>) ?: emptyMap()

    @Suppress("UNCHECKED_CAST")
    private fun setPath(root: MutableMap<String, Any?>, path: String, value: Any?) {
        val ks = path.split('.')
        var o = root
        val chain = ArrayList<Pair<MutableMap<String, Any?>, String>>()
        for (k in ks.dropLast(1)) {
            val n = (o[k] as? MutableMap<String, Any?>) ?: LinkedHashMap<String, Any?>().also { if (value != null) o[k] = it }
            chain += o to k; o = n
        }
        if (value == null) o.remove(ks.last()) else o[ks.last()] = mutable(value)
        for ((p, k) in chain.asReversed()) if ((p[k] as? Map<*, *>)?.isEmpty() == true) p.remove(k)
    }
    @Suppress("UNCHECKED_CAST")
    fun get(lay: String, id: String, path: String): Any? {
        var o: Any? = control(lay, id)
        for (k in path.split('.')) o = (o as? Map<String, Any?>)?.get(k)
        return o
    }

    // ———— 媒体 ————
    /** 放进一个图片 / 视频文件，返回包内路径（img/xxx.png、video/xxx.mp4）；先按导入规则核对（格式、尺寸、帧数、时长） */
    fun addMedia(displayName: String, data: ByteArray): String {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val dir = when (ext) { in SkinPackage.IMG_EXT -> "img"; in SkinPackage.VIDEO_EXT -> "video"; else -> throw SkinError("皮肤包含不允许的文件：{0}", displayName) }
        var base = safeName(displayName.substringBeforeLast('.')).take(40)
        var path = "$dir/$base.$ext"; var n = 2
        while (path in files && !files.getValue(path).contentEquals(data)) { path = "$dir/$base-$n.$ext"; n++ }
        SkinPackage.checkPath(path)
        if (dir == "img") SkinMedia.probeImage(data, path).also {
            if (it.w > SkinPackage.MAX_IMG_SIDE || it.h > SkinPackage.MAX_IMG_SIDE) throw SkinError("图片尺寸超限：{0}（{1}×{2}，上限 {3}×{3}）", path, it.w, it.h, SkinPackage.MAX_IMG_SIDE)
            if (it.frames > SkinPackage.MAX_FRAMES) throw SkinError("动图帧数过多：{0}（{1} 帧，上限 {2}）", path, it.frames, SkinPackage.MAX_FRAMES)
        } else SkinMedia.probeMp4(data, path).also {
            if (maxOf(it.w, it.h) > SkinPackage.MAX_VIDEO_LONG || minOf(it.w, it.h) > SkinPackage.MAX_VIDEO_SHORT) throw SkinError("视频分辨率超限：{0}（{1}×{2}，上限 1080p）", path, it.w, it.h)
            if (it.ms > SkinPackage.MAX_VIDEO_MS + 500) throw SkinError("视频过长：{0}（上限 {1} 秒）", path, SkinPackage.MAX_VIDEO_MS / 1000)
        }
        if (data.size > SkinPackage.MAX_FILE) throw SkinError("文件过大：{0}（上限 {1} KB）", path, SkinPackage.MAX_FILE shr 10)
        snapshot()
        files[path] = data
        return path
    }

    /** 没被任何布局 / 样式引用的媒体（保存时不打进包） */
    private fun referenced(): Set<String> {
        val s = HashSet<String>()
        fun walk(v: Any?) { when (v) { is String -> if (v in files) s += v; is Map<*, *> -> v.values.forEach { walk(it) }; is List<*> -> v.forEach { walk(it) } } }
        layouts.values.forEach { walk(it) }; walk(styles); walk(manifest["fonts"])
        return s
    }

    // ———— 打包 / 校验 ————
    fun entries(): List<Pair<String, ByteArray>> {
        normalize()
        val l = ArrayList<Pair<String, ByteArray>>()
        l += "manifest.json" to (toJson(manifest).append('\n').toString().toByteArray())
        styles?.let { l += "layout/styles.json" to toJson(it).append('\n').toString().toByteArray() }
        for (k in listOf(COMPACT, RACK)) layouts[k]?.let { l += "layout/$k.json" to toJson(it).append('\n').toString().toByteArray() }
        val used = referenced()
        for ((n, d) in files.entries.sortedBy { it.key }) if (n in used) l += n to d
        return l
    }
    /** 打成 .mkxs（固定时间戳、固定顺序，同一文档两次输出逐字节一致） */
    fun toZip(): ByteArray {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            z.setLevel(Deflater.BEST_COMPRESSION)
            for ((n, d) in entries()) {
                val e = ZipEntry(n); e.time = 1798761600000L   // 2027-01-01 UTC，固定
                val media = n.startsWith("img/") || n.startsWith("video/")
                if (media) { e.method = ZipEntry.STORED; e.size = d.size.toLong(); e.compressedSize = d.size.toLong(); e.crc = CRC32().apply { update(d) }.value }
                z.putNextEntry(e); z.write(d); z.closeEntry()
            }
        }
        return bo.toByteArray()
    }
    /** 打包并整包校验（与导入同一套，不过抛 [SkinError]） */
    fun build(): Pair<ByteArray, SkinPackage.Result> { val z = toZip(); return z to SkinPackage.read(z) }

    // ———— 撤销 / 重做 ————
    private class Snap(val m: String, val l: String, val s: String?, val f: Map<String, ByteArray>)
    private val undo = ArrayDeque<Snap>(); private val redo = ArrayDeque<Snap>()
    private fun cap(): Snap = Snap(toJson(manifest).toString(), toJson(layouts).toString(), styles?.let { toJson(it).toString() }, LinkedHashMap(files))
    @Suppress("UNCHECKED_CAST")
    private fun restore(s: Snap) {
        manifest = mutable(SkinJson.parse(s.m)) as MutableMap<String, Any?>
        layouts.clear(); (mutable(SkinJson.parse(s.l)) as Map<String, Any?>).forEach { (k, v) -> layouts[k] = v as MutableMap<String, Any?> }
        styles = s.s?.let { mutable(SkinJson.parse(it)) as MutableMap<String, Any?> }
        files.clear(); files.putAll(s.f)
    }
    /** 改动前调用：记一个撤销点，清空重做 */
    /** test12：一键套用预设配色（一次快照，撤销一步回到套用前） */
    fun applyPalette(p: SkinPalette) {
        snapshot()
        for ((t, k, v) in p.entries()) {
            if (t == "background") { for (l in layouts.keys.toList()) { setBg(l, "style.color", v, snap = false); setBg(l, "style.gradient", null, snap = false) } ; setType(t, k, v, snap = false) }
            else setType(t, k, v, snap = false)
        }
    }
    fun snapshot() { undo.addLast(cap()); if (undo.size > 100) undo.removeFirst(); redo.clear() }
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()
    fun undo(): Boolean { val s = undo.removeLastOrNull() ?: return false; redo.addLast(cap()); restore(s); return true }
    fun redo(): Boolean { val s = redo.removeLastOrNull() ?: return false; undo.addLast(cap()); restore(s); return true }
}
