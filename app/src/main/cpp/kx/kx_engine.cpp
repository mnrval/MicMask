// MicMask kX 机架：FX8010 DSP 指令解释器（实现）。Copyright (c) 2026 Taocrypt. GPL-3.0-or-later.
// 语义说明见 kx_engine.h 与 docs/kx-rack.md。Kotlin 参考实现 KxRefEngine 与本文件逐位一致（单测对照）。
#include "kx_engine.h"
#include <cstdlib>
#include <cstring>
#include <new>

namespace kx {

static inline int bitlen(uint32_t v) { return v ? 32 - __builtin_clz(v) : 0; }

static inline int32_t applySign(int32_t y, bool neg, int32_t mode) {
    switch (mode & 3) {
        case 0: return neg ? -y : y;        // 保持原符号
        case 1: return y;                   // 绝对值
        case 2: return -y;                  // 负绝对值
        default: return neg ? y : -y;       // 取反
    }
}

int32_t dsp_log(int32_t x, int32_t maxexp, int32_t sign) {
    int32_t res = maxexp & 0x1f; if (res < 1) res = 1;
    const int eb = bitlen((uint32_t)res);
    const bool neg = x < 0;
    uint32_t mag = neg ? (x == (int32_t)0x80000000 ? 0x7fffffffu : (uint32_t)(-x)) : (uint32_t)x;
    if (mag == 0) return 0;
    const int lz = __builtin_clz(mag) - 1;           // 31 位字里的前导零
    uint32_t y;
    if (lz < res) {
        const uint32_t e = (uint32_t)(res - lz);
        const uint32_t mant = (mag << (lz + 1)) & 0x7fffffffu;
        y = (e << (31 - eb)) | (mant >> eb);
    } else {
        y = (uint32_t)(((uint64_t)mag << res) >> eb);
    }
    return applySign((int32_t)y, neg, sign);
}

int32_t dsp_exp(int32_t yv, int32_t maxexp, int32_t sign) {
    int32_t res = maxexp & 0x1f; if (res < 1) res = 1;
    const int eb = bitlen((uint32_t)res);
    const bool neg = yv < 0;
    uint32_t v = neg ? (yv == (int32_t)0x80000000 ? 0x7fffffffu : (uint32_t)(-yv)) : (uint32_t)yv;
    const uint32_t e = v >> (31 - eb);
    const uint32_t mant = (v << eb) & 0x7fffffffu;
    uint32_t mag;
    if (e > 0) {
        int lz = res - (int)e; if (lz < 0) lz = 0;
        mag = (uint32_t)((0x80000000u | mant) >> (lz + 1));
    } else {
        mag = mant >> res;
    }
    return applySign((int32_t)mag, neg, sign);
}

static inline uint32_t flags(int32_t r, bool s) {
    uint32_t f = 0;
    if (r == 0) f |= CC_Z;
    if (r < 0) f |= CC_M;
    if (((uint32_t)r ^ ((uint32_t)r << 1)) & 0x80000000u) f |= CC_N;
    if (s) f |= CC_S;
    return f;
}

// SKIP 条件：0x7fffffff 恒真、0 恒假；其余按 10 位一组（低 5 位要求标志为 1，高 5 位要求为 0），任一组成立即真
static inline bool ccTest(uint32_t ccr, uint32_t t) {
    if ((t & 0x7fffffffu) == 0x7fffffffu) return true;
    for (int g = 0; g < 3; g++) {
        const uint32_t term = (t >> (g * 10)) & 0x3ffu;
        if (!term) continue;
        const uint32_t on = term & 0x1fu, off = (term >> 5) & 0x1fu;
        if ((ccr & on) == on && (ccr & off) == 0) return true;
    }
    return false;
}

Rack* Rack::create(const int32_t* img, size_t n) {
    if (!img || n < (size_t)HDR || img[0] != MAGIC) return nullptr;
    const int32_t nreg = img[1], ncode = img[2], nprog = img[3], ntram = img[4], nacc = img[5];
    if (nreg < S_FIRST || nreg > (1 << 20) || ncode < 0 || ncode > (1 << 20) || nprog < 0 || nprog > 4096 || ntram < 0 || ntram > 4096 || nacc < 0 || nacc > 65536) return nullptr;
    const size_t need = (size_t)HDR + nreg + (size_t)ncode * 5 + (size_t)nprog * PROG_INTS + ntram + (size_t)nacc * 4;
    if (n < need) return nullptr;
    auto ok = [nreg](int32_t i) { return i >= 0 && i < nreg; };
    for (int i = 6; i <= 11; i++) if (!ok(img[i])) return nullptr;
    Rack* k = new (std::nothrow) Rack();
    if (!k) return nullptr;
    k->nreg_ = nreg; k->ncode_ = ncode; k->nprog_ = nprog; k->ntram_ = ntram; k->nacc_ = nacc;
    k->micL_ = img[6]; k->micR_ = img[7]; k->outL_ = img[8]; k->outR_ = img[9]; k->auxL_ = img[10]; k->auxR_ = img[11]; k->flags_ = img[12];
    const int32_t* p = img + HDR;
    k->r_ = new (std::nothrow) int32_t[nreg + 1]; k->init_ = new (std::nothrow) int32_t[nreg];
    k->code_ = new (std::nothrow) Ins[ncode ? ncode : 1];
    k->prog_ = new (std::nothrow) Prog[nprog ? nprog : 1];
    k->tram_ = new (std::nothrow) Tram[ntram ? ntram : 1];
    k->acc_ = new (std::nothrow) Acc[nacc ? nacc : 1];
    if (!k->r_ || !k->init_ || !k->code_ || !k->prog_ || !k->tram_ || !k->acc_) { delete k; return nullptr; }
    memcpy(k->init_, p, sizeof(int32_t) * nreg); memcpy(k->r_, p, sizeof(int32_t) * nreg); p += nreg;
    for (int i = 0; i < ncode; i++, p += 5) {
        Ins& in = k->code_[i]; in.op = p[0] & 0xf; in.r = p[1]; in.a = p[2]; in.x = p[3]; in.y = p[4];
        if (!ok(in.r) || !ok(in.a) || !ok(in.x) || !ok(in.y)) { delete k; return nullptr; }
    }
    for (int i = 0; i < nprog; i++, p += PROG_INTS) {
        Prog& g = k->prog_[i]; g.start = p[0]; g.len = p[1]; g.mode = p[2]; g.nbp = p[3];
        if (g.start < 0 || g.len < 0 || (int64_t)g.start + g.len > ncode || g.nbp < 0 || g.nbp > MAX_BP) { delete k; return nullptr; }
        for (int j = 0; j < MAX_BP; j++) { g.bpIn[j] = p[4 + j]; g.bpOut[j] = p[4 + MAX_BP + j]; if (j < g.nbp && (!ok(g.bpIn[j]) || !ok(g.bpOut[j]))) { delete k; return nullptr; } }
    }
    int64_t total = 0;
    for (int i = 0; i < ntram; i++) { int32_t s = p[i]; if (s < 1 || s > (1 << 21)) { delete k; return nullptr; } total += s; }
    if (total > (8 << 20)) { delete k; return nullptr; }
    k->tramMem_ = new (std::nothrow) int32_t[total ? total : 1];
    if (!k->tramMem_) { delete k; return nullptr; }
    memset(k->tramMem_, 0, sizeof(int32_t) * (total ? total : 1));
    int64_t off = 0;
    for (int i = 0; i < ntram; i++) { k->tram_[i].size = p[i]; k->tram_[i].buf = k->tramMem_ + off; k->tram_[i].base = 0; off += p[i]; }
    p += ntram;
    for (int i = 0; i < nacc; i++, p += 4) {
        Acc& a = k->acc_[i]; a.data = p[0]; a.addr = p[1]; a.tram = p[2]; a.write = p[3];
        if (!ok(a.data) || !ok(a.addr) || a.tram < 0 || a.tram >= ntram) { delete k; return nullptr; }
    }
    k->r_[S_ZERO] = 0; k->r_[S_SINK] = 0; k->r_[nreg] = 0;
    // 预解码：每个程序段 [start, start+len) 拷成紧凑段并追加 D_END；dmap_ 记原指令 → 预解码位置（C_PATCH 用）
    k->dcode_ = new (std::nothrow) DIns[(size_t)ncode + nprog + 1];
    k->dmap_ = new (std::nothrow) int32_t[ncode ? ncode : 1];
    k->dstart_ = new (std::nothrow) int32_t[nprog ? nprog : 1];
    if (!k->dcode_ || !k->dmap_ || !k->dstart_) { delete k; return nullptr; }
    for (int i = 0; i < ncode; i++) k->dmap_[i] = -1;
    int32_t d = 0;
    for (int i = 0; i < nprog; i++) {
        const Prog& g = k->prog_[i];
        k->dstart_[i] = d;
        for (int j = 0; j < g.len; j++) { const int32_t ci = g.start + j; if (k->dmap_[ci] < 0) k->dmap_[ci] = d; k->decodeAt(d, ci); d++; }
        k->dcode_[d] = DIns{nreg, S_ZERO, S_ZERO, S_ZERO, D_END, 1, 0, 0}; d++;
    }
    k->ndcode_ = d;
    return k;
}

Rack::~Rack() {
    delete[] r_; delete[] init_; delete[] code_; delete[] dcode_; delete[] dmap_; delete[] dstart_; delete[] prog_; delete[] tram_; delete[] acc_; delete[] tramMem_;
}

bool Rack::push(const Cmd& c) {
    const uint32_t w = qw_.load(std::memory_order_relaxed), rd = qr_.load(std::memory_order_acquire);
    if (w - rd >= (uint32_t)QN) return false;
    q_[w % QN] = c;
    qw_.store(w + 1, std::memory_order_release);
    return true;
}

void Rack::drain() {
    uint32_t rd = qr_.load(std::memory_order_relaxed);
    const uint32_t w = qw_.load(std::memory_order_acquire);
    while (rd != w) {
        const Cmd& c = q_[rd % QN];
        switch (c.kind) {
            case C_SETREG: if (c.a >= S_FIRST && c.a < nreg_) r_[c.a] = c.b; break;
            case C_PATCH:
                if (c.a >= 0 && c.a < ncode_) {
                    Ins& in = code_[c.a];
                    if (c.b == 0) in.op = c.c & 0xf;
                    else if (c.c >= 0 && c.c < nreg_) { if (c.b == 1) in.r = c.c; else if (c.b == 2) in.a = c.c; else if (c.b == 3) in.x = c.c; else if (c.b == 4) in.y = c.c; }
                    decode(c.a);
                }
                break;
            case C_MODE: if (c.a >= 0 && c.a < nprog_) prog_[c.a].mode = c.b; break;
            case C_CLEAR: {
                int64_t total = 0; for (int i = 0; i < ntram_; i++) total += tram_[i].size;
                memset(tramMem_, 0, sizeof(int32_t) * (size_t)(total ? total : 1));
                memcpy(r_, init_, sizeof(int32_t) * nreg_); accum_ = 0; break; }
            default: break;
        }
        rd++;
    }
    qr_.store(rd, std::memory_order_release);
}

// 预解码一条：同一条原指令若出现在多个程序段（理论上不会，程序段互不重叠）只改第一处——为稳妥这里扫全部段。
void Rack::decode(int32_t ci) {
    for (int i = 0; i < nprog_; i++) {
        const Prog& g = prog_[i];
        if (ci >= g.start && ci < g.start + g.len) decodeAt(dstart_[i] + (ci - g.start), ci);
    }
}

void Rack::decodeAt(int32_t d, int32_t ci) {
    const Ins& in = code_[ci];
    const int32_t op = in.op & 0xf;
    DIns& o = dcode_[d];
    o.a = in.a; o.x = in.x; o.y = in.y; o.pad0 = o.pad1 = 0;
    // 写入槽：>= S_FIRST 照写；S_CCR = 直接写 CCR（惰性 CCR 取结果本身）；其余（SINK / ACCUM / 噪声 …）丢弃 → 哑槽
    o.r = in.r >= S_FIRST ? in.r : nreg_;
    const bool satOp = op == MACS || op == MACS1 || op == MACINTS || op == ACC3 || op == INTERP;
    o.fk = op == SKIP ? 1 : (in.r == S_CCR ? 2 : (satOp ? 0 : 1));
    // 读 R[a] 的 32 位值（饱和后的累加器）只有这些指令用到；MACS 类 a=ACCUM 直接取 64 位累加器，不必物化
    const bool usesA32 = op == MACMV || op == ANDXOR || op == TSTNEG || op == LIMIT || op == LIMIT1 || op == LOG || op == EXP || op == SKIP;
    uint8_t pre = 0;
    if ((usesA32 && in.a == S_ACCUM) || in.x == S_ACCUM || in.y == S_ACCUM) pre |= PRE_ACC;
    if (in.a == S_CCR || in.x == S_CCR || in.y == S_CCR) pre |= PRE_CCR;
    o.op = (uint8_t)(op | pre);
}

// 热循环（test10 重写）：真机 test9 约 30 ns/条。现在：
// 1) 预解码成紧凑数组（DIns），每段末尾 D_END 哨兵，循环里不再比较 pc 与 len；不可写的目的槽改成哑槽，写回无分支；
// 2) CCR 标志惰性计算：只记最后一条的 (res, acc, fk)，仅在有指令读 CCR（SKIP 常见）或段结束时才算 flags；
// 3) 累加器的饱和镜像 R[S_ACCUM] 同样惰性，只在有指令以 32 位读 ACCUM 时物化；
// 4) 标签地址跳转（每条指令末尾各自间接跳转），预解码的 op 直接是表下标（含前置物化变体）。
// 语义与旧版 / Kotlin 参考引擎逐位一致（tools/kx/host_check.cpp 对照 KxGoldenDumpTest 输出）。
#define KX_SAT(v) ((v) > 0x7fffffffLL ? (int32_t)0x7fffffff : ((v) < -0x80000000LL ? (int32_t)0x80000000 : (int32_t)(v)))
inline void Rack::run(int32_t pi) {
    int32_t* __restrict R = r_;
    const DIns* in = dcode_ + dstart_[pi];
    const DIns* const end0 = dcode_ + dstart_[pi] + prog_[pi].len;   // 本段 D_END 位置
    int64_t acc = accum_;
    // 惰性 CCR：段开始时等于寄存器里的值（fk=2 → 直接取 lres）
    int32_t lres = R[S_CCR]; int64_t lacc = 0; uint32_t lfk = 2;
    int32_t res; int64_t av; int32_t av32, xv, yv;
#define KX_CCR() (lfk == 2 ? lres : (int32_t)flags(lres, lfk == 0 && (int64_t)lres != lacc))
#if defined(__GNUC__) || defined(__clang__)
    static const void* const T[0x80] = {
#define KX_ROW(P) &&P##MACS, &&P##MACS1, &&P##MACW, &&P##MACW1, &&P##MACINTS, &&P##MACINTW, &&P##ACC3, &&P##MACMV, \
                  &&P##ANDXOR, &&P##TSTNEG, &&P##LIMIT, &&P##LIMIT1, &&P##LOG, &&P##EXP, &&P##INTERP, &&P##SKIP
        KX_ROW(L_), KX_ROW(P_), KX_ROW(P_), KX_ROW(P_),   // 0x00 普通、0x10/0x20/0x30 先物化
        &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END,
        &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END,
        &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END,
        &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END, &&L_END };
#undef KX_ROW
    // 前置物化：任一 PRE 位都把两样都写回（便宜，且省一层分支）
#define KX_PRE(OP) P_##OP: R[S_ACCUM] = KX_SAT(acc); R[S_CCR] = KX_CCR(); goto L_##OP;
#define KX_LD() do { av32 = R[in->a]; xv = R[in->x]; yv = R[in->y]; } while (0)
#define KX_GO() do { goto *T[in->op]; } while (0)
#define KX_W(FK) do { R[in->r] = res; lres = res; lacc = acc; lfk = (FK); ++in; KX_GO(); } while (0)
#define KX_AV() (in->a == S_ACCUM ? acc : (int64_t)av32)
    KX_GO();
    KX_PRE(MACS) KX_PRE(MACS1) KX_PRE(MACW) KX_PRE(MACW1) KX_PRE(MACINTS) KX_PRE(MACINTW) KX_PRE(ACC3) KX_PRE(MACMV)
    KX_PRE(ANDXOR) KX_PRE(TSTNEG) KX_PRE(LIMIT) KX_PRE(LIMIT1) KX_PRE(LOG) KX_PRE(EXP) KX_PRE(INTERP) KX_PRE(SKIP)
L_MACS: KX_LD(); av = KX_AV(); acc = av + (((int64_t)xv * yv) >> 31); res = KX_SAT(acc); KX_W(in->fk);
L_MACS1: KX_LD(); av = KX_AV(); acc = av + ((-((int64_t)xv * yv)) >> 31); res = KX_SAT(acc); KX_W(in->fk);
L_MACW: KX_LD(); av = KX_AV(); acc = av + (((int64_t)xv * yv) >> 31); res = (int32_t)(uint32_t)acc; KX_W(in->fk);
L_MACW1: KX_LD(); av = KX_AV(); acc = av + ((-((int64_t)xv * yv)) >> 31); res = (int32_t)(uint32_t)acc; KX_W(in->fk);
L_MACINTS: KX_LD(); av = KX_AV(); acc = av + (int64_t)xv * yv; res = KX_SAT(acc); KX_W(in->fk);
L_MACINTW: KX_LD(); av = KX_AV(); acc = av + (int64_t)xv * yv; res = (int32_t)(uint32_t)acc; KX_W(in->fk);
L_ACC3: KX_LD(); av = KX_AV(); acc = av + (int64_t)xv + yv; res = KX_SAT(acc); KX_W(in->fk);
L_MACMV: KX_LD(); acc = acc + (((int64_t)xv * yv) >> 31); res = av32; KX_W(in->fk);
L_ANDXOR: KX_LD(); res = (av32 & xv) ^ yv; acc = res; KX_W(in->fk);
L_TSTNEG: KX_LD(); res = av32 >= yv ? xv : ~xv; acc = res; KX_W(in->fk);
L_LIMIT: KX_LD(); res = av32 >= yv ? xv : yv; acc = res; KX_W(in->fk);
L_LIMIT1: KX_LD(); res = av32 < yv ? xv : yv; acc = res; KX_W(in->fk);
L_LOG: KX_LD(); res = dsp_log(av32, xv, yv); acc = res; KX_W(in->fk);
L_EXP: KX_LD(); res = dsp_exp(av32, xv, yv); acc = res; KX_W(in->fk);
L_INTERP: KX_LD(); av = KX_AV(); acc = av + (((int64_t)xv * ((int64_t)yv - av)) >> 31); res = KX_SAT(acc); KX_W(in->fk);
L_SKIP:
    KX_LD();
    R[in->r] = av32;   // r < S_FIRST 时是哑槽
    if (ccTest((uint32_t)av32, (uint32_t)xv)) { const uint32_t n = (uint32_t)yv; const uint32_t left = (uint32_t)(end0 - in); in = n >= left ? end0 : in + 1 + n; }
    else ++in;
    KX_GO();
#undef KX_PRE
#undef KX_LD
#undef KX_GO
#undef KX_W
#undef KX_AV
#else
    for (;;) {
        const uint8_t op = in->op;
        if (op & D_END) break;
        if (op & (PRE_ACC | PRE_CCR)) { R[S_ACCUM] = KX_SAT(acc); R[S_CCR] = KX_CCR(); }
        av32 = R[in->a]; xv = R[in->x]; yv = R[in->y];
        av = in->a == S_ACCUM ? acc : (int64_t)av32;
        switch (op & 0xf) {
            case MACS: acc = av + (((int64_t)xv * yv) >> 31); res = KX_SAT(acc); break;
            case MACS1: acc = av + ((-((int64_t)xv * yv)) >> 31); res = KX_SAT(acc); break;
            case MACW: acc = av + (((int64_t)xv * yv) >> 31); res = (int32_t)(uint32_t)acc; break;
            case MACW1: acc = av + ((-((int64_t)xv * yv)) >> 31); res = (int32_t)(uint32_t)acc; break;
            case MACINTS: acc = av + (int64_t)xv * yv; res = KX_SAT(acc); break;
            case MACINTW: acc = av + (int64_t)xv * yv; res = (int32_t)(uint32_t)acc; break;
            case ACC3: acc = av + (int64_t)xv + yv; res = KX_SAT(acc); break;
            case MACMV: acc = acc + (((int64_t)xv * yv) >> 31); res = av32; break;
            case ANDXOR: res = (av32 & xv) ^ yv; acc = res; break;
            case TSTNEG: res = av32 >= yv ? xv : ~xv; acc = res; break;
            case LIMIT: res = av32 >= yv ? xv : yv; acc = res; break;
            case LIMIT1: res = av32 < yv ? xv : yv; acc = res; break;
            case LOG: res = dsp_log(av32, xv, yv); acc = res; break;
            case EXP: res = dsp_exp(av32, xv, yv); acc = res; break;
            case INTERP: acc = av + (((int64_t)xv * ((int64_t)yv - av)) >> 31); res = KX_SAT(acc); break;
            default: {
                R[in->r] = av32;
                if (ccTest((uint32_t)av32, (uint32_t)xv)) { const uint32_t n = (uint32_t)yv; const uint32_t left = (uint32_t)(end0 - in); in = n >= left ? end0 : in + 1 + n; }
                else ++in;
                continue; }
        }
        R[in->r] = res; lres = res; lacc = acc; lfk = in->fk; ++in;
    }
#endif
L_END:
    R[S_CCR] = KX_CCR();
    R[S_ACCUM] = KX_SAT(acc);
    R[nreg_] = 0;
    accum_ = acc;
#undef KX_CCR
}

void Rack::step(int32_t inL, int32_t inR, int32_t auxL, int32_t auxR, int32_t* outL, int32_t* outR) {
    int32_t* R = r_;
    R[S_ZERO] = 0; R[S_SINK] = 0;
    rng_ ^= rng_ << 13; rng_ ^= rng_ >> 17; rng_ ^= rng_ << 5; R[S_NOISE1] = (int32_t)rng_;
    rng_ ^= rng_ << 13; rng_ ^= rng_ >> 17; rng_ ^= rng_ << 5; R[S_NOISE2] = (int32_t)rng_;
    R[S_DBAC] = dbac_ << 11;
    if (micL_ >= S_FIRST) R[micL_] = inL;
    if (micR_ >= S_FIRST) R[micR_] = inR;
    if (auxL_ >= S_FIRST) R[auxL_] = auxL;
    if (auxR_ >= S_FIRST) R[auxR_] = auxR;
    int64_t ni = 0;
    for (int i = 0; i < nprog_; i++) {
        const Prog& g = prog_[i];
        if (g.mode == 0) { run(i); ni += g.len; }
        else if (g.mode == 1) { for (int j = 0; j < g.nbp; j++) R[g.bpOut[j]] = R[g.bpIn[j]]; }
        else { for (int j = 0; j < g.nbp; j++) R[g.bpOut[j]] = 0; }
    }
    lastInstr_ += ni;
    // TRAM：本样本写入 → 基址前移 → 为下个样本读出
    for (int i = 0; i < nacc_; i++) {
        const Acc& a = acc_[i];
        if (!a.write) continue;
        Tram& t = tram_[a.tram];
        uint32_t o = (uint32_t)R[a.addr] >> 11; if (o >= (uint32_t)t.size) o %= (uint32_t)t.size;   // 常见情况免除法
        int32_t pos = (int32_t)o + t.base; if (pos >= t.size) pos -= t.size;
        t.buf[pos] = R[a.data];
    }
    for (int i = 0; i < ntram_; i++) { Tram& t = tram_[i]; t.base = t.base == 0 ? t.size - 1 : t.base - 1; }
    for (int i = 0; i < nacc_; i++) {
        const Acc& a = acc_[i];
        if (a.write) continue;
        Tram& t = tram_[a.tram];
        uint32_t o = (uint32_t)R[a.addr] >> 11; if (o >= (uint32_t)t.size) o %= (uint32_t)t.size;   // 常见情况免除法
        int32_t pos = (int32_t)o + t.base; if (pos >= t.size) pos -= t.size;
        R[a.data] = t.buf[pos];
    }
    dbac_ = (dbac_ - 1) & 0xfffff;
    *outL = R[outL_]; *outR = R[outR_];
}

static inline int32_t f2i(float v) {
    const float s = v * 2147483648.0f;
    if (!(s == s)) return 0;
    if (s >= 2147483647.0f) return 0x7fffffff;
    if (s <= -2147483648.0f) return (int32_t)0x80000000;
    return (int32_t)s;
}

void Rack::process(const float* in, float* out, int n, const float* aux) {
    drain();
    lastInstr_ = 0;
    for (int i = 0; i < n; i++) {
        const int32_t x = f2i(in[i]);
        const int32_t ax = aux ? f2i(aux[i]) : 0;
        int32_t l, r;
        step(x, x, ax, ax, &l, &r);
        out[i] = (float)(((int64_t)l + r) * (1.0 / 4294967296.0));
    }
}

} // namespace kx
