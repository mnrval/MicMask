package com.taocrypt.micmask.kx

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * kX 机架的界面辅助（悬浮调音台 / 声卡页共用，纯 Kotlin，可单测）：
 * - 插件参数名翻译：参数名里的数字一律换成 {0}{1}… 再查表（"输入 3 电平" 查模板 "输入 {0} 电平"，再把 3 填回），en.json 只需一条模板；
 * - 参数值显示（按 [KxP.unit]）；
 * - 紧凑态「主参数」挑选；
 * - 机架总增益估计（用参考引擎离线跑一段测试信号，给「增益过高」提示）。
 */
object KxUi {
    private val DIGITS = Regex("\\d+")

    /** 参数名 → 翻译模板 + 数字参数（i18n_check 按同一规则收集模板） */
    fun template(name: String): Pair<String, List<String>> {
        val nums = ArrayList<String>()
        var k = 0
        val t = DIGITS.replace(name) { m -> nums += m.value; "{${k++}}" }
        return t to nums
    }

    /** 参数名显示：tr 由调用方传入（注入进程 / 单测里没有界面翻译） */
    fun label(name: String, tr: (String, Array<Any?>) -> String): String {
        val (t, n) = template(name)
        return tr(t, n.toTypedArray())
    }

    /** 参数值显示（不含参数名）。开关类（0..1）显示 开 / 关 由调用方处理 */
    fun value(p: KxP, v: Int): String = when (p.unit) {
        "dB" -> "$v dB"
        "cB" -> fmt1(v / 10.0) + " dB"
        "ddB" -> if (v <= -480) "-∞ dB" else fmt1(v / 10.0) + " dB"
        "ms" -> "$v ms"
        "Hz" -> "$v Hz"
        "%" -> "$v%"
        "ct" -> "$v ct"
        "lvl" -> fmt1((v.toLong() and 0xffffffffL) * 100.0 / 0x7fffffff) + "%"
        "x4" -> fmt1((v.toLong() and 0xffffffffL) * 4.0 / 0x7fffffff) + "×"
        "eqf" -> fmtHz(24.0 * Math.pow(10.0, v / 16384.0))
        "pos" -> fmtHz(v.toDouble())
        "q" -> fmt1(v / 100.0)
        else -> v.toString()
    }

    fun isSwitch(p: KxP) = p.min == 0 && p.max == 1

    /**
     * test13：参数数字点击直接输入——按 [KxP.unit] 把原始值换成显示单位（dB / ms / Hz / % …），返回 显示值、最小、最大、步长、单位文字。
     * 对数 / 非线性单位（eqf）按换算后的端点给范围；[fromInput] 反算回原始值并按 step 取整、钳到 min..max。
     */
    class InputSpec(val min: Float, val max: Float, val step: Float, val unit: String)
    private fun u32(v: Int) = (v.toLong() and 0xffffffffL).toDouble()
    fun toInput(p: KxP, v: Int): Float = when (p.unit) {
        "cB", "ddB" -> v / 10f
        "lvl" -> (u32(v) * 100.0 / 0x7fffffff).toFloat()
        "x4" -> (u32(v) * 4.0 / 0x7fffffff).toFloat()
        "eqf" -> (24.0 * Math.pow(10.0, v / 16384.0)).toFloat()
        "q" -> v / 100f
        else -> v.toFloat()
    }
    fun inputSpec(p: KxP): InputSpec {
        val a = toInput(p, p.min); val b = toInput(p, p.max)
        val step = when (p.unit) { "cB", "ddB" -> 0.1f * maxOf(1, p.step); "lvl", "x4", "q" -> 0.01f; "eqf" -> 1f; else -> maxOf(1, p.step).toFloat() }
        val unit = when (p.unit) { "cB", "ddB", "dB" -> "dB"; "lvl", "%" -> "%"; "x4" -> "×"; "eqf", "pos", "Hz" -> "Hz"; "ms" -> "ms"; "ct" -> "ct"; else -> "" }
        return InputSpec(minOf(a, b), maxOf(a, b), step, unit)
    }
    fun fromInput(p: KxP, x: Float): Int {
        val raw: Double = when (p.unit) {
            "cB", "ddB" -> x * 10.0
            "lvl" -> x / 100.0 * 0x7fffffff
            "x4" -> x / 4.0 * 0x7fffffff
            "eqf" -> if (x <= 0f) p.min.toDouble() else 16384.0 * log10(x / 24.0)
            "q" -> x * 100.0
            else -> x.toDouble()
        }
        val lo = p.min.toLong(); val hi = p.max.toLong()
        var v = Math.round(raw).coerceIn(minOf(lo, hi), maxOf(lo, hi))
        val step = maxOf(1, p.step).toLong()
        if (step > 1) v = lo + Math.round((v - lo).toDouble() / step) * step
        return v.coerceIn(minOf(lo, hi), maxOf(lo, hi)).toInt()
    }

    private fun fmt1(x: Double) = if (abs(x) >= 100) x.toInt().toString() else String.format(java.util.Locale.ROOT, "%.1f", x)
    private fun fmtHz(x: Double) = if (x >= 1000) String.format(java.util.Locale.ROOT, "%.2f kHz", x / 1000) else "${x.toInt()} Hz"

    /** 滑块位置 0..1 ↔ 参数值（"lvl" 等大范围参数按 long 算，避免溢出） */
    fun toPos(p: KxP, v: Int): Float {
        val span = p.max.toLong() - p.min.toLong(); if (span <= 0) return 0f
        return ((v.toLong() - p.min).toDouble() / span).toFloat().coerceIn(0f, 1f)
    }
    fun fromPos(p: KxP, f: Float): Int {
        val span = p.max.toLong() - p.min.toLong(); if (span <= 0) return p.min
        val step = maxOf(1, p.step).toLong()
        var v = p.min + Math.round(f.coerceIn(0f, 1f).toDouble() * span)
        if (step > 1) v = p.min + (v - p.min) / step * step
        return v.coerceIn(p.min.toLong(), p.max.toLong()).toInt()
    }

    /**
     * 会留「尾巴」的效果类型，按插件类型名（不是包里的实例名）+ 延迟内存判断：混响 / 回声（延迟 + 反馈）。
     * 用户包里的实例名常与插件类型无关，旁路了混响还听到一串回声时，靠这个标记找到它。
     */
    const val TAIL_NONE = 0; const val TAIL_REVERB = 1; const val TAIL_ECHO = 2
    private val REVERB = Regex("(?i)reverb|混响")
    private val ECHO = Regex("(?i)delay|echo|回声")
    fun tailKind(s: KxSlot): Int {
        if (s.status == KxRack.SKIP) return TAIL_NONE
        val n = (s.def?.kxName ?: "") + " " + s.mc.name
        val mem = s.mc.itram + s.mc.xtram
        return when {
            REVERB.containsMatchIn(n) -> TAIL_REVERB
            ECHO.containsMatchIn(n) && mem >= 4800 -> TAIL_ECHO   // ≥ 100 ms 的延迟线才算回声（短延迟是镶边 / 合唱类）
            else -> TAIL_NONE
        }
    }

    class Ref(val slot: KxSlot, val idx: Int) { val p: KxP get() = slot.paramDefs[idx] }

    private val MAIN_WORDS = listOf("输出增益", "输出电平", "主输出推子", "增益", "湿声", "混响电平", "电平", "音高", "阈值", "压缩比")

    /** 紧凑态主参数：按名字优先级从「已支持」插件里挑 n 个连续参数（开关、保留项、raw 寄存器除外） */
    fun mainParams(rack: KxRack, n: Int = 4): List<Ref> {
        val cand = ArrayList<Pair<Int, Ref>>()
        for (s in rack.slots) {
            if (s.status == KxRack.SKIP) continue
            s.paramDefs.forEachIndexed { i, p ->
                if (isSwitch(p) || p.max <= p.min || p.name == "保留" || p.unit == "lvl" || p.unit == "x4") return@forEachIndexed
                val w = MAIN_WORDS.indexOfFirst { p.name.contains(it) }
                if (w >= 0) cand += (w * 10 + if (s.status == KxRack.OK) 0 else 5) to Ref(s, i)
            }
        }
        val seen = HashSet<String>()
        return cand.sortedBy { it.first }.map { it.second }.filter { seen.add(it.slot.pgm.toString() + ":" + it.p.name) }.take(n)
    }

    /** 机架增益估计结果：dB（输出 RMS / 输入 RMS）、削波比例（|y| ≥ 0.99 的样本占比） */
    class Gain(val db: Double, val clip: Double) {
        /** 「增益过高」：估计增益 ≥ +12 dB 或削波 ≥ 1% */
        val high get() = db >= HIGH_DB || clip >= 0.01
    }
    const val HIGH_DB = 12.0

    /**
     * 离线估计：-18 dBFS RMS 的语音频段噪声（一阶低通 + 高通的白噪声，固定种子），48 kHz 跑 0.6 s，前 0.1 s 不计。
     * 只是粗估（压缩 / 门限类插件与真实人声不同），所以界面上写「估计」。
     */
    fun estimateGain(img: IntArray, seconds: Double = 0.6): Gain {
        val e = KxRefEngine(img)
        val n = (48000 * seconds).toInt(); val warm = 4800
        val blk = 480; val buf = FloatArray(blk)
        var seed = 0x2545F491; var lp = 0.0; var hpPrev = 0.0; var hpOut = 0.0
        var inSum = 0.0; var outSum = 0.0; var clip = 0; var cnt = 0
        val src = FloatArray(blk)
        var done = 0
        while (done < n) {
            for (i in 0 until blk) {
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                val w = seed / 2147483648.0
                lp += 0.25 * (w - lp)                  // ~2 kHz 低通
                hpOut = 0.995 * (hpOut + lp - hpPrev); hpPrev = lp   // ~40 Hz 高通
                src[i] = (hpOut * 0.9).toFloat()
            }
            // 归一到 -18 dBFS RMS
            var s2 = 0.0; for (i in 0 until blk) s2 += src[i] * src[i].toDouble()
            val g = if (s2 > 0) 0.1259 / sqrt(s2 / blk) else 0.0
            for (i in 0 until blk) { src[i] = (src[i] * g).toFloat(); buf[i] = src[i] }
            e.process(buf, blk)
            if (done >= warm) for (i in 0 until blk) {
                val y = buf[i].toDouble(); val x = src[i].toDouble()
                if (y.isNaN()) continue
                inSum += x * x; outSum += y * y; cnt++
                if (abs(y) >= 0.99) clip++
            }
            done += blk
        }
        if (cnt == 0 || inSum <= 0) return Gain(0.0, 0.0)
        val db = if (outSum <= 1e-20) -120.0 else 10 * log10(outSum / inSum)
        return Gain(db, clip.toDouble() / cnt)
    }
}
