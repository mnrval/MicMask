// MicMask kX 机架：FX8010（EMU10K1 / 10K2）DSP 指令解释器。
// Copyright (c) 2026 Taocrypt. GPL-3.0-or-later.
//
// 指令语义依据 kX Project（kxproject/kx-audio-driver，GPL-2 或更高）的 h/interface/dsp.h、dspnames.h、
// h/interface/plgmath.h（log_DANE / exp_DANE，按 as10k1 手册描述的 LOG/EXP 算法）与 www/help/dane.htm；
// 代码为自写，不含 kX 源码。没有真机对照，个别细节（CCR 的 B/N 标志、SKIP 的多项条件）按 kX 微码用法反推，见 docs/kx-rack.md。
//
// 数据：32 位定点（1.31），累加器 int64（以 2^-31 为单位，等价于带 4 个保护位的 67 位累加器的高位部分）。
// 全部状态在 Image 里一次性分配；process() 不分配、不加锁。参数变化走单生产者单消费者环形队列。
#pragma once
#include <atomic>
#include <cstdint>
#include <cstddef>

namespace kx {

enum Op : int32_t { MACS = 0, MACS1, MACW, MACW1, MACINTS, MACINTW, ACC3, MACMV, ANDXOR, TSTNEG, LIMIT, LIMIT1, LOG, EXP, INTERP, SKIP };

// 引擎内寄存器的固定槽位（Kotlin 侧 KxImage 与之一致）
enum Slot : int32_t { S_SINK = 0, S_ACCUM = 1, S_CCR = 2, S_NOISE1 = 3, S_NOISE2 = 4, S_DBAC = 5, S_IRQ = 6, S_ZERO = 7, S_FIRST = 8 };

// CCR 标志位
enum : uint32_t { CC_B = 0x01, CC_N = 0x02, CC_M = 0x04, CC_Z = 0x08, CC_S = 0x10 };

constexpr int32_t MAGIC = 0x4B585231; // 'KXR1'
constexpr int HDR = 16;
constexpr int MAX_BP = 16;
constexpr int PROG_INTS = 4 + 2 * MAX_BP;

struct Ins { int32_t op, r, a, x, y; };
// 预解码指令（test10）：op 已合并「先把累加器 / CCR 物化回寄存器」的前置标志（op | PRE_*），r 已改写成实际写入槽
// （不可写的槽 → 哑槽 nreg），fk = 惰性 CCR 的计算方式（0 饱和类，1 非饱和，2 直接写 CCR）。每个程序段末尾一条 D_END。
struct DIns { int32_t r, a, x, y; uint8_t op, fk, pad0, pad1; };
enum : uint8_t { PRE_ACC = 0x10, PRE_CCR = 0x20, D_END = 0x40 };
struct Prog { int32_t start, len, mode, nbp; int32_t bpIn[MAX_BP], bpOut[MAX_BP]; };
struct Tram { int32_t* buf; int32_t size; int32_t base; };
struct Acc { int32_t data, addr, tram, write; };

struct Cmd { int32_t kind, a, b, c; };
enum CmdKind : int32_t { C_SETREG = 1, C_PATCH = 2, C_MODE = 3, C_CLEAR = 4 };

class Rack {
public:
    // 从 Image（int32 数组）建；失败返回 nullptr。只在非音频线程调用。
    static Rack* create(const int32_t* img, size_t n);
    ~Rack();
    // 单声道 float 进出（可原地），n 任意。音频线程。
    void process(const float* in, float* out, int n, const float* aux = nullptr);
    // 逐样本整数接口（测试用）：inL/inR → outL/outR
    void step(int32_t inL, int32_t inR, int32_t auxL, int32_t auxR, int32_t* outL, int32_t* outR);
    // 参数下发（任意非音频线程；多写者需在外部串行）。队列满返回 false。
    bool push(const Cmd& c);
    int32_t nreg() const { return nreg_; }
    // S_ACCUM 槽在热循环里镜像累加器的饱和值（加速用），对外仍报 Image 里的初值，与参考引擎一致
    int32_t reg(int i) const { return (i >= 0 && i < nreg_) ? (i == S_ACCUM ? init_[i] : r_[i]) : 0; }
    // 统计：执行的指令数（最近一次 process）
    int64_t lastInstr() const { return lastInstr_; }
private:
    Rack() = default;
    void drain();
    inline void run(int32_t prog);
    void decode(int32_t i);
    void decodeAt(int32_t d, int32_t ci);
    int32_t nreg_ = 0, ncode_ = 0, ndcode_ = 0, nprog_ = 0, ntram_ = 0, nacc_ = 0;
    int32_t micL_ = S_ZERO, micR_ = S_ZERO, outL_ = S_ZERO, outR_ = S_ZERO, auxL_ = S_SINK, auxR_ = S_SINK, flags_ = 0;
    int32_t* r_ = nullptr; int32_t* init_ = nullptr;
    Ins* code_ = nullptr; DIns* dcode_ = nullptr; int32_t* dmap_ = nullptr; int32_t* dstart_ = nullptr; Prog* prog_ = nullptr; Tram* tram_ = nullptr; Acc* acc_ = nullptr; int32_t* tramMem_ = nullptr;
    int64_t accum_ = 0; uint32_t rng_ = 0x12345678u; int32_t dbac_ = 0;
    int64_t lastInstr_ = 0;
    static constexpr int QN = 4096;
    Cmd q_[QN];
    std::atomic<uint32_t> qw_{0}, qr_{0};
};

// LOG / EXP（as10k1 手册算法，见 plgmath.h log_DANE）——公开以便单测
int32_t dsp_log(int32_t x, int32_t maxexp, int32_t sign);
int32_t dsp_exp(int32_t y, int32_t maxexp, int32_t sign);

} // namespace kx
