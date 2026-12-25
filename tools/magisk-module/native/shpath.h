// MicMask — GPL-3.0-or-later
// 进程内供音：ShadowHook 走哪条路（纯逻辑，不依赖 Android，主机单测 hosttest/shpath_test.cpp）。
//
// 背景：ShadowHook 维护者在 bytedance/android-inline-hook#109 说明「一个进程里只能有一份 libshadowhook.so」
// （它有全局资源并改 linker，两份同时跑会冲突，#109 里第二份 shadowhook_init 在 soinfo_call_constructors 代理里死循环），
// 建议后来者加载已有的那份。抖音等字节系应用自带 ShadowHook（推断，未拆包核对），我们以前在 preAppSpecialize 就
// 初始化内嵌的一份（静态链接、符号隐藏），正好是「一个进程两份」。
//
// 路径：
//   内嵌（PLAN_EMBEDDED）：非字节系应用，和构建 5 一样，preAppSpecialize 初始化内嵌 ShadowHook。
//   推迟（PLAN_DEFER）   ：字节系应用。启动时不初始化内嵌 ShadowHook、不装 inline hook，只用 Zygisk 的 JNI 挂钩接管
//                          Java AudioRecord；后台等应用自己的 ShadowHook 初始化完成，再借用它装 inline hook（复用）；
//                          等不到 / 它不能借用时停在只挂 Java 录音（JNI-only）。字节系应用任何时候都不初始化内嵌的那份。
// 包名名单与 App 侧 inject/ByteFamily.kt 一致（JVM 单测 ByteFamilyTest 直接读本文件核对）。
#pragma once
#include <cstdlib>
#include <cstring>

namespace mm {

enum ShPlan : int { PLAN_EMBEDDED = 0, PLAN_DEFER = 1 };

// 字节系包名前缀（按包名去掉 :进程后缀后判断）。名单来自公开包名，属推断，可能不全。
// BYTE_FAMILY_BEGIN（ByteFamilyTest 按这两个标记之间的字符串核对，改名单时两边一起改）
inline const char* const kByteFamily[] = {
    "com.ss.android",            // 抖音 / 抖音极速版 / 抖音火山版 / 今日头条 / 西瓜视频 / 懂车帝 / 飞书 等（com.ss.android.*）
    "com.bytedance",             // 字节自有工具与 SDK 宿主
    "com.zhiliaoapp",            // TikTok / TikTok Lite
    "com.larus",                 // 豆包
    "com.larksuite",             // Lark 海外版
    "com.dragon.read",           // 番茄小说
    "com.xs.fm",                 // 番茄畅听
    "com.lemon.lv",              // 剪映
    "com.phoenix.read",          // 红果短剧
};
// BYTE_FAMILY_END

/** base = 包名（不含 :进程后缀）；等于某前缀，或以「前缀.」开头 → 字节系 */
inline bool byteFamily(const char* base) {
    if (!base || !*base) return false;
    for (const char* p : kByteFamily) {
        const size_t n = strlen(p);
        if (strncmp(base, p, n) == 0 && (base[n] == 0 || base[n] == '.' || base[n] == ':')) return true;
    }
    return false;
}

inline ShPlan planFor(const char* base) { return byteFamily(base) ? PLAN_DEFER : PLAN_EMBEDDED; }

// ShadowHook 常量（v1.0.x 与 v2.0.x 相同的部分）
constexpr int SH_ERRNO_OK = 0, SH_ERRNO_UNINIT = 2;
constexpr int SH_MODE_SHARED = 0, SH_MODE_UNIQUE = 1, SH_MODE_MULTI = 2;
constexpr unsigned SH_HOOK_WITH_MULTI_MODE = 4;   // v2 的 *_2 接口 flags

/** shadowhook_get_version() 形如 "shadowhook version 2.0.1"（v1 / v2 都是这个格式）→ 主版本；认不出 → 0 */
inline int shMajor(const char* v) {
    if (!v) return 0;
    for (const char* p = v; *p; ++p)
        if (*p >= '0' && *p <= '9' && (p == v || p[-1] == ' ' || p[-1] == 'v')) return atoi(p);
    return 0;
}

enum ShAct : int { ACT_WAIT = 0, ACT_REUSE_MULTI = 1, ACT_REUSE_PLAIN = 2, ACT_JNI_ONLY = 3 };
enum ShWhy : int { WHY_NONE = 0, WHY_NO_HOST = 1, WHY_HOST_UNINIT = 2, WHY_HOST_INIT_ERR = 3, WHY_HOST_SHARED = 4 };

struct ShState {
    bool found = false;       // 进程里找到了导出 ShadowHook 接口的库
    int initErrno = SH_ERRNO_UNINIT;  // 对方 shadowhook_get_init_errno()
    int major = 0;            // 对方主版本（shMajor）
    bool hasV2Api = false;    // 对方导出 shadowhook_hook_sym_name_2
    int mode = -1;            // 对方 shadowhook_get_mode()；没有这个导出 = -1
    bool timedOut = false;    // 等待期已过
};
struct ShDecision { ShAct act; ShWhy why; };

/**
 * 字节系（PLAN_DEFER）每次检查时的决定：
 *   没找到 / 对方还没初始化：等待期内 WAIT，过了 JNI_ONLY（可重试：之后应用开始录音时再看一次）
 *   对方初始化失败：JNI_ONLY（不重试；也不初始化内嵌的，免得两份）
 *   v2（有 *_2 接口）：用 multi 模式借用（和对方 shared / multi 的代理共存，代理里直接调 orig，和我们现有代理写法一致）
 *   v1 或没有 *_2：对方默认 unique / multi 才能借用（代理直接调 orig）；shared 模式要求代理用 CALL_PREV + POP_STACK，
 *     我们的代理不是这么写的 → JNI_ONLY
 */
inline ShDecision shDecide(const ShState& s) {
    if (!s.found) return s.timedOut ? ShDecision{ACT_JNI_ONLY, WHY_NO_HOST} : ShDecision{ACT_WAIT, WHY_NONE};
    if (s.initErrno == SH_ERRNO_UNINIT) return s.timedOut ? ShDecision{ACT_JNI_ONLY, WHY_HOST_UNINIT} : ShDecision{ACT_WAIT, WHY_NONE};
    if (s.initErrno != SH_ERRNO_OK) return {ACT_JNI_ONLY, WHY_HOST_INIT_ERR};
    if (s.hasV2Api && s.major >= 2) return {ACT_REUSE_MULTI, WHY_NONE};
    if (s.mode == SH_MODE_UNIQUE || s.mode == SH_MODE_MULTI) return {ACT_REUSE_PLAIN, WHY_NONE};
    return {ACT_JNI_ONLY, WHY_HOST_SHARED};
}

/** JNI_ONLY 之后应用开始录音时还值得再查一次（对方可能晚加载 / 晚初始化） */
inline bool shRetriable(ShWhy w) { return w == WHY_NO_HOST || w == WHY_HOST_UNINIT; }

inline const char* shWhyName(ShWhy w) {
    switch (w) {
        case WHY_NO_HOST: return "no_host";
        case WHY_HOST_UNINIT: return "host_uninit";
        case WHY_HOST_INIT_ERR: return "host_init_err";
        case WHY_HOST_SHARED: return "host_shared_v1";
        default: return "none";
    }
}

/** 等待节奏：前 30 s 每 250 ms 查一次（应用一般在 Application 初始化阶段就 init ShadowHook） */
constexpr int SH_WAIT_TOTAL_MS = 30000, SH_WAIT_STEP_MS = 250;
/** JNI_ONLY（可重试）后，应用开始录音时最多再查这么多次 */
constexpr int SH_LATE_TRIES = 3;

}  // namespace mm
