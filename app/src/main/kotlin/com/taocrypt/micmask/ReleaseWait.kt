package com.taocrypt.micmask

/** a16fix：LiveRvc.release 等执行器线程退出时的提示门限与栈顶摘要（纯逻辑，单测见 A16LiveFixTest） */
object ReleaseWait {
    /** 等这么久还没退出就记一行（只记一次） */
    const val WARN_MS = 5_000L

    /** 栈顶摘要：跳过 java.lang.Thread / 反射等无信息帧，取前 [n] 帧，用 " < " 连（左边是最内层） */
    fun top(frames: List<String>, n: Int = 5): String {
        val skip = setOf("Thread.getStackTrace", "Thread.run", "VMStack.getThreadStackTrace")
        val f = frames.filter { it !in skip }.take(n)
        return if (f.isEmpty()) "（无）" else f.joinToString(" < ")
    }
}
