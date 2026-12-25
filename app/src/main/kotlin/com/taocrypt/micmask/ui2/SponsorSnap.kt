package com.taocrypt.micmask.ui2

/**
 * 赞赏墙名单的取数顺序（12-24：后台 Cloudflare 额度用完后赞赏墙会空，加 GitHub 快照兜底）。纯逻辑，不碰网络和 org.json，单测见 SponsorSnapTest。
 *
 * 1. 后台接口（实时）；
 * 2. GitHub 上的快照：sponsors/wall.json（sponsors.yml 每天北京 08:05 从后台拉一次，含贡献者和档位），
 *    raw 直连不通时走检查更新同一套镜像（Updater.fetchGhBest）；再不行试旧的爱发电名单 sponsors/sponsors.json（没有贡献者）；
 * 3. 本机上次成功拿到的名单。
 * 快照比本机缓存还旧时（比如晚上后台挂了，本机缓存是下午实时拿的）用本机缓存。
 */
internal enum class WallSrc { LIVE, SNAPSHOT, CACHE }

/** [asOf] = 这份名单对应的时间（Unix 秒）：实时为当前时间，快照为生成时间，缓存为存入时记下的时间；0 = 不知道 */
internal data class WallPick(val text: String, val src: WallSrc, val asOf: Long)

internal object SponsorSnap {
    private val GENERATED = Regex("\"generated\"\\s*:\\s*(\\d{1,13})")
    private val UPDATED = Regex("\"updated\"\\s*:\\s*(\\d{1,13})")

    /**
     * 名单里的时间戳（秒）：快照 wall.json 取 generated，旧名单 sponsors.json 取 updated；都没有为 0。毫秒值自动换成秒。
     * 名单条目里没有这两个键，所以直接按文本找第一个，不用解析整份 JSON。
     */
    fun stampOf(text: String): Long {
        val v = (GENERATED.find(text) ?: UPDATED.find(text))?.groupValues?.get(1)?.toLongOrNull() ?: return 0L
        return if (v > 100_000_000_000L) v / 1000 else v
    }

    /**
     * 按顺序取名单：[live] → [snapshots]（依次，第一个合格的）→ [cache]（文本, 时间）。[valid] 判断内容能不能用；
     * 某一步抛异常当作失败继续往下。快照比缓存旧时返回缓存。全都没有返回 null。
     */
    suspend fun load(
        live: suspend () -> String?,
        snapshots: List<suspend () -> String?>,
        cache: () -> Pair<String, Long>?,
        valid: (String) -> Boolean,
        now: Long,
    ): WallPick? {
        attempt(live, valid)?.let { return WallPick(it, WallSrc.LIVE, now) }
        val cached = runCatching { cache() }.getOrNull()?.takeIf { valid(it.first) }?.let { WallPick(it.first, WallSrc.CACHE, it.second) }
        for (s in snapshots) {
            val t = attempt(s, valid) ?: continue
            val snap = WallPick(t, WallSrc.SNAPSHOT, stampOf(t))
            return if (cached != null && cached.asOf > snap.asOf) cached else snap
        }
        return cached
    }

    private suspend fun attempt(f: suspend () -> String?, valid: (String) -> Boolean): String? =
        try { f()?.takeIf { it.isNotBlank() && valid(it) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    /** 名单要不要写进本机缓存：实时和快照写（时间取 [WallPick.asOf]），缓存本身不重写 */
    fun shouldStore(p: WallPick) = p.src != WallSrc.CACHE
}
