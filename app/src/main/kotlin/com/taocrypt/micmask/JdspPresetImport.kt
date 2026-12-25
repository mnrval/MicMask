package com.taocrypt.micmask

import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.inject.JdspCfg
import kotlin.math.abs

/**
 * 导入 RootlessJamesDSP 导出的预设（.tar：内含 dsp_*.xml SharedPreferences 与可选 liveprog 脚本、metadata）。
 * 格式按 RootlessJamesDSP（GPL-3.0）的 Preset / JamesDspBaseEngine 读取逻辑核实，解析代码自写。
 * 只读我们能对上的项，其余列为「跳过」；结果逐项给出 已导入 / 近似 / 跳过。
 */
object JdspPresetImport {
    const val OK = 0; const val APPROX = 1; const val SKIP = 2
    /** label 为界面文案（中文原文，界面用 tr() 显示），note 为补充说明（同样 tr()） */
    data class Item(val label: String, val status: Int, val note: String = "")
    data class Result(val fx: FloatArray, val jdsp: JdspCfg, val items: List<Item>)

    /** 最小 tar 读取（ustar / GNU 长文件名），返回 文件名 → 内容 */
    fun readTar(b: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>(); var off = 0; var longName: String? = null
        while (off + 512 <= b.size) {
            if ((0 until 512).all { b[off + it].toInt() == 0 }) break
            fun str(o: Int, n: Int): String { var e = o; while (e < o + n && b[off + e].toInt() != 0) e++; return String(b, off + o, e - o, Charsets.UTF_8) }
            var name = str(0, 100); val prefix = if (str(257, 6).startsWith("ustar")) str(345, 155) else ""
            if (prefix.isNotEmpty()) name = "$prefix/$name"
            val size = str(124, 12).trim().ifEmpty { "0" }.toLong(8).toInt(); val type = b[off + 156].toInt().toChar()
            val dataOff = off + 512; if (size < 0 || dataOff + size > b.size) break
            val data = b.copyOfRange(dataOff, dataOff + size)
            when (type) {
                'L' -> longName = String(data, Charsets.UTF_8).trimEnd('\u0000')
                '0', '\u0000' -> { out[(longName ?: name).substringAfterLast('/')] = data; longName = null }
                else -> longName = null
            }
            off = dataOff + (size + 511) / 512 * 512
        }
        return out
    }

    /** SharedPreferences XML → 键 → 字符串值（boolean/float/int/long 的 value 属性，string 的文本） */
    fun readPrefs(xml: String): Map<String, String> {
        val m = HashMap<String, String>()
        Regex("""<(boolean|float|int|long)\s+name="([^"]+)"\s+value="([^"]*)"\s*/>""").findAll(xml).forEach { m[it.groupValues[2]] = it.groupValues[3] }
        Regex("""<string\s+name="([^"]+)"\s*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m[it.groupValues[1]] = unesc(it.groupValues[2]) }
        Regex("""<string\s+name="([^"]+)"\s*/>""").findAll(xml).forEach { m[it.groupValues[1]] = "" }
        return m
    }
    private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#10;", "\n").replace("&amp;", "&")

    fun parse(tar: ByteArray, base: FloatArray, baseJ: JdspCfg): Result {
        val files = readTar(tar)
        val prefs = HashMap<String, Map<String, String>>()
        files.forEach { (n, d) -> if (n.startsWith("dsp_") && n.endsWith(".xml")) prefs[n.removeSuffix(".xml")] = readPrefs(String(d, Charsets.UTF_8)) }
        require(prefs.isNotEmpty()) { "not a JamesDSP preset" }
        val fx = FxChain.pad(base); var j = baseJ; val items = ArrayList<Item>(); var useJ = false
        fun b(ns: String, k: String) = prefs[ns]?.get(k)?.toBooleanStrictOrNull() ?: false
        fun f(ns: String, k: String) = prefs[ns]?.get(k)?.toFloatOrNull()

        // 均衡（15 段）：eq_bands = 15 个频点;15 个增益
        if (b("dsp_equalizer", "eq_enable")) {
            val v = prefs["dsp_equalizer"]?.get("eq_bands")?.split(';')?.mapNotNull { it.trim().toFloatOrNull() }.orEmpty()
            if (v.size >= 30) {
                var approx = false
                for (k in 0 until FxChain.EQ_N) {
                    val g = v[15 + k]; if (abs(v[k] - FxChain.EQ_F[k]) > 1f || g !in -12f..12f) approx = true
                    fx[FxChain.P_EQ0 + k] = g.coerceIn(-12f, 12f)
                }
                val ft = prefs["dsp_equalizer"]?.get("eq_filter_type") ?: "0"
                items += Item("15 段均衡", if (approx || ft != "0") APPROX else OK, if (approx) "增益超出 ±12 dB 或频点不同，已就近换算" else if (ft != "0") "原为 FIR/其他滤波类型，这里用 IIR 峰值滤波近似" else "")
            } else items += Item("15 段均衡", SKIP, "数据格式不认识")
        }
        if (b("dsp_bass", "bass_enable")) { j = j.copy(bassOn = true, bassGain = f("dsp_bass", "bass_max_gain") ?: 5f); useJ = true; items += Item("动态低音", OK, "使用 JamesDSP 引擎") }
        if (b("dsp_tube", "tube_enable")) { j = j.copy(tubeOn = true, tubeDb = (f("dsp_tube", "tube_drive") ?: 2f).coerceIn(-3f, 12f)); useJ = true; items += Item("电子管", OK, "使用 JamesDSP 引擎") }
        if (b("dsp_reverb", "reverb_enable")) {
            val p = prefs["dsp_reverb"]?.get("reverb_preset")?.toIntOrNull() ?: 0
            j = j.copy(reverbOn = true, reverbPreset = p.coerceIn(0, JdspCfg.REVERB_PRESETS.size - 1)); useJ = true; items += Item("混响", OK, "使用 JamesDSP 引擎")
        }
        prefs["dsp_output_control"]?.let { o ->
            val th = o["limiter_threshold"]?.toFloatOrNull(); val rel = o["limiter_release"]?.toFloatOrNull(); val pg = o["output_postgain"]?.toFloatOrNull()
            if (th != null || rel != null) {
                var ap = false
                th?.let { fx[FxChain.P_LIM_TH] = it.coerceIn(-24f, -0.5f); if (it !in -24f..-0.5f) ap = true }
                rel?.let { fx[FxChain.P_LIM_REL] = it.coerceIn(10f, 500f); if (it !in 10f..500f) ap = true }
                j = j.copy(limTh = th ?: j.limTh, limRel = rel ?: j.limRel)
                items += Item("限幅阈值 / 释放", if (ap) APPROX else OK, if (ap) "超出本机范围，已夹到范围内" else "")
            }
            if (pg != null && pg != 0f) { fx[FxChain.P_OUT] = pg.coerceIn(-24f, 24f); items += Item("输出增益", if (pg in -24f..24f) OK else APPROX) }
        }
        if (b("dsp_liveprog", "liveprog_enable")) {
            val code = files["liveprog"]?.let { String(it, Charsets.UTF_8) }
            if (code.isNullOrBlank()) items += Item("liveprog 脚本", SKIP, "脚本文件不在包内")
            else {
                val nm = prefs["dsp_liveprog"]?.get("liveprog_file")?.substringAfterLast('/').orEmpty()
                j = j.copy(liveOn = true, live = code, liveName = nm); useJ = true; items += Item("liveprog 脚本", APPROX, "EEL2 脚本按单声道运行，部分脚本可能行为不同")
            }
        }
        listOf("dsp_compander" to "compander_enable" to "多段动态", "dsp_graphiceq" to "geq_enable" to "图示均衡（任意曲线）",
            "dsp_parametriceq" to "peq_enable" to "参数均衡", "dsp_stereowide" to "stereowide_enable" to "立体声展宽",
            "dsp_crossfeed" to "bs2b_crossfeed_enable" to "交叉馈送", "dsp_convolver" to "convolver_enable" to "卷积（脉冲响应）",
            "dsp_ddc" to "ddc_enable" to "VDC 均衡").forEach { (k, label) -> if (b(k.first, k.second)) items += Item(label, SKIP, "暂不支持") }
        if (useJ) j = j.copy(on = true)
        return Result(fx, j, items)
    }
}
