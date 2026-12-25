package com.taocrypt.micmask.ui2

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text

/**
 * 名字太长时循环滚动的一行文字（跑马灯）。放得下时就是普通 Text；放不下时以 [speedDp] dp/s 匀速滚动、首尾间隔 32 dp 循环，
 * 点一下暂停（回到开头、文字从头显示），再点从头继续滚。暂停状态按 [key] 记住（旋转屏幕 / 重组不丢）。
 */
@Composable
fun MarqueeText(text: String, modifier: Modifier = Modifier, fontSize: TextUnit = TextUnit.Unspecified, color: Color = Color.Unspecified, key: String = text, speedDp: Float = 30f) {
    var paused by rememberSaveable(key) { mutableStateOf(false) }
    var overflow by remember(text) { mutableStateOf(false) }
    var off by remember(text) { mutableFloatStateOf(0f) }
    var loop by remember(text) { mutableIntStateOf(0) }
    val dens = LocalDensity.current
    val speed = with(dens) { speedDp.dp.toPx() }
    val gap = with(dens) { 32.dp.roundToPx() }
    LaunchedEffect(text, paused, overflow, loop) {
        if (paused) off = 0f
        if (!overflow || paused || loop <= 0) return@LaunchedEffect
        var last = 0L
        while (true) withFrameNanos { t -> if (last != 0L) off = (off + speed * (t - last) / 1e9f) % loop; last = t }
    }
    val click = if (overflow) Modifier.clickable(remember { MutableInteractionSource() }, null) { paused = !paused; off = 0f } else Modifier
    Box(modifier.clipToBounds().then(click)) {
        Layout(content = {
            Text(text, fontSize = fontSize, color = color, maxLines = 1, softWrap = false)
            Text(text, fontSize = fontSize, color = color, maxLines = 1, softWrap = false)
        }) { ms, cs ->
            val free = Constraints(maxHeight = cs.maxHeight)
            val a = ms[0].measure(free); val b = ms[1].measure(free)
            val w = if (cs.hasBoundedWidth) cs.maxWidth else a.width
            val of = a.width > w
            if (of != overflow) overflow = of
            if (of && loop != a.width + gap) loop = a.width + gap
            layout(minOf(w, a.width).coerceAtLeast(cs.minWidth), a.height) {
                if (!of) a.place(0, 0)
                else { val x = -off.toInt(); a.place(x, 0); b.place(x + a.width + gap, 0) }
            }
        }
    }
}
