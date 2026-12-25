// 主机上逐位对照原生解释器与 Kotlin 参考实现（KxGoldenDumpTest 的输出），并测单样本耗时。
// 构建：clang++ -O2 -std=c++17 -I app/src/main/cpp app/src/main/cpp/kx/kx_engine.cpp tools/kx/host_check.cpp -o /tmp/kx_check
#include "kx/kx_engine.h"
#include <chrono>
#include <cstdio>
#include <vector>
#include <string>
static bool rd(FILE* f, int32_t& v) { unsigned char b[4]; if (fread(b, 1, 4, f) != 4) return false; v = (int32_t)((b[0] << 24) | (b[1] << 16) | (b[2] << 8) | b[3]); return true; }
int main(int argc, char** argv) {
    int bad = 0;
    for (int a = 1; a < argc; a++) {
        FILE* f = fopen(argv[a], "rb"); if (!f) continue;
        int32_t n; rd(f, n); std::vector<int32_t> img(n); for (auto& x : img) rd(f, x);
        int32_t ns; rd(f, ns); std::vector<int32_t> in(ns); for (auto& x : in) rd(f, x);
        std::vector<int64_t> ref(ns); for (auto& x : ref) { int32_t h, l; rd(f, h); rd(f, l); x = ((int64_t)h << 32) | (uint32_t)l; }
        fclose(f);
        kx::Rack* r = kx::Rack::create(img.data(), img.size());
        if (!r) { printf("%s: create failed\n", argv[a]); bad++; continue; }
        int mism = 0, first = -1;
        for (int i = 0; i < ns; i++) { int32_t l, rr; r->step(in[i], in[i], 0, 0, &l, &rr); int64_t o = ((int64_t)l << 32) | (uint32_t)rr; if (o != ref[i]) { if (first < 0) first = i; mism++; } }
        const int64_t ni = r->lastInstr();
        delete r;
        // 计时：另建 5 次各跑一遍取最快（第一遍对照时含冷缓存 / 调频，不计）
        double best = 1e30;
        for (int rep = 0; rep < 5; rep++) {
            kx::Rack* q = kx::Rack::create(img.data(), img.size());
            auto t0 = std::chrono::steady_clock::now();
            int32_t l = 0, rr = 0, sink = 0;
            for (int i = 0; i < ns; i++) { q->step(in[i], in[i], 0, 0, &l, &rr); sink ^= l ^ rr; }
            auto t1 = std::chrono::steady_clock::now();
            volatile int32_t vs = sink; (void)vs;
            double us = std::chrono::duration<double, std::micro>(t1 - t0).count();
            if (us < best) best = us;
            delete q;
        }
        printf("%-40s %s mismatches=%d first=%d  %.3f us/sample (%d instr/sample, %.2f ns/instr)\n", argv[a], mism ? "FAIL" : "OK", mism, first, best / ns, (int)(ni / ns), best * 1000.0 / (double)(ni ? ni : 1));
        if (mism) bad++;
    }
    return bad ? 1 : 0;
}
