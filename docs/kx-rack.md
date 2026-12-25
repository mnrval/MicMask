# kX 机架（FX8010 解释器）说明 / kX rack (FX8010 interpreter) notes

## 来源 / Sources

- 指令语义：kX Project（kxproject/kx-audio-driver，GNU GPL v2 或更高）的 `h/interface/dsp.h`、`dspnames.h`、
  `h/interface/plgmath.h`（`log_DANE` / `exp_DANE`）与 `www/help/dane.htm`。
- 插件微码：由 `tools/kx/gen_microcode.py` 从 kX 源码树里各插件的 `da_*.cpp` 抽出，生成 `app/src/main/assets/kxfx/microcode.txt`；
  每个插件的原版权行原样保留在该文件的 `P` 行里。
- 解释器（`app/src/main/cpp/kx/`）与 Kotlin 参考实现（`kx/KxRefEngine.kt`）为本项目自写，不含 kX 源码。

## 数值模型 / Numeric model

- 数据 32 位定点 1.31；累加器用 int64 表示（以 2^-31 为单位），相当于带 4 个保护位的 67 位累加器的高位。
- MACS / MACSN / MACINTS / ACC3 / INTERP：结果饱和到 32 位，饱和时置 CCR 的 S 位；MACW / MACWN / MACINTW：环绕。
- MACMV：R ← A，同时累加器 += X·Y。
- LOG / EXP：按 as10k1 手册算法（X 为最大指数 1..31，Y 为符号模式 0 保持 / 1 绝对值 / 2 负绝对值 / 3 取反）。
- 每条非 SKIP 指令后按结果设 CCR：Z（=0）、M（<0）、N（规格化：最高两位不同）、S（饱和）；B 位不设置（推断：kX 微码里未见依赖）。

## SKIP

`SKIP R, CCR, TEST, N`：TEST 为 0x7fffffff 恒跳；否则按 10 位一组（低 5 位要求为 1 的标志、高 5 位要求为 0 的标志）最多 3 组，任一组满足即跳过后面 N 条。
单测 `skipMatchesDaneDocumentedTests` 覆盖 dane.htm 列出的全部常用条件（=0、≠0、<0、≤0、>0、≥0、饱和、恒跳）。
硬件对多组条件的组合方式（与 / 或）没有公开文档，这里取“或”；kX 自带微码只用到上述单组 / 两组形式。

## TRAM

每条延迟线一个环形缓冲；每个样本：先执行全部插件 → 写访问写入 → 基址前移一格 → 读访问读出（供下一个样本用）。
地址寄存器按 kX 习惯为样本数 << 11。

## 对照 / Verification

- `KxGoldenDumpTest` 用 Kotlin 参考实现跑 14 个插件、各 24000 样本，写 `app/build/kx-golden/*.bin`；
  `tools/kx/host_check.cpp` 用原生解释器逐样本比对（要求逐位一致）并测单样本耗时。
