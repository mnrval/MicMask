// MicMask — GPL-3.0-or-later
// 找目标应用自己加载的 ShadowHook（导出了 shadowhook_* 接口的那个库），按地址取它的接口，供后端借用。
// 不用 dlopen(RTLD_NOLOAD)：我们的后端在 zygote 的默认 linker namespace 里，应用的库在它自己的 classloader namespace，
// 跨 namespace 的 RTLD_NOLOAD 多半找不到；这里用 dl_iterate_phdr 遍历已加载的库，自己查 .dynsym（GNU hash / SysV hash）。
// 只读内存，不调 dlopen、不改任何东西；本文件不依赖 Android（主机单测 hosttest/shhost_test.cpp 在 glibc 上跑）。
#pragma once
#include <cstddef>
#include <cstdint>

namespace mm {

struct HostSh {
    char path[256] = {0};          // 库的路径（dl_iterate_phdr 给的名字）
    const char* (*get_version)() = nullptr;
    int (*get_init_errno)() = nullptr;
    int (*get_mode)() = nullptr;          // v1 / v2 都有；没有 = nullptr
    int (*get_errno)() = nullptr;
    const char* (*to_errmsg)(int) = nullptr;
    void* (*hook_sym_name)(const char*, const char*, void*, void**) = nullptr;
    void* (*hook_sym_name_2)(const char*, const char*, void*, void**, uint32_t) = nullptr;  // v2 才有
    int (*unhook)(void*) = nullptr;
};

/**
 * 在本进程已加载的库里找导出 ShadowHook 接口的库（必须同时有 get_version / get_init_errno / get_errno / hook_sym_name）。
 * 同时有几个时优先 basename 为 libshadowhook.so 的那个。skipAddr 落在哪个库里就跳过哪个（传本模块里的地址，避免认到自己）。
 * 找到 → true 并填 out；另外 count（可空）返回找到的候选个数（>1 说明进程里已经有不止一份）。
 */
bool findHostSh(HostSh* out, const void* skipAddr, int* count = nullptr);

/** 在一个已加载的库（按 dl_iterate_phdr 的名字后缀匹配）里查导出符号；单测与诊断用 */
void* findExport(const char* libSuffix, const char* sym);

/** GNU hash / SysV hash（单测用） */
uint32_t gnuHash(const char* s);
uint32_t sysvHash(const char* s);

}  // namespace mm
