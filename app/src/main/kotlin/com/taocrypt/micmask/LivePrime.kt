package com.taocrypt.micmask

/**
 * 实时变声开播预缓冲（延迟高反馈 12-21，vivo iPA2556）：LiveService 以前写死 primeMs = 380，注入端取 max(请求, 引擎定档值)。
 * 冷启动时引擎回调 onConfig 会把它改成「块长 + 80」，热启动（引擎还在、不重载）不回调，于是 0.25 s 档一直按 380 ms 垫，
 * 比定档值 330 ms 多 50 ms，还让「测速配置的起播量」（livePrimeMs == tierPrimeMs 才用）失效。纯逻辑，JVM 单测。
 */
object LivePrime {
    /** 预缓冲 = 块长 + [MARGIN_MS]（与 InjectorService.onConfig 同一口径） */
    const val MARGIN_MS = 80
    /** 自动档在引擎定档前不知道块长，按标准 0.3 s 档请求（与以前的 380 ms 相同） */
    const val AUTO_MS = 380

    /** 档位设置（0 自动 / 3 高级 0.25s / 1 标准 0.3s / 2 省电 0.5s）对应的预缓冲请求 */
    fun forTier(tier: Int): Int = when (tier) {
        3 -> 250 + MARGIN_MS
        1 -> 300 + MARGIN_MS
        2 -> 500 + MARGIN_MS
        else -> AUTO_MS
    }

    /**
     * 注入端开始实时变声时用的预缓冲。传音接收：照请求（远端音频，不沿用 AI 定档）。
     * 本进程推理（rvcHere）且引擎已经定过档（tierPrimeMs > 0）：直接用定档值（热启动不会再回调 onConfig）。
     * 其余：请求与定档值取大（旧行为）。
     */
    fun start(linkRx: Boolean, rvcHere: Boolean, requestMs: Int, tierPrimeMs: Int): Int = when {
        linkRx -> requestMs
        rvcHere && tierPrimeMs > 0 -> tierPrimeMs
        else -> maxOf(requestMs, tierPrimeMs)
    }
}
