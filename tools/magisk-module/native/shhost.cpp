// MicMask — GPL-3.0-or-later
// 见 shhost.h。
#include "shhost.h"
#include <elf.h>
#include <link.h>
#include <cstring>

namespace mm {

uint32_t gnuHash(const char* s) {
    uint32_t h = 5381;
    for (const unsigned char* p = reinterpret_cast<const unsigned char*>(s); *p; ++p) h = h * 33 + *p;
    return h;
}

uint32_t sysvHash(const char* s) {
    uint32_t h = 0;
    for (const unsigned char* p = reinterpret_cast<const unsigned char*>(s); *p; ++p) {
        h = (h << 4) + *p;
        uint32_t g = h & 0xf0000000u;
        if (g) h ^= g >> 24;
        h &= ~g;
    }
    return h;
}

namespace {

struct DynInfo {
    ElfW(Addr) bias = 0;
    const ElfW(Sym)* symtab = nullptr;
    const char* strtab = nullptr;
    size_t strsz = 0;
    const uint32_t* gnu = nullptr;    // DT_GNU_HASH
    const uint32_t* sysv = nullptr;   // DT_HASH
    ElfW(Addr) lo = 0, hi = 0;        // PT_LOAD 覆盖的地址范围（判断某地址是否在这个库里）
};

// bionic 不重定位 PT_DYNAMIC 里的 d_ptr（是文件里的虚拟地址），glibc 会（已经是绝对地址）
inline ElfW(Addr) fix(ElfW(Addr) v, ElfW(Addr) bias) { return (bias && v < bias) ? bias + v : v; }

bool parse(const dl_phdr_info* info, DynInfo* d) {
    d->bias = info->dlpi_addr;
    const ElfW(Dyn)* dyn = nullptr;
    for (int i = 0; i < info->dlpi_phnum; ++i) {
        const ElfW(Phdr)& ph = info->dlpi_phdr[i];
        if (ph.p_type == PT_DYNAMIC) dyn = reinterpret_cast<const ElfW(Dyn)*>(info->dlpi_addr + ph.p_vaddr);
        if (ph.p_type == PT_LOAD) {
            ElfW(Addr) a = info->dlpi_addr + ph.p_vaddr, b = a + ph.p_memsz;
            if (!d->lo || a < d->lo) d->lo = a;
            if (b > d->hi) d->hi = b;
        }
    }
    if (!dyn) return false;
    for (const ElfW(Dyn)* p = dyn; p->d_tag != DT_NULL; ++p) {
        switch (p->d_tag) {
            case DT_SYMTAB: d->symtab = reinterpret_cast<const ElfW(Sym)*>(fix(p->d_un.d_ptr, d->bias)); break;
            case DT_STRTAB: d->strtab = reinterpret_cast<const char*>(fix(p->d_un.d_ptr, d->bias)); break;
            case DT_STRSZ: d->strsz = p->d_un.d_val; break;
            case DT_GNU_HASH: d->gnu = reinterpret_cast<const uint32_t*>(fix(p->d_un.d_ptr, d->bias)); break;
            case DT_HASH: d->sysv = reinterpret_cast<const uint32_t*>(fix(p->d_un.d_ptr, d->bias)); break;
            default: break;
        }
    }
    return d->symtab && d->strtab && (d->gnu || d->sysv);
}

bool nameIs(const DynInfo& d, const ElfW(Sym)& s, const char* name) {
    if (d.strsz && s.st_name >= d.strsz) return false;
    return strcmp(d.strtab + s.st_name, name) == 0;
}

const ElfW(Sym)* defined(const ElfW(Sym)* s) {
    if (!s || s->st_shndx == SHN_UNDEF || s->st_value == 0) return nullptr;
    const unsigned t = s->st_info & 0xfu, b = unsigned(s->st_info) >> 4;  // ELF*_ST_TYPE / ELF*_ST_BIND（bionic 与 glibc 宏名不同）
    if (t != STT_FUNC && t != STT_GNU_IFUNC) return nullptr;
    if (b != STB_GLOBAL && b != STB_WEAK) return nullptr;
    return s;
}

const ElfW(Sym)* lookup(const DynInfo& d, const char* name) {
    if (d.gnu) {
        const uint32_t nbucket = d.gnu[0], symoffset = d.gnu[1], bloomSize = d.gnu[2], bloomShift = d.gnu[3];
        if (nbucket == 0 || bloomSize == 0) return nullptr;
        const ElfW(Addr)* bloom = reinterpret_cast<const ElfW(Addr)*>(d.gnu + 4);
        const uint32_t* buckets = reinterpret_cast<const uint32_t*>(bloom + bloomSize);
        const uint32_t* chain = buckets + nbucket;
        const uint32_t h = gnuHash(name);
        constexpr uint32_t bits = sizeof(ElfW(Addr)) * 8;
        const ElfW(Addr) word = bloom[(h / bits) % bloomSize];
        const ElfW(Addr) mask = (ElfW(Addr)(1) << (h % bits)) | (ElfW(Addr)(1) << ((h >> bloomShift) % bits));
        if ((word & mask) != mask) return nullptr;
        uint32_t i = buckets[h % nbucket];
        if (i < symoffset) return nullptr;
        for (;; ++i) {
            const uint32_t h2 = chain[i - symoffset];
            if ((h | 1) == (h2 | 1) && nameIs(d, d.symtab[i], name)) return defined(&d.symtab[i]);
            if (h2 & 1) break;
        }
        return nullptr;
    }
    const uint32_t nbucket = d.sysv[0];
    if (nbucket == 0) return nullptr;
    const uint32_t* bucket = d.sysv + 2;
    const uint32_t* chain = bucket + nbucket;
    for (uint32_t i = bucket[sysvHash(name) % nbucket]; i != 0; i = chain[i])
        if (nameIs(d, d.symtab[i], name)) return defined(&d.symtab[i]);
    return nullptr;
}

void* addr(const DynInfo& d, const char* name) {
    const ElfW(Sym)* s = lookup(d, name);
    return s ? reinterpret_cast<void*>(d.bias + s->st_value) : nullptr;
}

const char* baseName(const char* p) {
    const char* s = strrchr(p, '/');
    return s ? s + 1 : p;
}

struct FindCtx {
    HostSh* out;
    uintptr_t skip;
    int count;
    bool preferred;   // 已选中的是 libshadowhook.so
};

int onLib(dl_phdr_info* info, size_t, void* data) {
    auto* c = static_cast<FindCtx*>(data);
    if (!info->dlpi_name || !info->dlpi_name[0]) return 0;
    DynInfo d;
    if (!parse(info, &d)) return 0;
    if (c->skip && c->skip >= d.lo && c->skip < d.hi) return 0;
    HostSh h;
    h.get_version = reinterpret_cast<decltype(h.get_version)>(addr(d, "shadowhook_get_version"));
    h.get_init_errno = reinterpret_cast<decltype(h.get_init_errno)>(addr(d, "shadowhook_get_init_errno"));
    h.get_errno = reinterpret_cast<decltype(h.get_errno)>(addr(d, "shadowhook_get_errno"));
    h.hook_sym_name = reinterpret_cast<decltype(h.hook_sym_name)>(addr(d, "shadowhook_hook_sym_name"));
    if (!h.get_version || !h.get_init_errno || !h.get_errno || !h.hook_sym_name) return 0;
    h.get_mode = reinterpret_cast<decltype(h.get_mode)>(addr(d, "shadowhook_get_mode"));
    h.to_errmsg = reinterpret_cast<decltype(h.to_errmsg)>(addr(d, "shadowhook_to_errmsg"));
    h.hook_sym_name_2 = reinterpret_cast<decltype(h.hook_sym_name_2)>(addr(d, "shadowhook_hook_sym_name_2"));
    h.unhook = reinterpret_cast<decltype(h.unhook)>(addr(d, "shadowhook_unhook"));
    strncpy(h.path, info->dlpi_name, sizeof(h.path) - 1);
    c->count++;
    const bool pref = strcmp(baseName(info->dlpi_name), "libshadowhook.so") == 0;
    if (c->count == 1 || (pref && !c->preferred)) { *c->out = h; c->preferred = pref; }
    return 0;
}

struct ExportCtx { const char* suffix; const char* sym; void* found; };

int onLibExport(dl_phdr_info* info, size_t, void* data) {
    auto* c = static_cast<ExportCtx*>(data);
    if (!info->dlpi_name) return 0;
    const size_t n = strlen(info->dlpi_name), m = strlen(c->suffix);
    if (n < m || strcmp(info->dlpi_name + n - m, c->suffix) != 0) return 0;
    DynInfo d;
    if (!parse(info, &d)) return 0;
    c->found = addr(d, c->sym);
    return c->found ? 1 : 0;
}

}  // namespace

bool findHostSh(HostSh* out, const void* skipAddr, int* count) {
    FindCtx c{out, reinterpret_cast<uintptr_t>(skipAddr), 0, false};
    *out = HostSh{};
    dl_iterate_phdr(onLib, &c);
    if (count) *count = c.count;
    return c.count > 0;
}

void* findExport(const char* libSuffix, const char* sym) {
    ExportCtx c{libSuffix, sym, nullptr};
    dl_iterate_phdr(onLibExport, &c);
    return c.found;
}

}  // namespace mm
