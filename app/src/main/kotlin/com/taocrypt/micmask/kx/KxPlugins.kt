package com.taocrypt.micmask.kx

import com.taocrypt.micmask.kx.KxConst.C_0
import com.taocrypt.micmask.kx.KxConst.KX_FX
import com.taocrypt.micmask.kx.KxConst.KX_IN
import com.taocrypt.micmask.kx.KxConst.KX_OUT
import com.taocrypt.micmask.kx.KxConst.cBtoG
import com.taocrypt.micmask.kx.KxConst.dBtoG
import com.taocrypt.micmask.kx.KxConst.dbl
import com.taocrypt.micmask.kx.KxConst.itodsprScl
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** 插件参数描述（界面用 tr(name) 显示；unit：dB / ms / Hz / % / cB / 空） */
class KxP(val name: String, val min: Int, val max: Int, val def: Int, val unit: String = "", val step: Int = 1, val scale: Double = 1.0)

/**
 * 一个 kX 插件的移植：参数语义 + set_param 的寄存器换算（按 kX Project 源码 C++ 逻辑逐行移植，出处见各段注释）。
 * [apply] 从微码初值出发，按参数下标顺序执行一遍（等价 kX 的 set_all_params），结果写在 [KxInst] 上。
 */
abstract class KxPluginDef(val guid: String, val kxName: String) {
    open val params: List<KxP> = emptyList()
    /** 0 已支持；1 近似（说明在 [note]） */
    open val approx: Boolean = false
    open val note: String = ""
    abstract fun apply(i: KxInst, p: IntArray)
    open fun microcode(lib: Map<String, KxMicrocode>): KxMicrocode? = lib[guid]
    protected fun IntArray.at(k: Int) = getOrElse(k) { params.getOrNull(k)?.def ?: 0 }
}

/** 没有 C++ 换算类的插件：kX 的 iKXPlugin 默认实现 —— 第 N 个参数就是第 N 个 control 寄存器的原值（0..0x7fffffff） */
class KxGeneric(guid: String, mc: KxMicrocode) : KxPluginDef(guid, mc.name) {
    private val ctl = mc.controls
    override val params = ctl.map { KxP(it.name, 0, 0x7fffffff, it.p, "lvl") }
    override fun apply(i: KxInst, p: IntArray) { ctl.forEachIndexed { k, r -> if (k < p.size) i.setReg(r.num, p[k]) } }
}

/** 有 C++ 换算类但尚未移植：照微码初值运行（参数不生效） */
class KxDefaultsOnly(guid: String, name: String, override val note: String) : KxPluginDef(guid, name) {
    override val approx = true
    override fun apply(i: KxInst, p: IntArray) {}
}

object KxPlugins {
    private fun gpr(i: KxInst, n: Int, v: Int) = i.setReg(n, v)
    private fun intPart(x: Double) = x.toInt()   // C 的 static_cast<int>（向零截断）

    // ———— kxfxlib/src.cpp：源选择 ————
    val src = object : KxPluginDef("6e302861-0df9-4b21-b91a-6631220da97d", "Src") {
        override val params = listOf(KxP("输入源", 0, 27, 0))
        override fun apply(i: KxInst, p: IntArray) {
            val v = p.at(0)
            val (x, y) = when {
                v in 0..5 -> KX_IN(0) to KxConst.C_20000000          // AC97（话筒/线路…）
                v in 6..11 -> KX_IN((v - 5) * 2) to KxConst.C_20000000
                v in 12..27 -> KX_FX((v - 12) * 2) to KxConst.C_7FFFFFFF
                else -> return
            }
            i.instrX(0, x); i.instrX(1, x + 1); i.instrY(0, y); i.instrY(1, y)
        }
    }

    // ———— kxfx_ufx gainx.cpp ————
    val gainx = object : KxPluginDef("e063bf42-054c-4485-b11d-68bca792aea8", "GainX") {
        override val params = listOf(KxP("增益", -120, 120, 0, "gx"))
        override fun apply(i: KxInst, p: IntArray) {
            val value = p.at(0)
            var s = 0x2041; val x: Int
            if (value == -120) x = 0 else {
                var g = value.toDouble()
                if (g < -31) g = (g / 31) * abs(g)
                else if (g > 95) { g -= 120; s = 0x2044 } else if (g > 60) { g -= 95; s = 0x2043 } else if (g > 0) { g -= 60; s = 0x2042 }
                x = dbl(-cBtoG(g))
            }
            gpr(i, 0x8002, x); i.instrY(1, s); i.instrY(3, s)
        }
    }

    // ———— kxfx_ufx timbre.cpp ————
    val timbre = object : KxPluginDef("80100004-0adf-11d6-bfbc-d4f706e10c52", "Timbre") {
        override val params = listOf(KxP("低音", -100, 100, 0), KxP("高音", -100, 100, 0))
        override fun apply(i: KxInst, p: IntArray) {
            val bf = 150.0; val tf = 6800.0; val fn = 24000.0
            run { val v = p.at(0); var f1 = bf; var f2 = bf * 10.0.pow(abs(v) / 200.0); if (v < 0) { f1 = f2; f2 = bf }
                gpr(i, 0x8006, dbl(-exp(-Math.PI * f2 / fn))); gpr(i, 0x8005, dbl(-exp(-Math.PI * f1 / fn))) }
            run { val v = p.at(1); var f1 = tf; var f2 = tf / 10.0.pow(abs(v) / 200.0); if (v < 0) { f1 = f2; f2 = tf }
                var b0 = -1.0; var b1 = exp(-Math.PI * f2 / fn); val a1 = -exp(-Math.PI * f1 / fn)
                val n = (1 + a1) / ((-1 + b1) * 4); b0 *= n; b1 *= n
                gpr(i, 0x8003, dbl(b0)); gpr(i, 0x8004, dbl(b1)); gpr(i, 0x8002, dbl(a1)) }
        }
    }

    /** amp.cpp / stmix.cpp 的整数 + 小数增益拆分 */
    private fun hqGain(i: KxInst, cb: Int, ri: Int, rf: Int) {
        val db = cb / 10.0
        val x = dBtoG(db)
        if (db >= 0) { var g1 = intPart(x); g1 -= intPart(g1 * 0.0234375); gpr(i, ri, g1); gpr(i, rf, dbl(x - g1)) }
        else { gpr(i, ri, 0); gpr(i, rf, dbl(x)) }
    }
    val amp = object : KxPluginDef("d7e58d27-eb7f-4cde-84fc-a4a238fc1025", "gainHQ") {
        override val params = listOf(KxP("联动", 0, 1, 1), KxP("左声道", -600, 600, 0, "cB"), KxP("右声道", -600, 600, 0, "cB"))
        override fun apply(i: KxInst, p: IntArray) { hqGain(i, p.at(1), 0x8002, 0x8003); hqGain(i, p.at(2), 0x8004, 0x8005) }
    }
    val stmix = object : KxPluginDef("34131ae6-3e2d-416f-acd9-7d1bf4e77860", "Stereo Mix + Gain") {
        override val params = listOf(KxP("增益 1", -960, 240, 0, "cB"), KxP("增益 2", -960, 240, 0, "cB"))
        override fun apply(i: KxInst, p: IntArray) { hqGain(i, p.at(0), 0x8002, 0x8004); hqGain(i, p.at(1), 0x8003, 0x8005) }
    }

    // ———— kxfxlib/k1lt.cpp：输出路由 ————
    val k1lt = object : KxPluginDef("fc2acf07-5b4b-4c80-a157-1e6fd59909b6", "k1lt") {
        override val params = listOf(KxP("DOO", 0, 1, 0)) + (1..7).map { KxP("输出 ${it * 2 - 1}/${it * 2}", 0, 6, it - 1) }
        override fun apply(i: KxInst, p: IntArray) {
            val doo = p.at(0) != 0
            for (n in 1..7) {
                val v = p.at(n); val off = (n - 1) * 2
                var macs = false
                val (zl, y) = when {
                    v < 4 -> KX_OUT(v * 2) to KxConst.C_4
                    v == 4 -> { macs = true; 0x8000 to KxConst.C_7FFFFFFF }
                    v == 5 -> KX_OUT(0x11) to KxConst.C_4
                    else -> KX_OUT(0xA) to KxConst.C_4
                }
                i.instrR(off, zl); i.instrR(off + 1, zl + 1); i.instrY(off, y); i.instrY(off + 1, y)
                val op = if (macs) (if (doo) KxConst.MACS else KxConst.MACS1) else KxConst.MACINTS
                i.instrOp(off, op); i.instrOp(off + 1, op)
            }
        }
    }

    // ———— kxfx_adc：AC97 采集（声卡硬件增益/录音源在手机上不适用） ————
    val ac97 = object : KxPluginDef("9a35a629-3467-4fbe-bab9-99fa62fc2a73", "AC97") {
        override val approx = true
        override val note = "声卡硬件增益与录音源选择不适用，话筒电平以本页话筒推子为准"
        override fun apply(i: KxInst, p: IntArray) {}
    }

    // ———— APS Compressor / Expander（kxfx_pack apscomp.cpp / apsexp.cpp / *_plus / *sc） ————
    private class Aps(guid: String, name: String, val att: Int, val rel: Int, val pg1: Int, val pg2: Int, val th: Int, val ratio: Int,
                      val lw: Int, val lr: Int, val rw: Int, val rrr: Int, val thOff: Double, val sc: Boolean) : KxPluginDef(guid, name) {
        override val params = listOf(KxP("启动时间", 0, 500, 10, "ms"), KxP("释放时间", 50, 3000, 200, "ms"), KxP("补偿增益", -60, 60, 0, "dB"),
            KxP("阈值", -60, 0, -20, "dB"), KxP("压缩比", 1, 100, 3), KxP("预延迟", 0, 40, 0, "ms")) + (if (sc) listOf(KxP("侧链", 0, 1, 0)) else emptyList())
        override val approx get() = false
        override fun apply(i: KxInst, p: IntArray) {
            var x = 1.0 / (p.at(0) + 0.1)
            gpr(i, att, dbl(0.9999992783202552 + x * (-0.04795182062779634 + x * (0.001135741853172241 + x * -1.508962701294095E-05))))
            x = 1.0 / p.at(1).coerceAtLeast(1)
            gpr(i, rel, dbl(0.9999999999551990 + x * (-0.04797083163562625 + x * (0.001240522577384484 + x * -0.003723766234607763))))
            x = p.at(2).toDouble()
            if (x >= 0) { x = 0.02346134384321507 + 0.9998151510352060 * exp(-x / -8.685689951326771); val g1 = intPart(x); gpr(i, pg1, g1); gpr(i, pg2, dbl(x - g1)) }
            else { x = -7.575249529383578E-07 + 0.9999997493552754 * exp(-x / -8.685892422025119); gpr(i, pg1, 0); gpr(i, pg2, dbl(x)) }
            x = p.at(3) - thOff
            gpr(i, th, dbl(1.000000000116500 + x * 0.005190512648478571))
            x = p.at(4).toDouble()
            gpr(i, ratio, dbl((-444515.6696800559 + x * 444516.3104954770) / (1.0 + x * 444516.3056633568)))
            val pd = p.at(5) / 10
            i.setTram(lr, (i.tramAddr[lw] ?: 0) + 2 + pd * 48); i.setTram(rrr, (i.tramAddr[rw] ?: 0) + 2 + pd * 48)
        }
    }
    val apscomp: KxPluginDef = Aps("441a09a2-3d0b-11d6-a4c7-8fae6d701845", "APS Compressor", 0x8003, 0x8004, 0x8005, 0x8006, 0x8008, 0x8009, 0x800f, 0x8011, 0x8013, 0x8015, 0.0, false)
    val apscompsc: KxPluginDef = Aps("a3dd55eb-490d-44da-9f8d-067fa18a1ea2", "APS Compressor+", 0x8003, 0x8004, 0x8005, 0x8006, 0x8008, 0x8009, 0x800f, 0x8011, 0x8013, 0x8015, 0.0, true)
    val apsexp: KxPluginDef = Aps("141a09a2-3d0b-11d6-a4c7-8fae6d701847", "APS Expander", 0x8004, 0x8005, 0x8009, 0x800a, 0x8006, 0x8007, 0x800e, 0x8010, 0x8012, 0x8014, 16.0, false)
    val apsexpplus: KxPluginDef = Aps("141a09a2-3d0b-11d6-a4c7-8fae6d701846", "APS Expander +", 0x8004, 0x8005, 0x8009, 0x800a, 0x8006, 0x8007, 0x800e, 0x8010, 0x8012, 0x8014, 16.0, true)

    // ———— kxfx_pack EQ_Highpass.cpp ————
    val eqHighpass = object : KxPluginDef("b9c879c8-e95e-4463-a470-41348f475d59", "EQ Highpass") {
        override val params = listOf(KxP("频率", 20, 19980, 10000, "pos"), KxP("Q 值", 1, 2000, 120, "q"))
        override fun apply(i: KxInst, p: IntArray) {
            var f = p.at(0).toDouble(); val bw = p.at(1) / 100.0
            f = (20 * exp((ln(20000.0 / 20.0) / (20000 - 20)) * f)).toInt().toDouble()
            val om = 2 * Math.PI * (f / 48000.0); val sn = sin(om); val cs = cos(om); val al = sn / (2 * bw)
            val scal = 2.0 * (1 + al)
            gpr(i, 0x8002, dbl(((1 + cs) / 2) / scal)); gpr(i, 0x8003, dbl((-1 * (1 + cs)) / scal)); gpr(i, 0x8004, dbl(((1 + cs) / 2) / scal))
            gpr(i, 0x8005, dbl((-2 * cs) / (scal * -1))); gpr(i, 0x8006, dbl((1 - al) / (scal * -1)))
        }
    }

    // ———— kxfx_pack gain.cpp ————
    val gain = object : KxPluginDef("79b68b0b-cd7e-4856-ba97-31189a6ae8e9", "gain") {
        override val params = listOf(KxP("增益", 1, 0x7fffffff, 0x20000000, "x4"))
        override fun apply(i: KxInst, p: IntArray) {
            val v = p.at(0).toLong() and 0xffffffffL
            gpr(i, 0x8002, (v / 0x20000000L).toInt()); gpr(i, 0x8003, ((v and 0x1fffffffL) * 4).toInt())
        }
    }

    // ———— kxfx_pack NoiseGate2Ts.cpp ————
    val gate2ts = object : KxPluginDef("7065d870-c198-4304-84ae-d9aecdbd857b", "Noise Gate 2Ts") {
        override val params = listOf(KxP("保持", 0, 1000, 0), KxP("开启阈值", 0, 1000, 0), KxP("关闭阈值", 0, 1000, 0), KxP("释放", 0, 1000, 0), KxP("启动", 0, 1000, 0))
        private fun lv(db: Double) = (0x7fffffff * dBtoG(db)).toLong().toInt()
        override fun apply(i: KxInst, p: IntArray) {
            gpr(i, 0x8002, lv(-p.at(0) / 1000.0 * 80))
            gpr(i, 0x8003, lv(-p.at(1) / 1000.0 * 80))
            val v = p.at(1).toDouble(); val d = p.at(2).toDouble()
            gpr(i, 0x8004, lv(-(d + v - d * v / 1000.0) / 1000.0 * 80))
            gpr(i, 0x8005, lv(-p.at(3) / 1000.0 * 80))
            gpr(i, 0x8006, lv(-p.at(4) / 1000.0 * 80))
        }
    }

    // ———— kxfx_efx_reverb rev.cpp（EFX ReverbStation） ————
    val efxReverb = object : KxPluginDef("4b430233-0573-4ea4-8dff-a196ad09f906", "EFX ReverbStation") {
        override val params = listOf("输入电平", "早反射电平", "混响电平", "干声电平", "带宽", "预延迟", "衰减时间", "扩散", "阻尼", "输出电平",
            "抽头 1", "抽头 2", "抽头 3", "抽头 4", "抽头 5", "抽头 6").map { KxP(it, 0, 60, 30) } + listOf(KxP("预延迟 ×10", 0, 1, 0), KxP("衰减 ×10", 0, 1, 0))
        private fun cg(len: Double, t: Double) = 10.0.pow((-60 * (len / 48000)) / t / 25)
        private val lensB = doubleArrayOf(563.0, 701.0, 1503.0, 2107.0, 4047.0, 2723.0, 3477.0, 327.0, 999.0, 1491.0, 2113.0, 4017.0, 2871.0, 3501.0)
        override fun apply(i: KxInst, p: IntArray) {
            fun lv(n: Int, v: Int) = gpr(i, n, dbl(v / 60.0))
            lv(0x8002, p.at(0)); lv(0x801b, p.at(1)); lv(0x801c, p.at(2)); lv(0x801d, p.at(3))
            run { var x = (p.at(4) * 333).toDouble(); x = (20 * exp((ln(20000.0 / 20) / (20000 - 20)) * x)).toInt().toDouble()
                x = cos(6.283185307179586 * (x / 48000)); x = 2 - x - sqrt((x - 2).pow(2) - 1); gpr(i, 0x8018, dbl(x)) }
            gpr(i, 0x8019, dbl(p.at(7) / 85.0)); lv(0x801a, p.at(8))
            for (k in 0 until 6) lv(0x802a + k, p.at(10 + k))
            run { val x = (p.at(9) * 5).toDouble(); var iv = (x / 100).toInt(); if (iv > 2) iv = 2; gpr(i, 0x8030, iv)
                if (x < 100) gpr(i, 0x8031, dbl(x / 100)) else if (x > 100 && x < 200) gpr(i, 0x8031, dbl((x - 100) / 100)) else if (x > 200) gpr(i, 0x8031, dbl((x - 200) / 100)) }
            // 预延迟（set_all 顺序里 LED_PRE_X10 最后生效）
            var v = (p.at(5) / 1.7142857).toInt(); if (v < 1) v = 1
            val m = if (p.at(16) != 0) 480 else 48
            i.setTram(0x80b9, (i.tramAddr[0x80b7] ?: 0) + v * m); i.setTram(0x80bd, (i.tramAddr[0x80bb] ?: 0) + v * m)
            // 衰减：原插件 set_all 时 LED_DECAY_X10 在 DECAY 之后，最终用的是第二组长度
            val t = if (p.at(17) != 0) p.at(6).toDouble() else p.at(6) / 10.0
            for (k in 0 until 14) gpr(i, 0x8032 + k, dbl(cg(lensB[k], t)))
        }
    }

    // ———— kxfx_ufx rev2.cpp（Reverb R） ————
    val rev2 = object : KxPluginDef("80100009-0adf-11d6-bfbc-d4f706e10c52", "Reverb R") {
        override val params = listOf(KxP("旁路", 0, 1, 0), KxP("静音", 0, 1, 0), KxP("干声开", 0, 1, 0), KxP("干声衰减", 0, 99, 3), KxP("湿声开", 0, 1, 1),
            KxP("湿声衰减", 0, 99, 31), KxP("早反射开", 0, 1, 1), KxP("混响开", 0, 1, 1), KxP("早反射/混响", 0, 100, 68), KxP("保留", 0, 0, 0), KxP("保留", 0, 0, 0),
            KxP("算法", 0, 2, 1), KxP("保留", 0, 0, 0), KxP("方位", -20, 20, -20), KxP("预延迟", 20, 200, 20, "ms"), KxP("衰减", 14, 100, 63), KxP("扩散", 0, 100, 75),
            KxP("早反射高切", 0, 5, 3), KxP("早反射高切频率", 0, 40, 22), KxP("早反射低切", 0, 5, 0), KxP("低切频率", 0, 40, 25), KxP("混响低切", 0, 5, 3),
            KxP("混响高切", 0, 30, 30), KxP("混响高切频率", 0, 40, 33), KxP("高频衰减比", 0, 20, 18), KxP("高频衰减频率", 0, 40, 0))
        private val cpool = intArrayOf(0x2040, 0x204b, 0x204c, 0x204d, 0x2053, 0x2054, 0x801d, 0x801e, 0x801f, 0x8020)
        private fun f(v: Double) = (v * 0x7fffffff).toInt()
        private val times = arrayOf(
            arrayOf(intArrayOf(0x293, 0xaf9, 0x153b, 0x1acc, 0x2b96, 0x37ab), intArrayOf(0x34c, 0xb1c, 0x1514, 0x2234, 0x275d, 0x388e)),
            arrayOf(intArrayOf(0x3fd, 0xba7, 0x1795, 0x1889, 0x1acc, 0x388e), intArrayOf(0x38f, 0xc90, 0x1917, 0x1a0d, 0x2234, 0x3643)),
            arrayOf(intArrayOf(0x122, 0x6c2, 0x1031, 0x1d5c, 0x211d, 0x367b), intArrayOf(0x14f, 0x7f0, 0x1283, 0x2063, 0x30f9, 0x388e)))
        private val taps = arrayOf(
            arrayOf(intArrayOf(-7, 8, 9, -7, -1, -1, 1), intArrayOf(-6, 2, 9, -1, 1, 7, -1)),
            arrayOf(intArrayOf(-1, 2, 9, -7, 2, -7, 6), intArrayOf(-1, 2, 3, -2, 8, -2, -6)),
            arrayOf(intArrayOf(6, 1, 7, -1, 2, -2, 3), intArrayOf(6, 1, 7, -1, 2, -2, 3)))
        private val uc = arrayOf(doubleArrayOf(0.08, 0.20, 0.32, 0.40), doubleArrayOf(0.08, 0.20, 0.32, 0.40), doubleArrayOf(0.06, 0.20, 0.32, 0.40))
        private val phases = intArrayOf(0x7, 0x7, 0xd)
        private val iTaps = arrayOf(intArrayOf(24, 27, 30, 33, 36, 37, 40), intArrayOf(64, 67, 70, 73, 76, 77, 80))
        private val iFb = intArrayOf(0x13, 0x12, 0x3b, 0x3a)
        private val locutks = intArrayOf(0x2040, 0x204c, 0x204d, 0x2053, 0x2054, 0x204f)
        private val hicutks = intArrayOf(0x2040, 0x204b, 0x204c, 0x204d, 0x2054, 0x204f)
        override fun apply(i: KxInst, p: IntArray) {
            val P = IntArray(26) { p.at(it) }
            // bypass
            val l0 = P[0] and 1
            val bp = arrayOf(intArrayOf(0x2056, 0x8009, 0x8024, 0x804a, 0x2056, 0x800a, 0x8024, 0x804e), intArrayOf(0x2040, 0x4000, 0x2040, 0x2040, 0x2040, 0x4001, 0x2040, 0x2040))[l0]
            i.instrA(84, bp[0]); i.instrX(84, bp[1]); i.instrA(85, bp[2]); i.instrX(85, bp[3]); i.instrA(88, bp[4]); i.instrX(88, bp[5]); i.instrA(89, bp[6]); i.instrX(89, bp[7])
            // dry
            var l = 0
            if (P[3] < 99 && P[2] != 0 && P[1] == 0) { l = P[3]; l = -((l * l) shr 4); l = dbl(cBtoG(l.toDouble())) }
            gpr(i, 0x8008, l)
            // wet
            var e = 0; var r = 0
            if (P[4] != 0 && P[1] == 0) {
                var w = P[5]; w = -((w * w) shr 4); val d = (1.0 / (2.25 - 1.0)) * cBtoG(w.toDouble())
                if (P[6] != 0) { var ff = (100 - P[8]) * 0.01; ff = (2.25 - ff) * ff; e = dbl(ff * d) }
                if (P[7] != 0) { var ff = P[8] * 0.01; ff = (2.25 - ff) * ff; r = dbl(ff * d) }
            }
            gpr(i, 0x8006, e); gpr(i, 0x8007, r)
            // algorithm
            val a = Math.floorMod(P[11], 3)
            for (k in 0 until 4) gpr(i, cpool[6 + k], f(uc[a][k]))
            for (j in 0..1) for (k in 0 until 7) { var b = taps[a][j][k]; var op = 0; if (b < 0) { b = -b; op = 1 }; i.instrOp(iTaps[j][k], op); i.instrY(iTaps[j][k], cpool[b]) }
            for (ch in 0..1) {
                val base = if (ch == 1) 0x8068 else 0x8050
                val wa = i.tramAddr[base] ?: 0
                for (j in 0 until 6) {
                    var x = 2 + (j shl 2); val b = times[a][ch][j]
                    i.setTram(base + x, wa + b)
                    if (j < 5) { x += 2; i.setTram(base + x, wa + b + 1) }
                }
            }
            var ph = phases[a]; for (k in 0 until 4) { i.instrOp(iFb[k], ph and 1); ph = ph shr 1 }
            // predelay / azimuth
            run {
                var pl = P[14]; var rr = abs(P[13]); var ee: Int
                if (pl + rr > 200) { pl = 200; ee = 200 - (rr shl 1) } else if (pl - rr < 1) { ee = 1; pl = 1 + (rr shl 1) } else { ee = pl - rr; pl += rr }
                if (P[13] < 0) { rr = ee; ee = pl; pl = rr }
                i.setTram(0x8082, (i.tramAddr[0x8080] ?: 0) + pl * 48); i.setTram(0x8086, (i.tramAddr[0x8084] ?: 0) + ee * 48)
            }
            // decay / diffuse
            run {
                var d = P[16] * (100 - P[15]) * .00011627
                var ff = (P[15] - 14).toDouble(); ff = ff + 10.0 - 10.0 * d; ff = sqrt(ff) * 3.919
                gpr(i, 0x8004, dbl(ff * .01))
                var q = P[15] * .01; q *= q
                d = (P[16] * (.5 - q * .1)) + 10.0
                gpr(i, 0x8005, dbl(d * .01))
            }
            fun hifreq(v: Int, k: Double, o: Int) = dbl(exp(-Math.PI * (2.0.pow((v + o) / k) / 24000)))
            gpr(i, 0x8019, hifreq(P[18], 10.6363, 106))          // EARLY_HIFREQ → R_HICUTEF
            gpr(i, 0x8011, hifreq(P[25], 10.6363, 106))          // DECAY_HIFREQ → R_HIDECF
            gpr(i, 0x8015, hifreq(P[23], 16.1192, 177))          // REV_HIFREQ
            val elc = locutks[P[19].coerceIn(0, 5)]; i.instrX(0x04, elc); i.instrX(0x2c, elc)
            val ehc = hicutks[(5 - P[17]).coerceIn(0, 5)]; i.instrX(0x0d, ehc); i.instrX(0x35, ehc)
            val rlc = locutks[P[21].coerceIn(0, 5)]; i.instrX(0x11, rlc); i.instrX(0x39, rlc)
            gpr(i, 0x8016, if (P[22] > 24) 0x7fffffff else dbl(1.0 - cBtoG(P[22] * -5.0)))
            if (P[20] >= 4) gpr(i, 0x801c, dbl(exp(-Math.PI * (2.0.pow((P[20] + 40) / 8.075187) / 24000))))
            else { gpr(i, 0x801c, 0x7fffffff); gpr(i, 0x801a, 0); gpr(i, 0x801b, 0) }
            gpr(i, 0x8012, if (P[24] > 24) 0x7fffffff else dbl((20L - P[24]) * .05))
        }
    }

    // ———— kxfx_pack mx6.cpp ————
    private fun mx6apply(i: KxInst, vol: (Int) -> Int, sendA: (Int) -> Int, sendB: (Int) -> Int, ena: (Int) -> Boolean, rec: (Int) -> Boolean, main: (Int) -> Boolean, mon: Boolean, sel: Boolean) {
        for (c in 0 until 6) {
            gpr(i, 0x8008 + c, if (ena(c)) vol(c) else 0)
            gpr(i, 0x800e + c * 2, sendA(c)); gpr(i, 0x800f + c * 2, sendB(c))
            val ym = if (main(c)) 0x204f else 0x2040; val yr = if (rec(c)) 0x204f else 0x2040
            i.instrY(c * 5 + 1, ym); i.instrY(34 + c * 5 + 1, ym)
            i.instrY(c * 5 + 2, yr); i.instrY(34 + c * 5 + 2, yr)
        }
        val ym = if (mon) 0x204f else 0x2040
        for (k in intArrayOf(30, 31, 64, 65)) i.instrX(k, ym)
        val a = if (sel) 0x801e else 0x801f; i.instrA(32, a); i.instrA(66, a)
    }
    val mx6 = object : KxPluginDef("1175058b-a0df-4960-bdfb-0d4d2b3fd750", "MX6") {
        override val params = (1..6).map { KxP("输入 $it 电平", 0, 100, 0, "%") } + (1..6).flatMap { listOf(KxP("输入 $it 发送 A", 0, 100, 0, "%"), KxP("输入 $it 发送 B", 0, 100, 0, "%")) } +
            (1..6).map { KxP("输入 $it 开", 0, 1, 0) } + (1..6).map { KxP("输入 $it 录音", 0, 1, 0) } + (1..6).map { KxP("输入 $it 主输出", 0, 1, 0) } +
            listOf(KxP("录音监听", 0, 1, 0), KxP("电平表选择", 0, 1, 0))
        override fun apply(i: KxInst, p: IntArray) = mx6apply(i, { itodsprScl(100, p.at(it)) }, { itodsprScl(100, p.at(6 + it * 2)) }, { itodsprScl(100, p.at(7 + it * 2)) },
            { p.at(18 + it) != 0 }, { p.at(24 + it) != 0 }, { p.at(30 + it) != 0 }, p.at(36) != 0, p.at(37) != 0)
    }

    /**
     * GUID f02fc662（与 kX 的 k2lt 同 GUID、64 个参数）：用户效果包里常见的第三方 6 路调音台，没有源码。
     * 按参数结构推断为 MX6 的变体：p0..p5 输入推子（0.1 dB，≤ -48 dB 视为关）、p6/p7 主输出 / 录音输出推子（0.1 dB），
     * p8..p13 发送 A、p14..p19 发送 B（0..100%），p20..p25 送主输出、p26..p31 送录音、p32..p37 通道开，p38/p39 录音监听 / 电平表，p40..p63 通道名（不使用）。
     * 用 MX6 的微码实现，主 / 录音输出末尾补一级增益。
     */
    val mixer6 = object : KxPluginDef("f02fc662-a8b0-45fa-bde5-459c23549314", "Mixer 6") {
        override val approx = true
        override val note = "第三方调音台（无源码），按参数结构推断为 6 路调音台，用 MX6 微码实现"
        override val params = (1..6).map { KxP("输入 $it 推子", -480, 0, 0, "ddB") } + listOf(KxP("主输出推子", -480, 120, 0, "ddB"), KxP("录音输出推子", -480, 120, 0, "ddB")) +
            (1..6).map { KxP("输入 $it 发送 A", 0, 100, 0, "%") } + (1..6).map { KxP("输入 $it 发送 B", 0, 100, 0, "%") } +
            (1..6).map { KxP("输入 $it 主输出", 0, 1, 1) } + (1..6).map { KxP("输入 $it 录音", 0, 1, 1) } + (1..6).map { KxP("输入 $it 开", 0, 1, 1) } +
            listOf(KxP("录音监听", 0, 1, 0), KxP("电平表选择", 0, 1, 0))
        override fun microcode(lib: Map<String, KxMicrocode>): KxMicrocode? {
            val m = lib["1175058b-a0df-4960-bdfb-0d4d2b3fd750"] ?: return null
            val regs = m.regs + listOf(KxReg("mgi", 0x8030, 1, 1), KxReg("mgf", 0x8031, 1, 0), KxReg("rgi", 0x8032, 1, 1), KxReg("rgf", 0x8033, 1, 0), KxReg("gt", 0x8034, 3, 0))
            val extra = listOf(0x8000 to (0x8030 to 0x8031), 0x8001 to (0x8030 to 0x8031), 0x8002 to (0x8032 to 0x8033), 0x8003 to (0x8032 to 0x8033)).flatMap { (o, g) ->
                listOf(intArrayOf(KxConst.MACINTS, 0x8034, 0x2040, o, g.first), intArrayOf(KxConst.MACS, o, 0x8034, o, g.second)) }
            return KxMicrocode(guid, "Mixer 6", 0, 0, m.source, m.copyright, regs, m.code + extra)
        }
        private fun db(v: Int) = if (v <= -480) 0.0 else dBtoG(v / 10.0)
        override fun apply(i: KxInst, p: IntArray) {
            mx6apply(i, { dbl(db(p.at(it)).coerceAtMost(1.0)) }, { itodsprScl(100, p.at(8 + it)) }, { itodsprScl(100, p.at(14 + it)) },
                { p.at(32 + it) != 0 }, { p.at(26 + it) != 0 }, { p.at(20 + it) != 0 }, p.at(38) != 0, p.at(39) != 0)
            fun g(v: Int, ri: Int, rf: Int) { val x = db(v).coerceAtMost(4.0); val gi = x.toInt(); gpr(i, ri, gi); gpr(i, rf, dbl(x - gi)) }
            g(p.at(6), 0x8030, 0x8031); g(p.at(7), 0x8032, 0x8033)
        }
    }

    // ———— kxfx_pack flanger.cpp ————
    val flanger = object : KxPluginDef("99651dbe-9d73-45f1-97e4-07c1a9459839", "APS Flanger") {
        override val params = listOf(KxP("湿声", 0, 100, 50, "%"), KxP("反馈", -99, 99, 0), KxP("调制深度", 0, 100, 50, "%"), KxP("调制速度", 0, 1000, 100))
        override fun apply(i: KxInst, p: IntArray) {
            gpr(i, 0x8002, itodsprScl(100, p.at(0)))
            gpr(i, 0x8004, dbl(p.at(1) / 99.0 * 0.98999))
            gpr(i, 0x8005, dbl(p.at(2) / 100.0 * 0.000092))
            gpr(i, 0x8008, dbl(p.at(3) / 1000.0 * 0.001308))
        }
    }

    // ———— kxfx_ufx eqp1 / eqp5（参数均衡），uo/umath.cpp compute_biquad ————
    private const val BELL = 0; private const val BELL2 = 1; private const val BAND_PASS = 2; private const val NOTCH = 3; private const val LO_S = 4; private const val HI_S = 5
    private const val LO_R = 6; private const val HI_R = 7; private const val LO_PASS = 8; private const val HI_PASS = 9
    private val FTYPES = intArrayOf(BELL2, LO_S, HI_S, LO_R, HI_R, LO_PASS, HI_PASS, BAND_PASS, NOTCH)
    private fun bwToQ(type: Int, v: Int): Double {
        val k = 5.0 / 127.0
        return when (type) {
            BELL, BELL2, BAND_PASS, NOTCH -> if (v > 126) 4.0 else if (v == 1) (1f / 11f).toDouble() else if (v == 0) (1f / 12f).toDouble() else (-0.044547 + 2.0.pow(v * k * 0.976765 - 2.853846)).toFloat().toDouble()
            LO_S, HI_S -> if (v < 31) 2.0 else 2.0.pow(1.5 - v * k * .5).toFloat().toDouble()
            LO_R, HI_R -> if (v > 126) .7072f.toDouble() else if (v < 31) sqrt(8f).toDouble() else (0.677505 + 2.0.pow(2.650741 - v * k * 1.545786)).toFloat().toDouble()
            LO_PASS, HI_PASS -> 2.0.pow(3.0 - v * k).toFloat().toDouble()
            else -> 1.0
        }
    }
    private fun fToHz(v: Int) = (24.0 * (240.0 / 24.0).pow((1.0 / 16384.0) * v)).toFloat().toDouble()
    /** 返回 b0 b1 b2 a1 a2（a0 归一化后） */
    fun biquad(type: Int, f0: Double, gF: Float, q: Double): DoubleArray {
        var f = f0; if (f > 23808.0) f = 23808.0
        val g = gF.toDouble()
        val w = 2.0 * Math.PI * f / 48000; var t = Math.tan(w * .5); var tt = t * t; var K = dBtoG(g)
        val L2 = 0.693147180559945
        val a = DoubleArray(3); val b = DoubleArray(3)
        fun reset() = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)
        when (type) {
            BAND_PASS -> { val S = 2 * Math.sinh(.5 * L2 * q); a[0] = 1 + t * S + tt; a[1] = 2 * (tt - 1); a[2] = 1 - t * S + tt; b[0] = t * S; b[1] = 0.0; b[2] = -t * S }
            NOTCH -> { val S = 2 * Math.sinh(.5 * L2 * q); a[0] = 1 + t * S + tt; a[1] = 2 * (tt - 1); a[2] = 1 - t * S + tt; b[0] = 1 + tt; b[1] = 2 * (tt - 1); b[2] = 1 + tt }
            LO_PASS -> { val S = sqrt(2.0) / q; a[0] = 1 + t * S + tt; a[1] = 2 * (tt - 1); a[2] = 1 - t * S + tt; b[0] = tt; b[1] = 2 * tt; b[2] = tt }
            HI_PASS -> { val S = sqrt(2.0) / q; a[0] = 1 + t * S + tt; a[1] = 2 * (tt - 1); a[2] = 1 - t * S + tt; b[0] = 1.0; b[1] = -2.0; b[2] = 1.0 }
            LO_S -> { if (gF == 0f) return reset(); val S = sqrt(2.0) / q; K = sqrt(K); val IK = 1 / K; val rK = sqrt(K); val rIK = sqrt(IK)
                a[0] = 1 + rIK * t * S + tt * IK; a[1] = 2 * (tt * IK - 1); a[2] = 1 - rIK * t * S + tt * IK; b[0] = 1 + rK * t * S + tt * K; b[1] = 2 * (tt * K - 1); b[2] = 1 - rK * t * S + tt * K }
            LO_R -> { if (gF == 0f) return reset(); K = sqrt(K); val S = q * sqrt(2.0); val X = sqrt(2 / (S - 1)); val Y = sqrt((S + 1) / (S - 1))
                val B = Y / K; val D = Y * K; a[0] = 1 + t * X + tt * B; a[1] = 2 * (tt * B - 1); a[2] = 1 - t * X + tt * B; b[0] = 1 + t * X + tt * D; b[1] = 2 * (tt * D - 1); b[2] = 1 - t * X + tt * D }
            HI_S -> { if (gF == 0f) return reset(); val S = sqrt(2.0) / q; K = sqrt(K)
                a[0] = 1 / K + sqrt(1 / K) * t * S + tt; a[1] = 2 * (tt - 1 / K); a[2] = 1 / K - sqrt(1 / K) * t * S + tt; b[0] = K + sqrt(K) * t * S + tt; b[1] = 2 * (tt - K); b[2] = K - sqrt(K) * t * S + tt }
            HI_R -> { if (gF == 0f) return reset(); t = Math.tan((Math.PI - w) * .5); tt = t * t; K = sqrt(K); val S = q * sqrt(2.0); val X = sqrt(2 / (S - 1)); val Y = sqrt((S + 1) / (S - 1))
                val B = Y / K; val D = Y * K; a[0] = 1 + t * X + tt * B; a[1] = -2 * (tt * B - 1); a[2] = 1 - t * X + tt * B; b[0] = 1 + t * X + tt * D; b[1] = -2 * (tt * D - 1); b[2] = 1 - t * X + tt * D }
            BELL2 -> { if (gF == 0f) return reset()
                val BW = q; val S = 2 * w * Math.sinh(BW * L2 * .5); val M = abs(K * K - K); val K00 = abs(K * K - 1); val L00 = abs(K - 1)
                val piSsqr = Math.PI * Math.PI * S * S; var ws = w * w - Math.PI * Math.PI; ws *= ws
                val KN = sqrt((ws + K * piSsqr) / (ws + (1 / K) * piSsqr)); val K01 = abs(K * K - KN); val K11 = abs(K * K - KN * KN); val L01 = abs(K - KN)
                val W2 = sqrt(K11 / K00) * tt; val wX = sqrt((K + KN) / (K + 1)) * tt
                val om1 = Math.tan(w * exp(-.5 * L2 * (2 + BW))); val om2 = wX / om1; val dW = om2 - om1
                val C = dW * dW * L01 - 2 * W2 * (L01 - sqrt(L00 * L01)); val D = 2 * W2 * (K01 - sqrt(K11 * K00))
                val A = sqrt((C + D) / M); val B = sqrt(K * (K * C + D) / M)
                a[0] = 1 + A + W2; a[1] = 2 * (W2 - 1); a[2] = 1 - A + W2; b[0] = KN + B + W2; b[1] = 2 * (W2 - KN); b[2] = KN - B + W2 }
            else -> return reset()
        }
        val n = 1 / a[0]
        return doubleArrayOf(b[0] * n, b[1] * n, b[2] * n, a[1] * n, a[2] * n)
    }
    /** eqpx.h eqp_transform_biquad：k[0..5]、l */
    private fun eqpK(bq: DoubleArray): Pair<DoubleArray, Boolean> {
        val k = DoubleArray(6); k[0] = bq[0]; k[1] = bq[1] / k[0]; k[2] = bq[2] / k[0]; k[4] = -bq[3]; k[5] = -bq[4]
        var l = false
        if (abs(k[1]) > 1 || abs(k[4]) > 1) { l = true; k[1] *= 0.5f; k[2] *= 0.5f; k[4] *= 0.5f; k[5] *= 0.5f }
        return k to l
    }
    private fun bandK(on: Int, type: Int, freq: Int, gain: Int, bw: Int): Pair<DoubleArray, Boolean> {
        val t = FTYPES[type.coerceIn(0, 8)]
        val bq = if (on == 0) doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0) else biquad(t, fToHz(freq), gain * .1f, bwToQ(t, bw))
        return eqpK(bq)
    }
    private fun ioGain(igain: Int, iphase: Int, k0: Double): Pair<Double, Int> {
        var G = igain.toDouble(); if (G < 0) G *= 2f
        var ib = cBtoG(G) * k0
        G = Math.ceil(abs(ib)); ib /= G
        return (if (iphase == 0) ib else -ib) to G.toInt()
    }
    private val eqBandParams = { n: Int -> listOf(KxP("频段 $n 开", 0, 1, 0), KxP("频段 $n 类型", 0, 8, 0), KxP("频段 $n 频率", 128, 49152, 16384, "eqf"),
        KxP("频段 $n 增益", -180, 180, 0, "ddB"), KxP("频段 $n 带宽", 0, 127, 64)) }
    private val eqHead = listOf(KxP("旁路", 0, 1, 0), KxP("静音", 0, 1, 0), KxP("输入输出增益", -150, 150, 0, "cB"), KxP("反相", 0, 1, 0))

    class Eqp1(guid: String, val mono: Boolean) : KxPluginDef(guid, "EQ P1") {
        override val params = eqHead + listOf(KxP("开", 0, 1, 1), KxP("类型", 0, 8, 0), KxP("频率", 128, 49152, 16384, "eqf"), KxP("增益", -180, 180, 0, "ddB"), KxP("带宽", 0, 127, 64))
        override fun apply(i: KxInst, p: IntArray) {
            val (k, l) = bandK(1, p.at(5), p.at(6), p.at(7), p.at(8))
            gpr(i, 0x8004, dbl(k[2])); gpr(i, 0x8006, dbl(k[5])); gpr(i, 0x8003, dbl(k[1])); gpr(i, 0x8005, dbl(k[4]))
            var x = 0x2040; var y = 0x2040
            if (l && k[4] > 0.0) { x = 0x2041; y = 0x800b }
            i.instrA(4, x); i.instrA(6, y); if (!mono) { i.instrA(11, x); i.instrA(13, y) }
            i.instrY(1, if (l) 0x8007 else 0x2040); if (!mono) i.instrY(8, if (l) 0x8009 else 0x2040)
            val (ib, G) = ioGain(p.at(2), p.at(3), k[0])
            gpr(i, 0x8002, dbl(ib)); gpr(i, 0x800b, G)
            val o = p.at(0) + (p.at(1) shl 1)
            val ops = arrayOf(intArrayOf(0x8000, 0x800b), intArrayOf(0x4000, 0x2041), intArrayOf(0x8000, 0x2040), intArrayOf(0x8000, 0x2040))[o.coerceIn(0, 3)]
            i.instrX(6, ops[0]); i.instrY(6, ops[1]); if (!mono) { i.instrX(13, ops[0] + 1); i.instrY(13, ops[1]) }
        }
    }
    class Eqp5(guid: String, val mono: Boolean) : KxPluginDef(guid, "EQ P5") {
        override val params = eqHead + (1..5).flatMap { eqBandParams(it) }
        override fun apply(i: KxInst, p: IntArray) {
            var k0 = 1.0
            for (band in 0 until 5) {
                val x = band * 5
                val e = p.at(4 + x)
                val (k, l) = bandK(e, p.at(5 + x), p.at(6 + x), p.at(7 + x), p.at(8 + x))
                k0 *= k[0]
                val sh = band shl 2
                gpr(i, 0x8004 + sh, dbl(k[2])); gpr(i, 0x8006 + sh, dbl(k[5])); gpr(i, 0x8003 + sh, dbl(k[1])); gpr(i, 0x8005 + sh, dbl(k[4]))
                if (e != 0) { val z = 0x8017 + (band shl 1); i.instrX(1 + band * 5, z); if (!mono) i.instrX(28 + band * 5, z + (0x8021 - 0x8017)) }
                val a = if (l) 0x2041 else 0x2040
                i.instrA(4 + band * 5, a); if (!mono) i.instrA(31 + band * 5, a)
                if (e != 0) { val z = 0x8017 + (band shl 1); i.instrY(1 + band * 5, if (l) z else 0x2040); if (!mono) i.instrY(28 + band * 5, if (l) z + (0x8021 - 0x8017) else 0x2040) }
            }
            val (ib, G) = ioGain(p.at(2), p.at(3), k0)
            gpr(i, 0x802d, 0x00200000); gpr(i, 0x802c, dbl(ib)); gpr(i, 0x802b, G)
            val o = p.at(0) + (p.at(1) shl 1)
            val ops = arrayOf(intArrayOf(0x8000, 0x802b), intArrayOf(0x4000, 0x2041), intArrayOf(0x8000, 0x2040), intArrayOf(0x8000, 0x2040))[o.coerceIn(0, 3)]
            i.instrX(26, ops[0]); i.instrY(26, ops[1]); if (!mono) { i.instrX(53, ops[0] + 1); i.instrY(53, ops[1]) }
        }
    }

    // ———— kxfx_dynamica dynamica.cpp ————
    val dynamica = object : KxPluginDef("7c0403d2-aa58-41e8-b977-8deff222844e", "Dynamics Processor") {
        override val params = listOf(KxP("输入增益", -600, 0, 0, "cB"), KxP("输出增益", -600, 600, 0, "cB"), KxP("增益启动", 0, 1000, 476), KxP("增益释放", 0, 1000, 600),
            KxP("电平启动", 0, 1000, 140), KxP("电平释放", 0, 1000, 600), KxP("阈值 1", -1000, 0, -200, "cB"), KxP("阈值 2", -1000, 0, -1000, "cB"),
            KxP("压缩/扩展 1", 0, 1, 0), KxP("比率 1", 10, 990, 10), KxP("压缩/扩展 2", 0, 1, 0), KxP("比率 2", 10, 990, 10), KxP("压缩/扩展 3", 0, 1, 0), KxP("比率 3", 10, 990, 10),
            KxP("前瞻", 0, 40, 30), KxP("侧链", 0, 1, 0), KxP("拐点类型", 0, 2, 0))
        private fun t2v(v: Int) = exp(2.302585093 * (5.0 * v - 1000) / 1000)
        private fun t2e(v: Double) = exp(-1.0 / (48 * v))
        private fun r2v(v: Int): Double {
            val ln10 = 2.302585093
            return when {
                v <= 484 -> { var x = v / 484.0; x = exp(2 * ln10 * (x * 484 - 10) / 484); ((x + 0.05) * 10).toInt() / 10.0 }
                v >= 516 -> { var x = (1000.0 - v) / 484; x = exp(2 * ln10 * (x * 484 - 10) / 484); -((x + 0.05) * 10).toInt() / 10.0 }
                else -> 10000.0
            }
        }
        private fun db2v(v: Int) = if (v < -999) -160.0 else v / 10.0
        private fun logInterp(value: Double, res: Int): Double {
            val y = KxRefEngine.dspLog((abs(value) * 2147483647).toInt(), res, 0)
            val m = ((y.toLong() and 0x03ffffff) * 32).toDouble() / 2147483647  // 尾数部分 ×32
            val x = y / 2147483647.0
            return x + .529792754208057e-2 * m * (m - 1.0001381175098221129) * (m - 2.6332719299470813950)
        }
        override fun apply(i: KxInst, p: IntArray) {
            fun ig(v: Int, ri: Int, rf: Int) { val x = dBtoG(v / 10.0); val vi = x.toInt(); gpr(i, ri, vi); gpr(i, rf, dbl(x - vi)) }
            ig(p.at(0), 0x8002, 0x8003); ig(p.at(1), 0x8011, 0x8012)
            gpr(i, 0x8006, dbl(t2e(t2v(p.at(2))))); gpr(i, 0x8007, dbl(t2e(t2v(p.at(3)))))
            gpr(i, 0x8004, dbl(t2e(t2v(p.at(4))))); gpr(i, 0x8005, dbl(t2e(t2v(p.at(5)))))
            val th1 = logInterp(dBtoG(db2v(p.at(6))) * 0.25, 31); val th2 = logInterp(dBtoG(db2v(p.at(7))) * 0.25, 31)
            gpr(i, 0x8008, dbl(th1)); gpr(i, 0x8009, dbl(th2))
            val rat = DoubleArray(3)
            for (k in 0..2) {
                val x = r2v(p.at(9 + k * 2))
                if (p.at(8 + k * 2) == 0) { gpr(i, 0x800c + k * 2, 0); gpr(i, 0x800b + k * 2, dbl(1 / x)) } else { val vi = x.toInt(); gpr(i, 0x800c + k * 2, vi); gpr(i, 0x800b + k * 2, dbl(x - vi)) }
                rat[k] = if (p.at(8 + k * 2) == 0) 1 / x else x
            }
            val a = 0.025
            val (vm1, vm2, a1) = when (p.at(16)) {
                1 -> Triple((rat[1] - rat[0]) / 4 * a, (rat[2] - rat[1]) / 4 * a, (1 / a).toInt())
                2 -> Triple((rat[1] - rat[0]) / 4 * (a * 2), (rat[2] - rat[1]) / 4 * (a * 2), (1 / (a * 2)).toInt())
                else -> Triple(0.0, 0.0, (1 / a).toInt())
            }
            gpr(i, 0x8015, a1); gpr(i, 0x8016, dbl(vm1)); gpr(i, 0x8017, dbl(vm2))
            gpr(i, 0x800a, dbl(th1 - th1 * rat[1] + th2 * rat[1]))
            val la = p.at(14) / 10.0
            i.setTram(0x802c, ((i.tramAddr[0x802a] ?: 0) + 2 + la * 48).toInt()); i.setTram(0x8030, ((i.tramAddr[0x802e] ?: 0) + 2 + la * 48).toInt())
            if (p.at(15) != 0) {
                i.code[0] = intArrayOf(0, 0x8025, 0x2040, 0x4002, 0x204f); i.code[1] = intArrayOf(0, 0x8026, 0x2040, 0x4003, 0x204f)
                i.code[2] = intArrayOf(0, 0x802a, 0x4000, 0x2040, 0x2040); i.code[3] = intArrayOf(0, 0x802e, 0x4001, 0x2040, 0x2040)
            }
        }
    }

    // ———— kxfx_pack Pitch.cpp ————
    val pitch = object : KxPluginDef("441a09a7-3d0b-11d6-a4c7-8fae6d701845", "APS Pitch") {
        override val params = listOf(KxP("电平", 0, 100, 100, "%"), KxP("音高", -1250, 1250, 0, "ct"))
        override fun apply(i: KxInst, p: IntArray) {
            gpr(i, 0x8002, dbl(p.at(0) / 100.0))
            val x = p.at(1) / 100.0
            gpr(i, 0x8006, dbl((-3.372957086043240E-09 + x * -8.859580403504260E-05) / (1.0 + x * (-0.02887715356902830 + x * 0.0002749755844979194))))
            gpr(i, 0x8007, dbl(-4.002216357671908E-07 + x * (-5.641437909059427E-05 + x * (-1.621408704872448E-06 + x * (-3.204726841065972E-08 + x * -4.932649619664321E-10)))))
        }
    }

    // ———— kxfx_pack wavegen3.cpp ————
    val wavegen3 = object : KxPluginDef("e6580857-eb69-45a6-bb78-9ecf4f74eeb3", "Wave Generator 3.0") {
        override val params = listOf(KxP("电平", -1000, 0, -30, "cB"), KxP("频率", 0, 20000, 1000, "Hz"))
        override fun apply(i: KxInst, p: IntArray) {
            val w = 2.0 * Math.PI * p.at(1) / 48000.0
            gpr(i, 0x8008, dbl(1.0)); gpr(i, 0x8009, dbl(1.0)); gpr(i, 0x8006, dbl(cos(w))); gpr(i, 0x8007, dbl(p.at(1) / 24000.0))
            gpr(i, 0x8005, dbl(cBtoG(p.at(0).toDouble()) * 0.25))
        }
    }

    private val ported: List<KxPluginDef> = listOf(src, gainx, timbre, amp, stmix, k1lt, ac97, apscomp, apscompsc, apsexp, apsexpplus, eqHighpass, gain, gate2ts,
        efxReverb, rev2, mx6, mixer6, flanger, Eqp1("8010000d-0adf-11d6-bfbc-d4f706e10c52", false), Eqp1("8010000d-0adf-11d7-bfbc-d4f706e10c52", true),
        Eqp5("8010000f-0adf-11d6-bfbc-d4f706e10c52", false), Eqp5("8010000f-0adf-11d7-bfbc-d4f706e10c52", true), dynamica, pitch, wavegen3)
    private val byGuid = ported.associateBy { it.guid }

    /** 有 C++ 换算类、但还没逐行移植的：照微码初值运行 */
    private val defaultsOnly = mapOf(
        "82ed3514-615a-4aac-aee0-0ddaefa024e1" to "3D Sound Gen", "80100005-0adf-11d6-bfbc-d4f706e10c52" to "EQ G10",
        "441a09a0-3d0b-11d6-a4c7-8fae6d701845" to "APS AutoWah", "928f4f40-2909-44d8-88ea-570bc6a12a15" to "EQ Highshelf",
        "5cc0af29-f438-47da-86d5-ac0cdf427b72" to "EFX TubeDrive", "0fc51a60-4cdc-11d6-a4c7-bc36166a1e45" to "APS Fuzz")

    /** 特殊：FXBus 的输出就是物理 FX 总线；Info 只有显示没有指令 */
    const val DEFAULTS_NOTE = "参数换算未移植，按插件默认值运行"
    const val FXBUS = "2b8b7fa8-98b9-4f6e-81a0-400d3ba39c6f"

    fun def(guid: String, lib: Map<String, KxMicrocode>): KxPluginDef? {
        val g = guid.lowercase()
        byGuid[g]?.let { return it }
        defaultsOnly[g]?.let { return KxDefaultsOnly(g, it, DEFAULTS_NOTE) }
        val mc = lib[g] ?: return null
        return KxGeneric(g, mc)
    }
}
