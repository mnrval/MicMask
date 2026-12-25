/*
 * MicMask — 伴奏抓取「Quve 方式」。
 *
 * 做法改编自 Quve（https://github.com/nanbeimerco/Quve，GPL-3.0，AudioLoopbackUserService.kt，v1.11.2 / 54d4720）：
 * 在 uid 2000（shell）进程里注册只带 ROUTE_FLAG_LOOP_BACK（不带 RENDER）的播放器回环 AudioPolicy，按用途抓媒体 / 游戏 / 未知
 * （优先「排除其余用途」写法，规则见 AccCapPlan.planMixRules），excludeMixRule 排除本进程等 uid；
 * 用 registerAudioPolicyStatic 注册（失败再用 AudioManager.registerAudioPolicy）；
 * AudioRecord sink 先用 createAudioRecordSink，拿不到时按 REMOTE_SUBMIX + "addr=<registration>" + SUBMIX_FIXED_VOLUME 自建；
 * 抓到的立体声再用本进程（已被排除）的低延迟 AudioTrack 回放，所以本机仍听得到原声、不会自激；10 ms 一块。
 * 自建 sink 时把录音归属给 shell 包的思路参考 ViPER4Shizuku 的 capture-shizuku（https://github.com/Jirayu-ninl/ViPER4Shizuku，
 * GPL-3.0，Copyright (C) 2026 TheIceJi；CaptureUserService.createSink：Android 16 上 audioserver 会拒绝包名与 uid 不匹配的录音）。
 * MicMask 改动：输出改为混单声道写 FloatSpsc 给注入线程；回放失败时退回由调音台耳返播放；「有媒体在播却 3 s 全 0」检测。
 * 均未在真机验证。
 *
 * This file is part of MicMask, free software under the GNU General Public License v3.0 (or later).
 * Portions adapted from Quve and ViPER4Shizuku, both licensed under the GNU General Public License v3.0.
 */
package com.taocrypt.micmask.inject

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Looper

class AccCaptureQuve(private val sr: Int, private val log: (Char, String) -> Unit) : AccSource {
    companion object {
        private const val BLOCK_FRAMES_MS = 10
        /** 回放 AudioTrack 目标缓冲（帧）：40 ms，小了容易欠载咔哒，大了听感延迟高（inferred） */
        private const val TRACK_TARGET_MS = 40
    }
    override val path = AccCapPath.QUVE
    private val ring = FloatSpsc(sr)
    @Volatile override var status = AccCapture.ST_IDLE; private set
    @Volatile override var note = ""; private set
    @Volatile override var renderKept = true; private set
    @Volatile private var running = false
    private var policy: Any? = null
    private var regStatic = false
    private var rec: AudioRecord? = null
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    private var am: AudioManager? = null
    private var exUids = IntArray(0)
    private var incUids = IntArray(0)
    @Volatile private var lastSoundNs = 0L
    @Volatile override var heard = false; private set

    private val playing = AccPlayWatch.Throttle { AccPlayWatch.othersPlaying(am, exUids, incUids) == true }
    private val ruleCls by lazy { Class.forName("android.media.audiopolicy.AudioMixingRule") }
    private val ruleB by lazy { Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder") }
    private val mixCls by lazy { Class.forName("android.media.audiopolicy.AudioMix") }
    private val mixB by lazy { Class.forName("android.media.audiopolicy.AudioMix\$Builder") }
    private val polCls by lazy { Class.forName("android.media.audiopolicy.AudioPolicy") }
    private val polB by lazy { Class.forName("android.media.audiopolicy.AudioPolicy\$Builder") }

    @Synchronized override fun start(ctx: Context, audioManager: AudioManager, include: IntArray, exclude: IntArray): String? {
        stop()
        am = audioManager; exUids = exclude; incUids = include
        val reported = runCatching { NON_CAPTURED_USAGES.map { AudioAttributes.Builder().setUsage(it).build().usage } }.getOrDefault(NON_CAPTURED_USAGES)
        val plans = ArrayList<MixRulePlan>()
        val p0 = planMixRules(exclude, reported, include)
        plans += p0
        if (p0.excludeUsages) plans += planMixRulesInclusive(exclude)
        val errs = ArrayList<String>()
        for (plan in plans) {
            val tag = if (plan.excludeUsages) "exclude-usages" else "include-usages"
            var pol: Any? = null
            try {
                val rule = buildRule(plan)
                val fmt = AudioFormat.Builder().setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
                val mb = mixB.getConstructor(ruleCls).newInstance(rule)
                mixB.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
                mixB.getMethod("setRouteFlags", Integer.TYPE).invoke(mb, mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null))
                val mix = mixB.getMethod("build").invoke(mb)!!
                val pb = polB.getConstructor(Context::class.java).newInstance(ctx)
                Looper.getMainLooper()?.let { l -> runCatching { polB.getMethod("setLooper", Looper::class.java).invoke(pb, l) } }
                polB.getMethod("addMix", mixCls).invoke(pb, mix)
                pol = polB.getMethod("build").invoke(pb)!!
                val rc = register(pol, audioManager)
                if (rc != 0) { errs += "$tag: register=$rc"; pol = null; continue }
                val r = createSink(ctx, pol, mix)
                if (r == null || r.state != AudioRecord.STATE_INITIALIZED) {
                    errs += "$tag: sink state=${r?.state}"
                    runCatching { r?.release() }; unregister(pol); pol = null
                    continue
                }
                policy = pol; rec = r
                note = "$tag ${if (regStatic) "static" else "am"}"
                log('I', "伴奏抓取（Quve 方式）：规则 $plan")
                break
            } catch (t: Throwable) {
                val e = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
                errs += "$tag: ${e.javaClass.simpleName}: ${e.message}"
                pol?.let { unregister(it) }
            }
        }
        val r = rec
        if (r == null) { status = AccCapture.ST_FAIL; note = errs.joinToString("；"); log('W', "伴奏抓取（Quve 方式）：注册失败（$note）"); return note }
        // 回放：本进程 uid 已被排除，回放不会再被抓回来
        val t = runCatching { newTrack(ctx) }.onFailure { log('W', "伴奏抓取（Quve 方式）：回放 AudioTrack 创建失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
        if (t != null && t.state == AudioTrack.STATE_INITIALIZED) { track = t; renderKept = true }
        else { runCatching { t?.release() }; track = null; renderKept = false }
        log('I', "伴奏抓取（Quve 方式）：$note，本机原声${if (renderKept) "由本进程回放（约 ${TRACK_TARGET_MS} ms 缓冲）" else "被接走，改由耳返播放"}" +
            if (errs.isNotEmpty()) "；之前失败：${errs.joinToString("；")}" else "")
        ring.clear(); running = true; heard = false; status = AccCapture.ST_RUN; lastSoundNs = System.nanoTime()
        thread = Thread({ loop(r, track) }, "micmask-acc-quve").apply { isDaemon = true; start() }
        return null
    }

    private fun buildRule(plan: MixRulePlan): Any {
        val I = Integer.TYPE
        val rb = ruleB.getConstructor().newInstance()
        val usageM = ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
        val uidM = ruleCls.getField("RULE_MATCH_UID").getInt(null)
        // Quve：excludeRule / addRule(AudioAttributes, RULE_MATCH_ATTRIBUTE_USAGE)
        val usageRule = ruleB.getMethod(if (plan.excludeUsages) "excludeRule" else "addRule", AudioAttributes::class.java, I)
        for (u in plan.usages) usageRule.invoke(rb, AudioAttributes.Builder().setUsage(u).build(), usageM)
        val addMix = ruleB.getMethod("addMixRule", I, Any::class.java)
        val exMix = ruleB.getMethod("excludeMixRule", I, Any::class.java)
        for (u in plan.includeUids) addMix.invoke(rb, uidM, Integer.valueOf(u))
        for (u in plan.excludedUids) exMix.invoke(rb, uidM, Integer.valueOf(u))
        if (plan.droppedUids.isNotEmpty()) log('W', "伴奏抓取（Quve 方式）：规则超过 $MAX_CRITERIA_PER_MIX 条，未处理 uid ${plan.droppedUids}")
        return ruleB.getMethod("build").invoke(rb)!!
    }

    private fun register(pol: Any, m: AudioManager): Int {
        regStatic = false
        val st = runCatching {
            val f = AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", polCls); f.isAccessible = true
            f.invoke(null, pol) as Int
        }
        if (st.isSuccess) { regStatic = true; return st.getOrThrow() }
        return AudioManager::class.java.getMethod("registerAudioPolicy", polCls).invoke(m, pol) as Int
    }

    private fun unregister(pol: Any) {
        val m = am
        val ok = runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", polCls).invoke(m, pol) }.isSuccess
        if (!ok) runCatching {
            val f = AudioManager::class.java.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", polCls); f.isAccessible = true; f.invoke(null, pol)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun createSink(ctx: Context, pol: Any, mix: Any): AudioRecord? {
        val direct = runCatching { polCls.getMethod("createAudioRecordSink", mixCls).invoke(pol, mix) as AudioRecord? }.getOrNull()
        if (direct != null && direct.state == AudioRecord.STATE_INITIALIZED) return direct
        runCatching { direct?.release() }
        return runCatching {
            val reg = mixCls.getMethod("getRegistration").invoke(mix) as String
            val fixed = AudioRecord::class.java.getField("SUBMIX_FIXED_VOLUME").get(null) as String
            val ab = AudioAttributes.Builder()
            AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", Integer.TYPE).invoke(ab, MediaRecorder.AudioSource.REMOTE_SUBMIX)
            val addTag = AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java)
            addTag.invoke(ab, "addr=$reg"); addTag.invoke(ab, fixed)
            val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
            val min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val bytes = maxOf(min, sr * BLOCK_FRAMES_MS / 1000 * 4 * 4)
            val b = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(bytes)
            // ctx 是注入进程的 ShellContext（包名 / AttributionSource 已是 com.android.shell，对得上 uid 2000）
            if (Build.VERSION.SDK_INT >= 31) runCatching { AudioRecord.Builder::class.java.getMethod("setContext", Context::class.java).invoke(b, ctx) }
            AudioRecord.Builder::class.java.getMethod("setAudioAttributes", AudioAttributes::class.java).invoke(b, ab.build())
            b.build()
        }.onFailure { log('W', "伴奏抓取（Quve 方式）：自建 sink 失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
    }

    private fun newTrack(ctx: Context): AudioTrack {
        val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val b = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(min, sr / 8 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        if (Build.VERSION.SDK_INT >= 34) runCatching { AudioTrack.Builder::class.java.getMethod("setContext", Context::class.java).invoke(b, ctx) }
        val t = b.build()
        runCatching { t.setBufferSizeInFrames(maxOf(sr * TRACK_TARGET_MS / 1000, min / 4)) }
        return t
    }

    private fun loop(r: AudioRecord, t: AudioTrack?) {
        val n = sr * BLOCK_FRAMES_MS / 1000
        val st = ShortArray(n * 2); val mono = FloatArray(n)
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            r.startRecording()
            t?.play()
            var silentLogged = false
            var trackOk = t != null
            while (running) {
                val k = r.read(st, 0, st.size)
                if (k < 0) { status = AccCapture.ST_FAIL; note = "read=$k"; log('W', "伴奏抓取（Quve 方式）：read 返回 $k，停止"); break }
                if (k == 0) continue
                if (trackOk) {
                    val w = t!!.write(st, 0, k, AudioTrack.WRITE_NON_BLOCKING)
                    if (w < 0) { trackOk = false; renderKept = false; log('W', "伴奏抓取（Quve 方式）：回放 write=$w，改由耳返播放") }
                }
                val f = k / 2
                var any = false
                for (i in 0 until f) { val a = st[2 * i]; val b = st[2 * i + 1]; mono[i] = (a + b) / 65536f; if (a.toInt() != 0 || b.toInt() != 0) any = true }
                ring.write(mono, f)
                val now = System.nanoTime()
                if (any) { lastSoundNs = now; heard = true; if (status == AccCapture.ST_SILENT) status = AccCapture.ST_RUN; silentLogged = false }
                else if (now - lastSoundNs > 3_000_000_000L && playing.get(now)) {
                    status = AccCapture.ST_SILENT
                    if (!silentLogged) { silentLogged = true; log('W', "伴奏抓取（Quve 方式）：有媒体在播放但 3 s 内抓到的全是 0") }
                }
            }
        } catch (e: Throwable) { status = AccCapture.ST_FAIL; note = "${e.javaClass.simpleName}: ${e.message}"; log('W', "伴奏抓取（Quve 方式）线程出错：$note") }
        finally { runCatching { r.stop() }; runCatching { t?.pause(); t?.flush() } }
    }

    override fun read(dst: FloatArray, n: Int): Boolean {
        if (!running) return false
        ring.read(dst, n, sr / 5, sr / 25)
        return true
    }

    @Synchronized override fun stop() {
        running = false
        thread?.let { runCatching { it.join(300) } }; thread = null
        rec?.let { runCatching { it.release() } }; rec = null
        track?.let { runCatching { it.release() } }; track = null
        policy?.let { unregister(it) }; policy = null
        if (status != AccCapture.ST_FAIL) status = AccCapture.ST_IDLE
    }
}
