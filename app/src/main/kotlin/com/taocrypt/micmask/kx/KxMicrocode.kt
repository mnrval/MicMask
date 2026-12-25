package com.taocrypt.micmask.kx

/**
 * kX 插件微码（寄存器表 + 指令表），来自 assets/kxfx/microcode.txt（tools/kx/gen_microcode.py 从 kX Project 源码提取，
 * kxproject/kx-audio-driver，GPL-2 或更高，随本项目以 GPL-3.0 发布；各条目版权见文件内 P 行）。
 */
class KxReg(val name: String, val num: Int, val type: Int, val p: Int) {
    val kind get() = type and KxConst.GPR_MASK
    val tramRead get() = type and KxConst.TRAM_READ != 0
    val tramWrite get() = type and KxConst.TRAM_WRITE != 0
}

class KxMicrocode(
    val guid: String, val name: String, val itram: Int, val xtram: Int, val source: String, val copyright: String,
    val regs: List<KxReg>, val code: List<IntArray>,
) {
    fun reg(num: Int) = regs.firstOrNull { it.num == num }
    val inputs get() = regs.filter { it.kind == KxConst.GPR_INPUT }
    val outputs get() = regs.filter { it.kind == KxConst.GPR_OUTPUT }
    val controls get() = regs.filter { it.kind == KxConst.GPR_CONTROL }
}

object KxConst {
    const val GPR_STATIC = 0x1; const val GPR_TEMP = 0x3; const val GPR_CONTROL = 0x4; const val GPR_CONST = 0x5
    const val GPR_INPUT = 0x7; const val GPR_OUTPUT = 0x8; const val GPR_ITRAM = 0x9; const val GPR_XTRAM = 0xa; const val GPR_TRAMA = 0xb
    const val GPR_MASK = 0xf; const val TRAM_READ = 0x20; const val TRAM_WRITE = 0x40

    const val MACS = 0; const val MACS1 = 1; const val MACW = 2; const val MACW1 = 3; const val MACINTS = 4; const val MACINTW = 5
    const val ACC3 = 6; const val MACMV = 7; const val ANDXOR = 8; const val TSTNEG = 9; const val LIMIT = 10; const val LIMIT1 = 11
    const val LOG = 12; const val EXP = 13; const val INTERP = 14; const val SKIP = 15

    /** 硬件常量 0x2040.. 的值（10k1 / 10k2 逻辑编号相同） */
    val CONST_VALUES = intArrayOf(0x0, 0x1, 0x2, 0x3, 0x4, 0x8, 0x10, 0x20, 0x100, 0x10000, 0x80000, 0x10000000, 0x20000000, 0x40000000,
        0x80000000.toInt(), 0x7fffffff, 0xffffffff.toInt(), 0xfffffffe.toInt(), 0xc0000000.toInt(), 0x4f1bbcdc, 0x5a7ef9db, 0x00100000)
    const val C_BASE = 0x2040
    const val C_0 = 0x2040; const val C_1 = 0x2041; const val C_2 = 0x2042; const val C_3 = 0x2043; const val C_4 = 0x2044
    const val C_8 = 0x2045; const val C_10 = 0x2046; const val C_20 = 0x2047; const val C_100 = 0x2048
    const val C_20000000 = 0x204c; const val C_40000000 = 0x204d; const val C_80000000 = 0x204e; const val C_7FFFFFFF = 0x204f
    const val C_1F = 0x206b
    const val ACCUM = 0x2056; const val CCR = 0x2057; const val NOISE1 = 0x2058; const val NOISE2 = 0x2059; const val IRQREG = 0x205a; const val DBAC = 0x205b
    fun KX_IN(i: Int) = 0x2200 + i
    fun KX_OUT(i: Int) = 0x2300 + i
    fun KX_FX(i: Int) = 0x2400 + i
    fun KX_FX2(i: Int) = 0x2500 + i

    /** double → DSP 字（kX plgmath.h 的 _dbl_to_dspword：x·(2^31-0.5)-0.25 后按 round-half-even 取整） */
    fun dbl(x: Double): Int {
        val y = x * 2147483647.5 - 0.25
        // C 里加 1.5·2^52 再取低 32 位 = 舍入到最近（偶数）后取模 2^32
        val r = Math.rint(y)
        return if (r.isNaN()) 0 else r.toLong().toInt()
    }
    fun dBtoG(x: Double) = Math.exp(0.1151292546498 * x)
    fun cBtoG(x: Double) = Math.exp(0.01151292546498 * x)
    /** plgmath.h itodspr_scl */
    fun itodsprScl(scl: Int, v: Int): Int = (v.toDouble() * (0x7fffffff.toDouble() / scl)).toLong().toInt()
}

object KxMicrocodeLib {
    @Volatile private var cache: Map<String, KxMicrocode>? = null

    fun parse(text: String): Map<String, KxMicrocode> {
        val out = LinkedHashMap<String, KxMicrocode>()
        var head: List<String>? = null
        var regs = ArrayList<KxReg>(); var code = ArrayList<IntArray>()
        fun flush() {
            val h = head ?: return
            out[h[0].lowercase()] = KxMicrocode(h[0].lowercase(), h[1], h[2].toInt(), h[3].toInt(), h[4], h.getOrElse(5) { "" }, regs, code)
            regs = ArrayList(); code = ArrayList(); head = null
        }
        for (raw in text.lineSequence()) {
            val l = raw.trimEnd()
            if (l.length < 2 || l[0] == '#') continue
            when (l[0]) {
                'P' -> { flush(); head = l.substring(2).split('|') }
                'I' -> { val f = l.substring(2).split('|'); regs += KxReg(f[0], f[1].toLong(16).toInt(), f[2].toInt(16), f[3].toLong(16).toInt()) }
                'C' -> { val f = l.substring(2).split(' '); code += IntArray(5) { f[it].toLong(16).toInt() } }
            }
        }
        flush()
        return out
    }

    fun load(open: () -> java.io.InputStream): Map<String, KxMicrocode> {
        cache?.let { return it }
        val m = open().use { parse(it.readBytes().toString(Charsets.UTF_8)) }
        cache = m
        return m
    }
    fun get(guid: String): KxMicrocode? = cache?.get(guid.lowercase())
}
