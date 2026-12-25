package com.taocrypt.micmask.kx

import org.json.JSONArray
import org.json.JSONObject

/**
 * 「kX 机架」：一份导入的 .kx 变成的插件图 + 参数状态。
 * 状态：OK 已支持（微码 + 参数换算都已移植）；APPROX 近似（运行微码但参数换算缺失 / 按推断实现 / 硬件相关项不适用）；SKIP 跳过（找不到微码，按直通旁路）。
 */
class KxSlot(
    val pgm: Int, val guid: String, val instName: String, val def: KxPluginDef?, val mc: KxMicrocode,
    val params: IntArray, var mode: Int, val status: Int, val note: String, val conns: Map<Int, KxSrc>,
    /** 导入时的原始参数副本（「恢复导入值」用）；旧存档没有副本时取载入时的当前值 */
    val orig: IntArray = params.copyOf(),
) {
    /**
     * 「恢复插件默认值」的目标：kX 源码里该插件的默认参数（已移植插件的 [KxP.def]；无换算类插件 = 微码 control 寄存器初值）。
     * 没有可靠来源时为 null（跳过的插件、参数换算未移植的、版本不符按直通的）。参数比定义多出的尾部保持导入值。
     */
    val defaults: IntArray? get() {
        val d = def ?: return null
        if (status == KxRack.SKIP || d is KxDefaultsOnly || note == KxRack.VARIANT_NOTE || d.params.isEmpty()) return null
        return IntArray(params.size) { k -> if (k < d.params.size) d.params[k].def else orig.getOrElse(k) { params[k] } }
    }
    fun isImported() = params.contentEquals(orig)
    fun isDefault() = defaults?.contentEquals(params) ?: false
    val name get() = def?.kxName?.takeIf { it.isNotBlank() } ?: mc.name.ifBlank { guid.take(8) }
    val paramDefs: List<KxP> get() = def?.params ?: emptyList()
    /** 按当前参数算出的实例状态 */
    fun state(): KxInst {
        val i = KxInst(pgm, mc)
        i.conns.putAll(conns)
        if (guid == KxPlugins.FXBUS) for (c in i.code.indices) i.code[c] = intArrayOf(0, 0x2040, 0x2040, 0x2040, 0x2040)
        runCatching { def?.apply(i, params) }
        i.mode = mode
        return i
    }
}

class KxRack(var name: String, val slots: List<KxSlot>, var outSel: Int = 0) {
    /** 旧存档没有导入副本：「恢复导入值」恢复的是首次载入本版时的值（界面会说明） */
    var legacyOrig = false
    companion object {
        const val OK = 0; const val APPROX = 1; const val SKIP = 2
        const val SKIP_NOTE = "未找到该插件的源码，已按直通旁路"
        const val VARIANT_NOTE = "该插件与已知版本的输入不符（连了微码里没有的输入），参数布局无法确认，已按直通旁路"

        /** 从 .kx 文档建机架（lib = 微码表） */
        fun fromDoc(name: String, doc: KxDoc, lib: Map<String, KxMicrocode>): KxRack {
            val pgms = doc.ordered
            // 每个插件被引用到的输出寄存器（给找不到微码的插件造直通用）
            val usedOut = HashMap<Int, MutableSet<Int>>()
            for (p in pgms) for (s in p.conns.values) if (s.pgm >= 0) usedOut.getOrPut(s.pgm) { sortedSetOf() } += s.num
            val slots = pgms.map { p ->
                val def = KxPlugins.def(p.guid, lib)
                val mc = def?.microcode(lib)
                val mode0 = when { p.flag and 4 != 0 -> 1; p.flag and 2 == 0 -> 2; else -> 0 }
                if (def == null || mc == null) {
                    val ins = p.conns.keys.filter { it in 0x4000..0x7fff }.sorted()
                    val outs = (usedOut[p.id] ?: emptySet<Int>()).filter { it >= 0x8000 }.sorted()
                    val regs = ins.map { KxReg("in", it, KxConst.GPR_INPUT, 0) } + outs.map { KxReg("out", it, KxConst.GPR_OUTPUT, 0) }
                    val m = KxMicrocode(p.guid, "", 0, 0, "", "", regs, emptyList())
                    KxSlot(p.id, p.guid, p.name, null, m, p.params, 1, SKIP, SKIP_NOTE, p.conns)
                } else if (p.conns.keys.any { it in 0x4000..0x7fff } && p.conns.keys.filter { it in 0x4000..0x7fff }.any { k -> mc.inputs.none { it.num == k } }) {
                    // 同 GUID 的另一个版本（例：用户包里 16 输入、84 参数的 MX6，库里是 12 输入、38 参数）：按库里的参数布局换算会把推子全读成 0 → 整条链静音。
                    // 参数含义无法确认，按直通旁路（输入 j → 输出 j），状态记为近似。
                    val pv = IntArray(maxOf(p.params.size, def.params.size)) { k -> if (k < p.params.size) p.params[k] else def.params[k].def }
                    KxSlot(p.id, p.guid, p.name, def, mc, pv, if (mode0 == 2) 2 else 1, APPROX, VARIANT_NOTE, p.conns)
                } else {
                    val approx = def.approx || (def is KxGeneric && false)
                    val pv = IntArray(maxOf(p.params.size, def.params.size)) { k -> if (k < p.params.size) p.params[k] else def.params[k].def }
                    KxSlot(p.id, p.guid, p.name, def, mc, pv, mode0, if (approx) APPROX else OK, def.note, p.conns)
                }
            }
            return KxRack(name, slots)
        }

        /**
         * 存档 → 机架：导入副本 [origs]（v2 存档每个插件带 p0）；旧存档（[legacy]，v1）没有副本 → 用当前值兼作导入值（界面提示）
         */
        fun restore(name: String, pgms: List<KxPgm>, origs: Map<Int, IntArray>, legacy: Boolean, lib: Map<String, KxMicrocode>): KxRack {
            val r0 = fromDoc(name, KxDoc("", pgms, pgms.map { it.id }), lib)
            val r = if (origs.isEmpty()) r0 else KxRack(r0.name, r0.slots.map { sl ->
                val p0 = origs[sl.pgm]?.let { x -> IntArray(sl.params.size) { k -> x.getOrElse(k) { sl.params[k] } } } ?: sl.params.copyOf()
                KxSlot(sl.pgm, sl.guid, sl.instName, sl.def, sl.mc, sl.params, sl.mode, sl.status, sl.note, sl.conns, p0)
            })
            r.legacyOrig = legacy
            return r
        }

        fun fromJson(s: String, lib: Map<String, KxMicrocode>): KxRack? = runCatching {
            val o = JSONObject(s)
            val a = o.getJSONArray("pgms")
            val origs = HashMap<Int, IntArray>()
            val pgms = (0 until a.length()).map { k ->
                val e = a.getJSONObject(k)
                val ps = e.getJSONArray("p"); val cs = e.getJSONArray("c")
                val conns = HashMap<Int, KxSrc>()
                for (j in 0 until cs.length()) { val c = cs.getJSONArray(j); conns[c.getInt(0)] = KxSrc(c.getInt(1), c.getInt(2)) }
                e.optJSONArray("p0")?.let { p0 -> origs[e.getInt("id")] = IntArray(p0.length()) { p0.getInt(it) } }
                KxPgm(e.getInt("id"), e.getString("g"), e.optString("n"), e.getInt("f"), IntArray(ps.length()) { ps.getInt(it) }, conns)
            }
            restore(o.optString("name"), pgms, origs, o.optInt("v", 1) < 2, lib).also { it.outSel = o.optInt("out") }
        }.getOrNull()
    }

    fun slot(pgm: Int) = slots.firstOrNull { it.pgm == pgm }

    fun compile(): KxCompiled = KxCompiler.compile(slots.map { it.state() }, outSel)

    fun toJson(): String {
        val a = JSONArray()
        for (s in slots) {
            val c = JSONArray(); s.conns.forEach { (k, v) -> c.put(JSONArray().put(k).put(v.pgm).put(v.num)) }
            val ps = JSONArray(); s.params.forEach { ps.put(it) }
            val p0 = JSONArray(); s.orig.forEach { p0.put(it) }
            val flag = when (s.mode) { 1 -> 7; 2 -> 1; else -> 3 }
            a.put(JSONObject().put("id", s.pgm).put("g", s.guid).put("n", s.instName).put("f", if (s.status == SKIP) 3 else flag).put("p", ps).put("p0", p0).put("c", c))
        }
        return JSONObject().put("v", if (legacyOrig) 1 else 2).put("name", name).put("out", outSel).put("pgms", a).toString()
    }

    /** 统计：已支持 / 近似 / 跳过 */
    fun counts(): IntArray { val c = IntArray(3); slots.forEach { c[it.status]++ }; return c }
}

/** 运行中的机架：持有编译结果与每个插件的上一次状态，参数变化 → 引擎命令 */
class KxLive(val rack: KxRack) {
    val compiled: KxCompiled = rack.compile()
    private val last = rack.slots.map { it.state() }.toMutableList()

    /** 改一个参数，返回要下发的命令（空 = 没变化） */
    fun setParam(pgm: Int, idx: Int, v: Int): IntArray {
        val si = rack.slots.indexOfFirst { it.pgm == pgm }; if (si < 0) return IntArray(0)
        val s = rack.slots[si]; if (idx !in s.params.indices) return IntArray(0)
        s.params[idx] = v
        return refresh(si)
    }
    fun setMode(pgm: Int, mode: Int): IntArray {
        val si = rack.slots.indexOfFirst { it.pgm == pgm }; if (si < 0) return IntArray(0)
        val s = rack.slots[si]; if (s.status == KxRack.SKIP) return IntArray(0)
        s.mode = mode
        return refresh(si)
    }
    /** 一个插件整组参数换成 [v]（只改有变化的寄存器 / 指令，走同一个差分），返回命令 */
    fun setParams(pgm: Int, v: IntArray): IntArray {
        val si = rack.slots.indexOfFirst { it.pgm == pgm }; if (si < 0) return IntArray(0)
        val s = rack.slots[si]
        for (k in s.params.indices) if (k < v.size) s.params[k] = v[k]
        return refresh(si)
    }
    /** 恢复导入值：[pgm] = null 时整套（每个插件各自差分，拼成一串命令） */
    fun restoreImported(pgm: Int? = null): IntArray = restore(pgm) { it.orig }
    /** 恢复插件默认值（没有默认值来源的插件不动） */
    fun restoreDefaults(pgm: Int? = null): IntArray = restore(pgm) { it.defaults }
    private fun restore(pgm: Int?, target: (KxSlot) -> IntArray?): IntArray {
        val out = ArrayList<Int>()
        for (s in rack.slots) { if (pgm != null && s.pgm != pgm) continue; val t = target(s) ?: continue; setParams(s.pgm, t).forEach { out += it } }
        return out.toIntArray()
    }
    private fun refresh(si: Int): IntArray {
        val n = rack.slots[si].state()
        val pi = compiled.progIndex(rack.slots[si].pgm)
        val d = compiled.diff(pi, last[si], n)
        last[si] = n
        return d
    }
}
