package com.taocrypt.micmask.skin

/**
 * `.mkxs` 皮肤的数据模型与语义校验（纯 Kotlin）：manifest、样式类、布局、控件、绑定。
 * 所有引用的图片 / 视频 / 字体必须在包内；颜色、数值越界直接拒收。未指定的样式属性在渲染时回落到内置默认皮肤（见 [SkinStyle.over]）。
 */
class SkinManifest(
    val format: Int, val id: String, val name: String, val version: String, val author: String,
    val layouts: Map<String, String>, val maxFps: Int, val fonts: Map<String, String>, val styles: String?,
) {
    companion object {
        private val ID = Regex("[A-Za-z0-9._-]{1,64}")
        val LAYOUT_KEYS = setOf("compact", "rack")
        fun parse(v: Any?, files: Set<String>): SkinManifest {
            val o = J.obj(v) ?: throw SkinError("manifest.json 必须是对象")
            val fmt = J.num(o["format"])?.toInt() ?: throw SkinError("manifest.json 缺少 {0}", "format")
            if (fmt != 1) throw SkinError("不支持的皮肤格式版本：{0}", fmt)
            val id = J.str(o["id"]) ?: throw SkinError("manifest.json 缺少 {0}", "id")
            if (!ID.matches(id)) throw SkinError("manifest.json 的 {0} 不合法", "id")
            val name = J.str(o["name"])?.trim()?.takeIf { it.isNotEmpty() && it.length <= 64 } ?: throw SkinError("manifest.json 的 {0} 不合法", "name")
            val lo = J.obj(o["layouts"]) ?: throw SkinError("manifest.json 缺少 {0}", "layouts")
            val layouts = LinkedHashMap<String, String>()
            for ((k, p) in lo) {
                if (k !in LAYOUT_KEYS) throw SkinError("manifest.layouts 只能有 compact / rack：{0}", k)
                val path = J.str(p) ?: throw SkinError("manifest.json 的 {0} 不合法", "layouts.$k")
                if (!path.startsWith("layout/") || path !in files) throw SkinError("找不到文件：{0}", path)
                layouts[k] = path
            }
            val fps = J.num(o["maxFps"])?.toInt() ?: 30
            if (fps !in 1..60) throw SkinError("manifest.json 的 {0} 不合法", "maxFps")
            val fonts = LinkedHashMap<String, String>()
            J.obj(o["fonts"])?.forEach { (k, p) ->
                val path = J.str(p)
                if (path == null || !path.startsWith("font/") || path !in files) throw SkinError("找不到文件：{0}", path ?: k)
                fonts[k] = path
            }
            val styles = J.str(o["styles"])?.also { if (!it.startsWith("layout/") || it !in files) throw SkinError("找不到文件：{0}", it) }
            return SkinManifest(fmt, id, name, J.str(o["version"]).orEmpty().take(32), J.str(o["author"]).orEmpty().take(64), layouts, fps, fonts, styles)
        }
    }
}

class SkinImg(val path: String, val slice: IntArray? = null)
class SkinGrad(val type: String, val colors: IntArray, val angle: Float)
class SkinStroke(val width: Float, val color: Int)
class SkinShadow(val dx: Float, val dy: Float, val blur: Float, val color: Int)

/** 一组样式属性（都可空 = 未指定）。[over] 用 this 覆盖 base 里已有的值 */
class SkinStyle(
    val color: Int? = null, val gradient: SkinGrad? = null, val radius: Float? = null, val stroke: SkinStroke? = null, val shadow: SkinShadow? = null,
    val image: SkinImg? = null, val track: SkinImg? = null, val thumb: SkinImg? = null, val fill: SkinImg? = null, val ticks: SkinImg? = null,
    val states: Map<String, SkinImg>? = null,
    val trackColor: Int? = null, val fillColor: Int? = null, val thumbColor: Int? = null, val tickColor: Int? = null, val textColor: Int? = null,
    val trackWidth: Float? = null, val thumbSize: Float? = null, val tickCount: Int? = null,
    val font: String? = null, val fontSize: Float? = null, val fontWeight: Int? = null, val align: String? = null,
    val size: FloatArray? = null, val hitbox: FloatArray? = null, val anim: Int? = null, val knobAngle: FloatArray? = null, val opacity: Float? = null,
    /** 文字放不下时跑马灯循环滚动（label、展开页插件标题行）；速度 dp/s */
    val marquee: Boolean? = null, val marqueeSpeed: Float? = null,
    /** 内置矢量图标颜色（@lock / @menu / @collapse / @power …；有 image / states 换图时不画图标） */
    val iconColor: Int? = null,
) {
    fun over(b: SkinStyle?): SkinStyle = if (b == null) this else SkinStyle(
        color ?: b.color, gradient ?: b.gradient, radius ?: b.radius, stroke ?: b.stroke, shadow ?: b.shadow,
        image ?: b.image, track ?: b.track, thumb ?: b.thumb, fill ?: b.fill, ticks ?: b.ticks,
        if (states == null) b.states else if (b.states == null) states else b.states + states,
        trackColor ?: b.trackColor, fillColor ?: b.fillColor, thumbColor ?: b.thumbColor, tickColor ?: b.tickColor, textColor ?: b.textColor,
        trackWidth ?: b.trackWidth, thumbSize ?: b.thumbSize, tickCount ?: b.tickCount,
        font ?: b.font, fontSize ?: b.fontSize, fontWeight ?: b.fontWeight, align ?: b.align,
        size ?: b.size, hitbox ?: b.hitbox, anim ?: b.anim, knobAngle ?: b.knobAngle, opacity ?: b.opacity,
        marquee ?: b.marquee, marqueeSpeed ?: b.marqueeSpeed, iconColor ?: b.iconColor,
    )
    /** 用到的图片（预加载 / 校验用） */
    fun images(): List<SkinImg> = listOfNotNull(image, track, thumb, fill, ticks) + (states?.values ?: emptyList())

    companion object {
        val EMPTY = SkinStyle()
        val STATE_KEYS = setOf("normal", "pressed", "on", "off", "disabled")
        val ALIGN = setOf("left", "center", "right")

        fun color(v: Any?, what: String): Int? {
            val s = J.str(v) ?: return null
            val h = s.removePrefix("#")
            if (!s.startsWith("#") || (h.length != 6 && h.length != 8) || h.any { it !in "0123456789abcdefABCDEF" }) throw SkinError("颜色格式不对（要 #RRGGBB 或 #RRGGBBAA）：{0}", what)
            val x = h.toLong(16)
            return if (h.length == 6) (0xFF000000L or x).toInt() else (((x and 0xFF) shl 24) or (x ushr 8)).toInt()   // #RRGGBBAA → ARGB
        }
        private fun num(v: Any?, lo: Double, hi: Double, what: String): Double? {
            if (v == null) return null
            val d = J.num(v) ?: throw SkinError("样式属性不合法：{0}", what)
            if (d < lo || d > hi) throw SkinError("样式属性超出范围：{0}", what)
            return d
        }
        fun img(v: Any?, files: Map<String, SkinPackage.Entry>, what: String): SkinImg? {
            if (v == null) return null
            val (path, slice) = when (v) {
                is String -> v to null
                is Map<*, *> -> (J.str(v["image"]) ?: throw SkinError("样式属性不合法：{0}", what)) to J.nums(v["slice"])?.let { a ->
                    if (a.size != 4 || a.any { it < 0 || it > SkinPackage.MAX_IMG_SIDE }) throw SkinError("样式属性不合法：{0}", "$what.slice"); IntArray(4) { a[it].toInt() } }
                else -> throw SkinError("样式属性不合法：{0}", what)
            }
            val e = files[path]
            if (e == null || e.kind != SkinPackage.Kind.IMAGE) throw SkinError("找不到图片：{0}", path)
            return SkinImg(path, slice)
        }

        fun parse(v: Any?, files: Map<String, SkinPackage.Entry>, m: SkinManifest?, what: String): SkinStyle {
            val o = J.obj(v) ?: if (v == null) return EMPTY else throw SkinError("样式必须是对象：{0}", what)
            val grad = J.obj(o["gradient"])?.let { g ->
                val type = J.str(g["type"]) ?: "linear"
                if (type !in setOf("linear", "radial", "sweep")) throw SkinError("样式属性不合法：{0}", "$what.gradient.type")
                val cs = J.arr(g["colors"]) ?: throw SkinError("样式属性不合法：{0}", "$what.gradient.colors")
                if (cs.size !in 2..8) throw SkinError("样式属性不合法：{0}", "$what.gradient.colors")
                SkinGrad(type, IntArray(cs.size) { color(cs[it], "$what.gradient") ?: throw SkinError("样式属性不合法：{0}", "$what.gradient.colors") },
                    (num(g["angle"], -360.0, 360.0, "$what.gradient.angle") ?: 90.0).toFloat())
            }
            val stroke = J.obj(o["stroke"])?.let { s -> SkinStroke((num(s["width"], 0.0, 32.0, "$what.stroke.width") ?: 1.0).toFloat(), color(s["color"], "$what.stroke") ?: 0xFFFFFFFF.toInt()) }
            val shadow = J.obj(o["shadow"])?.let { s -> SkinShadow((num(s["dx"], -64.0, 64.0, "$what.shadow") ?: 0.0).toFloat(), (num(s["dy"], -64.0, 64.0, "$what.shadow") ?: 2.0).toFloat(),
                (num(s["blur"], 0.0, 64.0, "$what.shadow") ?: 4.0).toFloat(), color(s["color"], "$what.shadow") ?: 0x66000000) }
            val states = J.obj(o["states"])?.let { st -> st.entries.associate { (k, x) ->
                if (k !in STATE_KEYS) throw SkinError("样式属性不合法：{0}", "$what.states.$k"); k to img(x, files, "$what.states.$k")!! } }
            val font = J.str(o["font"])?.also { if (m == null || it !in m.fonts) throw SkinError("字体未在 manifest.fonts 声明：{0}", it) }
            val fw = when (val w = o["fontWeight"]) { null -> null; "bold" -> 700; "normal" -> 400; else -> num(w, 100.0, 900.0, "$what.fontWeight")?.toInt() }
            val align = J.str(o["align"])?.also { if (it !in ALIGN) throw SkinError("样式属性不合法：{0}", "$what.align") }
            fun arr(k: String, n: Int, lo: Double, hi: Double): FloatArray? = o[k]?.let { x ->
                val a = J.nums(x) ?: J.num(x)?.let { d -> DoubleArray(n) { d } } ?: throw SkinError("样式属性不合法：{0}", "$what.$k")
                if (a.size != n || a.any { it < lo || it > hi }) throw SkinError("样式属性超出范围：{0}", "$what.$k"); FloatArray(n) { a[it].toFloat() } }
            return SkinStyle(
                color(o["color"], "$what.color"), grad, num(o["radius"], 0.0, 1024.0, "$what.radius")?.toFloat(), stroke, shadow,
                img(o["image"], files, "$what.image"), img(o["track"], files, "$what.track"), img(o["thumb"], files, "$what.thumb"),
                img(o["fill"], files, "$what.fill"), img(o["ticks"], files, "$what.ticks"), states,
                color(o["trackColor"], "$what.trackColor"), color(o["fillColor"], "$what.fillColor"), color(o["thumbColor"], "$what.thumbColor"),
                color(o["tickColor"], "$what.tickColor"), color(o["textColor"], "$what.textColor"),
                num(o["trackWidth"], 0.0, 256.0, "$what.trackWidth")?.toFloat(), num(o["thumbSize"], 0.0, 512.0, "$what.thumbSize")?.toFloat(),
                num(o["tickCount"], 0.0, 64.0, "$what.tickCount")?.toInt(),
                font, num(o["fontSize"], 4.0, 96.0, "$what.fontSize")?.toFloat(), fw, align,
                arr("size", 2, 0.0, 2048.0), arr("hitbox", 4, 0.0, 64.0), num(o["anim"], 0.0, 1000.0, "$what.anim")?.toInt(),
                arr("knobAngle", 2, -360.0, 360.0), num(o["opacity"], 0.0, 1.0, "$what.opacity")?.toFloat(),
                o["marquee"]?.let { J.bool(it) ?: throw SkinError("样式属性不合法：{0}", "$what.marquee") },
                num(o["marqueeSpeed"], 5.0, 200.0, "$what.marqueeSpeed")?.toFloat(),
                color(o["iconColor"], "$what.iconColor"),
            )
        }
    }
}

/** styles.json：可复用的样式类（classes）与按控件类型的默认样式（types） */
class SkinStyles(val classes: Map<String, SkinStyle>, val types: Map<String, SkinStyle>) {
    /** 不是布局控件、但可在 styles.types 里给样式的部件：控制台背景、展开页插件行、收起后的侧边方块（ball）、展开页搜索框（search） */
    companion object {
        val EXTRA_TYPES = setOf("background", "list", "ball", "search")
        val EMPTY = SkinStyles(emptyMap(), emptyMap())
        private val CLS = Regex("[A-Za-z0-9_-]{1,40}")
        fun parse(v: Any?, files: Map<String, SkinPackage.Entry>, m: SkinManifest): SkinStyles {
            val o = J.obj(v) ?: throw SkinError("样式必须是对象：{0}", "styles")
            val cls = LinkedHashMap<String, SkinStyle>()
            J.obj(o["classes"])?.forEach { (k, s) -> if (!CLS.matches(k)) throw SkinError("样式类名不合法：{0}", k); cls[k] = SkinStyle.parse(s, files, m, "classes.$k") }
            if (cls.size > 256) throw SkinError("样式类过多（上限 {0}）", 256)
            val types = LinkedHashMap<String, SkinStyle>()
            J.obj(o["types"])?.forEach { (k, s) -> if (k !in SkinCtl.TYPES && k !in SkinStyles.EXTRA_TYPES) throw SkinError("未知控件类型：{0}", k); types[k] = SkinStyle.parse(s, files, m, "types.$k") }
            return SkinStyles(cls, types)
        }
    }
}

/** 参数绑定：kx:slot=<插件 id>:p=<参数下标>，或 kx:main=<n>（第 n 个「主参数」，与机架无关的通用皮肤用） */
sealed class SkinParam {
    class Slot(val pgm: Int, val idx: Int) : SkinParam()
    class Main(val n: Int) : SkinParam()
    companion object {
        private val SLOT = Regex("kx:slot=(\\d{1,5}):p=(\\d{1,4})")
        private val MAIN = Regex("kx:main=(\\d{1,2})")
        fun parse(s: String?): SkinParam? {
            if (s == null) return null
            SLOT.matchEntire(s)?.let { return Slot(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
            MAIN.matchEntire(s)?.let { return Main(it.groupValues[1].toInt()) }
            throw SkinError("参数绑定不合法：{0}", s.take(40))
        }
    }
}

class SkinBind(val param: SkinParam? = null, val paramY: SkinParam? = null, val action: String? = null, val meter: String? = null, val value: String? = null) {
    companion object {
        val ACTIONS = setOf("kx.on", "kx.next", "kx.prev", "mixer.collapse", "mixer.expand", "mixer.rack", "mixer.lock", "mixer.app")
        val METERS = setOf("in", "out", "kx.load", "kx.gain")
        val VALUES = setOf("rack.name", "param.name", "param.value", "kx.gain", "kx.state", "kx.latency", "kx.load")
    }
}

class SkinCtl(val id: String, val type: String, val rect: FloatArray, val bind: SkinBind, val style: SkinStyle, val text: String?) {
    companion object { val TYPES = setOf("knob", "slider", "button", "toggle", "meter", "xy", "label", "image") }
}

class SkinBg(val image: SkinImg?, val video: String?, val style: SkinStyle, val fit: String)

/** rack.json 里逐插件参数列表的区域与各行用的样式类 */
class SkinList(val rect: FloatArray, val rowHeight: Float, val title: SkinStyle, val slider: SkinStyle, val toggle: SkinStyle, val label: SkinStyle)

class SkinLayout(val w: Float, val h: Float, val bg: SkinBg?, val controls: List<SkinCtl>, val list: SkinList?) {
    /** 用到的全部图片 / 视频路径 */
    fun media(): Set<String> = buildSet {
        bg?.image?.let { add(it.path) }; bg?.video?.let { add(it) }; bg?.style?.images()?.forEach { add(it.path) }
        controls.forEach { c -> c.style.images().forEach { add(it.path) } }
        list?.let { l -> listOf(l.title, l.slider, l.toggle, l.label).forEach { s -> s.images().forEach { add(it.path) } } }
    }

    companion object {
        const val MAX_CONTROLS = 256
        private val CID = Regex("[A-Za-z0-9_-]{1,40}")
        private fun rect(v: Any?, what: String): FloatArray {
            val a = J.nums(v) ?: throw SkinError("控件缺少 rect：{0}", what)
            if (a.size != 4 || a[0] < -4096 || a[1] < -4096 || a[0] > 4096 || a[1] > 4096 || a[2] <= 0 || a[3] <= 0 || a[2] > 4096 || a[3] > 4096) throw SkinError("控件 rect 不合法：{0}", what)
            return FloatArray(4) { a[it].toFloat() }
        }
        private fun cls(v: Any?, st: SkinStyles, what: String): List<SkinStyle> {
            val names = when (v) { null -> emptyList(); is String -> v.split(' ').filter { it.isNotEmpty() }; is List<*> -> v.map { J.str(it) ?: throw SkinError("样式类名不合法：{0}", what) }; else -> throw SkinError("样式类名不合法：{0}", what) }
            return names.map { st.classes[it] ?: throw SkinError("找不到样式类：{0}", it) }
        }
        /** 组合：内联 style 覆盖样式类（后面的类覆盖前面的），再覆盖本皮肤的按类型默认 */
        private fun compose(inline: SkinStyle, classes: List<SkinStyle>, typeDef: SkinStyle?): SkinStyle {
            var s = typeDef ?: SkinStyle.EMPTY
            for (c in classes) s = c.over(s)
            return inline.over(s)
        }

        fun parse(v: Any?, files: Map<String, SkinPackage.Entry>, m: SkinManifest, st: SkinStyles): SkinLayout {
            val o = J.obj(v) ?: throw SkinError("布局必须是对象")
            val size = J.nums(o["size"]) ?: throw SkinError("布局缺少 size")
            if (size.size != 2 || size.any { it < 48 || it > 2048 }) throw SkinError("布局 size 超出范围（48–2048 dp）")
            val bg = J.obj(o["background"])?.let { b ->
                val video = J.str(b["video"])?.also { if (files[it]?.kind != SkinPackage.Kind.VIDEO) throw SkinError("找不到视频：{0}", it) }
                val fit = J.str(b["fit"]) ?: "cover"
                if (fit !in setOf("cover", "contain", "stretch")) throw SkinError("样式属性不合法：{0}", "background.fit")
                SkinBg(SkinStyle.img(b["image"], files, "background.image"), video,
                    compose(SkinStyle.parse(b["style"], files, m, "background.style"), cls(b["class"], st, "background"), st.types["background"]), fit)
            }
            val cs = J.arr(o["controls"]) ?: emptyList()
            if (cs.size > MAX_CONTROLS) throw SkinError("控件过多（上限 {0}）", MAX_CONTROLS)
            val ids = HashSet<String>()
            val controls = cs.mapIndexed { i, x ->
                val c = J.obj(x) ?: throw SkinError("控件必须是对象（第 {0} 个）", i + 1)
                val id = J.str(c["id"]) ?: "c$i"
                if (!CID.matches(id) || !ids.add(id)) throw SkinError("控件 id 不合法或重复：{0}", id.take(40))
                val type = J.str(c["type"]) ?: throw SkinError("控件缺少 type：{0}", id)
                if (type !in SkinCtl.TYPES) throw SkinError("未知控件类型：{0}", type.take(20))
                val b = J.obj(c["bind"]) ?: emptyMap()
                val action = J.str(b["action"])?.also { if (it !in SkinBind.ACTIONS) throw SkinError("不支持的动作：{0}", it.take(40)) }
                val meter = J.str(b["meter"])?.also { if (it !in SkinBind.METERS) throw SkinError("不支持的电平表来源：{0}", it.take(40)) }
                val value = J.str(b["value"])?.also { if (it !in SkinBind.VALUES) throw SkinError("不支持的显示内容：{0}", it.take(40)) }
                val bind = SkinBind(SkinParam.parse(J.str(b["param"]) ?: J.str(b["x"])), SkinParam.parse(J.str(b["y"])), action, meter, value)
                when (type) {
                    "knob", "slider" -> if (bind.param == null) throw SkinError("控件 {0} 需要绑定参数", id)
                    "xy" -> if (bind.param == null || bind.paramY == null) throw SkinError("控件 {0} 需要绑定 x / y 两个参数", id)
                    "button" -> if (bind.action == null) throw SkinError("控件 {0} 需要绑定动作", id)
                    "toggle" -> if (bind.action == null && bind.param == null) throw SkinError("控件 {0} 需要绑定动作或参数", id)
                    "meter" -> if (bind.meter == null) throw SkinError("控件 {0} 需要绑定电平表来源", id)
                }
                val text = J.str(c["text"])?.take(64)
                SkinCtl(id, type, rect(c["rect"], id), bind, compose(SkinStyle.parse(c["style"], files, m, id), cls(c["class"], st, id), st.types[type]), text)
            }
            val list = J.obj(o["list"])?.let { l ->
                val rh = J.num(l["rowHeight"]) ?: 44.0
                if (rh < 24 || rh > 200) throw SkinError("样式属性超出范围：{0}", "list.rowHeight")
                fun c(k: String) = compose(SkinStyle.EMPTY, cls(l[k], st, "list.$k"), st.types["list"])
                SkinList(rect(l["rect"], "list"), rh.toFloat(), c("title"), c("slider"), c("toggle"), c("label"))
            }
            return SkinLayout(size[0].toFloat(), size[1].toFloat(), bg, controls, list)
        }
    }
}
