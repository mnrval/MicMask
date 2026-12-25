package com.taocrypt.micmask.ui2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * test13：插件页参数用的细滑块（轨道 3 dp、圆点 12 dp，整行 24 dp 高便于触摸），比一级的 miuix Slider 明显更轻。
 * 横向拖动改值（按下处即起点），单击跳到该位置；[value] 0..1。竖向手势不拦截，列表照常滚动。
 */
@Composable
internal fun ThinSlider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, center: Boolean = false) {
    val cs = MiuixTheme.colorScheme
    val cb by rememberUpdatedState(onValueChange)
    val v = value.coerceIn(0f, 1f)
    val active = if (enabled) cs.primary else cs.onSurfaceVariantSummary.copy(alpha = 0.5f)
    val track = cs.secondaryContainer
    Canvas(modifier.fillMaxWidth().height(24.dp)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val pad = 6.dp.toPx()
            fun f(x: Float) = ((x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
            detectHorizontalDragGestures(onDragStart = { o -> cb(f(o.x)) }) { ch, _ -> ch.consume(); cb(f(ch.position.x)) }
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val pad = 6.dp.toPx()
            detectTapGestures { o -> cb(((o.x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)) }
        }) {
        val pad = 6.dp.toPx(); val y = size.height / 2; val w = size.width - 2 * pad
        val th = 3.dp.toPx()
        drawLine(track, Offset(pad, y), Offset(pad + w, y), strokeWidth = th, cap = StrokeCap.Round)
        // test17：[center] = 居中型（0 在中间，从中间往两边填色，中间一道刻度；伴奏对齐微调用）
        val xs = if (center) pad + w / 2 else pad
        if (center) drawLine(cs.onSurfaceVariantSummary, Offset(xs, y - 5.dp.toPx()), Offset(xs, y + 5.dp.toPx()), strokeWidth = 1.dp.toPx())
        drawLine(active, Offset(xs, y), Offset(pad + w * v, y), strokeWidth = th, cap = StrokeCap.Round)
        drawCircle(active, radius = 6.dp.toPx(), center = Offset(pad + w * v, y))
        drawCircle(cs.surface, radius = 2.5.dp.toPx(), center = Offset(pad + w * v, y))
    }
}
