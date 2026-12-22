package com.taocrypt.micmask.inject

/**
 * fb1840（用户日志 nubia NX769J QQ 连发语音）：通话接管「进入通话模式后等多久才撤注入」的纯规则（不碰 Android API，JVM 单测）。
 *
 * 以前写成 `if (自开麦) 5 else if (刚录过音) 8 else 2`，QQ 被学进自开麦名单（self_open.txt）后只等 5 s，
 * 绕开了 alpha.14 加的 8 s 等待。现在几个条件同时满足时取最大值：目标刚录过音就至少等 [InjectorService.CALL_WAIT_RECENT_S] s，
 * 只满足一个条件时与以前相同。
 */
object CallWait {
    /** [sec] = 等待上限（秒）；[why] = 取值原因（只进日志，不翻译） */
    data class Need(val sec: Int, val why: String)

    /**
     * [selfOpener] = 前台目标在「会自己开麦」名单里；[recent] = 目标 10 s 内录过音（进入通话模式这一段里出现过就算）。
     * 其余参数默认取 InjectorService 的常量，单测可改。
     */
    fun need(
        selfOpener: Boolean, recent: Boolean,
        base: Int = InjectorService.CALL_WAIT_S,
        self: Int = InjectorService.CALL_WAIT_SELF_S,
        rec: Int = InjectorService.CALL_WAIT_RECENT_S,
    ): Need {
        var sec = base
        if (selfOpener) sec = maxOf(sec, self)
        if (recent) sec = maxOf(sec, rec)
        val why = when {
            selfOpener && recent -> "会自己开麦 $self s、刚录过音 $rec s，取较大值"
            selfOpener -> "前台会自己开麦"
            recent -> "目标刚录过音"
            else -> "默认"
        }
        return Need(sec, why)
    }
}
