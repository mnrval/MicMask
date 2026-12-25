package com.taocrypt.micmask.inject

import kotlin.math.*

/**
 * 轻量效果链（48k 单声道，逐样本，手机上每 10 ms 一块约 0.1 ms 级）。
 * 顺序：降噪(RNNoise) → 去嗡 → 噪声门(扩展器) → 低切 → 三段 EQ → 动态低音 → 爆音 → 全损 → 激励 → 电子管 → 压限 → 合唱/叠声 → 回声 → 混响 → 输出增益/限幅。
 * feat/soundcard-dsp：针对「电流底噪」——加降噪 / 去嗡；噪声门改为带迟滞与保持的扩展器；压缩补偿与激励不再把底噪一起抬高；
 * 参数改动按控制速率平滑（拖旋钮不再咔哒）；激励 / 电子管用一阶 ADAA 抗混叠。电子管、动态低音、限幅阈值 / 释放思路参考
 * JamesDSP（RootlessJamesDSP，GPL-3.0），代码为自写。
 * 参数用一个 FloatArray 传（Binder 简单），索引见 P_*。所有值都是「界面值」，这里换算。
 */
class FxChain(private val sr: Int = 48000) {
    companion object {
        const val P_GATE = 0      // 噪声门阈值 dB，-80(关)..-30
        const val P_LOWCUT = 1    // 低切 Hz，20(关)..400
        const val P_LOW = 2       // 低频 dB ±12（120 Hz 搁架）
        const val P_MID = 3       // 中频 dB ±12（1.5 kHz 峰值）
        const val P_HIGH = 4      // 高频 dB ±12（6 kHz 搁架）
        const val P_DRIVE = 5     // 激励/失真 0..1
        const val P_COMP = 6      // 压缩 0..1
        const val P_CHORUS = 7    // 合唱/叠声 0..1
        const val P_ECHO = 8      // 回声混合 0..1
        const val P_ECHO_MS = 9   // 回声时间 60..600 ms
        const val P_ECHO_FB = 10  // 回声反馈 0..0.85
        const val P_REVERB = 11   // 混响混合 0..1
        const val P_ROOM = 12     // 房间大小 0..1
        const val P_OUT = 13      // 输出增益 dB -24..+24（预设 + 用户增益）
        const val P_DUCK = 14     // 低音炮/低频增强 0..1（club）
        const val P_CRUSH = 15    // 全损：降采样+降位深 0..1
        const val P_PREAMP = 16   // 爆音：前级增益 dB 0..36，之后硬削波
        const val P_DENOISE = 17  // 降噪（RNNoise）强度 0(关)..1
        const val P_HUM = 18      // 去嗡：0 关 / 1 = 50 Hz / 2 = 60 Hz（基频 + 3 个谐波陷波）
        const val P_TUBE = 19     // 电子管 0..1（偶次谐波温暖感）
        const val P_BASS = 20     // 动态低音 0..1（低频不足时补，够了就收，不抬底噪）
        const val P_LIM_TH = 21   // 限幅阈值 dBFS -24..-0.5
        const val P_LIM_REL = 22  // 限幅释放 ms 10..500
        // ---- 第二步（feat/soundcard-dsp test2）----
        const val P_DES_AMT = 23  // 去齿音量 0(关)..1
        const val P_DES_TH = 24   // 去齿音阈值 dBFS -50..0（高频段包络超过才压）
        const val P_DES_F = 25    // 去齿音频率 Hz 3000..10000（侧链高通 / 被压的高频段下沿）
        const val P_AGC = 26      // AGC 开关 0 / 1
        const val P_AGC_TGT = 27  // AGC 目标电平 dBFS(RMS) -30..-6
        const val P_AGC_MAX = 28  // AGC 最大增益 dB 0..30
        const val P_AGC_SPD = 29  // AGC 速度 0..1
        const val P_GATE_HP = 30  // 噪声门侧链高通 Hz 20(关)..500（检测时不看低频嗡声 / 风噪）
        const val P_GATE_VAD = 31 // 噪声门 VAD 阈值 0(关)..1（语音概率不到就不开门）
        const val P_EQ0 = 32      // 15 段 EQ 起始索引，32..46，每段 dB ±12
        const val P_SOFTCLIP = 47 // 软削波 0(关)..1（限幅前，柔和地把峰值压向限幅阈值）
        val EQ_F = floatArrayOf(25f, 40f, 63f, 100f, 160f, 250f, 400f, 630f, 1000f, 1600f, 2500f, 4000f, 6300f, 10000f, 16000f)
        const val EQ_N = 15
        const val N = 48
        /** 只决定参数含义、本身不会让声音变化的项（判断「原声」时忽略） */
        private val PARAM_ONLY = intArrayOf(P_ECHO_MS, P_ECHO_FB, P_ROOM, P_LIM_TH, P_LIM_REL, P_DES_TH, P_DES_F, P_AGC_TGT, P_AGC_MAX, P_AGC_SPD, P_GATE_HP, P_GATE_VAD)
        /** 17 / 23 项的旧参数（旧预设 / 旧设置）补齐到 [N] 项 */
        fun pad(a: FloatArray): FloatArray = if (a.size >= N) a.copyOf(N) else neutral().also { System.arraycopy(a, 0, it, 0, a.size) }
        fun neutral() = FloatArray(N).also {
            it[P_GATE] = -80f; it[P_LOWCUT] = 20f; it[P_ECHO_MS] = 250f; it[P_ECHO_FB] = 0.35f; it[P_ROOM] = 0.5f
            it[P_LIM_TH] = -1f; it[P_LIM_REL] = 80f
            it[P_DES_TH] = -30f; it[P_DES_F] = 6000f; it[P_AGC_TGT] = -18f; it[P_AGC_MAX] = 12f; it[P_AGC_SPD] = 0.5f; it[P_GATE_HP] = 20f
        }
        fun isNeutral(p: FloatArray): Boolean {
            val n = neutral(); val q = pad(p)
            for (i in 0 until N) if (abs(q[i] - n[i]) > 1e-3f && i !in PARAM_ONLY) return false
            return true
        }
        private val NEUTRAL = neutral()
        private val SKIP = BooleanArray(N).also { for (i in PARAM_ONLY) it[i] = true }
        /** 同 [isNeutral]，但要求已是 [N] 项、不分配（音频线程用） */
        private fun isNeutralN(q: FloatArray): Boolean {
            for (i in 0 until N) if (!SKIP[i] && abs(q[i] - NEUTRAL[i]) > 1e-3f) return false
            return true
        }
        private fun wantDn(q: FloatArray, sr: Int) = sr == 48000 && q[P_DENOISE] > 0f
        private fun wantVad(q: FloatArray, sr: Int) = sr == 48000 && q[P_DENOISE] <= 0f && (q[P_AGC] > 0.5f || (q[P_GATE] > -79f && q[P_GATE_VAD] > 0f))
        private fun eqOn(q: FloatArray): Boolean { for (k in 0 until EQ_N) if (q[P_EQ0 + k] != 0f) return true; return false }
    }

    /**
     * 参数下发（feat/soundcard-dsp test4）：Binder 线程 [set] 写进三缓冲（[ParamTripleBuffer]），音频线程在下一块开头取最新一份，
     * 两边都不分配、音频线程不加锁。原来是一个 @Volatile 引用「读出来再置空」，Binder 在两步之间写入的新值会被丢掉（拖旋钮最后一下不生效）。
     * RNNoise 原生实例也在 Binder 线程先建好放进 [rnSpare] / [rnVadSpare]，音频线程只取走，不再在音频线程里 malloc。
     */
    private val box = ParamTripleBuffer(N)
    private val pIn = FloatArray(N)
    private val p = neutral()
    private val rnSpare = java.util.concurrent.atomic.AtomicReference<RnNoise?>(null)
    private val rnVadSpare = java.util.concurrent.atomic.AtomicReference<RnNoise?>(null)
    @Volatile private var rnHeld = false
    @Volatile private var rnVadHeld = false
    // 只在写方（set，已互斥）读写：用来判断「模块从关到开」→ 清零该模块的超时旁路
    private var lastDn = false; private var lastVadW = false; private var lastEqOn = false
    /** 超时自动旁路：RNNoise（降噪 / 只做 VAD）与 15 段 EQ 各一个看门狗，见 [OverrunGuard] */
    val guardRn = OverrunGuard.card("RNNoise")
    val guardEq = OverrunGuard.card("15段EQ")
    /** 当前被自动旁路的模块位（OverrunGuard.BIT_*） */
    fun autoOffBits(): Int = (if (guardRn.bypassed) OverrunGuard.BIT_RNNOISE else 0) or (if (guardEq.bypassed) OverrunGuard.BIT_EQ15 else 0)

    @Synchronized fun set(params: FloatArray) {
        if (params.size < 17) return
        val q = pad(params)
        val dnW = wantDn(q, sr); val vadW = wantVad(q, sr)
        if (dnW && !rnHeld && rnSpare.get() == null && RnNoise.available) RnNoise().takeIf { it.ok }?.let { if (!rnSpare.compareAndSet(null, it)) it.release() }
        if (vadW && !rnVadHeld && rnVadSpare.get() == null && RnNoise.available) RnNoise().takeIf { it.ok }?.let { if (!rnVadSpare.compareAndSet(null, it)) it.release() }
        val eo = eqOn(q)
        if ((dnW && !lastDn) || (vadW && !lastVadW)) guardRn.rearm()
        if (eo && !lastEqOn) guardEq.rearm()
        lastDn = dnW; lastVadW = vadW; lastEqOn = eo
        box.publish(q)
    }

    // ---- biquad ----
    private class Bq { var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f; var z1 = 0f; var z2 = 0f
        fun run(x: Float): Float { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
        fun reset() { z1 = 0f; z2 = 0f } }
    private val hpf = Bq(); private val lo = Bq(); private val mid = Bq(); private val hi = Bq(); private val sub = Bq()
    private val hum = Array(4) { Bq() }; private var humN = 0
    private val bassLp = Bq(); private val bassLp2 = Bq()
    private fun setNotch(q: Bq, f: Float, Q: Double) { val w = 2 * PI * f / sr; val a = sin(w) / (2 * Q); val c = cos(w)
        norm(q, 1.0, -2 * c, 1.0, 1 + a, -2 * c, 1 - a) }

    private fun setHp(q: Bq, f: Float) { val w = 2 * PI * f / sr; val c = cos(w); val a = sin(w) / (2 * 0.707)
        norm(q, (1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a) }
    private fun setLp(q: Bq, f: Float) { val w = 2 * PI * f / sr; val c = cos(w); val a = sin(w) / (2 * 0.707)
        norm(q, (1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a) }
    private fun setPeak(q: Bq, f: Float, db: Float, Q: Double) { val A = 10.0.pow(db / 40.0); val w = 2 * PI * f / sr; val a = sin(w) / (2 * Q); val c = cos(w)
        norm(q, 1 + a * A, -2 * c, 1 - a * A, 1 + a / A, -2 * c, 1 - a / A) }
    private fun setShelf(q: Bq, f: Float, db: Float, high: Boolean) {
        val A = 10.0.pow(db / 40.0); val w = 2 * PI * f / sr; val c = cos(w); val s = sin(w); val al = s / 2 * sqrt(2.0); val sa = 2 * sqrt(A) * al
        if (!high) norm(q, A * ((A + 1) - (A - 1) * c + sa), 2 * A * ((A - 1) - (A + 1) * c), A * ((A + 1) - (A - 1) * c - sa),
            (A + 1) + (A - 1) * c + sa, -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - sa)
        else norm(q, A * ((A + 1) + (A - 1) * c + sa), -2 * A * ((A - 1) + (A + 1) * c), A * ((A + 1) + (A - 1) * c - sa),
            (A + 1) - (A - 1) * c + sa, 2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - sa)
    }
    private fun norm(q: Bq, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        q.b0 = (b0 / a0).toFloat(); q.b1 = (b1 / a0).toFloat(); q.b2 = (b2 / a0).toFloat(); q.a1 = (a1 / a0).toFloat(); q.a2 = (a2 / a0).toFloat()
    }

    // ---- 动态 ----
    private var gateEnv = 0f; private var gateG = 1f; private var compEnv = 0f
    // 扩展器：开门阈值 / 关门阈值（低 6 dB 迟滞）、保持 80 ms、关门后衰减到 -40 dB（不是硬静音，避免一开一关的咔哒和「呼吸」）
    private var gateOpen = false; private var gateHold = 0; private val gateHoldN = (0.08f * sr).toInt()
    private val gateAtk = 1f - exp(-1f / (0.001f * sr)); private val gateRelC = 1f - exp(-1f / (0.12f * sr))
    private val GATE_FLOOR = 0.01f
    private var gateThClose = 0f
    private val atk = exp(-1f / (0.003f * sr)); private val rel = exp(-1f / (0.12f * sr))

    // ---- 合唱 ----
    private val chBuf = FloatArray(sr / 20); private var chW = 0; private var chPh = 0f
    // ---- 回声 ----
    private val ecBuf = FloatArray(sr * 7 / 10); private var ecW = 0
    // ---- 混响（Freeverb 简化：4 梳 + 2 全通）----
    private val combL = intArrayOf(1557, 1617, 1491, 1422).map { it * sr / 44100 }
    private val combs = combL.map { FloatArray(it) }; private val combI = IntArray(4); private val combLp = FloatArray(4)
    private val apL = intArrayOf(556, 341).map { it * sr / 44100 }
    private val aps = apL.map { FloatArray(it) }; private val apI = IntArray(2)
    private val preBuf = FloatArray(sr / 50); private var preW = 0

    // 换算后的系数
    private var gateTh = 0f; private var gateOn = false; private var lcOn = false; private var drive = 0f; private var comp = 0f
    private var chorus = 0f; private var echo = 0f; private var ecLen = 1; private var ecFb = 0f; private var rev = 0f; private var fb = 0.84f; private var damp = 0.2f
    private var outG = 1f; private var subAmt = 0f; private var active = false
    private var preG = 1f; private var crush = 0f; private var crHold = 0f; private var crCnt = 0f; private var crStep = 1f; private var crQ = 0f
    private val bandLp = Bq()
    // ---- 平滑（控制速率 32 样本）：EQ / 低切 / 增益类参数朝目标走，系数随之重算 ----
    private val CTRL = 32; private var ctrlCnt = 0
    private var curLow = 0f; private var curMid = 0f; private var curHigh = 0f; private var curLc = 20f
    private var curOut = 1f; private var curPre = 1f
    private var tube = 0f; private var tubeA = 1f; private var tubeB = 0f; private var tubeX1 = 0f; private var tubeF1 = 0f
    private var drvX1 = 0f; private var drvF1 = 0f; private var drvK = 1f; private var drvEnv = 0f
    private var bass = 0f; private var bassEnv = 0f; private var fullEnv = 0f; private var bassG = 0f
    private var limCeil = 0.9f; private var limRel = 0f
    // ---- 降噪 ----
    private var dn = 0f; private var rn: RnNoise? = null
    private val dnIn = FloatArray(RnNoise.FRAME * 2); private var dnInN = 0
    private val dnOut = FloatArray(RnNoise.FRAME * 3); private var dnOutN = 0
    private val dnFrame = FloatArray(RnNoise.FRAME); private val dnDry = FloatArray(RnNoise.FRAME); private val dnDryPrev = FloatArray(RnNoise.FRAME)
    private var dnPrimed = false
    @Volatile var lastVad = -1f; private set

    // ---- 去齿音（分频式）：高通取出高频段，只看高频段包络、只压高频段；s - hi·(1-g)，g=1 时与原信号逐样本相同。
    // 思路参考 LSP / Calf 的 split-band de-esser，代码自写。延迟 0。
    private val desHp = Bq(); private var desAmt = 0f; private var desTh = 0.03f; private var desEnv = 0f; private var desG = 1f
    private val desAtk = 1f - exp(-1f / (0.0005f * sr)); private val desRel = 1f - exp(-1f / (0.06f * sr)); private val desGs = 1f - exp(-1f / (0.002f * sr))
    // ---- AGC：只在说话时调整增益（不说话时保持，不会把底噪慢慢拉上来）；增益有上限、按 dB/s 限速。
    // 思路参考 WebRTC AGC2 adaptive digital（语音电平估计 + 最大增益 + 限速），代码自写。延迟 0。
    private var agcOn = false; private var agcTgt = -18f; private var agcMax = 12f; private var agcUp = 6f; private var agcDown = 12f
    private var agcPow = 0f; private var agcNf = 1e-4f; private var agcDb = 0f; private var agcG = 1f
    private val agcPc = 1f - exp(-1f / (0.05f * sr))
    // ---- 噪声门侧链高通 / VAD ----
    private val gateHp = Bq(); private var gateHpOn = false; private var gateVadTh = 0f
    // ---- 15 段 EQ（峰值滤波，Q≈1.8 约 2/3 倍频程；频点与 JamesDSP 的 15 段图示 EQ 相同，便于导入其预设）----
    private val eq = Array(EQ_N) { Bq() }; private val curEq = FloatArray(EQ_N)
    // ---- 软削波 ----
    private var sclip = 0f
    // ---- 只做 VAD（降噪关着但 AGC / 门 VAD 需要语音概率时）：攒满 480 样本分析一帧，不改信号、不加延迟 ----
    private var rnVad: RnNoise? = null; private val vaBuf = FloatArray(RnNoise.FRAME); private val vaTmp = FloatArray(RnNoise.FRAME); private var vaN = 0
    /** 当前语音概率 0..1；拿不到（RNNoise 不可用 / 没在跑）时 -1，调用方退回能量判断 */
    private var vad = -1f
    /** 释放原生降噪状态（FxChain 用完时调；不调也只是进程内一份小内存） */
    fun release() { rn?.release(); rn = null; rnVad?.release(); rnVad = null; rnSpare.getAndSet(null)?.release(); rnVadSpare.getAndSet(null)?.release(); rnHeld = false; rnVadHeld = false }

    private fun apply(n: FloatArray) {
        if (n !== p) System.arraycopy(n, 0, p, 0, N)
        gateOn = n[P_GATE] > -79f; gateTh = 10f.pow(n[P_GATE] / 20f)
        gateThClose = gateTh * 0.5f
        humN = when (n[P_HUM].roundToInt()) { 1 -> 4; 2 -> 4; else -> 0 }
        if (humN > 0) { val f0 = if (n[P_HUM].roundToInt() == 2) 60f else 50f; for (k in 0 until 4) setNotch(hum[k], f0 * (k + 1), 25.0 + 5.0 * k) }
        tube = n[P_TUBE].coerceIn(0f, 1f); tubeA = 1f + tube * 6f; tubeB = 0.15f + 0.2f * tube
        bass = n[P_BASS].coerceIn(0f, 1f); setLp(bassLp, 100f); setLp(bassLp2, 100f)
        limCeil = 10f.pow(n[P_LIM_TH].coerceIn(-24f, -0.5f) / 20f)
        limRel = exp(-1f / (n[P_LIM_REL].coerceIn(10f, 500f) / 1000f * sr))
        dn = if (sr == 48000) n[P_DENOISE].coerceIn(0f, 1f) else 0f   // RNNoise 只支持 48 kHz
        if (dn > 0f && rn == null) { rn = rnSpare.getAndSet(null); rnHeld = rn != null }
        drive = n[P_DRIVE].coerceIn(0f, 1f); comp = n[P_COMP].coerceIn(0f, 1f); chorus = n[P_CHORUS].coerceIn(0f, 1f)
        echo = n[P_ECHO].coerceIn(0f, 1f); ecLen = (n[P_ECHO_MS].coerceIn(60f, 600f) * sr / 1000).toInt().coerceAtMost(ecBuf.size - 1); ecFb = n[P_ECHO_FB].coerceIn(0f, 0.85f)
        rev = n[P_REVERB].coerceIn(0f, 1f); val room = n[P_ROOM].coerceIn(0f, 1f); fb = 0.70f + 0.28f * room; damp = 0.4f - 0.3f * room
        outG = 10f.pow(n[P_OUT].coerceIn(-24f, 24f) / 20f); drvK = 1f + drive * 20f; subAmt = n[P_DUCK].coerceIn(0f, 1f); setLp(sub, 110f)
        preG = 10f.pow(n[P_PREAMP].coerceIn(0f, 36f) / 20f)
        crush = n[P_CRUSH].coerceIn(0f, 1f)
        crStep = 1f + crush * 7f                       // 48k → 最低约 6k
        crQ = 2f.pow(16f - crush * 12f)                // 16bit → 4bit
        setLp(bandLp, 7000f - 4000f * crush)           // 全损时顺带收窄频带（廉价麦/手机外放感）
        desAmt = n[P_DES_AMT].coerceIn(0f, 1f); desTh = 10f.pow(n[P_DES_TH].coerceIn(-50f, 0f) / 20f); setHp(desHp, n[P_DES_F].coerceIn(3000f, 10000f))
        if (desAmt == 0f) { desHp.reset(); desEnv = 0f; desG = 1f }
        val ao = n[P_AGC] > 0.5f; if (ao && !agcOn) { agcDb = 0f; agcG = 1f }; agcOn = ao
        agcTgt = n[P_AGC_TGT].coerceIn(-30f, -6f); agcMax = n[P_AGC_MAX].coerceIn(0f, 30f)
        val sp = n[P_AGC_SPD].coerceIn(0f, 1f); agcUp = 2f + 18f * sp; agcDown = 2f * agcUp
        val gh = n[P_GATE_HP] > 25f; if (gh) setHp(gateHp, n[P_GATE_HP].coerceIn(25f, 500f)) else gateHp.reset(); gateHpOn = gh
        gateVadTh = n[P_GATE_VAD].coerceIn(0f, 1f)
        sclip = n[P_SOFTCLIP].coerceIn(0f, 1f)
        val needVad = sr == 48000 && dn == 0f && (agcOn || (gateOn && gateVadTh > 0f))
        if (needVad && rnVad == null) { rnVad = rnVadSpare.getAndSet(null); rnVadHeld = rnVad != null }
        if (!needVad) vaN = 0
        if (dn == 0f && !needVad) vad = -1f
        active = !isNeutralN(p)
    }

    /** 控制速率：EQ / 低切 / 增益朝目标平滑（约 20 ms 走完 63%），系数随之重算 */
    private fun ap(c: Float, t: Float, eps: Float) = if (abs(t - c) < eps) t else c + (t - c) * 0.08f
    private fun ctrl(force: Boolean) { ctrlA(force); ctrlEq(force); ctrlC() }
    /** 第一段（去嗡 / 门 / 低切 / 三段）的平滑 */
    private fun ctrlA(force: Boolean) {
        val nl = ap(curLow, p[P_LOW], 0.01f); val nm = ap(curMid, p[P_MID], 0.01f); val nh = ap(curHigh, p[P_HIGH], 0.01f); val nc = ap(curLc, p[P_LOWCUT], 0.2f)
        // 增益走回 0 时不再过滤波器（省算力），同时清掉 z1/z2：否则下次再开时会带着旧状态出一个咔哒
        if (force || nl != curLow) { curLow = nl; setShelf(lo, 120f, curLow, false); if (curLow == 0f) lo.reset() }
        if (force || nm != curMid) { curMid = nm; setPeak(mid, 1500f, curMid, 0.9); if (curMid == 0f) mid.reset() }
        if (force || nh != curHigh) { curHigh = nh; setShelf(hi, 6000f, curHigh, true); if (curHigh == 0f) hi.reset() }
        if (force || nc != curLc) { curLc = nc; if (curLc > 25f) setHp(hpf, curLc) }
        val lc = curLc > 25f; if (!lc && lcOn) hpf.reset(); lcOn = lc   // lcOn 只在这里算（apply 里算会在平滑途中误开 / 误关）
    }
    /** 第二段（15 段 EQ）的平滑 */
    private fun ctrlEq(force: Boolean) {
        for (k in 0 until EQ_N) { val t = p[P_EQ0 + k]; val c = ap(curEq[k], t, 0.01f)
            if (force || c != curEq[k]) { curEq[k] = c; setPeak(eq[k], EQ_F[k], c, 1.8); if (c == 0f) eq[k].reset() } }
    }
    /** 第三段（输出 / 前级增益）的平滑 */
    private fun ctrlC() { curOut = ap(curOut, outG, 1e-4f); curPre = ap(curPre, preG, 1e-4f) }
    /** 15 段 EQ 是否已全部归零且不再变化（这一块可以整段跳过） */
    private fun eqIdle(): Boolean { for (k in 0 until EQ_N) if (curEq[k] != 0f || p[P_EQ0 + k] != 0f) return false; return true }

    private fun settled(): Boolean {
        if (!(curOut == outG && curPre == preG && curLow == p[P_LOW] && curMid == p[P_MID] && curHigh == p[P_HIGH] && curLc == p[P_LOWCUT])) return false
        if (!guardEq.bypassed) for (k in 0 until EQ_N) if (curEq[k] != p[P_EQ0 + k]) return false
        return true
    }

    /** 只分析不改信号：攒 480 样本给 RNNoise 算一次语音概率 */
    private fun vadAnalyze(x: FloatArray, n: Int) {
        val r = rnVad ?: return
        var i = 0
        while (i < n) {
            val m = minOf(n - i, RnNoise.FRAME - vaN); System.arraycopy(x, i, vaBuf, vaN, m); vaN += m; i += m
            if (vaN == RnNoise.FRAME) { System.arraycopy(vaBuf, 0, vaTmp, 0, vaN); vad = r.process(vaTmp); vaN = 0 }
        }
    }

    /** AGC 控制速率更新（每 CTRL 样本）：说话时朝「目标 - 当前语音电平」走，限速；不说话保持 */
    private fun agcCtrl() {
        val rms = sqrt(agcPow) + 1e-9f
        agcNf = if (rms < agcNf) rms else agcNf * 1.0004f              // 底噪估计：快降慢升（约 0.4 dB/s）
        val speech = if (vad >= 0f) vad > 0.6f else (rms > agcNf * 3.2f && rms > 0.001f)
        if (speech) {
            val want = (agcTgt - 20f * log10(rms)).coerceIn(-12f, agcMax)
            val st = CTRL.toFloat() / sr
            agcDb = if (want > agcDb) minOf(want, agcDb + agcUp * st) else maxOf(want, agcDb - agcDown * st)
        }
    }

    /** 降噪：每 480 样本一帧（10 ms）；调用块正好 480 时不额外缓冲，否则走 FIFO（首帧补 480 个 0） */
    private fun denoise(x: FloatArray, n: Int) {
        val r = rn ?: return
        if (n == RnNoise.FRAME && dnInN == 0 && dnOutN == 0) {
            System.arraycopy(x, 0, dnFrame, 0, n); System.arraycopy(x, 0, dnDry, 0, n)
            lastVad = r.process(dnFrame)
            // RNNoise 输出比输入晚一帧：干声也晚一帧再混，强度 < 1 时不梳状
            for (i in 0 until n) x[i] = dnFrame[i] * dn + dnDryPrev[i] * (1f - dn)
            System.arraycopy(dnDry, 0, dnDryPrev, 0, n)
            return
        }
        if (!dnPrimed) { dnPrimed = true; dnOutN = RnNoise.FRAME }   // 补一帧 0
        var i = 0
        while (i < n) {
            val m = minOf(n - i, RnNoise.FRAME - dnInN)
            System.arraycopy(x, i, dnIn, dnInN, m); dnInN += m; i += m
            if (dnInN == RnNoise.FRAME) {
                System.arraycopy(dnIn, 0, dnFrame, 0, RnNoise.FRAME); System.arraycopy(dnIn, 0, dnDry, 0, RnNoise.FRAME)
                lastVad = r.process(dnFrame)
                if (dnOutN + RnNoise.FRAME <= dnOut.size) {
                    for (j in 0 until RnNoise.FRAME) dnOut[dnOutN + j] = dnFrame[j] * dn + dnDryPrev[j] * (1f - dn)
                    dnOutN += RnNoise.FRAME
                }
                System.arraycopy(dnDry, 0, dnDryPrev, 0, RnNoise.FRAME)
                dnInN = 0
            }
        }
        val take = minOf(n, dnOutN)
        System.arraycopy(dnOut, 0, x, 0, take); for (j in take until n) x[j] = 0f
        System.arraycopy(dnOut, take, dnOut, 0, dnOutN - take); dnOutN -= take
    }

    /** 一阶 ADAA：y = (F(x) - F(x1)) / (x - x1)，接近时退回 f((x + x1) / 2)。用于激励 tanh(kx)/k */
    private fun lcosh(v: Float): Float { val a = abs(v); return a + ln1p(exp(-2f * a)) - 0.6931472f }

    /** 原地处理一块 float（-1..1） */
    fun process(x: FloatArray, n: Int) {
        if (box.poll(pIn)) apply(pIn)
        guardRn.rearmIfAsked()
        if (guardEq.rearmIfAsked()) for (k in 0 until EQ_N) eq[k].reset()
        // 全部中性时直接返回——但要等平滑都走完（否则从「有效果」切回「原声」时会卡在半路的系数上）
        if (!active && settled()) return
        val audioNs = n * 1_000_000_000L / sr
        // 降噪 / VAD（RNNoise）：计时，连续超预算就旁路（声音不断，门 / AGC 退回能量判断）
        val rnBy = guardRn.bypassed
        if (!rnBy && (dn > 0f || rnVad != null)) {
            val t0 = System.nanoTime()
            if (dn > 0f) { denoise(x, n); vad = lastVad } else vadAnalyze(x, n)
            if ((dn > 0f && rn != null) || rnVad != null) guardRn.feed(System.nanoTime() - t0, audioNs)
        } else if (rnBy) vad = -1f
        if (dn > 0f && !rnBy) Unit else if (rn != null) { dnInN = 0; dnOutN = 0; dnPrimed = false; java.util.Arrays.fill(dnDryPrev, 0f) }
        // 三段逐样本处理（控制速率计数从同一处起，系数更新落在与原来一样的样本上，输出逐样本不变）
        val c0 = ctrlCnt
        var c = c0
        for (i in 0 until n) {
            if (++c >= CTRL) { c = 0; ctrlA(false) }
            var s = x[i]
            for (k in 0 until humN) s = hum[k].run(s)
            if (gateOn) {
                val a = abs(if (gateHpOn) gateHp.run(s) else s); gateEnv = if (a > gateEnv) a else gateEnv * 0.9995f
                val vOn = gateVadTh <= 0f || vad < 0f || vad >= gateVadTh
                val vOff = gateVadTh > 0f && vad >= 0f && vad < gateVadTh * 0.5f
                if (gateEnv > gateTh && vOn) { gateOpen = true; gateHold = gateHoldN }
                else if (gateEnv < gateThClose || vOff) { if (gateHold > 0) gateHold-- else gateOpen = false }
                val tgt = if (gateOpen) 1f else GATE_FLOOR
                gateG += (tgt - gateG) * (if (tgt > gateG) gateAtk else gateRelC); s *= gateG
            }
            if (lcOn) s = hpf.run(s)
            if (curLow != 0f) s = lo.run(s)
            if (curMid != 0f) s = mid.run(s)
            if (curHigh != 0f) s = hi.run(s)
            x[i] = s
        }
        // 15 段 EQ：单独一段、单独计时
        if (!guardEq.bypassed && !eqIdle()) {
            val t0 = System.nanoTime()
            c = c0
            for (i in 0 until n) {
                if (++c >= CTRL) { c = 0; ctrlEq(false) }
                var s = x[i]
                for (k in 0 until EQ_N) if (curEq[k] != 0f) s = eq[k].run(s)
                x[i] = s
            }
            if (guardEq.feed(System.nanoTime() - t0, audioNs)) for (k in 0 until EQ_N) eq[k].reset()
        }
        c = c0
        for (i in 0 until n) {
            if (++c >= CTRL) { c = 0; ctrlC(); if (agcOn) agcCtrl() }
            var s = x[i]
            if (desAmt > 0f) {
                val h = desHp.run(s); val ah = abs(h)
                desEnv += (ah - desEnv) * (if (ah > desEnv) desAtk else desRel)
                var tg = 1f
                if (desEnv > desTh) { val over = 20f * log10(desEnv / desTh); tg = 10f.pow(-minOf(over * (0.5f + 0.4f * desAmt), 24f * desAmt) / 20f) }
                desG += (tg - desG) * desGs
                s -= h * (1f - desG)
            }
            if (agcOn) {
                agcPow += (s * s - agcPow) * agcPc
                agcG += (10f.pow(agcDb / 20f) - agcG) * 0.002f
                s *= agcG
            }
            if (subAmt > 0f) s += sub.run(s) * subAmt * 2.5f
            if (bass > 0f) {
                // 动态低音：低频包络不足时最多补 +12 dB，低频已经够 / 整体太小（底噪）时不补
                val b = bassLp2.run(bassLp.run(s))
                val ab = abs(b); bassEnv += (ab - bassEnv) * (if (ab > bassEnv) 0.01f else 0.0005f)
                val af = abs(s); fullEnv += (af - fullEnv) * (if (af > fullEnv) 0.01f else 0.0005f)
                val want = if (fullEnv < 0.003f) 0f else (bass * 3f * (1f - (bassEnv / 0.25f).coerceIn(0f, 1f)))
                bassG += (want - bassG) * 0.0005f
                s += b * bassG
            }
            if (curPre > 1.01f) {                       // 爆音：硬削波
                s *= curPre; s = if (s > 0.9f) 0.9f else if (s < -0.9f) -0.9f else s
            }
            if (crush > 0f) {
                crCnt += 1f; if (crCnt >= crStep) { crCnt -= crStep; crHold = Math.round(s * crQ) / crQ }
                s = bandLp.run(crHold)
            }
            if (drive > 0f) {
                // 激励：tanh(kx)/tanh(k)（原曲线），一阶 ADAA 抗混叠。小信号（包络 < -50 dBFS，多为底噪）时改为温和的线性增益
                // 1 + 2·drive，按包络在两者间过渡——原来底噪也被放大约 k（最高 21）倍，是「电流声」的主要来源之一
                val k = drvK; val nk = 1f / tanh(k).coerceAtLeast(0.3f)
                val f = lcosh(k * s) / k * nk
                val sat = if (abs(s - drvX1) > 1e-5f) (f - drvF1) / (s - drvX1) else tanh(k * 0.5f * (s + drvX1)) * nk
                drvX1 = s; drvF1 = f
                val ae = abs(s); drvEnv += (ae - drvEnv) * (if (ae > drvEnv) 0.02f else 0.0004f)
                val w = ((drvEnv - 0.0032f) / 0.0068f).coerceIn(0f, 1f)
                s = (s * (1f + 2f * drive) * (1f - w) + sat * w) * (1f - drive * 0.3f)
            }
            if (tube > 0f) {
                // 电子管：偏置的 tanh，产生偶次谐波；减去直流偏移；ADAA
                val a = tubeA; val b = tubeB; val u = s
                val F = lcosh(a * (u + b)) / (a * a) - tanh(a * b) / a * u
                val y = if (abs(u - tubeX1) > 1e-5f) (F - tubeF1) / (u - tubeX1) else (tanh(a * (0.5f * (u + tubeX1) + b)) - tanh(a * b)) / a
                tubeX1 = u; tubeF1 = F
                s = u * (1f - tube) + y * tube * (1f + 0.6f * tube)
            }
            if (comp > 0f) {
                val a = abs(s); compEnv = if (a > compEnv) atk * compEnv + (1 - atk) * a else rel * compEnv + (1 - rel) * a
                val th = 10f.pow((-6f - 24f * comp) / 20f); val ratio = 1f + 7f * comp
                if (compEnv > th) s *= (th * (compEnv / th).pow(1f / ratio)) / compEnv
                // 补偿：包络低于 -50 dBFS（底噪）时逐渐不补，不再把底噪一起抬 +8 dB
                val mk = 1f + comp * 1.5f; val w = ((compEnv - 0.0032f) / 0.0068f).coerceIn(0f, 1f)
                s *= 1f + (mk - 1f) * w
            }
            if (chorus > 0f) {
                chBuf[chW] = s
                chPh += (0.8f * 2f * PI.toFloat() / sr); if (chPh > 2 * PI) chPh -= (2 * PI).toFloat()
                val d1 = sr * (0.012f + 0.004f * sin(chPh)); val d2 = sr * (0.019f + 0.005f * sin(chPh + 2.1f))
                s = s * (1f - chorus * 0.4f) + (tap(chBuf, chW, d1) + tap(chBuf, chW, d2)) * chorus * 0.45f
                chW = (chW + 1) % chBuf.size
            }
            if (echo > 0f) {
                var r = ecW - ecLen; if (r < 0) r += ecBuf.size
                val d = ecBuf[r]; ecBuf[ecW] = s + d * ecFb; ecW = (ecW + 1) % ecBuf.size
                s += d * echo
            }
            if (rev > 0f) {
                preBuf[preW] = s; val pr = preBuf[(preW + 1) % preBuf.size]; preW = (preW + 1) % preBuf.size
                val inp = pr * 0.3f; var acc = 0f
                for (c in 0 until 4) {
                    val b = combs[c]; val y = b[combI[c]]
                    combLp[c] = y * (1 - damp) + combLp[c] * damp
                    b[combI[c]] = inp + combLp[c] * fb; combI[c] = (combI[c] + 1) % b.size; acc += y
                }
                for (a in 0 until 2) { val b = aps[a]; val bo = b[apI[a]]; val y = -acc + bo; b[apI[a]] = acc + bo * 0.5f; apI[a] = (apI[a] + 1) % b.size; acc = y }
                s = s * (1f - rev * 0.35f) + acc * rev * 0.9f
            }
            s *= curOut
            if (sclip > 0f) {
                // 软削波：t 以下线性，t..限幅阈值之间 tanh 过渡（值与斜率连续），渐近限幅阈值——后面的限幅器就很少需要动作
                val c = limCeil; val t = c * (1f - 0.6f * sclip); val w = c - t; val a0 = abs(s)
                if (a0 > t) { val y = t + w * tanh((a0 - t) / w); s = if (s < 0f) -y else y }
            }
            // 快速起音峰值限幅（约 0.5 ms 起音 / 80 ms 释放，天花板 0.9）：大增益时先把包络压住，
            // 再过平滑软限幅；不再在 0.98 处从线性跳到 tanh（原写法 0.98→0.75 的跳变会出咔嗒）
            val a = abs(s)
            limEnv = if (a > limEnv) a + (limEnv - a) * limAtk else a + (limEnv - a) * limRel
            val tg = if (limEnv > limCeil) limCeil / limEnv else 1f
            limG = if (tg < limG) tg + (limG - tg) * limAtk else tg + (limG - tg) * limRel
            x[i] = softClip(s * limG)
        }
        ctrlCnt = c
    }

    // ---- 输出限幅 ----
    private var limEnv = 0f; private var limG = 1f
    private val limAtk = exp(-1f / (0.0005f * sr))
    /** 平滑软限幅：|s|≤0.8 线性；以上用 tanh 连续过渡（拐点处值与斜率都连续），渐近 1.0 */
    private fun softClip(s: Float): Float {
        val a = abs(s); if (a <= 0.8f) return s
        val y = 0.8f + 0.2f * tanh((a - 0.8f) / 0.2f)
        return if (s < 0f) -y else y
    }

    private fun tap(b: FloatArray, w: Int, d: Float): Float {
        var pp = w - d; while (pp < 0) pp += b.size
        val i = pp.toInt(); val f = pp - i; return b[i % b.size] * (1 - f) + b[(i + 1) % b.size] * f
    }

    // 放在类末尾：所有字段（含上面的限幅状态）都已初始化后再算一次系数
    init { apply(p); for (k in 0 until EQ_N) curEq[k] = p[P_EQ0 + k]; curOut = outG; curPre = preG; curLow = p[P_LOW]; curMid = p[P_MID]; curHigh = p[P_HIGH]; curLc = p[P_LOWCUT]; ctrl(true) }
}
