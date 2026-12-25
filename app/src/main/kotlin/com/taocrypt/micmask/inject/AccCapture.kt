package com.taocrypt.micmask.inject

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build

/**
 * test13：伴奏来源 A —— 在注入进程（shell / root / priv-app）里用 AudioPolicy 注册一个「播放器」回环混音（AudioMix，MIX_TYPE_PLAYERS），
 * 按用途抓 USAGE_MEDIA / GAME / UNKNOWN 的播放，可选只抓指定 App（uid 规则），默认排除 MicMask、shell 自己和目标聊天 App（防回环）。
 * 路由标志先试 LOOP_BACK|RENDER（抓到的同时本机照常外放 / 进耳机，需 Android 13+），不行再试指定当前输出设备，
 * 最后退回只 LOOP_BACK（本机不再出原声 → [renderKept] = false，调音台把抓到的伴奏自动混进耳返，用户仍能听到）。
 * 抓取线程把立体声混成单声道写进 [FloatSpsc]，注入线程每块 [read]。
 * test14：设置「伴奏抓取方式」里叫「scrcpy 方式」；另一条是 [AccCaptureQuve]（只 LOOP_BACK + 本进程回放），自动模式两条互为回退（AccCapSwitch）。
 * 思路参考 scrcpy 的 playback 音频源（Apache-2.0，https://github.com/Genymobile/scrcpy），代码自写；均未在真机验证。
 */
class AccCapture(private val sr: Int, private val log: (Char, String) -> Unit) : AccSource {
    companion object {
        const val ST_IDLE = 0; const val ST_RUN = 1; const val ST_SILENT = 2; const val ST_FAIL = 3
    }
    override val path = AccCapPath.SCRCPY
    private val ring = FloatSpsc(sr)
    @Volatile override var status = ST_IDLE; private set
    @Volatile override var note = ""; private set
    @Volatile override var renderKept = true; private set
    @Volatile override var heard = false; private set
    private var exUids = IntArray(0)
    private var incUids = IntArray(0)
    @Volatile private var running = false
    private var policy: Any? = null
    private var rec: AudioRecord? = null
    private var thread: Thread? = null
    private var am: AudioManager? = null
    /** 抓到的非零样本时刻（判断「App 禁止捕获 / DRM」用） */
    @Volatile private var lastSoundNs = 0L

    /** Binder 线程：注册并开始抓取；失败返回原因 */
    @Synchronized override fun start(ctx: Context, audioManager: AudioManager, include: IntArray, exclude: IntArray): String? {
        stop()
        am = audioManager; exUids = exclude; incUids = include
        val I = Integer.TYPE
        val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleB = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val mixB = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
        val polB = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        fun rule(): Any {
            val rb = ruleB.getConstructor().newInstance()
            runCatching { ruleB.getMethod("setTargetMixRole", I).invoke(rb, ruleCls.getField("MIX_ROLE_PLAYERS").getInt(null)) }
            val usage = ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
            for (u in intArrayOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)) {
                val a = AudioAttributes.Builder().setUsage(u).build()
                ruleB.getMethod("addMixRule", I, Any::class.java).invoke(rb, usage, a)
            }
            val ruleUid = ruleCls.getField("RULE_MATCH_UID").getInt(null)
            if (include.isNotEmpty()) for (u in include) ruleB.getMethod("addMixRule", I, Any::class.java).invoke(rb, ruleUid, Integer.valueOf(u))
            else for (u in exclude) runCatching { ruleB.getMethod("excludeMixRule", I, Any::class.java).invoke(rb, ruleUid, Integer.valueOf(u)) }
            return ruleB.getMethod("build").invoke(rb)!!
        }
        val fmt = AudioFormat.Builder().setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val loop = mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null)
        val render = mixCls.getField("ROUTE_FLAG_RENDER").getInt(null)
        val errs = ArrayList<String>()
        // 1) LOOP_BACK|RENDER 不指定设备（Android 13+）；2) 指定当前媒体输出设备；3) 只 LOOP_BACK
        val outDev = runCatching { pickOutput(audioManager) }.getOrNull()
        val ways = ArrayList<Pair<String, Int>>()
        if (Build.VERSION.SDK_INT >= 33) ways += "loopback+render" to (loop or render)
        if (outDev != null) ways += "loopback+render@dev" to (loop or render)
        ways += "loopback" to loop
        for ((name, flags) in ways) {
            try {
                val mb = mixB.getConstructor(ruleCls).newInstance(rule())
                mixB.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
                mixB.getMethod("setRouteFlags", I).invoke(mb, flags)
                if (name.endsWith("@dev")) mixB.getMethod("setDevice", android.media.AudioDeviceInfo::class.java).invoke(mb, outDev)
                val mix = mixB.getMethod("build").invoke(mb)
                val pb = polB.getConstructor(Context::class.java).newInstance(ctx)
                polB.getMethod("addMix", mixCls).invoke(pb, mix)
                val pol = polB.getMethod("build").invoke(pb)
                val rc = AudioManager::class.java.getMethod("registerAudioPolicy", polCls).invoke(audioManager, pol) as Int
                if (rc != 0) { errs += "$name: registerAudioPolicy=$rc"; continue }
                val r = runCatching { polCls.getMethod("createAudioRecordSink", mixCls).invoke(pol, mix) as AudioRecord? }.getOrNull()
                if (r == null || r.state != AudioRecord.STATE_INITIALIZED) {
                    errs += "$name: createAudioRecordSink state=${r?.state}"
                    runCatching { r?.release() }
                    runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", polCls).invoke(audioManager, pol) }
                    continue
                }
                policy = pol; rec = r; renderKept = flags and render != 0
                note = name
                break
            } catch (t: Throwable) {
                val e = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
                errs += "$name: ${e.javaClass.simpleName}: ${e.message}"
            }
        }
        val r = rec
        if (r == null) { status = ST_FAIL; note = errs.joinToString("；"); log('W', "伴奏抓取：注册失败（$note）"); return note }
        log('I', "伴奏抓取：$note（本机原声${if (renderKept) "保留" else "被接走，改由耳返播放"}）范围=${if (include.isNotEmpty()) "uid " + include.joinToString(",") else "媒体/游戏/未知，排除 uid " + exclude.joinToString(",")}" +
            if (errs.isNotEmpty()) "；之前失败：${errs.joinToString("；")}" else "")
        ring.clear(); running = true; heard = false; status = ST_RUN; lastSoundNs = System.nanoTime()
        thread = Thread({ loop(r) }, "micmask-acc-cap").apply { isDaemon = true; start() }
        return null
    }

    private fun pickOutput(am: AudioManager): android.media.AudioDeviceInfo? {
        val pref = intArrayOf(android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        for (t in pref) devs.firstOrNull { it.type == t }?.let { return it }
        return null
    }

    private fun loop(r: AudioRecord) {
        val n = sr / 100
        val st = ShortArray(n * 2); val mono = FloatArray(n)
        try {
            r.startRecording()
            var silentLogged = false
            while (running) {
                val k = r.read(st, 0, st.size)
                if (k < 0) { status = ST_FAIL; note = "read=$k"; log('W', "伴奏抓取：read 返回 $k，停止"); break }
                val f = k / 2
                var any = false
                for (i in 0 until f) { val v = (st[2 * i] + st[2 * i + 1]) / 65536f; mono[i] = v; if (st[2 * i].toInt() != 0 || st[2 * i + 1].toInt() != 0) any = true }
                ring.write(mono, f)
                val now = System.nanoTime()
                if (any) { lastSoundNs = now; heard = true; if (status == ST_SILENT) status = ST_RUN; silentLogged = false }
                else if (now - lastSoundNs > 3_000_000_000L && playing.get(now)) {
                    // 有媒体在放、我们却一直抓到纯 0：多半是该 App 禁止被捕获（allowAudioPlaybackCapture=false / DRM）或没匹配上
                    status = ST_SILENT
                    if (!silentLogged) { silentLogged = true; log('W', "伴奏抓取：有媒体在播放但 3 s 内抓到的全是 0（该 App 可能禁止被捕获 / DRM，或不在抓取范围）") }
                }
            }
        } catch (t: Throwable) { status = ST_FAIL; note = "${t.javaClass.simpleName}: ${t.message}"; log('W', "伴奏抓取线程出错：$note") }
        finally { runCatching { r.stop() } }
    }
    /** test14：先按播放配置看「别的 App」在不在放（耳返也是 USAGE_MEDIA，isMusicActive 会一直 true），读不到再退回 isMusicActive */
    private val playing = AccPlayWatch.Throttle { musicActive() }
    private fun musicActive(): Boolean = AccPlayWatch.othersPlaying(am, exUids, incUids) ?: runCatching { am?.isMusicActive == true }.getOrDefault(false)

    /** 注入线程：读一块；目标积压 40 ms，超过 200 ms 丢旧的。返回 false = 没在抓 */
    override fun read(dst: FloatArray, n: Int): Boolean {
        if (!running) return false
        ring.read(dst, n, sr / 5, sr / 25)
        return true
    }

    @Synchronized override fun stop() {
        running = false
        thread?.let { runCatching { it.join(300) } }; thread = null
        rec?.let { runCatching { it.release() } }; rec = null
        policy?.let { p -> runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy")).invoke(am, p) } }
        policy = null
        if (status != ST_FAIL) status = ST_IDLE
    }
}
