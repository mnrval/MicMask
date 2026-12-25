package com.taocrypt.micmask.inject

import android.media.audiofx.AudioEffect
import java.util.UUID

/**
 * test19 实验「关闭对方录音的系统降噪 / 回声消除」：在注入进程（shell）里对目标录音 App 的录音 session 创建 AEC / NS / AGC 的
 * AudioEffect 句柄（反射用高优先级构造，失败退回 AcousticEchoCanceler.create 等），拿到控制权就 setEnabled(false)。
 * 控制被抢回 / 被重新打开时按监听重试（每个效果最多 [MAX_RETRY] 次）。关开关、停止变声、session 结束、注入进程清理时 release
 * （释放即交回控制，系统 / App 原来的设置恢复，不残留）。App 在自己进程里做的降噪关不掉。
 * 所有调用都在构造时给的线程（[sync] / [releaseAll] 的调用方，需带 Looper，以便收到效果回调）里执行，异常只记日志。
 */
class PreprocOff(private val log: (Char, String) -> Unit) {
    companion object {
        const val MAX_RETRY = 5
        private val TYPE_NULL = UUID.fromString("ec7178ec-e5e1-4432-a3f4-4657e6795210")
        val KINDS = listOf("AEC", "NS", "AGC")
    }
    private class H(val kind: String, val fx: AudioEffect, var retries: Int = 0)
    private val held = LinkedHashMap<Int, MutableList<H>>()

    private fun typeOf(kind: String): UUID = when (kind) { "AEC" -> AudioEffect.EFFECT_TYPE_AEC; "NS" -> AudioEffect.EFFECT_TYPE_NS; else -> AudioEffect.EFFECT_TYPE_AGC }

    /** 高优先级句柄：隐藏构造 AudioEffect(type, uuid, priority, session)；不行就用公开的 create(session)（默认优先级） */
    private fun create(kind: String, session: Int): Pair<AudioEffect?, String> {
        val viaReflect = runCatching {
            val c = AudioEffect::class.java.getDeclaredConstructor(UUID::class.java, UUID::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            c.isAccessible = true
            c.newInstance(typeOf(kind), TYPE_NULL, Int.MAX_VALUE, session) as AudioEffect
        }
        viaReflect.getOrNull()?.let { return it to "高优先级" }
        val e1 = viaReflect.exceptionOrNull()?.let { (it.cause ?: it).javaClass.simpleName + ":" + (it.cause ?: it).message }
        val pub = runCatching {
            when (kind) {
                "AEC" -> android.media.audiofx.AcousticEchoCanceler.create(session)
                "NS" -> android.media.audiofx.NoiseSuppressor.create(session)
                else -> android.media.audiofx.AutomaticGainControl.create(session)
            }
        }
        return pub.getOrNull() to "默认优先级（高优先级失败：$e1）${pub.exceptionOrNull()?.let { "；公开接口也失败：${it.message}" } ?: ""}"
    }

    /**
     * 让持有的句柄与当前目标 session 一致：[on] 为假 → 全部释放；新 session → 对 [kinds]（dumpsys 里看到挂了的，空 = 三种都试）创建并关掉；
     * 已结束的 session → 释放。[label] 给日志用（session → 包名）。
     */
    fun sync(on: Boolean, sessions: Map<Int, String>, kinds: Map<Int, Set<String>>) {
        if (!on) { releaseAll("开关已关或不在抓取伴奏"); return }
        for (s in held.keys.toList()) if (s !in sessions) release(s, "录音会话结束")
        for ((s, pkg) in sessions) {
            if (s <= 0 || s in held) continue
            val ks = kinds[s]?.filter { it in KINDS }?.ifEmpty { null } ?: KINDS
            val list = ArrayList<H>()
            for (k in ks) runCatching {
                val (fx, how) = create(k, s)
                if (fx == null) { log('W', "关闭系统预处理：$pkg session=$s $k 创建失败（$how）"); return@runCatching }
                val h = H(k, fx)
                val was = runCatching { fx.enabled }.getOrNull()
                val ctl = runCatching { fx.hasControl() }.getOrDefault(false)
                val r = if (ctl) runCatching { fx.setEnabled(false) }.getOrElse { -999 } else null
                val now = runCatching { fx.enabled }.getOrNull()
                log('I', "关闭系统预处理：$pkg session=$s $k 创建成功（$how）hasControl=$ctl 原 enabled=$was 设后 enabled=$now${if (r != null && r != 0) " setEnabled 返回 $r" else ""}")
                runCatching {
                    fx.setControlStatusListener { e, granted ->
                        if (granted && h.retries < MAX_RETRY) { h.retries++; val rr = runCatching { e.setEnabled(false) }.getOrElse { -999 }; log('I', "关闭系统预处理：$pkg session=$s $k 重新拿到控制，再关（第 ${h.retries} 次，返回 $rr）") }
                        else if (!granted) log('W', "关闭系统预处理：$pkg session=$s $k 控制被抢走")
                    }
                    fx.setEnableStatusListener { e, en ->
                        if (en && h.retries < MAX_RETRY && runCatching { e.hasControl() }.getOrDefault(false)) { h.retries++; val rr = runCatching { e.setEnabled(false) }.getOrElse { -999 }; log('I', "关闭系统预处理：$pkg session=$s $k 被重新打开，再关（第 ${h.retries} 次，返回 $rr）") }
                    }
                }
                list += h
            }.onFailure { log('W', "关闭系统预处理：$pkg session=$s $k 出错：${it.message}") }
            held[s] = list
        }
    }

    private fun release(s: Int, why: String) {
        val l = held.remove(s) ?: return
        for (h in l) runCatching { h.fx.release() }
        if (l.isNotEmpty()) log('I', "关闭系统预处理：释放 session=$s 的 ${l.joinToString("/") { it.kind }}（$why），控制交回")
    }

    fun releaseAll(why: String) { for (s in held.keys.toList()) release(s, why) }
    val holding: Boolean get() = held.isNotEmpty()
}
