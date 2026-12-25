package com.taocrypt.micmask.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/** 安装包元数据摘要（纯逻辑部分，可单测）。 */
internal object PkgMeta {
    const val REF = "a4c0eec5b98a245332b5bcfe48f1b3b925e3dac87dbffd9b8f4286918b143ca4"
    val REFS: Set<String> = setOf(REF)

    /** [cur]：当前条目；[hist]：历史条目（含当前，可为空） */
    data class Info(val cur: List<String>, val hist: List<String> = emptyList())

    /** 日志短码 */
    enum class Kind(val code: String) { A("a"), B("b"), D("d"), U("u") }

    fun hex(der: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun norm(s: String): String = s.filter { it.isLetterOrDigit() }.lowercase()

    /** [info] 为 null 表示没读到 */
    fun kind(dbg: Boolean, info: Info?, refs: Set<String> = REFS): Kind {
        if (dbg) return Kind.D
        if (info == null) return Kind.U
        val cur = info.cur.map(::norm).filter { it.isNotEmpty() }
        val hist = info.hist.map(::norm).filter { it.isNotEmpty() }
        if (cur.isEmpty() && hist.isEmpty()) return Kind.U
        val r = refs.map(::norm).toSet()
        return if (cur.any { it in r } || hist.any { it in r }) Kind.A else Kind.B
    }

    fun flagged(k: Kind) = k == Kind.B

    /** 启动提示：只看 [k] 与启动门槛 [ready]，不参与版本比较 */
    fun notice(k: Kind, ready: Boolean) = flagged(k) && ready

    /** 日志一行（短码） */
    fun line(k: Kind, err: Throwable? = null) = "pm:" + k.code + (err?.let { " " + it.javaClass.simpleName } ?: "")
}

/** 启动次数与首次启动时间（纯逻辑部分，可单测） */
internal object LaunchTally {
    const val MIN_COUNT = 3
    const val MIN_AGE_MS = 24L * 3600 * 1000

    data class T(val count: Int, val first: Long)

    /** 记一次冷启动 */
    fun bump(t: T, now: Long) = T(t.count + 1, if (t.first <= 0L) now else t.first)

    /** 两个门槛都满足才为 true；时钟回拨（now < first）视为未满 */
    fun ready(t: T, now: Long, minCount: Int = MIN_COUNT, minAge: Long = MIN_AGE_MS) =
        t.first > 0L && t.count >= minCount && now - t.first >= minAge
}

/** 读取安装包元数据（Android 9+ 用 signingInfo，含历史；更早的系统用旧接口） */
internal object PkgMetaSource {
    @Suppress("DEPRECATION")
    fun read(ctx: Context): PkgMeta.Info {
        val pm = ctx.packageManager
        val pkg = ctx.packageName
        if (Build.VERSION.SDK_INT >= 28) {
            val si = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
                ?: throw IllegalStateException("si")
            val cur = si.apkContentsSigners.orEmpty().map { PkgMeta.hex(it.toByteArray()) }
            val hist = if (si.hasMultipleSigners()) emptyList()
                else si.signingCertificateHistory.orEmpty().map { PkgMeta.hex(it.toByteArray()) }
            return PkgMeta.Info(cur, hist)
        }
        val s = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures ?: throw IllegalStateException("s")
        return PkgMeta.Info(s.map { PkgMeta.hex(it.toByteArray()) })
    }
}
