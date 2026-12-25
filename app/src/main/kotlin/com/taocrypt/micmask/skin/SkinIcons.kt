package com.taocrypt.micmask.skin

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min

/**
 * 悬浮调音台的内置矢量图标（Canvas / Path 自绘，不用系统图标或字符）。控件 `text` 写图标名即画对应图标；
 * 皮肤给了 `image` / `states` 换图时不画（换图覆盖）。图标按 24 单位的方框设计，居中缩放到控件内 60%。
 */
object SkinIcons {
    /** 图标名 → 说明（规范与编辑器下拉用） */
    val NAMES = linkedMapOf(
        "@lock" to "锁（锁定 / 解锁两态）", "@menu" to "菜单（展开机架页）", "@rack" to "菜单（展开机架页）", "@collapse" to "最小化（收成小球）",
        "@power" to "电源（总开关）", "@prev" to "上一个", "@next" to "下一个", "@back" to "返回", "@compact" to "返回（收起到紧凑态）",
        "@restore" to "恢复", "@search" to "搜索", "@fold" to "全部折叠", "@unfold" to "全部展开",
    )
    fun isIcon(t: String?) = t != null && t in NAMES

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()
    private val rr = RectF()

    /** [state]：@lock 为是否已锁定；@power 为是否开启（开启时实心环） */
    fun draw(c: Canvas, name: String, r: RectF, color: Int, state: Boolean = false, frac: Float = 0.6f) {
        val sz = min(r.width(), r.height()) * frac
        val u = sz / 24f
        val ox = r.centerX() - sz / 2; val oy = r.centerY() - sz / 2
        fun x(v: Float) = ox + v * u
        fun y(v: Float) = oy + v * u
        p.color = color; p.strokeWidth = 2.2f * u; p.style = Paint.Style.STROKE
        path.reset()
        when (name) {
            "@lock" -> {
                // 锁体
                rr.set(x(5f), y(11f), x(19f), y(21f)); c.drawRoundRect(rr, 2.5f * u, 2.5f * u, p)
                // 锁梁：锁定时两端都插进锁体；解锁时整条抬起、右端离开锁体
                if (state) { path.moveTo(x(8f), y(11f)); path.lineTo(x(8f), y(7.5f)); path.cubicTo(x(8f), y(2.5f), x(16f), y(2.5f), x(16f), y(7.5f)); path.lineTo(x(16f), y(11f)) }
                else { path.moveTo(x(8f), y(11f)); path.lineTo(x(8f), y(6f)); path.cubicTo(x(8f), y(1f), x(16f), y(1f), x(16f), y(6f)); path.lineTo(x(16f), y(7f)) }
                c.drawPath(path, p)
                p.style = Paint.Style.FILL; c.drawCircle(x(12f), y(16f), 1.5f * u, p)
            }
            "@menu", "@rack" -> { for (k in 0..2) { val yy = y(6f + k * 6f); c.drawLine(x(4f), yy, x(20f), yy, p) } }
            "@collapse" -> { c.drawLine(x(5f), y(18f), x(19f), y(18f), p); path.moveTo(x(8f), y(8f)); path.lineTo(x(12f), y(12f)); path.lineTo(x(16f), y(8f)); c.drawPath(path, p) }
            "@power" -> {
                rr.set(x(4.5f), y(5f), x(19.5f), y(20f))
                c.drawArc(rr, -60f, 300f, false, p)
                c.drawLine(x(12f), y(2.5f), x(12f), y(11f), p)
                if (state) { p.style = Paint.Style.FILL; p.alpha = (p.alpha * 0.25f).toInt(); c.drawCircle(x(12f), y(12.5f), 7f * u, p) }
            }
            "@prev" -> { path.moveTo(x(15f), y(5f)); path.lineTo(x(8f), y(12f)); path.lineTo(x(15f), y(19f)); c.drawPath(path, p) }
            "@next" -> { path.moveTo(x(9f), y(5f)); path.lineTo(x(16f), y(12f)); path.lineTo(x(9f), y(19f)); c.drawPath(path, p) }
            "@back", "@compact" -> { path.moveTo(x(10f), y(6f)); path.lineTo(x(4f), y(12f)); path.lineTo(x(10f), y(18f)); c.drawPath(path, p); c.drawLine(x(4.5f), y(12f), x(20f), y(12f), p) }
            "@restore" -> {
                rr.set(x(4f), y(4f), x(20f), y(20f)); c.drawArc(rr, 200f, 290f, false, p)
                path.moveTo(x(3.5f), y(4.5f)); path.lineTo(x(4.2f), y(9.5f)); path.lineTo(x(9f), y(8.5f)); c.drawPath(path, p)
            }
            "@search" -> { c.drawCircle(x(10.5f), y(10.5f), 6f * u, p); c.drawLine(x(15f), y(15f), x(20f), y(20f), p) }
            "@fold" -> { for (k in 0..1) { val b = 6f + k * 7f; path.moveTo(x(6f), y(b + 4f)); path.lineTo(x(12f), y(b)); path.lineTo(x(18f), y(b + 4f)) }; c.drawPath(path, p) }
            "@unfold" -> { for (k in 0..1) { val b = 6f + k * 7f; path.moveTo(x(6f), y(b)); path.lineTo(x(12f), y(b + 4f)); path.lineTo(x(18f), y(b)) }; c.drawPath(path, p) }
            "@chevronRight" -> { path.moveTo(x(9f), y(6f)); path.lineTo(x(15f), y(12f)); path.lineTo(x(9f), y(18f)); c.drawPath(path, p) }
            "@chevronDown" -> { path.moveTo(x(6f), y(9f)); path.lineTo(x(12f), y(15f)); path.lineTo(x(18f), y(9f)); c.drawPath(path, p) }
        }
        p.style = Paint.Style.STROKE; p.alpha = 255
    }
}
