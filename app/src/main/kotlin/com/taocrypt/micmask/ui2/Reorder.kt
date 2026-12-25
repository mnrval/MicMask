package com.taocrypt.micmask.ui2

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.abs

/** test13：拖动排序的纯逻辑（可单测）：按各行高度判断拖动项越过相邻项中线就交换，返回交换后的位置与需从偏移里扣掉的高度 */
object ReorderMath {
    /** 行 [i]（高度表 [h]，按当前顺序）偏移 [off]（px，正 = 向下）。返回 (新位置, 修正后的偏移)；可一次连跨多行 */
    fun settle(h: IntArray, i0: Int, off0: Float): Pair<Int, Float> {
        var i = i0; var off = off0
        while (true) {
            if (off > 0 && i < h.size - 1 && off > h[i + 1] / 2f) { off -= h[i + 1]; swap(h, i, i + 1); i++ }
            else if (off < 0 && i > 0 && -off > h[i - 1] / 2f) { off += h[i - 1]; swap(h, i, i - 1); i-- }
            else return i to off
        }
    }
    private fun swap(h: IntArray, a: Int, b: Int) { val t = h[a]; h[a] = h[b]; h[b] = t }
    /** 按纵坐标 [y]（相对列表顶部）找行号；不在任何行上 = -1 */
    fun indexAt(h: IntArray, y: Float): Int { var top = 0f; for (i in h.indices) { if (y >= top && y < top + h[i]) return i; top += h[i] }; return -1 }
}

/**
 * 小列表拖动排序（非 Lazy，适合几十项以内）。
 * test13 重写（真机「不跟手」）：手势挂在整个列表上（坐标系不随行换位而跳），拖动项用 graphicsLayer.translationY 逐帧跟随手指；
 * 越过相邻项中线即交换并从偏移里扣掉那一行高度；拖动中消费移动事件（外层页面不跟着滚）；松手弹簧动画归位后一次性 onMove(原位置, 新位置)。
 * 进入拖动：按住 ≡（[row] 的 handle）后移动立即拖；整行长按后立即移动也拖；长按不动松手 = [onLongPress]（多选）；点按 = [onTap]。
 * 行里的按钮（clickable）消费掉的点按不再算 onTap。
 */
@Composable
fun <T> ReorderList(items: List<T>, key: (T) -> Any, onMove: (Int, Int) -> Unit,
                    onTap: ((T) -> Unit)? = null, onLongPress: ((T) -> Unit)? = null,
                    row: @Composable (item: T, handle: Modifier, dragging: Boolean) -> Unit) {
    var list by remember(items) { mutableStateOf(items) }
    var dragKey by remember { mutableStateOf<Any?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var handleDown by remember { mutableStateOf<Any?>(null) }
    val heights = remember { mutableStateMapOf<Any, Int>() }
    val cur by rememberUpdatedState(items)
    val move by rememberUpdatedState(onMove)
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLongPress)
    val keyOf by rememberUpdatedState(key)
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    fun buzz(c: Int) { runCatching { view.performHapticFeedback(c) } }
    val dropFx = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CLOCK_TICK
    fun hs(l: List<T>) = IntArray(l.size) { heights[keyOf(l[it])] ?: 0 }

    Column(Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val l0 = list
            val i0 = ReorderMath.indexAt(hs(l0), down.position.y)
            val onHandle = handleDown != null; handleDown = null
            if (i0 < 0) return@awaitEachGesture
            val k = keyOf(l0[i0])
            val slop = viewConfiguration.touchSlop
            // 阶段 1：长按超时之前——松手 = 点按；按着 ≡ 竖向移动 = 拖动；别处移动 = 交给外层滚动
            var res = 0   // 0 超时（长按）1 松手 2 拖 3 放弃
            var upConsumed = false
            val t = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull 3
                    if (!c.pressed) { upConsumed = c.isConsumed; return@withTimeoutOrNull 1 }
                    val dx = c.position.x - down.position.x; val dy = c.position.y - down.position.y
                    if (abs(dx) > slop || abs(dy) > slop) return@withTimeoutOrNull if (onHandle && abs(dy) >= abs(dx)) 2 else 3
                }
                @Suppress("UNREACHABLE_CODE") 3
            }
            res = t ?: 0
            when (res) {
                1 -> { if (!upConsumed) tap?.invoke(l0[i0]); return@awaitEachGesture }
                3 -> return@awaitEachGesture
            }
            if (res == 0) {
                // 长按到了：震一下；接着移动 = 拖动，不动松手 = 多选
                buzz(HapticFeedbackConstants.LONG_PRESS)
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!c.pressed) { c.consume(); long?.invoke(l0[i0]); return@awaitEachGesture }
                    if (abs(c.position.y - down.position.y) > slop || abs(c.position.x - down.position.x) > slop) { c.consume(); break }
                    c.consume()
                }
            }
            // 拖动
            dragKey = k; offset = 0f
            if (res == 2) buzz(HapticFeedbackConstants.LONG_PRESS)
            val startY = down.position.y
            var shift = 0f
            while (true) {
                val ev = awaitPointerEvent()
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) { c.consume(); break }
                c.consume()
                val l = list
                val i = l.indexOfFirst { keyOf(it) == k }
                if (i < 0) break
                val raw = c.position.y - startY - shift
                val h = hs(l)
                val (ni, off) = ReorderMath.settle(h, i, raw)
                if (ni != i) {
                    val m = l.toMutableList(); val x = m.removeAt(i); m.add(ni, x); list = m
                    shift += raw - off
                    buzz(HapticFeedbackConstants.CLOCK_TICK)
                }
                offset = off
            }
            val from = cur.indexOfFirst { keyOf(it) == k }; val to = list.indexOfFirst { keyOf(it) == k }
            buzz(dropFx)
            val start = offset
            scope.launch {
                val a = Animatable(start)
                a.animateTo(0f, spring(stiffness = 900f)) { offset = value }
                if (dragKey == k) { dragKey = null; offset = 0f }
            }
            if (from >= 0 && to >= 0 && from != to) move(from, to)
        }
    }) {
        for (it in list) {
            val k = key(it)
            key(k) {
                val dragging = dragKey == k
                // 把手只负责标记「按在 ≡ 上」（Initial 阶段先于列表的手势看到按下），手势本身在列表上处理
                val handle = Modifier.pointerInput(k) {
                    awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial); handleDown = k }
                }
                Box(Modifier.onSizeChanged { s -> heights[k] = s.height }
                    .zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { if (dragging) { translationY = offset; scaleX = 1.02f; scaleY = 1.02f; alpha = 0.92f } }) {
                    row(it, handle, dragging)
                }
            }
        }
    }
}
