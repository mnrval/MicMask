/*
 * MicMask — GPL-3.0-or-later
 *
 * 进程内供音（模块构建 6 起）：字节系应用名单。与模块 tools/magisk-module/native/shpath.h 的 kByteFamily 一致
 * （JVM 单测 ByteFamilyTest 直接读那个头文件核对）。
 * 这些应用自带 ShadowHook（推断，未逐个拆包核对），而一个进程里只能有一份 ShadowHook（bytedance/android-inline-hook#109），
 * 所以模块在它们里面不初始化自己内嵌的那份：先只接管 Java 录音，等应用自带的 ShadowHook 就绪后再借用它补齐其余录音方式。
 * App 侧只用来在「进程内供音目标应用」里给这些应用加提示。
 *
 * 纯逻辑（不依赖 Android、不调 tr()）。
 */
package com.taocrypt.micmask.inject

object ByteFamily {
    /** 包名前缀：等于它，或以「它.」开头算字节系（与 shpath.h 同序） */
    val PREFIXES: List<String> = listOf(
        "com.ss.android",            // 抖音 / 抖音极速版 / 抖音火山版 / 今日头条 / 西瓜视频 / 懂车帝 / 飞书 等
        "com.bytedance",
        "com.zhiliaoapp",            // TikTok
        "com.larus",                 // 豆包
        "com.larksuite",             // Lark
        "com.dragon.read",           // 番茄小说
        "com.xs.fm",                 // 番茄畅听
        "com.lemon.lv",              // 剪映
        "com.phoenix.read",          // 红果短剧
    )

    /** [name] 是包名、进程名（a.b.c:remote）或白名单条目（a.b.c@userId） */
    fun isByteFamily(name: String): Boolean {
        val base = name.trim().substringBefore(':').substringBefore('@')
        if (base.isEmpty()) return false
        return PREFIXES.any { base == it || base.startsWith("$it.") }
    }
}
