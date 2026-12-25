package com.taocrypt.micmask.inject

import org.json.JSONObject

/**
 * 可选 JamesDSP 引擎（libjamesdsp，James Fung，GPL-2.0 按「任一版本」随本项目以 GPL-3.0 发布；源码与许可见 app/src/main/cpp/jamesdsp/）。
 * 原生库是单独的 libmicmask_jdsp.so；加载失败时 [available] = false，声卡其余部分照常。
 * 单声道进：复制成立体声处理后取左声道。必须在同一个音频线程上调用（见 [JdspStage]）。
 */
class JamesDsp(sr: Int, block: Int = 480) {
    companion object {
        val available: Boolean by lazy { runCatching { System.loadLibrary("micmask_jdsp"); true }.getOrDefault(false) }
        @JvmStatic private external fun nCreate(sr: Int, block: Int): Long
        @JvmStatic private external fun nFree(h: Long)
        @JvmStatic private external fun nProcess(h: Long, buf: FloatArray, n: Int)
        @JvmStatic private external fun nReverb(h: Long, on: Boolean, preset: Int)
        @JvmStatic private external fun nBass(h: Long, on: Boolean, maxGain: Float)
        @JvmStatic private external fun nTube(h: Long, on: Boolean, db: Float)
        @JvmStatic private external fun nLimiter(h: Long, th: Float, rel: Float)
        @JvmStatic private external fun nPostGain(h: Long, db: Float)
        @JvmStatic private external fun nLiveprog(h: Long, on: Boolean, code: String?): Int
    }
    private var h = if (available) runCatching { nCreate(sr, block) }.getOrDefault(0L) else 0L
    val ok get() = h != 0L
    fun process(x: FloatArray, n: Int) { if (h != 0L) nProcess(h, x, n) }
    fun reverb(on: Boolean, preset: Int) { if (h != 0L) nReverb(h, on, preset) }
    fun bass(on: Boolean, maxGain: Float) { if (h != 0L) nBass(h, on, maxGain) }
    fun tube(on: Boolean, db: Float) { if (h != 0L) nTube(h, on, db) }
    fun limiter(thDb: Float, relMs: Float) { if (h != 0L) nLimiter(h, thDb, relMs) }
    fun postGain(db: Float) { if (h != 0L) nPostGain(h, db) }
    /** >0 成功；<=0 为 libjamesdsp 的错误码（脚本语法错等） */
    fun liveprog(on: Boolean, code: String?): Int = if (h != 0L) nLiveprog(h, on, code) else -100
    fun release() { if (h != 0L) { nFree(h); h = 0L } }
}

/**
 * JamesDSP 的设置（只用于虚拟声卡）。reverbPreset 为 libjamesdsp 的 progenitor 预设编号（0..）；
 * bassGain 为动态低音最大增益 dB；tubeDb 为电子管驱动 dB（-3..12）；limTh dBFS、limRel ms；post 输出增益 dB；live 为 EEL2 脚本文本。
 */
data class JdspCfg(
    val on: Boolean = false,
    val reverbOn: Boolean = false, val reverbPreset: Int = 0,
    val bassOn: Boolean = false, val bassGain: Float = 6f,
    val tubeOn: Boolean = false, val tubeDb: Float = 2f,
    val limTh: Float = -0.1f, val limRel: Float = 60f, val post: Float = 0f,
    val liveOn: Boolean = false, val liveName: String = "", val live: String = "",
) {
    fun toJson(): String = JSONObject().put("on", on).put("rv", reverbOn).put("rp", reverbPreset).put("bo", bassOn).put("bg", bassGain.toDouble())
        .put("to", tubeOn).put("td", tubeDb.toDouble()).put("lt", limTh.toDouble()).put("lr", limRel.toDouble()).put("pg", post.toDouble())
        .put("lo", liveOn).put("ln", liveName).put("lp", live).toString()
    companion object {
        const val MAGIC = 0x4A445350   // "JDSP"
        /** libjamesdsp progenitor 混响预设名（与 reverb.c 的 sf_reverb_preset 枚举顺序一致，界面用 tr() 显示） */
        val REVERB_PRESETS = listOf("默认", "小厅 1", "小厅 2", "中厅 1", "中厅 2", "大厅 1", "大厅 2", "小房间 1", "小房间 2", "中房间 1", "中房间 2",
            "大房间 1", "大房间 2", "中等早期反射 1", "中等早期反射 2", "明亮板式", "低沉板式", "长混响 1", "长混响 2")
        fun fromJson(s: String?): JdspCfg = runCatching {
            val o = JSONObject(s ?: return JdspCfg())
            JdspCfg(o.optBoolean("on"), o.optBoolean("rv"), o.optInt("rp"), o.optBoolean("bo"), o.optDouble("bg", 6.0).toFloat(),
                o.optBoolean("to"), o.optDouble("td", 2.0).toFloat(), o.optDouble("lt", -0.1).toFloat(), o.optDouble("lr", 60.0).toFloat(),
                o.optDouble("pg", 0.0).toFloat(), o.optBoolean("lo"), o.optString("ln"), o.optString("lp"))
        }.getOrDefault(JdspCfg())
    }
    fun write(d: android.os.Parcel) {
        d.writeInt(MAGIC); d.writeInt(if (on) 1 else 0); d.writeInt(if (reverbOn) 1 else 0); d.writeInt(reverbPreset)
        d.writeInt(if (bassOn) 1 else 0); d.writeFloat(bassGain); d.writeInt(if (tubeOn) 1 else 0); d.writeFloat(tubeDb)
        d.writeFloat(limTh); d.writeFloat(limRel); d.writeFloat(post); d.writeInt(if (liveOn) 1 else 0); d.writeString(live)
    }
}

fun readJdspCfg(d: android.os.Parcel): JdspCfg? {
    if (d.dataAvail() < 4) return null
    val pos = d.dataPosition()
    if (d.readInt() != JdspCfg.MAGIC) { d.setDataPosition(pos); return null }
    return runCatching {
        JdspCfg(d.readInt() != 0, d.readInt() != 0, d.readInt(), d.readInt() != 0, d.readFloat(), d.readInt() != 0, d.readFloat(),
            d.readFloat(), d.readFloat(), d.readFloat(), d.readInt() != 0, "", d.readString().orEmpty())
    }.getOrNull()
}

/**
 * 注入线程上的 JamesDSP 一级（feat/soundcard-dsp test4 重写）。
 *
 * - 设置：Binder 线程 [set] 把最新一份放进原子引用，音频线程下一块开头取走（最新覆盖旧值，不加锁）。
 * - 轻参数（混响开关 / 预设、动态低音、电子管、限幅、输出增益）：音频线程在下一块开头对当前实例直接下发（libjamesdsp 这几项只改结构体里的系数，不分配）。
 * - 重变化（打开 / 关闭、liveprog 脚本变化）：后台线程「jdsp-build」新建一个实例、配好全部参数并编译脚本（加载原生库也在这里），
 *   做好后放进 [ready]；音频线程下一块开头原子换上，旧实例与新实例交叉淡化一块后交回后台线程释放。音频线程从不 nCreate / nFree / 编译脚本。
 *   （libjamesdsp 的全局内存计数不是线程安全的，创建与释放都只在后台线程上做。）
 * - 超时自动旁路：处理计时，连续超预算 → 跳过（[guard]），用户在界面重新打开 JamesDSP 卡时清零恢复。
 */
class JdspStage(private val sr: Int, private val block: Int = 480) {
    private class Built(val j: JamesDsp?, val cfg: JdspCfg)
    private val cfgBox = java.util.concurrent.atomic.AtomicReference<JdspCfg?>(null)
    private val ready = java.util.concurrent.atomic.AtomicReference<Built?>(null)
    private val buildReq = java.util.concurrent.atomic.AtomicReference<JdspCfg?>(null)
    private val retire = java.util.concurrent.atomic.AtomicReferenceArray<JamesDsp?>(4)
    @Volatile private var worker: Thread? = null
    // 写方（set，已互斥）
    private var lastSet: JdspCfg? = null
    // 音频线程
    private var cur = JdspCfg()
    private var inst: JamesDsp? = null
    private var applied = JdspCfg()
    private var fading: JamesDsp? = null
    private var retireLater: JamesDsp? = null
    private var fadeBuf = FloatArray(block)
    /** 超时自动旁路看门狗 */
    val guard = OverrunGuard.card("JamesDSP")
    /** 最近一次 liveprog 编译结果（>0 成功）；未编译 0 */
    @Volatile var liveResult = 0; private set
    /** 后台已建好实例的次数（测试 / 日志用） */
    @Volatile var builds = 0; private set

    @Synchronized fun set(c: JdspCfg) {
        val last = lastSet
        if (c.on && last?.on != true) guard.rearm()
        val heavy = last == null || c.on != last.on || (c.on && (c.liveOn != last.liveOn || c.live != last.live))
        cfgBox.set(c)
        if (heavy && (c.on || last?.on == true)) { buildReq.set(c); wake() }
        lastSet = c
    }

    private fun wake() {
        val w = worker ?: synchronized(this) {
            worker ?: Thread({ workLoop() }, "jdsp-build").also { it.isDaemon = true; worker = it; it.start() }
        }
        java.util.concurrent.locks.LockSupport.unpark(w)
    }

    private fun workLoop() {
        while (true) {
            for (i in 0 until retire.length()) retire.getAndSet(i, null)?.let { runCatching { it.release() } }
            val c = buildReq.getAndSet(null)
            if (c == null) { java.util.concurrent.locks.LockSupport.parkNanos(200_000_000L); continue }
            val j = if (c.on && JamesDsp.available) runCatching { JamesDsp(sr, block) }.getOrNull()?.takeIf { it.ok } else null
            if (j != null) {
                j.reverb(c.reverbOn, c.reverbPreset); j.bass(c.bassOn, c.bassGain); j.tube(c.tubeOn, c.tubeDb)
                j.limiter(c.limTh, c.limRel); j.postGain(c.post)
                liveResult = if (c.liveOn && c.live.isNotBlank()) j.liveprog(true, c.live) else 0
                builds++
            } else if (!c.on) liveResult = 0
            ready.getAndSet(Built(j, c))?.j?.let { runCatching { it.release() } }   // 上一份音频线程还没取走，直接丢
        }
    }

    private fun toRetire(j: JamesDsp) {
        for (i in 0 until retire.length()) if (retire.compareAndSet(i, null, j)) { worker?.let { java.util.concurrent.locks.LockSupport.unpark(it) }; return }
        retireLater = j   // 槽满（极少）：下一块再交
    }

    /** 音频线程：原地处理一块 */
    fun process(x: FloatArray, n: Int) {
        retireLater?.let { retireLater = null; toRetire(it) }
        guard.rearmIfAsked()
        cfgBox.getAndSet(null)?.let { cur = it }
        ready.getAndSet(null)?.let { b ->
            val old = inst
            inst = b.j; applied = b.cfg
            if (old != null) { if (b.j != null && fading == null) fading = old else toRetire(old) }
        }
        val j = inst
        if (j != null && applied !== cur) { light(j, applied, cur); applied = cur }
        if (!cur.on || j == null || guard.bypassed) { fading?.let { fading = null; toRetire(it) }; return }
        val t0 = System.nanoTime()
        val f = fading
        if (f != null) {
            fading = null
            if (fadeBuf.size < n) fadeBuf = FloatArray(n)
            System.arraycopy(x, 0, fadeBuf, 0, n)
            f.process(fadeBuf, n); j.process(x, n)
            for (i in 0 until n) { val w = (i + 0.5f) / n; x[i] = fadeBuf[i] * (1f - w) + x[i] * w }
            toRetire(f)
        } else j.process(x, n)
        guard.feed(System.nanoTime() - t0, n * 1_000_000_000L / sr)
    }

    private fun light(j: JamesDsp, a: JdspCfg, c: JdspCfg) {
        if (a.reverbOn != c.reverbOn || a.reverbPreset != c.reverbPreset) j.reverb(c.reverbOn, c.reverbPreset)
        if (a.bassOn != c.bassOn || a.bassGain != c.bassGain) j.bass(c.bassOn, c.bassGain)
        if (a.tubeOn != c.tubeOn || a.tubeDb != c.tubeDb) j.tube(c.tubeOn, c.tubeDb)
        if (a.limTh != c.limTh || a.limRel != c.limRel) j.limiter(c.limTh, c.limRel)
        if (a.post != c.post) j.postGain(c.post)
    }

    /** 当前被自动旁路的位 */
    fun autoOffBits(): Int = if (guard.bypassed) OverrunGuard.BIT_JDSP else 0

    /** 关掉并在后台释放（不在音频线程调用时也安全：只是请求关闭） */
    fun release() = set((lastSet ?: JdspCfg()).copy(on = false))
}
