// MicMask — GPL-3.0-or-later
// Zygisk loader（zygisk/arm64-v8a.so）：每个应用进程启动时由 Zygisk 调用。
//  - 不在白名单的进程：立即 DLCLOSE_MODULE_LIBRARY，不留任何东西
//  - MicMask 自身：setenv MICMASK_ZYGISK=<版本>（App 用 Os.getenv 判断模块的 Zygisk 部分已生效），然后卸载
//  - 白名单进程：直接 open + mmap /dev/micmask/{pcm,stat}（随后关 fd，映射在特化后仍有效，进程里不留 root fd），
//    认领一个消费者槽，按 fd 加载后端 .so、初始化 ShadowHook，postAppSpecialize 里安装录音 hook
//  - 构建 6：字节系应用（shpath.h planFor）不初始化内嵌 ShadowHook（一个进程只能有一份，见 bytedance/android-inline-hook#109），
//    后端只挂 JNI，等应用自带的 ShadowHook 就绪后借用它（详见 backend.cpp 开头）
// 结构参照 GlassMic（lm060719/glassmic-module，GPL-3.0）native/zygisk_module.cpp；去掉了 companion / daemon。
#include <sys/types.h>
#include "zygisk.hpp"
#include "micmask_shm.h"
#include "shpath.h"
#include "zmark.h"
#include <android/dlext.h>
#include <android/log.h>
#include <cerrno>
#include <cstdarg>
#include <ctime>
#include <csignal>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>

#ifndef MM_ZYG_VERSION
#define MM_ZYG_VERSION "6"   // = module.prop versionCode = App MicInjector.MODULE_BUILD（micmask_shm.h 的 MM_MODULE_BUILD 是共享内存头的构建号，布局没变仍为 3）
#endif
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "MicMaskZyg", __VA_ARGS__)

namespace {
constexpr const char* SELF_PKG = "com.taocrypt.micmask";
// 2.1.4：Zygisk 阶段标记（开机诊断用）见 zmark.h（构建 6 起 loader 与后端共用）。
// 只在 system_server 分叉、MicMask 自身、命中白名单 / 被硬拒绝 / 加载失败、选路径时各写一行。
using mm::zmark;

// 2.1.4：关键系统进程硬拒绝名单——不管白名单写了什么都不加载（进程内供音一旦在这些进程里崩溃，会卡开机或触发 RescueParty 重启 / 恢复出厂提示）。
// 与 App 侧 inject/ZygDeny.kt 保持一致（App 界面同步过滤；App 写白名单时也会剔除）。
//  - system_server：preServerSpecialize 里直接卸载，从不加载（这里不需要列）
//  - uid < 10000 的进程（电话 com.android.phone、设置 com.android.settings、蓝牙等多数系统核心）：preAppSpecialize 第一行就卸载；仍列出名字作双保险（部分 ROM 的 uid 不同）
const char* const kDenyExact[] = {
    "android",                                   // 框架包（uid 1000）
    "com.android.systemui",                      // 状态栏 / 锁屏 / 导航：崩溃循环 → RescueParty → 进恢复模式
    "com.android.settings",                      // 系统设置：救急时要能打开
    "com.android.phone",                         // 电话 / 基带服务
    "com.android.server.telecom",                // 通话管理
    "com.android.permissioncontroller",          // 权限弹窗（开机首屏、授权都依赖）
    "com.google.android.permissioncontroller",
    "com.android.networkstack",                  // 网络栈常驻
    "com.google.android.networkstack",
    "com.android.bluetooth",                     // 蓝牙常驻
    "com.android.nfc",
    "com.android.se",
    "com.google.android.gsf",                    // Google 服务框架（常驻）
    "com.android.vending",                       // Play 商店（与 GMS 同为常驻依赖）
    // 桌面（launcher）：崩溃循环 = 回不到桌面；App 界面另按「本机所有 HOME 应用」动态过滤
    "com.android.launcher", "com.android.launcher2", "com.android.launcher3",
    "com.google.android.apps.nexuslauncher", "com.miui.home", "com.mi.android.globallauncher",
    "com.oppo.launcher", "com.coloros.launcher", "net.oneplus.launcher", "com.bbk.launcher2",
    "com.huawei.android.launcher", "com.hihonor.android.launcher", "com.sec.android.app.launcher",
    "com.transsion.hilauncher", "com.zui.launcher", "com.meizu.flyme.launcher",
};
// 前缀（含其所有进程）：GMS 各进程名形如 com.google.android.gms.persistent / .unstable / :car
const char* const kDenyPrefix[] = {
    "com.google.android.gms",                    // Google Play 服务及其所有进程
    "com.google.process.",                       // com.google.process.gapps / .location 等 GMS 共享进程
    "com.android.providers.",                    // 系统内容提供者（媒体库、设置、通讯录…），各应用都依赖
    "android.process.",                          // android.process.acore / android.process.media
};

bool critical(const char* name) {
    for (const char* d : kDenyExact) if (strcmp(name, d) == 0) return true;
    for (const char* p : kDenyPrefix) if (strncmp(name, p, strlen(p)) == 0) return true;
    return false;
}

/**
 * 白名单判定（round5：按用户勾选分身）。targets.txt 的条目以空白 / , / ; 分隔，两种写法：
 *   包名          旧写法：该包在所有用户（主空间 + 分身）里都加载
 *   包名@userId   新写法：只在该用户里加载（App 同时写一行裸包名，给旧模块兼容）
 * 某包只要出现过「包名@」条目，就只认 包名@<本进程 userId>；否则认裸包名。userId < 0 = 不分用户（只看是否列出）。
 * 与 App 的 TargetSpec.moduleHit 一致（JVM 单测 TargetSpecTest）。
 */
bool listedIn(const char* buf, const char* base, int userId) {
    const size_t bl = strlen(base);
    if (bl == 0) return false;
    bool bare = false, per = false, hit = false;
    const char* p = buf;
    while (*p) {
        while (*p == ' ' || *p == '\n' || *p == '\r' || *p == '\t' || *p == ',' || *p == ';') ++p;
        const char* s = p;
        while (*p && *p != ' ' && *p != '\n' && *p != '\r' && *p != '\t' && *p != ',' && *p != ';') ++p;
        const size_t n = size_t(p - s);
        if (n < bl || memcmp(s, base, bl) != 0) continue;
        if (n == bl) { bare = true; continue; }
        if (s[bl] != '@') continue;
        per = true;
        // 解析 @ 后的十进制 userId
        long v = 0; bool ok = n > bl + 1 && n - bl - 1 <= 9;
        for (size_t i = bl + 1; ok && i < n; ++i) { if (s[i] < '0' || s[i] > '9') ok = false; else v = v * 10 + (s[i] - '0'); }
        if (ok && userId >= 0 && v == userId) hit = true;
    }
    if (userId < 0) return bare || per;
    return per ? hit : bare;
}

bool listed(int fd, const char* base, int userId) {
    if (fd < 0) return false;
    static char buf[32768];
    ssize_t n = ::read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) return false;
    buf[n] = 0;
    return listedIn(buf, base, userId);
}

template <class T>
T* mapFile(const char* path, int prot) {
    int fd = open(path, (prot & PROT_WRITE ? O_RDWR : O_RDONLY) | O_CLOEXEC);
    if (fd < 0) return nullptr;
    struct stat st {};
    void* p = MAP_FAILED;
    if (fstat(fd, &st) == 0 && size_t(st.st_size) == sizeof(T)) p = mmap(nullptr, sizeof(T), prot, MAP_SHARED, fd, 0);
    close(fd);
    return p == MAP_FAILED ? nullptr : static_cast<T*>(p);
}

/** 认领消费者槽：空槽，或进程已不在且 60 s 没读过的旧槽 */
mm::MmSlot* claim(mm::MmStat* st, int uid, const char* name) {
    if (!st || st->magic.load(std::memory_order_acquire) != mm::MM_STAT_MAGIC) {
        // 写入端还没初始化过 stat：读取端先填头（多个进程同时填结果一样）
        if (st) {
            st->version = mm::MM_STAT_VERSION; st->slots = mm::MM_SLOTS; st->slotSize = sizeof(mm::MmSlot); st->build = mm::MM_MODULE_BUILD;
            st->magic.store(mm::MM_STAT_MAGIC, std::memory_order_release);
        } else return nullptr;
    }
    const int32_t self = int32_t(getpid());
    const uint64_t now = mm::mmNowNs();
    for (int pass = 0; pass < 2; ++pass)
        for (auto& s : st->slot) {
            int32_t cur = s.pid.load(std::memory_order_acquire);
            if (pass == 0 && cur != 0) continue;
            if (pass == 1) {
                if (cur == 0 || cur == self) continue;
                uint64_t lr = s.lastReadNs.load(std::memory_order_relaxed);
                if (lr && now > lr && now - lr < 60000000000ULL) continue;
                if (!(kill(cur, 0) != 0 && errno == ESRCH)) continue;
            }
            if (!s.pid.compare_exchange_strong(cur, self, std::memory_order_acq_rel)) continue;
            s.uid.store(uint32_t(uid)); s.hookMask.store(0); s.stage.store(0); s.error.store(0); s.rate.store(0);
            s.lastReadNs.store(0); s.reads.store(0); s.frames.store(0); s.underrun.store(0); s.skipped.store(0); s.passthru.store(0); s.smoothed.store(0);
            memset(s.pkg, 0, sizeof(s.pkg));
            strncpy(s.pkg, name, sizeof(s.pkg) - 1);
            return &s;
        }
    return nullptr;
}
}  // namespace

class MicMaskZygisk final : public zygisk::ModuleBase {
    zygisk::Api* api_ = nullptr;
    JNIEnv* env_ = nullptr;
    bool selected_ = false;
    void* backend_ = nullptr;
    void (*install_)() = nullptr;
    mm::MmSlot* slot_ = nullptr;

    void unload() { api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY); }

public:
    void onLoad(zygisk::Api* api, JNIEnv* env) override { api_ = api; env_ = env; }
    void preServerSpecialize(zygisk::ServerSpecializeArgs*) override { zmark("ss_spec v=%s", MM_ZYG_VERSION); unload(); }

    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        if (args->uid < 10000 || !args->nice_name) { unload(); return; }
        const char* raw = env_->GetStringUTFChars(args->nice_name, nullptr);
        if (!raw) { env_->ExceptionClear(); unload(); return; }
        char name[256]{};
        strncpy(name, raw, sizeof(name) - 1);
        env_->ReleaseStringUTFChars(args->nice_name, raw);
        char base[256]{};
        strncpy(base, name, sizeof(base) - 1);
        if (char* c = strchr(base, ':')) *c = 0;

        if (strcmp(base, SELF_PKG) == 0) {
            setenv("MICMASK_ZYGISK", MM_ZYG_VERSION, 1);
            zmark("self %s v=%s", name, MM_ZYG_VERSION);
            unload();
            return;
        }
        // 关键系统进程：不读白名单、不加载（进程全名和去掉 :后缀的包名都查）
        if (critical(name) || critical(base)) {
            // 白名单里确实写了它（旧版 App 或手动写的）才记一行，便于在诊断里看到「被拒绝」
            if (listed(open(mm::MM_TARGETS, O_RDONLY | O_CLOEXEC), base, -1)) zmark("deny %s", name);
            unload();
            return;
        }
        // 白名单：/dev 优先（App / 注入服务实时写），回退模块目录里的副本（service.sh 每 3 s 同步）
        int dir = api_->getModuleDir();
        bool hit = false;
        // round5：按用户勾选（包名@userId），userId = uid / 100000（AOSP UserHandle.PER_USER_RANGE）
        const int userId = int(args->uid) / 100000;
        int lf = open(mm::MM_TARGETS, O_RDONLY | O_CLOEXEC);
        if (lf >= 0) hit = listed(lf, base, userId);
        else if (dir >= 0) hit = listed(openat(dir, "targets.txt", O_RDONLY | O_CLOEXEC), base, userId);
        if (!hit) { if (dir >= 0) close(dir); unload(); return; }
        zmark("hit %s uid=%d user=%d", name, int(args->uid), userId);

        auto* pcm = mapFile<mm::MmPcm>(mm::MM_PCM, PROT_READ);
        auto* st = mapFile<mm::MmStat>(mm::MM_STAT, PROT_READ | PROT_WRITE);
        if (!pcm) {
            const int er = errno;
            LOGW("%s 在白名单但打不开 %s（errno=%d），不加载", base, mm::MM_PCM, er);
            zmark("nopcm %s errno=%d", name, er);
            if (st) munmap(st, sizeof(mm::MmStat));
            if (dir >= 0) close(dir);
            unload();
            return;
        }
        slot_ = claim(st, args->uid, name);
        int nothing = dir >= 0 ? openat(dir, "lib/arm64-v8a/libshadowhook_nothing.so", O_RDONLY | O_CLOEXEC) : -1;
        int bfd = dir >= 0 ? openat(dir, "lib/arm64-v8a/libmicmask_zyg.so", O_RDONLY | O_CLOEXEC) : -1;
        if (dir >= 0) close(dir);
        if (bfd >= 0) {
            android_dlextinfo ext{};
            ext.flags = ANDROID_DLEXT_USE_LIBRARY_FD;
            ext.library_fd = bfd;
            backend_ = android_dlopen_ext("libmicmask_zyg.so", RTLD_NOW, &ext);
            close(bfd);
        }
        auto fail = [&](uint32_t err) {
            zmark("fail %u %s", err, name);
            if (slot_) { slot_->error.store(err); slot_->stage.store(mm::MM_STAGE_FAILED); }
            if (nothing >= 0) close(nothing);
            if (backend_) { dlclose(backend_); backend_ = nullptr; }
            munmap(pcm, sizeof(mm::MmPcm));
            // stat 映射保留（槽里留着失败原因，写入端日志能看到）；loader 卸载
            unload();
        };
        if (!backend_) { LOGW("后端库加载失败：%s", dlerror()); fail(2001); return; }
        auto bind = reinterpret_cast<void (*)(const mm::MmPcm*, mm::MmSlot*)>(dlsym(backend_, "mm_zyg_bind"));
        auto meta = reinterpret_cast<void (*)(JNIEnv*, void*)>(dlsym(backend_, "mm_zyg_metadata"));
        auto prepare = reinterpret_cast<int (*)(int)>(dlsym(backend_, "mm_zyg_prepare"));
        auto plan = reinterpret_cast<void (*)(const char*, int)>(dlsym(backend_, "mm_zyg_plan"));
        install_ = reinterpret_cast<void (*)()>(dlsym(backend_, "mm_zyg_install"));
        if (!bind || !meta || !prepare || !plan || !install_) { fail(2002); return; }
        const mm::ShPlan p = mm::planFor(base);
        const long long t0 = mm::monoUs();
        bind(pcm, slot_);
        plan(name, p);
        meta(env_, api_);
        const long long t1 = mm::monoUs();
        int e = prepare(nothing);
        if (nothing >= 0) close(nothing);
        if (e != 0 && slot_) slot_->error.store(uint32_t(e));
        // plan=defer：字节系，没初始化内嵌 ShadowHook；jni_ms = 挂 JNI 的耗时，prep_ms = prepare（内嵌路径含 shadowhook_init）
        zmark("prepared %s e=%d plan=%s jni_ms=%.1f prep_ms=%.1f", name, e, p == mm::PLAN_DEFER ? "defer" : "embedded",
              (t1 - t0) / 1000.0, (mm::monoUs() - t1) / 1000.0);
        selected_ = true;
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs*) override {
        if (!selected_) return;
        try {
            auto fn = install_;
            std::thread([fn] { fn(); }).detach();
        } catch (...) {
            if (slot_) { slot_->stage.store(mm::MM_STAGE_FAILED); slot_->error.store(1000); }
        }
    }
};

REGISTER_ZYGISK_MODULE(MicMaskZygisk)
