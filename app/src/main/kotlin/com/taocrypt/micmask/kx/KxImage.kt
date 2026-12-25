package com.taocrypt.micmask.kx

import com.taocrypt.micmask.kx.KxConst.GPR_INPUT
import com.taocrypt.micmask.kx.KxConst.GPR_ITRAM
import com.taocrypt.micmask.kx.KxConst.GPR_TRAMA
import com.taocrypt.micmask.kx.KxConst.GPR_XTRAM

/** 输入寄存器的来源：pgm = 来源插件编号，num = 其寄存器号；pgm = -1 为物理寄存器（KX_IN / KX_FX …，num 为 kX 编号） */
data class KxSrc(val pgm: Int, val num: Int)

/**
 * 一个插件实例的可变状态：指令（op r a x y，kX 寄存器号）、寄存器值、TRAM 地址（样本）、运行方式。
 * 插件换算（[KxPlugins]）在它上面执行 set_param 等价逻辑。
 */
class KxInst(val pgm: Int, val mc: KxMicrocode) {
    val code: Array<IntArray> = Array(mc.code.size) { mc.code[it].clone() }
    val regVal = HashMap<Int, Int>()
    val tramAddr = HashMap<Int, Int>()
    /** 0 运行、1 旁路（输入直通输出）、2 静音 */
    var mode = 0
    val conns = HashMap<Int, KxSrc>()

    init { for (r in mc.regs) if (r.kind != GPR_INPUT && r.kind != GPR_TRAMA) { if (r.kind == GPR_ITRAM || r.kind == GPR_XTRAM) tramAddr[r.num] = r.p else regVal[r.num] = r.p } }

    fun copyState(): KxInst = KxInst(pgm, mc).also { o ->
        for (i in code.indices) code[i].copyInto(o.code[i]); o.regVal.clear(); o.regVal.putAll(regVal)
        o.tramAddr.clear(); o.tramAddr.putAll(tramAddr); o.mode = mode; o.conns.putAll(conns)
    }
    // —— set_param 用到的 kX 接口 ——
    fun setReg(num: Int, v: Int) { if (regVal.containsKey(num)) regVal[num] = v }
    fun getReg(num: Int): Int = regVal[num] ?: 0
    fun instrOp(i: Int, op: Int) { if (i in code.indices) code[i][0] = op }
    fun instrR(i: Int, num: Int) { if (i in code.indices) code[i][1] = num }
    fun instrA(i: Int, num: Int) { if (i in code.indices) code[i][2] = num }
    fun instrX(i: Int, num: Int) { if (i in code.indices) code[i][3] = num }
    fun instrY(i: Int, num: Int) { if (i in code.indices) code[i][4] = num }
    fun setTram(dataNum: Int, samples: Int) { if (tramAddr.containsKey(dataNum)) tramAddr[dataNum] = samples }
    /** 按名字找寄存器号（kX 的 get_dsp_register("name")） */
    fun num(name: String): Int = mc.regs.firstOrNull { it.name == name }?.num ?: -1
}

/** 编译结果：Image（交给原生 / 参考引擎）+ 槽位布局（运行时把参数变化翻成命令） */
class KxCompiled(val image: IntArray, private val insts: List<KxInst>, private val slotOf: List<Map<Int, Int>>, private val codeStart: IntArray,
                 private val glob: Map<Int, Int>, val outPair: Pair<Int, Int>, val outName: String) {
    val progCount get() = insts.size
    fun progIndex(pgm: Int) = insts.indexOfFirst { it.pgm == pgm }
    fun slot(pi: Int, num: Int, isR: Boolean): Int = KxCompiler.operand(num, slotOf[pi], glob, isR)
    fun instrCount(): Int = insts.sumOf { if (it.mode == 0) it.code.size else 0 }

    /** old → new 的差异命令（四元组），new 必须与 old 同一插件 */
    fun diff(pi: Int, old: KxInst, new: KxInst): IntArray {
        val out = ArrayList<Int>()
        val sm = slotOf[pi]
        for ((num, v) in new.regVal) if (old.regVal[num] != v) sm[num]?.let { out += listOf(KxEngineCmd.SETREG, it, v, 0) }
        for ((num, v) in new.tramAddr) if (old.tramAddr[num] != v) {
            val ai = new.mc.regs.indexOfFirst { it.num == num } + 1
            val an = new.mc.regs.getOrNull(ai)?.num ?: continue
            sm[an]?.let { out += listOf(KxEngineCmd.SETREG, it, v shl 11, 0) }
        }
        for (i in new.code.indices) for (f in 0..4) if (old.code[i][f] != new.code[i][f]) {
            val v = if (f == 0) new.code[i][0] and 0xf else slot(pi, new.code[i][f], f == 1)
            out += listOf(KxEngineCmd.PATCH, codeStart[pi] + i, f, v)
        }
        if (old.mode != new.mode) out += listOf(KxEngineCmd.MODE, pi, new.mode, 0)
        return out.toIntArray()
    }
}

object KxEngineCmd { const val SETREG = 1; const val PATCH = 2; const val MODE = 3; const val CLEAR = 4 }

object KxCompiler {
    const val MAGIC = 0x4B585231
    const val HDR = 16; const val MAX_BP = 16; const val PROG_INTS = 4 + 2 * MAX_BP
    const val S_SINK = 0; const val S_ACCUM = 1; const val S_CCR = 2; const val S_NOISE1 = 3; const val S_NOISE2 = 4; const val S_DBAC = 5; const val S_IRQ = 6; const val S_ZERO = 7; const val S_FIRST = 8

    /** 输出取自：0 自动；1 前置 KX_OUT(0/1)；2 ADC 录音 KX_OUT(0xA/0xB)；3 ASIO 录音 KX_FX2(0/1)；4 耳机 KX_OUT(6/7)；5 后置 KX_OUT(8/9) */
    val OUT_CHOICES = listOf(0x2300 to "前置输出", 0x230a to "录音通道", 0x2500 to "ASIO 录音", 0x2306 to "耳机输出", 0x2308 to "后置输出", 0x2302 to "数字输出")

    internal fun operand(num: Int, sm: Map<Int, Int>, glob: Map<Int, Int>, isR: Boolean): Int {
        sm[num]?.let { return it }
        val s = when (num) {
            KxConst.ACCUM -> S_ACCUM; KxConst.CCR -> S_CCR; KxConst.NOISE1 -> S_NOISE1; KxConst.NOISE2 -> S_NOISE2
            KxConst.DBAC -> S_DBAC; KxConst.IRQREG -> S_IRQ
            else -> glob[num] ?: S_ZERO
        }
        if (!isR) return s
        // 结果写到常量 / 未知 / 累加器 → 丢弃；物理输出、CCR 照写
        return if (s == S_CCR || (s >= S_FIRST && glob[num] != null && !isConstNum(num))) s else S_SINK
    }
    private fun isConstNum(n: Int) = n in KxConst.C_BASE until KxConst.C_BASE + KxConst.CONST_VALUES.size || n == KxConst.C_1F

    /**
     * 把按执行顺序排好的实例编成 Image。物理输入：KX_IN(0/1) = 话筒（左右同），KX_FX(0/1) = 伴奏（aux）。
     * outSel：[OUT_CHOICES] 下标 +1；0 = 自动（按 OUT_CHOICES 顺序取第一个有指令写入的那对）。
     */
    fun compile(insts: List<KxInst>, outSel: Int = 0): KxCompiled {
        val init = ArrayList<Int>(); repeat(S_FIRST) { init += 0 }
        fun alloc(v: Int): Int { init += v; return init.size - 1 }
        val glob = HashMap<Int, Int>()
        KxConst.CONST_VALUES.forEachIndexed { i, v -> glob[KxConst.C_BASE + i] = alloc(v) }
        glob[KxConst.C_1F] = alloc(0x1f)
        for (i in 0 until 16) glob[KxConst.KX_IN(i)] = alloc(0)
        for (i in 0 until 0x40) glob[KxConst.KX_OUT(i)] = alloc(0)
        for (i in 0 until 0x40) glob[KxConst.KX_FX(i)] = alloc(0)
        for (i in 0 until 0x40) glob[KxConst.KX_FX2(i)] = alloc(0)
        val slotOf = insts.map { HashMap<Int, Int>() }
        val trams = ArrayList<Int>(); val accs = ArrayList<IntArray>()
        insts.forEachIndexed { pi, inst ->
            val sm = slotOf[pi]
            val regs = inst.mc.regs
            var it = 0; var ti = -1; var tx = -1
            while (it < regs.size) {
                val r = regs[it]
                when (r.kind) {
                    GPR_INPUT -> {}
                    GPR_ITRAM, GPR_XTRAM -> {
                        val d = alloc(0); sm[r.num] = d
                        val next = regs.getOrNull(it + 1)
                        if (next != null && next.kind == GPR_TRAMA) {
                            val samples = inst.tramAddr[r.num] ?: r.p
                            val a = alloc(samples shl 11); sm[next.num] = a; it++
                            val isI = r.kind == GPR_ITRAM
                            if (isI && ti < 0) { ti = trams.size; trams += maxOf(1, inst.mc.itram) }
                            if (!isI && tx < 0) { tx = trams.size; trams += maxOf(1, inst.mc.xtram) }
                            if (r.tramRead || r.tramWrite) accs += intArrayOf(d, a, if (isI) ti else tx, if (r.tramWrite) 1 else 0)
                        }
                    }
                    GPR_TRAMA -> sm[r.num] = alloc(0)
                    else -> sm[r.num] = alloc(inst.regVal[r.num] ?: r.p)
                }
                it++
            }
        }
        // 输入寄存器：指向来源插件的寄存器槽位（同一个 GPR），未接 = 0
        insts.forEachIndexed { pi, inst ->
            for (r in inst.mc.inputs) {
                val src = inst.conns[r.num]
                val s = when {
                    src == null -> S_ZERO
                    src.pgm < 0 -> glob[src.num] ?: operand(src.num, emptyMap(), glob, false)
                    else -> { val si = insts.indexOfFirst { it.pgm == src.pgm }; if (si < 0) S_ZERO else slotOf[si][src.num] ?: S_ZERO }
                }
                slotOf[pi][r.num] = s
            }
        }
        val code = ArrayList<IntArray>(); val codeStart = IntArray(insts.size); val progs = ArrayList<IntArray>()
        insts.forEachIndexed { pi, inst ->
            codeStart[pi] = code.size
            for (c in inst.code) code += intArrayOf(c[0] and 0xf, operand(c[1], slotOf[pi], glob, true), operand(c[2], slotOf[pi], glob, false),
                operand(c[3], slotOf[pi], glob, false), operand(c[4], slotOf[pi], glob, false))
            val p = IntArray(PROG_INTS)
            p[0] = codeStart[pi]; p[1] = inst.code.size; p[2] = inst.mode
            val ins = inst.mc.inputs.map { slotOf[pi][it.num] ?: S_ZERO }; val outs = inst.mc.outputs.map { slotOf[pi][it.num]!! }
            val nbp = minOf(MAX_BP, outs.size)
            p[3] = nbp
            for (j in 0 until nbp) { p[4 + j] = ins.getOrElse(j) { S_ZERO }; p[4 + MAX_BP + j] = outs[j] }
            progs += p
        }
        // 输出选择
        val written = HashSet<Int>(); for (c in code) written += c[1]
        val chosen = if (outSel in 1..OUT_CHOICES.size) OUT_CHOICES[outSel - 1]
            else OUT_CHOICES.firstOrNull { (n, _) -> glob[n] in written || glob[n + 1] in written } ?: OUT_CHOICES[0]
        val outL = glob[chosen.first]!!; val outR = glob[chosen.first + 1]!!
        val img = ArrayList<Int>()
        img += listOf(MAGIC, init.size, code.size, progs.size, trams.size, accs.size,
            glob[KxConst.KX_IN(0)]!!, glob[KxConst.KX_IN(1)]!!, outL, outR, glob[KxConst.KX_FX(0)]!!, glob[KxConst.KX_FX(1)]!!, 0, 0, 0, 0)
        img += init
        for (c in code) img += c.toList()
        for (p in progs) img += p.toList()
        img += trams
        for (a in accs) img += a.toList()
        return KxCompiled(img.toIntArray(), insts, slotOf, codeStart, glob, outL to outR, chosen.second)
    }
}
