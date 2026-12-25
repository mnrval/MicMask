package com.taocrypt.micmask.skin

import java.io.File

/**
 * test17：调音台悬浮窗（人声 / 音效 / 伴奏那个，[com.taocrypt.micmask.ConsoleFloatService]）的皮肤。
 *
 * 复用 kX 悬浮面板的皮肤机制：皮肤就是一个普通 `.mkxs` 包（docs/skin-spec.md），由 [SkinDoc] 生成、[SkinPackage.read] 整包校验，
 * 导入 / 分享走同一套格式；调音台面板是固定布局的原生 View，只读包里 `styles.types` 的颜色类字段（不读布局控件、图片、字体）：
 *
 * | 字段 | 用途 |
 * |---|---|
 * | `background.color` / `background.radius` / `background.stroke.color` | 面板底色、圆角、描边 |
 * | `slider.fillColor` / `slider.trackColor` | 强调色（推子、选中、滑块）/ 轨道与未选中按钮底 |
 * | `label.textColor` / `meter.textColor` | 主文字 / 次要文字 |
 * | `button.textColor` | 强调色上的文字与图标 |
 * | `ball.color` / `ball.stroke.color` / `ball.iconColor` | 贴边方块底色、描边、三推子图标 |
 *
 * test19：调音台皮肤改用自己的扩展名 [EXT]（.mmcs = MicMask Console Skin），kX 的 .mkxs 不再当作调音台皮肤；包内格式照旧（同一套 [SkinPackage] 整包校验）。
 * 旧版存成 .mkxs 的调音台皮肤由 [ConsoleSkinStore.migrate] 自动改名。manifest.json 多写一段 `"console": {"bgDim": 0.35}`（kX 读包时忽略）。
 *
 * test19：面板背景图（可选）：`layouts.compact.background.image`（img/ 下 png / jpg / webp，或 GIF / 动态 WebP / APNG 动图，按 cover 裁切），
 * 不透明度 = `styles.types.background.opacity`，暗化 = manifest `console.bgDim`（在图上盖一层黑色，保证文字可读）。单图 ≤ [MAX_BG]（4 MB），超了整包拒收。
 *
 * 内置 4 套（[BUILTIN]）：test18 起侧边方块随皮肤换色（底色 / 描边 / 图标与各自面板配色一致：青绿 = 原样、夜蓝 = 蓝、琥珀 = 橙、高对比 = 亮青底黑图标），
 * 各不相同且都不是 kX 那种深灰方块，便于区分。纯 Kotlin（不碰 Android），JVM 单测 ConsoleSkinTest。
 */
class ConsoleSkin(
    val id: String, val name: String, val builtin: Boolean,
    val panel: Int, val accent: Int, val track: Int, val text: Int, val sub: Int, val onAccent: Int,
    val ball: Int, val ballStroke: Int, val ballIcon: Int, val radius: Float, val stroke: Int,
    /** test19：背景图（包内路径的文件名部分，如 bg.gif）与内容；null = 纯色背景 */
    val bgName: String? = null, val bgData: ByteArray? = null,
    /** 背景图不透明度 0..1、暗化 0..1 */
    val bgOpacity: Float = 1f, val bgDim: Float = BG_DIM_DEFAULT,
) {
    val hasBg: Boolean get() = bgData != null && bgName != null
    /** 背景图是不是可能动的格式（GIF / WebP / APNG；真动不动以解码结果为准） */
    val bgMaybeAnimated: Boolean get() = hasBg && bgName!!.substringAfterLast('.').lowercase() in setOf("gif", "webp", "png", "apng", "mp4")

    /** 打成 .mkxs 文档（固定紧凑布局：一个名字标签，悬浮 kX 面板也能读；调音台只用 styles.types） */
    fun toDoc(newId: String = id, newName: String = name): SkinDoc {
        val d = SkinDoc.blank(newId, newName)
        fun c(v: Int) = hex(v)
        d.setBg(SkinDoc.COMPACT, "style.color", c(panel), snap = false)
        d.setType("background", "color", c(panel), snap = false)
        d.setType("background", "radius", radius.toDouble(), snap = false)
        d.setType("background", "stroke", linkedMapOf<String, Any?>("width" to 1.0, "color" to c(stroke)), snap = false)
        d.setType("slider", "fillColor", c(accent), snap = false)
        d.setType("slider", "trackColor", c(track), snap = false)
        d.setType("label", "textColor", c(text), snap = false)
        d.setType("meter", "textColor", c(sub), snap = false)
        d.setType("button", "textColor", c(onAccent), snap = false)
        d.setType("ball", "color", c(ball), snap = false)
        d.setType("ball", "stroke", linkedMapOf<String, Any?>("width" to 1.0, "color" to c(ballStroke)), snap = false)
        d.setType("ball", "iconColor", c(ballIcon), snap = false)
        if (hasBg) {
            checkBg(bgName!!, bgData!!)
            val path = d.addMedia(bgName, bgData)
            d.setBg(SkinDoc.COMPACT, if (isVideo(bgName)) "video" else "image", path, snap = false)
            d.setBg(SkinDoc.COMPACT, "fit", "cover", snap = false)
            d.setType("background", "opacity", bgOpacity.coerceIn(0f, 1f).toDouble(), snap = false)
        }
        d.manifest["console"] = linkedMapOf<String, Any?>("bgDim" to bgDim.coerceIn(0f, 1f).toDouble())
        return d
    }

    fun copy(id: String = this.id, name: String = this.name, panel: Int = this.panel, accent: Int = this.accent, track: Int = this.track, text: Int = this.text,
             sub: Int = this.sub, onAccent: Int = this.onAccent, ball: Int = this.ball, ballStroke: Int = this.ballStroke, ballIcon: Int = this.ballIcon,
             radius: Float = this.radius, stroke: Int = this.stroke, bgName: String? = this.bgName, bgData: ByteArray? = this.bgData,
             bgOpacity: Float = this.bgOpacity, bgDim: Float = this.bgDim) =
        ConsoleSkin(id, name, false, panel, accent, track, text, sub, onAccent, ball, ballStroke, ballIcon, radius, stroke, bgName, bgData, bgOpacity, bgDim)
    /** 去掉背景图（回到纯色） */
    fun noBg() = copy(bgName = null, bgData = null)

    companion object {
        const val DEFAULT_ID = "micmask.console.teal"
        /** test19：调音台皮肤扩展名（kX 皮肤仍是 [SkinPackage.EXT] .mkxs） */
        const val EXT = ".mmcs"
        const val LEGACY_EXT = SkinPackage.EXT
        const val MAX_BG = 4L shl 20
        const val BG_DIM_DEFAULT = 0.35f
        val BG_EXT = setOf("png", "jpg", "jpeg", "webp", "gif", "apng", "mp4")
        /** MP4 背景上限同 kX 视频背景（单文件 16 MB、≤1080p、≤30 s） */
        const val MAX_BG_VIDEO = SkinPackage.MAX_FILE
        fun isVideo(name: String) = name.substringAfterLast('.', "").lowercase() == "mp4"

        enum class FileKind { CONSOLE, KX, OTHER }
        /** 选中 / 分享进来的文件名 → 是不是调音台皮肤：.mmcs = 是；.mkxs = kX 皮肤（拒收并说明）；其他扩展名 = 不是；拿不到名字（空）按调音台皮肤试 */
        fun fileKind(name: String?): FileKind {
            val n = name?.trim()?.lowercase().orEmpty()
            if (n.isEmpty() || !n.contains('.')) return FileKind.CONSOLE
            return when {
                n.endsWith(EXT) -> FileKind.CONSOLE
                n.endsWith(LEGACY_EXT) -> FileKind.KX
                else -> FileKind.OTHER
            }
        }

        /** 背景校验（导入 / 编辑器选择 / 保存都走这里）：格式白名单、单图 ≤ 4 MB（MP4 ≤ 16 MB）、文件头与扩展名一致、尺寸 / 帧数 / 时长同 kX 上限 */
        fun checkBg(name: String, data: ByteArray) {
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in BG_EXT) throw SkinError("背景只支持 png / jpg / webp / gif / mp4：{0}", name)
            if (ext == "mp4") {
                if (data.size > MAX_BG_VIDEO) throw SkinError("背景视频过大：{0}（上限 {1} MB）", name, MAX_BG_VIDEO shr 20)
                val v = SkinMedia.probeMp4(data, "video/$name")
                if (maxOf(v.w, v.h) > SkinPackage.MAX_VIDEO_LONG || minOf(v.w, v.h) > SkinPackage.MAX_VIDEO_SHORT) throw SkinError("视频分辨率超限：{0}（{1}×{2}，上限 1080p）", name, v.w, v.h)
                if (v.ms > SkinPackage.MAX_VIDEO_MS + 500) throw SkinError("视频过长：{0}（上限 {1} 秒）", name, SkinPackage.MAX_VIDEO_MS / 1000)
                return
            }
            if (data.size > MAX_BG) throw SkinError("背景图过大：{0}（上限 {1} MB）", name, MAX_BG shr 20)
            val m = SkinMedia.probeImage(data, "img/$name")
            if (m.w <= 0 || m.h <= 0 || m.w > SkinPackage.MAX_IMG_SIDE || m.h > SkinPackage.MAX_IMG_SIDE) throw SkinError("图片尺寸超限：{0}（{1}×{2}，上限 {3}×{3}）", name, m.w, m.h, SkinPackage.MAX_IMG_SIDE)
            if (m.frames > SkinPackage.MAX_FRAMES) throw SkinError("动图帧数过多：{0}（{1} 帧，上限 {2}）", name, m.frames, SkinPackage.MAX_FRAMES)
        }
        fun hex(v: Int): String = "#%08X".format(((v.toLong() and 0xFFFFFF) shl 8) or ((v.toLong() ushr 24) and 0xFF))

        private fun sk(id: String, name: String, panel: Long, accent: Long, track: Long, text: Long, sub: Long, onAccent: Long, ball: Long, ballStroke: Long, stroke: Long, ballIcon: Long = 0xFFFFFFFF) =
            ConsoleSkin(id, name, true, panel.toInt(), accent.toInt(), track.toInt(), text.toInt(), sub.toInt(), onAccent.toInt(), ball.toInt(), ballStroke.toInt(), ballIcon.toInt(), 14f, stroke.toInt())

        /** 内置皮肤：第一套 = test16 原配色（逐值相同）；test18：方块（底色 / 描边 / 图标）各套各自配色 */
        val BUILTIN = listOf(
            sk(DEFAULT_ID, "青绿", 0xF21B1F22, 0xFF2EC4B6, 0x33FFFFFF, 0xFFFFFFFF, 0xB3FFFFFF, 0xFF0B1A19, 0xE6127A70, 0x55FFFFFF, 0x662EC4B6),
            sk("micmask.console.night", "夜蓝", 0xF20E1626, 0xFF4DA3FF, 0x334DA3FF, 0xFFEAF2FF, 0xB3C9D8F0, 0xFF071223, 0xE61F5FBF, 0x88A8CFFF, 0x664DA3FF, 0xFFEAF2FF),
            sk("micmask.console.amber", "琥珀", 0xF2221A12, 0xFFFFB347, 0x33FFD9A8, 0xFFFFF4E6, 0xB3FFE2C2, 0xFF2A1A08, 0xE6C77A1A, 0x88FFD9A8, 0x66FFB347, 0xFFFFF4E6),
            sk("micmask.console.mono", "高对比", 0xFA000000, 0xFF5CF2E0, 0x4DFFFFFF, 0xFFFFFFFF, 0xCCFFFFFF, 0xFF000000, 0xF05CF2E0, 0xFFFFFFFF, 0xCCFFFFFF, 0xFF000000),
        )
        fun builtin(id: String): ConsoleSkin? = BUILTIN.firstOrNull { it.id == id }

        /** 从校验过的皮肤包读调音台配色与背景；缺的字段回落内置默认。[files] = 包内文件内容（取背景图），[dim] = manifest console.bgDim */
        fun fromResult(r: SkinPackage.Result, files: Map<String, ByteArray> = emptyMap(), dim: Float? = null): ConsoleSkin {
            val d = BUILTIN[0]
            val t = r.styles.types
            val bg = t["background"]
            val bgPath = r.layouts[SkinDoc.COMPACT]?.bg?.let { it.image?.path ?: it.video }
            return ConsoleSkin(r.manifest.id, r.manifest.name, false,
                bg?.color ?: r.layouts[SkinDoc.COMPACT]?.bg?.style?.color ?: d.panel,
                t["slider"]?.fillColor ?: d.accent, t["slider"]?.trackColor ?: d.track,
                t["label"]?.textColor ?: d.text, t["meter"]?.textColor ?: d.sub, t["button"]?.textColor ?: d.onAccent,
                t["ball"]?.color ?: d.ball, t["ball"]?.stroke?.color ?: d.ballStroke, t["ball"]?.iconColor ?: d.ballIcon,
                bg?.radius ?: d.radius, bg?.stroke?.color ?: d.stroke,
                bgPath?.substringAfterLast('/'), bgPath?.let { files[it] }, (bg?.opacity ?: 1f).coerceIn(0f, 1f), (dim ?: BG_DIM_DEFAULT).coerceIn(0f, 1f))
                .also { s -> if (s.hasBg) checkBg(s.bgName!!, s.bgData!!) }
        }
        fun fromPackage(bytes: ByteArray): ConsoleSkin {
            val files = HashMap<String, ByteArray>()
            val r = SkinPackage.read(bytes) { n, data -> if (n == "manifest.json" || n.startsWith("img/") || n.startsWith("video/")) files[n] = data }
            val dim = runCatching { ((SkinJson.parse(String(files["manifest.json"]!!, Charsets.UTF_8)) as? Map<*, *>)?.get("console") as? Map<*, *>)?.get("bgDim") as? Number }.getOrNull()?.toFloat()
            return fromResult(r, files, dim)
        }
    }
}

/**
 * 调音台皮肤存储：filesDir/console_skins/<id>.mmcs（test19 起；之前是 .mkxs，[migrate] 自动改名）（原包，导入 / 编辑器保存后整包校验通过才写入）；当前皮肤 id 记在 Prefs "cm_skin"（空 = 内置青绿）。
 * 与 kX 皮肤（filesDir/skins/）分开放，互不影响。
 */
class ConsoleSkinStore(private val dir: File) {
    private fun safe(id: String) = id.isNotEmpty() && !id.contains('/') && !id.startsWith(".") && id.length <= 64

    fun list(): List<ConsoleSkin> = ConsoleSkin.BUILTIN + (dir.listFiles { f -> f.isFile && f.name.endsWith(ConsoleSkin.EXT) }?.sortedBy { it.name }
        ?.mapNotNull { f -> runCatching { ConsoleSkin.fromPackage(f.readBytes()) }.getOrNull() }.orEmpty()
        .filter { s -> ConsoleSkin.builtin(s.id) == null })

    fun load(id: String): ConsoleSkin = ConsoleSkin.builtin(id) ?: (if (safe(id)) runCatching { ConsoleSkin.fromPackage(File(dir, id + ConsoleSkin.EXT).readBytes()) }.getOrNull() else null) ?: ConsoleSkin.BUILTIN[0]

    /** 导入 / 保存：整包校验（[SkinPackage.read]），不能占用内置 id；返回皮肤 */
    fun import(bytes: ByteArray): ConsoleSkin {
        val s = ConsoleSkin.fromPackage(bytes)
        if (ConsoleSkin.builtin(s.id) != null || s.id == SkinStore.DEFAULT_ID) throw SkinError("不能覆盖内置默认皮肤")
        if (!safe(s.id)) throw SkinError("保存皮肤失败")
        dir.mkdirs(); File(dir, s.id + ConsoleSkin.EXT).writeBytes(bytes)
        return s
    }
    fun save(s: ConsoleSkin): ConsoleSkin = import(s.toDoc().build().first)

    fun packageBytes(id: String): ByteArray = ConsoleSkin.builtin(id)?.toDoc()?.toZip() ?: File(dir, id + ConsoleSkin.EXT).takeIf { safe(id) && it.isFile }?.readBytes() ?: ConsoleSkin.BUILTIN[0].toDoc().toZip()

    fun delete(id: String) { if (ConsoleSkin.builtin(id) == null && safe(id)) File(dir, id + ConsoleSkin.EXT).delete() }

    /**
     * test19：旧版存成 <id>.mkxs 的调音台皮肤改名为 <id>.mmcs（同 id 已有 .mmcs 时以新的为准、删旧的）；返回迁移个数。
     * 只动本目录（filesDir/console_skins），kX 皮肤目录不受影响。
     */
    fun migrate(): Int {
        var n = 0
        dir.listFiles { f -> f.isFile && f.name.endsWith(ConsoleSkin.LEGACY_EXT) }?.forEach { f ->
            val to = File(dir, f.name.removeSuffix(ConsoleSkin.LEGACY_EXT) + ConsoleSkin.EXT)
            if (to.exists()) f.delete() else if (f.renameTo(to)) n++
        }
        return n
    }

    /** 编辑器「复制再改」用：不和已有 id 重复的新 id */
    fun newId(): String { val ids = list().map { it.id }.toSet(); var k = 1; while ("user.console.$k" in ids) k++; return "user.console.$k" }
}
