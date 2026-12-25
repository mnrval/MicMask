package com.taocrypt.micmask

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager

/**
 * test12：App 内全屏编辑页（皮肤编辑器等）打开时，让本进程的悬浮窗（悬浮球、kX 调音台侧边方块）暂时隐藏且不接触摸，
 * 关掉编辑页后原样恢复。按计数：多个页面叠开时全部关掉才恢复。只在主线程回调。
 */
object OverlayShy {
    private val main = Handler(Looper.getMainLooper())
    private var depth = 0
    private val ls = LinkedHashSet<() -> Unit>()
    val hidden get() = depth > 0
    fun push() = main.post { depth++; if (depth == 1) fire() }
    fun pop() = main.post { if (depth > 0) { depth--; if (depth == 0) fire() } }
    fun listen(l: () -> Unit) { ls += l }
    fun unlisten(l: () -> Unit) { ls -= l }
    private fun fire() { for (l in ls.toList()) runCatching { l() } }

    /** 把 [root] 所在悬浮窗按当前状态隐藏 / 恢复：隐藏时 INVISIBLE + 不可触摸（窗口还在，位置不丢） */
    fun apply(wm: WindowManager, root: View?, lp: WindowManager.LayoutParams) {
        val r = root ?: return
        val nt = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        r.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        val f = if (hidden) lp.flags or nt else lp.flags and nt.inv()
        if (f != lp.flags) { lp.flags = f; if (r.isAttachedToWindow || r.parent != null) runCatching { wm.updateViewLayout(r, lp) } }
    }
}
