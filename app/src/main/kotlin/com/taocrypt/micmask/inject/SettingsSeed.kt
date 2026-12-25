package com.taocrypt.micmask.inject

import android.os.Binder
import android.os.IBinder

/**
 * fb-0054（Xiaomi 24031PN0DC / HyperOS Android 15，alpha.17）：注入进程里 AudioRecord.startRecording() 直接抛
 * 「SecurityException: Given calling package android does not match caller's uid 2000」，实时变声一开始就失败。
 * 调用栈：startRecording → com.miui.enterprise.RestrictionsHelper.hasRestriction → EnterpriseSettings.getInt
 * → Settings.Secure.getIntForUser → ContentResolver.acquireProvider("settings") → IActivityManager.getContentProvider。
 * 注入进程是 app_process 起的（ActivityThread.systemMain），进程里的 Context 包名是 "android"，而进程 uid 是 2000（shell），
 * AMS 校验「调用包名属于调用 uid」失败；而且 systemMain 的 ApplicationThread 没登记到 AMS，普通 acquireProvider 本来也走不通。
 *
 * 处理：只在 startRecording 抛出这个异常时（不影响其他机型），用 getContentProviderExternal（ShellMain 交 binder 用的同一个接口，shell 可用）拿到 settings 的
 * IContentProvider，填进 Settings.Secure / Global / System 的 sProviderHolder.mContentProvider，之后进程里读设置
 * 不再走 acquireProvider。读系统设置时 SettingsProvider 对 uid < 10000 的调用方不校验包名（读码 AOSP，HyperOS 未核实）。
 * 失败不影响原流程（只是和以前一样）。
 */
object SettingsSeed {
    /** 外部 provider 引用的令牌，进程活着就一直持有（不 remove） */
    private val token = Binder()
    @Volatile private var done = false

    /** 返回给日志看的结果，例如「Secure,Global,System 已预置」或「跳过：…」 */
    @Synchronized
    fun seed(): String {
        if (done) return "已预置过"
        return runCatching {
            val sm = Class.forName("android.os.ServiceManager")
            val amBinder = sm.getMethod("getService", String::class.java).invoke(null, "activity") as IBinder
            val am = Class.forName("android.app.IActivityManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, amBinder)!!
            val get = am.javaClass.methods.first { it.name == "getContentProviderExternal" }
            val userId = android.os.Process.myUid() / 100000
            val holder = when (get.parameterTypes.size) {
                4 -> get.invoke(am, "settings", userId, token, "micmask-settings")
                else -> get.invoke(am, "settings", userId, token)
            } ?: return "跳过：拿不到 settings provider"
            val provider = holder.javaClass.getField("provider").get(holder) ?: return "跳过：settings provider 为空"
            val ok = mutableListOf<String>()
            for (name in listOf("Secure", "Global", "System")) runCatching {
                val cls = Class.forName("android.provider.Settings\$$name")
                val f = cls.getDeclaredField("sProviderHolder").apply { isAccessible = true }
                val h = f.get(null) ?: return@runCatching
                val cp = h.javaClass.getDeclaredField("mContentProvider").apply { isAccessible = true }
                if (cp.get(h) == null) cp.set(h, provider)
                ok += name
            }
            done = ok.isNotEmpty()
            if (ok.isEmpty()) "跳过：找不到 Settings 的 provider 缓存字段" else "${ok.joinToString(",")} 已预置"
        }.getOrElse { "跳过：${it.javaClass.simpleName}: ${it.message}" }
    }

    /** startRecording 等抛的是不是这个问题（包名 android 与 uid 不符） */
    fun isPkgUidMismatch(t: Throwable?): Boolean {
        var e = t
        while (e != null) {
            if (e is SecurityException && e.message?.contains("does not match caller's uid") == true) return true
            e = e.cause
        }
        return false
    }
}
