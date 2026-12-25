// 主机单测：路径选择（shpath.h）与找宿主 ShadowHook（shhost.cpp，用假库 fake_shadowhook.c）。
// 用法见 run_sh_tests.sh（zig c++ 或 clang++ 均可）。
#include "../shpath.h"
#include "../shhost.h"
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
using namespace mm;
static int fails = 0;
static void chk(bool c, const char* m) { printf("%s %s\n", c ? "PASS" : "FAIL", m); if (!c) fails++; }

static ShState st(bool found, int ie, int major, bool v2, int mode, bool to) {
    ShState s; s.found = found; s.initErrno = ie; s.major = major; s.hasV2Api = v2; s.mode = mode; s.timedOut = to; return s;
}

int main(int argc, char** argv) {
    setvbuf(stdout, nullptr, _IONBF, 0);
    // 包名判定
    chk(byteFamily("com.ss.android.ugc.aweme"), "抖音");
    chk(byteFamily("com.ss.android.ugc.aweme.lite"), "抖音极速版");
    chk(byteFamily("com.ss.android.ugc.live"), "抖音火山版");
    chk(byteFamily("com.zhiliaoapp.musically"), "TikTok");
    chk(byteFamily("com.larus.nova"), "豆包");
    chk(byteFamily("com.dragon.read"), "番茄小说（整名）");
    chk(!byteFamily("com.dragon.reader"), "前缀不跨词：com.dragon.reader 不算");
    chk(!byteFamily("com.ss.androidx"), "前缀不跨词：com.ss.androidx 不算");
    chk(!byteFamily("com.tencent.mm"), "微信不算");
    chk(!byteFamily(""), "空串不算");
    chk(!byteFamily(nullptr), "nullptr 不算");
    chk(planFor("com.ss.android.ugc.aweme") == PLAN_DEFER && planFor("com.tencent.mobileqq") == PLAN_EMBEDDED, "planFor");
    // 版本解析
    chk(shMajor("shadowhook version 2.0.1") == 2, "版本 2.0.1");
    chk(shMajor("shadowhook version 1.0.10") == 1, "版本 1.0.10");
    chk(shMajor("2.1.0") == 2, "裸版本号");
    chk(shMajor(nullptr) == 0 && shMajor("x") == 0, "认不出 = 0");
    // 决定
    ShDecision d;
    d = shDecide(st(false, 2, 0, false, -1, false)); chk(d.act == ACT_WAIT, "没找到、等待期内 → 等");
    d = shDecide(st(false, 2, 0, false, -1, true)); chk(d.act == ACT_JNI_ONLY && d.why == WHY_NO_HOST && shRetriable(d.why), "没找到、超时 → JNI-only（可重试）");
    d = shDecide(st(true, 2, 2, true, 0, false)); chk(d.act == ACT_WAIT, "找到但未初始化 → 等");
    d = shDecide(st(true, 2, 2, true, 0, true)); chk(d.act == ACT_JNI_ONLY && d.why == WHY_HOST_UNINIT && shRetriable(d.why), "未初始化、超时 → JNI-only（可重试）");
    d = shDecide(st(true, 12, 2, true, 0, false)); chk(d.act == ACT_JNI_ONLY && d.why == WHY_HOST_INIT_ERR && !shRetriable(d.why), "对方初始化失败 → JNI-only（不重试）");
    d = shDecide(st(true, 0, 2, true, 0, false)); chk(d.act == ACT_REUSE_MULTI, "v2 shared 默认 → multi 借用");
    d = shDecide(st(true, 0, 2, true, 1, false)); chk(d.act == ACT_REUSE_MULTI, "v2 unique 默认 → multi 借用");
    d = shDecide(st(true, 0, 1, false, 1, false)); chk(d.act == ACT_REUSE_PLAIN, "v1 unique → 普通接口借用");
    d = shDecide(st(true, 0, 1, false, 0, false)); chk(d.act == ACT_JNI_ONLY && d.why == WHY_HOST_SHARED, "v1 shared → JNI-only");
    d = shDecide(st(true, 0, 1, false, -1, false)); chk(d.act == ACT_JNI_ONLY, "v1 没有 get_mode → JNI-only");
    d = shDecide(st(true, 0, 2, false, 2, false)); chk(d.act == ACT_REUSE_PLAIN, "没有 *_2 但默认 multi → 普通接口");

    // hash 函数（标准值）
    chk(gnuHash("") == 5381 && gnuHash("printf") == 0x156b2bb8u, "GNU hash");
    chk(sysvHash("printf") == 0x077905a6u, "SysV hash");
    // 真实库里查导出（glibc 的 libc）
    void* p = findExport("libc.so.6", "printf");
    chk(p != nullptr && p == dlsym(RTLD_DEFAULT, "printf"), "在 libc 里按 .dynsym 查到 printf（与 dlsym 一致）");

    HostSh h; int n = -1;
    chk(!findHostSh(&h, (const void*)&main, &n) && n == 0, "没加载假库时找不到");
    for (int i = 1; i < argc; ++i) {
        void* lib = dlopen(argv[i], RTLD_NOW | RTLD_LOCAL);
        chk(lib != nullptr, argv[i]);
        if (!lib) continue;
        auto set = reinterpret_cast<void (*)(int, int)>(dlsym(lib, "fake_set"));
        HostSh x; int cnt = 0;
        bool ok = findHostSh(&x, (const void*)&main, &cnt);
        chk(ok && cnt == 1, "找到假 ShadowHook，且只有一份");
        chk(ok && x.get_init_errno && x.get_init_errno() == 2, "未初始化 errno=2");
        set(0, 1);
        chk(ok && x.get_init_errno() == 0 && x.get_mode && x.get_mode() == 1, "初始化后 errno=0 mode=1");
        const bool v1 = strstr(argv[i], "v1") != nullptr;
        chk(ok && shMajor(x.get_version()) == (v1 ? 1 : 2), "版本号");
        chk(ok && ((x.hook_sym_name_2 != nullptr) == !v1), "*_2 接口有无与版本一致");
        void* orig = nullptr;
        chk(ok && x.hook_sym_name("libx.so", "f", (void*)&main, &orig) == (void*)0x1 && orig == (void*)&main, "调得通对方的 hook_sym_name");
        // 跳过自己：skipAddr 落在假库里时不认它
        HostSh y; int c2 = 0;
        findHostSh(&y, (const void*)set, &c2);
        chk(c2 == 0, "skipAddr 在库内时跳过该库");
        dlclose(lib);
    }
    printf(fails ? "FAILED %d\n" : "ALL PASS\n", fails);
    return fails ? 1 : 0;
}
