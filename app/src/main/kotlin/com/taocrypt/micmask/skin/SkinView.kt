package com.taocrypt.micmask.skin

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 按 .mkxs 布局画悬浮调音台的一页（紧凑态或展开机架页）。控件值、动作、逐插件行都由 [Host] 提供，
 * 皮肤本身只能读写这些绑定（不能做别的）。未指定的样式回落到内置默认皮肤的 types，再回落到这里的硬编码值。
 */
@SuppressLint("ViewConstructor")
class SkinView(ctx: Context, private val res: SkinRes, private val layout: SkinLayout, private val host: Host, private val userScale: Float) : View(ctx) {
    /** 一个可调参数的当前状态 */
    class PV(val label: String, val pos: Float, val text: String, val switch: Boolean, val on: Boolean, val setPos: (Float) -> Unit)
    /** 展开机架页的一行：插件标题（带运行 / 旁路开关）或一个参数 */
    sealed class Row {
        /**
         * 插件标题行：[on] 运行 / 旁路开关（null = 无开关），[folded] 折叠状态（null = 不可折叠），[restore] 点「恢复」图标；
         * 点行 = 折叠 / 展开；名字放不下时跑马灯滚动，点名字 = 暂停 / 继续滚动。[key] 跑马灯状态的键（插件 id）
         */
        class Title(val text: String, val sub: String, val on: Boolean?, val toggle: (() -> Unit)?,
                    val folded: Boolean? = null, val fold: (() -> Unit)? = null, val restore: (() -> Unit)? = null, val key: String = text) : Row()
        /** [key] 宿主自用的标识（如 "pgm:idx"，长按固定到首页用）；[pinned] 已固定到首页第几个（0 起，-1 = 没有），标签后画小标记 */
        class Param(val pv: PV, val key: String? = null, val pinned: Int = -1) : Row()
        /** 一行并排的文字按钮（恢复导入值 / 恢复默认值 / 全部折叠 …）；不可用的按钮变暗且点了没反应 */
        class Actions(val items: List<Act>) : Row()
    }
    class Act(val label: String, val enabled: Boolean, val run: () -> Unit)
    interface Host {
        fun param(p: SkinParam): PV?
        fun actionOn(a: String): Boolean?
        fun act(a: String)
        fun meter(m: String): Float
        fun text(v: String, p: SkinParam?): String
        fun builtinText(t: String): String
        fun rows(): List<Row>
        /** 在空白处拖动：phase 0 按下 / 1 移动 / 2 松手 */
        fun drag(phase: Int, rawX: Float, rawY: Float)
        /** test10：长按绑定了参数的控件（紧凑态旋钮等）；返回 true = 已处理（本次按压不再调参数） */
        fun longPressParam(p: SkinParam): Boolean = false
        /** test10：长按展开页列表里的一行（参数行用来「固定到首页」） */
        fun longPressRow(row: Row): Boolean = false
    }

    private val dens = resources.displayMetrics.density
    /** 皮肤坐标 → px；还没布局（width = 0）时按测量尺寸（density × 用户缩放）算，免得布局前取的矩形全是 0 */
    private val s get() = if (layout.w <= 0) 1f else if (width > 0) width / layout.w else dens * userScale
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpP = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val r = RectF(); private val r2 = RectF()
    private val path = Path()
    private val shown = HashMap<String, Float>()
    private var lastDraw = 0L
    private var scrollY = 0f
    /** 跑马灯：每个键的当前偏移（px）、是否暂停、本帧是否溢出（决定点名字是暂停还是别的操作） */
    private val mqOff = HashMap<String, Float>()
    private val mqPaused = HashSet<String>()
    private val mqOverflow = HashSet<String>()
    private var mqActive = false
    private var mqDt = 16L
    /** 外部（悬浮调音台）可读写的跑马灯暂停集合，重建视图后保持 */
    var marqueePaused: MutableSet<String>
        get() = mqPaused
        set(v) { mqPaused.clear(); mqPaused.addAll(v) }

    override fun onMeasure(wms: Int, hms: Int) {
        val w = (layout.w * dens * userScale).toInt(); val h = (layout.h * dens * userScale).toInt()
        setMeasuredDimension(w, h)
    }

    private fun st(c: SkinStyle, type: String) = c.over(res.fallback(type))
    private fun rectOf(a: FloatArray, out: RectF) = out.set(a[0] * s, a[1] * s, (a[0] + a[2]) * s, (a[1] + a[3]) * s)
    /** test10：展开页列表顶部让出的高度（px），宿主在这块放面板内的搜索 / 排序工具条 */
    var listTopInset = 0f
        set(v) { field = v; invalidate() }
    /** 列表区域（已扣掉 [listTopInset] 之前的原始矩形，px）；没有列表返回 false */
    fun listBounds(out: RectF): Boolean { val l = layout.list ?: return false; rectOf(l.rect, out); return true }
    private fun listRectOf(l: SkinList, out: RectF) { rectOf(l.rect, out); out.top = minOf(out.bottom, out.top + listTopInset) }
    private fun alpha(c: Int, o: Float?) = if (o == null) c else ((((c ushr 24) * o).toInt().coerceIn(0, 255)) shl 24) or (c and 0xFFFFFF)

    // ———— 绘制 ————
    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis(); val dt = if (lastDraw == 0L) 16L else min(100L, now - lastDraw); lastDraw = now
        var animating = false
        mqActive = false; mqDt = dt; mqOverflow.clear()
        layout.bg?.let { b ->
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            val bs = st(b.style, "background")
            if (b.video == null) box(c, r, bs, bs.color, null)
            b.image?.let { im -> res.image(im.path)?.let { img -> drawFit(c, img, im.slice, r, b.fit, bs.opacity) } }
            if (b.video != null) bs.stroke?.let { stroke(c, r, bs) }
        }
        for (ctl in layout.controls) animating = drawCtl(c, ctl, dt) or animating
        layout.list?.let { drawList(c, it) }
        if (animating) postInvalidateOnAnimation()
        else if (mqActive) postInvalidateDelayed((1000L / minOf(30, maxOf(1, res.maxFps))))
    }

    private fun anim(id: String, target: Float, ms: Int?, dt: Long): Pair<Float, Boolean> {
        val cur = shown[id]
        val d = ms ?: 0
        if (cur == null || d <= 0 || abs(cur - target) < 0.002f) { shown[id] = target; return target to false }
        val k = min(1f, dt.toFloat() / d * 3f)
        val v = cur + (target - cur) * k
        shown[id] = v; return v to true
    }

    private fun drawCtl(c: Canvas, ctl: SkinCtl, dt: Long): Boolean {
        val y = st(ctl.style, ctl.type)
        rectOf(ctl.rect, r)
        y.size?.let { sz -> val cx = r.centerX(); val cy = r.centerY(); r.set(cx - sz[0] * s / 2, cy - sz[1] * s / 2, cx + sz[0] * s / 2, cy + sz[1] * s / 2) }
        // test12：图标按钮 / 图标开关（锁头、左右、菜单、最小化、电源…）一律按 min(宽, 高) 画成居中正方形，圆角夹到半边长，
        // 布局或皮肤覆盖尺寸给了不等宽高时也保持正圆（不再被挤成椭圆）；热区仍按原矩形且不小于 40dp（见 hit）
        if ((ctl.type == "button" || ctl.type == "toggle") && SkinIcons.isIcon(ctl.text) && abs(r.width() - r.height()) > 0.5f) {
            val side = min(r.width(), r.height()); val cx = r.centerX(); val cy = r.centerY()
            r.set(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2)
        }
        var moving = false
        when (ctl.type) {
            "image" -> (y.image ?: y.states?.get("normal"))?.let { im -> res.image(im.path)?.let { drawFit(c, it, im.slice, r, "contain", y.opacity) } }
            "label" -> {
                box(c, r, y, y.color, null)
                val t = labelText(ctl)
                drawText(c, t, r, y, mkey = ctl.id, mdef = ctl.bind.value == "rack.name")
            }
            "button" -> {
                val pressed = touch?.ctl === ctl && touch?.inside == true
                val img = y.states?.get(if (pressed) "pressed" else "normal") ?: y.states?.get("normal") ?: y.image
                if (img != null) res.image(img.path)?.let { drawFit(c, it, img.slice, r, "stretch", y.opacity) } else box(c, r, y, y.color, null)
                if (pressed && (img == null || y.states?.get("pressed") == null)) { fill.shader = null; fill.color = 0x33FFFFFF; c.drawRoundRect(r, (y.radius ?: 0f) * s, (y.radius ?: 0f) * s, fill) }
                if (SkinIcons.isIcon(ctl.text)) { if (img == null) SkinIcons.draw(c, ctl.text!!, r, alpha(y.iconColor ?: y.textColor ?: 0xFFFFFFFF.toInt(), y.opacity), iconState(ctl)) }
                else drawText(c, ctl.text?.let { host.builtinText(it) }.orEmpty(), r, y.over(SkinStyle(align = "center")))
            }
            "toggle" -> {
                val on = ctl.bind.action?.let { host.actionOn(it) } ?: ctl.bind.param?.let { host.param(it)?.on } ?: false
                val (k, m) = anim(ctl.id, if (on) 1f else 0f, y.anim, dt); moving = m
                val img = y.states?.get(if (on) "on" else "off")
                if (img != null) res.image(img.path)?.let { drawFit(c, it, img.slice, r, "stretch", y.opacity) }
                else if (SkinIcons.isIcon(ctl.text)) {
                    // 图标式开关（默认皮肤右下角的电源键）：圆形底，开 = 填充色、关 = 轨道色，图标随状态
                    val rad = (y.radius ?: (min(r.width(), r.height()) / s / 2)) * s
                    fill.shader = null; fill.color = alpha(blend(y.trackColor ?: 0x33FFFFFF, y.fillColor ?: ACCENT, k), y.opacity)
                    c.drawRoundRect(r, rad, rad, fill); y.stroke?.let { stroke(c, r, y) }
                    SkinIcons.draw(c, ctl.text!!, r, alpha(y.iconColor ?: y.thumbColor ?: 0xFFFFFFFF.toInt(), y.opacity), on)
                }
                else {
                    val rad = (y.radius ?: (min(r.width(), r.height()) / s / 2)) * s
                    fill.shader = null; fill.color = alpha(blend(y.trackColor ?: 0x33FFFFFF, y.fillColor ?: ACCENT, k), y.opacity)
                    c.drawRoundRect(r, rad, rad, fill)
                    y.stroke?.let { stroke(c, r, y) }
                    val d = r.height() - 6 * s
                    val cx = r.left + 3 * s + d / 2 + (r.width() - 6 * s - d) * k
                    fill.color = alpha(y.thumbColor ?: 0xFFFFFFFF.toInt(), y.opacity)
                    y.thumb?.let { im -> res.image(im.path)?.let { r2.set(cx - d / 2, r.centerY() - d / 2, cx + d / 2, r.centerY() + d / 2); drawFit(c, it, null, r2, "contain", y.opacity) } }
                        ?: c.drawCircle(cx, r.centerY(), d / 2, fill)
                }
                ctl.text?.takeIf { !SkinIcons.isIcon(it) }?.let { drawText(c, host.builtinText(it), r, y.over(SkinStyle(align = "center"))) }
            }
            "knob" -> moving = drawKnob(c, ctl, y, dt)
            "slider" -> {
                val pv = ctl.bind.param?.let { host.param(it) }
                val (v, m) = anim(ctl.id, pv?.pos ?: 0f, y.anim, dt); moving = m
                drawSlider(c, r, y, v, if (r.width() >= r.height()) 0 else 1)
                if (pv != null && ctl.text != "") drawText(c, pv.text, r, y.over(SkinStyle(align = "center", fontSize = (y.fontSize ?: 11f))), dy = -r.height() / 2 - 2 * s)
            }
            "meter" -> {
                val lv = ctl.bind.meter?.let { host.meter(it) } ?: 0f
                val (v, m) = anim(ctl.id, lv.coerceIn(0f, 1f), y.anim, dt); moving = m
                drawMeter(c, r, y, v)
            }
            "xy" -> {
                box(c, r, y, y.color ?: 0x14FFFFFF, null)
                val n = y.tickCount ?: 0
                if (n > 0) { line.strokeWidth = 1f; line.shader = null; line.color = y.tickColor ?: 0x1FFFFFFF
                    for (i in 1 until n) { val fx = r.left + r.width() * i / n; val fy = r.top + r.height() * i / n; c.drawLine(fx, r.top, fx, r.bottom, line); c.drawLine(r.left, fy, r.right, fy, line) } }
                val px = ctl.bind.param?.let { host.param(it) }; val py = ctl.bind.paramY?.let { host.param(it) }
                val (ax, m1) = anim(ctl.id + "x", px?.pos ?: 0.5f, y.anim, dt); val (ay, m2) = anim(ctl.id + "y", py?.pos ?: 0.5f, y.anim, dt); moving = m1 || m2
                val cx = r.left + r.width() * ax; val cy = r.bottom - r.height() * ay; val d = (y.thumbSize ?: 18f) * s
                y.thumb?.let { im -> res.image(im.path)?.let { r2.set(cx - d / 2, cy - d / 2, cx + d / 2, cy + d / 2); drawFit(c, it, null, r2, "contain", y.opacity) } }
                    ?: run { fill.shader = null; fill.color = alpha(y.thumbColor ?: ACCENT, y.opacity); c.drawCircle(cx, cy, d / 2, fill) }
            }
        }
        return moving
    }

    /** 图标的状态：锁 = 是否已锁定；其余按绑定动作的开关状态 */
    private fun iconState(ctl: SkinCtl): Boolean = ctl.bind.action?.let { host.actionOn(it) } ?: false
    private fun labelText(ctl: SkinCtl): String = ctl.bind.value?.let { host.text(it, ctl.bind.param) } ?: ctl.text?.let { host.builtinText(it) }.orEmpty()

    private fun drawKnob(c: Canvas, ctl: SkinCtl, y: SkinStyle, dt: Long): Boolean {
        val pv = ctl.bind.param?.let { host.param(it) }
        val (v, m) = anim(ctl.id, pv?.pos ?: 0f, y.anim, dt)
        val ang = y.knobAngle ?: floatArrayOf(-135f, 135f)
        val a = ang[0] + (ang[1] - ang[0]) * v
        val sq = min(r.width(), r.height()); r2.set(r.centerX() - sq / 2, r.centerY() - sq / 2, r.centerX() + sq / 2, r.centerY() + sq / 2)
        val tw = (y.trackWidth ?: 4f) * s
        y.track?.let { im -> res.image(im.path)?.let { drawFit(c, it, im.slice, r2, "contain", y.opacity) } }
        val arc = RectF(r2.left + tw, r2.top + tw, r2.right - tw, r2.bottom - tw)
        if (y.track == null) { line.shader = null; line.strokeWidth = tw; line.color = alpha(y.trackColor ?: 0x26FFFFFF, y.opacity); c.drawArc(arc, ang[0] - 90, ang[1] - ang[0], false, line) }
        if (y.fill == null) { line.strokeWidth = tw; line.color = alpha(y.fillColor ?: ACCENT, y.opacity); grad(line, y, arc); c.drawArc(arc, ang[0] - 90, (ang[1] - ang[0]) * v, false, line); line.shader = null }
        else res.image(y.fill.path)?.let { img -> c.save(); path.reset(); path.moveTo(r2.centerX(), r2.centerY()); path.arcTo(r2, ang[0] - 90, (ang[1] - ang[0]) * v); path.close(); c.clipPath(path); drawFit(c, img, null, r2, "contain", y.opacity); c.restore() }
        val n = y.tickCount ?: 0
        if (y.ticks != null) res.image(y.ticks.path)?.let { drawFit(c, it, null, r2, "contain", y.opacity) }
        else if (n > 1) { line.strokeWidth = 1.2f * s; line.color = alpha(y.tickColor ?: 0x33FFFFFF, y.opacity)
            for (i in 0 until n) { val t = Math.toRadians((ang[0] + (ang[1] - ang[0]) * i / (n - 1) - 90).toDouble()); val ro = sq / 2; val ri = ro - 3 * s
                c.drawLine(r2.centerX() + (cos(t) * ri).toFloat(), r2.centerY() + (sin(t) * ri).toFloat(), r2.centerX() + (cos(t) * ro).toFloat(), r2.centerY() + (sin(t) * ro).toFloat(), line) } }
        val thumbImg = y.thumb?.let { res.image(it.path) }
        if (thumbImg != null) { c.save(); c.rotate(a, r2.centerX(), r2.centerY()); drawFit(c, thumbImg, null, r2, "contain", y.opacity); c.restore() }
        else {
            val t = Math.toRadians((a - 90).toDouble()); val rr = arc.width() / 2 - tw * 1.6f
            fill.shader = null; fill.color = alpha(y.thumbColor ?: 0xFFFFFFFF.toInt(), y.opacity)
            c.drawCircle(r2.centerX() + (cos(t) * rr).toFloat(), r2.centerY() + (sin(t) * rr).toFloat(), (y.thumbSize ?: 6f) * s / 2, fill)
        }
        if (pv != null) drawText(c, pv.text, r2, y.over(SkinStyle(align = "center")))
        return m
    }

    private fun drawSlider(c: Canvas, rr: RectF, y: SkinStyle, v: Float, orient: Int) {
        val tw = (y.trackWidth ?: 4f) * s; val th = (y.thumbSize ?: 14f) * s
        val tr = RectF(rr)
        if (orient == 0) { tr.left += th / 2; tr.right -= th / 2; tr.top = rr.centerY() - tw / 2; tr.bottom = rr.centerY() + tw / 2 }
        else { tr.top += th / 2; tr.bottom -= th / 2; tr.left = rr.centerX() - tw / 2; tr.right = rr.centerX() + tw / 2 }
        val rad = (y.radius ?: 2f) * s
        val trackImg = y.track?.let { res.image(it.path) }
        if (trackImg != null) drawFit(c, trackImg, y.track.slice, if (orient == 0) RectF(rr.left + th / 2, rr.top, rr.right - th / 2, rr.bottom) else RectF(rr.left, rr.top + th / 2, rr.right, rr.bottom - th / 2), "stretch", y.opacity)
        else { fill.shader = null; fill.color = alpha(y.trackColor ?: 0x26FFFFFF, y.opacity); c.drawRoundRect(tr, rad, rad, fill) }
        val fr = RectF(tr); if (orient == 0) fr.right = tr.left + tr.width() * v else fr.top = tr.bottom - tr.height() * v
        val fillImg = y.fill?.let { res.image(it.path) }
        if (fillImg != null) { c.save(); c.clipRect(fr); drawFit(c, fillImg, y.fill.slice, tr, "stretch", y.opacity); c.restore() }
        else { fill.color = alpha(y.fillColor ?: ACCENT, y.opacity); grad(fill, y, tr); c.drawRoundRect(fr, rad, rad, fill); fill.shader = null }
        val n = y.tickCount ?: 0
        if (y.ticks != null) res.image(y.ticks.path)?.let { drawFit(c, it, y.ticks.slice, rr, "stretch", y.opacity) }
        else if (n > 1) { line.shader = null; line.strokeWidth = 1f * s; line.color = alpha(y.tickColor ?: 0x33FFFFFF, y.opacity)
            for (i in 0 until n) { if (orient == 0) { val x = tr.left + tr.width() * i / (n - 1); c.drawLine(x, rr.bottom - 3 * s, x, rr.bottom, line) } else { val yy = tr.bottom - tr.height() * i / (n - 1); c.drawLine(rr.right - 3 * s, yy, rr.right, yy, line) } } }
        val cx = if (orient == 0) tr.left + tr.width() * v else rr.centerX(); val cy = if (orient == 0) rr.centerY() else tr.bottom - tr.height() * v
        val thumbImg = y.thumb?.let { res.image(it.path) }
        if (thumbImg != null) { r2.set(cx - th / 2, cy - th / 2, cx + th / 2, cy + th / 2); drawFit(c, thumbImg, null, r2, "contain", y.opacity) }
        else { y.shadow?.let { sh -> fill.setShadowLayer(sh.blur * s, sh.dx * s, sh.dy * s, sh.color) }; fill.color = alpha(y.thumbColor ?: 0xFFFFFFFF.toInt(), y.opacity); c.drawCircle(cx, cy, th / 2, fill); fill.clearShadowLayer() }
    }

    private fun drawMeter(c: Canvas, rr: RectF, y: SkinStyle, v: Float) {
        val vert = rr.height() >= rr.width(); val rad = (y.radius ?: 3f) * s
        val trackImg = y.track?.let { res.image(it.path) }
        if (trackImg != null) drawFit(c, trackImg, y.track.slice, rr, "stretch", y.opacity) else { fill.shader = null; fill.color = alpha(y.trackColor ?: 0x1AFFFFFF, y.opacity); c.drawRoundRect(rr, rad, rad, fill) }
        val fr = RectF(rr); if (vert) fr.top = rr.bottom - rr.height() * v else fr.right = rr.left + rr.width() * v
        val fillImg = y.fill?.let { res.image(it.path) }
        if (fillImg != null) { c.save(); c.clipRect(fr); drawFit(c, fillImg, y.fill.slice, rr, "stretch", y.opacity); c.restore() }
        else {
            fill.color = alpha(if (v > 0.9f) 0xFFFF453A.toInt() else if (v > 0.7f) 0xFFFFD60A.toInt() else (y.fillColor ?: 0xFF34C759.toInt()), y.opacity)
            if (y.gradient != null) grad(fill, y, rr)
            c.drawRoundRect(fr, rad, rad, fill); fill.shader = null
        }
        val n = y.tickCount ?: 0
        if (y.ticks != null) res.image(y.ticks.path)?.let { drawFit(c, it, y.ticks.slice, rr, "stretch", y.opacity) }
        else if (n > 1) { line.shader = null; line.strokeWidth = 1f; line.color = alpha(y.tickColor ?: 0x33FFFFFF, y.opacity)
            for (i in 1 until n) { if (vert) { val yy = rr.bottom - rr.height() * i / n; c.drawLine(rr.left, yy, rr.right, yy, line) } else { val x = rr.left + rr.width() * i / n; c.drawLine(x, rr.top, x, rr.bottom, line) } } }
    }

    // ———— 展开机架页：逐插件参数列表 ————
    private var rows: List<Row> = emptyList()
    private val listRect = RectF()
    /** 本帧各标题行名字区域（点名字判定用） */
    private val titleText = HashMap<Int, RectF>()
    /** 本帧各按钮行的按钮矩形（点按判定与绘制同一套布局） */
    private val actRects = HashMap<Int, List<RectF>>()
    /** 按钮行布局：总宽 = 行宽 - 两边 4 dp - 间隔；文字（+ 两边各 6 dp 内边距）都放得下时多余宽度按比例分给各按钮，否则等分（drawText 单行省略） */
    private fun actionRects(row: Row.Actions, r: RectF, y: SkinStyle): List<RectF> {
        val n = row.items.size.coerceAtLeast(1); val gap = 6 * s; val avail = r.width() - 8 * s - gap * (n - 1)
        text.textSize = (y.fontSize ?: 12f) * s; text.typeface = res.typeface(y.font, y.fontWeight)
        val need = row.items.map { text.measureText(it.label) + 12 * s + 2 * s }
        val sum = need.sum()
        val ws = if (sum <= avail && sum > 0) need.map { it + (avail - sum) / n } else List(n) { avail / n }
        var x = r.left + 4 * s
        return ws.map { w -> RectF(x, r.top + 3 * s, x + w, r.bottom - 3 * s).also { x += w + gap } }
    }
    private fun drawList(c: Canvas, l: SkinList) {
        rows = host.rows()
        titleText.clear(); actRects.clear()
        listRectOf(l, listRect)
        val rh = l.rowHeight * s
        val maxScroll = max(0f, rows.size * rh - listRect.height()); scrollY = scrollY.coerceIn(0f, maxScroll)
        c.save(); c.clipRect(listRect)
        val first = (scrollY / rh).toInt()
        for (i in first until rows.size) {
            val top = listRect.top + i * rh - scrollY
            if (top > listRect.bottom) break
            r.set(listRect.left, top + 2 * s, listRect.right, top + rh - 2 * s)
            when (val row = rows[i]) {
                is Row.Title -> {
                    val y = st(l.title, "label")
                    box(c, r, y, y.color, null)
                    val ic = alpha(y.iconColor ?: y.textColor ?: 0xFFFFFFFF.toInt(), y.opacity)
                    var left = r.left + 8 * s
                    if (row.folded != null) { SkinIcons.draw(c, if (row.folded) "@chevronRight" else "@chevronDown", RectF(r.left + 2 * s, r.top, r.left + 22 * s, r.bottom), ic, frac = 0.7f); left = r.left + 22 * s }
                    val right = r.right - (if (row.on != null) 56 else 8) * s - (if (row.restore != null) 30 else 0) * s
                    titleText[i] = RectF(left, r.top, right, r.bottom)
                    drawText(c, row.text + if (row.sub.isNotEmpty()) "  " + row.sub else "", RectF(left, r.top, right, r.bottom), y, mkey = "row:" + row.key, mdef = true)
                    if (row.restore != null) SkinIcons.draw(c, "@restore", RectF(right + 2 * s, r.top, right + 28 * s, r.bottom), ic, frac = 0.62f)
                    if (row.on != null) { val ty = st(l.toggle, "toggle"); val tg = RectF(r.right - 48 * s, r.centerY() - 10 * s, r.right - 8 * s, r.centerY() + 10 * s); toggleShape(c, tg, ty, row.on) }
                }
                is Row.Actions -> {
                    // 按钮宽度按文字测量自适应（放得下时按文字宽比例分，否则等分 + 单行省略），文字水平垂直居中。
                    // 注意 over() 是「接收者优先」：按钮自己的居中 / 颜色要放在接收者一侧，否则会被皮肤 label 的 align=left 盖掉。
                    val y = st(l.label, "label")
                    val brs = actionRects(row, r, y)
                    actRects[i] = brs
                    row.items.forEachIndexed { k, a ->
                        val br = brs[k]
                        fill.shader = null; fill.color = alpha(if (a.enabled) 0x26FFFFFF else 0x0FFFFFFF, y.opacity)
                        c.drawRoundRect(br, 8 * s, 8 * s, fill)
                        val pad = 6 * s; val inner = RectF(br.left + pad, br.top, br.right - pad, br.bottom)
                        // 放不下时先把字号缩到最小 80%，再不行由 drawText 单行省略
                        val fs0 = y.fontSize ?: 12f
                        text.textSize = fs0 * s; text.typeface = res.typeface(y.font, y.fontWeight)
                        val tw = text.measureText(a.label)
                        val fs = if (tw > inner.width() && tw > 0) max(fs0 * 0.8f, fs0 * inner.width() / tw) else fs0
                        val ty = SkinStyle(fontSize = fs, align = "center", textColor = if (a.enabled) (y.textColor ?: 0xFFFFFFFF.toInt()) else 0x59FFFFFF, marquee = false).over(y)
                        drawText(c, a.label, inner, ty)
                    }
                }
                is Row.Param -> {
                    val ly = st(l.label, "label")
                    val split = r.left + r.width() * 0.38f
                    if (row.pinned >= 0) {   // 已固定到首页：标签前一个小圆点 + 序号
                        val cx = r.left + 10 * s; fill.shader = null; fill.color = alpha(ACCENT, ly.opacity); c.drawCircle(cx, r.centerY(), 6 * s, fill)
                        drawText(c, (row.pinned + 1).toString(), RectF(cx - 6 * s, r.top, cx + 6 * s, r.bottom), SkinStyle(fontSize = 8f, align = "center", textColor = 0xFFFFFFFF.toInt(), marquee = false).over(ly))
                        drawText(c, row.pv.label, RectF(r.left + 20 * s, r.top, split - 4 * s, r.bottom), ly)
                    } else drawText(c, row.pv.label, RectF(r.left + 8 * s, r.top, split - 4 * s, r.bottom), ly)
                    if (row.pv.switch) { val ty = st(l.toggle, "toggle"); toggleShape(c, RectF(r.right - 48 * s, r.centerY() - 10 * s, r.right - 8 * s, r.centerY() + 10 * s), ty, row.pv.on) }
                    else {
                        val sy = st(l.slider, "slider")
                        val valW = 64 * s
                        drawSlider(c, RectF(split, r.top + 4 * s, r.right - valW, r.bottom - 4 * s), sy, row.pv.pos, 0)
                        drawText(c, row.pv.text, RectF(r.right - valW + 4 * s, r.top, r.right - 4 * s, r.bottom), sy.over(SkinStyle(align = "right")))
                    }
                }
            }
        }
        c.restore()
    }
    private fun toggleShape(c: Canvas, rr: RectF, y: SkinStyle, on: Boolean) {
        val img = y.states?.get(if (on) "on" else "off")
        if (img != null) { res.image(img.path)?.let { drawFit(c, it, img.slice, rr, "stretch", y.opacity) }; return }
        val rad = rr.height() / 2
        fill.shader = null; fill.color = alpha(if (on) (y.fillColor ?: ACCENT) else (y.trackColor ?: 0x33FFFFFF), y.opacity); c.drawRoundRect(rr, rad, rad, fill)
        val d = rr.height() - 4 * s; val cx = if (on) rr.right - 2 * s - d / 2 else rr.left + 2 * s + d / 2
        fill.color = alpha(y.thumbColor ?: 0xFFFFFFFF.toInt(), y.opacity); c.drawCircle(cx, rr.centerY(), d / 2, fill)
    }

    // ———— 基础形状 / 文字 / 图片 ————
    private fun grad(p: Paint, y: SkinStyle, rr: RectF) {
        val g = y.gradient ?: return
        p.shader = when (g.type) {
            "radial" -> RadialGradient(rr.centerX(), rr.centerY(), max(1f, max(rr.width(), rr.height()) / 2), g.colors, null, Shader.TileMode.CLAMP)
            "sweep" -> SweepGradient(rr.centerX(), rr.centerY(), g.colors, null)
            else -> { val t = Math.toRadians(g.angle.toDouble()); val dx = (cos(t) * rr.width() / 2).toFloat(); val dy = (sin(t) * rr.height() / 2).toFloat()
                LinearGradient(rr.centerX() - dx, rr.centerY() + dy, rr.centerX() + dx, rr.centerY() - dy, g.colors, null, Shader.TileMode.CLAMP) }
        }
    }
    private fun box(c: Canvas, rr: RectF, y: SkinStyle, color: Int?, img: SkinImg?) {
        val rad = (y.radius ?: 0f) * s
        if (color != null || y.gradient != null) {
            fill.shader = null; fill.color = alpha(color ?: 0xFFFFFFFF.toInt(), y.opacity); grad(fill, y, rr)
            y.shadow?.let { sh -> fill.setShadowLayer(sh.blur * s, sh.dx * s, sh.dy * s, sh.color) }
            c.drawRoundRect(rr, rad, rad, fill); fill.clearShadowLayer(); fill.shader = null
        }
        img?.let { im -> res.image(im.path)?.let { drawFit(c, it, im.slice, rr, "stretch", y.opacity) } }
        if (y.stroke != null) stroke(c, rr, y)
    }
    private fun stroke(c: Canvas, rr: RectF, y: SkinStyle) {
        val sk = y.stroke ?: return; val rad = (y.radius ?: 0f) * s
        line.shader = null; line.strokeWidth = sk.width * s; line.color = alpha(sk.color, y.opacity)
        val h = sk.width * s / 2; r2.set(rr.left + h, rr.top + h, rr.right - h, rr.bottom - h); c.drawRoundRect(r2, rad, rad, line)
    }
    /**
     * 画一行文字；放不下时：[mkey] 非空且跑马灯开（style.marquee，未指定取 [mdef]）→ 循环滚动（速度 marqueeSpeed dp/s，默认 30；
     * 点按暂停时回到开头、继续从头滚），否则截断加「…」。
     */
    private fun drawText(c: Canvas, t: String, rr: RectF, y: SkinStyle, dy: Float = 0f, mkey: String? = null, mdef: Boolean = false) {
        if (t.isEmpty()) return
        if (mkey != null && (y.marquee ?: mdef)) {
            text.textSize = (y.fontSize ?: 12f) * s; text.typeface = res.typeface(y.font, y.fontWeight)
            val tw = text.measureText(t)
            if (tw > rr.width() && rr.width() > 0) {
                mqOverflow += mkey
                text.color = alpha(y.textColor ?: 0xFFFFFFFF.toInt(), y.opacity); text.textAlign = Paint.Align.LEFT
                val gap = 32 * s; val loop = tw + gap
                var off = mqOff[mkey] ?: 0f
                if (mkey in mqPaused) off = 0f else { off = (off + (y.marqueeSpeed ?: 30f) * s * mqDt / 1000f) % loop; mqActive = true }
                mqOff[mkey] = off
                val fm = text.fontMetrics; val by = rr.centerY() - (fm.ascent + fm.descent) / 2 + dy
                c.save(); c.clipRect(rr)
                c.drawText(t, rr.left - off, by, text); c.drawText(t, rr.left - off + loop, by, text)
                c.restore()
                return
            }
            mqOff.remove(mkey)
        }
        text.color = alpha(y.textColor ?: 0xFFFFFFFF.toInt(), y.opacity)
        text.textSize = (y.fontSize ?: 12f) * s
        text.typeface = res.typeface(y.font, y.fontWeight)
        val align = y.align ?: "left"
        text.textAlign = when (align) { "center" -> Paint.Align.CENTER; "right" -> Paint.Align.RIGHT; else -> Paint.Align.LEFT }
        var str = t
        val maxW = rr.width()
        if (text.measureText(str) > maxW && maxW > 0) { val n = text.breakText(str, true, maxW - text.measureText("…"), null); str = str.take(max(0, n)) + "…" }
        val x = when (align) { "center" -> rr.centerX(); "right" -> rr.right; else -> rr.left }
        val fm = text.fontMetrics
        c.drawText(str, x, rr.centerY() - (fm.ascent + fm.descent) / 2 + dy, text)
    }
    private fun drawFit(c: Canvas, img: SkinImage, slice: IntArray?, dst: RectF, fit: String, op: Float?) {
        bmpP.alpha = ((op ?: 1f) * 255).toInt()
        if (slice != null || fit == "stretch" || img.w <= 0 || img.h <= 0) { SkinDraw.image(c, img, slice, dst, bmpP, s); return }
        val sc = if (fit == "cover") max(dst.width() / img.w, dst.height() / img.h) else min(dst.width() / img.w, dst.height() / img.h)
        val w = img.w * sc; val h = img.h * sc
        r2.set(dst.centerX() - w / 2, dst.centerY() - h / 2, dst.centerX() + w / 2, dst.centerY() + h / 2)
        if (fit == "cover") { c.save(); c.clipRect(dst); img.draw(c, r2, bmpP); c.restore() } else img.draw(c, RectF(r2), bmpP)
    }
    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(sh: Int) = ((((a shr sh) and 0xff) * (1 - t) + ((b shr sh) and 0xff) * t).toInt() and 0xff) shl sh
        return ch(24) or ch(16) or ch(8) or ch(0)
    }

    // ———— 触摸 ————
    private class Touch(val ctl: SkinCtl?, val row: Int, val x0: Float, val y0: Float, var inside: Boolean = true, var mode: Int = 0, var pos0: Float = 0f, var cx: Float = 0f, var cy: Float = 0f, var aPrev: Float = Float.NaN, var lx: Float = 0f, var ly: Float = 0f, var long: Boolean = false)
    private var touch: Touch? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    /** 长按：按下后在 [ViewConfiguration.getLongPressTimeout] 内没移动超过 slop → 交给宿主（参数控件 / 列表行） */
    private val longRun = Runnable {
        val t = touch ?: return@Runnable
        val ctl = t.ctl
        val done = when {
            ctl != null && t.mode == 0 -> ctl.bind.param?.let { p -> host.param(p)?.let { pv -> if (ctl.type == "knob") pv.setPos(t.pos0) }; host.longPressParam(p) } ?: false
            ctl == null && t.row >= 0 && t.mode == 0 -> rows.getOrNull(t.row)?.let { host.longPressRow(it) } ?: false
            else -> false
        }
        if (done) { t.long = true; t.mode = 3; runCatching { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }; invalidate() }
    }

    private fun hit(ctl: SkinCtl, x: Float, y: Float): Boolean {
        rectOf(ctl.rect, r)
        val hb = st(ctl.style, ctl.type).hitbox
        if (hb != null) { r.left -= hb[0] * s; r.top -= hb[1] * s; r.right += hb[2] * s; r.bottom += hb[3] * s }
        val minPx = 40 * dens   // 热区不小于 40dp
        if (r.width() < minPx) { val cx = r.centerX(); r.left = cx - minPx / 2; r.right = cx + minPx / 2 }
        if (r.height() < minPx) { val cy = r.centerY(); r.top = cy - minPx / 2; r.bottom = cy + minPx / 2 }
        return r.contains(x, y)
    }
    /**
     * 旋钮拖动跟手：手指离圆心足够远时按绕圆心转过的角度走（顺时针 = 增大，与画出来的指针同向）；
     * 贴近圆心时按主方向直线拖（右 / 上 = 增大）。每步增量累加，不再用「竖向 2 倍 + 横向 1 倍」的混合公式（往右滑带一点下坠会反着转）。
     */
    private fun knobDrag(ctl: SkinCtl, t: Touch, x: Float, y: Float): Float {
        val ang = st(ctl.style, ctl.type).knobAngle ?: floatArrayOf(-135f, 135f)
        val span = abs(ang[1] - ang[0]).coerceAtLeast(30f)
        val dx = x - t.cx; val dy = y - t.cy
        var p = t.pos0
        if (dx * dx + dy * dy >= (14 * dens) * (14 * dens)) {
            val a = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()   // 屏幕坐标：顺时针为正
            if (!t.aPrev.isNaN()) { var d = a - t.aPrev; if (d > 180f) d -= 360f; if (d < -180f) d += 360f; p += d / span }
            t.aPrev = a
        } else {
            val mx = x - t.lx; val my = t.ly - y
            p += (if (abs(mx) >= abs(my)) mx else my) / (200 * dens)
            t.aPrev = Float.NaN
        }
        t.lx = x; t.ly = y
        p = p.coerceIn(0f, 1f); t.pos0 = p
        return p
    }
    private fun interactive(c: SkinCtl) = c.type in setOf("knob", "slider", "button", "toggle", "xy")

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val l = layout.list
                val inList = l != null && run { listRectOf(l, listRect); listRect.contains(e.x, e.y) }
                // 先找紧贴的控件（rect 本身），再找扩展热区，避免相邻热区互相抢
                val exact = layout.controls.lastOrNull { (interactive(it) || (it.type == "label" && it.id in mqOverflow)) && run { rectOf(it.rect, r); r.contains(e.x, e.y) } }
                val ctl = exact ?: if (inList) null else layout.controls.lastOrNull { interactive(it) && hit(it, e.x, e.y) }
                touch = when {
                    ctl != null && ctl.type == "label" -> { host.drag(0, e.rawX, e.rawY); Touch(ctl, -3, e.x, e.y) }
                    ctl != null -> Touch(ctl, -1, e.x, e.y).also { t -> if (ctl.type == "knob") { t.pos0 = ctl.bind.param?.let { host.param(it)?.pos } ?: 0f; rectOf(ctl.rect, r); t.cx = r.centerX(); t.cy = r.centerY(); t.lx = e.x; t.ly = e.y }; if (ctl.type == "slider" || ctl.type == "xy") setByPos(ctl, e.x, e.y) }
                    inList -> Touch(null, ((e.y - listRect.top + scrollY) / (l!!.rowHeight * s)).toInt(), e.x, e.y, mode = 0, pos0 = scrollY)
                    else -> { host.drag(0, e.rawX, e.rawY); Touch(null, -2, e.x, e.y) }
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(longRun)
                if (touch?.ctl?.bind?.param != null || (touch?.ctl == null && (touch?.row ?: -1) >= 0)) postDelayed(longRun, ViewConfiguration.getLongPressTimeout().toLong())
                invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                val t = touch ?: return false
                if (t.long) return true
                val ctl = t.ctl
                if (ctl != null && ctl.type == "knob" && t.mode == 0) { if (abs(e.x - t.x0) + abs(e.y - t.y0) > slop) { t.mode = 1; removeCallbacks(longRun) } else return true }
                if (ctl == null && t.mode == 0 && abs(e.x - t.x0) + abs(e.y - t.y0) > slop) removeCallbacks(longRun)
                if (ctl != null && ctl.type != "knob" && abs(e.x - t.x0) + abs(e.y - t.y0) > slop) removeCallbacks(longRun)
                when {
                    t.row == -3 -> { if (t.mode == 0 && abs(e.x - t.x0) + abs(e.y - t.y0) > slop) t.mode = 1; if (t.mode == 1) host.drag(1, e.rawX, e.rawY) }
                    ctl != null -> when (ctl.type) {
                        "knob" -> ctl.bind.param?.let { host.param(it) }?.let { pv -> pv.setPos(knobDrag(ctl, t, e.x, e.y)) }
                        "slider", "xy" -> setByPos(ctl, e.x, e.y)
                        else -> { t.inside = hit(ctl, e.x, e.y) }
                    }
                    t.row == -2 -> host.drag(1, e.rawX, e.rawY)
                    else -> {   // 列表：先判断方向，竖着滑 = 滚动，横着在滑块行 = 调参数
                        if (t.mode == 0 && abs(e.x - t.x0) + abs(e.y - t.y0) > slop) t.mode = if (abs(e.y - t.y0) > abs(e.x - t.x0)) 1 else 2
                        if (t.mode == 1) scrollY = t.pos0 - (e.y - t.y0)
                        if (t.mode == 2) rowSet(t.row, e.x)
                    }
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val t = touch ?: return false
                touch = null
                removeCallbacks(longRun)
                if (t.long) { invalidate(); return true }
                val up = e.actionMasked == MotionEvent.ACTION_UP
                val ctl = t.ctl
                when {
                    t.row == -3 -> if (t.mode == 1) host.drag(2, e.rawX, e.rawY) else if (up) ctl?.let { toggleMarquee(it.id) }
                    ctl != null -> if (up && hit(ctl, e.x, e.y)) when (ctl.type) {
                        "button" -> ctl.bind.action?.let { host.act(it) }
                        "toggle" -> ctl.bind.action?.let { host.act(it) } ?: ctl.bind.param?.let { host.param(it) }?.let { pv -> pv.setPos(if (pv.on) 0f else 1f) }
                    }
                    t.row == -2 -> host.drag(2, e.rawX, e.rawY)
                    up && t.mode == 0 -> rowTap(t.row, e.x, e.y)
                }
                invalidate(); return true
            }
        }
        return super.onTouchEvent(e)
    }
    private fun setByPos(ctl: SkinCtl, x: Float, y: Float) {
        rectOf(ctl.rect, r)
        if (ctl.type == "xy") {
            ctl.bind.param?.let { host.param(it) }?.setPos(((x - r.left) / r.width()).coerceIn(0f, 1f))
            ctl.bind.paramY?.let { host.param(it) }?.setPos(((r.bottom - y) / r.height()).coerceIn(0f, 1f))
            return
        }
        val th = (st(ctl.style, ctl.type).thumbSize ?: 14f) * s
        val pv = ctl.bind.param?.let { host.param(it) } ?: return
        val f = if (r.width() >= r.height()) (x - r.left - th / 2) / (r.width() - th) else (r.bottom - th / 2 - y) / (r.height() - th)
        pv.setPos(f.coerceIn(0f, 1f))
    }
    private fun rowSet(i: Int, x: Float) {
        val row = rows.getOrNull(i) as? Row.Param ?: return
        if (row.pv.switch) return
        val split = listRect.left + listRect.width() * 0.38f; val end = listRect.right - 64 * s
        row.pv.setPos(((x - split) / (end - split)).coerceIn(0f, 1f))
    }
    /** 暂停 / 继续都把偏移归零：暂停时文字从头显示，继续时从头滚。 */
    private fun toggleMarquee(k: String) { if (!mqPaused.add(k)) mqPaused.remove(k); mqOff[k] = 0f; invalidate() }
    /** 标题行：开关区 = 运行 / 旁路；恢复图标 = 恢复菜单；名字在滚动时点名字 = 暂停 / 继续；其余 = 折叠 / 展开 */
    private fun rowTap(i: Int, x: Float, y: Float) {
        when (val row = rows.getOrNull(i)) {
            is Row.Title -> {
                val right = listRect.right - 4 * s
                val tt = titleText[i]
                when {
                    row.on != null && x >= right - 52 * s -> row.toggle?.invoke()
                    row.restore != null && tt != null && x > tt.right -> row.restore.invoke()
                    tt != null && x >= tt.left && x <= tt.right && ("row:" + row.key) in mqOverflow -> toggleMarquee("row:" + row.key)
                    row.fold != null -> row.fold.invoke()
                    else -> row.toggle?.invoke()
                }
            }
            is Row.Param -> if (row.pv.switch) row.pv.setPos(if (row.pv.on) 0f else 1f) else rowSet(i, x)
            is Row.Actions -> {
                val rs = actRects[i]
                val k = if (rs != null) rs.indexOfFirst { x >= it.left - 3 * s && x <= it.right + 3 * s }
                        else { val n = row.items.size.coerceAtLeast(1); ((x - listRect.left) / (listRect.width() / n)).toInt().coerceIn(0, n - 1) }
                row.items.getOrNull(k)?.takeIf { it.enabled }?.run?.invoke()
            }
            null -> {}
        }
    }

    companion object { const val ACCENT = 0xFF3482FF.toInt() }
}

/**
 * 一套皮肤解码好的资源：图片（含动图）、字体、按类型的回落样式（内置默认皮肤）。动图播放统一由 [setPlaying] 控制。
 */
class SkinRes(val loaded: SkinStore.Loaded, private val fallbackTypes: Map<String, SkinStyle>, lowPower: Boolean) {
    private val images = HashMap<String, SkinImage>()
    private val fonts = HashMap<String, Typeface>()
    var onFrame: (() -> Unit)? = null
        set(v) { field = v; images.values.forEach { it.onFrame = v } }
    val maxFps = loaded.r.manifest.maxFps
    val anyAnimated get() = images.values.any { it.animated }

    init {
        val paths = (loaded.r.layouts.values.flatMap { it.media() } + loaded.r.styles.types.values.flatMap { st -> st.images().map { it.path } }).filter { loaded.r.entries[it]?.kind == SkinPackage.Kind.IMAGE }.toSet()
        for (p in paths) loaded.bytes(p)?.let { b -> SkinImage.decode(b, p, maxFps, lowPower)?.let { images[p] = it } }
        for ((name, path) in loaded.r.manifest.fonts) runCatching {
            val f = loaded.file(path) ?: return@runCatching
            fonts[name] = Typeface.createFromFile(f)
        }
    }
    fun image(path: String): SkinImage? = images[path]
    fun typeface(name: String?, weight: Int?): Typeface {
        val base = name?.let { fonts[it] } ?: Typeface.DEFAULT
        return if (weight == null) base else if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(base, weight.coerceIn(1, 1000), false) else Typeface.create(base, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
    }
    fun fallback(type: String): SkinStyle? = fallbackTypes[type]
    fun setPlaying(on: Boolean) { images.values.forEach { it.setPlaying(on) } }
    fun release() { images.values.forEach { it.release() }; images.clear() }
}
