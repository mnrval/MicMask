package com.taocrypt.micmask.kx

import com.taocrypt.micmask.kx.KxCompiler.HDR
import com.taocrypt.micmask.kx.KxCompiler.MAX_BP
import com.taocrypt.micmask.kx.KxCompiler.PROG_INTS

/**
 * FX8010 解释器的 Kotlin 参考实现（与 app/src/main/cpp/kx/kx_engine.cpp 逐位一致）：JVM 单测、离线验证，
 * 以及原生库不可用时的后备。语义说明见 kx_engine.h。
 */
class KxRefEngine(img: IntArray) {
    private val nreg = img[1]; private val ncode = img[2]; private val nprog = img[3]; private val ntram = img[4]; private val nacc = img[5]
    private val micL = img[6]; private val micR = img[7]; private val outL = img[8]; private val outR = img[9]; private val auxL = img[10]; private val auxR = img[11]
    val r = IntArray(nreg)
    private val init: IntArray
    private val op = IntArray(ncode); private val rr = IntArray(ncode); private val aa = IntArray(ncode); private val xx = IntArray(ncode); private val yy = IntArray(ncode)
    private val pStart = IntArray(nprog); private val pLen = IntArray(nprog); private val pMode = IntArray(nprog); private val pNbp = IntArray(nprog)
    private val pIn = Array(nprog) { IntArray(MAX_BP) }; private val pOut = Array(nprog) { IntArray(MAX_BP) }
    private val tSize = IntArray(ntram); private val tBase = IntArray(ntram); private val tBuf: Array<IntArray>
    private val aData = IntArray(nacc); private val aAddr = IntArray(nacc); private val aTram = IntArray(nacc); private val aWrite = BooleanArray(nacc)
    private var accum = 0L; private var rng = 0x12345678; private var dbac = 0
    var instr = 0L; private set

    init {
        require(img[0] == KxCompiler.MAGIC)
        var p = HDR
        init = img.copyOfRange(p, p + nreg); init.copyInto(r); p += nreg
        for (i in 0 until ncode) { op[i] = img[p] and 0xf; rr[i] = img[p + 1]; aa[i] = img[p + 2]; xx[i] = img[p + 3]; yy[i] = img[p + 4]; p += 5 }
        for (i in 0 until nprog) {
            pStart[i] = img[p]; pLen[i] = img[p + 1]; pMode[i] = img[p + 2]; pNbp[i] = img[p + 3]
            for (j in 0 until MAX_BP) { pIn[i][j] = img[p + 4 + j]; pOut[i][j] = img[p + 4 + MAX_BP + j] }
            p += PROG_INTS
        }
        for (i in 0 until ntram) { tSize[i] = img[p + i] }
        tBuf = Array(ntram) { IntArray(tSize[it]) }
        p += ntram
        for (i in 0 until nacc) { aData[i] = img[p]; aAddr[i] = img[p + 1]; aTram[i] = img[p + 2]; aWrite[i] = img[p + 3] != 0; p += 4 }
    }

    fun push(cmds: IntArray) {
        var i = 0
        while (i + 3 < cmds.size) {
            val k = cmds[i]; val a = cmds[i + 1]; val b = cmds[i + 2]; val c = cmds[i + 3]
            when (k) {
                KxEngineCmd.SETREG -> if (a in KxCompiler.S_FIRST until nreg) r[a] = b
                KxEngineCmd.PATCH -> if (a in 0 until ncode) { if (b == 0) op[a] = c and 0xf else if (c in 0 until nreg) when (b) { 1 -> rr[a] = c; 2 -> aa[a] = c; 3 -> xx[a] = c; 4 -> yy[a] = c } }
                KxEngineCmd.MODE -> if (a in 0 until nprog) pMode[a] = b
                KxEngineCmd.CLEAR -> { tBuf.forEach { it.fill(0) }; init.copyInto(r); accum = 0 }
            }
            i += 4
        }
    }

    private fun run(g: Int) {
        val R = r; val st = pStart[g]; val len = pLen[g]
        var acc = accum
        var pc = 0
        while (pc < len) {
            val k = st + pc
            val a = aa[k]; val x = xx[k]; val y = yy[k]
            val av32 = if (a == 1) sat(acc) else R[a]
            val av = if (a == 1) acc else R[a].toLong()
            val xv = if (x == 1) sat(acc) else R[x]
            val yv = if (y == 1) sat(acc) else R[y]
            var s = false
            val res: Int
            when (op[k]) {
                0 -> { acc = av + ((xv.toLong() * yv) shr 31); res = sat(acc); s = res.toLong() != acc }
                1 -> { acc = av + ((-(xv.toLong() * yv)) shr 31); res = sat(acc); s = res.toLong() != acc }
                2 -> { acc = av + ((xv.toLong() * yv) shr 31); res = acc.toInt() }
                3 -> { acc = av + ((-(xv.toLong() * yv)) shr 31); res = acc.toInt() }
                4 -> { acc = av + xv.toLong() * yv; res = sat(acc); s = res.toLong() != acc }
                5 -> { acc = av + xv.toLong() * yv; res = acc.toInt() }
                6 -> { acc = av + xv.toLong() + yv; res = sat(acc); s = res.toLong() != acc }
                7 -> { acc += (xv.toLong() * yv) shr 31; res = av32 }
                8 -> { res = (av32 and xv) xor yv; acc = res.toLong() }
                9 -> { res = if (av32 >= yv) xv else xv.inv(); acc = res.toLong() }
                10 -> { res = if (av32 >= yv) xv else yv; acc = res.toLong() }
                11 -> { res = if (av32 < yv) xv else yv; acc = res.toLong() }
                12 -> { res = dspLog(av32, xv, yv); acc = res.toLong() }
                13 -> { res = dspExp(av32, xv, yv); acc = res.toLong() }
                14 -> { acc = av + ((xv.toLong() * (yv.toLong() - av)) shr 31); res = sat(acc); s = res.toLong() != acc }
                else -> {
                    if (rr[k] >= KxCompiler.S_FIRST) R[rr[k]] = av32
                    if (ccTest(av32, xv)) { val n = yv.toLong() and 0xffffffffL; pc = if (n >= (len - pc).toLong()) len else pc + n.toInt() }
                    pc++
                    continue
                }
            }
            R[2] = flags(res, s)
            val rd = rr[k]
            if (rd >= KxCompiler.S_FIRST) R[rd] = res else if (rd == 2) R[2] = res
            pc++
        }
        accum = acc
    }

    fun step(inL: Int, inR: Int, axL: Int = 0, axR: Int = 0): Long {
        val R = r
        R[7] = 0; R[0] = 0
        rng = rng xor (rng shl 13); rng = rng xor (rng ushr 17); rng = rng xor (rng shl 5); R[3] = rng
        rng = rng xor (rng shl 13); rng = rng xor (rng ushr 17); rng = rng xor (rng shl 5); R[4] = rng
        R[5] = dbac shl 11
        if (micL >= 8) R[micL] = inL
        if (micR >= 8) R[micR] = inR
        if (auxL >= 8) R[auxL] = axL
        if (auxR >= 8) R[auxR] = axR
        for (g in 0 until nprog) when (pMode[g]) {
            0 -> { run(g); instr += pLen[g] }
            1 -> for (j in 0 until pNbp[g]) R[pOut[g][j]] = R[pIn[g][j]]
            else -> for (j in 0 until pNbp[g]) R[pOut[g][j]] = 0
        }
        for (i in 0 until nacc) if (aWrite[i]) { val t = aTram[i]; tBuf[t][pos(t, R[aAddr[i]])] = R[aData[i]] }
        for (t in 0 until ntram) tBase[t] = if (tBase[t] == 0) tSize[t] - 1 else tBase[t] - 1
        for (i in 0 until nacc) if (!aWrite[i]) { val t = aTram[i]; R[aData[i]] = tBuf[t][pos(t, R[aAddr[i]])] }
        dbac = (dbac - 1) and 0xfffff
        return (R[outL].toLong() shl 32) or (R[outR].toLong() and 0xffffffffL)
    }

    private fun pos(t: Int, addr: Int): Int {
        var p = (((addr.toLong() and 0xffffffffL) ushr 11) % tSize[t]).toInt() + tBase[t]
        if (p >= tSize[t]) p -= tSize[t]
        return p
    }

    fun process(buf: FloatArray, n: Int) {
        for (i in 0 until n) {
            val x = f2i(buf[i])
            val o = step(x, x)
            val l = (o shr 32).toInt(); val rr2 = o.toInt()
            buf[i] = ((l.toLong() + rr2) * (1.0 / 4294967296.0)).toFloat()
        }
    }

    companion object {
        fun sat(v: Long): Int = if (v > 0x7fffffffL) 0x7fffffff else if (v < -0x80000000L) Int.MIN_VALUE else v.toInt()
        fun f2i(v: Float): Int {
            val s = v * 2147483648.0f
            if (s.isNaN()) return 0
            if (s >= 2147483647.0f) return 0x7fffffff
            if (s <= -2147483648.0f) return Int.MIN_VALUE
            return s.toInt()
        }
        private fun bitlen(v: Int) = 32 - Integer.numberOfLeadingZeros(v)
        private fun applySign(y: Int, neg: Boolean, mode: Int) = when (mode and 3) { 0 -> if (neg) -y else y; 1 -> y; 2 -> -y; else -> if (neg) y else -y }
        fun dspLog(x: Int, maxexp: Int, sign: Int): Int {
            var res = maxexp and 0x1f; if (res < 1) res = 1
            val eb = bitlen(res)
            val neg = x < 0
            val mag = if (neg) { if (x == Int.MIN_VALUE) 0x7fffffff else -x } else x
            if (mag == 0) return 0
            val lz = Integer.numberOfLeadingZeros(mag) - 1
            val y = if (lz < res) {
                val e = res - lz
                val mant = (mag shl (lz + 1)) and 0x7fffffff
                (e shl (31 - eb)) or (mant ushr eb)
            } else (((mag.toLong() and 0xffffffffL) shl res) ushr eb).toInt()
            return applySign(y, neg, sign)
        }
        fun dspExp(yv: Int, maxexp: Int, sign: Int): Int {
            var res = maxexp and 0x1f; if (res < 1) res = 1
            val eb = bitlen(res)
            val neg = yv < 0
            val v = if (neg) { if (yv == Int.MIN_VALUE) 0x7fffffff else -yv } else yv
            val e = v ushr (31 - eb)
            val mant = (v shl eb) and 0x7fffffff
            val mag = if (e > 0) {
                var lz = res - e; if (lz < 0) lz = 0
                ((0x80000000L or mant.toLong()) ushr (lz + 1)).toInt()
            } else mant ushr res
            return applySign(mag, neg, sign)
        }
        fun flags(r: Int, s: Boolean): Int {
            var f = 0
            if (r == 0) f = f or 0x08
            if (r < 0) f = f or 0x04
            if ((r xor (r shl 1)) < 0) f = f or 0x02
            if (s) f = f or 0x10
            return f
        }
        fun ccTest(ccr: Int, t: Int): Boolean {
            if (t and 0x7fffffff == 0x7fffffff) return true
            for (g in 0 until 3) {
                val term = (t ushr (g * 10)) and 0x3ff
                if (term == 0) continue
                val on = term and 0x1f; val off = (term ushr 5) and 0x1f
                if (ccr and on == on && ccr and off == 0) return true
            }
            return false
        }
    }
}
